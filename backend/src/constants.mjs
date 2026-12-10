/**
 * 대구 실시간 교통 알림 시스템 전역 상수 (설계서 7장 기준, 숫자 고정)
 */

export const GRADES = Object.freeze({
  NORMAL: "NORMAL",
  CAUTION: "CAUTION", // +5 ~ +9분
  WARNING: "WARNING", // +10 ~ +19분
  DANGER: "DANGER",   // +20분 이상 또는 전면 통제
});

export const GRADE_THRESHOLDS = Object.freeze({
  CAUTION_MIN_DELTA: 5,
  WARNING_MIN_DELTA: 10,
  DANGER_MIN_DELTA: 20,
});

export const ALERT_RULES = Object.freeze({
  COOLDOWN_MINUTES: 15,
  BRIEFING_OFFSETS_MIN: [60, 30, 10],
  BRIEFING_WINDOW_TOLERANCE_MIN: 2,
  INCIDENT_RADIUS_METERS: 300,
  FRESHNESS_WARN_MIN: 5,
  FRESHNESS_STALE_MIN: 10,
  MIN_SPEED_KMH: 5,
  CONSECUTIVE_API_FAIL_DEGRADED: 3,
});

export const CONGESTION_LEVEL = Object.freeze({
  SMOOTH: "SMOOTH",
  SLOW: "SLOW",
  CONGESTED: "CONGESTED",
});

export const INCIDENT_CATEGORY = Object.freeze({
  ACCIDENT: "ACCIDENT",
  CONSTRUCTION: "CONSTRUCTION",
  EVENT: "EVENT",
  WEATHER: "WEATHER",
  CONTROL: "CONTROL",
  OTHER: "OTHER",
});
