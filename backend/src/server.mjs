import fs from "node:fs";
import http from "node:http";
import path from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";
import { runLiveCollection } from "./collector.mjs";
import { buildDailyCalendarPlan, getKstDateString, parseIcsEvents } from "./calendarSync.mjs";
import { evaluateProfile } from "./engine.mjs";
import { DAEGU_PRESETS } from "./presets.mjs";
import { DAEGU_DESTINATIONS, findFastestCarRoute } from "./router.mjs";
import { JsonStateStore } from "./stateStore.mjs";
import { runEvaluationCycle } from "./worker.mjs";

const MAX_BODY_BYTES = 64 * 1024;
const __dirname = path.dirname(fileURLToPath(import.meta.url));
const PROJECT_ROOT = path.resolve(__dirname, "../..");

const MIME_TYPES = Object.freeze({
  ".html": "text/html; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".js": "application/javascript; charset=utf-8",
  ".png": "image/png",
  ".jpg": "image/jpeg",
  ".webp": "image/webp",
  ".json": "application/json; charset=utf-8",
});

function sendJson(res, statusCode, body) {
  const payload = JSON.stringify(body);
  res.writeHead(statusCode, {
    "Content-Type": "application/json; charset=utf-8",
    "Content-Length": Buffer.byteLength(payload),
    "Cache-Control": "no-store",
  });
  res.end(payload);
}

