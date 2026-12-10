import { GRADES } from "./constants.mjs";

const CHANNEL_BY_GRADE = Object.freeze({
  [GRADES.NORMAL]: "traffic_normal",
  [GRADES.CAUTION]: "traffic_caution",
  [GRADES.WARNING]: "traffic_warning",
  [GRADES.DANGER]: "traffic_danger",
});

/**
 * Android Doze/앱 종료 상태에서도 onMessageReceived()가 항상 호출되도록
 * High-Priority Data-Only FCM 페이로드를 생성한다.
 */
export function buildFcmDataMessage(profile, evaluation, alert) {
  const grade = alert.grade ?? evaluation.grade;
  return {
    token: profile.deviceToken,
    android: {
      priority: "high",
      ttl: "300s",
    },
    data: {
      alertKey: String(alert.alertKey),
      alertType: String(alert.alertType),
      profileId: String(profile.profileId),
      channelId: CHANNEL_BY_GRADE[grade] ?? "traffic_normal",
      grade: String(grade),
      deltaMin: String(alert.deltaMin ?? evaluation.deltaMin ?? 0),
      recommendedRouteType: String(evaluation.recommendedRouteType ?? "PRIMARY_A"),
      recommendedLeaveAt: String(alert.recommendedLeaveAt ?? evaluation.recommendedLeaveAt ?? ""),
      estimatedMin: String(evaluation.recommendedRouteType === "ALT_B"
        ? evaluation.routeB?.estimatedMin ?? 0
        : evaluation.routeA?.estimatedMin ?? 0),
      messageOneLine: String(alert.messageOneLine ?? ""),
      apiStatus: String(evaluation.apiStatus ?? "OK"),
      freshnessState: String(evaluation.freshnessState ?? "FRESH"),
      incidentTitle: String(evaluation.primaryIncident?.title ?? ""),
      incidentLocation: String(evaluation.primaryIncident?.locationText ?? ""),
      incidentLat: evaluation.primaryIncident?.lat != null ? String(evaluation.primaryIncident.lat) : "",
      incidentLng: evaluation.primaryIncident?.lng != null ? String(evaluation.primaryIncident.lng) : "",
      evaluatedAt: String(evaluation.evaluatedAt ?? new Date().toISOString()),
    },
  };
}

/**
 * 실제 FCM Admin SDK 또는 HTTP v1 어댑터를 주입받아 발송한다.
 * deviceToken이 없으면 안전하게 건너뛰고 누락 사실을 결과에 기록한다.
 */
export async function dispatchAlerts(profile, evaluation, senderFn) {
  const sent = [];
  const skipped = [];

  for (const alert of evaluation.alertsToSend ?? []) {
    if (!profile.deviceToken) {
      skipped.push({ alertKey: alert.alertKey, reason: "MISSING_DEVICE_TOKEN" });
      continue;
    }
    const payload = buildFcmDataMessage(profile, evaluation, alert);
    const result = await senderFn(payload);
    sent.push({ alertKey: alert.alertKey, messageId: result?.messageId ?? null, payload });
  }
  return { sent, skipped };
}
