package com.daegu.trafficalert.domain

enum class AlertGateBlockReason(val labelKo: String) {
    ALLOWED("관제 허용"),
    NOT_LAUNCHED_TODAY("오늘 앱 첫 실행 전 (자동 알림 대기)"),
    NIGHT_REQUIRES_USER_LAUNCH("야간(22~06시) 자동 알림 차단 · 앱 직접 실행 시에만 관제"),
}

/**
 * 허위·야간·미구동 백그라운드 알림 원천 차단 정책.
 * 1) 날짜가 바뀌면 사용자가 그날 앱을 1회 직접 구동하기 전까지 모든 자동 알림을 차단한다.
 * 2) 야간(22:00 ~ 05:59)에는 백그라운드 자동 알림을 완전 차단하며,
 *    오직 사용자가 앱을 직접 구동(포그라운드 또는 수동 관제 시작)한 경우에만 실시간 관제를 허용한다.
 */
object DailyLaunchAlertGate {
    const val NIGHT_START_HOUR = 22
    const val NIGHT_END_HOUR = 6

    fun isNightHour(hourOfDay: Int): Boolean =
        hourOfDay >= NIGHT_START_HOUR || hourOfDay < NIGHT_END_HOUR

    fun evaluate(
        todayYmd: String,
        lastUserLaunchYmd: String,
        hourOfDay: Int,
        isUserActivelyRunning: Boolean,
    ): AlertGateBlockReason {
        // 1) 오늘 앱을 1회도 직접 실행하지 않았다면 절대 알림 발송 금지
        if (lastUserLaunchYmd.isBlank() || lastUserLaunchYmd != todayYmd) {
            return AlertGateBlockReason.NOT_LAUNCHED_TODAY
        }
        // 2) 야간(22:00~06:00)에는 오직 사용자가 직접 앱을 구동/관제 중인 경우에만 허용
        if (isNightHour(hourOfDay) && !isUserActivelyRunning) {
            return AlertGateBlockReason.NIGHT_REQUIRES_USER_LAUNCH
        }
        return AlertGateBlockReason.ALLOWED
    }
}
