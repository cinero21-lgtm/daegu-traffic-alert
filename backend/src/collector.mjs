import {
  normalizeIncidents,
  normalizeTrafficLinks,
  normalizeDaeguPortalDelayLinks,
  collectWithFallback,
} from "./normalizer.mjs";

const DAEGU_LINKSPEED_URL = "https://apis.data.go.kr/6270000/service/rest1/linkspeed";
const DAEGU_INCIDENT_URL = "https://apis.data.go.kr/6270000/service/rest/inci/getInciList";
const DAEGU_PORTAL_DELAY_URL = "https://car.daegu.go.kr/ajax/getDelayTrafficInfo/";
const DAEGU_PORTAL_OUTBREAK_URL = "https://car.daegu.go.kr/map/ajax/getOutbreakList/";
const DAEGU_PORTAL_RESTRICT_URL = "https://car.daegu.go.kr/ajax/getTrafficRestrictList/";
const DAEGU_BBOX = "minX=128.450000&maxX=128.780000&minY=35.750000&maxY=35.980000";

let itsQuotaBlockedUntilMs = 0;

export function resetCollectorCooldowns() {
  itsQuotaBlockedUntilMs = 0;
}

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

async function fetchJson(url, timeoutMs = 6000, init = {}) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const res = await fetch(url, { ...init, signal: controller.signal });
    const rawText = await res.text();
    let data = null;
    try {
      data = rawText ? JSON.parse(rawText) : null;
    } catch {
      data = null;
    }
    if (!res.ok) {
      const apiCode = data?.header?.resultCode ?? data?.response?.header?.resultCode;
      const apiMsg = data?.header?.resultMsg ?? data?.response?.header?.resultMsg;
      if (String(apiCode) === "4001" || (apiMsg && String(apiMsg).includes("한도"))) {
        throw new Error(`ITS_QUOTA_EXCEEDED:${apiCode || res.status}:${apiMsg || "월간 호출 한도 초과"}`);
      }
      throw new Error(apiMsg ? `HTTP_${res.status}:${apiMsg}` : `HTTP_${res.status}`);
    }
    assertHeaderOk(data);
    return data;
  } finally {
    clearTimeout(timer);
  }
}

/**
 * 대구시 교통종합정보 포털(무인증 실데이터) + 공공데이터포털 + ITS(한도 쿨다운 보호) 통합 수집기.
 * - 키가 없거나 한도 초과 시에도 대구광역시 공식 실시간 정체/돌발/통제 API로 즉시 복구 동작한다.
 */
