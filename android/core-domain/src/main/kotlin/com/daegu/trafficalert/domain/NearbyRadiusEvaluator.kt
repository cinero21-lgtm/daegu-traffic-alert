package com.daegu.trafficalert.domain

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class NearbyEventInput(
    val id: String,
    val title: String,
    val category: String,
    val locationText: String,
    val lat: Double,
    val lng: Double,
    val isFullControl: Boolean = false,
    val sourceName: String = "대구교통센터",
    val timeRange: String = "",
    val severity: String = "",
)

data class NearbyEventMatch(
    val event: NearbyEventInput,
    val distanceKm: Double,
    val isAhead: Boolean,
    val directionLabel: String,
    val dedupKey: String,
    val priorityScore: Int,
)

/**
 * 내 위치 기준 대구 반경 N km(기본 3km) 이내 실측 도로 이벤트 필터링, 전방 우선 정렬,
 * 이벤트 단위 30분 중복 알림 차단을 담당하는 순수 도메인 평가기.
 */
object NearbyRadiusEvaluator {
    const val DEFAULT_RADIUS_KM = 3.0
    const val DEFAULT_COOLDOWN_MS = 30L * 60L * 1000L

    fun isInsideDaegu(lat: Double, lng: Double): Boolean =
        lat in 35.65..36.05 && lng in 128.30..128.90

    fun haversineKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2) * sin(dLng / 2)
        return r * 2.0 * atan2(sqrt(a), sqrt(max(0.0, 1.0 - a)))
    }

    fun bearingDeg(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Float {
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dLon = Math.toRadians(lng2 - lng1)
        val y = sin(dLon) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLon)
        return (((Math.toDegrees(atan2(y, x)) + 360.0) % 360.0)).toFloat()
    }

    fun isAhead(userBearingDeg: Float?, userSpeedKmh: Int?, toEventBearingDeg: Float): Boolean {
        if (userBearingDeg == null || (userSpeedKmh ?: 0) < 15) return false
        val diff = abs(((toEventBearingDeg - userBearingDeg + 540f) % 360f) - 180f)
        return diff <= 60f
    }

    fun buildDedupKey(event: NearbyEventInput): String {
        val stableId = event.id.trim().ifBlank { "${event.locationText.trim()}_${event.category.trim()}" }
        return "nearby_${stableId}_${event.category.trim()}"
    }

    fun filterAndRank(
        userLat: Double,
        userLng: Double,
        userBearingDeg: Float? = null,
        userSpeedKmh: Int? = null,
        radiusKm: Double = DEFAULT_RADIUS_KM,
        events: List<NearbyEventInput>,
    ): List<NearbyEventMatch> {
        if (!isInsideDaegu(userLat, userLng)) return emptyList()
        val limit = radiusKm.coerceIn(0.5, 10.0)
        return events.mapNotNull { ev ->
            val dist = haversineKm(userLat, userLng, ev.lat, ev.lng)
            if (dist > limit) return@mapNotNull null
            val roundedKm = (dist * 10.0).roundToInt() / 10.0
            val toBearing = bearingDeg(userLat, userLng, ev.lat, ev.lng)
            val ahead = isAhead(userBearingDeg, userSpeedKmh, toBearing)
            val catScore = when {
                ev.isFullControl || ev.category.contains("사고") || ev.category.contains("통제") -> 300
                ev.category.contains("급증") || ev.category.contains("정체") -> 200
                ev.category.contains("공사") -> 150
                else -> 100
            }
            val aheadBonus = if (ahead) 80 else 0
            val distPenalty = (dist * 20.0).roundToInt()
            NearbyEventMatch(
                event = ev,
                distanceKm = roundedKm,
                isAhead = ahead,
                directionLabel = if (ahead) "전방" else "주변",
                dedupKey = buildDedupKey(ev),
                priorityScore = catScore + aheadBonus - distPenalty,
            )
        }.sortedWith(compareByDescending<NearbyEventMatch> { it.priorityScore }.thenBy { it.distanceKm })
    }

    fun filterNewAlerts(
        matches: List<NearbyEventMatch>,
        lastSentEpochMsByKey: Map<String, Long>,
        nowEpochMs: Long,
        cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    ): List<NearbyEventMatch> = matches.filter { m ->
        val prev = lastSentEpochMsByKey[m.dedupKey]
        prev == null || (nowEpochMs - prev) >= cooldownMs
    }

    fun formatNotificationText(match: NearbyEventMatch): String {
        val ev = match.event
        val timePart = if (ev.timeRange.isNotBlank()) " ${ev.timeRange}" else ""
        val sevPart = if (ev.severity.isNotBlank()) " (${ev.severity})" else ""
        return "[${match.directionLabel} ${match.distanceKm}km · ${ev.sourceName}$timePart] ${ev.title}$sevPart"
    }
}
