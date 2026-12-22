package com.daegu.trafficalert.domain

/**
 * 대구 ATMS GeoServer WFS(atms3:moct_link) 원본 링크 1건.
 */
data class RawWfsRoadLink(
    val linkId: String,
    val roadName: String,
    val roadRank: String = "",
    val lanes: Int = 0,
    val maxSpeedKmh: Double = 0.0,
    val speedKmh: Double,
    val lat: Double,
    val lng: Double,
    val lengthM: Double = 0.0,
)

/**
 * 도로별 직전 주기 지속성 추적 기록.
 */
data class RoadCycleRecord(
    val lastSeenMs: Long,
    val consecutiveCycles: Int,
    val previousMedianSpeedKmh: Double,
)

/**
 * 3중 오탐 필터(도로규격 + 다중링크 중앙값 + 2주기 지속성)를 통과한 확정 정체 도로.
 */
data class VerifiedCongestedRoad(
    val roadName: String,
    val roadRank: String,
    val lanes: Int,
    val maxSpeedKmh: Double,
    val medianSpeedKmh: Double,
    val previousMedianSpeedKmh: Double?,
    val congestedLinkCount: Int,
    val sustainedCycles: Int,
    val lat: Double,
    val lng: Double,
    val assessment: CongestionAssessment,
    val isExpresswayOrHighway: Boolean,
    val isForecastSurge: Boolean = false,
    val speedDropPct: Int = 0,
)

data class TruthFilterResult(
    val rawLinkCount: Int,
    val specPassedLinkCount: Int,
    val verifiedRoads: List<VerifiedCongestedRoad>,
    val updatedHistory: Map<String, RoadCycleRecord>,
)

/**
 * 무료 공공 WFS 원데이터의 3대 오탐 원인(이면도로, 단일링크 신호대기, 일시적 프로브 튐)을
 * 도메인 계층에서 차단하는 보수적 진위 판별 필터.
 */
object CongestionTruthFilter {
    private val expresswayRanks = setOf("101", "102", "103")
    private val expresswayWhitelist = listOf(
        "신천대로", "신천동로", "앞산순환", "앞산터널", "범안로",
        "대구외곽순환", "경부고속", "중앙고속", "중부내륙", "광주대구",
        "테크노폴리스로", "4차순환", "유천하이패스",
    )

    // 같은 API 5분 캐시 응답을 30초 간격으로 중복 폴링했을 때 2주기로 오인하지 않도록 최소 간격 2.5분
    const val MIN_NEW_CYCLE_GAP_MS = 150_000L
    const val MAX_CYCLE_RETENTION_MS = 10L * 60L * 1000L
    // 정체가 풀려 정상 속도로 회복된 도로는 유예 없이 즉시 이력에서 제거(0ms)
    const val MAX_MISSING_GRACE_MS = 0L
    const val SURGE_DROP_THRESHOLD_PCT = 22

    fun isExpresswayOrHighway(roadName: String, roadRank: String, maxSpeedKmh: Double): Boolean {
        val clean = roadName.trim()
        if (roadRank.trim() in expresswayRanks) return true
        if (expresswayWhitelist.any { clean.contains(it, ignoreCase = true) }) return true
        if (maxSpeedKmh >= 60.0) return true
        return CongestionGradeEvaluator.classifyRoadClass(clean) != RoadClass.URBAN_ARTERIAL
    }

    /**
     * 1단계: Zero-Trust 도로 규격·초단거리 필터 (80m 미만 정지선 링크 · ~길 골목 · 이면도로 · 1차로 제외).
     */
    fun passesRoadSpec(link: RawWfsRoadLink): Boolean {
        if (link.speedKmh <= 0.0) return false
        return TrafficDataVerifier.isReliableRoadLink(
            roadName = link.roadName,
            roadRank = link.roadRank,
            lanes = link.lanes,
            maxSpeedKmh = link.maxSpeedKmh,
            lengthM = link.lengthM,
        )
    }

    fun medianOf(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2.0
    }

