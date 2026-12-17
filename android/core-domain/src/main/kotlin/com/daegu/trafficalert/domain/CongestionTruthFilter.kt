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
    const val MAX_CYCLE_RETENTION_MS = 15L * 60L * 1000L

    fun isExpresswayOrHighway(roadName: String, roadRank: String, maxSpeedKmh: Double): Boolean {
        val clean = roadName.trim()
        if (roadRank.trim() in expresswayRanks) return true
        if (expresswayWhitelist.any { clean.contains(it, ignoreCase = true) }) return true
        if (maxSpeedKmh >= 60.0) return true
        return CongestionGradeEvaluator.classifyRoadClass(clean) != RoadClass.URBAN_ARTERIAL
    }

    /**
     * 1단계: 도로 규격 필터 (이면도로·1차로·제한속도 50 미만 제외).
     */
    fun passesRoadSpec(link: RawWfsRoadLink): Boolean {
        if (link.roadName.isBlank() || link.speedKmh <= 0.0) return false
        val rank = link.roadRank.trim()
        if (rank == "107" || rank == "108") return false
        if (link.lanes == 1) return false
        if (link.maxSpeedKmh > 0.0 && link.maxSpeedKmh < 50.0) return false
        return true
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
    ): TruthFilterResult {
        val specPassed = rawLinks.filter { passesRoadSpec(it) }
        val byRoad = specPassed.groupBy { it.roadName.trim() }

        val nextHistory = mutableMapOf<String, RoadCycleRecord>()
        // 최근 유효 이력 보존 (잠시 누락된 도로의 급격한 리셋 방지용, 15분 초과분 정리)
        for ((road, rec) in previousHistory) {
            if ((nowMs - rec.lastSeenMs) in 0L..MAX_CYCLE_RETENTION_MS) {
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

            // 2단계: 동일 도로 최소 2개 이상 링크 합의 (공식 사고/통제가 있는 도로만 1링크 허용)
            if (congestedLinks.size < 2 && !(hasOfficialIncident && congestedLinks.isNotEmpty())) {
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

            // 3단계: 2주기 지속성 검증
            // 예외: 공식 돌발 동반 또는 4개 이상 링크가 동시에 심한·극심 정체일 때는 첫 주기 즉시 통과
            val passesPersistence = cycles >= 2 ||
                hasOfficialIncident ||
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
