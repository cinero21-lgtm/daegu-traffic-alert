package com.daegu.trafficalert.domain

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class FlowPhysicsMetrics(
    val freeFlowSpeedKmh: Double,
    val densityRatio: Double,       // 0.0 (한산) ~ 1.0 (완전 정지)
    val volumeSaturationPct: Int,   // 0~100% (Greenshields 4*(v/vf)*(1-v/vf))
    val zScoreDrop: Double,         // 학습 평균 대비 표준편차 이탈 배수
    val isShockwaveBreakdown: Boolean,
    val confidencePct: Int,
)

data class PendingSurgePrediction(
    val roadName: String,
    val predictedAtMs: Long,
    val speedAtPredictionKmh: Double,
)

/**
 * 재귀적 자가 보정(Self-Calibrating) 교통흐름·교통량 물리 분석 엔진.
 * 1) Greenshields 교통류 기본관계식: 속도비(v/vf)로부터 밀도 포화도와 교통량 포화지수(V/C) 산출
 * 2) 도로×시간대 지수가중 평균·분산(EMA Mean/Variance) 기반 적응형 Z-Score 이상 탐지
 * 3) 자가 검수 피드백 루프: '정체예상' 예측 5~10분 뒤 실제 WFS 속도와 대조해 오탐 시 임계 Z값을 자동 상향 보정
 */
object SelfCalibratingTrafficAnalyzer {
    const val DEFAULT_Z_THRESHOLD = 2.0
    const val MIN_Z_THRESHOLD = 1.8
    const val MAX_Z_THRESHOLD = 3.2
    const val MIN_STD_DEV_KMH = 4.0
    const val VERIFY_WINDOW_MIN_MS = 5L * 60_000L
    const val VERIFY_WINDOW_MAX_MS = 12L * 60_000L

    fun defaultFreeFlowSpeed(roadName: String, maxSpeedKmh: Double): Double {
        if (maxSpeedKmh >= 40.0) return maxSpeedKmh
        return when (CongestionGradeEvaluator.classifyRoadClass(roadName)) {
            RoadClass.EXPRESSWAY -> 100.0
            RoadClass.URBAN_HIGHWAY -> 70.0
            RoadClass.URBAN_ARTERIAL -> 50.0
        }
    }

    /**
     * Greenshields 물리 지표 + 학습 분산 Z-Score + 상하류 속도차 충격파(Shockwave) 종합 산출.
     */
    fun analyze(
        roadName: String,
        liveSpeedKmh: Double,
        maxSpeedKmh: Double = 0.0,
        upstreamSpeedKmh: Double? = null,
        profile: RoadFlowProfile? = null,
    ): FlowPhysicsMetrics {
        val trustedProfile = profile?.takeIf { it.sampleCount >= RoadFlowLearningEngine.MIN_TRUSTED_SAMPLES }
        val vf = max(
            defaultFreeFlowSpeed(roadName, maxSpeedKmh),
            trustedProfile?.emaSpeedKmh ?: 0.0,
        ).coerceAtLeast(30.0)

        val ratio = (liveSpeedKmh / vf).coerceIn(0.0, 1.0)
        val density = (1.0 - ratio).coerceIn(0.0, 1.0)
        // Greenshields 포화도: v = 0.5 * vf 에서 교통량 최대(100%), 그 이하로 떨어지면 과포화 정체 붕괴
        val vcNorm = (4.0 * ratio * (1.0 - ratio)).coerceIn(0.0, 1.0)
        val volSatPct = (vcNorm * 100.0).roundToInt()

        val zDrop = if (trustedProfile != null && trustedProfile.emaSpeedKmh >= 15.0) {
            val std = max(sqrt(max(trustedProfile.emaVariance, 0.0)), MIN_STD_DEV_KMH)
            ((trustedProfile.emaSpeedKmh - liveSpeedKmh) / std).coerceAtLeast(0.0)
        } else {
            0.0
        }

        // 충격파(Shockwave) 판정: 상류(진입부)보다 하류가 12km/h 이상 급감하며 임계속도(0.62*vf) 아래로 진입
        val shockwaveBySpatial = upstreamSpeedKmh != null &&
            (upstreamSpeedKmh - liveSpeedKmh) >= 12.0 &&
            liveSpeedKmh < vf * 0.62
        val zThresh = trustedProfile?.adaptiveZThreshold ?: DEFAULT_Z_THRESHOLD
        val shockwaveByZ = trustedProfile != null && zDrop >= zThresh && liveSpeedKmh < vf * 0.72
        val isBreakdown = shockwaveBySpatial || shockwaveByZ

        var conf = 55
        if (trustedProfile != null) conf += 15
        if (shockwaveBySpatial) conf += 15
        if (zDrop >= zThresh) conf += 15
        if (density >= 0.55) conf += 10

        return FlowPhysicsMetrics(
            freeFlowSpeedKmh = vf,
            densityRatio = density,
            volumeSaturationPct = volSatPct,
            zScoreDrop = zDrop,
            isShockwaveBreakdown = isBreakdown,
            confidencePct = conf.coerceIn(0, 99),
        )
    }

    /**
     * 자가 검수 피드백 루프:
     * 5~12분 전 '정체예상'으로 예측했던 도로의 현재 실측 속도를 확인해
     * - 실제 정체로 악화/유지(HIT) -> 임계 Z값 소폭 완화(-0.1, 하한 1.8)
     * - 원활로 해소/오탐(FALSE_ALARM) -> 임계 Z값 자동 강화(+0.3, 상한 3.2)해 향후 오탐 억제
     */
    fun calibrateFromOutcome(
        profile: RoadFlowProfile,
        actualSpeedLaterKmh: Double,
        roadName: String,
    ): RoadFlowProfile {
        val laterLevel = CongestionGradeEvaluator.evaluate(roadName, actualSpeedLaterKmh).level
        val wasTrueCongestion = laterLevel.rank >= CongestionLevel.MODERATE.rank
        return if (wasTrueCongestion) {
            profile.copy(
                adaptiveZThreshold = max(MIN_Z_THRESHOLD, profile.adaptiveZThreshold - 0.1),
                verifiedHits = profile.verifiedHits + 1,
            )
        } else {
            profile.copy(
                adaptiveZThreshold = min(MAX_Z_THRESHOLD, profile.adaptiveZThreshold + 0.3),
                falseAlarms = profile.falseAlarms + 1,
            )
        }
    }
}
