package com.daegu.trafficalert.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CorridorEarlyWarningEngineTest {
    private fun expresswayJam(
        lat: Double,
        lng: Double,
        speed: Double,
        prevSpeed: Double = 85.0,
    ): VerifiedCongestedRoad = VerifiedCongestedRoad(
        roadName = "경부고속도로",
        roadRank = "101",
        lanes = 4,
        maxSpeedKmh = 100.0,
        medianSpeedKmh = speed,
        previousMedianSpeedKmh = prevSpeed,
        congestedLinkCount = 3,
        sustainedCycles = 2,
        lat = lat,
        lng = lng,
        assessment = CongestionGradeEvaluator.evaluate("경부고속도로", speed),
        isExpresswayOrHighway = true,
    )

    @Test
    fun suppressesAlertsWhenDataIsStaleOver10Minutes() {
        val telemetry = DrivingTelemetry(lat = 35.860, lng = 128.600, speedKmh = 90.0, bearingDeg = 0.0)
        val jam = expresswayJam(lat = 35.915, lng = 128.600, speed = 22.0) // ~6.1km north
        val alert = CorridorEarlyWarningEngine.evaluate(
            telemetry = telemetry,
            verifiedRoads = listOf(jam),
            confirmedIncidents = emptyList(),
            dataAgeMin = 12,
        )
        assertNull(alert)
    }

    @Test
    fun emitsEstimatedCongestionIn10kmCorridorWithLatencyDisclosure() {
        val telemetry = DrivingTelemetry(lat = 35.860, lng = 128.600, speedKmh = 95.0, bearingDeg = 0.0)
        val jam = expresswayJam(lat = 35.920, lng = 128.600, speed = 24.0, prevSpeed = 80.0) // ~6.7km north
        val alert = CorridorEarlyWarningEngine.evaluate(
            telemetry = telemetry,
            verifiedRoads = listOf(jam),
            confirmedIncidents = emptyList(),
            dataAgeMin = 5,
            sourceLabel = "국토부 ITS",
        )
        assertNotNull(alert)
        assertEquals(AlertCertainty.ESTIMATED_CONGESTION, alert!!.certainty)
        assertEquals(CorridorZone.MID_10KM, alert.zone)
        assertTrue(alert.ewiScore >= 75)
        assertTrue(alert.headline.contains("[추정 정체]"))
        assertTrue(alert.detailOneLine.contains("5분 전"))
    }

    @Test
    fun prioritizesConfirmedIncidentOverEstimatedCongestion() {
        val telemetry = DrivingTelemetry(lat = 35.860, lng = 128.600, speedKmh = 90.0, bearingDeg = 0.0)
        val jam = expresswayJam(lat = 35.900, lng = 128.600, speed = 25.0)
        val inc = ForwardIncidentSignal("추돌사고 2차로 통제", "경부고속도로", 35.960, 128.600, true) // ~11.1km north
        val alert = CorridorEarlyWarningEngine.evaluate(
            telemetry = telemetry,
            verifiedRoads = listOf(jam),
            confirmedIncidents = listOf(inc),
            dataAgeMin = 4,
        )
        assertNotNull(alert)
        assertEquals(AlertCertainty.CONFIRMED_INCIDENT, alert!!.certainty)
        assertEquals(CorridorZone.FAR_15KM, alert.zone)
        assertTrue(alert.headline.contains("[확정 돌발]"))
    }

    @Test
    fun allowsCooldownEscalationFromFarToNear() {
        val t0 = 1_700_000_000_000L
        val nearAlert = CorridorAlert(
            certainty = AlertCertainty.ESTIMATED_CONGESTION,
            zone = CorridorZone.NEAR_5KM,
            ewiScore = 80,
            roadName = "경부고속도로",
            distanceKm = 3.2,
            aheadSpeedKmh = 20.0,
            speedDropPct = 40,
            upstreamDiffKmh = 60,
            dataAgeMin = 4,
            sourceLabel = "ITS",
            lat = 35.89,
            lng = 128.60,
            headline = "[추정 정체] 경부고속도로 전방 3.2km 정체 예상",
            detailOneLine = "시속 20km · 4분 전 기준",
            ttsScript = "전방 3.2킬로미터 경부고속도로 정체 예상 구간입니다.",
            cooldownKey = "corr_cong_경부고속도로_0",
            cooldownMin = 20,
            escalationRank = CorridorZone.NEAR_5KM.escalationRank,
        )
        // 같은 등급이면 5분 경과해도 쿨다운 차단
        assertFalse(CorridorEarlyWarningEngine.shouldNotifyWithEscalation(t0, CorridorZone.NEAR_5KM.escalationRank, nearAlert, t0 + 5 * 60_000L))
        // 15km(0) -> 5km(2) 근접 승격이면 5분 경과 후 1회 재알림 허용
        assertTrue(CorridorEarlyWarningEngine.shouldNotifyWithEscalation(t0, CorridorZone.FAR_15KM.escalationRank, nearAlert, t0 + 5 * 60_000L))
    }

    @Test
    fun adaptiveGpsPollingSlowsDownWhenStationary() {
        val fast = CorridorEarlyWarningEngine.recommendGpsPolling(speedKmh = 90, stationaryDurationMs = 0L)
        val sleep = CorridorEarlyWarningEngine.recommendGpsPolling(speedKmh = 0, stationaryDurationMs = 6L * 60_000L)
        assertEquals(3_000L, fast.intervalMs)
        assertEquals(60_000L, sleep.intervalMs)
    }
}
