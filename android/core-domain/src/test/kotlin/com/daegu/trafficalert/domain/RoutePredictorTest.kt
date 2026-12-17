package com.daegu.trafficalert.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutePredictorTest {
    private val sincheonSouth = RouteTarget(
        routeId = "pin_sincheon_south",
        displayName = "신천대로 남행",
        roadName = "신천대로",
        directionKo = "남쪽",
        spotHint = "중동교 부근",
        entryLat = 35.8625,
        entryLng = 128.6035,
        entryBearingDeg = 180.0,
        entryRadiusM = 400.0,
        weekdayMask = 31, // 평일
        timeBucket30m = 16, // 08:00~08:30
        isPinned = true,
    )

    private val sincheonDongNorth = RouteTarget(
        routeId = "pin_sincheondong_north",
        displayName = "신천동로 북행",
        roadName = "신천동로",
        directionKo = "북쪽",
        spotHint = "경대교 부근",
        entryLat = 35.8690,
        entryLng = 128.6080,
        entryBearingDeg = 0.0,
        entryRadiusM = 400.0,
        weekdayMask = 127,
        timeBucket30m = -1,
        isPinned = true,
    )

    @Test
    fun predictsSincheonSouthFromSmoothedSouthboundTrail() {
        val t0 = 1_700_000_000_000L
        val trail = listOf(
            TrajectoryPoint(35.8665, 128.6035, 38.0, 178.0, t0),
            TrajectoryPoint(35.8658, 128.6035, 40.0, 181.0, t0 + 5_000L),
            TrajectoryPoint(35.8650, 128.6035, 42.0, 179.0, t0 + 10_000L), // 진입점 북쪽 약 278m
        )
        val res = RoutePredictor.predictNextRoute(
            trail = trail,
            targets = listOf(sincheonSouth, sincheonDongNorth),
            visitCountByRouteId = mapOf("pin_sincheon_south" to 5),
            dayOfWeek1to7 = 2, // 화요일
            timeBucket30m = 16,
        )
        assertNotNull(res.primary)
        assertEquals("pin_sincheon_south", res.primary!!.target.routeId)
        assertTrue("Expected high confidence >= 85, got ${res.primary!!.confidencePct}", res.primary!!.confidencePct >= 85)
    }

    @Test
    fun returnsNullWhenStationaryOrMovingOppositeDirection() {
        val t0 = 1_700_000_000_000L
        val oppositeTrail = listOf(
            TrajectoryPoint(35.8640, 128.6035, 40.0, 0.0, t0),
            TrajectoryPoint(35.8655, 128.6035, 42.0, 2.0, t0 + 5_000L),
        )
        val res = RoutePredictor.predictNextRoute(
            trail = oppositeTrail,
            targets = listOf(sincheonSouth),
            visitCountByRouteId = mapOf("pin_sincheon_south" to 5),
            dayOfWeek1to7 = 2,
            timeBucket30m = 16,
        )
        assertNull(res.primary)
    }
}
