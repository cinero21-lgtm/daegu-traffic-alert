import { ALERT_RULES, GRADES, GRADE_THRESHOLDS, INCIDENT_CATEGORY } from "./constants.mjs";
import { isIncidentOnRoute } from "./geo.mjs";

const GRADE_RANK = Object.freeze({
  [GRADES.NORMAL]: 0,
  [GRADES.CAUTION]: 1,
  [GRADES.WARNING]: 2,
  [GRADES.DANGER]: 3,
});

const CATEGORY_KO = Object.freeze({
  [INCIDENT_CATEGORY.ACCIDENT]: "사고",
  [INCIDENT_CATEGORY.CONSTRUCTION]: "도로 공사",
  [INCIDENT_CATEGORY.EVENT]: "행사",
  [INCIDENT_CATEGORY.WEATHER]: "기상 악화",
  [INCIDENT_CATEGORY.CONTROL]: "도로 통제",
  [INCIDENT_CATEGORY.OTHER]: "돌발 상황",
});

/**
 * 경로상 소통 속도 및 돌발 상황을 바탕으로 핵심 지연 원인 태그를 판별한다.
 * - CONSTRUCTION / ACCIDENT / CONTROL / WEATHER / EVENT: 경로 반경 돌발 우선
 * - TRAFFIC_SURGE: 경로 링크 다수 정체 또는 평균 속도 18km/h 이하 / +10분 이상 급증
 * - CONGESTION: 도로 혼잡(서행·지체)
 */
export function classifyCauseTag({ primaryIncident, congestedLinks, avgSpeedKmh, deltaMin }) {
  if (primaryIncident) return primaryIncident.category;
  if (deltaMin >= GRADE_THRESHOLDS.WARNING_MIN_DELTA || (avgSpeedKmh !== null && avgSpeedKmh <= 18) || congestedLinks.length >= 2) {
    return "TRAFFIC_SURGE";
  }
  if (deltaMin >= GRADE_THRESHOLDS.CAUTION_MIN_DELTA || congestedLinks.length >= 1) {
    return "CONGESTION";
  }
  return "CLEAR";
}

/** 등급 우선순위 비교를 위한 정수 순위를 반환한다. */
export function gradeRank(grade) {
  return GRADE_RANK[grade] ?? 0;
}

/** 'HH:MM' 문자열을 하루 기준 분(0~1439)으로 변환한다. */
export function parseHmToMin(hm) {
  const [hStr, mStr] = String(hm ?? "00:00").split(":");
  const h = Number(hStr);
  const m = Number(mStr);
  if (!Number.isFinite(h) || !Number.isFinite(m)) return 0;
  return ((h * 60 + m) % 1440 + 1440) % 1440;
}

/** 하루 기준 분을 'HH:MM' 문자열로 포맷한다. */
export function formatMinToHm(totalMin) {
  const norm = ((Math.round(totalMin) % 1440) + 1440) % 1440;
  const h = String(Math.floor(norm / 60)).padStart(2, "0");
  const m = String(norm % 60).padStart(2, "0");
  return `${h}:${m}`;
}

/** 출발 권장 시각 역산: 도착 희망 시각 - 현재 예상 소요 - 여유분 */
export function computeRecommendedDeparture(targetArrivalHm, estimatedDurationMin, bufferMin = 5) {
  const arrivalMin = parseHmToMin(targetArrivalHm);
  const leaveMin = arrivalMin - Math.round(estimatedDurationMin) - Math.round(bufferMin);
  return formatMinToHm(leaveMin);
}

/** 지연분과 통제 여부에 따라 알림 등급을 산출한다. */
export function classifyGrade(deltaMin, hasFullControl = false) {
  if (hasFullControl || deltaMin >= GRADE_THRESHOLDS.DANGER_MIN_DELTA) return GRADES.DANGER;
  if (deltaMin >= GRADE_THRESHOLDS.WARNING_MIN_DELTA) return GRADES.WARNING;
  if (deltaMin >= GRADE_THRESHOLDS.CAUTION_MIN_DELTA) return GRADES.CAUTION;
  return GRADES.NORMAL;
}

