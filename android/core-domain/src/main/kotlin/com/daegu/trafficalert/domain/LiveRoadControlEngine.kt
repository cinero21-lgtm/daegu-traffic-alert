package com.daegu.trafficalert.domain

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 대구 ATMS GeoServer WFS(atms3:moct_link)에서 BBOX로 수집한 방향성 도로 링크.
 * f_node -> t_node 연결 정보와 시작->끝 방향 벡터(linkBearingDeg)를 포함한다.
 */
data class DirectedRoadLink(
    val linkId: String,
    val fNode: String,
    val tNode: String,
    val roadName: String,
    val roadRank: String,
    val lanes: Int,
    val maxSpeedKmh: Double,
    val speedKmh: Double,
    val linkInfoCd: String, // "01"=원활, "02"=서행, "03"=정체
    val startLat: Double,
    val startLng: Double,
    val endLat: Double,
    val endLng: Double,
    val midLat: Double,
    val midLng: Double,
    val linkBearingDeg: Double,
    val lengthM: Double,
)

enum class ControlRuleId(val tagKo: String) {
    NONE("정상 감시"),
    RULE_1_CONFIRMED_INCIDENT("돌발 확정"),
    RULE_2_ACTIVE_CONGESTION("정체 진입"),
    RULE_3_EXPECTED_CONGESTION("정체 예상"),
    RULE_5_MANUAL_BRIEFING("수동 브리핑");

    companion object {
        fun fromTag(tag: String): ControlRuleId =
            entries.firstOrNull { it.tagKo == tag } ?: NONE
    }
}

data class ForwardLinkSample(
    val link: DirectedRoadLink,
    val distanceAheadKm: Double,
    val level: CongestionLevel,
)

data class LiveControlSnapshot(
    val currentRoadName: String,
    val currentLinkId: String?,
    val currentLinkSpeedKmh: Int?,
    val currentHeadingDeg: Int?,
    val matchedByLiveRoad: Boolean,
    val forwardLinkCount: Int,
    val forwardAvgSpeedKmh: Int?,
    val forwardMinSpeedKmh: Int?,
    val forwardWorstLevel: CongestionLevel,
    val speedDropPct: Int,
    val activeRule: ControlRuleId,
    val tone: VoiceSignalTone,
    val headline: String,
    val spokenNarration: String?,
    val decisionReason: String,
    val dedupKey: String,
    val suppressedRuleKo: String = "",
    val targetDistanceKm: Double? = null,
)

/**
 * V2 단일 실시간 위치·방향 그래프 기반 스마트 도로 관제 엔진.
 * 1) 내 현재 GPS 위치 + 진행 방위각과 일치하는 정확한 도로 링크를 매칭한다.
 * 2) 매칭된 링크의 t_node -> f_node 방향 그래프를 따라 전방 3.5km(반대 차선 제외)만 추적한다.
 * 3) 5개의 고정·투명한 규칙(돌발 확정 / 정체 진입 / 정체 예상 / 침묵 / 수동)으로만 음성을 생성한다.
 */
object LiveRoadControlEngine {
    const val CURRENT_LINK_MAX_DIST_M = 45.0
    const val CURRENT_LINK_MAX_ANGLE_DEG = 30.0
    const val FORWARD_MAX_DIST_KM = 3.5
    const val MIN_CONGESTED_LINKS = 2
    const val EXPECTED_DROP_THRESHOLD_PCT = 22

