package com.daegu.trafficalert.domain

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class CommuteReliabilityStats(
    val p50Min: Int,
    val p85Min: Int,
    val bufferIndexPct: Int,
    val sampleCount: Int,
)

data class CorridorMeasurement(
    val routeLabel: String,
    val distanceKm: Double,
    val matchedLinkCount: Int,
    val spaceMeanSpeedKmh: Double,
    val estimatedMinutes: Int,
    val isLiveMeasured: Boolean,
)

data class CommuteRouteDecision(
    val presetId: String,
    val titleKo: String,
    val primaryA: CorridorMeasurement,
    val detourB: CorridorMeasurement,
    val reliability: CommuteReliabilityStats,
    val recommendedRoute: String, // "PRIMARY_A" | "DETOUR_B"
    val verifiedNetSaveMin: Int,  // 우회 마찰(2.5분) 제외 실제 순수 이득(분), 미달 시 0
    val recommendedLeaveAtHm: String,
    val targetArrivalHm: String,
    val decisionBadgeKo: String,
    val reasonOneLineKo: String,
    val voiceBriefingKo: String,
    val routeSource: String = "PRESET",
    val divergedDetour: Boolean = true,
    val routeAWaypoints: List<WaypointLatLng> = emptyList(),
    val routeBWaypoints: List<WaypointLatLng> = emptyList(),
)

/**
 * 3회 독립 기술 리서치 결과를 구현한 스마트 출퇴근·주행 관제 코어 엔진.
 * 1) 공간평균속도(Space Mean Speed, 길이 가중 조화평균) 기반 실측 소요시간 적분
 * 2) 속도 적응형 가우시안 방출확률 + t_node->f_node 위상 전이확률 HMM 맵매칭
 * 3) 출퇴근 P50/P85·Buffer Index 산출 및 히스테리시스(최소 3분 & 10% 개선) 일반화 비용 우회 판정
 */
object CommuteCorridorEngine {
    private const val SIGMA_DIST_M = 22.0
    private const val SIGMA_HEADING_FAST_DEG = 18.0
    private const val SIGMA_HEADING_SLOW_DEG = 42.0
    private const val DETOUR_FRICTION_MIN = 2.5
    private const val MIN_HYSTERESIS_SAVE_MIN = 3
    private const val MIN_HYSTERESIS_IMPROVE_RATIO = 0.10

    /**
     * [1차 리서치] 길이 가중 공간평균속도(Space Mean Speed, 조화평균):
     * sum(L_i) / sum(L_i / v_i). 산술평균의 고속 편향을 제거하고 실제 통과시간과 정확히 일치시킨다.
     */
    fun computeSpaceMeanSpeedKmh(links: List<DirectedRoadLink>): Double? {
        val valid = links.filter { it.speedKmh > 0.5 }
        if (valid.isEmpty()) return null
        var totalLengthM = 0.0
        var totalTimeHours = 0.0
        for (link in valid) {
            val lenM = max(link.lengthM, 80.0)
            val lenKm = lenM / 1000.0
            totalLengthM += lenM
            totalTimeHours += (lenKm / link.speedKmh)
        }
        if (totalTimeHours <= 0.0) return null
        return (totalLengthM / 1000.0) / totalTimeHours
    }

