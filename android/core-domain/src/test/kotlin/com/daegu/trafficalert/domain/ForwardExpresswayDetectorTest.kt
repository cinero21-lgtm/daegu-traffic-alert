package com.daegu.trafficalert.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForwardExpresswayDetectorTest {
    private fun sincheonRoad(
        lat: Double,
        lng: Double,
        medianSpeed: Double = 24.0,
        prevSpeed: Double? = 42.0,
    ): VerifiedCongestedRoad = VerifiedCongestedRoad(
        roadName = "신천대로",
        roadRank = "102",
        lanes = 3,
        maxSpeedKmh = 80.0,
        medianSpeedKmh = medianSpeed,
        previousMedianSpeedKmh = prevSpeed,
        congestedLinkCount = 3,
        sustainedCycles = 2,
        lat = lat,
        lng = lng,
        assessment = CongestionGradeEvaluator.evaluate("신천대로", medianSpeed),
        isExpresswayOrHighway = true,
    )

    @Test
    fun blocksAlertWhenVehicleIsStationary() {
        // 사용자 정차 중 (속도 5km/h) -> 오알림 차단
        val telemetry = DrivingTelemetry(lat = 35.860, lng = 128.600, speedKmh = 5.0, bearingDeg = 0.0)
        val road = sincheonRoad(lat = 35.882, lng = 128.600)
        val res = ForwardExpresswayDetector.evaluate(telemetry, listOf(road))
        assertNull(res)
    }

    @Test
    fun ignoresOppositeDirectionCongestionOnMainline() {
        // 사용자 남쪽(180도) 주행 중인데 정체는 북쪽(0도) 2.5km에 있음 -> 무시
        val telemetry = DrivingTelemetry(lat = 35.860, lng = 128.600, speedKmh = 55.0, bearingDeg = 180.0)
        val roadNorth = sincheonRoad(lat = 35.882, lng = 128.600)
        val res = ForwardExpresswayDetector.evaluate(telemetry, listOf(roadNorth))
        assertNull(res)
    }

    @Test
    fun triggersMainlineAheadWarningWhenHeadingIntoSincheonJam() {
        // 사용자 북쪽(0도) 55km/h 주행 중, 전방 약 2.4km 신천대로 24km/h 급감
        val telemetry = DrivingTelemetry(lat = 35.860, lng = 128.600, speedKmh = 55.0, bearingDeg = 0.0)
        val roadNorth = sincheonRoad(lat = 35.882, lng = 128.600, medianSpeed = 24.0, prevSpeed = 48.0)
        val res = ForwardExpresswayDetector.evaluate(
            telemetry = telemetry,
            verifiedRoads = listOf(roadNorth),
            historicalBaselineByRoad = mapOf("신천대로" to 52.0),
        )
        assertNotNull(res)
        assertEquals(ForwardWarningMode.MAINLINE_AHEAD, res!!.mode)
        assertEquals("신천대로", res.roadName)
        assertTrue(res.headline.contains("전방"))
        assertTrue(res.detailOneLine.contains("평소 대비"))
    }

    @Test
    fun triggersApproachEntryWarningWithin1500m() {
        // 신천대로 0.9km 진입 접근 중 (22km/h)
        val telemetry = DrivingTelemetry(lat = 35.860, lng = 128.610, speedKmh = 22.0, bearingDeg = 270.0)
        val roadWest = sincheonRoad(lat = 35.860, lng = 128.600, medianSpeed = 26.0, prevSpeed = 30.0)
        val res = ForwardExpresswayDetector.evaluate(telemetry, listOf(roadWest))
        assertNotNull(res)
        assertEquals(ForwardWarningMode.APPROACH_ENTRY, res!!.mode)
        assertEquals(30, res.cooldownMin)
    }
}
