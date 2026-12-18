package com.daegu.trafficalert.domain

import kotlin.math.abs

data class NamedPoint(
    val label: String,
    val lat: Double,
    val lng: Double,
)

data class StarPlace(
    val id: String,
    val name: String,
    val lat: Double,
    val lng: Double,
    val pinned: Boolean,
)

data class LearnedCommuteRoute(
    val routeId: String,
    val displayName: String,
    val roadName: String,
    val entryLat: Double,
    val entryLng: Double,
    val endLat: Double,
    val endLng: Double,
    val distinctDays: Int,
    val hasRoundTrip: Boolean,
    val status: String,
    val timeBucket30m: Int,
    val visitCount: Int,
)

data class OsrmRouteOption(
    val waypoints: List<WaypointLatLng>,
    val durationSec: Double,
    val distanceM: Double,
)

data class ExtractedAbPolylines(
    val routeA: List<WaypointLatLng>,
    val routeB: List<WaypointLatLng>,
    val diverged: Boolean,
    val divergenceRatio: Double,
)

data class CommuteOd(
    val id: String,
    val titleKo: String,
    val source: String, // LEARNED | STARRED | CUSTOM
    val originLat: Double,
    val originLng: Double,
    val originLabel: String,
    val destLat: Double,
    val destLng: Double,
    val destLabel: String,
    val baselineMin: Int,
    val targetArrivalHm: String,
)

/**
 * 사용자가 지정한 출발·도착(또는 ★ 위치 2곳)과 5일 왕복 학습 노선에서
 * 출퇴근 A/B 비교에 쓸 좌표쌍을 고르고, OSRM 대안 경로 중 실제 분기 우회로만 남긴다.
 */
object CommuteAbPolylineExtractor {
    const val MIN_DIVERGENCE_RATIO = 0.22
    const val DIVERGENCE_THRESHOLD_KM = 0.18

    fun extract(routes: List<OsrmRouteOption>): ExtractedAbPolylines? {
        val valid = routes.filter { it.waypoints.size >= 2 }
        if (valid.isEmpty()) return null
        val primary = valid.first()
        val alternative = valid.drop(1).maxByOrNull { divergenceRatio(primary.waypoints, it.waypoints) }
        if (alternative == null) {
            return ExtractedAbPolylines(primary.waypoints, primary.waypoints, diverged = false, divergenceRatio = 0.0)
        }
        val ratio = divergenceRatio(primary.waypoints, alternative.waypoints)
        val diverged = ratio >= MIN_DIVERGENCE_RATIO
        return ExtractedAbPolylines(
            routeA = primary.waypoints,
            routeB = if (diverged) alternative.waypoints else primary.waypoints,
            diverged = diverged,
            divergenceRatio = ratio,
        )
    }

    fun divergenceRatio(primary: List<WaypointLatLng>, other: List<WaypointLatLng>): Double {
        if (primary.size < 2 || other.size < 2) return 0.0
        val stride = maxOf(1, other.size / 12)
        val samples = other.filterIndexed { index, _ -> index % stride == 0 || index == other.lastIndex }
        if (samples.isEmpty()) return 0.0
        val far = samples.count { point ->
            primary.minOf { anchor ->
                FrequentRouteTracker.haversineKm(point.lat, point.lng, anchor.lat, anchor.lng)
            } >= DIVERGENCE_THRESHOLD_KM
        }
        return far.toDouble() / samples.size.toDouble()
    }
}

object CommuteAbFormatter {
    fun comparisonLine(aMin: Int, bMin: Int, diverged: Boolean): String {
        if (!diverged) return "A경로 ${aMin}분 · 실제 분기 우회 없음"
        val diff = aMin - bMin
        val delta = when {
            diff > 0 -> "(-${diff}분)"
            diff < 0 -> "(+${-diff}분)"
            else -> "(동일)"
        }
        return "A경로 ${aMin}분 vs B우회로 ${bMin}분$delta"
    }
}

object CommuteOdResolver {
    const val REQUIRED_LEARNING_DAYS = 5
    val DEFAULT_STAR_IDS = setOf("fp_beomeo", "fp_bukgu")

    private const val BEOMEO_LAT = 35.8590
    private const val BEOMEO_LNG = 128.6260
    private const val BUKGU_LAT = 35.9080
    private const val BUKGU_LNG = 128.5830

    fun isCommuteHour(hour: Int): Boolean = hour in 6..10 || hour in 16..20

    fun resolve(
        hour: Int,
        learned: List<LearnedCommuteRoute>,
        starred: List<StarPlace>,
        explicitOrigin: NamedPoint?,
        explicitDest: NamedPoint?,
        baselineMin: Int,
        morningArrival: String,
        eveningArrival: String,
    ): CommuteOd? {
        val baseline = baselineMin.coerceIn(8, 180)
        val arrival = if (hour < 14) morningArrival else eveningArrival
        if (isCommuteHour(hour)) {
            selectLearned(learned, hour, baseline, arrival)?.let { return it }
        }
        selectExplicit(explicitOrigin, explicitDest, baseline, arrival)?.let { return it }
        return selectStars(starred, hour, baseline, arrival)
    }

