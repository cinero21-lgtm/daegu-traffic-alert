package com.daegu.trafficalert.domain

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class FrequentPlace(
    val id: String,
    val name: String,
    val lat: Double,
    val lng: Double,
    val visitCount: Int,
    val lastVisitedEpochMs: Long,
    val pinnedByUser: Boolean = false,
)

data class FrequentCorridor(
    val id: String,
    val label: String,
    val fromLat: Double,
    val fromLng: Double,
    val toLat: Double,
    val toLng: Double,
    val tripCount: Int,
    val typicalHour: Int,
    val lastUsedEpochMs: Long,
)

data class FrequentRouteMatch(
    val label: String,
    val isCorridor: Boolean,
    val distanceKm: Double,
)

/**
 * 스마트폰 GPS 위치 기록을 기기 내부에서만 학습해
 * '내가 자주 가는 위치'와 '자주 다니는 경로(구간)'를 자동 파악하고,
 * 출발 시각 현재 해당 경로/위치에 발생한 정체·서행·막힘 이벤트를 지도와 팝업에 우선 매칭한다.
 */
object FrequentRouteTracker {
    private const val CLUSTER_RADIUS_KM = 0.35
    private const val VISIT_DEBOUNCE_MS = 15L * 60L * 1000L
    private const val PLACE_MATCH_KM = 1.3
    private const val CORRIDOR_MATCH_KM = 1.1

    fun defaultDaeguPlaces(nowMs: Long): List<FrequentPlace> = listOf(
        FrequentPlace(
            id = "fp_beomeo",
            name = "수성구 범어동",
            lat = 35.8590,
            lng = 128.6260,
            visitCount = 5,
            lastVisitedEpochMs = nowMs,
            pinnedByUser = true,
        ),
        FrequentPlace(
            id = "fp_bukgu",
            name = "대구 북구(침산·산격)",
            lat = 35.8942,
            lng = 128.5910,
            visitCount = 5,
            lastVisitedEpochMs = nowMs,
            pinnedByUser = true,
        ),
    )

    fun defaultDaeguCorridors(nowMs: Long): List<FrequentCorridor> = listOf(
        FrequentCorridor(
            id = "fc_beomeo_bukgu",
            label = "수성구(범어동) ⇄ 대구 북구",
            fromLat = 35.8590,
            fromLng = 128.6260,
            toLat = 35.8942,
            toLng = 128.5910,
            tripCount = 10,
            typicalHour = 8,
            lastUsedEpochMs = nowMs,
        ),
    )

    fun recordLocationVisit(
        existingPlaces: List<FrequentPlace>,
        lat: Double,
        lng: Double,
        labelHint: String,
        nowMs: Long,
        pinnedByUser: Boolean = false,
    ): Pair<List<FrequentPlace>, FrequentPlace> {
        val nearest = existingPlaces.minByOrNull { haversineKm(it.lat, it.lng, lat, lng) }
        val nearDist = nearest?.let { haversineKm(it.lat, it.lng, lat, lng) } ?: Double.MAX_VALUE

        if (nearest != null && nearDist <= CLUSTER_RADIUS_KM) {
            val shouldIncrement = pinnedByUser || (nowMs - nearest.lastVisitedEpochMs >= VISIT_DEBOUNCE_MS)
            val updated = nearest.copy(
                name = if (pinnedByUser && labelHint.isNotBlank()) labelHint else nearest.name,
                lat = (nearest.lat * 0.8 + lat * 0.2),
                lng = (nearest.lng * 0.8 + lng * 0.2),
                visitCount = if (shouldIncrement) nearest.visitCount + 1 else nearest.visitCount,
                lastVisitedEpochMs = nowMs,
                pinnedByUser = nearest.pinnedByUser || pinnedByUser,
            )
            val list = existingPlaces.map { if (it.id == nearest.id) updated else it }
                .sortedWith(compareByDescending<FrequentPlace> { it.pinnedByUser }.thenByDescending { it.visitCount })
                .take(15)
            return list to updated
        }

        val cleanName = labelHint.trim().ifBlank { "자주 가는 곳 (${"%.3f".format(lat)}, ${"%.3f".format(lng)})" }
        val created = FrequentPlace(
            id = "fp_${nowMs}_${(lat * 1000).roundToInt()}",
            name = cleanName,
            lat = lat,
            lng = lng,
            visitCount = if (pinnedByUser) 3 else 1,
            lastVisitedEpochMs = nowMs,
            pinnedByUser = pinnedByUser,
        )
        val list = (existingPlaces + created)
            .sortedWith(compareByDescending<FrequentPlace> { it.pinnedByUser }.thenByDescending { it.visitCount })
            .take(15)
        return list to created
    }

