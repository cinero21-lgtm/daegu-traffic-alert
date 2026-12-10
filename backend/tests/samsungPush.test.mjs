import test from "node:test";
import assert from "node:assert/strict";
import crypto from "node:crypto";
import { resetFcmTokenCacheForTest, sendSamsungFcmPush } from "../src/samsungPush.mjs";

test("sendSamsungFcmPush signs RS256 OAuth2 JWT and delivers FCM HTTP v1 payload", async () => {
  resetFcmTokenCacheForTest();
  const { privateKey } = crypto.generateKeyPairSync("rsa", {
    modulusLength: 2048,
    privateKeyEncoding: { type: "pkcs8", format: "pem" },
    publicKeyEncoding: { type: "spki", format: "pem" },
  });

  const saJson = JSON.stringify({
    project_id: "daegu-traffic-test",
    client_email: "fcm-sender@daegu-traffic-test.iam.gserviceaccount.com",
    private_key: privateKey,
  });

  const calls = [];
  const mockFetch = async (url, init) => {
    calls.push({ url, init });
    if (url.includes("oauth2.googleapis.com/token")) {
      return {
        ok: true,
        json: async () => ({ access_token: "ya29.test_token", expires_in: 3600 }),
      };
    }
    return {
      ok: true,
      json: async () => ({ name: "projects/daegu-traffic-test/messages/msg_999" }),
    };
  };

  const res = await sendSamsungFcmPush({
    samsungToken: "samsung_fcm_tok_xyz",
    env: { FIREBASE_SERVICE_ACCOUNT_JSON: saJson },
    fetchFn: mockFetch,
    fcmMessage: {
      data: { grade: "WARNING", messageOneLine: "교통량 급증으로 12분 지연" },
    },
  });

  assert.equal(res.sent, true);
  assert.equal(res.messageId, "projects/daegu-traffic-test/messages/msg_999");
  assert.equal(calls.length, 2);
  assert.match(calls[1].url, /fcm\.googleapis\.com\/v1\/projects\/daegu-traffic-test\/messages:send/);
  assert.equal(calls[1].init.headers.Authorization, "Bearer ya29.test_token");
});

test("sendSamsungFcmPush reports missing token or service account honestly", async () => {
  const noTok = await sendSamsungFcmPush({ samsungToken: "", env: {}, fcmMessage: { data: {} } });
  assert.equal(noTok.sent, false);
  assert.equal(noTok.reason, "MISSING_SAMSUNG_FCM_TOKEN");

  const noSa = await sendSamsungFcmPush({ samsungToken: "tok_123", env: {}, fcmMessage: { data: {} } });
  assert.equal(noSa.sent, false);
  assert.equal(noSa.reason, "MISSING_FIREBASE_SERVICE_ACCOUNT");
});
