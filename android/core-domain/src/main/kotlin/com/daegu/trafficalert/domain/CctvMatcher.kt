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
    val provider: String = "대구ATMS",
)

data class MatchedCctv(
    val node: DaeguCctvNode,
    val distanceKm: Double,
)

/**
 * 대구광역시 ATMS(무인증 186대) + 국가교통정보센터 ITS(선택 키·고속도로/국도 확장)
 * 공개 CCTV 목록을 통합 관리하고, 핀포인트 반경 내 가장 가까운 CCTV를 매칭한다.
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

    /**
     * 대구 ATMS(주 소스)와 ITS 오픈API(보조 고속도로·국도 소스)를 병합하고
     * 반경 80m 이내 동일 지점 중복 CCTV를 제거한다.
     */
    fun mergeCatalogs(
        primaryAtms: List<DaeguCctvNode>,
        secondaryIts: List<DaeguCctvNode>,
    ): List<DaeguCctvNode> {
        if (secondaryIts.isEmpty()) return primaryAtms
        val merged = primaryAtms.toMutableList()
        for (its in secondaryIts) {
            if (!its.active || its.streamUrl.isBlank()) continue
            val duplicated = merged.any { existing ->
                FrequentRouteTracker.haversineKm(existing.lat, existing.lng, its.lat, its.lng) <= 0.08
            }
            if (!duplicated) merged.add(its)
        }
        return merged
    }

    fun findNearby(
        lat: Double,
        lng: Double,
        catalog: List<DaeguCctvNode>,
        maxRadiusKm: Double = DEFAULT_MATCH_RADIUS_KM,
        maxCount: Int = 3,
    ): List<MatchedCctv> {
        if (catalog.isEmpty()) return emptyList()
        return catalog.asSequence()
            .filter { it.active && it.streamUrl.isNotBlank() }
            .map { node ->
                val d = FrequentRouteTracker.haversineKm(lat, lng, node.lat, node.lng)
                MatchedCctv(node = node, distanceKm = (d * 100.0).roundToInt() / 100.0)
            }
            .filter { it.distanceKm <= maxRadiusKm }
            .sortedBy { it.distanceKm }
            .take(maxCount)
            .toList()
    }

    /**
     * 진행 방향 전방 콘 안의 가장 가까운 CCTV. 방위각이 없으면 최단거리로 폴백한다.
     */
    fun findAhead(
        lat: Double,
        lng: Double,
        bearingDeg: Double?,
        catalog: List<DaeguCctvNode>,
        maxRadiusKm: Double = 1.6,
        coneDeg: Double = 55.0,
    ): MatchedCctv? {
        val nearby = findNearby(lat, lng, catalog, maxRadiusKm = maxRadiusKm, maxCount = 12)
        if (nearby.isEmpty()) return null
        if (bearingDeg == null) return nearby.first()
        return nearby.filter { matched ->
            val bearingToCam = ForwardExpresswayDetector.bearingDeg(lat, lng, matched.node.lat, matched.node.lng)
            ForwardExpresswayDetector.angularDiffDeg(bearingDeg, bearingToCam) <= coneDeg
        }.minByOrNull { it.distanceKm } ?: nearby.first()
    }
}
