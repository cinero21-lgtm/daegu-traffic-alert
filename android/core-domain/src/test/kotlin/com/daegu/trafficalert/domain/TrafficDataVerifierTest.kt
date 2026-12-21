package com.daegu.trafficalert.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrafficDataVerifierTest {
    private val now = 1_700_000_000_000L

    private fun directedLink(
        road: String,
        lat: Double,
        lng: Double,
        speed: Double,
        lengthM: Double = 220.0,
    ) = DirectedRoadLink(
        linkId = "l1", fNode = "f", tNode = "t", roadName = road,
        roadRank = "104", lanes = 3, maxSpeedKmh = 60.0, speedKmh = speed,
        linkInfoCd = if (speed < 20.0) "03" else "01",
        startLat = lat, startLng = lng, endLat = lat + 0.001, endLng = lng,
        midLat = lat, midLng = lng, linkBearingDeg = 0.0, lengthM = lengthM,
    )

    @Test
    fun rejectsMicroLinksAndAlleysMisTaggedAsArterial() {
        // 호국로 11.9m 정지선 초단거리 링크 -> 오탐 제외
        assertFalse(TrafficDataVerifier.isReliableRoadLink("호국로", "104", 5, 70.0, 11.98))
        // 중앙대로22길 (road_rank=104로 잘못 태깅된 골목길) -> 제외
        assertFalse(TrafficDataVerifier.isReliableRoadLink("중앙대로22길", "104", 2, 50.0, 120.0))
        // 정상 간선도로 220m 링크 -> 통과
        assertTrue(TrafficDataVerifier.isReliableRoadLink("달구벌대로", "104", 4, 60.0, 220.0))
    }

    @Test
    fun rejectsPedestrianAndBicyclePathOutbreaks() {
        val ped = RawIncidentCandidate(
            title = "[보행자침입] 북구 침산동 600",
            category = "보행자침입",
            locationText = "북구 침산동",
            sourceName = "대구레이더",
            lat = 35.89, lng = 128.59,
            isFullControlRaw = false,
            updatedEpochMs = now - 60_000L,
        )
        assertEquals(VerificationTier.REJECTED, TrafficDataVerifier.verifyIncident(ped, emptyList(), now).tier)

        val bike = RawIncidentCandidate(
            title = "<통제> 신천좌안하단도로 1차로 공사",
            category = "통제",
            locationText = "대구 남구 신천서쪽자전거길 85",
            sourceName = "대구교통센터",
            lat = 35.85, lng = 128.60,
            isFullControlRaw = true,
        )
        assertEquals(VerificationTier.REJECTED, TrafficDataVerifier.verifyIncident(bike, emptyList(), now).tier)
    }

    @Test
    fun downgradesPartialLaneConstructionWhenTrafficIsFlowingFreely() {
        val cons = RawIncidentCandidate(
            title = "<공사> 동대구로 동대구역네거리 4차로 도로공사",
            category = "공사",
            locationText = "동대구로",
            sourceName = "대구교통센터",
            lat = 35.877, lng = 128.628,
            isFullControlRaw = false,
            endEpochMs = now + 3600_000L,
        )
        val fastNearby = listOf(directedLink("동대구로", 35.877, 128.628, speed = 46.0))
        val res = TrafficDataVerifier.verifyIncident(cons, fastNearby, now)
        assertEquals(VerificationTier.INFO_ONLY, res.tier)
        assertFalse(res.isTrueFullControl)
    }

    @Test
    fun rejectsRadarBlipWhenNearbySpeedIsFreeFlowing() {
        val radar = RawIncidentCandidate(
            title = "[정지차량] 신천대로",
            category = "정지차량",
            locationText = "신천대로",
            sourceName = "대구레이더",
            lat = 35.870, lng = 128.602,
            isFullControlRaw = false,
            updatedEpochMs = now - 120_000L,
        )
        val fastNearby = listOf(directedLink("신천대로", 35.870, 128.602, speed = 58.0))
        assertEquals(VerificationTier.REJECTED, TrafficDataVerifier.verifyIncident(radar, fastNearby, now).tier)

        // 반면 주변 속도가 18km/h로 실제 정체 중이면 교차검증 통과!
        val slowNearby = listOf(directedLink("신천대로", 35.870, 128.602, speed = 18.0))
        val verified = TrafficDataVerifier.verifyIncident(radar, slowNearby, now)
        assertEquals(VerificationTier.VERIFIED_ALERT, verified.tier)
        assertTrue(verified.confidencePct >= 80)
    }

    @Test
    fun rejectsFutureExpiredAndUndatedNonRealtimeEvents() {
        // 1) 아직 시작하지 않은 내일 예정 공사 -> 제외
        val futureCons = RawIncidentCandidate(
            title = "<공사> 달구벌대로 포장공사 예정",
            category = "공사",
            locationText = "달구벌대로",
            sourceName = "대구교통센터",
            lat = 35.86, lng = 128.60,
            isFullControlRaw = false,
            startEpochMs = now + 2 * 3600_000L,
            endEpochMs = now + 6 * 3600_000L,
        )
        assertEquals(VerificationTier.REJECTED, TrafficDataVerifier.verifyIncident(futureCons, emptyList(), now).tier)

        // 2) 이미 종료된 공사 -> 제외
        val expiredCons = RawIncidentCandidate(
            title = "<공사> 신천대로 야간 보수",
            category = "공사",
            locationText = "신천대로",
            sourceName = "대구교통센터",
            lat = 35.87, lng = 128.60,
            isFullControlRaw = false,
            startEpochMs = now - 5 * 3600_000L,
            endEpochMs = now - 60_000L,
        )
        assertEquals(VerificationTier.REJECTED, TrafficDataVerifier.verifyIncident(expiredCons, emptyList(), now).tier)

        // 3) 시각 정보 자체가 없는 비실시간 이벤트 -> 제외
        val undated = RawIncidentCandidate(
            title = "<공사> 출처 시각 미상 공사",
            category = "공사",
            locationText = "중앙대로",
            sourceName = "대구교통센터",
            lat = 35.87, lng = 128.59,
            isFullControlRaw = false,
        )
        assertEquals(VerificationTier.REJECTED, TrafficDataVerifier.verifyIncident(undated, emptyList(), now).tier)

        // 4) 정체 속도 레코드 신선도(15분 이내만 실시간 인정)
        assertTrue(TrafficDataVerifier.isRealtimeTrafficRecord(now - 5 * 60_000L, now))
        assertFalse(TrafficDataVerifier.isRealtimeTrafficRecord(now - 20 * 60_000L, now))
        assertFalse(TrafficDataVerifier.isRealtimeTrafficRecord(null, now))
    }
}