/**
 * 단일 경로의 현재 예상 소요시간, 매칭 돌발, 등급, 데이터 완성도를 계산한다.
 */
export function evaluateRoute(route, linksById, incidents, baselineMin) {
  const linkIds = route?.linkIds ?? [];
  const totalLinks = Math.max(1, linkIds.length);
  const perLinkBaselineSec = (baselineMin * 60) / totalLinks;

  let measuredCount = 0;
  let totalSec = 0;
  let speedSum = 0;
  let speedCount = 0;
  let slowestLink = null;
  const congestedSegments = [];

  for (const id of linkIds) {
    const link = linksById.get(id);
    if (link && link.travelTimeSec != null) {
      measuredCount += 1;
      totalSec += link.travelTimeSec;
      if (link.speedKmh != null) {
        speedSum += link.speedKmh;
        speedCount += 1;
      }
      if (link.congestionLevel === "CONGESTED" || link.congestionLevel === "SLOW" || (link.speedKmh != null && link.speedKmh < 25)) {
        congestedSegments.push({
          linkId: link.linkId,
          roadName: link.roadName,
          speedKmh: link.speedKmh,
          congestionLevel: link.congestionLevel,
        });
      }
      if (!slowestLink || (link.speedKmh ?? 999) < (slowestLink.speedKmh ?? 999)) {
        slowestLink = link;
      }
    } else {
      totalSec += perLinkBaselineSec;
    }
  }

  // ITS 링크 ID가 비어있거나 키 만료 시에도 대구시 교통포털 정체구간(도로명 키워드)과 매칭
  if (measuredCount === 0 && linksById.size > 0) {
    const hints = new Set(
      `${route?.displayArea ?? ""} ${(route?.waypoints ?? []).map((w) => w.name || "").join(" ")}`
        .replace(/[()→⇄·\-_,]/g, " ")
        .split(/\s+/)
        .map((s) => s.trim())
        .filter((s) => s.length >= 2 && !["북구", "수성구", "동구", "서구", "남구", "중구", "대구", "경로", "방면", "우회", "신천대로"].includes(s))
    );
    for (const link of linksById.values()) {
      if (!link?.roadName) continue;
      const hit = Array.from(hints).some((h) => link.roadName.includes(h));
      if (!hit) continue;
      measuredCount += 1;
      if (link.speedKmh != null) {
        speedSum += link.speedKmh;
        speedCount += 1;
      }
      if (link.congestionLevel === "CONGESTED" || link.congestionLevel === "SLOW" || (link.speedKmh != null && link.speedKmh < 25)) {
        congestedSegments.push({
          linkId: link.linkId,
          roadName: link.roadName,
          speedKmh: link.speedKmh,
          congestionLevel: link.congestionLevel,
        });
      }
      if (!slowestLink || (link.speedKmh ?? 999) < (slowestLink.speedKmh ?? 999)) {
        slowestLink = link;
      }
    }
    if (congestedSegments.length > 0) {
      totalSec = Math.round(totalSec * (1 + Math.min(0.45, congestedSegments.length * 0.12)));
    }
  }

  const avgSpeedKmh = speedCount > 0 ? Math.round(speedSum / speedCount) : null;

  const matchedIncidents = (incidents ?? [])
    .filter((inc) => inc.isActive !== false && isIncidentOnRoute(inc, route, ALERT_RULES.INCIDENT_RADIUS_METERS))
    .sort((a, b) => (b.severity ?? 0) - (a.severity ?? 0));

  const hasFullControl = matchedIncidents.some((inc) => inc.isFullControl);
  // 돌발 심각도에 따른 최소 보정 가산(소통 API 반영 지연을 보완)
  const incidentPenaltyMin = matchedIncidents.reduce((acc, inc) => {
    if (inc.isFullControl) return Math.max(acc, 20);
    if ((inc.severity ?? 0) >= 4) return Math.max(acc, 10);
    if ((inc.severity ?? 0) >= 3) return Math.max(acc, 5);
    return acc;
  }, 0);

  const linkDurationMin = Math.round(totalSec / 60);
  const speedProbeMin =
    route?.useSpeedProbe && avgSpeedKmh !== null && avgSpeedKmh < 26
      ? Math.round(baselineMin * (26 / Math.max(8, avgSpeedKmh)))
      : baselineMin;
  const estimatedMin = Math.max(linkDurationMin, speedProbeMin, baselineMin + incidentPenaltyMin);
  const deltaMin = Math.max(0, estimatedMin - baselineMin);
  const grade = classifyGrade(deltaMin, hasFullControl);
  const causeTag = classifyCauseTag({
    primaryIncident: matchedIncidents[0] ?? null,
    congestedLinks: congestedSegments,
    avgSpeedKmh,
    deltaMin,
  });

  return {
    routeId: route.routeId,
    type: route.type,
    estimatedMin,
    deltaMin,
    grade,
    causeTag,
    avgSpeedKmh,
    congestedSegments,
    hasFullControl,
    matchedIncidents,
    primaryCauseIncident: matchedIncidents[0] ?? null,
    slowestRoadName: slowestLink?.roadName ?? route.displayArea ?? "등록 경로",
    completeness: linkIds.length === 0 ? 0 : Number((measuredCount / linkIds.length).toFixed(2)),
  };
}

