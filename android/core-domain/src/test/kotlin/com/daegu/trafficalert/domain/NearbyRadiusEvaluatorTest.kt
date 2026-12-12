package com.daegu.trafficalert.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NearbyRadiusEvaluatorTest {

    // 수성구 범어네거리 기준점
    private val beomeoLat = 35.8590
    private val beomeoLng = 128.6260

    @Test
    fun filtersEventsStrictlyWithin3kmRadius() {
        val events = listOf(
            // ~0.22km (수성구청)
            NearbyEventInput("e1", "수성구청 1차로 도로공사", "공사", "달구벌대로", 35.8586, 128.6284),
            // ~2.1km (동대구역)
            NearbyEventInput("e2", "동대구역 구간 정체", "정체", "동대구로", 35.8778, 128.6285),
            // ~6.6km (대구 북구 침산/노원) -> 3km 밖
            NearbyEventInput("e3", "북구 침산교 사고", "사고", "신천대로", 35.9080, 128.5830),
        )

        val result = NearbyRadiusEvaluator.filterAndRank(
            userLat = beomeoLat,
            userLng = beomeoLng,
            radiusKm = 3.0,
            events = events,
        )

        assertEquals(2, result.size)
        assertTrue(result.any { it.event.id == "e1" })
        assertTrue(result.any { it.event.id == "e2" })
        assertFalse(result.any { it.event.id == "e3" })
    }

    @Test
    fun blocksEventsWhenUserIsOutsideDaegu() {
        val seoulLat = 37.5665
        val seoulLng = 126.9780
        val events = listOf(
            NearbyEventInput("e1", "서울 인근 테스트", "사고", "세종대로", 37.5670, 126.9785),
        )

        val result = NearbyRadiusEvaluator.filterAndRank(seoulLat, seoulLng, events = events)
        assertTrue(result.isEmpty())
    }

    @Test
    fun prioritizesAheadEventsWhenDrivingNorth() {
        // 북쪽(0도)으로 40km/h 주행 중: 동대구역(북쪽 ~2.1km) vs 수성못(남쪽 ~2.1km)
        val northEvent = NearbyEventInput("north", "동대구로 정체", "정체", "동대구로", 35.8778, 128.6260)
        val southEvent = NearbyEventInput("south", "수성못길 정체", "정체", "수성못길", 35.8402, 128.6260)

        val result = NearbyRadiusEvaluator.filterAndRank(
            userLat = beomeoLat,
            userLng = beomeoLng,
            userBearingDeg = 0f,
            userSpeedKmh = 40,
            radiusKm = 3.0,
            events = listOf(southEvent, northEvent),
        )

        assertEquals(2, result.size)
        assertEquals("north", result[0].event.id)
        assertTrue(result[0].isAhead)
        assertEquals("전방", result[0].directionLabel)
        assertFalse(result[1].isAhead)
        assertEquals("주변", result[1].directionLabel)
    }

    @Test
    fun deduplicatesSameEventWithin30MinCooldown() {
        val ev = NearbyEventInput("L93177", "범어동 도로공사", "공사", "달구벌대로", 35.8586, 128.6284, timeRange = "08:00~09:00")
        val matches = NearbyRadiusEvaluator.filterAndRank(beomeoLat, beomeoLng, events = listOf(ev))
        val key = matches.first().dedupKey
        val now = 1_700_000_000_000L

        val blocked = NearbyRadiusEvaluator.filterNewAlerts(matches, mapOf(key to now - 10 * 60_000L), now)
        assertTrue(blocked.isEmpty())

        val allowed = NearbyRadiusEvaluator.filterNewAlerts(matches, mapOf(key to now - 31 * 60_000L), now)
        assertEquals(1, allowed.size)
        assertTrue(NearbyRadiusEvaluator.formatNotificationText(allowed.first()).contains("대구교통센터 08:00~09:00"))
    }
}
