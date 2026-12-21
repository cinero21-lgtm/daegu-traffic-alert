package com.daegu.trafficalert.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveRoadControlEngineTest {
    private fun link(
        id: String,
        fNode: String,
        tNode: String,
        road: String,
        sLat: Double,
        sLng: Double,
        eLat: Double,
        eLng: Double,
        spd: Double,
        bearing: Double,
    ): DirectedRoadLink = DirectedRoadLink(
        linkId = id,
        fNode = fNode,
        tNode = tNode,
        roadName = road,
        roadRank = "102",
        lanes = 3,
        maxSpeedKmh = 80.0,
        speedKmh = spd,
        linkInfoCd = if (spd < 20.0) "03" else if (spd < 35.0) "02" else "01",
        startLat = sLat,
        startLng = sLng,
        endLat = eLat,
        endLng = eLng,
        midLat = (sLat + eLat) / 2.0,
        midLng = (sLng + eLng) / 2.0,
        linkBearingDeg = bearing,
        lengthM = 600.0,
    )

    @Test
    fun matchesCorrectCarriagewayAndTracesOnlyForwardGraph() {
        // 신천대로 남행(180도): n0 -> n1 -> n2 -> n3 (앞쪽 2링크 심한 정체 14km/h)
        // 신천대로 북행(0도): 반대 차선 (완전 정체 5km/h) -> 반드시 무시되어야 함!
        val links = listOf(
            link("s0", "n0", "n1", "신천대로", 35.870, 128.602, 35.865, 128.602, 58.0, 180.0),
            link("s1", "n1", "n2", "신천대로", 35.865, 128.602, 35.860, 128.602, 16.0, 180.0),
            link("s2", "n2", "n3", "신천대로", 35.860, 128.602, 35.855, 128.602, 14.0, 180.0),
            // 반대 차선 (북행 0도)
            link("n_opp", "x0", "x1", "신천대로", 35.865, 128.6022, 35.870, 128.6022, 5.0, 0.0),
        )

        // 북행(0도)으로 주행 중일 때는 반대 차선(남행 s1,s2) 정체를 절대 알리지 않아야 함
        val northSnap = LiveRoadControlEngine.evaluate(
            lat = 35.8675,
            lng = 128.6022,
            gpsBearingDeg = 0.0,
            userSpeedKmh = 55.0,
            localLinks = links,
            incidents = emptyList(),
            previousRoadName = null,
            previousForwardAvgSpeedKmh = null,
        )
        assertEquals("n_opp", northSnap.currentLinkId)
        assertEquals(ControlRuleId.NONE, northSnap.activeRule)
        assertNull(northSnap.spokenNarration)

        // 남행(180도)으로 주행 중일 때는 s0에 매칭되고, t_node->f_node로 s1, s2를 추적해 Rule 2 발동!
        val southSnap = LiveRoadControlEngine.evaluate(
            lat = 35.8675,
            lng = 128.6020,
            gpsBearingDeg = 180.0,
            userSpeedKmh = 55.0,
            localLinks = links,
            incidents = emptyList(),
            previousRoadName = null,
            previousForwardAvgSpeedKmh = null,
        )
        assertEquals("s0", southSnap.currentLinkId)
        assertEquals("신천대로", southSnap.currentRoadName)
        assertEquals(2, southSnap.forwardLinkCount)
        assertEquals(ControlRuleId.RULE_2_ACTIVE_CONGESTION, southSnap.activeRule)
        assertNotNull(southSnap.spokenNarration)
        assertTrue(southSnap.spokenNarration!!.contains("실시간 교통 관제 안내입니다"))
        assertTrue(southSnap.spokenNarration!!.contains("강하게 정체되고 있습니다"))
    }

    @Test
    fun triggersRule3ExpectedCongestionOnSuddenSpeedDrop() {
        val links = listOf(
            link("d0", "a0", "a1", "달구벌대로", 35.860, 128.600, 35.860, 128.606, 48.0, 90.0),
            link("d1", "a1", "a2", "달구벌대로", 35.860, 128.606, 35.860, 128.612, 32.0, 90.0),
            link("d2", "a2", "a3", "달구벌대로", 35.860, 128.612, 35.860, 128.618, 30.0, 90.0),
        )
        // 직전 주기 전방 평균 48km/h -> 현재 31km/h (-35% 급감)
        val snap = LiveRoadControlEngine.evaluate(
            lat = 35.860,
            lng = 128.603,
            gpsBearingDeg = 90.0,
            userSpeedKmh = 46.0,
            localLinks = links,
            incidents = emptyList(),
            previousRoadName = "달구벌대로",
            previousForwardAvgSpeedKmh = 48.0,
        )
        assertEquals(ControlRuleId.RULE_3_EXPECTED_CONGESTION, snap.activeRule)
        assertTrue(snap.spokenNarration!!.startsWith("정체 예상 주의 안내입니다."))
        assertTrue(snap.spokenNarration!!.contains("교통량이 급증하며"))
    }
}