/**
 * '어디서, 무엇 때문에, 몇 분 지연, 그래서 몇 분 일찍' 순서의 1줄 문구를 생성한다.
 */
export function formatOneLineAlert({
  grade,
  causeTag,
  avgSpeedKmh,
  primaryDeltaMin,
  deltaMin,
  recommendedLeaveAt,
  baselineDepartureHm,
  primaryIncident,
  slowestRoadName,
  recommendedRouteType,
  isResolved = false,
  isImmediate = false,
}) {
  if (isResolved) {
    const where = primaryIncident?.locationText || slowestRoadName || "출퇴근 경로";
    if (isImmediate) {
      return `${where} 정체가 풀렸습니다. 현재 원활하게 주행 가능합니다.`;
    }
    return `${where} 정체가 풀렸습니다. 평소대로 ${baselineDepartureHm}에 출발하세요.`;
  }

  const where = primaryIncident?.locationText || slowestRoadName || "주요 구간";
  const speedInfo = avgSpeedKmh != null ? `(${avgSpeedKmh}km/h)` : "";
  const what = primaryIncident
    ? CATEGORY_KO[primaryIncident.category] ?? "돌발"
    : causeTag === "TRAFFIC_SURGE"
      ? `차량 교통량 급증${speedInfo}`
      : grade === GRADES.NORMAL
        ? "소통 원활"
        : `차량 도로 혼잡${speedInfo}`;

  const mainDelay = primaryDeltaMin ?? deltaMin;
  if (recommendedRouteType === "ALT_B" && mainDelay > 0) {
    if (isImmediate) {
      return `${where} ${what}로 주 경로 ${mainDelay}분 지연 — 우회(B) 이용을 권장합니다.`;
    }
    if (deltaMin <= 0) {
      return `${where} ${what}로 주 경로 ${mainDelay}분 지연, 우회(B)로 ${recommendedLeaveAt}에 출발하세요.`;
    }
    return `${where} ${what}로 주 경로 ${mainDelay}분 지연, ${deltaMin}분 일찍 ${recommendedLeaveAt}에 우회(B)로 출발하세요.`;
  }

  if (grade === GRADES.NORMAL || deltaMin <= 0) {
    if (isImmediate) {
      return `${where} 소통 원활, 지연 없음. 바로 운행 가능합니다.`;
    }
    return `${where} 소통 원활, 지연 없음. 평소대로 ${baselineDepartureHm}에 출발하세요.`;
  }

  if (isImmediate) {
    return `${where} ${what}로 평소보다 ${deltaMin}분 지연 — 우회 또는 여유 주행하세요.`;
  }
  return `${where} ${what}로 평소보다 ${deltaMin}분 지연, ${deltaMin}분 일찍 ${recommendedLeaveAt}에 출발하세요.`;
}

