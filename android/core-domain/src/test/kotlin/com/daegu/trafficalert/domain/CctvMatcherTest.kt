package com.daegu.trafficalert.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CctvMatcherTest {
    @Test
    fun buildsCorrectDaeguLiveServerBuckets() {
        assertEquals(
            "https://carcctv.daegu.go.kr/live1/_definst_/ch8.stream/playlist.m3u8",
            CctvMatcher.buildDaeguHlsUrl(8),
        )
        assertEquals(
            "https://carcctv.daegu.go.kr/live2/_definst_/ch89.stream/playlist.m3u8",
            CctvMatcher.buildDaeguHlsUrl(89),
        )
        assertEquals(
            "https://carcctv.daegu.go.kr/live3/_definst_/ch181.stream/playlist.m3u8",
            CctvMatcher.buildDaeguHlsUrl(181),
        )
        assertEquals(
            "https://carcctv.daegu.go.kr/live4/_definst_/ch271.stream/playlist.m3u8",
            CctvMatcher.buildDaeguHlsUrl(271),
        )
        assertEquals(
            "https://carcctv.daegu.go.kr/live5/_definst_/ch320.stream/playlist.m3u8",
            CctvMatcher.buildDaeguHlsUrl(320),
        )
    }

    @Test
    fun matchesNearbyCctvsAndReturnsEmptyWhenNoneWithinRadius() {
        val catalog = listOf(
            DaeguCctvNode("05-1", "범어네거리", 45, 35.8590, 128.6260, CctvMatcher.buildDaeguHlsUrl(45), "", true),
            DaeguCctvNode("05-2", "동대구역", 89, 35.8778, 128.6285, CctvMatcher.buildDaeguHlsUrl(89), "", true),
            DaeguCctvNode("05-3", "점검중CCTV", 12, 35.8591, 128.6261, CctvMatcher.buildDaeguHlsUrl(12), "", false),
        )

        // Near 범어네거리 -> matches 범어네거리, skips inactive
        val near = CctvMatcher.findNearby(35.8600, 128.6265, catalog, maxRadiusKm = 1.2)
        assertEquals(1, near.size)
        assertEquals("범어네거리", near[0].node.name)

        // Far away in 달성군 -> no CCTV within 1.2km (white pinpoint fallback!)
        val far = CctvMatcher.findNearby(35.7200, 128.4500, catalog, maxRadiusKm = 1.2)
        assertTrue(far.isEmpty())
    }
}
