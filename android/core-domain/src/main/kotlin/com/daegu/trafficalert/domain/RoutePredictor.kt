package com.daegu.trafficalert.domain

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

data class TrajectoryPoint(
    val lat: Double,
    val lng: Double,
    val speedKmh: Double,
    val bearingDeg: Double?,
    val timestampMs: Long,
)

data class RoutePredictionCandidate(
    val target: RouteTarget,
    val confidencePct: Int,
    val distanceToEntryM: Double,
    val bearingDiffDeg: Double,
    val etaToEntrySec: Int,
    val reason: String,
)

data class RoutePredictionResult(
    val primary: RoutePredictionCandidate?,
    val smoothedBearingDeg: Double?,
    val candidates: List<RoutePredictionCandidate>,
)

/**
 * 차량 이동 동선 파악 및 향후 진입 가능 노선 예측기.
 * - 최근 3~5개 GPS 궤적으로 이동 방위각을 평활화(단일 포인트 GPS 튐 보정)
 * - 진입점 거리(300~500m, 35점) + 동선 방위각 일치(±45°, 30점) + 요일·시간대 반복 빈도(25점) + 주행 속도(10점)
 *   합산 신뢰도(0~100%)로 향후 진입 가능성이 가장 높은 노선을 선제 판정한다.
 */
object RoutePredictor {
    const val MAX_PREDICTION_RADIUS_M = 500.0
    const val CORE_PREDICTION_RADIUS_M = 300.0
    const val MAX_HEADING_DIFF_DEG = 45.0
    const val MIN_MOVING_SPEED_KMH = 12.0
    const val MIN_CONFIDENCE_THRESHOLD = 60

    /**
     * 최근 GPS 궤적(최대 5점)에서 시작점→종점 벡터로 평활화된 진행 방위각을 계산한다.
     * 이동 거리가 25m 미만이면 GPS 센서 방위각을 사용한다.
     */
    fun computeSmoothedBearing(trail: List<TrajectoryPoint>): Double? {
        if (trail.isEmpty()) return null
        val latest = trail.last()
        if (trail.size >= 2) {
            val first = trail.first()
            val movedM = FrequentRouteTracker.haversineKm(first.lat, first.lng, latest.lat, latest.lng) * 1000.0
            if (movedM >= 25.0) {
                return ForwardExpresswayDetector.bearingDeg(first.lat, first.lng, latest.lat, latest.lng)
            }
        }
        return latest.bearingDeg
    }

    fun predictNextRoute(
        trail: List<TrajectoryPoint>,
        targets: List<RouteTarget>,
        visitCountByRouteId: Map<String, Int>,
        dayOfWeek1to7: Int,
        timeBucket30m: Int,
    ): RoutePredictionResult {
        if (trail.isEmpty() || targets.isEmpty()) {
            return RoutePredictionResult(null, null, emptyList())
        }
        val cur = trail.last()
        val smoothedBearing = computeSmoothedBearing(trail)
        if (smoothedBearing == null || cur.speedKmh < MIN_MOVING_SPEED_KMH) {
            return RoutePredictionResult(null, smoothedBearing, emptyList())
        }

        val dayBit = 1 shl ((dayOfWeek1to7 - 1).coerceIn(0, 6))
        val scored = mutableListOf<RoutePredictionCandidate>()

        for (target in targets) {
            val distM = FrequentRouteTracker.haversineKm(cur.lat, cur.lng, target.entryLat, target.entryLng) * 1000.0
            val maxRadius = max(target.entryRadiusM, MAX_PREDICTION_RADIUS_M)
            if (distM > maxRadius) continue

            val angleDiff = ForwardExpresswayDetector.angularDiffDeg(smoothedBearing, target.entryBearingDeg)
            if (angleDiff > MAX_HEADING_DIFF_DEG) continue

            // 1) 진입점 거리 점수 (최대 35점)
            val distScore = when {
                distM <= CORE_PREDICTION_RADIUS_M -> 35
                distM <= 400.0 -> 28
                else -> 20
            }

            // 2) 동선 방위각 일치 점수 (최대 30점)
            val bearingScore = when {
                angleDiff <= 15.0 -> 30
                angleDiff <= 30.0 -> 24
                else -> 16
            }

            // 3) 요일·시간대 반복 이력 가중치 (최대 25점)
            val visits = visitCountByRouteId[target.routeId] ?: if (target.isPinned) 3 else 1
            val dayMatch = (target.weekdayMask and dayBit) != 0
            val timeMatch = target.timeBucket30m < 0 || abs(timeBucket30m - target.timeBucket30m) <= 2
            var historyScore = 0
            if (dayMatch && timeMatch) historyScore += 15 else if (target.isPinned) historyScore += 12
            historyScore += when {
                visits >= 5 -> 10
                visits >= 3 -> 7
                else -> 3
            }

            // 4) 유효 주행 속도 점수 (최대 10점)
            val speedScore = if (cur.speedKmh >= 20.0) 10 else 6

            val confidence = (distScore + bearingScore + historyScore + speedScore).coerceIn(0, 100)
            if (confidence < MIN_CONFIDENCE_THRESHOLD) continue

            val speedMps = max(cur.speedKmh / 3.6, 4.0)
            val etaSec = (distM / speedMps).roundToInt().coerceAtLeast(5)
            val reason = "진입점 ${distM.roundToInt()}m · 각도차 ${angleDiff.roundToInt()}° · 반복 ${visits}회"

            scored.add(
                RoutePredictionCandidate(
                    target = target,
                    confidencePct = confidence,
                    distanceToEntryM = distM,
                    bearingDiffDeg = angleDiff,
                    etaToEntrySec = etaSec,
                    reason = reason,
                )
            )
        }

        val sorted = scored.sortedWith(
            compareByDescending<RoutePredictionCandidate> { it.confidencePct }
                .thenBy { it.distanceToEntryM }
        )
        return RoutePredictionResult(
            primary = sorted.firstOrNull(),
            smoothedBearingDeg = smoothedBearing,
            candidates = sorted,
        )
    }
}
