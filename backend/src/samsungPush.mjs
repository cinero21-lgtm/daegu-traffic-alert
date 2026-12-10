import crypto from "node:crypto";
import fs from "node:fs";

const TOKEN_URI = "https://oauth2.googleapis.com/token";
const FCM_SCOPE = "https://www.googleapis.com/auth/firebase.messaging";

let cachedAccessToken = null;
let cachedExpiresAtMs = 0;

function base64Url(input) {
  return Buffer.from(input)
    .toString("base64")
    .replace(/=/g, "")
    .replace(/\+/g, "-")
    .replace(/\//g, "_");
}

/**
 * 환경변수 또는 파일 경로에서 Firebase Service Account JSON을 안전하게 로드한다.
 */
export function loadServiceAccount(env = process.env) {
  if (env?.FIREBASE_SERVICE_ACCOUNT_JSON) {
    try {
      const parsed = JSON.parse(env.FIREBASE_SERVICE_ACCOUNT_JSON);
      if (parsed.project_id && parsed.client_email && parsed.private_key) return parsed;
    } catch {
      return null;
    }
  }
  const saPath = env?.FIREBASE_SERVICE_ACCOUNT_PATH || env?.GOOGLE_APPLICATION_CREDENTIALS;
  if (!saPath || !fs.existsSync(saPath)) return null;
  try {
    const parsed = JSON.parse(fs.readFileSync(saPath, "utf-8"));
    if (parsed.project_id && parsed.client_email && parsed.private_key) return parsed;
  } catch {
    return null;
  }
  return null;
}

/**
 * RS256 JWT를 생성해 Google OAuth2 FCM Access Token을 발급받는다.
 */
export async function getFcmAccessToken(serviceAccount, fetchFn = fetch) {
  const nowSec = Math.floor(Date.now() / 1000);
  if (cachedAccessToken && Date.now() < cachedExpiresAtMs - 60_000) {
    return cachedAccessToken;
  }

  const header = base64Url(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claim = base64Url(
    JSON.stringify({
      iss: serviceAccount.client_email,
      scope: FCM_SCOPE,
      aud: TOKEN_URI,
      iat: nowSec,
      exp: nowSec + 3600,
    })
  );
  const signingInput = `${header}.${claim}`;
  const signer = crypto.createSign("RSA-SHA256");
  signer.update(signingInput);
  const signature = base64Url(signer.sign(serviceAccount.private_key));
  const assertion = `${signingInput}.${signature}`;

  const body = new URLSearchParams({
    grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
    assertion,
  });
  const res = await fetchFn(TOKEN_URI, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: body.toString(),
  });
  if (!res.ok) {
    throw new Error(`FCM_OAUTH_HTTP_${res.status}`);
  }
  const data = await res.json();
  cachedAccessToken = data.access_token;
  cachedExpiresAtMs = Date.now() + Number(data.expires_in ?? 3600) * 1000;
  return cachedAccessToken;
}

/**
 * 삼성폰(Android) FCM HTTP v1 API로 High-Priority Data-Only 알림을 전송한다.
 */
export async function sendSamsungFcmPush({
  fcmMessage,
  samsungToken,
  env = process.env,
  fetchFn = fetch,
}) {
  const targetToken = samsungToken || fcmMessage?.token;
  if (!targetToken || targetToken === "pc_desktop_local") {
    return { sent: false, reason: "MISSING_SAMSUNG_FCM_TOKEN" };
  }
  const sa = loadServiceAccount(env);
  if (!sa) {
    return { sent: false, reason: "MISSING_FIREBASE_SERVICE_ACCOUNT" };
  }

  const accessToken = await getFcmAccessToken(sa, fetchFn);
  const endpoint = `https://fcm.googleapis.com/v1/projects/${sa.project_id}/messages:send`;

  const payload = {
    message: {
      token: targetToken,
      android: fcmMessage.android ?? { priority: "high", ttl: "300s" },
      data: fcmMessage.data ?? {},
    },
  };

  const res = await fetchFn(endpoint, {
    method: "POST",
    headers: {
      Authorization: `Bearer ${accessToken}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify(payload),
  });
  const json = await res.json().catch(() => ({}));
  if (!res.ok) {
    throw new Error(`FCM_SEND_HTTP_${res.status}:${json?.error?.message ?? "ERROR"}`);
  }
  return { sent: true, messageId: json.name ?? null };
}

export function resetFcmTokenCacheForTest() {
  cachedAccessToken = null;
  cachedExpiresAtMs = 0;
}
