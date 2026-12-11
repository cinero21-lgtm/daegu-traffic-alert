export const DEFAULT_COOLDOWN_MS = 15 * 60 * 1000;

export function haversineKm(lat1, lng1, lat2, lng2) {
  if (![lat1, lng1, lat2, lng2].every(Number.isFinite)) return null;
  const toRad = (d) => (d * Math.PI) / 180;
  const dLat = toRad(lat2 - lat1);
  const dLng = toRad(lng2 - lng1);
  const a =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(toRad(lat1)) * Math.cos(toRad(lat2)) * Math.sin(dLng / 2) ** 2;
  return Number((6371 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(Math.max(0, 1 - a)))).toFixed(1));
}

function classifyIncidentCard(inc) {
  const cat = String(inc?.category ?? "").toUpperCase();
  const title = String(inc?.title ?? "");
  if (cat === "ACCIDENT" || title.includes("사고") || title.includes("추돌")) {
    return { badge: "사고", severity: "danger" }; // 빨강
  }
  if (cat === "CONGESTION" || cat === "TRAFFIC_SURGE") {
    return { badge: "급정체", severity: "orange" }; // 주황
  }
  if (
    cat === "CONSTRUCTION" ||
    cat === "CONTROL" ||
    cat === "EVENT" ||
    cat === "WEATHER" ||
    title.includes("공사") ||
    title.includes("통제")
  ) {
    return { badge: "공사·통제", severity: "caution" }; // 노랑
  }
  return { badge: "공사·통제", severity: "caution" };
}

/**
 * 기존 공공데이터 API 정규화 스키마(normalizer.mjs: active_incidents, normalized_links)를
 * 직전 응답과 비교해 신규 돌발 또는 속도 급감(급정체)만 15분 쿨다운으로 추출한다.
 */
export function createRoadEventDetector({
  cooldownMs = DEFAULT_COOLDOWN_MS,
  nowFn = () => Date.now(),
  speedDropThresholdKmh = 12,
  suddenSlowCutoffKmh = 16,
} = {}) {
  const seenIncidentIds = new Set();
  const prevSpeedByLinkId = new Map();
  const cooldownUntilByKey = new Map();
  let initialized = false;

  function canEmit(dedupKey, nowMs) {
    const until = cooldownUntilByKey.get(dedupKey) ?? 0;
    if (nowMs < until) return false;
    cooldownUntilByKey.set(dedupKey, nowMs + cooldownMs);
    return true;
  }

  function processFeed(feed, userPos = { lat: 35.8714, lng: 128.6014 }, { initialImmediateLimit = 2 } = {}) {
    const nowMs = nowFn();
    const events = [];
    const incidents = Array.isArray(feed?.incidents) ? feed.incidents : [];
    const links = Array.isArray(feed?.links) ? feed.links : [];

    let emittedInitial = 0;
    for (const inc of incidents) {
      if (!inc || inc.isActive === false) continue;
      const id = String(inc.incidentId || `${inc.locationText}_${inc.title}`);
      const isNew = !seenIncidentIds.has(id);
      seenIncidentIds.add(id);

      // 첫 로딩 시에는 기존 활성 돌발 상위 2건까지 즉시 노출, 이후에는 신규만 노출
      if (initialized && !isNew) continue;
      if (!initialized && emittedInitial >= initialImmediateLimit) continue;
      if (!canEmit(`inc:${id}`, nowMs)) continue;

      emittedInitial += 1;
      const { badge, severity } = classifyIncidentCard(inc);
      const distKm =
        inc.lat != null && inc.lng != null ? haversineKm(userPos?.lat, userPos?.lng, inc.lat, inc.lng) : null;

      events.push({
        id: `ev_${id}`,
        dedupKey: `inc:${id}`,
        badge,
        severity,
        roadName: inc.locationText || "대구 주요 도로",
        summary: inc.title || `${badge} 이벤트 발생`,
        occurredAt: inc.startedAt || inc.fetchedAt || feed?.fetchedAt || new Date(nowMs).toISOString(),
        lat: inc.lat ?? null,
        lng: inc.lng ?? null,
        distanceKm: distKm,
        source: inc.source || "public_api",
      });
    }

    for (const link of links) {
      if (!link?.linkId || link.speedKmh == null) continue;
      const prevSpeed = prevSpeedByLinkId.get(link.linkId);
      const curSpeed = Number(link.speedKmh);
      prevSpeedByLinkId.set(link.linkId, curSpeed);

      if (!Number.isFinite(curSpeed)) continue;
      const droppedSignificantly =
        prevSpeed !== undefined && prevSpeed - curSpeed >= speedDropThresholdKmh && curSpeed <= suddenSlowCutoffKmh;
      const newlyCongested =
        prevSpeed !== undefined && prevSpeed > suddenSlowCutoffKmh && curSpeed <= suddenSlowCutoffKmh;
      const initialSevereCongestion = !initialized && link.congestionLevel === "CONGESTED" && curSpeed <= 13;

      if (!droppedSignificantly && !newlyCongested && !initialSevereCongestion) continue;
      const linkKey = `spd:${link.linkId}`;
      if (!canEmit(linkKey, nowMs)) continue;

      const deltaStr = prevSpeed !== undefined ? `${Math.round(prevSpeed)}→${Math.round(curSpeed)}km/h` : `${Math.round(curSpeed)}km/h`;
      events.push({
        id: `ev_${linkKey}_${nowMs}`,
        dedupKey: linkKey,
        badge: "급정체",
        severity: "orange",
        roadName: link.roadName || "대구 간선도로",
        summary: `차량 속도 급감 (${deltaStr}) · 극심한 정체 진입`,
        occurredAt: link.sourceUpdatedAt || link.fetchedAt || new Date(nowMs).toISOString(),
        lat: userPos?.lat ?? null,
        lng: userPos?.lng ?? null,
        distanceKm: 0,
        source: link.source || "public_api",
      });
    }

    initialized = true;
    return events;
  }

  function reset() {
    seenIncidentIds.clear();
    prevSpeedByLinkId.clear();
    cooldownUntilByKey.clear();
    initialized = false;
  }

  return {
    processFeed,
    reset,
    _state: () => ({
      initialized,
      seenIncidentCount: seenIncidentIds.size,
      trackedLinkCount: prevSpeedByLinkId.size,
      cooldownCount: cooldownUntilByKey.size,
    }),
  };
}
