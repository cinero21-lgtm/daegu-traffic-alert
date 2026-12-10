import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { PassThrough } from "node:stream";
import { JsonStateStore } from "../src/stateStore.mjs";
import { createRequestHandler } from "../src/server.mjs";

async function dispatch(handler, method, url, body = null) {
  const req = new PassThrough();
  req.method = method;
  req.url = url;
  req.headers = body ? { "content-type": "application/json" } : {};

  let status = 200;
  const chunks = [];
  let doneResolve;
  const done = new Promise((r) => {
    doneResolve = r;
  });

  const res = {
    writeHead(code) {
      status = code;
    },
    end(chunk) {
      if (chunk) chunks.push(Buffer.isBuffer(chunk) ? chunk : Buffer.from(String(chunk)));
      doneResolve();
    },
  };

  const pending = handler(req, res);
  if (body !== null) req.end(JSON.stringify(body));
  else req.end();
  await Promise.all([pending, done]);

  return { status, raw: Buffer.concat(chunks) };
}

test("desktop API endpoints serve presets, mask API keys, block traversal, and drain notifications", async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "daegu-desktop-api-"));
  const store = new JsonStateStore(path.join(dir, "state.json"));
  const envObj = {};
  const envFile = path.join(dir, ".env");
  const handler = createRequestHandler({ store, env: envObj, envFilePath: envFile });

  try {
    // 1. 프리셋 조회
    const presetsRes = await dispatch(handler, "GET", "/presets");
    assert.equal(presetsRes.status, 200);
    const presets = JSON.parse(presetsRes.raw.toString("utf-8")).presets;
    assert.equal(presets.length, 2);

    // 2. API 키 저장 시 응답에 키 원문 미노출 및 파일 저장 확인
    const keyRes = await dispatch(handler, "POST", "/config/keys", {
      daeguTrafficKey: "SECRET_TEST_KEY_123",
    });
    assert.equal(keyRes.status, 200);
    assert.equal(keyRes.raw.toString("utf-8").includes("SECRET_TEST_KEY_123"), false);
    assert.equal(JSON.parse(keyRes.raw.toString("utf-8")).hasTrafficKey, true);
    assert.equal(fs.readFileSync(envFile, "utf-8").includes("DAEGU_TRAFFIC_API_KEY=SECRET_TEST_KEY_123"), true);

    // 3. 경로 탈출 차단 (URL 인코딩된 ../ 포함)
    const travRes = await dispatch(handler, "GET", "/assets/..%2F..%2Fbackend/package.json");
    assert.equal(travRes.status, 403);

    // 4. 프로필 등록 + 스냅샷 주입 → 알림 큐 drain + 이력 조회
    await dispatch(handler, "POST", "/profiles", {
      profileId: "p_pc",
      presetId: "beomeo_to_buk_am",
      departureTime: "07:40",
      targetArrivalTime: "08:15",
    });
    await dispatch(handler, "POST", "/dev/snapshot", {
      nowIso: "2026-12-10T22:10:00Z", // KST 07:10
      links: [{ linkId: "1500001900", roadName: "신천대로 수성교", speedKmh: 12, travelTimeSec: 3600 }],
      incidents: [
        {
          incidentId: "pc_inc_1",
          category: "CONSTRUCTION",
          severity: 5,
          locationText: "신천대로 수성교 부근",
          lat: 35.8624,
          lng: 128.6062,
          affectedLinkIds: ["1500001900"],
          isFullControl: true,
        },
      ],
    });

    const poll1 = JSON.parse((await dispatch(handler, "GET", "/notifications/poll")).raw.toString("utf-8"));
    assert.equal(poll1.notifications.length >= 1, true);
    const poll2 = JSON.parse((await dispatch(handler, "GET", "/notifications/poll")).raw.toString("utf-8"));
    assert.equal(poll2.notifications.length, 0);

    const history = JSON.parse((await dispatch(handler, "GET", "/alerts/p_pc")).raw.toString("utf-8"));
    assert.equal(history.alerts.length >= 1, true);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});
