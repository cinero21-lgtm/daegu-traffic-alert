package com.daegu.trafficalert.domain

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

enum class ApproachState(val labelKo: String) {
    IDLE("대기"),
    APPROACHING("진입 감지"),
    ON_ROUTE("주행 관제 중"),
}

/**
 * 수동 등록 경로(PINNED)와 자동 승격된 학습 경로(CONFIRMED)를 동일 인터페이스로 표현.
 */
data class RouteTarget(
    val routeId: String,
    val displayName: String,
    val roadName: String,
    val directionKo: String,
    val spotHint: String,
    val entryLat: Double,
    val entryLng: Double,
    val entryBearingDeg: Double,
    val entryRadiusM: Double = 400.0,
    val corridorNodes: List<String> = emptyList(),
    val weekdayMask: Int = 127, // 월(1)~일(64), 전체=127
    val timeBucket30m: Int = -1, // -1이면 시간대 무관(수동 등록)
    val isPinned: Boolean = false,
)

data class ApproachEvaluation(
    val state: ApproachState,
    val matchedTarget: RouteTarget?,
    val distanceToEntryM: Double?,
    val bearingDiffDeg: Double?,
    val entryScore: Int,
    val transitionedToApproaching: Boolean,
    val transitionedToOnRoute: Boolean,
)

/**
 * GPS 위치·방위각·속도를 기반으로 타깃 경로 진입 조짐(IDLE -> APPROACHING -> ON_ROUTE)을 판정하는 상태 머신.
 */
object ApproachDetector {
    const val DEFAULT_ENTRY_RADIUS_M = 400.0
    const val ON_ROUTE_ENTRY_M = 120.0
    const val MAX_BEARING_DIFF_DEG = 45.0
    const val MIN_APPROACH_SPEED_KMH = 12.0

    fun evaluate(
        previousState: ApproachState,
        previousRouteId: String?,
        lat: Double,
        lng: Double,
        bearingDeg: Double?,
        speedKmh: Double,
        targets: List<RouteTarget>,
        dayOfWeek1to7: Int,
        timeBucket30m: Int,
    ): ApproachEvaluation {
        if (targets.isEmpty() || speedKmh < MIN_APPROACH_SPEED_KMH || bearingDeg == null) {
            // 이미 ON_ROUTE 중 일시 감속(신호 대기 등)이면 바로 IDLE로 끊지 않고 유지
            if (previousState == ApproachState.ON_ROUTE && previousRouteId != null) {
                val cur = targets.firstOrNull { it.routeId == previousRouteId }
                if (cur != null) {
                    val dM = FrequentRouteTracker.haversineKm(lat, lng, cur.entryLat, cur.entryLng) * 1000.0
                    if (dM <= 6000.0) {
                        return ApproachEvaluation(
                            state = ApproachState.ON_ROUTE,
                            matchedTarget = cur,
                            distanceToEntryM = dM,
                            bearingDiffDeg = null,
                            entryScore = 80,
                            transitionedToApproaching = false,
                            transitionedToOnRoute = false,
                        )
                    }
                }
            }
            return ApproachEvaluation(ApproachState.IDLE, null, null, null, 0, false, false)
        }

        val dayBit = 1 shl ((dayOfWeek1to7 - 1).coerceIn(0, 6))
        var bestTarget: RouteTarget? = null
        var bestScore = 0
        var bestDistM = Double.MAX_VALUE
        var bestAngle = 180.0

        for (t in targets) {
            val distM = FrequentRouteTracker.haversineKm(lat, lng, t.entryLat, t.entryLng) * 1000.0
            val angleDiff = ForwardExpresswayDetector.angularDiffDeg(bearingDeg, t.entryBearingDeg)

            // 이미 해당 경로 ON_ROUTE 상태라면 진입점 통과 후 6km까지 ON_ROUTE 유지
            if (previousState == ApproachState.ON_ROUTE && previousRouteId == t.routeId && distM <= 6000.0 && angleDiff <= 60.0) {
                return ApproachEvaluation(
                    state = ApproachState.ON_ROUTE,
                    matchedTarget = t,
                    distanceToEntryM = distM,
                    bearingDiffDeg = angleDiff,
                    entryScore = 90,
                    transitionedToApproaching = false,
                    transitionedToOnRoute = false,
                )
            }

            if (distM > t.entryRadiusM || angleDiff > MAX_BEARING_DIFF_DEG) continue

            var score = 0
            score += if (distM <= t.entryRadiusM * 0.75) 45 else 32
            score += if (angleDiff <= 25.0) 30 else 20
            score += if (speedKmh >= 15.0) 15 else 10
            val dayMatch = (t.weekdayMask and dayBit) != 0
            val timeMatch = t.timeBucket30m < 0 || abs(timeBucket30m - t.timeBucket30m) <= 2
            score += when {
                dayMatch && timeMatch -> 10
                t.isPinned -> 8
                else -> 0
            }

            if (score > bestScore || (score == bestScore && distM < bestDistM)) {
                bestScore = score
                bestTarget = t
                bestDistM = distM
                bestAngle = angleDiff
            }
        }

        if (bestTarget == null || bestScore < 65) {
            return ApproachEvaluation(ApproachState.IDLE, null, null, null, 0, false, false)
        }

        val nextState = when {
            bestDistM <= ON_ROUTE_ENTRY_M -> ApproachState.ON_ROUTE
            previousState == ApproachState.ON_ROUTE && previousRouteId == bestTarget.routeId -> ApproachState.ON_ROUTE
            else -> ApproachState.APPROACHING
        }

        return ApproachEvaluation(
            state = nextState,
            matchedTarget = bestTarget,
            distanceToEntryM = bestDistM,
            bearingDiffDeg = bestAngle,
            entryScore = bestScore,
            transitionedToApproaching = previousState != ApproachState.APPROACHING && nextState == ApproachState.APPROACHING,
            transitionedToOnRoute = previousState != ApproachState.ON_ROUTE && nextState == ApproachState.ON_ROUTE,
        )
    }
}

/**
 * GPS 원시 좌표를 150m 격자/표준노드 시퀀스로 압축하고, 반복 트립 유사도(Jaccard)로 경로를 군집화한다.
 */
object RouteSequenceCompressor {
    fun toGridNodeId(lat: Double, lng: Double, bearingDeg: Double?): String {
        val gy = floor(lat * 670.0).toInt()
        val gx = floor(lng * 540.0).toInt()
        val dir = if (bearingDeg != null) ((bearingDeg / 90.0).roundToInt() % 4) else 0
        return "G_${gy}_${gx}_$dir"
    }

    /** 연속 중복 노드를 제거(Run-Length Encoding)하여 경량 시퀀스로 압축 */
    fun compressNodes(rawNodes: List<String>): List<String> {
        if (rawNodes.isEmpty()) return emptyList()
        val out = ArrayList<String>(rawNodes.size)
        var prev: String? = null
        for (node in rawNodes) {
            if (node.isBlank() || node == prev) continue
            out.add(node)
            prev = node
        }
        return out
    }

    fun jaccardSimilarity(a: List<String>, b: List<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val setA = a.toSet()
        val setB = b.toSet()
        val inter = setA.intersect(setB).size.toDouble()
        val union = setA.union(setB).size.toDouble()
        return if (union <= 0.0) 0.0 else inter / union
    }
}
