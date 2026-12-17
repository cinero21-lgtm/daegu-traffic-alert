package com.daegu.trafficalert.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CongestionForecastEngineTest {
    private val now = 1_700_000_000_000L
    private val beomeo = FrequentPlace(
        id = "fp_beomeo",
        name = "회사(범어)",
        lat = 35.8590,
        lng = 128.6260,
        visitCount = 5,
        lastVisitedEpochMs = now,
        pinnedByUser = true,
        distinctVisitDays = 5,
    )

    @Test
    fun clearWhenNoCongestionAndStableSpeed() {
        val signals = listOf(
            NearbyTrafficSignal(35.8600, 128.6270, 36.0, CongestionLevel.FREE, false, "달구벌대로"),
        )
        val history = listOf(
            SpeedObservation(37.0, now - 10 * 60_000L),
            SpeedObservation(36.5, now - 5 * 60_000L),
        )
        val res = CongestionForecastEngine.evaluatePlace(beomeo, signals, history, 36.0, now)
        assertEquals(ForecastLevel.CLEAR, res.level)
        assertTrue(res.riskScore < 35)
    }

    @Test
    fun predictsLikelyCongestionOnRapidSpeedDropAndSpillback() {
        val signals = listOf(
            // Current speed dropped from 36 -> 21 km/h + nearby severe jam & incident 1.3km away
            NearbyTrafficSignal(35.8600, 128.6270, 21.0, CongestionLevel.LIGHT, false, "달구벌대로"),
            NearbyTrafficSignal(35.8700, 128.6275, 11.0, CongestionLevel.SEVERE, true, "동대구로 사고"),
        )
        val history = listOf(
            SpeedObservation(36.0, now - 10 * 60_000L),
            SpeedObservation(28.0, now - 5 * 60_000L),
        )
        val res = CongestionForecastEngine.evaluatePlace(beomeo, signals, history, 34.0, now)
        assertTrue("Expected LIKELY or IMMINENT, got ${res.level} (${res.riskScore})", res.level.rank >= ForecastLevel.LIKELY.rank)
        assertTrue(res.reasons.isNotEmpty())
    }

    @Test
    fun emaBaselineUpdatesSmoothly() {
        val first = CongestionForecastEngine.updateBaselineEma(null, 32.0)
        assertEquals(32.0, first, 0.01)
        val second = CongestionForecastEngine.updateBaselineEma(first, 20.0)
        assertEquals(29.0, second, 0.01)
    }
}
