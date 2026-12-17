package com.daegu.trafficalert.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProactiveDetourAdvisorTest {
    @Test
    fun reportsFactualAdjacentSpeedOnlyWhenActuallyMeasured() {
        val res = ProactiveDetourAdvisor.evaluateVerifiedComparison(
            primaryRoadName = "신천대로",
            primaryLevel = CongestionLevel.SEVERE,
            primarySpeedKmh = 14.0,
            liveSpeedByRoad = mapOf("신천대로" to 14.0, "신천동로" to 44.0),
        )
        assertEquals("신천동로", res.verifiedFasterRoad)
        assertEquals(44, res.verifiedAdjacentSpeedKmh)
        assertTrue(res.factualNote.contains("실측 시속 44킬로"))
        // 허위 '분 절약' / '나들목에서 빠지세요' 멘트가 없어야 함
        assertFalse(res.factualNote.contains("절약"))
        assertFalse(res.factualNote.contains("아끼"))
        assertFalse(res.factualNote.contains("나들목"))
    }

    @Test
    fun neverInventsDetourWhenAdjacentRoadHasNoLiveMeasurement() {
        val res = ProactiveDetourAdvisor.evaluateVerifiedComparison(
            primaryRoadName = "신천대로",
            primaryLevel = CongestionLevel.SEVERE,
            primarySpeedKmh = 14.0,
            liveSpeedByRoad = mapOf("신천대로" to 14.0), // 신천동로 실측값 없음
        )
        assertNull(res.verifiedFasterRoad)
        assertEquals("", res.factualNote)
    }

    @Test
    fun reportsBothCongestedWhenAdjacentRoadIsAlsoSlow() {
        val res = ProactiveDetourAdvisor.evaluateVerifiedComparison(
            primaryRoadName = "신천대로",
            primaryLevel = CongestionLevel.SEVERE,
            primarySpeedKmh = 15.0,
            liveSpeedByRoad = mapOf("신천대로" to 15.0, "신천동로" to 16.0),
        )
        assertNull(res.verifiedFasterRoad)
        assertTrue(res.bothCongested)
        assertTrue(res.factualNote.contains("함께 밀리고 있습니다"))
    }
}
