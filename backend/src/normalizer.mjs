import { ALERT_RULES, CONGESTION_LEVEL, INCIDENT_CATEGORY } from "./constants.mjs";

/**
 * 공공데이터포털 및 ITS 응답에서 항목 배열을 일관되게 추출한다.
 * 단일 객체/null/빈 문자열 응답으로 인한 런타임 예외를 방지한다.
 */
export function extractItems(payload) {
  if (!payload || typeof payload !== "object") return [];
  const rawItems =
    payload?.response?.body?.items?.item ??
    payload?.response?.body?.items ??
    payload?.body?.items ??
    payload?.result ??
    payload?.items ??
    payload?.data ??
    payload;

  if (!rawItems || typeof rawItems !== "object") return [];
  if (Array.isArray(rawItems)) return rawItems.filter((x) => x && typeof x === "object");
  if (Array.isArray(rawItems.item)) return rawItems.item.filter((x) => x && typeof x === "object");
  if (rawItems.item && typeof rawItems.item === "object") return [rawItems.item];
  return Object.keys(rawItems).length > 0 ? [rawItems] : [];
}

function toFiniteNumber(val, fallback = null) {
  if (val === null || val === undefined || val === "") return fallback;
  const num = Number(val);
  return Number.isFinite(num) ? num : fallback;
}

function pickFirst(obj, keys, fallback = "") {
  for (const key of keys) {
    const value = obj?.[key];
    if (value !== undefined && value !== null && String(value).trim() !== "") {
      return value;
    }
  }
  return fallback;
}

function mapCongestion(rawStatus, speedKmh) {
  const text = String(rawStatus ?? "").trim();
  if (text === "01" || text.includes("원활")) return CONGESTION_LEVEL.SMOOTH;
  if (text === "02" || text.includes("서행")) return CONGESTION_LEVEL.SLOW;
  if (text === "03" || text.includes("지체") || text.includes("정체") || text.includes("혼잡")) {
    return CONGESTION_LEVEL.CONGESTED;
  }
  if (speedKmh !== null) {
    if (speedKmh >= 35) return CONGESTION_LEVEL.SMOOTH;
    if (speedKmh >= 20) return CONGESTION_LEVEL.SLOW;
    return CONGESTION_LEVEL.CONGESTED;
  }
  return CONGESTION_LEVEL.SLOW;
}

function mapIncidentCategory(rawType, title) {
  const code = String(rawType ?? "").trim().toLowerCase();
  const label = `${code} ${title ?? ""}`;
  if (code === "1" || code === "acc" || label.includes("사고") || label.includes("추돌")) {
    return INCIDENT_CATEGORY.ACCIDENT;
  }
  if (code === "2" || code === "cor" || label.includes("공사") || label.includes("작업")) {
    return INCIDENT_CATEGORY.CONSTRUCTION;
  }
  if (code === "3" || label.includes("행사")) return INCIDENT_CATEGORY.EVENT;
  if (code === "4" || code === "wea" || label.includes("기상") || label.includes("결빙") || label.includes("침수")) {
    return INCIDENT_CATEGORY.WEATHER;
  }
  if (label.includes("통제") || label.includes("차단") || label.includes("폐쇄")) {
    return INCIDENT_CATEGORY.CONTROL;
  }
  return INCIDENT_CATEGORY.OTHER;
}

/**
 * 대구 교통소통정보(신) / ITS 소통 응답을 normalized_links 스키마로 변환한다.
 */
