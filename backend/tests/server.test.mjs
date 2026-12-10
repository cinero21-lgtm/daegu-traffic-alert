import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { PassThrough } from "node:stream";
import { JsonStateStore } from "../src/stateStore.mjs";
import { createRequestHandler } from "../src/server.mjs";

async function dispatchRequest(handler, method, url, body = null) {
  const req = new PassThrough();
  req.method = method;
  req.url = url;
  req.headers = body ? { "content-type": "application/json" } : {};

  let statusCode = 200;
  const chunks = [];
  let resolveDone;
  const done = new Promise((r) => {
    resolveDone = r;
  });

  const res = {
    writeHead(code) {
      statusCode = code;
    },
    end(chunk) {
      if (chunk) chunks.push(Buffer.isBuffer(chunk) ? chunk : Buffer.from(String(chunk)));
      resolveDone();
    },
  };

  const pending = handler(req, res);
  if (body !== null) req.end(JSON.stringify(body));
  else req.end();

  await Promise.all([pending, done]);
  return {
    status: statusCode,
    json: JSON.parse(Buffer.concat(chunks).toString("utf-8")),
  };
}

test("HTTP handler executes profile CRUD, dashboard read, live key failure, and dev snapshot cycle", async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "daegu-http-"));
  const store = new JsonStateStore(path.join(dir, "state.json"));
  const sentFcm = [];
  const handler = createRequestHandler({
    store,
    env: {},
    sendFcmFn: async (msg) => {
      sentFcm.push(msg);
      return { messageId: "m1" };
    },
  });

  try {
    // 1. 프로필 저장
    const saveRes = await dispatchRequest(handler, "POST", "/profiles", {
      profileId: "p_default",
      deviceToken: "tok_abc",
      displayArea: "수성구 → 달서구",
      activeDays: [1, 2, 3, 4, 5],
      departureTime: "07:40",
      targetArrivalTime: "08:25",
      baselineDurationMin: 40,
      routeA: { linkIds: ["L1"] },
      routeB: { linkIds: ["L2"] },
    });
    assert.equal(saveRes.status, 200);

    // 2. 실키 없이 /collect/live 호출 시 가짜 성공 없이 400 실패 반환
    const liveRes = await dispatchRequest(handler, "POST", "/collect/live");
    assert.equal(liveRes.status, 400);
    assert.equal(liveRes.json.error, "LIVE_API_FAILED");

    // 3. 스냅샷 주입 후 대시보드 조회 및 FCM 발송 확인
    const snapRes = await dispatchRequest(handler, "POST", "/dev/snapshot", {
      nowIso: "2026-12-10T22:10:00Z", // KST 07:10 (금요일, 출발 30분 전)
      links: [
        { linkId: "L1", roadName: "달구벌대로", speedKmh: 15, travelTimeSec: 3600 },
        { linkId: "L2", roadName: "신천대로", speedKmh: 45, travelTimeSec: 2400 },
      ],
      incidents: [
        {
          incidentId: "inc_http_1",
          category: "ACCIDENT",
          severity: 5,
          locationText: "달구벌대로 범어네거리",
          affectedLinkIds: ["L1"],
          isFullControl: true,
        },
      ],
    });
    assert.equal(snapRes.status, 200);
    assert.equal(sentFcm.length >= 1, true);

    const dashRes = await dispatchRequest(handler, "GET", "/dashboard/p_default");
    assert.equal(dashRes.status, 200);
    assert.equal(dashRes.json.grade, "DANGER");
    assert.equal(dashRes.json.recommendedRouteType, "ALT_B");

    // 4. 프로필 삭제 후 대시보드 404 확인
    const delRes = await dispatchRequest(handler, "DELETE", "/profiles/p_default");
    assert.equal(delRes.status, 200);
    const afterDel = await dispatchRequest(handler, "GET", "/dashboard/p_default");
    assert.equal(afterDel.status, 404);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});
