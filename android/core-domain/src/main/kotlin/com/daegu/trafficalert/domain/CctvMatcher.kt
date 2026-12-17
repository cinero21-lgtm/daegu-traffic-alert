package com.daegu.trafficalert.domain

import kotlin.math.roundToInt

data class DaeguCctvNode(
    val id: String,
    val name: String,
    val channel: Int,
    val lat: Double,
    val lng: Double,
    val streamUrl: String,
    val viewerUrl: String,
    val active: Boolean = true,
)

data class MatchedCctv(
    val node: DaeguCctvNode,
    val distanceKm: Double,
)

/**
 * 대구광역시 교통종합정보센터(car.daegu.go.kr) 공식 공개 CCTV 186대 좌표와
 * 실시간 HLS(.m3u8) 스트림 URL을 매핑하고, 교통 핀포인트 반경 내 인근 CCTV를 매칭한다.
 */
object CctvMatcher {
    const val DEFAULT_MATCH_RADIUS_KM = 1.2

    fun buildDaeguHlsUrl(channel: Int): String {
        val bucket = when {
            channel <= 75 -> "live1"
            channel <= 150 -> "live2"
            channel <= 255 -> "live3"
            channel <= 300 -> "live4"
            else -> "live5"
        }
        return "https://carcctv.daegu.go.kr/$bucket/_definst_/ch$channel.stream/playlist.m3u8"
    }

    fun buildDaeguViewerUrl(facTypCd: String, facSn: Int): String =
        "https://car.daegu.go.kr/map/cctvViewer/${facTypCd.trim()}-$facSn"

    fun findNearby(
        lat: Double,
        lng: Double,
        catalog: List<DaeguCctvNode>,
        maxRadiusKm: Double = DEFAULT_MATCH_RADIUS_KM,
        maxCount: Int = 3,
    ): List<MatchedCctv> {
        if (catalog.isEmpty()) return emptyList()
        return catalog.asSequence()
            .filter { it.active && it.channel > 0 }
            .map { node ->
                val d = FrequentRouteTracker.haversineKm(lat, lng, node.lat, node.lng)
                MatchedCctv(node = node, distanceKm = (d * 100.0).roundToInt() / 100.0)
            }
            .filter { it.distanceKm <= maxRadiusKm }
            .sortedBy { it.distanceKm }
            .take(maxCount)
            .toList()
    }
}