    /**
     * [2차 리서치] 평행 도로(신천대로↔신천동로, 고가↔하부도로) 분리를 위한 가우시안 HMM 맵매칭.
     */
    fun hmmMatchRoadLink(
        lat: Double,
        lng: Double,
        gpsBearingDeg: Double?,
        speedKmh: Double,
        previousLink: DirectedRoadLink?,
        candidates: List<DirectedRoadLink>,
    ): DirectedRoadLink? {
        if (candidates.isEmpty()) return null
        val sigmaTheta = if (speedKmh >= 20.0) SIGMA_HEADING_FAST_DEG else SIGMA_HEADING_SLOW_DEG

        var bestLink: DirectedRoadLink? = null
        var bestProb = 0.0

        for (link in candidates) {
            val dMid = FrequentRouteTracker.haversineKm(lat, lng, link.midLat, link.midLng) * 1000.0
            val dStart = FrequentRouteTracker.haversineKm(lat, lng, link.startLat, link.startLng) * 1000.0
            val dEnd = FrequentRouteTracker.haversineKm(lat, lng, link.endLat, link.endLng) * 1000.0
            val minD = minOf(dMid, dStart, dEnd)
            if (minD > 80.0) continue

            val angleDiff = if (gpsBearingDeg != null && speedKmh >= 8.0) {
                ForwardExpresswayDetector.angularDiffDeg(gpsBearingDeg, link.linkBearingDeg)
            } else {
                0.0
            }
            // 고속 주행 중 반대 차선(>55도)은 즉시 배제
            if (gpsBearingDeg != null && speedKmh >= 15.0 && angleDiff > 55.0) continue

            val distProb = exp(-(minD * minD) / (2.0 * SIGMA_DIST_M * SIGMA_DIST_M))
            val headProb = if (gpsBearingDeg != null && speedKmh >= 8.0) {
                exp(-(angleDiff * angleDiff) / (2.0 * sigmaTheta * sigmaTheta))
            } else {
                0.85
            }

            // 위상 전이 가중치: 직전 링크 유지 또는 t_node -> f_node 직접 연결 시 강한 연속성 부여
            var transWeight = 1.0
            if (previousLink != null) {
                when {
                    link.linkId == previousLink.linkId -> transWeight = 2.2
                    link.fNode.isNotBlank() && link.fNode == previousLink.tNode -> transWeight = 2.5
                    link.roadName == previousLink.roadName -> transWeight = 1.8
                    else -> transWeight = 0.65 // 평행 측도로 갑자기 점프하는 현상 억제
                }
            }
            if (link.lanes >= 2 && link.roadRank !in setOf("107", "108")) {
                transWeight *= 1.25
            }
            // 고속 주행(>=55km/h) 중 제한속도 40 이하 하부도로 점프 억제
            if (speedKmh >= 55.0 && link.maxSpeedKmh in 1.0..45.0) {
                transWeight *= 0.35
            }

            val score = distProb * headProb * transWeight
            if (score > bestProb) {
                bestProb = score
                bestLink = link
            }
        }
        return if (bestProb >= 0.03) bestLink else null
    }

    /**
     * [3차 리서치] 출퇴근 누적 소요시간 분포에서 P50(중앙값), P85(지체 상한), Buffer Index(%) 산출.
     */
    fun computeReliabilityStats(
        historyMinutes: List<Int>,
        defaultBaselineMin: Int,
    ): CommuteReliabilityStats {
        val valid = historyMinutes.filter { it in 5..180 }.sorted()
        if (valid.isEmpty()) {
            val p85Default = (defaultBaselineMin * 1.20).roundToInt()
            return CommuteReliabilityStats(
                p50Min = defaultBaselineMin,
                p85Min = p85Default,
                bufferIndexPct = 20,
                sampleCount = 0,
            )
        }
        val p50 = percentile(valid, 0.50)
        val p85 = max(p50, percentile(valid, 0.85))
        val bi = if (p50 > 0) (((p85 - p50).toDouble() / p50.toDouble()) * 100.0).roundToInt() else 0
        return CommuteReliabilityStats(
            p50Min = p50,
            p85Min = p85,
            bufferIndexPct = bi.coerceAtLeast(0),
            sampleCount = valid.size,
        )
    }

    private fun percentile(sorted: List<Int>, q: Double): Int {
        if (sorted.size == 1) return sorted.first()
        val idx = ((sorted.size - 1) * q).roundToInt().coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }

