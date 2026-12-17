package com.daegu.trafficalert.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CongestionTruthFilterTest {
    private val t0 = 1_700_000_000_000L

    @Test
    fun rejectsSideStreetAndSingleLaneNoise() {
        val raw = listOf(
            RawWfsRoadLink("l1", "도군로", roadRank = "107", lanes = 1, maxSpeedKmh = 30.0, speedKmh = 12.0, lat = 35.85, lng = 128.60),
            RawWfsRoadLink("l2", "도군로", roadRank = "107", lanes = 1, maxSpeedKmh = 30.0, speedKmh = 14.0, lat = 35.851, lng = 128.601),
            RawWfsRoadLink("l3", "골목길", roadRank = "104", lanes = 2, maxSpeedKmh = 30.0, speedKmh = 10.0, lat = 35.852, lng = 128.602),
            RawWfsRoadLink("l4", "골목길", roadRank = "104", lanes = 2, maxSpeedKmh = 30.0, speedKmh = 11.0, lat = 35.853, lng = 128.603),
        )
        val res = CongestionTruthFilter.filter(raw, emptyMap(), t0)
        assertEquals(0, res.specPassedLinkCount)
        assertTrue(res.verifiedRoads.isEmpty())
    }

    @Test
    fun rejectsSingleLinkTrafficLightSpike() {
        val raw = listOf(
            RawWfsRoadLink("l1", "월배로", roadRank = "104", lanes = 3, maxSpeedKmh = 50.0, speedKmh = 5.0, lat = 35.82, lng = 128.54),
        )
        val cycle1 = CongestionTruthFilter.filter(raw, emptyMap(), t0)
        val cycle2 = CongestionTruthFilter.filter(raw, cycle1.updatedHistory, t0 + 5 * 60_000L)
        assertTrue(cycle1.verifiedRoads.isEmpty())
        assertTrue(cycle2.verifiedRoads.isEmpty())
    }

    @Test
    fun confirmsMultiLinkRoadOnlyAfterTwoDistinctCycles() {
        val raw = listOf(
            RawWfsRoadLink("s1", "신천대로", roadRank = "102", lanes = 3, maxSpeedKmh = 80.0, speedKmh = 24.0, lat = 35.880, lng = 128.600, lengthM = 180.0),
            RawWfsRoadLink("s2", "신천대로", roadRank = "102", lanes = 3, maxSpeedKmh = 80.0, speedKmh = 28.0, lat = 35.885, lng = 128.598, lengthM = 180.0),
        )
        // 1주기: 보류 (아직 1회만 관측됨)
        val c1 = CongestionTruthFilter.filter(raw, emptyMap(), t0)
        assertTrue(c1.verifiedRoads.isEmpty())

        // 30초 뒤 재폴링: 같은 5분 주기이므로 여전히 1주기 취급
        val c1Dup = CongestionTruthFilter.filter(raw, c1.updatedHistory, t0 + 30_000L)
        assertTrue(c1Dup.verifiedRoads.isEmpty())

        // 5분 뒤 2주기: 확정 승격
        val c2 = CongestionTruthFilter.filter(raw, c1Dup.updatedHistory, t0 + 5 * 60_000L)
        assertEquals(1, c2.verifiedRoads.size)
        val verified = c2.verifiedRoads.first()
        assertEquals("신천대로", verified.roadName)
        assertEquals(26.0, verified.medianSpeedKmh, 0.01)
        assertEquals(2, verified.sustainedCycles)
        assertTrue(verified.isExpresswayOrHighway)
    }

    @Test
    fun passesImmediatelyWhenOfficialIncidentExistsOnRoad() {
        val raw = listOf(
            RawWfsRoadLink("s1", "신천동로", roadRank = "102", lanes = 2, maxSpeedKmh = 60.0, speedKmh = 18.0, lat = 35.870, lng = 128.605),
        )
        val res = CongestionTruthFilter.filter(
            rawLinks = raw,
            previousHistory = emptyMap(),
            nowMs = t0,
            officialIncidentRoads = setOf("신천동로"),
        )
        assertEquals(1, res.verifiedRoads.size)
        assertEquals("신천동로", res.verifiedRoads.first().roadName)
    }
}
