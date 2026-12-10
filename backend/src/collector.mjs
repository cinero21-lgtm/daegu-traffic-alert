import { normalizeIncidents, normalizeTrafficLinks, collectWithFallback } from "./normalizer.mjs";

const DAEGU_LINKSPEED_URL = "https://apis.data.go.kr/6270000/service/rest1/linkspeed";
const DAEGU_INCIDENT_URL = "https://apis.data.go.kr/6270000/service/rest/inci/getInciList";
const DAEGU_BBOX = "minX=128.450000&maxX=128.780000&minY=35.750000&maxY=35.980000";

function requireEnv(env, key) {
  const value = env?.[key];
  if (!value || String(value).trim() === "") {
    throw new Error(`MISSING_API_KEY:${key}`);
  }
  return String(value).trim();
}

function assertHeaderOk(payload) {
  const header = payload?.response?.header ?? payload?.header;
  if (!header) return;
  const code = String(header.resultCode ?? "").trim();
  if (code && code !== "0" && code !== "00") {
    throw new Error(`API_CODE_${code}:${header.resultMsg ?? "ERROR"}`);
  }
}

async function fetchJson(url, timeoutMs = 20000) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const res = await fetch(url, { signal: controller.signal });
    if (!res.ok) throw new Error(`HTTP_${res.status}`);
    const data = await res.json();
    assertHeaderOk(data);
    return data;
  } finally {
    clearTimeout(timer);
  }
}

/**
 * 실제 대구 교통소통/돌발/ITS(소통+돌발) API를 환경변수 키로 호출한다.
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
    const itsKey = encodeURIComponent(String(env.ITS_API_KEY).trim());
    fetchers.its_traffic = async () => {
      const url = `https://openapi.its.go.kr:9443/trafficInfo?apiKey=${itsKey}&type=all&${DAEGU_BBOX}&getType=json`;
      const payload = await fetchJson(url);
      return { links: normalizeTrafficLinks(payload, { source: "its_traffic", fetchedAt: nowIso }), incidents: [] };
    };
    fetchers.its_event = async () => {
      const url = `https://openapi.its.go.kr:9443/eventInfo?apiKey=${itsKey}&type=all&eventType=all&${DAEGU_BBOX}&getType=json`;
      const payload = await fetchJson(url);
      return { links: [], incidents: normalizeIncidents(payload, { source: "its_event", fetchedAt: nowIso }) };
    };
  }

  return collectWithFallback(fetchers, previousSnapshot, nowIso);
}
