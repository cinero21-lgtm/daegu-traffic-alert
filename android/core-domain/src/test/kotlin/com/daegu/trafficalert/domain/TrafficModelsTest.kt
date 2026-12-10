package com.daegu.trafficalert.domain

import kotlin.test.Test
import kotlin.test.assertEquals

class TrafficModelsTest {
    @Test
    fun `departure calculator computes exact inverse leave time and grade`() {
        assertEquals("07:26", DepartureCalculator.computeRecommendedDeparture("08:25", 54, 5))
        assertEquals(TrafficGrade.NORMAL, DepartureCalculator.classifyGrade(4))
        assertEquals(TrafficGrade.CAUTION, DepartureCalculator.classifyGrade(5))
        assertEquals(TrafficGrade.WARNING, DepartureCalculator.classifyGrade(19))
        assertEquals(TrafficGrade.DANGER, DepartureCalculator.classifyGrade(20))
        assertEquals(TrafficGrade.DANGER, DepartureCalculator.classifyGrade(0, hasFullControl = true))
    }

    @Test
    fun `freshness state flips to WARN at 5m and STALE at 10m or OUTAGE`() {
        val base = RouteDashboardSnapshot(
            profileId = "p1",
            grade = TrafficGrade.WARNING,
            deltaMin = 12,
            routeAEstimatedMin = 52,
            routeBEstimatedMin = 42,
            recommendedRouteType = "ALT_B",
            recommendedLeaveAt = "07:28",
            summaryOneLine = "달구벌대로 사고로 12분 지연",
            apiStatus = "OK",
            freshnessMin = 3,
            updatedAtLabel = "07:15",
        )
        assertEquals(FreshnessState.FRESH, base.freshnessState)
        assertEquals(FreshnessState.WARN, base.copy(freshnessMin = 5).freshnessState)
        assertEquals(FreshnessState.STALE, base.copy(freshnessMin = 10).freshnessState)
        assertEquals(FreshnessState.STALE, base.copy(apiStatus = "OUTAGE", freshnessMin = 1).freshnessState)
    }
}
