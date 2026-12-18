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

        val near = CctvMatcher.findNearby(35.8600, 128.6265, catalog, maxRadiusKm = 1.2)
        assertEquals(1, near.size)
        assertEquals("범어네거리", near[0].node.name)

        // Far away in 달성군 -> no CCTV within 1.2km (white pinpoint fallback!)
        val far = CctvMatcher.findNearby(35.7200, 128.4500, catalog, maxRadiusKm = 1.2)
        assertTrue(far.isEmpty())
    }

    @Test
    fun mergesAtmsAndItsCatalogsWithoutDuplicatesAndHandlesEmptyFallback() {
        val atms = listOf(
            DaeguCctvNode("05-1", "범어네거리", 45, 35.8590, 128.6260, CctvMatcher.buildDaeguHlsUrl(45), "", true, "대구ATMS"),
        )
        val its = listOf(
            // Duplicate within 80m of 범어네거리 -> skipped
            DaeguCctvNode("its-1", "범어네거리ITS", 0, 35.8591, 128.6261, "https://its.example/1.m3u8", "", true, "ITS"),
            // Highway CCTV on 경부고속도로 북대구IC -> added
            DaeguCctvNode("its-2", "북대구IC", 0, 35.9135, 128.5790, "https://its.example/2.m3u8", "", true, "ITS"),
            // Empty URL -> ignored
            DaeguCctvNode("its-3", "영상없음", 0, 35.9000, 128.5800, "", "", true, "ITS"),
        )
        val merged = CctvMatcher.mergeCatalogs(atms, its)
        assertEquals(2, merged.size)
        assertEquals("북대구IC", merged[1].name)

        // Empty catalog (network error) returns empty safely
        assertTrue(CctvMatcher.findNearby(35.8590, 128.6260, emptyList()).isEmpty())
    }

    @Test
    fun findAheadPrefersTheCameraInFrontOfTheVehicle() {
        val catalog = listOf(
            DaeguCctvNode("south", "남쪽", 1, 35.8550, 128.6000, CctvMatcher.buildDaeguHlsUrl(1), "", true),
            DaeguCctvNode("north", "북쪽", 2, 35.8680, 128.6000, CctvMatcher.buildDaeguHlsUrl(2), "", true),
        )
        val ahead = CctvMatcher.findAhead(35.8600, 128.6000, bearingDeg = 0.0, catalog = catalog)
        assertEquals("북쪽", ahead?.node?.name)
    }
}
