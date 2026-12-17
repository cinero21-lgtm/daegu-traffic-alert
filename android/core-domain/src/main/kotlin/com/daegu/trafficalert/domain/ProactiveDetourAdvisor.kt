package com.daegu.trafficalert.domain

import kotlin.math.roundToInt

data class DetourAlternative(
    val primaryRoad: String,
    val detourRoad: String,
    val junctionHint: String,
)

data class DetourAdvice(
    val primaryRoad: String,
    val recommendedDetourRoad: String?,
    val junctionHint: String,
    val estimatedSaveMin: Int,
    val bothCongested: Boolean,
    val tone: VoiceSignalTone,
    val spokenNarration: String,
    val shortHeadline: String,
)

/**
 * 경로상 사전 우회 예방 지시 및 도로 흐름 예측 관제 엔진.
 * - 본선 전방이 정체 조짐/정체 예상일 때, 짝지어진 우회 도로의 실시간 속도를 교차 비교한다.
 * - 우회 도로가 실제로 여유로울 때만 구체적 분기점과 함께 자연스러운 우회 나레이션을 생성하고,
 *   둘 다 막히면 무리한 우회를 막고 본선 서행을 안내한다.
 */
object ProactiveDetourAdvisor {
    private val daeguDetourPairs = listOf(
        DetourAlternative("신천대로", "신천동로", "가까운 교량 나들목"),
        DetourAlternative("신천동로", "신천대로", "인근 교량 램프"),
        DetourAlternative("달구벌대로", "국채보상로", "다음 주요 네거리"),
        DetourAlternative("동대구로", "수성로", "범어·황금 방면 교차로"),
        DetourAlternative("팔달로", "침산로", "팔달교 전 분기점"),
        DetourAlternative("앞산순환로", "대명로", "앞산네거리 방면"),
        DetourAlternative("범안로", "유니버시아드로", "삼덕요금소 전 분기"),
        DetourAlternative("경부고속도로", "대구외곽순환도로", "다음 나들목"),
        DetourAlternative("중앙고속도로", "칠곡중앙대로", "칠곡·동명 나들목"),
    )

    fun findDetourCandidates(primaryRoadName: String): List<DetourAlternative> {
        val clean = primaryRoadName.trim()
        if (clean.isBlank()) return emptyList()
        return daeguDetourPairs.filter { clean.contains(it.primaryRoad) || it.primaryRoad.contains(clean) }
    }

    /**
     * 본선과 우회 도로의 실시간 소통 속도를 비교해 사전 우회 예방 지시를 생성한다.
     */
    fun evaluateDetour(
        primaryRoadName: String,
        primaryLevel: CongestionLevel,
        primarySpeedKmh: Double?,
        liveSpeedByRoad: Map<String, Double>,
        distanceKm: Double = 2.0,
        currentSpeedKmh: Double = 45.0,
        isEarlyTrendWarning: Boolean = false,
    ): DetourAdvice {
        val road = primaryRoadName.ifBlank { "앞 도로" }
        val etaMin = IntuitiveVoiceScriptBuilder.distanceToEtaMin(distanceKm, currentSpeedKmh)
        val pSpd = primarySpeedKmh ?: when (primaryLevel) {
            CongestionLevel.EXTREME -> 8.0
            CongestionLevel.SEVERE -> 15.0
            CongestionLevel.MODERATE -> 24.0
            CongestionLevel.LIGHT -> 36.0
            CongestionLevel.FREE -> 58.0
        }

        val candidates = findDetourCandidates(road)
        val bestDetour = candidates.map { alt ->
            // liveSpeedByRoad 에 정체로 기록되지 않았다면 원활(기본 48km/h)로 간주
            val detourSpd = liveSpeedByRoad.entries
                .firstOrNull { (k, _) -> k.contains(alt.detourRoad) || alt.detourRoad.contains(k) }
                ?.value ?: 48.0
            alt to detourSpd
        }.maxByOrNull { it.second }

        if (bestDetour != null) {
            val (alt, detourSpd) = bestDetour
            val speedGain = detourSpd - pSpd
            if (speedGain >= 10.0 && detourSpd >= 28.0) {
                val saveMin = ((speedGain / 4.5).roundToInt()).coerceIn(3, 15)
                val tone = if (primaryLevel.rank >= CongestionLevel.SEVERE.rank) {
                    VoiceSignalTone.RED_DANGER
                } else {
                    VoiceSignalTone.AMBER_CAUTION
                }
                val lead = if (isEarlyTrendWarning) {
                    "조금 앞 $road 흐름이 벌써 느려지고 있어요."
                } else {
                    "앞 ${etaMin}분 거리 $road 구간이 꽤 막히고 있어요."
                }
                val narration = "$lead ${alt.junctionHint}에서 ${alt.detourRoad} 쪽으로 빠지시면, 약 ${saveMin}분 정도 아끼실 수 있습니다."
                return DetourAdvice(
                    primaryRoad = road,
                    recommendedDetourRoad = alt.detourRoad,
                    junctionHint = alt.junctionHint,
                    estimatedSaveMin = saveMin,
                    bothCongested = false,
                    tone = tone,
                    spokenNarration = narration,
                    shortHeadline = "${alt.detourRoad} 우회 권장 (약 ${saveMin}분 절약)",
                )
            } else {
                // 우회 도로도 같이 막히는 상황 -> 무리한 우회 방지
                val narration = "$road 와 ${alt.detourRoad} 모두 같이 밀리고 있어요. 무리하게 우회하지 마시고, 본선에서 여유 있게 서행하세요."
                return DetourAdvice(
                    primaryRoad = road,
                    recommendedDetourRoad = null,
                    junctionHint = alt.junctionHint,
                    estimatedSaveMin = 0,
                    bothCongested = true,
                    tone = VoiceSignalTone.AMBER_CAUTION,
                    spokenNarration = narration,
                    shortHeadline = "$road · ${alt.detourRoad} 동반 정체 · 본선 서행",
                )
            }
        }

        // 등록된 우회 쌍이 없는 일반 도로: 사전 예방 감속 안내
        val tone = if (primaryLevel.rank >= CongestionLevel.SEVERE.rank) VoiceSignalTone.RED_DANGER else VoiceSignalTone.AMBER_CAUTION
        val narration = if (isEarlyTrendWarning) {
            "앞 ${etaMin}분 거리 $road 흐름이 빠르게 느려지고 있어요. 미리 속도를 조금 줄이고 차선을 잡아두세요."
        } else {
            "앞 ${etaMin}분 거리 $road 구간이 정체 중이에요. 급정거에 대비해 안전거리를 넉넉히 두세요."
        }
        return DetourAdvice(
            primaryRoad = road,
            recommendedDetourRoad = null,
            junctionHint = "",
            estimatedSaveMin = 0,
            bothCongested = false,
            tone = tone,
            spokenNarration = narration,
            shortHeadline = "앞 ${etaMin}분 $road 정체 예방 서행",
        )
    }
}
