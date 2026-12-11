import { evaluateProfile, parseHmToMin } from "./engine.mjs";
import { dispatchAlerts } from "./fcmDispatcher.mjs";

const WEEKDAY_MAP = Object.freeze({
  Mon: 1,
  Tue: 2,
  Wed: 3,
  Thu: 4,
  Fri: 5,
  Sat: 6,
  Sun: 7,
});

/** UTC ISO 시각을 Asia/Seoul(KST) 요일(1~7)과 'HH:mm'으로 변환한다. */
export function toKstClock(nowIso = new Date().toISOString()) {
  const date = new Date(nowIso);
  const parts = new Intl.DateTimeFormat("en-GB", {
    timeZone: "Asia/Seoul",
    weekday: "short",
    hour: "2-digit",
    minute: "2-digit",
    hour12: false,
  }).formatToParts(date);

  const byType = Object.fromEntries(parts.map((p) => [p.type, p.value]));
  const hour = byType.hour === "24" ? "00" : byType.hour;
  return {
    dayOfWeek: WEEKDAY_MAP[byType.weekday] ?? 1,
    hm: `${hour}:${byType.minute}`,
  };
}

/** 프로필의 활성 요일 및 출발 전후 창(T-90 ~ T+15분) 여부를 확인한다.
 * 즉시 운행(`watchMode === "IMMEDIATE"` 또는 `activeNavigation`)은 시각 설정 없이 상시 감시한다.
 */
export function isProfileActiveWindow(profile, kstClock) {
  if (profile?.watchMode === "IMMEDIATE" || profile?.activeNavigation === true) {
    return true;
  }
  const days = profile.activeDays ?? [1, 2, 3, 4, 5];
  if (!days.includes(kstClock.dayOfWeek)) return false;

  const depMin = parseHmToMin(profile.departureTime);
  const curMin = parseHmToMin(kstClock.hm);
  const diff = depMin - curMin; // 양수면 출발 전
  return diff <= 90 && diff >= -15;
}

/**
 * 스냅샷을 기반으로 활성 출퇴근 프로필들을 판정·상태저장·FCM 발송한다.
 */
export async function runEvaluationCycle({
  store,
  snapshot,
  sendFcmFn,
  nowIso = new Date().toISOString(),
}) {
  await store.saveSnapshot(snapshot);
  const kst = toKstClock(nowIso);
  const profiles = await store.listProfiles();
  const report = {
    evaluatedAt: nowIso,
    kst,
    apiStatus: snapshot.status,
    processedProfiles: 0,
    dispatchedCount: 0,
    skippedWindowCount: 0,
    results: [],
  };

  for (const profile of profiles) {
    if (!isProfileActiveWindow(profile, kst)) {
      report.skippedWindowCount += 1;
      continue;
    }

    const routeA = await store.getRoute(profile.routeAId);
    if (!routeA) continue;
    const routeB = await store.getRoute(profile.routeBId);
    const previousState = await store.getRouteState(profile.profileId);
    const alertLogsByKey = await store.getAlertLogsMap(profile.profileId);

    const evaluation = evaluateProfile({
      profile,
      routeA,
      routeB,
      snapshot,
      previousState,
      alertLogsByKey,
      nowIso,
      currentHm: kst.hm,
    });

    await store.appendAlertLogs(evaluation.nextAlertLogs);
    await store.saveRouteState(profile.profileId, evaluation);

    const dispatchRes = await dispatchAlerts(profile, evaluation, sendFcmFn);
    report.processedProfiles += 1;
    report.dispatchedCount += dispatchRes.sent.length;
    report.results.push({
      profileId: profile.profileId,
      grade: evaluation.grade,
      deltaMin: evaluation.deltaMin,
      recommendedLeaveAt: evaluation.recommendedLeaveAt,
      sent: dispatchRes.sent.length,
      skipped: dispatchRes.skipped,
    });
  }

  return report;
}
