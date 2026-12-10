import http from "node:http";
import path from "node:path";
import { pathToFileURL } from "node:url";
import { runLiveCollection } from "./collector.mjs";
import { evaluateProfile } from "./engine.mjs";
import { JsonStateStore } from "./stateStore.mjs";
import { runEvaluationCycle } from "./worker.mjs";

const MAX_BODY_BYTES = 64 * 1024;

function sendJson(res, statusCode, body) {
  const payload = JSON.stringify(body);
  res.writeHead(statusCode, {
    "Content-Type": "application/json; charset=utf-8",
    "Content-Length": Buffer.byteLength(payload),
  });
  res.end(payload);
}

async function readJsonBody(req) {
  return new Promise((resolve, reject) => {
    let size = 0;
    const chunks = [];
    req.on("data", (chunk) => {
      size += chunk.length;
      if (size > MAX_BODY_BYTES) {
        reject(new Error("BODY_TOO_LARGE"));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on("end", () => {
      if (chunks.length === 0) return resolve({});
      try {
        resolve(JSON.parse(Buffer.concat(chunks).toString("utf-8")));
      } catch {
        reject(new Error("BAD_JSON"));
      }
    });
    req.on("error", reject);
  });
}

function toDashboardDto(profile, state, latestSnapshot) {
  const updatedIso = state?.evaluatedAt ?? latestSnapshot?.fetchedAt ?? new Date().toISOString();
  const fetchedMs = Date.parse(latestSnapshot?.lastHealthyAt ?? latestSnapshot?.fetchedAt ?? updatedIso);
  const freshnessMin = Number.isFinite(fetchedMs)
    ? Math.max(0, Math.floor((Date.now() - fetchedMs) / 60000))
    : 0;

  return {
    profileId: profile.profileId,
    displayArea: profile.displayArea ?? profile.label ?? "대구 출퇴근",
    grade: state?.grade ?? "NORMAL",
    deltaMin: state?.deltaMin ?? 0,
    routeAEstimatedMin: state?.routeA?.estimatedMin ?? profile.baselineDurationMin ?? 40,
    routeBEstimatedMin: state?.routeB?.estimatedMin ?? null,
    recommendedRouteType: state?.recommendedRouteType ?? "PRIMARY_A",
    recommendedLeaveAt: state?.recommendedLeaveAt ?? profile.departureTime ?? "07:40",
    summaryOneLine: state?.summaryOneLine ?? `${profile.displayArea ?? "출퇴근 경로"} 대기 중`,
    apiStatus: state?.apiStatus ?? latestSnapshot?.status ?? "OK",
    freshnessMin,
    updatedAtLabel: updatedIso.slice(11, 16),
    incidents: latestSnapshot?.incidents ?? [],
    primaryIncident: state?.primaryIncident ?? null,
  };
}

/**
 * 대구 실시간 교통 알림 HTTP 요청 핸들러 (http.createServer 및 Cloud Functions HTTP 공용)
 */
export function createRequestHandler({
  store,
  env = process.env,
  sendFcmFn = async () => ({ messageId: "dry_run" }),
} = {}) {
  return async (req, res) => {
    const url = new URL(req.url ?? "/", "http://localhost");
    const pathname = url.pathname;

    try {
      if (req.method === "GET" && pathname === "/health") {
        const latest = await store.getLatestSnapshot();
        return sendJson(res, 200, {
          ok: true,
          apiStatus: latest?.status ?? "IDLE",
          fetchedAt: latest?.fetchedAt ?? null,
        });
      }

      if (req.method === "POST" && pathname === "/profiles") {
        const body = await readJsonBody(req);
        if (!body.profileId || !body.departureTime) {
          return sendJson(res, 400, { error: "profileId and departureTime are required" });
        }

        const routeAId = body.routeA?.routeId ?? `${body.profileId}_route_a`;
        const routeBId = body.routeB ? body.routeB.routeId ?? `${body.profileId}_route_b` : null;

        await store.upsertRoute({
          routeId: routeAId,
          type: "PRIMARY_A",
          displayArea: body.displayArea ?? "주 경로(A)",
          waypoints: body.routeA?.waypoints ?? [
            { lat: 35.858, lng: 128.630 },
            { lat: 35.855, lng: 128.530 },
          ],
          linkIds: body.routeA?.linkIds ?? ["L1", "L2"],
        });

        if (routeBId) {
          await store.upsertRoute({
            routeId: routeBId,
            type: "ALT_B",
            displayArea: body.routeB?.displayArea ?? "우회 경로(B)",
            waypoints: body.routeB?.waypoints ?? [],
            linkIds: body.routeB?.linkIds ?? [],
          });
        }

        const profile = {
          profileId: String(body.profileId),
          deviceToken: body.deviceToken ? String(body.deviceToken) : "",
          label: String(body.label ?? `출근 (${body.displayArea ?? "대구"})`),
          displayArea: String(body.displayArea ?? "수성구 → 달서구"),
          activeDays: Array.isArray(body.activeDays) ? body.activeDays : [1, 2, 3, 4, 5],
          departureTime: String(body.departureTime),
          targetArrivalTime: String(body.targetArrivalTime ?? "08:25"),
          baselineDurationMin: Number(body.baselineDurationMin ?? 40),
          alertThresholdMin: Number(body.alertThresholdMin ?? 5),
          bufferMin: Number(body.bufferMin ?? 5),
          quietModeEnabled: Boolean(body.quietModeEnabled),
          holidayPause: Boolean(body.holidayPause),
          routeAId,
          routeBId,
        };
        await store.upsertProfile(profile);

        // 최신 스냅샷이 이미 있으면 즉시 초기 판정 저장
        const latest = await store.getLatestSnapshot();
        if (latest) {
          const evalRes = evaluateProfile({
            profile,
            routeA: await store.getRoute(routeAId),
            routeB: await store.getRoute(routeBId),
            snapshot: latest,
            previousState: await store.getRouteState(profile.profileId),
            alertLogsByKey: await store.getAlertLogsMap(profile.profileId),
          });
          await store.saveRouteState(profile.profileId, evalRes);
        }

        return sendJson(res, 200, { saved: true, profileId: profile.profileId });
      }

      if (req.method === "POST" && pathname === "/profiles/token") {
        const body = await readJsonBody(req);
        if (!body.profileId || !body.deviceToken) {
          return sendJson(res, 400, { error: "profileId and deviceToken are required" });
        }
        const profiles = await store.listProfiles();
        const existing = profiles.find((p) => p.profileId === body.profileId);
        if (!existing) return sendJson(res, 404, { error: "PROFILE_NOT_FOUND" });
        await store.upsertProfile({ ...existing, deviceToken: String(body.deviceToken) });
        return sendJson(res, 200, { updated: true });
      }

      const deleteMatch = pathname.match(/^\/profiles\/([^/]+)$/);
      if (req.method === "DELETE" && deleteMatch) {
        const profileId = decodeURIComponent(deleteMatch[1]);
        await store.deleteProfile(profileId);
        return sendJson(res, 200, { deleted: true, profileId });
      }

      const dashMatch = pathname.match(/^\/dashboard\/([^/]+)$/);
      if (req.method === "GET" && dashMatch) {
        const profileId = decodeURIComponent(dashMatch[1]);
        const profiles = await store.listProfiles();
        const profile = profiles.find((p) => p.profileId === profileId);
        if (!profile) return sendJson(res, 404, { error: "PROFILE_NOT_FOUND" });

        const state = await store.getRouteState(profileId);
        const latest = await store.getLatestSnapshot();
        return sendJson(res, 200, toDashboardDto(profile, state, latest));
      }

      if (req.method === "POST" && pathname === "/collect/live") {
        const prevHealthy = await store.getLastHealthySnapshot();
        const snapshot = await runLiveCollection(env, prevHealthy);
        if (snapshot.status === "OUTAGE" && !prevHealthy) {
          return sendJson(res, 400, {
            error: "LIVE_API_FAILED",
            sourceStatus: snapshot.sourceStatus,
          });
        }
        const report = await runEvaluationCycle({ store, snapshot, sendFcmFn });
        return sendJson(res, 200, report);
      }

      if (req.method === "POST" && pathname === "/dev/snapshot") {
        const body = await readJsonBody(req);
        const snapshot = {
          status: body.status ?? "OK",
          fetchedAt: body.fetchedAt ?? new Date().toISOString(),
          lastHealthyAt: body.lastHealthyAt ?? body.fetchedAt ?? new Date().toISOString(),
          links: Array.isArray(body.links) ? body.links : [],
          incidents: Array.isArray(body.incidents) ? body.incidents : [],
        };
        const report = await runEvaluationCycle({
          store,
          snapshot,
          sendFcmFn,
          nowIso: body.nowIso ?? new Date().toISOString(),
        });
        return sendJson(res, 200, report);
      }

      return sendJson(res, 404, { error: "NOT_FOUND" });
    } catch (err) {
      const code = err?.message === "BAD_JSON" ? 400 : err?.message === "BODY_TOO_LARGE" ? 413 : 500;
      return sendJson(res, code, { error: err?.message ?? "INTERNAL_ERROR" });
    }
  };
}

/**
 * 대구 실시간 교통 알림 백엔드 HTTP 서버 인스턴스를 생성한다.
 */
export function createTrafficServer(options = {}) {
  return http.createServer(createRequestHandler(options));
}

// CLI 직접 실행 시 HTTP 서버 기동
if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const port = Number(process.env.PORT ?? 8787);
  const storePath = path.resolve(process.cwd(), "data/server-state.json");
  const server = createTrafficServer({ store: new JsonStateStore(storePath), env: process.env });
  server.listen(port, "127.0.0.1", () => {
    console.log(`Daegu Traffic Backend listening on http://127.0.0.1:${port}`);
  });
}