    /**
     * 3중 필터 적용:
     * 1) 도로 규격 필터 (`road_rank`, `lanes`, `max_spd`)
     * 2) 동일 도로 2개 이상 링크 동시 정체 + 중앙값 속도 산출
     * 3) 2주기 연속 지속성 검증 (공식 돌발 동반 또는 4개 이상 링크 심한·극심 정체는 1주기 즉시 허용)
     */
    fun filter(
        rawLinks: List<RawWfsRoadLink>,
        previousHistory: Map<String, RoadCycleRecord>,
        nowMs: Long,
        officialIncidentRoads: Set<String> = emptySet(),
        learnedProfilesByRoad: Map<String, RoadFlowProfile> = emptyMap(),
    ): TruthFilterResult {
        val specPassed = rawLinks.filter { passesRoadSpec(it) }
        val byRoad = specPassed.groupBy { it.roadName.trim() }

        val nextHistory = mutableMapOf<String, RoadCycleRecord>()
        // 현재 실시간 WFS에서 정체가 풀려 사라진 도로는 즉시 이력 폐기 (정상 속도 회복 구간 핀 잔존 0%)
        for ((road, rec) in previousHistory) {
            if (road in byRoad && (nowMs - rec.lastSeenMs) in 0L..MAX_CYCLE_RETENTION_MS) {
                nextHistory[road] = rec
            }
        }

        val verified = mutableListOf<VerifiedCongestedRoad>()

        for ((roadName, links) in byRoad) {
            val isHighway = links.any { isExpresswayOrHighway(roadName, it.roadRank, it.maxSpeedKmh) }
            val congestedLinks = links.filter { link ->
                val assess = CongestionGradeEvaluator.evaluate(roadName = roadName, speedKmh = link.speedKmh)
                assess.level != CongestionLevel.FREE
            }

            val hasOfficialIncident = officialIncidentRoads.any { incRoad ->
                incRoad.isNotBlank() && (roadName.contains(incRoad) || incRoad.contains(roadName))
            }

            // 2단계: 동일 도로 최소 2개 이상 링크 + 총 연속 정체 길이 >= 250m 합의 (공식 사고/통제만 1링크 허용)
            val hasLengthQuorum = TrafficDataVerifier.hasSufficientCongestedLength(congestedLinks.map { it.lengthM })
            if (!hasLengthQuorum && !(hasOfficialIncident && congestedLinks.isNotEmpty())) {
                continue
            }

            val medianSpeed = medianOf(congestedLinks.map { it.speedKmh })
            val repLink = congestedLinks.minByOrNull { kotlin.math.abs(it.speedKmh - medianSpeed) }
                ?: congestedLinks.first()

            val prev = previousHistory[roadName]
            val gapMs = if (prev != null) nowMs - prev.lastSeenMs else Long.MAX_VALUE
            val (cycles, prevSpeed) = when {
                prev == null || gapMs > MAX_CYCLE_RETENTION_MS -> 1 to null
                gapMs < MIN_NEW_CYCLE_GAP_MS -> prev.consecutiveCycles to prev.previousMedianSpeedKmh
                else -> (prev.consecutiveCycles + 1) to prev.previousMedianSpeedKmh
            }

            nextHistory[roadName] = RoadCycleRecord(
                lastSeenMs = if (prev != null && gapMs < MIN_NEW_CYCLE_GAP_MS) prev.lastSeenMs else nowMs,
                consecutiveCycles = cycles,
                previousMedianSpeedKmh = if (prev != null && gapMs < MIN_NEW_CYCLE_GAP_MS) {
                    prev.previousMedianSpeedKmh
                } else {
                    medianSpeed
                },
            )

            val assessment = CongestionGradeEvaluator.evaluate(
                roadName = roadName,
                speedKmh = medianSpeed,
                hasIncidentOrControl = hasOfficialIncident,
                sustainedLowPolls = cycles,
            )
            if (assessment.level == CongestionLevel.FREE) continue

            val learnedAssess = RoadFlowLearningEngine.assessWithBaseline(
                roadName = roadName,
                liveSpeedKmh = medianSpeed,
                profile = learnedProfilesByRoad[roadName],
            )
            // 평소 이 시간대에도 원래 느린 신호 구간이면 공식 돌발이 없는 한 정체 오탐 억제
            if (learnedAssess.isHabitualSlowSuppressed && !hasOfficialIncident) continue

            // 교통량 급증·정체예상 타당성 분석:
            // 직전 유효 주기 대비 -22% 이상 급락 또는 학습된 평소 시간대 속도 대비 -28% 이상 급락 시 인정
            val cycleDropPct = if (prevSpeed != null && prevSpeed >= 22.0 && medianSpeed < prevSpeed) {
                (((prevSpeed - medianSpeed) / prevSpeed) * 100.0).toInt().coerceAtLeast(0)
            } else {
                0
            }
            val dropPct = maxOf(cycleDropPct, learnedAssess.dropFromBaselinePct)
            val isValidatedForecastSurge = hasLengthQuorum && (
                (cycleDropPct >= SURGE_DROP_THRESHOLD_PCT && medianSpeed < 40.0) ||
                    learnedAssess.state == LearnedFlowState.SURGE_EXPECTED
                )

            // 3단계: 2주기 지속성 검증
            // 예외: 공식 돌발 동반, 4개 이상 링크 심한·극심 정체, 또는 타당성 검증된 속도 급락(>=22%) 정체예상
            val passesPersistence = cycles >= 2 ||
                hasOfficialIncident ||
                isValidatedForecastSurge ||
                (congestedLinks.size >= 4 && assessment.level.rank >= CongestionLevel.SEVERE.rank)

            if (!passesPersistence) continue

            verified.add(
                VerifiedCongestedRoad(
                    roadName = roadName,
                    roadRank = repLink.roadRank,
                    lanes = repLink.lanes,
                    maxSpeedKmh = repLink.maxSpeedKmh,
                    medianSpeedKmh = medianSpeed,
                    previousMedianSpeedKmh = prevSpeed,
                    congestedLinkCount = congestedLinks.size,
                    sustainedCycles = cycles,
                    lat = repLink.lat,
                    lng = repLink.lng,
                    assessment = assessment,
                    isExpresswayOrHighway = isHighway,
                    isForecastSurge = isValidatedForecastSurge && assessment.level.rank <= CongestionLevel.MODERATE.rank,
                    speedDropPct = dropPct,
                )
            )
        }

        val sorted = verified.sortedWith(
            compareByDescending<VerifiedCongestedRoad> { it.assessment.level.rank }
                .thenByDescending { it.isExpresswayOrHighway }
                .thenByDescending { it.congestedLinkCount }
        )

        return TruthFilterResult(
            rawLinkCount = rawLinks.size,
            specPassedLinkCount = specPassed.size,
            verifiedRoads = sorted,
            updatedHistory = nextHistory,
        )
    }
}