    /**
     * 1단계: 현재 차량이 실제로 주행 중인 도로 링크 매칭 (거리 + 진행 방향 벡터 일치).
     */
    fun matchCurrentLink(
        lat: Double,
        lng: Double,
        gpsBearingDeg: Double?,
        links: List<DirectedRoadLink>,
        previousRoadName: String? = null,
    ): DirectedRoadLink? {
        if (links.isEmpty()) return null
        val candidates = links.mapNotNull { link ->
            // 이면도로(107)·1차로는 주요 도로 매칭에서 후순위
            val dMidM = FrequentRouteTracker.haversineKm(lat, lng, link.midLat, link.midLng) * 1000.0
            val dStartM = FrequentRouteTracker.haversineKm(lat, lng, link.startLat, link.startLng) * 1000.0
            val dEndM = FrequentRouteTracker.haversineKm(lat, lng, link.endLat, link.endLng) * 1000.0
            val minD = minOf(dMidM, dStartM, dEndM)
            if (minD > CURRENT_LINK_MAX_DIST_M) return@mapNotNull null

            val angleDiff = if (gpsBearingDeg != null) {
                ForwardExpresswayDetector.angularDiffDeg(gpsBearingDeg, link.linkBearingDeg)
            } else {
                0.0
            }
            if (gpsBearingDeg != null && angleDiff > CURRENT_LINK_MAX_ANGLE_DEG) return@mapNotNull null

            // 점수: 가까울수록, 방향 일치할수록, 다차로 간선도로일수록, 직전 주행 도로 유지 시 가산점
            var score = 100.0 - minD - (angleDiff * 0.8)
            if (link.lanes >= 2) score += 15.0
            if (link.roadRank in setOf("101", "102", "103", "104")) score += 12.0
            if (!previousRoadName.isNullOrBlank() && link.roadName == previousRoadName) score += 20.0
            link to score
        }
        return candidates.maxByOrNull { it.second }?.first
    }

    /**
     * 2단계: 현재 링크에서 t_node -> f_node 방향 그래프를 따라 전방 최대 3.5km 추적.
     * 그래프가 끊긴 교차로에서는 동일 도로명 + 전방 콘(±30°) + 동일 방향 벡터(±45°)로 자연 연결한다.
     */
    fun traceForwardLinks(
        currentLink: DirectedRoadLink?,
        lat: Double,
        lng: Double,
        gpsBearingDeg: Double?,
        allLinks: List<DirectedRoadLink>,
    ): List<ForwardLinkSample> {
        if (allLinks.isEmpty()) return emptyList()
        val result = mutableListOf<ForwardLinkSample>()
        val visited = mutableSetOf<String>()

        if (currentLink != null) {
            visited.add(currentLink.linkId)
            val byFNode = allLinks.groupBy { it.fNode }
            var cursor: DirectedRoadLink = currentLink
            var accumKm = 0.0

            // 최대 25개 연속 링크 그래프 추적
            for (step in 0 until 25) {
                val nextCandidates = byFNode[cursor.tNode].orEmpty()
                    .filter { it.linkId !in visited && it.speedKmh > 0.0 }
                if (nextCandidates.isEmpty()) break

                // 동일 도로명 직진 링크 최우선, 없으면 진행 방향과 가장 일치하는 링크
                val next = nextCandidates.maxByOrNull { cand ->
                    var s = 0.0
                    if (cand.roadName == cursor.roadName) s += 100.0
                    val ang = ForwardExpresswayDetector.angularDiffDeg(cursor.linkBearingDeg, cand.linkBearingDeg)
                    s -= ang
                    if (cand.lanes >= 2) s += 10.0
                    s
                } ?: break

                val angFromCursor = ForwardExpresswayDetector.angularDiffDeg(cursor.linkBearingDeg, next.linkBearingDeg)
                if (angFromCursor > 65.0) break // 급회전/유턴 분기 제외

                visited.add(next.linkId)
                accumKm += max(next.lengthM / 1000.0, 0.08)
                if (accumKm > FORWARD_MAX_DIST_KM) break

                val assess = CongestionGradeEvaluator.evaluate(next.roadName, next.speedKmh)
                result.add(ForwardLinkSample(next, accumKm, assess.level))
                cursor = next
            }
        }

        // 그래프 추적 결과가 부족하면(교차로 단절 또는 미매칭 시) 전방 콘 + 방향 벡터 일치 링크로 보강
        if (result.size < 3 && gpsBearingDeg != null) {
            val targetRoad = currentLink?.roadName
            val coneExtras = allLinks.mapNotNull { link ->
                if (link.linkId in visited || link.speedKmh <= 0.0) return@mapNotNull null
                if (link.roadRank == "107" || link.lanes == 1) return@mapNotNull null
                val dKm = FrequentRouteTracker.haversineKm(lat, lng, link.midLat, link.midLng)
                if (dKm < 0.25 || dKm > FORWARD_MAX_DIST_KM) return@mapNotNull null

                val bearingToLink = ForwardExpresswayDetector.bearingDeg(lat, lng, link.midLat, link.midLng)
                if (ForwardExpresswayDetector.angularDiffDeg(gpsBearingDeg, bearingToLink) > 30.0) return@mapNotNull null
                // 반대 차선 링크 원천 차단: 링크 자체의 진행 방향이 내 방향과 ±45° 이내여야 함
                if (ForwardExpresswayDetector.angularDiffDeg(gpsBearingDeg, link.linkBearingDeg) > 45.0) return@mapNotNull null
                if (!targetRoad.isNullOrBlank() && link.roadName != targetRoad) return@mapNotNull null

                val assess = CongestionGradeEvaluator.evaluate(link.roadName, link.speedKmh)
                ForwardLinkSample(link, dKm, assess.level)
            }.sortedBy { it.distanceAheadKm }

            for (extra in coneExtras) {
                if (visited.add(extra.link.linkId)) {
                    result.add(extra)
                }
            }
        }

        return result.sortedBy { it.distanceAheadKm }
    }

