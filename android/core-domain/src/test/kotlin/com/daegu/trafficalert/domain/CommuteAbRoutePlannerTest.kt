package com.daegu.trafficalert.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommuteAbRoutePlannerTest {
    private fun line(lng: Double, latFrom: Double = 35.85): List<WaypointLatLng> =
        (0..8).map { step -> WaypointLatLng(latFrom + step * 0.008, lng) }

    private fun learned(
        days: Int = 5,
        status: String = "CONFIRMED",
        roundTrip: Boolean = true,
        bucket: Int = 16,
        endLat: Double = 35.91,
    ) = LearnedCommuteRoute(
        routeId = "rp_test",
        displayName = "달구벌대로 동쪽 방면",
        roadName = "달구벌대로",
        entryLat = 35.85,
        entryLng = 128.55,
        endLat = endLat,
        endLng = 128.70,
        distinctDays = days,
        hasRoundTrip = roundTrip,
        status = status,
        timeBucket30m = bucket,
        visitCount = days,
    )

    @Test
    fun extractsPrimaryAndADivergingDetourFromOsrmAlternatives() {
        val primary = OsrmRouteOption(line(128.60), durationSec = 1500.0, distanceM = 12000.0)
        val detour = OsrmRouteOption(line(128.66), durationSec = 1700.0, distanceM = 14000.0)
        val extracted = CommuteAbPolylineExtractor.extract(listOf(primary, detour))
        assertNotNull(extracted)
        assertTrue(extracted!!.diverged)
        assertEquals(primary.waypoints, extracted.routeA)
        assertEquals(detour.waypoints, extracted.routeB)
        assertTrue(extracted.divergenceRatio >= CommuteAbPolylineExtractor.MIN_DIVERGENCE_RATIO)
    }

    @Test
    fun dropsNearDuplicateAlternativeInsteadOfPretendingItIsADetour() {
        val primary = OsrmRouteOption(line(128.60), durationSec = 1400.0, distanceM = 11000.0)
        val almostSame = OsrmRouteOption(line(128.6004), durationSec = 1410.0, distanceM = 11100.0)
        val extracted = CommuteAbPolylineExtractor.extract(listOf(primary, almostSame))
        assertNotNull(extracted)
        assertFalse(extracted!!.diverged)
        assertEquals(extracted.routeA, extracted.routeB)
    }

    @Test
    fun comparisonLineShowsRawMinutesSaved() {
        assertEquals(
            "A경로 27분 vs B우회로 23분(-4분)",
            CommuteAbFormatter.comparisonLine(27, 23, diverged = true),
        )
        assertEquals(
            "A경로 20분 · 실제 분기 우회 없음",
            CommuteAbFormatter.comparisonLine(20, 20, diverged = false),
        )
    }

    @Test
    fun learnedFiveDayRoundTripBecomesCommuteOdAndReversesInTheEvening() {
        val morning = CommuteOdResolver.resolve(
            hour = 8,
            learned = listOf(learned(bucket = 16)),
            starred = emptyList(),
            explicitOrigin = null,
            explicitDest = null,
            baselineMin = 30,
            morningArrival = "08:15",
            eveningArrival = "18:45",
        )
        assertEquals("LEARNED", morning!!.source)
        assertEquals(35.85, morning.originLat, 0.001)
        assertEquals(35.91, morning.destLat, 0.001)

        val evening = CommuteOdResolver.resolve(
            hour = 18,
            learned = listOf(learned(bucket = 16)),
            starred = emptyList(),
            explicitOrigin = null,
            explicitDest = null,
            baselineMin = 30,
            morningArrival = "08:15",
            eveningArrival = "18:45",
        )
        assertEquals(35.91, evening!!.originLat, 0.001)
        assertEquals(35.85, evening.destLat, 0.001)
        assertTrue(evening.titleKo.contains("복귀"))
    }

    @Test
    fun incompleteLearningDoesNotOverrideACustomOrigin() {
        val custom = CommuteOdResolver.resolve(
            hour = 8,
            learned = listOf(learned(days = 4, status = "CANDIDATE", roundTrip = false)),
            starred = emptyList(),
            explicitOrigin = NamedPoint("성서공단", 35.8520, 128.5100),
            explicitDest = NamedPoint("동대구역", 35.8778, 128.6285),
            baselineMin = 28,
            morningArrival = "08:20",
            eveningArrival = "18:45",
        )
        assertEquals("CUSTOM", custom!!.source)
        assertEquals("성서공단", custom.originLabel)
        assertEquals("08:20", custom.targetArrivalHm)
    }

    @Test
    fun builtInBeomeoBukguTextStaysOnThePresetPath() {
        val kept = CommuteOdResolver.resolve(
            hour = 9,
            learned = emptyList(),
            starred = listOf(
                StarPlace("fp_beomeo", "수성구 범어동", 35.8590, 128.6260, pinned = true),
                StarPlace("fp_bukgu", "대구 북구", 35.8942, 128.5910, pinned = true),
            ),
            explicitOrigin = NamedPoint("수성구(범어동)", 35.8590, 128.6260),
            explicitDest = NamedPoint("대구 북구", 35.9080, 128.5830),
            baselineMin = 30,
            morningArrival = "08:15",
            eveningArrival = "18:45",
        )
        assertNull(kept)
    }

    @Test
    fun twoUserStarsDefineTheCommuteDirection() {
        val morning = CommuteOdResolver.resolve(
            hour = 7,
            learned = emptyList(),
            starred = listOf(
                StarPlace("fp_beomeo", "범어", 35.8590, 128.6260, pinned = true),
                StarPlace("user_home", "집", 35.8300, 128.6800, pinned = true),
                StarPlace("user_work", "회사", 35.8900, 128.5400, pinned = true),
            ),
            explicitOrigin = null,
            explicitDest = null,
            baselineMin = 25,
            morningArrival = "08:10",
            eveningArrival = "19:00",
        )
        assertEquals("STARRED", morning!!.source)
        assertEquals("집", morning.originLabel)
        assertEquals("회사", morning.destLabel)

        val evening = CommuteOdResolver.resolve(
            hour = 19,
            learned = emptyList(),
            starred = listOf(
                StarPlace("user_home", "집", 35.8300, 128.6800, pinned = true),
                StarPlace("user_work", "회사", 35.8900, 128.5400, pinned = true),
            ),
            explicitOrigin = null,
            explicitDest = null,
            baselineMin = 25,
            morningArrival = "08:10",
            eveningArrival = "19:00",
        )
        assertEquals("회사", evening!!.originLabel)
        assertEquals("집", evening.destLabel)
    }

    @Test
    fun pinnedRouteIsEligibleImmediatelyDuringCommuteHours() {
        val pinned = CommuteOdResolver.resolve(
            hour = 8,
            learned = listOf(learned(days = 1, status = "PINNED", roundTrip = false, bucket = -1)),
            starred = emptyList(),
            explicitOrigin = NamedPoint("성서공단", 35.8520, 128.5100),
            explicitDest = NamedPoint("동대구역", 35.8778, 128.6285),
            baselineMin = 30,
            morningArrival = "08:15",
            eveningArrival = "18:45",
        )
        assertEquals("LEARNED", pinned!!.source)
    }

    @Test
    fun learnedRouteIsNotForcedOutsideCommuteHours() {
        val noon = CommuteOdResolver.resolve(
            hour = 13,
            learned = listOf(learned()),
            starred = emptyList(),
            explicitOrigin = NamedPoint("성서공단", 35.8520, 128.5100),
            explicitDest = NamedPoint("동대구역", 35.8778, 128.6285),
            baselineMin = 30,
            morningArrival = "08:15",
            eveningArrival = "18:45",
        )
        assertEquals("CUSTOM", noon!!.source)
    }
}
