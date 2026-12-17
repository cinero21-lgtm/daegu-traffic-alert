package com.daegu.trafficalert.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CongestionGradeEvaluatorTest {
    @Test
    fun expresswayThresholdsMatchSpec() {
        assertEquals(CongestionLevel.FREE, CongestionGradeEvaluator.evaluate("경부고속도로 북대구IC", 85.0).level)
        assertEquals(CongestionLevel.LIGHT, CongestionGradeEvaluator.evaluate("경부고속도로 북대구IC", 70.0).level)
        assertEquals(CongestionLevel.MODERATE, CongestionGradeEvaluator.evaluate("경부고속도로 북대구IC", 45.0).level)
        assertEquals(CongestionLevel.SEVERE, CongestionGradeEvaluator.evaluate("경부고속도로 북대구IC", 25.0).level)
        val ext = CongestionGradeEvaluator.evaluate("경부고속도로 북대구IC", 12.0)
        assertEquals(CongestionLevel.EXTREME, ext.level)
        assertEquals(RoadClass.EXPRESSWAY, ext.roadClass)
        assertTrue(ext.standstillScore >= 70)
    }

    @Test
    fun urbanHighwayThresholdsMatchSpec() {
        assertEquals(CongestionLevel.FREE, CongestionGradeEvaluator.evaluate("신천대로", 55.0).level)
        assertEquals(CongestionLevel.LIGHT, CongestionGradeEvaluator.evaluate("신천대로", 44.0).level)
        assertEquals(CongestionLevel.MODERATE, CongestionGradeEvaluator.evaluate("신천대로", 33.0).level)
        assertEquals(CongestionLevel.SEVERE, CongestionGradeEvaluator.evaluate("신천대로", 20.0).level)
        assertEquals(CongestionLevel.EXTREME, CongestionGradeEvaluator.evaluate("신천대로", 10.0).level)
    }

    @Test
    fun urbanArterialThresholdsDifferFromExpressway() {
        // 40km/h is FREE on urban arterial, MODERATE on expressway
        assertEquals(CongestionLevel.FREE, CongestionGradeEvaluator.evaluate("달구벌대로 범어네거리", 40.0).level)
        assertEquals(CongestionLevel.MODERATE, CongestionGradeEvaluator.evaluate("경부고속도로", 40.0).level)

        assertEquals(CongestionLevel.LIGHT, CongestionGradeEvaluator.evaluate("달구벌대로 범어네거리", 24.0).level)
        assertEquals(CongestionLevel.MODERATE, CongestionGradeEvaluator.evaluate("달구벌대로 범어네거리", 17.0).level)
        assertEquals(CongestionLevel.SEVERE, CongestionGradeEvaluator.evaluate("달구벌대로 범어네거리", 10.0).level)
        assertEquals(CongestionLevel.EXTREME, CongestionGradeEvaluator.evaluate("달구벌대로 범어네거리", 3.5).level)
    }

    @Test
    fun frequentRouteLearningAndEventMatchingWork() {
        val now = 1_700_000_000_000L
        val places = FrequentRouteTracker.defaultDaeguPlaces(now)
        val corridors = FrequentRouteTracker.defaultDaeguCorridors(now)

        // Event near 동대구로 / 신천대로 corridor between 범어동 and 북구
        val match = FrequentRouteTracker.matchEvent(35.8760, 128.6085, places, corridors)
        assertNotNull(match)
        assertTrue(match!!.isCorridor)

        // Driving past at 40km/h must NOT create a fake frequent place
        val (afterDriveBy, driveByPlace) = FrequentRouteTracker.recordLocationVisit(
            places, 35.8400, 128.5600, "단순통과", now, speedKmh = 40, dayKey = "2026-12-17",
        )
        assertEquals(places.size, afterDriveBy.size)
        assertEquals(null, driveByPlace)

        // 1st stationary visit -> candidate (not confirmed yet)
        val (after1, p1) = FrequentRouteTracker.recordLocationVisit(
            places, 35.8778, 128.6285, "동대구역", now, speedKmh = 0, dayKey = "2026-12-17",
        )
        assertNotNull(p1)
        assertEquals(false, p1!!.isConfirmed)

        // 2nd visit on a DIFFERENT day -> automatically confirmed!
        val (after2, p2) = FrequentRouteTracker.recordLocationVisit(
            after1, 35.8782, 128.6288, "동대구역", now + 24L * 60 * 60_000L, speedKmh = 0, dayKey = "2026-12-18",
        )
        assertNotNull(p2)
        assertEquals(p1.id, p2!!.id)
        assertEquals(2, p2.distinctVisitDays)
        assertTrue(p2.isConfirmed)
        assertTrue(after2.size >= 3)
    }
}
