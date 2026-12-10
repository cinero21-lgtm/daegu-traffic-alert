import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { GRADES } from "../src/constants.mjs";
import { collectWithFallback } from "../src/normalizer.mjs";
import { evaluateProfile } from "../src/engine.mjs";
import { JsonStateStore } from "../src/stateStore.mjs";

function makeTempStore() {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "daegu-traffic-"));
  return { dir, storePath: path.join(dir, "state.json") };
}

const profile = {
  profileId: "p_commute",
  departureTime: "07:40",
  targetArrivalTime: "08:25",
  baselineDurationMin: 40,
  alertThresholdMin: 5,
  bufferMin: 5,
  quietModeEnabled: false,
  holidayPause: false,
  routeAId: "r_a",
  routeBId: "r_b",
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
  displayArea: "신천대로",
  waypoints: [
    { lat: 35.840, lng: 128.610 },
    { lat: 35.845, lng: 128.520 },
  ],
  linkIds: ["L3", "L4"],
};

async function stepEval(store, snapshot, nowIso, currentHm = null, customProfile = null) {
  await store.saveSnapshot(snapshot);
  const p = customProfile ?? profile;
  const prev = await store.getRouteState(p.profileId);
  const logs = await store.getAlertLogsMap(p.profileId);
  const res = evaluateProfile({
    profile: p,
    routeA: await store.getRoute(p.routeAId),
    routeB: await store.getRoute(p.routeBId),
    snapshot,
    previousState: prev,
    alertLogsByKey: logs,
    nowIso,
    currentHm,
  });
  await store.appendAlertLogs(res.nextAlertLogs);
  await store.saveRouteState(p.profileId, res);
  return res;
}