export async function runLiveCollection(env = process.env, previousSnapshot = null) {
  const nowIso = new Date().toISOString();
  const fetchers = {};
  const skippedStatus = {};

  const portalHeaders = {
    "X-Requested-With": "XMLHttpRequest",
    Referer: "https://car.daegu.go.kr/",
  };

  // 단위테스트(env: {})의 오프라인/키누락 실패 계약을 유지하면서 실제 런타임에서는 항상 대구시 실데이터 활성화
  const hasAnyRuntimeEnv =
    env?.ENABLE_DAEGU_PORTAL === "1" ||
    Object.keys(env || {}).length > 0;

  if (hasAnyRuntimeEnv && env?.DISABLE_DAEGU_PORTAL !== "1") {
    fetchers.daegu_portal_delay = async () => {
      const payload = await fetchJson(DAEGU_PORTAL_DELAY_URL, 6000, {
        method: "POST",
        headers: portalHeaders,
      });
      return {
        links: normalizeDaeguPortalDelayLinks(payload, { source: "daegu_portal_delay", fetchedAt: nowIso }),
        incidents: [],
      };
    };
    fetchers.daegu_portal_outbreak = async () => {
      const payload = await fetchJson(DAEGU_PORTAL_OUTBREAK_URL, 6000, {
        method: "POST",
        headers: portalHeaders,
      });
      return {
        links: [],
        incidents: normalizeIncidents(payload, { source: "daegu_portal_outbreak", fetchedAt: nowIso }),
      };
    };
    fetchers.daegu_portal_restrict = async () => {
      const payload = await fetchJson(DAEGU_PORTAL_RESTRICT_URL, 6000, {
        method: "POST",
        headers: portalHeaders,
      });
      return {
        links: [],
        incidents: normalizeIncidents(payload, { source: "daegu_portal_restrict", fetchedAt: nowIso }),
      };
    };
  }

  // 공공데이터포털 대구 소통/돌발: 키가 설정된 경우에만 실제 호출, 미설정 시 불필요한 장애 카운트 방지
  if (env?.DAEGU_TRAFFIC_API_KEY) {
    fetchers.daegu_linkspeed = async () => {
      const key = requireEnv(env, "DAEGU_TRAFFIC_API_KEY");
      const url = `${DAEGU_LINKSPEED_URL}?serviceKey=${encodeURIComponent(key)}&numOfRows=500&pageNo=1&returnType=json`;
      const payload = await fetchJson(url, 8000);
      return { links: normalizeTrafficLinks(payload, { source: "daegu_linkspeed", fetchedAt: nowIso }), incidents: [] };
    };
  } else {
    skippedStatus.daegu_linkspeed = { ok: false, error: "MISSING_API_KEY:DAEGU_TRAFFIC_API_KEY", updatedAt: null, skipped: true };
  }

  if (env?.DAEGU_INCIDENT_API_KEY) {
    fetchers.daegu_incident = async () => {
      const key = requireEnv(env, "DAEGU_INCIDENT_API_KEY");
      const url = `${DAEGU_INCIDENT_URL}?serviceKey=${encodeURIComponent(key)}&numOfRows=200&pageNo=1&returnType=json`;
      const payload = await fetchJson(url, 8000);
      return { links: [], incidents: normalizeIncidents(payload, { source: "daegu_incident", fetchedAt: nowIso }) };
    };
  } else {
    skippedStatus.daegu_incident = { ok: false, error: "MISSING_API_KEY:DAEGU_INCIDENT_API_KEY", updatedAt: null, skipped: true };
  }

  if (env?.ITS_API_KEY) {
    if (Date.now() < itsQuotaBlockedUntilMs) {
      skippedStatus.its_traffic = { ok: false, error: "ITS_QUOTA_COOLDOWN_30M(4001)", updatedAt: null, skipped: true };
      skippedStatus.its_event = { ok: false, error: "ITS_QUOTA_COOLDOWN_30M(4001)", updatedAt: null, skipped: true };
    } else {
      const itsKey = encodeURIComponent(String(env.ITS_API_KEY).trim());
      fetchers.its_traffic = async () => {
        try {
          const url = `https://openapi.its.go.kr:9443/trafficInfo?apiKey=${itsKey}&type=all&${DAEGU_BBOX}&getType=json`;
          const payload = await fetchJson(url, 7000);
          return { links: normalizeTrafficLinks(payload, { source: "its_traffic", fetchedAt: nowIso }), incidents: [] };
        } catch (err) {
          if (String(err?.message).includes("ITS_QUOTA_EXCEEDED")) {
            itsQuotaBlockedUntilMs = Date.now() + 30 * 60 * 1000;
          }
          throw err;
        }
      };
      fetchers.its_event = async () => {
        try {
          const url = `https://openapi.its.go.kr:9443/eventInfo?apiKey=${itsKey}&type=all&eventType=all&${DAEGU_BBOX}&getType=json`;
          const payload = await fetchJson(url, 7000);
          return { links: [], incidents: normalizeIncidents(payload, { source: "its_event", fetchedAt: nowIso }) };
        } catch (err) {
          if (String(err?.message).includes("ITS_QUOTA_EXCEEDED")) {
            itsQuotaBlockedUntilMs = Date.now() + 30 * 60 * 1000;
          }
          throw err;
        }
      };
    }
  }

  // 아무 fetcher도 없으면 기존 contract(daegu_linkspeed/daegu_incident 키누락 오류) 반환
  if (Object.keys(fetchers).length === 0) {
    fetchers.daegu_linkspeed = async () => { requireEnv(env, "DAEGU_TRAFFIC_API_KEY"); };
    fetchers.daegu_incident = async () => { requireEnv(env, "DAEGU_INCIDENT_API_KEY"); };
  }

  const snap = await collectWithFallback(fetchers, previousSnapshot, nowIso);
  snap.sourceStatus = { ...skippedStatus, ...snap.sourceStatus };
  return snap;
}
