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

  return { status, json: JSON.parse(Buffer.concat(chunks).toString("utf-8")) };
}

test("calendar API saves ICS URL securely, syncs today's routes, and purges stale day profiles", async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "daegu-cal-api-"));
  const store = new JsonStateStore(path.join(dir, "state.json"));
  const envObj = {};
  const envFile = path.join(dir, ".env");

  const sampleIcs = [
    "BEGIN:VCALENDAR",
    "VERSION:2.0",
    "BEGIN:VEVENT",
    "UID:cal_trip_1",
    "DTSTART;TZID=Asia/Seoul:20261211T140000",
    "DTEND;TZID=Asia/Seoul:20261211T150000",
    "SUMMARY:엑스코 미팅",
    "LOCATION:대구 북구 산격동 엑스코",
    "END:VEVENT",
    "END:VCALENDAR",
  ].join("\r\n");

  const handler = createRequestHandler({
    store,
    env: envObj,
    envFilePath: envFile,
    calendarCachePath: path.join(dir, "calendar-cache.json"),
    fetchIcsFn: async () => sampleIcs,
  });

  try {
    // 1. 어제 날짜 자동 등록 프로필 사전 삽입(정리 여부 검증)
    await store.upsertProfile({ profileId: "p_cal_2026-12-10_old", departureTime: "09:00" });

    // 2. ICS URL 저장 시 응답에 URL 비밀 토큰 미노출
    const cfg = await dispatch(handler, "POST", "/calendar/config", {
      icsUrl: "https://calendar.google.com/calendar/ical/secret-token/basic.ics",
    });
    assert.equal(cfg.status, 200);
    assert.equal(cfg.json.hasIcsUrl, true);
    assert.equal(JSON.stringify(cfg.json).includes("secret-token"), false);

    // 3. 동기화 실행 → 당일 자동 경로 생성 & 어제 프로필 정리 & 대시보드 조회 가능
    const syncRes = await dispatch(handler, "POST", "/calendar/sync", { targetDate: "2026-12-11" });
    assert.equal(syncRes.status, 200);
    assert.equal(syncRes.json.autoRoutes.length, 1);

    const autoId = syncRes.json.autoRoutes[0].profileId;
    const dashRes = await dispatch(handler, "GET", `/dashboard/${autoId}`);
    assert.equal(dashRes.status, 200);
    assert.equal(dashRes.json.isAutoRegistered, true);
    assert.equal(dashRes.json.displayArea, "수성구(범어동) → 대구 북구(산격·침산)");

    assert.equal((await store.listProfiles()).some((p) => p.profileId === "p_cal_2026-12-10_old"), false);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});