test("10 fake incident & failure scenarios run end-to-end with persistent JsonStateStore", async () => {
  const { dir, storePath } = makeTempStore();
  try {
    let store = new JsonStateStore(storePath);
    await store.upsertProfile(profile);
    await store.upsertRoute(routeA);
    await store.upsertRoute(routeB);

    const normalLinks = [
      { linkId: "L1", roadName: "달구벌대로", speedKmh: 45, travelTimeSec: 1200 },
      { linkId: "L2", roadName: "반월당", speedKmh: 45, travelTimeSec: 1200 },
      { linkId: "L3", roadName: "신천대로", speedKmh: 45, travelTimeSec: 1200 },
      { linkId: "L4", roadName: "성서로", speedKmh: 45, travelTimeSec: 1200 },
    ];

    // S1: 무관한 대구 북구 칠곡 돌발 → 내 경로 반경 300m 밖이므로 알림 0건
    const s1 = await stepEval(
      store,
      {
        status: "OK",
        fetchedAt: "2026-12-10T06:35:00Z",
        links: normalLinks,
        incidents: [{ incidentId: "far_1", category: "ACCIDENT", severity: 5, locationText: "칠곡IC", lat: 35.94, lng: 128.55, affectedLinkIds: ["L999"], isFullControl: true }],
      },
      "2026-12-10T06:35:00Z"
    );
    assert.equal(s1.grade, GRADES.NORMAL);
    assert.equal(s1.alertsToSend.length, 0);

    // S2: 60분 전 정상 브리핑 생략 (06:40)
    const s2 = await stepEval(store, { status: "OK", fetchedAt: "2026-12-10T06:40:00Z", links: normalLinks, incidents: [] }, "2026-12-10T06:40:00Z", "06:40");
    assert.equal(s2.alertsToSend.length, 0);

    // S3: 반경 300m 내 좌표 돌발 발생(링크 미포함이어도 좌표 근접 매칭, 주의 +5분)
    const inc2 = { incidentId: "inc_geo", category: "CONSTRUCTION", severity: 3, locationText: "범어네거리 공사", lat: 35.857, lng: 128.600, affectedLinkIds: [], isFullControl: false };
    const s3 = await stepEval(
      store,
      { status: "OK", fetchedAt: "2026-12-10T06:50:00Z", links: normalLinks, incidents: [inc2] },
      "2026-12-10T06:50:00Z"
    );
    assert.equal(s3.grade, GRADES.CAUTION);
    assert.equal(s3.alertsToSend.length, 1);

    // S4: 5분 뒤 동일 돌발 유지 → 프로세스 재시작 시뮬(새 JsonStateStore 로드) 후에도 15분 쿨다운 억제
    store = new JsonStateStore(storePath);
    const s4 = await stepEval(
      store,
      { status: "OK", fetchedAt: "2026-12-10T06:55:00Z", links: normalLinks, incidents: [inc2] },
      "2026-12-10T06:55:00Z"
    );
    assert.equal(s4.alertsToSend.length, 0);

    // S5: 악화 (주의 → 경고 +12분) → 쿨다운 중에도 등급 상승 즉시 알림
    const warnLinks = [
      { linkId: "L1", roadName: "달구벌대로", speedKmh: 15, travelTimeSec: 1920 },
      { linkId: "L2", roadName: "반월당", speedKmh: 20, travelTimeSec: 1200 },
      normalLinks[2],
      normalLinks[3],
    ];
    const s5 = await stepEval(
      store,
      { status: "OK", fetchedAt: "2026-12-10T07:00:00Z", links: warnLinks, incidents: [{ ...inc2, severity: 4 }] },
      "2026-12-10T07:00:00Z"
    );
    assert.equal(s5.grade, GRADES.WARNING);
    assert.equal(s5.alertsToSend.some((a) => a.alertType === "INCIDENT"), true);

    // S6: 추가 악화 → 전면 통제(DANGER) + 조용한 시간에도 통과
    const s6 = await stepEval(
      store,
      { status: "OK", fetchedAt: "2026-12-10T07:05:00Z", links: warnLinks, incidents: [{ ...inc2, severity: 5, isFullControl: true }] },
      "2026-12-10T07:05:00Z",
      null,
      { ...profile, quietModeEnabled: true }
    );
    assert.equal(s6.grade, GRADES.DANGER);
    assert.equal(s6.alertsToSend.length, 1);

    // S7: 16분 경과 후 동일 DANGER 지속 → 15분 쿨다운 만료 재알림
    const s7 = await stepEval(
      store,
      { status: "OK", fetchedAt: "2026-12-10T07:21:00Z", links: warnLinks, incidents: [{ ...inc2, severity: 5, isFullControl: true }] },
      "2026-12-10T07:21:00Z"
    );
    assert.equal(s7.alertsToSend.length, 1);

    // S8: API 전체 장애(OUTAGE) → 직전 정상 데이터 유지 & STALE 표시
    const outageSnap = await collectWithFallback(
      {
        daegu_linkspeed: async () => { throw new Error("TIMEOUT"); },
        daegu_incident: async () => { throw new Error("HTTP_502"); },
      },
      await store.getLastHealthySnapshot(),
      "2026-12-10T07:26:00Z"
    );
    const s8 = await stepEval(store, outageSnap, "2026-12-10T07:26:00Z");
    assert.equal(s8.apiStatus, "OUTAGE");
    assert.equal(s8.freshnessState, "STALE");
    assert.equal(outageSnap.links.length, 4);

    // S9: API 복구 + 돌발 해소 → SYSTEM_RECOVERED 및 RESOLVED 동시 감지
    const s9 = await stepEval(
      store,
      { status: "OK", fetchedAt: "2026-12-10T07:30:00Z", links: normalLinks, incidents: [] },
      "2026-12-10T07:30:00Z",
      "07:30" // 출발 10분 전 브리핑 슬롯 포함
    );
    const types = s9.alertsToSend.map((a) => a.alertType);
    assert.equal(types.includes("SYSTEM_RECOVERED"), true);
    assert.equal(types.includes("RESOLVED"), true);
    assert.equal(types.includes("BRIEFING_10"), true);

    // S10: 프로필 삭제 시 개인정보·경로상태·알림로그 완전 파기
    await store.deleteProfile(profile.profileId);
    assert.equal((await store.listProfiles()).length, 0);
    assert.equal(await store.getRouteState(profile.profileId), null);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});
