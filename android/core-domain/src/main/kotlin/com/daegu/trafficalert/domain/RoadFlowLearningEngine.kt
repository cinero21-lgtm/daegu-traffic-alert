package com.daegu.trafficalert.domain

import kotlin.math.roundToInt

enum class LearnedFlowState(val labelKo: String) {
    FREE("원활"),
    SURGE_EXPECTED("정체예정·급증"),
    CONGESTED("정체"),
}

data class RoadFlowProfile(
    val emaSpeedKmh: Double,
    val sampleCount: Int,
    val emaVariance: Double = 25.0,
    val adaptiveZThreshold: Double = SelfCalibratingTrafficAnalyzer.DEFAULT_Z_THRESHOLD,
    val verifiedHits: Int = 0,
    val falseAlarms: Int = 0,
)

data class LearnedFlowAssessment(
    val state: LearnedFlowState,
    val dropFromBaselinePct: Int,
    val isHabitualSlowSuppressed: Boolean,
)

/**
 * 도로명 × 평일/주말 × 시간대별 실측 속도 EMA 자동 학습기.
 * - 평소 해당 시간대 평균 속도를 학습(최소 3회 이상 누적 시 신뢰)
 * - 원래 신호가 많아 평소에도 느린 구간은 오탐 억제, 평소 대비 28% 이상 급락 시 정체예정·급증으로 정확 판정.
 */
object RoadFlowLearningEngine {
    const val MIN_TRUSTED_SAMPLES = 3
    const val EMA_ALPHA = 0.20
    const val SURGE_DROP_FROM_BASELINE_PCT = 28

    fun bucketKey(roadName: String, isWeekday: Boolean, hourOfDay: Int): String {
        val dayTag = if (isWeekday) "W" else "E"
        val h = hourOfDay.coerceIn(0, 23)
        return "${roadName.trim()}_${dayTag}_$h"
    }

    fun updateProfile(previous: RoadFlowProfile?, observedSpeedKmh: Double): RoadFlowProfile {
        if (observedSpeedKmh <= 1.0 || observedSpeedKmh > 140.0) {
            return previous ?: RoadFlowProfile(observedSpeedKmh.coerceIn(5.0, 100.0), 0)
        }
        if (previous == null || previous.sampleCount <= 0) {
            return RoadFlowProfile(emaSpeedKmh = observedSpeedKmh, sampleCount = 1)
        }
        val diff = observedSpeedKmh - previous.emaSpeedKmh
        val nextEma = previous.emaSpeedKmh + EMA_ALPHA * diff
        val nextVar = ((1.0 - EMA_ALPHA) * (previous.emaVariance + EMA_ALPHA * diff * diff)).coerceIn(9.0, 400.0)
        return previous.copy(
            emaSpeedKmh = nextEma,
            sampleCount = (previous.sampleCount + 1).coerceAtMost(500),
            emaVariance = nextVar,
        )
    }

    fun assessWithBaseline(
        roadName: String,
        liveSpeedKmh: Double,
        profile: RoadFlowProfile?,
    ): LearnedFlowAssessment {
        val staticLevel = CongestionGradeEvaluator.evaluate(roadName, liveSpeedKmh).level
        val trustedBaseline = profile?.takeIf { it.sampleCount >= MIN_TRUSTED_SAMPLES && it.emaSpeedKmh >= 15.0 }?.emaSpeedKmh

        if (trustedBaseline == null) {
            val st = if (staticLevel.rank >= CongestionLevel.MODERATE.rank) LearnedFlowState.CONGESTED else LearnedFlowState.FREE
            return LearnedFlowAssessment(state = st, dropFromBaselinePct = 0, isHabitualSlowSuppressed = false)
        }

        val dropPct = (((trustedBaseline - liveSpeedKmh) / trustedBaseline) * 100.0).roundToInt().coerceAtLeast(0)

        // 1) 평소 이 시간대 속도와 거의 비슷(85% 이상 유지)하고 15km/h 이상이면 습관적 신호대기 구간으로 보고 정체 오탐 억제
        if (liveSpeedKmh >= trustedBaseline * 0.85 && liveSpeedKmh >= 15.0 && staticLevel.rank <= CongestionLevel.MODERATE.rank) {
            return LearnedFlowAssessment(
                state = LearnedFlowState.FREE,
                dropFromBaselinePct = dropPct,
                isHabitualSlowSuppressed = staticLevel != CongestionLevel.FREE,
            )
        }

        // 2) 심한·극심 정체는 즉시 정체 확정
        if (staticLevel.rank >= CongestionLevel.SEVERE.rank) {
            return LearnedFlowAssessment(
                state = LearnedFlowState.CONGESTED,
                dropFromBaselinePct = dropPct,
                isHabitualSlowSuppressed = false,
            )
        }

        // 3) 물리 충격파(Greenshields + 적응형 Z-Score) 또는 평소 속도 대비 28% 이상 급락 -> 정체예정·교통량 급증
        val physics = SelfCalibratingTrafficAnalyzer.analyze(
            roadName = roadName,
            liveSpeedKmh = liveSpeedKmh,
            profile = profile,
        )
        if ((dropPct >= SURGE_DROP_FROM_BASELINE_PCT || physics.isShockwaveBreakdown) && liveSpeedKmh < 42.0) {
            return LearnedFlowAssessment(
                state = LearnedFlowState.SURGE_EXPECTED,
                dropFromBaselinePct = dropPct,
                isHabitualSlowSuppressed = false,
            )
        }

        val fallback = if (staticLevel.rank >= CongestionLevel.MODERATE.rank) LearnedFlowState.CONGESTED else LearnedFlowState.FREE
        return LearnedFlowAssessment(state = fallback, dropFromBaselinePct = dropPct, isHabitualSlowSuppressed = false)
    }
}
