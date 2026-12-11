import test from "node:test";
import assert from "node:assert/strict";
import { GRADES } from "../src/constants.mjs";
import {
  classifyGrade,
  computeRecommendedDeparture,
  evaluateProfile,
} from "../src/engine.mjs";

const baseProfile = {
  profileId: "p_suseong_dalseo",
  departureTime: "07:40",
  targetArrivalTime: "08:25",
  baselineDurationMin: 40,
  alertThresholdMin: 5,
  bufferMin: 5,
  quietModeEnabled: false,
  holidayPause: false,
};

const routeA = {
  routeId: "r_a",
  type: "PRIMARY_A",
  displayArea: "수성구 달구벌대로",
  waypoints: [
    { lat: 35.858, lng: 128.630 },
    { lat: 35.855, lng: 128.530 },
  ],
  linkIds: ["L1", "L2"],
};

const routeB = {
  routeId: "r_b",
  type: "ALT_B",
  displayArea: "신천대로·성서IC",
  waypoints: [
    { lat: 35.840, lng: 128.610 },
    { lat: 35.845, lng: 128.520 },
  ],
  linkIds: ["L3", "L4"],
};

test("classifyGrade and departure time inverse math follow exact thresholds", () => {
  assert.equal(classifyGrade(4, false), GRADES.NORMAL);
  assert.equal(classifyGrade(5, false), GRADES.CAUTION);
  assert.equal(classifyGrade(10, false), GRADES.WARNING);
  assert.equal(classifyGrade(20, false), GRADES.DANGER);
  assert.equal(classifyGrade(0, true), GRADES.DANGER);
  assert.equal(computeRecommendedDeparture("08:25", 54, 5), "07:26");
});

test("evaluateProfile enforces 15m cooldown, escalation bypass, and quiet mode DANGER-only", () => {
  const snapshotWarn = {
    status: "OK",
    fetchedAt: "2026-12-10T07:10:00Z",
    links: [
      { linkId: "L1", roadName: "달구벌대로", speedKmh: 18, travelTimeSec: 1800 },
      { linkId: "L2", roadName: "반월당", speedKmh: 20, travelTimeSec: 1200 },
      { linkId: "L3", roadName: "신천대로", speedKmh: 45, travelTimeSec: 1200 },
      { linkId: "L4", roadName: "성서로", speedKmh: 45, travelTimeSec: 1200 },
    ],
    incidents: [
      {
        incidentId: "inc_1",
        category: "ACCIDENT",
        severity: 4,
        locationText: "달구벌대로 범어네거리",
        affectedLinkIds: ["L1"],
        isFullControl: false,
        isActive: true,
      },
    ],
  };

  // 첫 알림: 경고(+10분), 우회(B) 추천
  const first = evaluateProfile({
    profile: baseProfile,
    routeA,
    routeB,
    snapshot: snapshotWarn,
    nowIso: "2026-12-10T07:10:00Z",
  });
  assert.equal(first.alertsToSend.length, 1);
  assert.equal(first.recommendedRouteType, "ALT_B");
  assert.match(first.alertsToSend[0].messageOneLine, /달구벌대로 범어네거리 사고로/);

  // 5분 후 동일 등급 → 15분 쿨다운으로 억제
  const logs = new Map(first.nextAlertLogs.map((l) => [l.alertKey, l]));
  const suppressed = evaluateProfile({
    profile: baseProfile,
    routeA,
    routeB,
    snapshot: snapshotWarn,
    alertLogsByKey: logs,
    nowIso: "2026-12-10T07:15:00Z",
  });
  assert.equal(suppressed.alertsToSend.length, 0);

  // 7분 후 전면 통제(DANGER)로 등급 상승 + 조용한 시간 활성 → DANGER이므로 통과
  const snapshotDanger = {
    ...snapshotWarn,
    incidents: [{ ...snapshotWarn.incidents[0], severity: 5, isFullControl: true }],
  };
  const escalated = evaluateProfile({
    profile: { ...baseProfile, quietModeEnabled: true },
    routeA,
    routeB,
    snapshot: snapshotDanger,
    alertLogsByKey: logs,
    nowIso: "2026-12-10T07:17:00Z",
  });
  assert.equal(escalated.alertsToSend.length, 1);
  assert.equal(escalated.alertsToSend[0].grade, GRADES.DANGER);
});

