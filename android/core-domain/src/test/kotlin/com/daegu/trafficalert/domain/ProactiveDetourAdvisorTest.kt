package com.daegu.trafficalert.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProactiveDetourAdvisorTest {
    @Test
    fun recommendsSincheonDongRoWhenSincheonDaeroSlowsDown() {
        val advice = ProactiveDetourAdvisor.evaluateDetour(
            primaryRoadName = "신천대로",
            primaryLevel = CongestionLevel.SEVERE,
            primarySpeedKmh = 14.0,
            liveSpeedByRoad = mapOf("신천대로" to 14.0, "신천동로" to 46.0),
            distanceKm = 2.0,
            currentSpeedKmh = 45.0,
            isEarlyTrendWarning = true,
        )
        assertEquals("신천동로", advice.recommendedDetourRoad)
        assertFalse(advice.bothCongested)
        assertTrue(advice.estimatedSaveMin >= 3)
        assertTrue(advice.spokenNarration.contains("신천동로"))
    }

    @Test
    fun advisesStayingOnMainlineWhenBothPrimaryAndDetourAreCongested() {
        val advice = ProactiveDetourAdvisor.evaluateDetour(
            primaryRoadName = "신천대로",
            primaryLevel = CongestionLevel.SEVERE,
            primarySpeedKmh = 15.0,
            liveSpeedByRoad = mapOf("신천대로" to 15.0, "신천동로" to 16.0),
        )
        assertNull(advice.recommendedDetourRoad)
        assertTrue(advice.bothCongested)
        assertTrue(advice.spokenNarration.contains("무리하게 우회하지 마시고"))
    }
}
