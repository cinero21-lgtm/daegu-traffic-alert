package com.daegu.trafficalert.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApproachDetectorTest {
    private val sincheonSouth = RouteTarget(
        routeId = "rp_sincheon_s",
        displayName = "신천대로 남행",
        roadName = "신천대로",
        directionKo = "남쪽",
        spotHint = "중동교 부근",
        entryLat = 35.8550,
        entryLng = 128.6040,
        entryBearingDeg = 180.0,
        entryRadiusM = 400.0,
        weekdayMask = 127,
        timeBucket30m = -1,
        isPinned = true,
    )

    @Test
    fun transitionsIdleToApproachingThenOnRoute() {
        // 진입점 북쪽 280m 지점에서 남쪽(180도)으로 40km/h 접근
        val step1 = ApproachDetector.evaluate(
            previousState = ApproachState.IDLE,
            previousRouteId = null,
            lat = 35.8575,
            lng = 128.6040,
            bearingDeg = 180.0,
            speedKmh = 40.0,
            targets = listOf(sincheonSouth),
            dayOfWeek1to7 = 2,
            timeBucket30m = 16,
        )
        assertEquals(ApproachState.APPROACHING, step1.state)
        assertTrue(step1.transitionedToApproaching)
        assertEquals("rp_sincheon_s", step1.matchedTarget?.routeId)

        // 진입점 80m 진입 완료 -> ON_ROUTE
        val step2 = ApproachDetector.evaluate(
            previousState = step1.state,
            previousRouteId = step1.matchedTarget?.routeId,
            lat = 35.8557,
            lng = 128.6040,
            bearingDeg = 182.0,
            speedKmh = 52.0,
            targets = listOf(sincheonSouth),
            dayOfWeek1to7 = 2,
            timeBucket30m = 16,
        )
        assertEquals(ApproachState.ON_ROUTE, step2.state)
        assertTrue(step2.transitionedToOnRoute)
    }

    @Test
    fun rejectsOppositeDirectionHeading() {
        // 북쪽(0도)으로 멀어지는 중 -> 무시
        val res = ApproachDetector.evaluate(
            previousState = ApproachState.IDLE,
            previousRouteId = null,
            lat = 35.8570,
            lng = 128.6040,
            bearingDeg = 0.0,
            speedKmh = 45.0,
            targets = listOf(sincheonSouth),
            dayOfWeek1to7 = 2,
            timeBucket30m = 16,
        )
        assertEquals(ApproachState.IDLE, res.state)
        assertFalse(res.transitionedToApproaching)
    }

    @Test
    fun compressesRepeatedNodesAndComputesJaccard() {
        val comp = RouteSequenceCompressor.compressNodes(listOf("A", "A", "B", "B", "B", "C"))
        assertEquals(listOf("A", "B", "C"), comp)
        val sim = RouteSequenceCompressor.jaccardSimilarity(comp, listOf("A", "B", "C", "D"))
        assertEquals(0.75, sim, 0.01)
    }
}