    fun recordTripTransition(
        existingCorridors: List<FrequentCorridor>,
        from: FrequentPlace,
        to: FrequentPlace,
        nowMs: Long,
        hourOfDay: Int,
    ): List<FrequentCorridor> {
        if (from.id == to.id) return existingCorridors
        val dist = haversineKm(from.lat, from.lng, to.lat, to.lng)
        if (dist < 1.0) return existingCorridors

        val match = existingCorridors.firstOrNull { c ->
            (haversineKm(c.fromLat, c.fromLng, from.lat, from.lng) <= 0.8 &&
                haversineKm(c.toLat, c.toLng, to.lat, to.lng) <= 0.8) ||
                (haversineKm(c.fromLat, c.fromLng, to.lat, to.lng) <= 0.8 &&
                    haversineKm(c.toLat, c.toLng, from.lat, from.lng) <= 0.8)
        }
        if (match != null) {
            val updated = match.copy(
                tripCount = match.tripCount + 1,
                lastUsedEpochMs = nowMs,
            )
            return existingCorridors.map { if (it.id == match.id) updated else it }
                .sortedByDescending { it.tripCount }
                .take(10)
        }

        val created = FrequentCorridor(
            id = "fc_${nowMs}",
            label = "${from.name} ⇄ ${to.name}",
            fromLat = from.lat,
            fromLng = from.lng,
            toLat = to.lat,
            toLng = to.lng,
            tripCount = 1,
            typicalHour = hourOfDay.coerceIn(0, 23),
            lastUsedEpochMs = nowMs,
        )
        return (existingCorridors + created)
            .sortedByDescending { it.tripCount }
            .take(10)
    }

    fun matchEvent(
        eventLat: Double,
        eventLng: Double,
        places: List<FrequentPlace>,
        corridors: List<FrequentCorridor>,
    ): FrequentRouteMatch? {
        var best: FrequentRouteMatch? = null

        for (p in places) {
            if (!p.pinnedByUser && p.visitCount < 2) continue
            val d = haversineKm(eventLat, eventLng, p.lat, p.lng)
            if (d <= PLACE_MATCH_KM && (best == null || d < best.distanceKm)) {
                best = FrequentRouteMatch(
                    label = "자주 가는 위치: ${p.name}",
                    isCorridor = false,
                    distanceKm = (d * 10.0).roundToInt() / 10.0,
                )
            }
        }

        for (c in corridors) {
            val d = pointToSegmentDistanceKm(eventLat, eventLng, c.fromLat, c.fromLng, c.toLat, c.toLng)
            if (d <= CORRIDOR_MATCH_KM && (best == null || d < best.distanceKm)) {
                best = FrequentRouteMatch(
                    label = "자주 가는 경로: ${c.label}",
                    isCorridor = true,
                    distanceKm = (d * 10.0).roundToInt() / 10.0,
                )
            }
        }

        return best
    }

    fun haversineKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2) * sin(dLng / 2)
        return r * 2.0 * atan2(sqrt(a), sqrt(max(0.0, 1.0 - a)))
    }

    private fun pointToSegmentDistanceKm(
        pLat: Double,
        pLng: Double,
        aLat: Double,
        aLng: Double,
        bLat: Double,
        bLng: Double,
    ): Double {
        val cosLat = cos(Math.toRadians((aLat + bLat) / 2.0))
        val ax = aLng * 111.32 * cosLat
        val ay = aLat * 110.574
        val bx = bLng * 111.32 * cosLat
        val by = bLat * 110.574
        val px = pLng * 111.32 * cosLat
        val py = pLat * 110.574

        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        if (lenSq < 1e-6) return sqrt((px - ax) * (px - ax) + (py - ay) * (py - ay))
        val t = (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0.0, 1.0)
        val projX = ax + t * dx
        val projY = ay + t * dy
        return sqrt((px - projX) * (px - projX) + (py - projY) * (py - projY))
    }
}
