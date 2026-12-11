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
}