    /**
     * 3단계: 5개 고정 규칙 기반 단일 관제 판정.
     */
    fun evaluate(
        lat: Double,
        lng: Double,
        gpsBearingDeg: Double?,
        userSpeedKmh: Double,
        localLinks: List<DirectedRoadLink>,
        incidents: List<ForwardIncidentSignal>,
        previousRoadName: String?,
        previousForwardAvgSpeedKmh: Double?,
        isManualRequest: Boolean = false,
        previousLink: DirectedRoadLink? = null,
        learnedRoadProfile: RoadFlowProfile? = null,
    ): LiveControlSnapshot {
        val currentLink = CommuteCorridorEngine.hmmMatchRoadLink(
            lat = lat,
            lng = lng,
            gpsBearingDeg = gpsBearingDeg,
            speedKmh = userSpeedKmh,
            previousLink = previousLink,
            candidates = localLinks,
        ) ?: matchCurrentLink(lat, lng, gpsBearingDeg, localLinks, previousRoadName)
        val forward = traceForwardLinks(currentLink, lat, lng, gpsBearingDeg, localLinks)
        val roadName = currentLink?.roadName?.ifBlank { null }
            ?: forward.firstOrNull()?.link?.roadName?.ifBlank { null }
            ?: previousRoadName?.ifBlank { null }
            ?: "현재 주행 도로"

        val validSpeeds = forward.map { it.link.speedKmh }.filter { it > 0.0 }
        // [1차 리서치 반영] 산술평균 대신 길이 가중 공간평균속도(Space Mean Speed, 조화평균) 적용
        val forwardAvg = CommuteCorridorEngine.computeSpaceMeanSpeedKmh(forward.map { it.link })
            ?: validSpeeds.takeIf { it.isNotEmpty() }?.average()
        val forwardMin = validSpeeds.minOrNull()
        val worstLevel = forward.maxByOrNull { it.level.rank }?.level ?: CongestionLevel.FREE
        val congestedForward = forward.filter { it.level.rank >= CongestionLevel.MODERATE.rank }

        val dropPct = if (forwardAvg != null && previousForwardAvgSpeedKmh != null && previousForwardAvgSpeedKmh >= 20.0) {
            (((previousForwardAvgSpeedKmh - forwardAvg) / previousForwardAvgSpeedKmh) * 100.0).roundToInt().coerceAtLeast(0)
        } else {
            0
        }

        // 전방 0.25~3.5km 진행 방향 공식 돌발 매칭:
        // 내 실제 주행 도로와 동일 도로명이거나, 연결된 전방 도로 그래프(t_node->f_node)에서 60m 이내 + 정면 ±25° 이내인 경우만 인정
        val forwardRoadNames = (listOfNotNull(currentLink?.roadName) + forward.map { it.link.roadName })
            .filter { it.isNotBlank() }
            .toSet()
        val aheadIncident = if (gpsBearingDeg != null && currentLink != null) {
            incidents.filter { it.isOfficialOrRadar }.mapNotNull { inc ->
                val dKm = FrequentRouteTracker.haversineKm(lat, lng, inc.lat, inc.lng)
                if (dKm < 0.25 || dKm > FORWARD_MAX_DIST_KM) return@mapNotNull null
                val b = ForwardExpresswayDetector.bearingDeg(lat, lng, inc.lat, inc.lng)
                // 정면 ±25° 초과(측면·교차로·이미 지나친 후방)는 즉시 제외
                if (ForwardExpresswayDetector.angularDiffDeg(gpsBearingDeg, b) > 25.0) return@mapNotNull null
                val onSameRoad = inc.roadName.isNotBlank() && forwardRoadNames.any { rn ->
                    inc.roadName.contains(rn) || rn.contains(inc.roadName)
                }
                val nearForwardGraph = forward.any { sample ->
                    FrequentRouteTracker.haversineKm(inc.lat, inc.lng, sample.link.midLat, sample.link.midLng) <= 0.06
                }
                if (!onSameRoad && !nearForwardGraph) return@mapNotNull null
                inc to dKm
            }.minByOrNull { it.second }
        } else {
            null
        }

        // 우회 도로 실시간 속도 맵 (공간평균속도 기준)
        val liveSpeedByRoad = localLinks
            .filter { it.roadName.isNotBlank() && it.speedKmh > 0.0 && it.lanes >= 2 }
            .groupBy { it.roadName }
            .mapValues { (_, list) -> CommuteCorridorEngine.computeSpaceMeanSpeedKmh(list) ?: list.map { it.speedKmh }.average() }

        val refSpd = max(userSpeedKmh, 30.0)

        // Rule 5: 사용자 수동 브리핑 요청 (항상 명확한 현재 도로 + 전방 3km 요약)
        if (isManualRequest) {
            val statusSummary = when {
                aheadIncident != null -> {
                    val eta = IntuitiveVoiceScriptBuilder.distanceToEtaMin(aheadIncident.second, refSpd)
                    "전방 ${eta}분 거리에 ${aheadIncident.first.roadName.ifBlank { roadName }} 돌발이 있습니다. 속도를 줄이세요."
                }
                congestedForward.size >= MIN_CONGESTED_LINKS -> {
                    val spdInt = (forwardAvg ?: 20.0).roundToInt()
                    "전방 구간이 시속 ${spdInt}킬로로 밀리고 있습니다."
                }
                forward.isEmpty() -> "주변 도로 링크를 수신 중입니다. 잠시 후 다시 확인해 주세요."
                else -> "전방 3킬로미터 구간 소통이 원활합니다. 그대로 주행하세요."
            }
            val tone = when {
                aheadIncident != null || worstLevel.rank >= CongestionLevel.SEVERE.rank -> VoiceSignalTone.RED_DANGER
                congestedForward.size >= MIN_CONGESTED_LINKS -> VoiceSignalTone.AMBER_CAUTION
                else -> VoiceSignalTone.GREEN_CLEAR
            }
            val spoken = "현재 $roadName 주행 중입니다. $statusSummary"
            return LiveControlSnapshot(
                currentRoadName = roadName,
                currentLinkId = currentLink?.linkId,
                currentLinkSpeedKmh = currentLink?.speedKmh?.roundToInt(),
                currentHeadingDeg = gpsBearingDeg?.roundToInt(),
                matchedByLiveRoad = currentLink != null,
                forwardLinkCount = forward.size,
                forwardAvgSpeedKmh = forwardAvg?.roundToInt(),
                forwardMinSpeedKmh = forwardMin?.roundToInt(),
                forwardWorstLevel = worstLevel,
                speedDropPct = dropPct,
                activeRule = ControlRuleId.RULE_5_MANUAL_BRIEFING,
                tone = tone,
                headline = "현재 $roadName · 전방 ${forward.size}링크 ${worstLevel.labelKo}",
                spokenNarration = spoken,
                decisionReason = "수동 브리핑 요청",
                dedupKey = "manual",
            )
        }

        // 자동 관제 시 현재 주행 도로 링크에 정밀 매칭되지 않았으면(비경로/실내/주차) 경고 억제
        if (!isManualRequest && currentLink == null) {
            return LiveControlSnapshot(
                currentRoadName = roadName,
                currentLinkId = null,
                currentLinkSpeedKmh = null,
                currentHeadingDeg = gpsBearingDeg?.roundToInt(),
                matchedByLiveRoad = false,
                forwardLinkCount = 0,
                forwardAvgSpeedKmh = null,
                forwardMinSpeedKmh = null,
                forwardWorstLevel = CongestionLevel.FREE,
                speedDropPct = 0,
                activeRule = ControlRuleId.NONE,
                tone = VoiceSignalTone.GREEN_CLEAR,
                headline = "실제 주행 경로 확인 중",
                spokenNarration = null,
                decisionReason = "현재 도로 링크 미매칭 — 비경로 알림 억제",
                dedupKey = "",
            )
        }

        // Rule 1: 전방 돌발 확정 (최우선)
        if (aheadIncident != null) {
            val (inc, dKm) = aheadIncident
            val eta = IntuitiveVoiceScriptBuilder.distanceToEtaMin(dKm, refSpd)
            val incRoad = inc.roadName.ifBlank { roadName }
            val kind = when {
                inc.title.contains("통제") -> "통제"
                inc.title.contains("공사") -> "공사"
                inc.title.contains("정지") -> "정지차량"
                else -> "사고"
            }
            val spoken = "긴급 교통 관제 안내입니다. 전방 약 ${eta}분 거리, $incRoad 구간에 $kind 상황이 확인되었습니다. 지금 바로 속도를 줄이고 안전 거리를 확보하세요."
            return LiveControlSnapshot(
                currentRoadName = roadName,
                currentLinkId = currentLink?.linkId,
                currentLinkSpeedKmh = currentLink?.speedKmh?.roundToInt(),
                currentHeadingDeg = gpsBearingDeg?.roundToInt(),
                matchedByLiveRoad = currentLink != null,
                forwardLinkCount = forward.size,
                forwardAvgSpeedKmh = forwardAvg?.roundToInt(),
                forwardMinSpeedKmh = forwardMin?.roundToInt(),
                forwardWorstLevel = CongestionLevel.EXTREME,
                speedDropPct = dropPct,
                activeRule = ControlRuleId.RULE_1_CONFIRMED_INCIDENT,
                tone = VoiceSignalTone.RED_DANGER,
                headline = "[돌발 확정] $incRoad 전방 ${"%.1f".format(dKm)}km $kind",
                spokenNarration = spoken,
                decisionReason = "Rule 1: 전방 ${"%.1f".format(dKm)}km 공식 돌발",
                dedupKey = "r1_inc_$incRoad",
                targetDistanceKm = dKm,
            )
        }

        // Rule 2: 전방 실제 정체 진입 (신뢰 가능한 >=80m 링크 2개 이상 & 총 정체 길이 >=250m)
        val nearCongested = congestedForward.filter { sample ->
            sample.distanceAheadKm in 0.4..2.6 &&
                TrafficDataVerifier.isReliableRoadLink(
                    roadName = sample.link.roadName,
                    roadRank = sample.link.roadRank,
                    lanes = sample.link.lanes,
                    maxSpeedKmh = sample.link.maxSpeedKmh,
                    lengthM = sample.link.lengthM,
                )
        }
        if (TrafficDataVerifier.hasSufficientCongestedLength(nearCongested.map { it.link.lengthM })) {
            val firstJamDist = nearCongested.first().distanceAheadKm
            val jamMedianSpd = CongestionTruthFilter.medianOf(nearCongested.map { it.link.speedKmh })
            val learnedJamAssess = RoadFlowLearningEngine.assessWithBaseline(roadName, jamMedianSpd, learnedRoadProfile)
            if (!learnedJamAssess.isHabitualSlowSuppressed) {
                val adj = ProactiveDetourAdvisor.evaluateVerifiedComparison(
                    primaryRoadName = roadName,
                    primaryLevel = worstLevel,
                    primarySpeedKmh = jamMedianSpd,
                    liveSpeedByRoad = liveSpeedByRoad,
                )
                val adjTail = if (adj.factualNote.isNotBlank()) " ${adj.factualNote}" else ""
                val distText = String.format("%.1f", firstJamDist)
                val spoken = "실시간 교통 관제 안내입니다. 전방 ${distText}킬로미터, $roadName ${nearCongested.size}개 구간이 시속 ${jamMedianSpd.roundToInt()}킬로미터로 강하게 정체되고 있습니다.$adjTail 미리 서행하거나 우회 진입을 검토하세요."
                val tone = if (worstLevel.rank >= CongestionLevel.SEVERE.rank) VoiceSignalTone.RED_DANGER else VoiceSignalTone.AMBER_CAUTION
                return LiveControlSnapshot(
                    currentRoadName = roadName,
                    currentLinkId = currentLink?.linkId,
                    currentLinkSpeedKmh = currentLink?.speedKmh?.roundToInt(),
                    currentHeadingDeg = gpsBearingDeg?.roundToInt(),
                    matchedByLiveRoad = currentLink != null,
                    forwardLinkCount = forward.size,
                    forwardAvgSpeedKmh = forwardAvg?.roundToInt(),
                    forwardMinSpeedKmh = forwardMin?.roundToInt(),
                    forwardWorstLevel = worstLevel,
                    speedDropPct = dropPct,
                    activeRule = ControlRuleId.RULE_2_ACTIVE_CONGESTION,
                    tone = tone,
                    headline = "[정체 진입] $roadName 전방 ${distText}km (${jamMedianSpd.roundToInt()}km/h)",
                    spokenNarration = spoken,
                    decisionReason = "Rule 2: 전방 ${nearCongested.size}개 링크 동시 ${worstLevel.labelKo}",
                    dedupKey = "r2_jam_$roadName",
                    targetDistanceKm = firstJamDist,
                )
            }
        }

        // Rule 3: 타당성 검증된 정체 예상·교통량 급증 (신뢰 링크 >=2개·>=250m & 직전 대비 -22% 또는 학습 기준 대비 -28% 급락)
        val reliableForward = forward.filter { sample ->
            TrafficDataVerifier.isReliableRoadLink(
                roadName = sample.link.roadName,
                roadRank = sample.link.roadRank,
                lanes = sample.link.lanes,
                maxSpeedKmh = sample.link.maxSpeedKmh,
                lengthM = sample.link.lengthM,
            )
        }
        val hasValidForecastCorridor = TrafficDataVerifier.hasSufficientCongestedLength(reliableForward.map { it.link.lengthM })
        val learnedForwardAssess = if (forwardAvg != null) {
            RoadFlowLearningEngine.assessWithBaseline(roadName, forwardAvg, learnedRoadProfile)
        } else {
            null
        }
        val forwardPhysics = if (forwardAvg != null) {
            SelfCalibratingTrafficAnalyzer.analyze(
                roadName = roadName,
                liveSpeedKmh = forwardAvg,
                maxSpeedKmh = currentLink?.maxSpeedKmh ?: 0.0,
                upstreamSpeedKmh = currentLink?.speedKmh,
                profile = learnedRoadProfile,
            )
        } else {
            null
        }
        val effectiveDropPct = maxOf(dropPct, learnedForwardAssess?.dropFromBaselinePct ?: 0)
        val isLearnedSurge = learnedForwardAssess?.state == LearnedFlowState.SURGE_EXPECTED ||
            (forwardPhysics?.isShockwaveBreakdown == true && forwardAvg != null && forwardAvg < 42.0)
        if (forwardAvg != null && hasValidForecastCorridor && ((dropPct >= EXPECTED_DROP_THRESHOLD_PCT && forwardAvg < 40.0) || isLearnedSurge)) {
            val firstDist = reliableForward.first().distanceAheadKm.coerceAtLeast(1.0)
            val eta = IntuitiveVoiceScriptBuilder.distanceToEtaMin(firstDist, refSpd)
            val spoken = "정체 예상 주의 안내입니다. 전방 약 ${eta}분 거리, $roadName 구간 교통량이 급증하며 속도가 ${effectiveDropPct}퍼센트 급락해 시속 ${forwardAvg.roundToInt()}킬로미터로 떨어졌습니다. 곧 정체가 예상되오니 미리 서행 또는 우회를 준비하세요."
            return LiveControlSnapshot(
                currentRoadName = roadName,
                currentLinkId = currentLink?.linkId,
                currentLinkSpeedKmh = currentLink?.speedKmh?.roundToInt(),
                currentHeadingDeg = gpsBearingDeg?.roundToInt(),
                matchedByLiveRoad = currentLink != null,
                forwardLinkCount = forward.size,
                forwardAvgSpeedKmh = forwardAvg.roundToInt(),
                forwardMinSpeedKmh = forwardMin?.roundToInt(),
                forwardWorstLevel = worstLevel,
                speedDropPct = effectiveDropPct,
                activeRule = ControlRuleId.RULE_3_EXPECTED_CONGESTION,
                tone = VoiceSignalTone.AMBER_CAUTION,
                headline = "[정체 예상·급증] $roadName 전방 속도 -${effectiveDropPct}% 급락 (${forwardAvg.roundToInt()}km/h)",
                spokenNarration = spoken,
                decisionReason = "Rule 3: 신뢰 ${reliableForward.size}링크 속도 -${effectiveDropPct}% 급락(학습·실측 검증)",
                dedupKey = "r3_exp_$roadName",
                targetDistanceKm = firstDist,
            )
        }

        // Rule 4: 원활/유지 (침묵). 초단거리 정체 링크만 남은 경우는 오탐 폐기로 남긴다.
        val shortDiscard = forward.count { sample ->
            sample.level.rank >= CongestionLevel.MODERATE.rank &&
                sample.link.lengthM > 0.0 &&
                sample.link.lengthM < TrafficDataVerifier.MIN_VALID_LINK_LENGTH_M
        }
        val suppressed = if (shortDiscard > 0) ControlDecisionClassifier.SHORT_LINK_DISCARD else ""
        val silenceReason = when {
            suppressed.isNotBlank() -> "초단거리 ${shortDiscard}링크 정체 신호 폐기"
            forward.isEmpty() -> "주변 링크 수신 대기"
            else -> "전방 ${forward.size}링크 정상 (침묵 유지)"
        }
        return LiveControlSnapshot(
            currentRoadName = roadName,
            currentLinkId = currentLink?.linkId,
            currentLinkSpeedKmh = currentLink?.speedKmh?.roundToInt(),
            currentHeadingDeg = gpsBearingDeg?.roundToInt(),
            matchedByLiveRoad = currentLink != null,
            forwardLinkCount = forward.size,
            forwardAvgSpeedKmh = forwardAvg?.roundToInt(),
            forwardMinSpeedKmh = forwardMin?.roundToInt(),
            forwardWorstLevel = worstLevel,
            speedDropPct = dropPct,
            activeRule = ControlRuleId.NONE,
            tone = VoiceSignalTone.GREEN_CLEAR,
            headline = "$roadName 소통 원활",
            spokenNarration = null,
            decisionReason = silenceReason,
            dedupKey = "",
            suppressedRuleKo = suppressed,
        )
    }
}
