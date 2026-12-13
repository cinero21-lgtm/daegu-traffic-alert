package com.daegu.trafficalert.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NotificationPolicyTest {
    @Test
    fun masterOffBlocksAllNotifications() {
        val policy = NotificationPolicy(enabled = false)
        assertFalse(NotificationPolicyEvaluator.shouldAllow(policy, AlertEventKind.ANOMALY, "08:00"))
        assertFalse(NotificationPolicyEvaluator.shouldAllow(policy, AlertEventKind.CONGESTION, "12:00"))
    }

    @Test
    fun allowWindowPermitsOnlyInsideRange() {
        val policy = NotificationPolicy(
            enabled = true,
            scheduleMode = "ALLOW_WINDOW",
            startHm = "06:30",
            endHm = "20:30",
        )
        assertTrue(NotificationPolicyEvaluator.shouldAllow(policy, AlertEventKind.CONGESTION, "07:45"))
        assertFalse(NotificationPolicyEvaluator.shouldAllow(policy, AlertEventKind.CONGESTION, "21:15"))
        assertFalse(NotificationPolicyEvaluator.shouldAllow(policy, AlertEventKind.CONGESTION, "05:30"))
    }

    @Test
    fun overnightBlockWindowBlocksNightAndAllowsDay() {
        val policy = NotificationPolicy(
            enabled = true,
            scheduleMode = "BLOCK_WINDOW",
            startHm = "22:00",
            endHm = "07:00",
        )
        assertFalse(NotificationPolicyEvaluator.shouldAllow(policy, AlertEventKind.TRAFFIC_SURGE, "23:10"))
        assertFalse(NotificationPolicyEvaluator.shouldAllow(policy, AlertEventKind.TRAFFIC_SURGE, "06:30"))
        assertTrue(NotificationPolicyEvaluator.shouldAllow(policy, AlertEventKind.TRAFFIC_SURGE, "08:00"))
        assertTrue(NotificationPolicyEvaluator.shouldAllow(policy, AlertEventKind.TRAFFIC_SURGE, "18:30"))
    }

    @Test
    fun categoryToggleAndClassifierWorkCorrectly() {
        val policy = NotificationPolicy(enabled = true, allowConstruction = false, allowEvent = true)
        assertEquals(
            AlertEventKind.CONSTRUCTION,
            NotificationPolicyEvaluator.classifyEventKind("공사", "달구벌대로 도로공사 1차로"),
        )
        assertEquals(
            AlertEventKind.EVENT,
            NotificationPolicyEvaluator.classifyEventKind("통제", "서문시장 1차로 행사"),
        )
        assertFalse(NotificationPolicyEvaluator.shouldAllow(policy, AlertEventKind.CONSTRUCTION, "09:00"))
        assertTrue(NotificationPolicyEvaluator.shouldAllow(policy, AlertEventKind.EVENT, "09:00"))
    }

    @Test
    fun pauseAndResumeControlWorksForManualAndTimedPause() {
        val now = 1_700_000_000_000L
        // 수동 일시중지
        val manualPaused = NotificationPolicy(enabled = true, pausedUntilEpochMs = NotificationPolicy.PAUSE_INDEFINITE)
        assertTrue(manualPaused.isPaused(now))
        assertFalse(NotificationPolicyEvaluator.shouldAllow(manualPaused, AlertEventKind.ANOMALY, "09:00", now))

        // 30분 일시중지 -> 10분 뒤 차단, 31분 뒤 자동 재개
        val timedPaused = NotificationPolicy(enabled = true, pausedUntilEpochMs = now + 30 * 60_000L)
        assertFalse(NotificationPolicyEvaluator.shouldAllow(timedPaused, AlertEventKind.CONGESTION, "09:00", now + 10 * 60_000L))
        assertTrue(NotificationPolicyEvaluator.shouldAllow(timedPaused, AlertEventKind.CONGESTION, "09:00", now + 31 * 60_000L))

        // 수동 재개(0L) -> 즉시 허용
        val resumed = manualPaused.copy(pausedUntilEpochMs = 0L)
        assertFalse(resumed.isPaused(now))
        assertTrue(NotificationPolicyEvaluator.shouldAllow(resumed, AlertEventKind.ANOMALY, "09:00", now))
    }
}