export function normalizeTrafficLinks(payload, { source = "daegu_linkspeed", fetchedAt = new Date().toISOString() } = {}) {
  const items = extractItems(payload);
  const byLinkId = new Map();

  for (const raw of items) {
    const linkId = String(
      pickFirst(raw, ["linkId", "link_id", "stdLinkId", "LINK_ID", "linkNo"])
    ).trim();
    if (!linkId) continue;

    const rawSpeed = toFiniteNumber(pickFirst(raw, ["speed", "spd", "avgspeed", "prcsSpd", "SPEED"], null));
    const safeSpeed = rawSpeed !== null && rawSpeed > 0
      ? Math.max(rawSpeed, ALERT_RULES.MIN_SPEED_KMH)
      : null;

    const distanceM = toFiniteNumber(pickFirst(raw, ["distance", "dist", "linkLen", "DIST"], null));
    let travelTimeSec = toFiniteNumber(pickFirst(raw, ["travelTime", "trvlTime", "passTime"], null));

    if (travelTimeSec === null && distanceM !== null && safeSpeed !== null) {
      travelTimeSec = Math.round((distanceM / 1000 / safeSpeed) * 3600);
    }

    const roadName = String(
      pickFirst(raw, ["roadName", "roadNm", "sectionName", "secNm", "ROAD_NAME", "routeName"], "미확인 도로")
    ).trim();

    byLinkId.set(linkId, {
      linkId,
      startNodeId: String(pickFirst(raw, ["startNodeId", "start_node_id"], "")).trim() || null,
      endNodeId: String(pickFirst(raw, ["endNodeId", "end_node_id"], "")).trim() || null,
      roadName,
      speedKmh: safeSpeed,
      distanceM: distanceM !== null && distanceM > 0 ? distanceM : null,
      travelTimeSec: travelTimeSec !== null && travelTimeSec > 0 ? travelTimeSec : null,
      congestionLevel: mapCongestion(pickFirst(raw, ["trafficInfo", "congest", "grade", "status"], ""), safeSpeed),
      sourceUpdatedAt: String(pickFirst(raw, ["createdDate", "measTime", "regDate", "updatedAt"], fetchedAt)),
      fetchedAt,
      source,
    });
  }

  return Array.from(byLinkId.values());
}

/**
 * 대구 돌발 교통정보 조회 서비스(신)(15126267) 및 ITS 돌발 응답을 active_incidents 스키마로 변환한다.
 */
export function normalizeIncidents(payload, { source = "daegu_incident", fetchedAt = new Date().toISOString() } = {}) {
  const items = extractItems(payload);
  const byId = new Map();

  for (const raw of items) {
    const rawId = String(
      pickFirst(raw, ["inciId", "incidentId", "incidentid", "eventId", "id", "INCI_ID", "돌발ID"])
    ).trim();
    const detailType = String(pickFirst(raw, ["eventDetailType", "inciTitle", "incidentTitle", "incidenttitle", "title", "돌발제목"], "")).trim();
    const msgText = String(pickFirst(raw, ["message", "inciDesc", "incidentinfo"], "")).trim();
    const title = detailType && msgText && msgText !== detailType
      ? `${detailType} — ${msgText}`
      : (detailType || msgText);
    const locationText = String(
      pickFirst(raw, ["inciPlace", "location", "roadName", "돌발상황발생위치", "inciLoc"], "")
    ).trim();

    if (!rawId && !title && !locationText) continue;

    const lat = toFiniteNumber(pickFirst(raw, ["coordY", "coordy", "lat", "y", "latitude", "위도"], null));
    const lng = toFiniteNumber(pickFirst(raw, ["coordX", "coordx", "lng", "x", "longitude", "경도"], null));
    const rawSeverity = toFiniteNumber(pickFirst(raw, ["inciGrade", "grade", "troublegrade", "severity", "돌발등급"], 2), 2);
    const category = mapIncidentCategory(
      pickFirst(raw, ["inciType", "eventType", "incidentcodeInfoKo", "incidentcodeInfo", "type", "category", "돌발유형"], ""),
      `${title} ${locationText}`
    );

    const rawLinkField = String(pickFirst(raw, ["linkId", "stdLinkId", "표준노드링크정보"], "")).trim();
    const affectedLinkIds = rawLinkField
      ? rawLinkField.split(/[\s,;]+/).map((s) => s.trim()).filter(Boolean)
      : [];

    const startedAt = String(pickFirst(raw, ["startDate", "startdateFull", "inciStartTime", "시작일", "createdAt"], fetchedAt));
    const drc = String(pickFirst(raw, ["roadDrcType"], "")).trim();
    const fallbackId = `${locationText}_${drc}_${startedAt}_${lng ?? ""}_${lat ?? ""}`
      .replace(/\s+/g, "_")
      .slice(0, 64);
    const incidentId = `${source}_${rawId || fallbackId}`;
    const lanesBlockType = String(pickFirst(raw, ["lanesBlockType"], "")).trim();

    byId.set(incidentId, {
      incidentId,
      source,
      category,
      severity: Math.max(0, Math.min(5, Math.round(rawSeverity))),
      title: title || `${locationText} 돌발`,
      locationText: locationText || title,
      lat,
      lng,
      affectedLinkIds,
      isFullControl:
        category === INCIDENT_CATEGORY.CONTROL ||
        title.includes("전면 통제") ||
        title.includes("전면통제") ||
        lanesBlockType.includes("전면"),
      startedAt,
      expectedEndAt: pickFirst(raw, ["endDate", "enddateFull", "inciEndTime", "종료일"], null) || null,
      isActive: true,
      fetchedAt,
    });
  }

  return Array.from(byId.values());
}

