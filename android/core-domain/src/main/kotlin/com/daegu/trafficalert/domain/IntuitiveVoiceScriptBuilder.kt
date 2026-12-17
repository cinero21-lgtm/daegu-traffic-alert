package com.daegu.trafficalert.domain

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 귀로 듣는 신호등 톤 단계 (언어 해석 전 0.3초 만에 위험도 직감).
 */
enum class VoiceSignalTone(val labelKo: String) {
    GREEN_CLEAR("원활"),
    AMBER_CAUTION("정체 주의"),
    RED_DANGER("긴급 주의"),
}

data class IntuitiveBriefing(
    val tone: VoiceSignalTone,
    val spokenText: String,
    val shortHeadline: String,
)

/**
 * '직관적(판단·해석 없이 즉시 행동 이해)' 3초 결론 우선(BLUF) 음성 화법 생성기.
 * - 숫자 나열(km/h, EWI 점수, 방위각)을 배제하고 [결론/행동 -> 체감 시간(N분 앞) -> 지명] 순으로 3초 이내 문장 생성.
 */
object IntuitiveVoiceScriptBuilder {
    fun distanceToEtaMin(distanceKm: Double, currentSpeedKmh: Double): Int {
        val safeDist = distanceKm.coerceAtLeast(0.2)
        val safeSpeed = max(currentSpeedKmh, 30.0)
        return max(1, ((safeDist / safeSpeed) * 60.0).roundToInt())
    }

    fun buildApproach(
        roadName: String,
        spotHint: String,
        level: CongestionLevel,
        distanceKm: Double = 1.5,
        currentSpeedKmh: Double = 40.0,
    ): IntuitiveBriefing {
        val road = roadName.ifBlank { "앞 도로" }
        val spot = spotHint.trim()
        val spotClause = if (spot.isNotBlank()) " $spot " else " "
        val etaMin = distanceToEtaMin(distanceKm, currentSpeedKmh)
        return when (level) {
            CongestionLevel.FREE -> IntuitiveBriefing(
                tone = VoiceSignalTone.GREEN_CLEAR,
                spokenText = "$road 뻥 뚫렸습니다. 그대로 진입하세요.",
                shortHeadline = "$road 원활 · 그대로 진입",
            )
            CongestionLevel.LIGHT -> IntuitiveBriefing(
                tone = VoiceSignalTone.AMBER_CAUTION,
                spokenText = "$road 약간 밀립니다.${spotClause}가볍게 서행하세요.",
                shortHeadline = "$road 약한 서행",
            )
            CongestionLevel.MODERATE -> IntuitiveBriefing(
                tone = VoiceSignalTone.AMBER_CAUTION,
                spokenText = "$road 지금 막힙니다.${spotClause}거북이 걸음, 우회하세요.",
                shortHeadline = "$road 정체 · 우회 권장",
            )
            CongestionLevel.SEVERE, CongestionLevel.EXTREME -> IntuitiveBriefing(
                tone = VoiceSignalTone.RED_DANGER,
                spokenText = "$road 꽉 막혔습니다! 앞 ${etaMin}분 거리부터 정지 수준, 다른 길로 가세요.",
                shortHeadline = "$road 심한 정체 · 즉시 우회",
            )
        }
    }

    fun buildGradeWorsened(
        roadName: String,
        newLevel: CongestionLevel,
        distanceKm: Double = 2.0,
        currentSpeedKmh: Double = 45.0,
    ): IntuitiveBriefing {
        val road = roadName.ifBlank { "앞 도로" }
        val etaMin = distanceToEtaMin(distanceKm, currentSpeedKmh)
        return when {
            newLevel.rank >= CongestionLevel.SEVERE.rank -> IntuitiveBriefing(
                tone = VoiceSignalTone.RED_DANGER,
                spokenText = "앞 ${etaMin}분 거리 $road 꽉 막힙니다! 지금 속도 줄이세요.",
                shortHeadline = "앞 ${etaMin}분 $road 급정체",
            )
            else -> IntuitiveBriefing(
                tone = VoiceSignalTone.AMBER_CAUTION,
                spokenText = "앞 ${etaMin}분 거리부터 $road 밀리기 시작합니다. 미리 차선 옮기세요.",
                shortHeadline = "앞 ${etaMin}분 $road 서행 시작",
            )
        }
    }

    fun buildConfirmedIncident(
        roadName: String,
        incidentType: String,
        distanceKm: Double = 2.0,
        currentSpeedKmh: Double = 50.0,
    ): IntuitiveBriefing {
        val road = roadName.ifBlank { "앞 도로" }
        val kind = when {
            incidentType.contains("통제") -> "통제"
            incidentType.contains("공사") -> "공사"
            incidentType.contains("정지") -> "정지차량"
            else -> "사고"
        }
        val etaMin = distanceToEtaMin(distanceKm, currentSpeedKmh)
        return IntuitiveBriefing(
            tone = VoiceSignalTone.RED_DANGER,
            spokenText = "앞 ${etaMin}분 거리 $road $kind! 지금 속도 줄이세요.",
            shortHeadline = "앞 ${etaMin}분 $road 확정 $kind",
        )
    }

    fun buildManualSummary(
        roadName: String,
        spotHint: String,
        level: CongestionLevel,
        incidentTitle: String?,
        distanceKm: Double = 2.0,
        currentSpeedKmh: Double = 40.0,
    ): IntuitiveBriefing {
        if (!incidentTitle.isNullOrBlank()) {
            return buildConfirmedIncident(roadName, incidentTitle, distanceKm, currentSpeedKmh)
        }
        return buildApproach(roadName, spotHint, level, distanceKm, currentSpeedKmh)
    }
}
