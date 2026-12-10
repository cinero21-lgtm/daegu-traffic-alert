import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { PassThrough } from "node:stream";
import { JsonStateStore } from "../src/stateStore.mjs";
import { createRequestHandler } from "../src/server.mjs";

async function getRaw(handler, url) {
  const req = new PassThrough();
  req.method = "GET";
  req.url = url;
  req.headers = {};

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
  req.end();
  await Promise.all([pending, done]);
  return { status, body: Buffer.concat(chunks) };
}

test("backend serves desktop T-800 HTML, CSS, JS, and PNG assets cleanly", async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "daegu-ui-"));
  const store = new JsonStateStore(path.join(dir, "state.json"));
  const handler = createRequestHandler({ store, env: {} });

  try {
    const html = await getRaw(handler, "/");
    assert.equal(html.status, 200);
    assert.equal(html.body.toString("utf-8").includes("DAEGU TRAFFIC ALERT"), true);

    const css = await getRaw(handler, "/web/styles.css");
    assert.equal(css.status, 200);
    assert.equal(css.body.toString("utf-8").includes("#0b0e13"), true);

    const js = await getRaw(handler, "/web/app.js");
    assert.equal(js.status, 200);

    const img = await getRaw(handler, "/assets/bg_dashboard_t800.png");
    assert.equal(img.status, 200);
    assert.ok(img.body.length > 10000);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});
