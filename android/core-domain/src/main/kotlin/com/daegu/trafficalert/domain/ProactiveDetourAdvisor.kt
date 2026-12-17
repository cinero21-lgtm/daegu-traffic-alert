package com.daegu.trafficalert.domain

import kotlin.math.roundToInt

data class DetourAlternative(
    val primaryRoad: String,
    val adjacentRoad: String,
)

data class DetourAdvice(
    val primaryRoad: String,
    val verifiedFasterRoad: String?,
    val verifiedAdjacentSpeedKmh: Int?,
    val bothCongested: Boolean,
    val tone: VoiceSignalTone,
    val factualNote: String,
    val shortHeadline: String,
)

/**
 * 100% 실측 기반 인접 도로 비교기 (가짜 'N분 절약' · 가짜 '램프 진출' 멘트 전면 제거).
 * - 목적지·램프 연결 구조(Topology) 없이 '중간에 빠지면 N분 단축'이라고 말하는 것은 허위이므로 절대 생성하지 않는다.
 * - 오직 현재 GPS BBOX 내에 본선과 인접 도로 **둘 다 실제 WFS 실측 속도가 존재**하고,
 *   인접 도로 실측 속도가 본선보다 12km/h 이상 빠르며 30km/h 이상일 때만 사실(실측 속도)만 참고로 덧붙인다.
 */
object ProactiveDetourAdvisor {
    private val adjacentRoadPairs = listOf(
        DetourAlternative("신천대로", "신천동로"),
        DetourAlternative("신천동로", "신천대로"),
        DetourAlternative("달구벌대로", "국채보상로"),
        DetourAlternative("동대구로", "수성로"),
        DetourAlternative("팔달로", "침산로"),
        DetourAlternative("앞산순환로", "대명로"),
        DetourAlternative("범안로", "유니버시아드로"),
    )

    fun findAdjacentCandidates(primaryRoadName: String): List<DetourAlternative> {
        val clean = primaryRoadName.trim()
        if (clean.isBlank()) return emptyList()
        return adjacentRoadPairs.filter { clean.contains(it.primaryRoad) || it.primaryRoad.contains(clean) }
    }

    /**
     * 실측 속도 맵(liveSpeedByRoad)에 실제로 측정된 인접 도로가 있을 때만 사실 기반 비교 결과를 반환한다.
     * 측정값이 없는 도로를 임의로 '원활(48km/h)'로 가정하지 않는다.
     */
    fun evaluateVerifiedComparison(
        primaryRoadName: String,
        primaryLevel: CongestionLevel,
        primarySpeedKmh: Double?,
        liveSpeedByRoad: Map<String, Double>,
    ): DetourAdvice {
        val road = primaryRoadName.ifBlank { "현재 도로" }
        val tone = if (primaryLevel.rank >= CongestionLevel.SEVERE.rank) {
            VoiceSignalTone.RED_DANGER
        } else {
            VoiceSignalTone.AMBER_CAUTION
        }
        if (primarySpeedKmh == null || primarySpeedKmh <= 0.0) {
            return DetourAdvice(
                primaryRoad = road,
                verifiedFasterRoad = null,
                verifiedAdjacentSpeedKmh = null,
                bothCongested = false,
                tone = tone,
                factualNote = "",
                shortHeadline = "$road ${primaryLevel.labelKo}",
            )
        }

        val measuredAdjacent = findAdjacentCandidates(road).mapNotNull { alt ->
            val realSpd = liveSpeedByRoad.entries
                .firstOrNull { (k, v) -> v > 0.0 && (k.contains(alt.adjacentRoad) || alt.adjacentRoad.contains(k)) }
                ?.value ?: return@mapNotNull null // 실측값 없으면 절대 가정하지 않음
            alt to realSpd
        }.maxByOrNull { it.second }

        if (measuredAdjacent != null) {
            val (alt, adjSpd) = measuredAdjacent
            val adjInt = adjSpd.roundToInt()
            if (adjSpd >= 30.0 && (adjSpd - primarySpeedKmh) >= 12.0) {
                return DetourAdvice(
                    primaryRoad = road,
                    verifiedFasterRoad = alt.adjacentRoad,
                    verifiedAdjacentSpeedKmh = adjInt,
                    bothCongested = false,
                    tone = tone,
                    factualNote = "참고로 인접 ${alt.adjacentRoad}는 현재 실측 시속 ${adjInt}킬로입니다.",
                    shortHeadline = "$road ${primarySpeedKmh.roundToInt()}km/h · 인접 ${alt.adjacentRoad} ${adjInt}km/h",
                )
            }
            if (adjSpd < 25.0) {
                return DetourAdvice(
                    primaryRoad = road,
                    verifiedFasterRoad = null,
                    verifiedAdjacentSpeedKmh = adjInt,
                    bothCongested = true,
                    tone = tone,
                    factualNote = "인접 ${alt.adjacentRoad}도 시속 ${adjInt}킬로로 함께 밀리고 있습니다.",
                    shortHeadline = "$road · ${alt.adjacentRoad} 동반 정체",
                )
            }
        }

        return DetourAdvice(
            primaryRoad = road,
            verifiedFasterRoad = null,
            verifiedAdjacentSpeedKmh = null,
            bothCongested = false,
            tone = tone,
            factualNote = "",
            shortHeadline = "$road ${primaryLevel.labelKo} (${primarySpeedKmh.roundToInt()}km/h)",
        )
    }
}