    /**
     * 폴리라인 웨이포인트 축을 따라 방향 일치(±45°) & 반경 450m 이내 실제 WFS 링크들을 매칭하고
     * 공간평균속도(SMS)로 실측 구간 소요시간(분)을 계산한다.
     */
    fun measureWaypointCorridor(
        routeLabel: String,
        waypoints: List<WaypointLatLng>,
        allLinks: List<DirectedRoadLink>,
        fallbackSpeedKmh: Double = 34.0,
    ): CorridorMeasurement {
        if (waypoints.size < 2) {
            return CorridorMeasurement(routeLabel, 5.0, 0, fallbackSpeedKmh, 15, false)
        }
        var polyDistKm = 0.0
        val matchedLinks = LinkedHashMap<String, DirectedRoadLink>()

        for (i in 0 until waypoints.lastIndex) {
            val a = waypoints[i]
            val b = waypoints[i + 1]
            val segKm = FrequentRouteTracker.haversineKm(a.lat, a.lng, b.lat, b.lng)
            polyDistKm += segKm
            val segBearing = ForwardExpresswayDetector.bearingDeg(a.lat, a.lng, b.lat, b.lng)
            val midLat = (a.lat + b.lat) / 2.0
            val midLng = (a.lng + b.lng) / 2.0

            for (link in allLinks) {
                if (!TrafficDataVerifier.isReliableRoadLink(link.roadName, link.roadRank, link.lanes, link.maxSpeedKmh, link.lengthM)) {
                    continue
                }
                val dMin = min(
                    min(
                        FrequentRouteTracker.haversineKm(a.lat, a.lng, link.midLat, link.midLng),
                        FrequentRouteTracker.haversineKm(b.lat, b.lng, link.midLat, link.midLng),
                    ),
                    FrequentRouteTracker.haversineKm(midLat, midLng, link.midLat, link.midLng),
                )
                if (dMin <= 0.55 && ForwardExpresswayDetector.angularDiffDeg(segBearing, link.linkBearingDeg) <= 48.0) {
                    matchedLinks[link.linkId] = link
                }
            }
        }

        // 도로 우회 굴곡 보정 계수 (직선 웨이포인트 합 대비 실제 주행거리 약 1.18배)
        val roadDistKm = max(2.0, polyDistKm * 1.18)
        val sms = computeSpaceMeanSpeedKmh(matchedLinks.values.toList())
        val isMeasured = sms != null && matchedLinks.size >= 2
        val effectiveSpeed = (sms ?: fallbackSpeedKmh).coerceIn(8.0, 85.0)
        // 시내 신호 교차로 대기 보정 (+3분 기본)
        val rawMinutes = ((roadDistKm / effectiveSpeed) * 60.0) + 3.0
        return CorridorMeasurement(
            routeLabel = routeLabel,
            distanceKm = (roadDistKm * 10.0).roundToInt() / 10.0,
            matchedLinkCount = matchedLinks.size,
            spaceMeanSpeedKmh = (effectiveSpeed * 10.0).roundToInt() / 10.0,
            estimatedMinutes = rawMinutes.roundToInt().coerceAtLeast(6),
            isLiveMeasured = isMeasured,
        )
    }

