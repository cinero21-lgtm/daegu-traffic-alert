package com.daegu.trafficalert.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class DailyLaunchAlertGateTest {
    @Test
    fun blocksAllAlertsNextDayUntilUserLaunchesAppOnce() {
        val res = DailyLaunchAlertGate.evaluate(
            todayYmd = "2026-12-18",
            lastUserLaunchYmd = "2026-12-17",
            hourOfDay = 8,
            isUserActivelyRunning = false,
        )
        assertEquals(AlertGateBlockReason.NOT_LAUNCHED_TODAY, res)
    }

    @Test
    fun allowsDaytimeControlAfterUserLaunchedToday() {
        val res = DailyLaunchAlertGate.evaluate(
            todayYmd = "2026-12-18",
            lastUserLaunchYmd = "2026-12-18",
            hourOfDay = 9,
            isUserActivelyRunning = false,
        )
        assertEquals(AlertGateBlockReason.ALLOWED, res)
    }

    @Test
    fun blocksNighttimeBackgroundAlertsUnlessUserActivelyLaunchesApp() {
        // 야간 23시, 백그라운드 자동 동작 -> 차단
        val bgNight = DailyLaunchAlertGate.evaluate(
            todayYmd = "2026-12-18",
            lastUserLaunchYmd = "2026-12-18",
            hourOfDay = 23,
            isUserActivelyRunning = false,
        )
        assertEquals(AlertGateBlockReason.NIGHT_REQUIRES_USER_LAUNCH, bgNight)

        // 야간 23시, 사용자가 직접 앱을 구동해 실시간 관제 중 -> 허용
        val activeNight = DailyLaunchAlertGate.evaluate(
            todayYmd = "2026-12-18",
            lastUserLaunchYmd = "2026-12-18",
            hourOfDay = 23,
            isUserActivelyRunning = true,
        )
        assertEquals(AlertGateBlockReason.ALLOWED, activeNight)
    }
}
