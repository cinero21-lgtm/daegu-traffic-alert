package com.daegu.trafficalert.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActiveDrivingGateTest {
    @Test
    fun requiresFiveMinutesOfAccurateDrivingBeforeAlerts() {
        val gate = ActiveDrivingGate()
        val t0 = 1_700_000_000_000L

        // 저정밀 GPS(오차 45m) 폐기
        assertFalse(gate.onLocationFix(35.870, 128.602, 40.0, 45f, t0))

        // 0분 ~ 4분 이동: 아직 5분 미만 -> 차단
        assertTrue(gate.onLocationFix(35.870, 128.602, 42.0, 8f, t0))
        assertTrue(gate.onLocationFix(35.875, 128.602, 45.0, 8f, t0 + 2 * 60_000L))
        assertTrue(gate.onLocationFix(35.880, 128.602, 45.0, 8f, t0 + 4 * 60_000L))
        assertFalse(gate.isConfirmedActiveDriving(t0 + 4 * 60_000L))

        // 5분 1초 이동 + 1km 이상 주행 -> 허용
        assertTrue(gate.onLocationFix(35.885, 128.602, 46.0, 7f, t0 + 5 * 60_000L + 1_000L))
        assertTrue(gate.isConfirmedActiveDriving(t0 + 5 * 60_000L + 1_000L))
    }

    @Test
    fun blocksPassedSpotsAndThirdAlertForSameSpot() {
        val gate = ActiveDrivingGate()
        val t0 = 1_700_000_000_000L

        // 접근 중 (1.2km -> 0.8km) -> 허용
        assertTrue(gate.isApproachingSpot("jam_sincheon", 1.2))
        assertTrue(gate.isApproachingSpot("jam_sincheon", 0.8))
        // 지나쳐 멀어짐 (0.8km -> 0.95km) -> 차단
        assertFalse(gate.isApproachingSpot("jam_sincheon", 0.95))
        // 150m 미만 이미 도달/통과 -> 차단
        assertFalse(gate.isApproachingSpot("jam_other", 0.12))

        // 동일 지점 최대 2회까지만 허용, 3회차부터 절대 차단
        assertTrue(gate.canAnnounceSpot("r1_inc_신천대로", t0))
        gate.recordSpotAnnounced("r1_inc_신천대로", t0)
        assertTrue(gate.canAnnounceSpot("r1_inc_신천대로", t0 + 60_000L))
        gate.recordSpotAnnounced("r1_inc_신천대로", t0 + 60_000L)
        assertFalse(gate.canAnnounceSpot("r1_inc_신천대로", t0 + 120_000L))
    }
}