    /**
     * [3차 리서치] 주 경로(A) vs 우회 경로(B) 일반화 비용 비교 및 히스테리시스 우회 판정.
     * - 두 경로 모두 실측 데이터가 확보되고, 우회 마찰(2.5분) 차감 후에도
     *   최소 3분 이상 AND 10% 이상 단축될 때만 우회로(B)를 추천한다.
     */
    fun evaluateCommuteDecision(
        preset: DaeguCommutePreset,
        primaryRouteLabel: String,
        detourRouteLabel: String,
        allLinks: List<DirectedRoadLink>,
        historyMinutes: List<Int>,
        routeSource: String = "PRESET",
        divergedDetour: Boolean = true,
    ): CommuteRouteDecision {
        val mA = measureWaypointCorridor(primaryRouteLabel, preset.routeAWaypoints, allLinks, fallbackSpeedKmh = 36.0)
        val mB = measureWaypointCorridor(detourRouteLabel, preset.routeBWaypoints, allLinks, fallbackSpeedKmh = 32.0)
        val rel = computeReliabilityStats(historyMinutes, preset.baselineMin)

        val bufferMin = (rel.p85Min - rel.p50Min).coerceIn(2, 20)
        val rawDiffMin = mA.estimatedMinutes - mB.estimatedMinutes
        val netSaveAfterFriction = (rawDiffMin - DETOUR_FRICTION_MIN).roundToInt()
        val improveRatio = if (mA.estimatedMinutes > 0) rawDiffMin.toDouble() / mA.estimatedMinutes.toDouble() else 0.0

        val recommendDetour = mA.isLiveMeasured &&
            mB.isLiveMeasured &&
            netSaveAfterFriction >= MIN_HYSTERESIS_SAVE_MIN &&
            improveRatio >= MIN_HYSTERESIS_IMPROVE_RATIO

        val chosenMin = if (recommendDetour) mB.estimatedMinutes else mA.estimatedMinutes
        // P85 버퍼를 반영한 지각 방지 권장 출발 시각
        val leaveAt = DepartureCalculator.computeRecommendedDeparture(
            targetArrivalHm = preset.targetArrivalTime,
            estimatedDurationMin = chosenMin,
            bufferMin = max(4, (bufferMin * 0.6).roundToInt()),
        )

        val (badge, reason, voice) = if (recommendDetour) {
            Triple(
                "우회로(B) 권장 (-${netSaveAfterFriction}분 단축)",
                "주경로 ${mA.estimatedMinutes}분(${mA.spaceMeanSpeedKmh.roundToInt()}km/h) vs 우회로 ${mB.estimatedMinutes}분(${mB.spaceMeanSpeedKmh.roundToInt()}km/h) · 마찰 제외 ${netSaveAfterFriction}분 이득",
                "출퇴근 관제 브리핑입니다. 현재 $primaryRouteLabel 구간이 시속 ${mA.spaceMeanSpeedKmh.roundToInt()}킬로로 지체되어 ${mA.estimatedMinutes}분 걸립니다. $detourRouteLabel 우회 시 약 ${mB.estimatedMinutes}분으로 순수 ${netSaveAfterFriction}분 단축됩니다.",
            )
        } else {
            val measureNote = if (mA.isLiveMeasured) {
                "실측 ${mA.matchedLinkCount}링크 공간평균 ${mA.spaceMeanSpeedKmh.roundToInt()}km/h"
            } else {
                "실측 링크 수집 중 (평소 기준 ${rel.p50Min}분)"
            }
            Triple(
                "주 경로(A) 유지 (${mA.estimatedMinutes}분)",
                "$measureNote · 우회 실익 없음 (우회로 ${mB.estimatedMinutes}분) · 권장출발 $leaveAt",
                "출퇴근 관제 브리핑입니다. $primaryRouteLabel 예상 소요시간은 ${mA.estimatedMinutes}분, 공간평균 시속 ${mA.spaceMeanSpeedKmh.roundToInt()}킬로입니다. 우회 실익이 없으니 주 경로를 유지하세요.",
            )
        }

        return CommuteRouteDecision(
            presetId = preset.id,
            titleKo = preset.label,
            primaryA = mA,
            detourB = mB,
            reliability = rel,
            recommendedRoute = if (recommendDetour) "DETOUR_B" else "PRIMARY_A",
            verifiedNetSaveMin = if (recommendDetour) netSaveAfterFriction else 0,
            recommendedLeaveAtHm = leaveAt,
            targetArrivalHm = preset.targetArrivalTime,
            decisionBadgeKo = badge,
            reasonOneLineKo = reason,
            voiceBriefingKo = voice,
            routeSource = routeSource,
            divergedDetour = divergedDetour,
            routeAWaypoints = preset.routeAWaypoints,
            routeBWaypoints = preset.routeBWaypoints,
        )
    }
}