function sendStaticFile(res, baseDir, relPath) {
  let decoded;
  try {
    decoded = decodeURIComponent(relPath);
  } catch {
    return sendJson(res, 400, { error: "BAD_PATH" });
  }
  const safeBase = path.resolve(baseDir);
  const target = path.resolve(safeBase, decoded);
  if (!target.startsWith(`${safeBase}${path.sep}`) && target !== safeBase) {
    return sendJson(res, 403, { error: "FORBIDDEN" });
  }
  if (!fs.existsSync(target) || fs.statSync(target).isDirectory()) {
    return sendJson(res, 404, { error: "ASSET_NOT_FOUND" });
  }
  const ext = path.extname(target).toLowerCase();
  const data = fs.readFileSync(target);
  res.writeHead(200, {
    "Content-Type": MIME_TYPES[ext] ?? "application/octet-stream",
    "Content-Length": data.length,
    "Cache-Control": ext === ".png" ? "public, max-age=3600" : "no-store",
  });
  res.end(data);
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

function loadEnvFile(envPath, targetEnv) {
  if (!envPath || !fs.existsSync(envPath)) return;
  const lines = fs.readFileSync(envPath, "utf-8").split(/\r?\n/);
  for (const line of lines) {
    const trimmed = line.trim();
    if (!trimmed || trimmed.startsWith("#")) continue;
    const eq = trimmed.indexOf("=");
    if (eq <= 0) continue;
    const key = trimmed.slice(0, eq).trim();
    const val = trimmed.slice(eq + 1).trim();
    if (key && !(key in targetEnv)) targetEnv[key] = val;
  }
}

function saveEnvKeys(envPath, updates) {
  const existing = {};
  if (fs.existsSync(envPath)) loadEnvFile(envPath, existing);
  for (const [k, v] of Object.entries(updates)) {
    if (typeof v === "string" && v.trim() !== "") existing[k] = v.trim();
    else if (v === "") delete existing[k];
  }
  fs.mkdirSync(path.dirname(envPath), { recursive: true });
  const body = Object.entries(existing)
    .map(([k, v]) => `${k}=${v}`)
    .join("\n");
  fs.writeFileSync(envPath, body ? `${body}\n` : "", { encoding: "utf-8", mode: 0o600 });
}

function toDashboardDto(profile, state, latestSnapshot, routeA, routeB) {
  const updatedIso = state?.evaluatedAt ?? latestSnapshot?.fetchedAt ?? new Date().toISOString();
  const fetchedMs = Date.parse(latestSnapshot?.lastHealthyAt ?? latestSnapshot?.fetchedAt ?? updatedIso);
  const freshnessMin = Number.isFinite(fetchedMs)
    ? Math.max(0, Math.floor((Date.now() - fetchedMs) / 60000))
    : 0;

  return {
    profileId: profile.profileId,
    source: profile.source ?? "manual",
    isAutoRegistered: Boolean(profile.isAutoRegistered),
    eventSummary: profile.eventSummary ?? null,
    displayArea: profile.displayArea ?? profile.label ?? "대구 출퇴근",
    departureTime: profile.departureTime,
    targetArrivalTime: profile.targetArrivalTime,
    baselineDurationMin: profile.baselineDurationMin,
    alertThresholdMin: profile.alertThresholdMin,
    quietModeEnabled: Boolean(profile.quietModeEnabled),
    grade: state?.grade ?? "NORMAL",
    causeTag: state?.causeTag ?? "CLEAR",
    avgSpeedKmh: state?.avgSpeedKmh ?? null,
    congestedSegments: state?.congestedSegments ?? [],
    deltaMin: state?.deltaMin ?? 0,
    routeAEstimatedMin: state?.routeA?.estimatedMin ?? profile.baselineDurationMin ?? 40,
    routeBEstimatedMin: state?.routeB?.estimatedMin ?? null,
    recommendedRouteType: state?.recommendedRouteType ?? "PRIMARY_A",
    recommendedLeaveAt: state?.recommendedLeaveAt ?? profile.departureTime ?? "07:40",
    summaryOneLine: state?.summaryOneLine ?? `${profile.displayArea ?? "출퇴근 경로"} 대기 중`,
    apiStatus: state?.apiStatus ?? latestSnapshot?.status ?? "OK",
    freshnessMin,
    updatedAtLabel: updatedIso.slice(11, 16),
    routeA,
    routeB,
    incidents: latestSnapshot?.incidents ?? [],
    matchedIncidentIds: (state?.routeA?.matchedIncidents ?? []).map((i) => i.incidentId),
    primaryIncident: state?.primaryIncident ?? null,
  };
}

/**
 * 대구 실시간 교통 알림 HTTP 요청 핸들러 (http.createServer, 맥미니 PC 앱 및 Cloud Functions 공용)
 */
export function createRequestHandler({
  store,
  env = process.env,
  envFilePath = path.join(PROJECT_ROOT, "backend/.env"),
  calendarCachePath = path.join(PROJECT_ROOT, "backend/data/calendar-cache.json"),
  webDir = path.join(PROJECT_ROOT, "desktop/web"),
  assetsDir = path.join(PROJECT_ROOT, "assets"),
  fetchIcsFn = null,
  sendFcmFn = null,
} = {}) {
  const effectiveFetchIcs =
    fetchIcsFn ??
    (async (icsUrl) => {
      const controller = new AbortController();
      const timer = setTimeout(() => controller.abort(), 8000);
      try {
        const res = await fetch(icsUrl, { signal: controller.signal });
        if (!res.ok) throw new Error(`ICS_HTTP_${res.status}`);
        return await res.text();
      } finally {
        clearTimeout(timer);
      }
    });

  async function syncDailyCalendar({ events = null, targetDate = getKstDateString() } = {}) {
    let rawEvents = Array.isArray(events) ? events : null;
    let source = "direct_events";

    if (!rawEvents && env.GOOGLE_CALENDAR_ICS_URL) {
      const icsText = await effectiveFetchIcs(env.GOOGLE_CALENDAR_ICS_URL);
      rawEvents = parseIcsEvents(icsText, targetDate);
      source = "google_ics_url";
    } else if (!rawEvents && calendarCachePath && fs.existsSync(calendarCachePath)) {
      const cached = JSON.parse(fs.readFileSync(calendarCachePath, "utf-8"));
      rawEvents = Array.isArray(cached) ? cached : cached.events ?? [];
      source = "local_gcalendar_cache";
    }

    if (!rawEvents) {
      return { ok: false, error: "CALENDAR_NOT_CONFIGURED", date: targetDate };
    }

    const plan = buildDailyCalendarPlan(rawEvents, targetDate);
    await store.purgeStaleCalendarProfiles(targetDate);

    const latest = await store.getLatestSnapshot();
    for (const auto of plan.autoRoutes) {
      await store.upsertRoute(auto.routeA);
      const profile = {
        profileId: auto.profileId,
        source: "google_calendar",
        isAutoRegistered: true,
        eventSummary: auto.eventSummary,
        deviceToken: "pc_desktop_local",
        label: auto.label,
        displayArea: auto.displayArea,
        activeDays: auto.activeDays,
        departureTime: auto.departureTime,
        targetArrivalTime: auto.targetArrivalTime,
        baselineDurationMin: auto.baselineDurationMin,
        alertThresholdMin: auto.alertThresholdMin,
        bufferMin: auto.bufferMin,
        quietModeEnabled: false,
        holidayPause: false,
        routeAId: auto.routeA.routeId,
        routeBId: null,
      };
      await store.upsertProfile(profile);

      if (latest) {
        const evalRes = evaluateProfile({
          profile,
          routeA: auto.routeA,
          routeB: null,
          snapshot: latest,
          previousState: await store.getRouteState(profile.profileId),
          alertLogsByKey: await store.getAlertLogsMap(profile.profileId),
        });
        await store.saveRouteState(profile.profileId, evalRes);
      }
    }

    const savedPlan = {
      ...plan,
      source,
      syncedAt: new Date().toISOString(),
    };
    await store.saveCalendarPlan(savedPlan);
    return { ok: true, ...savedPlan };
  }
  const effectiveSendFcm =
    sendFcmFn ??
    (async (msg) => {
      await store.enqueueNotification({
        profileId: msg.data.profileId,
        alertKey: msg.data.alertKey,
        alertType: msg.data.alertType,
        grade: msg.data.grade,
        deltaMin: Number(msg.data.deltaMin ?? 0),
        recommendedLeaveAt: msg.data.recommendedLeaveAt,
        messageOneLine: msg.data.messageOneLine,
        createdAt: new Date().toISOString(),
      });
      return { messageId: `pc_${Date.now()}` };
    });

  return async (req, res) => {
    const url = new URL(req.url ?? "/", "http://localhost");
    const pathname = url.pathname;

    try {
      if (req.method === "GET" && (pathname === "/" || pathname === "/index.html")) {
        return sendStaticFile(res, webDir, "index.html");
      }
      if (req.method === "GET" && pathname.startsWith("/web/")) {
        return sendStaticFile(res, webDir, pathname.slice("/web/".length));
      }
      if (req.method === "GET" && pathname.startsWith("/assets/")) {
        return sendStaticFile(res, assetsDir, pathname.slice("/assets/".length));
      }

      if (req.method === "GET" && pathname === "/health") {
        const latest = await store.getLatestSnapshot();
        return sendJson(res, 200, {
          ok: true,
          apiStatus: latest?.status ?? "IDLE",
          fetchedAt: latest?.fetchedAt ?? null,
        });
      }

      if (req.method === "GET" && pathname === "/presets") {
        return sendJson(res, 200, { presets: DAEGU_PRESETS });
      }

      if (req.method === "GET" && pathname === "/destinations") {
        return sendJson(res, 200, {
          destinations: DAEGU_DESTINATIONS.map((d) => ({ id: d.id, label: d.label })),
        });
      }

      if (req.method === "GET" && pathname === "/config/status") {
        return sendJson(res, 200, {
          hasTrafficKey: Boolean(env.DAEGU_TRAFFIC_API_KEY),
          hasIncidentKey: Boolean(env.DAEGU_INCIDENT_API_KEY),
          hasItsKey: Boolean(env.ITS_API_KEY),
          hasKakaoRestKey: Boolean(env.KAKAO_REST_API_KEY),
        });
      }

      if (req.method === "POST" && pathname === "/config/keys") {
        const body = await readJsonBody(req);
        const updates = {};
        if (typeof body.daeguTrafficKey === "string") {
          updates.DAEGU_TRAFFIC_API_KEY = body.daeguTrafficKey.trim();
          if (updates.DAEGU_TRAFFIC_API_KEY) env.DAEGU_TRAFFIC_API_KEY = updates.DAEGU_TRAFFIC_API_KEY;
          else delete env.DAEGU_TRAFFIC_API_KEY;
        }
        if (typeof body.daeguIncidentKey === "string") {
          updates.DAEGU_INCIDENT_API_KEY = body.daeguIncidentKey.trim();
          if (updates.DAEGU_INCIDENT_API_KEY) env.DAEGU_INCIDENT_API_KEY = updates.DAEGU_INCIDENT_API_KEY;
          else delete env.DAEGU_INCIDENT_API_KEY;
        }
        if (typeof body.itsKey === "string") {
          updates.ITS_API_KEY = body.itsKey.trim();
          if (updates.ITS_API_KEY) env.ITS_API_KEY = updates.ITS_API_KEY;
          else delete env.ITS_API_KEY;
        }
        if (typeof body.kakaoRestKey === "string") {
          updates.KAKAO_REST_API_KEY = body.kakaoRestKey.trim();
          if (updates.KAKAO_REST_API_KEY) env.KAKAO_REST_API_KEY = updates.KAKAO_REST_API_KEY;
          else delete env.KAKAO_REST_API_KEY;
        }
        saveEnvKeys(envFilePath, updates);
        return sendJson(res, 200, {
          saved: true,
          hasTrafficKey: Boolean(env.DAEGU_TRAFFIC_API_KEY),
          hasIncidentKey: Boolean(env.DAEGU_INCIDENT_API_KEY),
          hasItsKey: Boolean(env.ITS_API_KEY),
          hasKakaoRestKey: Boolean(env.KAKAO_REST_API_KEY),
        });
      }

      if (req.method === "POST" && pathname === "/config/test-live") {
        const snapshot = await runLiveCollection(env, null);
        return sendJson(res, snapshot.status === "OUTAGE" ? 400 : 200, {
          status: snapshot.status,
          linkCount: snapshot.links.length,
          incidentCount: snapshot.incidents.length,
          sourceStatus: snapshot.sourceStatus,
        });
      }

      if (req.method === "POST" && pathname === "/route/search") {
        const body = await readJsonBody(req);
        if (!body.destinationText || !String(body.destinationText).trim()) {
          return sendJson(res, 400, { error: "destinationText is required" });
        }

        let snap = (await store.getLastHealthySnapshot()) || (await store.getLatestSnapshot());
        const hasGraphNodes = Boolean(snap?.links?.some((l) => l.startNodeId && l.endNodeId));
        if (!hasGraphNodes && (env.ITS_API_KEY || env.DAEGU_TRAFFIC_API_KEY)) {
          snap = await runLiveCollection(env, snap);
          if (snap?.links?.length) await store.saveSnapshot(snap);
        }

        const result = await findFastestCarRoute({
          originText: body.originText || "범어동",
          destinationText: body.destinationText,
          departureTime: body.departureTime || null,
          links: snap?.links ?? [],
          incidents: snap?.incidents ?? [],
          kakaoRestKey: env.KAKAO_REST_API_KEY || null,
        });
        return sendJson(res, result.ok ? 200 : 400, result);
      }

      if (req.method === "POST" && pathname === "/route/register") {
        const body = await readJsonBody(req);
        if (!body.destination?.id || !body.fastest) {
          return sendJson(res, 400, { error: "destination and fastest route are required" });
        }

        const originLabel = body.origin?.label ?? "수성구(범어동)";
        const destLabel = body.destination.label;
        const profileId = `p_nav_${body.destination.id}`;
        const routeAId = `${profileId}_a`;
        const routeBId = body.alternative ? `${profileId}_b` : null;

        await store.upsertRoute({
          routeId: routeAId,
          type: "PRIMARY_A",
          useSpeedProbe: true,
          displayArea: body.fastest.displayArea ?? `${originLabel} → ${destLabel}`,
          waypoints: body.fastest.waypoints ?? [],
          linkIds: body.fastest.linkIds ?? [],
        });

        if (routeBId && body.alternative) {
          await store.upsertRoute({
            routeId: routeBId,
            type: "ALT_B",
            useSpeedProbe: true,
            displayArea: body.alternative.displayArea ?? `${originLabel} → ${destLabel} 우회`,
            waypoints: body.alternative.waypoints ?? [],
            linkIds: body.alternative.linkIds ?? [],
          });
        }

        const estMin = Math.max(10, Number(body.fastest.estimatedMin ?? 30));
        const profile = {
          profileId,
          source: "destination_navigator",
          isAutoRegistered: true,
          deviceToken: "pc_desktop_local",
          label: `[목적지] ${destLabel}`,
          displayArea: `${originLabel} → ${destLabel}`,
          activeDays: [1, 2, 3, 4, 5, 6, 7],
          departureTime: String(body.departureTime || "08:00"),
          targetArrivalTime: String(body.etaHm || "08:35"),
          baselineDurationMin: estMin,
          alertThresholdMin: 5,
          bufferMin: 5,
          quietModeEnabled: false,
          holidayPause: false,
          routeAId,
          routeBId,
        };
        await store.upsertProfile(profile);

        const latest = await store.getLatestSnapshot();
        if (latest) {
          const evalRes = evaluateProfile({
            profile,
            routeA: await store.getRoute(routeAId),
            routeB: await store.getRoute(routeBId),
            snapshot: latest,
            previousState: await store.getRouteState(profileId),
            alertLogsByKey: await store.getAlertLogsMap(profileId),
          });
          await store.saveRouteState(profileId, evalRes);
        }

        return sendJson(res, 200, { registered: true, profileId });
      }

      if (req.method === "GET" && pathname === "/calendar/status") {
        const plan = await store.getCalendarPlan();
        return sendJson(res, 200, {
          hasIcsUrl: Boolean(env.GOOGLE_CALENDAR_ICS_URL),
          hasLocalCache: Boolean(calendarCachePath && fs.existsSync(calendarCachePath)),
          syncedAt: plan?.syncedAt ?? null,
          date: plan?.date ?? getKstDateString(),
          eventCount: plan?.eventCount ?? 0,
          autoRouteCount: plan?.autoRoutes?.length ?? 0,
          source: plan?.source ?? null,
        });
      }

      if (req.method === "GET" && pathname === "/calendar/routes") {
        const plan = await store.getCalendarPlan();
        return sendJson(res, 200, plan ?? { date: getKstDateString(), eventCount: 0, events: [], autoRoutes: [] });
      }

      if (req.method === "POST" && pathname === "/calendar/config") {
        const body = await readJsonBody(req);
        if (typeof body.icsUrl !== "string") {
          return sendJson(res, 400, { error: "icsUrl must be a string" });
        }
        const trimmed = body.icsUrl.trim();
        if (trimmed && !/^https?:\/\//i.test(trimmed)) {
          return sendJson(res, 400, { error: "INVALID_ICS_URL" });
        }
        if (trimmed) env.GOOGLE_CALENDAR_ICS_URL = trimmed;
        else delete env.GOOGLE_CALENDAR_ICS_URL;
        saveEnvKeys(envFilePath, { GOOGLE_CALENDAR_ICS_URL: trimmed });
        return sendJson(res, 200, {
          saved: true,
          hasIcsUrl: Boolean(env.GOOGLE_CALENDAR_ICS_URL),
        });
      }

      if (req.method === "POST" && pathname === "/calendar/sync") {
        const body = await readJsonBody(req);
        const result = await syncDailyCalendar({
          events: body.events ?? null,
          targetDate: body.targetDate ?? getKstDateString(),
        });
        if (!result.ok) return sendJson(res, 400, result);
        return sendJson(res, 200, result);
      }

      if (req.method === "GET" && pathname === "/notifications/poll") {
        const notifications = await store.drainNotifications();
        return sendJson(res, 200, { notifications });
      }

      const alertsMatch = pathname.match(/^\/alerts\/([^/]+)$/);
      if (req.method === "GET" && alertsMatch) {
        const profileId = decodeURIComponent(alertsMatch[1]);
        const alerts = await store.listAlertHistory(profileId);
        return sendJson(res, 200, { alerts });
      }

      if (req.method === "POST" && pathname === "/profiles") {
        const body = await readJsonBody(req);
        if (!body.profileId || !body.departureTime) {
          return sendJson(res, 400, { error: "profileId and departureTime are required" });
        }

        const preset = DAEGU_PRESETS.find((p) => p.id === body.presetId) ?? DAEGU_PRESETS[0];
        const routeAInput = body.routeA ?? preset.routeA;
        const routeBInput = body.routeB === null ? null : (body.routeB ?? preset.routeB);

        const routeAId = routeAInput.routeId ?? `${body.profileId}_route_a`;
        const routeBId = routeBInput ? routeBInput.routeId ?? `${body.profileId}_route_b` : null;

        await store.upsertRoute({
          routeId: routeAId,
          type: "PRIMARY_A",
          useSpeedProbe: Boolean(routeAInput.useSpeedProbe),
          displayArea: routeAInput.displayArea ?? body.displayArea ?? "주 경로(A)",
          waypoints: routeAInput.waypoints ?? preset.routeA.waypoints,
          linkIds: routeAInput.linkIds ?? preset.routeA.linkIds,
        });

        if (routeBId && routeBInput) {
          await store.upsertRoute({
            routeId: routeBId,
            type: "ALT_B",
            useSpeedProbe: Boolean(routeBInput.useSpeedProbe),
            displayArea: routeBInput.displayArea ?? "우회 경로(B)",
            waypoints: routeBInput.waypoints ?? preset.routeB.waypoints,
            linkIds: routeBInput.linkIds ?? preset.routeB.linkIds,
          });
        }

        const profile = {
          profileId: String(body.profileId),
          deviceToken: body.deviceToken ? String(body.deviceToken) : "pc_desktop_local",
          label: String(body.label ?? `출근 (${body.displayArea ?? preset.label})`),
          displayArea: String(body.displayArea ?? preset.label),
          activeDays: Array.isArray(body.activeDays) ? body.activeDays : [1, 2, 3, 4, 5],
          departureTime: String(body.departureTime ?? preset.departureTime),
          targetArrivalTime: String(body.targetArrivalTime ?? preset.targetArrivalTime),
          baselineDurationMin: Number(body.baselineDurationMin ?? preset.baselineDurationMin),
          alertThresholdMin: Number(body.alertThresholdMin ?? 5),
          bufferMin: Number(body.bufferMin ?? 5),
          quietModeEnabled: Boolean(body.quietModeEnabled),
          holidayPause: Boolean(body.holidayPause),
          routeAId,
          routeBId,
        };
        await store.upsertProfile(profile);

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
        const routeA = await store.getRoute(profile.routeAId);
        const routeB = await store.getRoute(profile.routeBId);
        return sendJson(res, 200, toDashboardDto(profile, state, latest, routeA, routeB));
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
        const report = await runEvaluationCycle({
          store,
          snapshot,
          sendFcmFn: effectiveSendFcm,
        });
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
          sendFcmFn: effectiveSendFcm,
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

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const port = Number(process.env.PORT ?? 8787);
  const dataDir = process.env.DAEGU_DATA_DIR || path.resolve(PROJECT_ROOT, "backend/data");
  const envFile = process.env.DAEGU_ENV_FILE || path.resolve(PROJECT_ROOT, "backend/.env");
  const calendarCachePath = path.join(dataDir, "calendar-cache.json");
  loadEnvFile(envFile, process.env);

  const store = new JsonStateStore(path.join(dataDir, "server-state.json"));
  const server = createTrafficServer({ store, env: process.env, envFilePath: envFile, calendarCachePath });
  server.listen(port, "127.0.0.1", () => {
    console.log(`Daegu Traffic Backend listening on http://127.0.0.1:${port}`);
  });
}
