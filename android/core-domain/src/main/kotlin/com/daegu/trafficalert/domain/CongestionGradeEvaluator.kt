package com.daegu.trafficalert.domain

import kotlin.math.roundToInt

/**
 * 도로 등급별 통행속도 기준이 다르므로(고속도로 40km/h=정체 vs 도심 15km/h=정체)
 * 대구 도로명/유형에 따라 3개 도로 클래스로 분리 판정한다.
 */
enum class RoadClass(
    val labelKo: String,
    val freeFlowSpeedKmh: Double,
) {
    EXPRESSWAY("고속도로", 100.0),
    URBAN_HIGHWAY("도시고속·국도", 65.0),
    URBAN_ARTERIAL("도심 일반도로", 40.0),
}

/**
 * 5단계 도로 정체 등급 (시간대가 아닌 도로유형별 평균속도 + 극심 정체 정지보조신호 기반)
 * - EXTREME: 검정색 코어 + 강렬한 붉은 점멸
 * - SEVERE: 강렬한 붉은색 + 점멸
 * - MODERATE: 주황색 (서행·정체)
 * - LIGHT: 노랑색 (경미한 정체)
 * - FREE: 초록색 (원활)
 */
enum class CongestionLevel(
    val labelKo: String,
    val shortBadge: String,
    val rank: Int,
) {
    FREE("원활", "원활", 0),
    LIGHT("경미한 정체", "경미정체", 1),
    MODERATE("정체", "정체", 2),
    SEVERE("심한 정체", "심한정체", 3),
    EXTREME("극심한 정체", "극심정체", 4),
    ;

    companion object {
        fun fromRaw(raw: String?): CongestionLevel? =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
    }
}

data class CongestionAssessment(
    val level: CongestionLevel,
    val roadClass: RoadClass,
    val speedKmh: Double,
    val freeFlowRatioPct: Int,
    val standstillScore: Int,
    val standstillReason: String,
)

object CongestionGradeEvaluator {
    private val expresswayKeywords = listOf(
        "고속도로", "고속국도", "경부", "중앙고속", "외곽순환", "중부내륙", "광주대구",
        "북대구IC", "동대구IC", "서대구IC", "남대구IC", "수성IC", "칠곡IC", "금호JC",
        "팔공산IC", "율암IC", "화원옥포IC", "성서IC", "도동JC", "IC", "JC", "분기점",
    )

    private val urbanHighwayKeywords = listOf(
        "신천대로", "신천동로", "앞산순환", "앞산터널", "범안로", "테크노폴리스로",
        "4차순환", "순환도로", "도시고속", "강변도로", "국도", "달구벌외곽",
        "유천하이패스", "팔공로", "파계로", "가창로", "현풍로", "다사로",
    )

    fun classifyRoadClass(roadName: String): RoadClass {
        val clean = roadName.trim()
        if (clean.isBlank()) return RoadClass.URBAN_ARTERIAL
        if (expresswayKeywords.any { clean.contains(it, ignoreCase = true) }) {
            return RoadClass.EXPRESSWAY
        }
        if (urbanHighwayKeywords.any { clean.contains(it, ignoreCase = true) }) {
            return RoadClass.URBAN_HIGHWAY
        }
        return RoadClass.URBAN_ARTERIAL
    }

    /**
     * 도로유형별 권장 통행속도 임계값 + 극심 정체 보조신호(정지차량 비중 추정 지수) 판정.
     *
     * | 등급 | 고속도로 | 도시고속·국도 | 도심 일반도로 | 자유류 대비 |
     * | 원활 | 80 이상 | 50 이상 | 30 이상 | 85% 이상 |
     * | 경미한 정체 | 60~80 | 40~50 | 20~30 | 65~85% |
     * | 정체 | 40~60 | 30~40 | 15~20 | 45~65% |
     * | 심한 정체 | 20~40 | 15~30 | 5~15 | 25~45% |
     * | 극심한 정체 | 20 미만 | 15 미만 | 5 미만 | 25% 미만 |
     */
    fun evaluate(
        roadName: String,
        speedKmh: Double,
        hasIncidentOrControl: Boolean = false,
        sustainedLowPolls: Int = 0,
    ): CongestionAssessment {
        val roadClass = classifyRoadClass(roadName)
        val spd = speedKmh.coerceAtLeast(0.0)
        val ratioPct = ((spd / roadClass.freeFlowSpeedKmh) * 100.0).roundToInt().coerceIn(0, 120)

        val baseLevel = when (roadClass) {
            RoadClass.EXPRESSWAY -> when {
                spd >= 80.0 -> CongestionLevel.FREE
                spd >= 60.0 -> CongestionLevel.LIGHT
                spd >= 40.0 -> CongestionLevel.MODERATE
                spd >= 20.0 -> CongestionLevel.SEVERE
                else -> CongestionLevel.EXTREME
            }
            RoadClass.URBAN_HIGHWAY -> when {
                spd >= 50.0 -> CongestionLevel.FREE
                spd >= 40.0 -> CongestionLevel.LIGHT
                spd >= 30.0 -> CongestionLevel.MODERATE
                spd >= 15.0 -> CongestionLevel.SEVERE
                else -> CongestionLevel.EXTREME
            }
            RoadClass.URBAN_ARTERIAL -> when {
                spd >= 30.0 -> CongestionLevel.FREE
                spd >= 20.0 -> CongestionLevel.LIGHT
                spd >= 15.0 -> CongestionLevel.MODERATE
                spd >= 5.0 -> CongestionLevel.SEVERE
                else -> CongestionLevel.EXTREME
            }
        }

        // 극심한 정체(완전 정지) 자체 보조신호: 정지차량 비중 추정 지수(0~100)
        // 국내 공개 API에 정지차량 비율 필드가 없어 속도비율 + 초저속 + 돌발통제 + 지속횟수로 복합 산출
        val extremeSpeedThreshold = when (roadClass) {
            RoadClass.EXPRESSWAY -> 20.0
            RoadClass.URBAN_HIGHWAY -> 15.0
            RoadClass.URBAN_ARTERIAL -> 5.0
        }
        var standstill = ((1.0 - (spd / (extremeSpeedThreshold * 2.0)).coerceIn(0.0, 1.0)) * 70.0).roundToInt()
        if (spd < extremeSpeedThreshold) standstill += 20
        if (ratioPct < 25) standstill += 10
        if (hasIncidentOrControl) standstill += 15
        if (sustainedLowPolls >= 2) standstill += 10
        standstill = standstill.coerceIn(0, 100)

        val finalLevel = if (baseLevel == CongestionLevel.EXTREME || (ratioPct < 25 && hasIncidentOrControl)) {
            CongestionLevel.EXTREME
        } else {
            baseLevel
        }

        val reason = when {
            finalLevel == CongestionLevel.EXTREME && hasIncidentOrControl ->
                "완전정지·통제 결합 (정지보조 ${standstill}%)"
            finalLevel == CongestionLevel.EXTREME ->
                "완전정지 수준 (정지보조 ${standstill}% · 자유류대비 ${ratioPct}%)"
            finalLevel == CongestionLevel.SEVERE ->
                "심한 정체 (${roadClass.labelKo} ${spd.roundToInt()}km/h · 자유류대비 ${ratioPct}%)"
            else ->
                "${roadClass.labelKo} ${spd.roundToInt()}km/h (자유류대비 ${ratioPct}%)"
        }

        return CongestionAssessment(
            level = finalLevel,
            roadClass = roadClass,
            speedKmh = spd,
            freeFlowRatioPct = ratioPct,
            standstillScore = standstill,
            standstillReason = reason,
        )
    }
}
