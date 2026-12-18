package com.daegu.trafficalert.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommuteCorridorEngineTest {
    private fun makeLink(
        id: String,
        fNode: String,
        tNode: String,
        road: String,
        lat: Double,
        lng: Double,
        bearing: Double,
        speed: Double,
        lengthM: Double = 500.0,
    ) = DirectedRoadLink(
        linkId = id, fNode = fNode, tNode = tNode, roadName = road,
        roadRank = "102", lanes = 3, maxSpeedKmh = 70.0, speedKmh = speed,
        linkInfoCd = if (speed < 20.0) "03" else "01",
        startLat = lat, startLng = lng, endLat = lat + 0.003, endLng = lng,
        midLat = lat, midLng = lng, linkBearingDeg = bearing, lengthM = lengthM,
    )

    @Test
    fun spaceMeanSpeedCorrectlyWeightsSlowBottleneckUnlikeArithmeticMean() {
        // 1km 구간 시속 60km(1분) + 1km 병목 구간 시속 10km(6분) -> 총 2km 7분 = 시속 17.14km!
        // (산술평균은 (60+10)/2 = 35km/h로 심각하게 과대추정함)
        val links = listOf(
            makeLink("l1", "n1", "n2", "신천대로", 35.86, 128.60, 0.0, speed = 60.0, lengthM = 1000.0),
            makeLink("l2", "n2", "n3", "신천대로", 35.87, 128.60, 0.0, speed = 10.0, lengthM = 1000.0),
        )
        val sms = CommuteCorridorEngine.computeSpaceMeanSpeedKmh(links)
        assertNotNull(sms)
        assertEquals(17.14, sms!!, 0.1)
    }

    @Test
    fun hmmMatcherStaysOnConnectedMainlineInsteadOfJumpingToParallelFrontageRoad() {
        val prevMainline = makeLink("m1", "n1", "n2", "신천대로", 35.860, 128.6020, 0.0, 55.0)
        val nextMainline = makeLink("m2", "n2", "n3", "신천대로", 35.863, 128.6020, 0.0, 52.0)
        // 평행 측도가 GPS 오차로 물리적으로 5m 더 가깝지만 그래프 비연결 & 다른 도로
        val parallelSide = makeLink("s1", "x1", "x2", "신천동로", 35.863, 128.6021, 5.0, 25.0)

        val matched = CommuteCorridorEngine.hmmMatchRoadLink(
            lat = 35.863,
            lng = 128.60208,
            gpsBearingDeg = 2.0,
            speedKmh = 58.0,
            previousLink = prevMainline,
            candidates = listOf(parallelSide, nextMainline),
        )
        assertNotNull(matched)
        assertEquals("m2", matched!!.linkId)
    }

    @Test
    fun recommendsDetourOnlyWhenLiveMeasuredGainBeatsFrictionAndHysteresis() {
        val preset = DaeguRoutePresets.presets.first() // 오전 범어동 -> 북구
        // Route A (신천대로 수성교~침산교 축, 북행 ~0도) 극심 정체 11km/h
        // Route B (동대구로~아양교 축, 북행 ~0도) 원활 48km/h
        val links = listOf(
            makeLink("a1", "1", "2", "신천대로", 35.865, 128.605, 0.0, speed = 11.0, lengthM = 1200.0),
            makeLink("a2", "2", "3", "신천대로", 35.885, 128.603, 350.0, speed = 12.0, lengthM = 1200.0),
            makeLink("b1", "4", "5", "동대구로", 35.875, 128.628, 2.0, speed = 48.0, lengthM = 1200.0),
            makeLink("b2", "5", "6", "동대구로", 35.889, 128.628, 355.0, speed = 46.0, lengthM = 1200.0),
        )
        val decision = CommuteCorridorEngine.evaluateCommuteDecision(
            preset = preset,
            primaryRouteLabel = "신천대로 주경로(A)",
            detourRouteLabel = "동대구로·아양교 우회로(B)",
            allLinks = links,
            historyMinutes = listOf(28, 30, 31, 35, 38),
        )
        assertEquals("DETOUR_B", decision.recommendedRoute)
        assertTrue(decision.verifiedNetSaveMin >= 3)
        assertTrue(decision.reliability.p85Min >= decision.reliability.p50Min)
        assertEquals("PRESET", decision.routeSource)
        assertEquals(preset.routeAWaypoints.size, decision.routeAWaypoints.size)
    }
}
