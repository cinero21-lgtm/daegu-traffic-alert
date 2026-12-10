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

test("/route/search finds live shortest-time route and /route/register persists monitored profile", async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "daegu-route-api-"));
  const store = new JsonStateStore(path.join(dir, "state.json"));
  const handler = createRequestHandler({ store, env: {}, envFilePath: path.join(dir, ".env") });

  try {
    // 실시간 스냅샷 시드
    await store.saveSnapshot({
      status: "OK",
      fetchedAt: "2026-12-10T17:00:00Z",
      lastHealthyAt: "2026-12-10T17:00:00Z",
      links: [
        { linkId: "R1", startNodeId: "1500000100", endNodeId: "N_X", roadName: "신천대로", speedKmh: 50, travelTimeSec: 600 },
        { linkId: "R2", startNodeId: "N_X", endNodeId: "1540020901", roadName: "유통단지로", speedKmh: 45, travelTimeSec: 420 },
      ],
      incidents: [],
    });

    const search = await dispatch(handler, "POST", "/route/search", {
      originText: "범어동",
      destinationText: "엑스코",
      departureTime: "08:00",
    });
    assert.equal(search.status, 200);
    assert.equal(search.json.ok, true);
    assert.equal(search.json.fastest.estimatedMin, 17);
    assert.equal(search.json.etaHm, "08:17");

    const reg = await dispatch(handler, "POST", "/route/register", search.json);
    assert.equal(reg.status, 200);
    assert.equal(reg.json.profileId, "p_nav_buk_exco");

    const dash = await dispatch(handler, "GET", "/dashboard/p_nav_buk_exco");
    assert.equal(dash.status, 200);
    assert.equal(dash.json.displayArea, "수성구(범어동·범어네거리) → 북구(엑스코·유통단지)");
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});