test("60m briefing is skipped when NORMAL, but 30m briefing fires", () => {
  const normalSnap = {
    status: "OK",
    fetchedAt: "2026-12-10T06:40:00Z",
    links: [
      { linkId: "L1", roadName: "달구벌대로", speedKmh: 45, travelTimeSec: 1200 },
      { linkId: "L2", roadName: "반월당", speedKmh: 45, travelTimeSec: 1200 },
    ],
    incidents: [],
  };

  const at60 = evaluateProfile({
    profile: baseProfile,
    routeA,
    routeB: null,
    snapshot: normalSnap,
    nowIso: "2026-12-10T06:40:00Z",
    currentHm: "06:40",
  });
  assert.equal(at60.alertsToSend.length, 0);

  const at30 = evaluateProfile({
    profile: baseProfile,
    routeA,
    routeB: null,
    snapshot: normalSnap,
    nowIso: "2026-12-10T07:10:00Z",
    currentHm: "07:10",
  });
  assert.equal(at30.alertsToSend.length, 1);
  assert.equal(at30.alertsToSend[0].alertType, "BRIEFING_30");
});

test("engine distinguishes traffic surge, road congestion, and construction causes", () => {
  const surgeSnap = {
    status: "OK",
    fetchedAt: "2026-12-10T07:10:00Z",
    links: [
      { linkId: "L1", roadName: "신천대로 수성교", speedKmh: 13, travelTimeSec: 1800, congestionLevel: "CONGESTED" },
      { linkId: "L2", roadName: "신천대로 침산교", speedKmh: 14, travelTimeSec: 1500, congestionLevel: "CONGESTED" },
    ],
    incidents: [],
  };
  const surgeEval = evaluateProfile({
    profile: baseProfile,
    routeA,
    routeB: null,
    snapshot: surgeSnap,
    nowIso: "2026-12-10T07:10:00Z",
  });
  assert.equal(surgeEval.causeTag, "TRAFFIC_SURGE");
  assert.equal(surgeEval.congestedSegments.length, 2);
  assert.match(surgeEval.summaryOneLine, /차량 교통량 급증/);

  const congSnap = {
    status: "OK",
    fetchedAt: "2026-12-10T07:15:00Z",
    links: [
      { linkId: "L1", roadName: "신천대로 수성교", speedKmh: 22, travelTimeSec: 1560, congestionLevel: "SLOW" },
      { linkId: "L2", roadName: "신천대로 침산교", speedKmh: 40, travelTimeSec: 1200, congestionLevel: "SMOOTH" },
    ],
    incidents: [],
  };
  const congEval = evaluateProfile({
    profile: baseProfile,
    routeA,
    routeB: null,
    snapshot: congSnap,
    nowIso: "2026-12-10T07:15:00Z",
  });
  assert.equal(congEval.causeTag, "CONGESTION");
  assert.match(congEval.summaryOneLine, /차량 도로 혼잡/);
});

test("IMMEDIATE driving mode triggers live congestion alerts without departureTime or briefings", () => {
  const immediateProfile = {
    ...baseProfile,
    profileId: "p_nav_exco",
    watchMode: "IMMEDIATE",
    activeNavigation: true,
    departureTime: null,
    targetArrivalTime: null,
  };
  const surgeSnap = {
    status: "OK",
    fetchedAt: "2026-12-10T07:10:00Z",
    links: [
      { linkId: "L1", roadName: "신천대로 침산교", speedKmh: 13, travelTimeSec: 1800, congestionLevel: "CONGESTED" },
      { linkId: "L2", roadName: "산격대교", speedKmh: 14, travelTimeSec: 1500, congestionLevel: "CONGESTED" },
    ],
    incidents: [],
  };
  const res = evaluateProfile({
    profile: immediateProfile,
    routeA,
    routeB: null,
    snapshot: surgeSnap,
    nowIso: "2026-12-10T07:10:00Z",
    currentHm: "16:10",
  });
  assert.equal(res.recommendedLeaveAt, "지금 출발");
  assert.equal(res.alertsToSend.length, 1);
  assert.equal(res.alertsToSend[0].alertType, "LIVE_CONGESTION");
  assert.match(res.alertsToSend[0].messageOneLine, /여유 주행|우회/);
});