/**
 * 프로필 기준 경로 A/B 비교 및 알림 발송/쿨다운/조용한 시간/해소/복구 판정을 수행한다.
 */
export function evaluateProfile({
  profile,
  routeA,
  routeB,
  snapshot,
  previousState = null,
  alertLogsByKey = new Map(),
  nowIso = new Date().toISOString(),
  currentHm = null,
}) {
  const linksById = new Map((snapshot?.links ?? []).map((l) => [l.linkId, l]));
  const baselineMin = profile.baselineDurationMin ?? 40;
  const isImmediate = profile.watchMode === "IMMEDIATE" || Boolean(profile.activeNavigation);
  const depHm = profile.departureTime || "08:00";
  const evalA = evaluateRoute(routeA, linksById, snapshot?.incidents ?? [], baselineMin);
  const evalB = routeB ? evaluateRoute(routeB, linksById, snapshot?.incidents ?? [], baselineMin) : null;

  const recommended =
    evalB && evalB.estimatedMin + 2 < evalA.estimatedMin && !evalB.hasFullControl ? evalB : evalA;

  const targetArrivalHm = isImmediate
    ? null
    : (profile.targetArrivalTime ||
      formatMinToHm(parseHmToMin(depHm) + baselineMin + (profile.bufferMin ?? 5)));

  const recommendedLeaveAt = isImmediate
    ? "지금 출발"
    : computeRecommendedDeparture(
        targetArrivalHm,
        recommended.estimatedMin,
        profile.bufferMin ?? 5
      );

  const nowMs = Date.parse(nowIso);
  const fetchedMs = Date.parse(snapshot?.lastHealthyAt ?? snapshot?.fetchedAt ?? nowIso);
  const freshnessMin = Math.max(0, Math.floor((nowMs - fetchedMs) / 60000));
  const freshnessState =
    snapshot?.status === "OUTAGE" || freshnessMin >= ALERT_RULES.FRESHNESS_STALE_MIN
      ? "STALE"
      : freshnessMin >= ALERT_RULES.FRESHNESS_WARN_MIN
        ? "WARN"
        : "FRESH";

  const quietActive = Boolean(profile.quietModeEnabled || profile.holidayPause);
  const alertsToSend = [];
  const nextAlertLogs = [];

  // 1) API 장애 → 정상 복구 알림
  if (previousState?.apiStatus === "OUTAGE" && snapshot?.status === "OK") {
    alertsToSend.push({
      alertKey: `${profile.profileId}_SYSTEM_RECOVERED`,
      alertType: "SYSTEM_RECOVERED",
      grade: GRADES.NORMAL,
      deltaMin: recommended.deltaMin,
      recommendedLeaveAt,
      messageOneLine: "[복구] 대구 교통 데이터 연결이 정상 복구되었습니다.",
    });
  }

  // 2) 돌발 즉시 / 등급 상승 / 15분 쿨다운 판정 (+ 즉시 운행 중 정체 급증 직접 경보)
  const primaryInc = evalA.primaryCauseIncident || recommended.primaryCauseIncident;
  if (primaryInc) {
    const incKey = `${profile.profileId}_${primaryInc.incidentId}`;
    const prevLog = alertLogsByKey.get(incKey);
    const prevRank = gradeRank(prevLog?.grade ?? GRADES.NORMAL);
    const curRank = gradeRank(evalA.grade);
    const elapsedMin = prevLog ? (nowMs - Date.parse(prevLog.lastSentAt)) / 60000 : Infinity;

    const shouldSendIncident =
      curRank >= gradeRank(GRADES.CAUTION) &&
      (!prevLog || curRank > prevRank || elapsedMin >= ALERT_RULES.COOLDOWN_MINUTES);

    const allowedByQuiet = !quietActive || evalA.grade === GRADES.DANGER;

    if (shouldSendIncident && allowedByQuiet) {
      const msg = formatOneLineAlert({
        grade: evalA.grade,
        causeTag: evalA.causeTag,
        avgSpeedKmh: evalA.avgSpeedKmh,
        primaryDeltaMin: evalA.deltaMin,
        deltaMin: recommended.deltaMin,
        recommendedLeaveAt,
        baselineDepartureHm: depHm,
        primaryIncident: primaryInc,
        slowestRoadName: evalA.slowestRoadName,
        recommendedRouteType: recommended.type,
        isImmediate,
      });
      const entry = {
        alertKey: incKey,
        profileId: profile.profileId,
        alertType: "INCIDENT",
        incidentId: primaryInc.incidentId,
        grade: evalA.grade,
        deltaMin: recommended.deltaMin,
        recommendedLeaveAt,
        messageOneLine: msg,
        lastSentAt: nowIso,
      };
      alertsToSend.push(entry);
      nextAlertLogs.push(entry);
    }
  } else if (isImmediate && gradeRank(evalA.grade) >= gradeRank(GRADES.CAUTION)) {
    const liveKey = `${profile.profileId}_LIVE_${evalA.causeTag}`;
    const prevLog = alertLogsByKey.get(liveKey);
    const prevRank = gradeRank(prevLog?.grade ?? GRADES.NORMAL);
    const curRank = gradeRank(evalA.grade);
    const elapsedMin = prevLog ? (nowMs - Date.parse(prevLog.lastSentAt)) / 60000 : Infinity;

    const shouldSendCongestion =
      !prevLog || curRank > prevRank || elapsedMin >= ALERT_RULES.COOLDOWN_MINUTES;
    const allowedByQuiet = !quietActive || evalA.grade === GRADES.DANGER;

    if (shouldSendCongestion && allowedByQuiet) {
      const msg = formatOneLineAlert({
        grade: evalA.grade,
        causeTag: evalA.causeTag,
        avgSpeedKmh: evalA.avgSpeedKmh,
        primaryDeltaMin: evalA.deltaMin,
        deltaMin: recommended.deltaMin,
        recommendedLeaveAt,
        baselineDepartureHm: depHm,
        primaryIncident: null,
        slowestRoadName: evalA.slowestRoadName,
        recommendedRouteType: recommended.type,
        isImmediate: true,
      });
      const entry = {
        alertKey: liveKey,
        profileId: profile.profileId,
        alertType: "LIVE_CONGESTION",
        incidentId: null,
        grade: evalA.grade,
        deltaMin: recommended.deltaMin,
        recommendedLeaveAt,
        messageOneLine: msg,
        lastSentAt: nowIso,
      };
      alertsToSend.push(entry);
      nextAlertLogs.push(entry);
    }
  }

  // 3) 해소 알림: 직전 상태가 주의 이상이었고 현재 정상이 된 경우
  const prevGrade = previousState?.grade ?? GRADES.NORMAL;
  if (gradeRank(prevGrade) >= gradeRank(GRADES.CAUTION) && evalA.grade === GRADES.NORMAL) {
    const allowResolveInQuiet = !quietActive || prevGrade === GRADES.DANGER;
    if (allowResolveInQuiet) {
      const msg = formatOneLineAlert({
        grade: GRADES.NORMAL,
        deltaMin: 0,
        recommendedLeaveAt: isImmediate ? "지금 출발" : depHm,
        baselineDepartureHm: depHm,
        primaryIncident: previousState?.primaryIncident ?? null,
        slowestRoadName: evalA.slowestRoadName,
        isResolved: true,
        isImmediate,
      });
      alertsToSend.push({
        alertKey: `${profile.profileId}_RESOLVED_${nowIso.slice(0, 10)}`,
        alertType: "RESOLVED",
        grade: GRADES.NORMAL,
        deltaMin: 0,
        recommendedLeaveAt: isImmediate ? "지금 출발" : depHm,
        messageOneLine: msg,
        lastSentAt: nowIso,
      });
    }
  }

  // 4) 출발 60/30/10분 전 정기 브리핑 (예약 출발 모드에서만 실행)
  if (!isImmediate && currentHm && profile.departureTime) {
    const depMin = parseHmToMin(profile.departureTime);
    const curMin = parseHmToMin(currentHm);
    const minsBefore = depMin - curMin;
    const threshold = profile.alertThresholdMin ?? GRADE_THRESHOLDS.CAUTION_MIN_DELTA;

    for (const offset of ALERT_RULES.BRIEFING_OFFSETS_MIN) {
      if (Math.abs(minsBefore - offset) <= ALERT_RULES.BRIEFING_WINDOW_TOLERANCE_MIN) {
        const slotKey = `${profile.profileId}_BRIEFING_${offset}_${nowIso.slice(0, 10)}`;
        if (alertLogsByKey.has(slotKey)) continue;
        // 60분 전 브리핑은 기준 지연 미만이면 생략
        if (offset === 60 && recommended.deltaMin < threshold) continue;
        if (quietActive && recommended.grade !== GRADES.DANGER) continue;

        const msg = formatOneLineAlert({
          grade: evalA.grade,
          causeTag: evalA.causeTag,
          avgSpeedKmh: evalA.avgSpeedKmh,
          primaryDeltaMin: evalA.deltaMin,
          deltaMin: recommended.deltaMin,
          recommendedLeaveAt,
          baselineDepartureHm: profile.departureTime,
          primaryIncident: recommended.primaryCauseIncident ?? primaryInc,
          slowestRoadName: recommended.slowestRoadName,
          recommendedRouteType: recommended.type,
        });
        const entry = {
          alertKey: slotKey,
          profileId: profile.profileId,
          alertType: `BRIEFING_${offset}`,
          grade: recommended.grade,
          deltaMin: recommended.deltaMin,
          recommendedLeaveAt,
          messageOneLine: msg,
          lastSentAt: nowIso,
        };
        alertsToSend.push(entry);
        nextAlertLogs.push(entry);
      }
    }
  }

  return {
    profileId: profile.profileId,
    evaluatedAt: nowIso,
    apiStatus: snapshot?.status ?? "OK",
    freshnessMin,
    freshnessState,
    routeA: evalA,
    routeB: evalB,
    recommendedRouteType: recommended.type,
    recommendedLeaveAt,
    grade: evalA.grade,
    causeTag: evalA.causeTag,
    avgSpeedKmh: evalA.avgSpeedKmh,
    congestedSegments: evalA.congestedSegments,
    recommendedGrade: recommended.grade,
    deltaMin: recommended.deltaMin,
    summaryOneLine: formatOneLineAlert({
      grade: evalA.grade,
      causeTag: evalA.causeTag,
      avgSpeedKmh: evalA.avgSpeedKmh,
      primaryDeltaMin: evalA.deltaMin,
      deltaMin: recommended.deltaMin,
      recommendedLeaveAt,
      baselineDepartureHm: depHm,
      primaryIncident: recommended.primaryCauseIncident ?? primaryInc,
      slowestRoadName: recommended.slowestRoadName,
      recommendedRouteType: recommended.type,
      isImmediate,
    }),
    primaryIncident: primaryInc,
    alertsToSend,
    nextAlertLogs,
  };
}