    fun isReadyLearnedRoute(route: LearnedCommuteRoute): Boolean {
        if (route.endLat == 0.0 || route.endLng == 0.0) return false
        if (FrequentRouteTracker.haversineKm(route.entryLat, route.entryLng, route.endLat, route.endLng) < 1.0) return false
        if (route.status == "PINNED") return true
        return route.status == "CONFIRMED" &&
            route.distinctDays >= REQUIRED_LEARNING_DAYS &&
            route.hasRoundTrip
    }

    fun isBuiltInBeomeoBukgu(origin: NamedPoint, dest: NamedPoint): Boolean {
        fun nearBeomeo(point: NamedPoint) =
            FrequentRouteTracker.haversineKm(point.lat, point.lng, BEOMEO_LAT, BEOMEO_LNG) <= 1.2
        fun nearBukgu(point: NamedPoint) =
            FrequentRouteTracker.haversineKm(point.lat, point.lng, BUKGU_LAT, BUKGU_LNG) <= 2.0
        return (nearBeomeo(origin) && nearBukgu(dest)) || (nearBukgu(origin) && nearBeomeo(dest))
    }

    private fun selectLearned(
        learned: List<LearnedCommuteRoute>,
        hour: Int,
        baseline: Int,
        arrival: String,
    ): CommuteOd? {
        val ready = learned.filter { isReadyLearnedRoute(it) }
        if (ready.isEmpty()) return null
        val best = ready.minWith(
            compareBy<LearnedCommuteRoute>(
                { bucketPenalty(it.timeBucket30m, hour) },
                { -it.distinctDays },
                { -it.visitCount },
            )
        )
        val forward = travelForward(best.timeBucket30m, hour)
        val originLat = if (forward) best.entryLat else best.endLat
        val originLng = if (forward) best.entryLng else best.endLng
        val destLat = if (forward) best.endLat else best.entryLat
        val destLng = if (forward) best.endLng else best.entryLng
        val title = if (forward) best.displayName else "${best.displayName} (복귀)"
        return CommuteOd(
            id = "learned_${best.routeId}_${if (forward) "f" else "r"}",
            titleKo = title,
            source = "LEARNED",
            originLat = originLat,
            originLng = originLng,
            originLabel = title,
            destLat = destLat,
            destLng = destLng,
            destLabel = best.roadName.ifBlank { best.displayName },
            baselineMin = baseline,
            targetArrivalHm = arrival,
        )
    }

    private fun selectExplicit(
        origin: NamedPoint?,
        dest: NamedPoint?,
        baseline: Int,
        arrival: String,
    ): CommuteOd? {
        if (origin == null || dest == null) return null
        if (FrequentRouteTracker.haversineKm(origin.lat, origin.lng, dest.lat, dest.lng) < 0.8) return null
        if (isBuiltInBeomeoBukgu(origin, dest)) return null
        return CommuteOd(
            id = "custom_${origin.label.hashCode()}_${dest.label.hashCode()}",
            titleKo = "${origin.label} → ${dest.label}",
            source = "CUSTOM",
            originLat = origin.lat,
            originLng = origin.lng,
            originLabel = origin.label,
            destLat = dest.lat,
            destLng = dest.lng,
            destLabel = dest.label,
            baselineMin = baseline,
            targetArrivalHm = arrival,
        )
    }

    private fun selectStars(
        starred: List<StarPlace>,
        hour: Int,
        baseline: Int,
        arrival: String,
    ): CommuteOd? {
        val custom = starred.filter { it.pinned && it.id !in DEFAULT_STAR_IDS }
        if (custom.size < 2) return null
        val home = custom.firstOrNull { it.name.contains("집") } ?: custom.first()
        val work = custom.firstOrNull { it.id != home.id && (it.name.contains("회사") || it.name.contains("직장")) }
            ?: custom.first { it.id != home.id }
        if (FrequentRouteTracker.haversineKm(home.lat, home.lng, work.lat, work.lng) < 1.0) return null
        val morning = hour < 14
        val origin = if (morning) home else work
        val dest = if (morning) work else home
        return CommuteOd(
            id = "star_${origin.id}_${dest.id}",
            titleKo = "${origin.name} → ${dest.name}",
            source = "STARRED",
            originLat = origin.lat,
            originLng = origin.lng,
            originLabel = origin.name,
            destLat = dest.lat,
            destLng = dest.lng,
            destLabel = dest.name,
            baselineMin = baseline,
            targetArrivalHm = arrival,
        )
    }

    private fun travelForward(timeBucket30m: Int, hour: Int): Boolean {
        val bucketHour = if (timeBucket30m < 0) -1 else timeBucket30m / 2
        val profileMorning = when {
            bucketHour in 5..12 -> true
            bucketHour in 15..21 -> false
            else -> hour < 14
        }
        return profileMorning == (hour < 14)
    }

    private fun bucketPenalty(timeBucket30m: Int, hour: Int): Int {
        if (timeBucket30m < 0) return 8
        val target = if (hour < 14) 16 else 36
        return abs(timeBucket30m - target)
    }
}
