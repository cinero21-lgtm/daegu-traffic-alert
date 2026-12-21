package com.daegu.trafficalert.domain

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrafficBreakingNewsFilterTest {
    private val now = 1_700_000_000_000L

    @Test
    fun acceptsFreshDaeguTrafficBreakingNewsAndDeduplicates() {
        val fresh = RawNewsItem(
            title = "[속보] 대구 신천대로 침산교 인근 다중 추돌 사고로 일부 차로 통제 - 매일신문",
            source = "매일신문",
            pubEpochMs = now - 8 * 60_000L,
        )
        val picked = TrafficBreakingNewsFilter.selectBest(
            items = listOf(fresh),
            currentRoadName = "신천대로",
            alreadySpokenTitles = emptyList(),
            nowMs = now,
        )
        assertNotNull(picked)
        assertTrue(picked!!.narrationScript.startsWith("실시간 교통 속보입니다."))

        // 다른 언론사의 같은 사건 기사는 중복 차단
        val duplicateOutlet = RawNewsItem(
            title = "대구 신천대로 침산교 부근 다중 추돌 사고 차로 통제 - 연합뉴스",
            source = "연합뉴스",
            pubEpochMs = now - 5 * 60_000L,
        )
        val dup = TrafficBreakingNewsFilter.selectBest(
            items = listOf(duplicateOutlet),
            currentRoadName = "신천대로",
            alreadySpokenTitles = listOf(picked.cleanTitle),
            nowMs = now,
        )
        assertNull(dup)
    }

    @Test
    fun rejectsStaleAndNonRealtimeFollowUpNews() {
        val oldNews = RawNewsItem(
            title = "[속보] 대구 신천대로 차량 화재 전면 통제",
            source = "KBS",
            pubEpochMs = now - 70 * 60_000L,
        )
        val courtNews = RawNewsItem(
            title = "대구 교통사고 운전자 1심 재판 실형 선고",
            source = "영남일보",
            pubEpochMs = now - 5 * 60_000L,
        )
        val unrelatedRegion = RawNewsItem(
            title = "[속보] 서울 올림픽대로 다중 추돌 정체",
            source = "YTN",
            pubEpochMs = now - 3 * 60_000L,
        )
        assertNull(
            TrafficBreakingNewsFilter.selectBest(
                items = listOf(oldNews, courtNews, unrelatedRegion),
                currentRoadName = "신천대로",
                alreadySpokenTitles = emptyList(),
                nowMs = now,
            )
        )
    }
}