/**
 * 대구광역시 교통종합정보 포털(car.daegu.go.kr) 정체구간 리스트를 normalized_links로 변환한다.
 */
export function normalizeDaeguPortalDelayLinks(payload, { source = "daegu_portal_delay", fetchedAt = new Date().toISOString() } = {}) {
  const items = extractItems(payload);
  const byId = new Map();
  items.forEach((raw, idx) => {
    const roadName = String(pickFirst(raw, ["sectionNm", "roadName", "roadNm"], "")).trim();
    if (!roadName) return;
    const distKm = toFiniteNumber(raw.dist, null);
    const pasngMin = toFiniteNumber(raw.linkPasngHr, null);
    let speedKmh = null;
    if (distKm != null && pasngMin != null && pasngMin > 0) {
      speedKmh = Math.max(ALERT_RULES.MIN_SPEED_KMH, Math.min(80, Math.round((distKm / pasngMin) * 60)));
    }
    const slug = roadName.replace(/[^가-힣a-zA-Z0-9]/g, "").slice(0, 24) || String(idx);
    const linkId = `dgp_${slug}_${idx}`;
    byId.set(linkId, {
      linkId,
      startNodeId: null,
      endNodeId: null,
      roadName,
      speedKmh,
      distanceM: distKm != null && distKm > 0 ? Math.round(distKm * 1000) : null,
      travelTimeSec: pasngMin != null && pasngMin > 0 ? Math.round(pasngMin * 60) : null,
      congestionLevel: mapCongestion(pickFirst(raw, ["sectionInfoCd", "sectionInfo"], "03"), speedKmh),
      sourceUpdatedAt: fetchedAt,
      fetchedAt,
      source,
    });
  });
  return Array.from(byId.values());
}

/**
 * 다중 API 수집 결과를 통합하고, 실패 소스가 있으면 직전 정상 데이터를 유지한 채 DEGRADED 상태를 기록한다.
 */
export async function collectWithFallback(fetchers, previousSnapshot = null, nowIso = new Date().toISOString()) {
  const entries = Object.entries(fetchers);
  const settled = await Promise.allSettled(entries.map(([, fn]) => fn()));

  const linkMap = new Map();
  const incidentMap = new Map();
  const sourceStatus = {};
  let failedCount = 0;

  entries.forEach(([name], idx) => {
    const res = settled[idx];
    if (res.status === "fulfilled") {
      sourceStatus[name] = { ok: true, error: null, updatedAt: nowIso };
      for (const link of res.value.links ?? []) linkMap.set(link.linkId, link);
      for (const inc of res.value.incidents ?? []) incidentMap.set(inc.incidentId, inc);
    } else {
      failedCount += 1;
      sourceStatus[name] = {
        ok: false,
        error: res.reason?.message ?? String(res.reason),
        updatedAt: previousSnapshot?.sourceStatus?.[name]?.updatedAt ?? null,
      };
    }
  });

  if (failedCount > 0 && previousSnapshot) {
    for (const prevLink of previousSnapshot.links ?? []) {
      if (!linkMap.has(prevLink.linkId)) linkMap.set(prevLink.linkId, prevLink);
    }
    for (const prevInc of previousSnapshot.incidents ?? []) {
      const fromFailedSource = sourceStatus[prevInc.source]?.ok === false;
      if (fromFailedSource && !incidentMap.has(prevInc.incidentId)) {
        incidentMap.set(prevInc.incidentId, prevInc);
      }
    }
  }

  const allFailed = failedCount === entries.length;
  return {
    status: failedCount === 0 ? "OK" : allFailed ? "OUTAGE" : "DEGRADED",
    fetchedAt: nowIso,
    lastHealthyAt: allFailed ? previousSnapshot?.lastHealthyAt ?? null : nowIso,
    failedCount,
    sourceStatus,
    links: Array.from(linkMap.values()),
    incidents: Array.from(incidentMap.values()),
  };
}
