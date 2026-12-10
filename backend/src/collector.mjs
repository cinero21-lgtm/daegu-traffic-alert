import { normalizeIncidents, normalizeTrafficLinks, collectWithFallback } from "./normalizer.mjs";

const DAEGU_LINKSPEED_URL = "https://apis.data.go.kr/6270000/service/rest1/linkspeed";
const DAEGU_INCIDENT_URL = "https://apis.data.go.kr/6270000/service/rest/inci/getInciList";

function requireEnv(env, key) {
  const value = env?.[key];
  if (!value || String(value).trim() === "") {
    throw new Error(`MISSING_API_KEY:${key}`);
  }
  return String(value).trim();
}

async function fetchJson(url, timeoutMs = 8000) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const res = await fetch(url, { signal: controller.signal });
    if (!res.ok) throw new Error(`HTTP_${res.status}`);
    return await res.json();
  } finally {
    clearTimeout(timer);
  }
}

/**
 * 실제 대구 교통소통/돌발/ITS API를 환경변수 키로 호출한다.
 * 키가 없으면 가짜 성공을 반환하지 않고 명확한 오류를 기록한다.
 */
export async function runLiveCollection(env = process.env, previousSnapshot = null) {
  const nowIso = new Date().toISOString();
  const fetchers = {
    daegu_linkspeed: async () => {
      const key = requireEnv(env, "DAEGU_TRAFFIC_API_KEY");
      const url = `${DAEGU_LINKSPEED_URL}?serviceKey=${encodeURIComponent(key)}&numOfRows=500&pageNo=1&returnType=json`;
      const payload = await fetchJson(url);
      return { links: normalizeTrafficLinks(payload, { source: "daegu_linkspeed", fetchedAt: nowIso }), incidents: [] };
    },
    daegu_incident: async () => {
      const key = requireEnv(env, "DAEGU_INCIDENT_API_KEY");
      const url = `${DAEGU_INCIDENT_URL}?serviceKey=${encodeURIComponent(key)}&numOfRows=200&pageNo=1&returnType=json`;
      const payload = await fetchJson(url);
      return { links: [], incidents: normalizeIncidents(payload, { source: "daegu_incident", fetchedAt: nowIso }) };
    },
  };

  if (env?.ITS_API_KEY) {
    fetchers.its_supplement = async () => {
      const url = `https://openapi.its.go.kr:9443/eventInfo?apiKey=${encodeURIComponent(env.ITS_API_KEY)}&type=all&eventType=all&getType=json`;
      const payload = await fetchJson(url);
      return { links: [], incidents: normalizeIncidents(payload, { source: "its_supplement", fetchedAt: nowIso }) };
    };
  }

  return collectWithFallback(fetchers, previousSnapshot, nowIso);
}
