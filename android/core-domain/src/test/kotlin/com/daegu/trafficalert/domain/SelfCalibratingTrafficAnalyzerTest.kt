package com.daegu.trafficalert.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfCalibratingTrafficAnalyzerTest {
    @Test
    fun distinguishesHighVarianceUrbanNoiseFromSteadyExpresswaySurge() {
        // 1) 편차가 큰 도심 신호 구간(평균 28km/h, 분산 100 -> 표준편차 10km/h)
        val noisyUrban = RoadFlowProfile(emaSpeedKmh = 28.0, sampleCount = 10, emaVariance = 100.0)
        val urbanMetrics = SelfCalibratingTrafficAnalyzer.analyze(
            roadName = "중앙대로",
            liveSpeedKmh = 20.0,
            maxSpeedKmh = 50.0,
            profile = noisyUrban,
        )
        // z = (28-20)/10 = 0.8 (< 2.0) -> 오탐 충격파 미발동
        assertFalse(urbanMetrics.isShockwaveBreakdown)

        // 2) 안정적인 고속화도로(신천대로 평균 62km/h, 분산 16 -> 표준편차 4km/h)가 42km/h로 급락
        val steadyExp = RoadFlowProfile(emaSpeedKmh = 62.0, sampleCount = 10, emaVariance = 16.0)
        val expMetrics = SelfCalibratingTrafficAnalyzer.analyze(
            roadName = "신천대로",
            liveSpeedKmh = 42.0,
            maxSpeedKmh = 80.0,
            upstreamSpeedKmh = 60.0,
            profile = steadyExp,
        )
        // z = (62-42)/4 = 5.0 >= 2.0 & 상하류 속도차 18km/h -> 충격파 정체예상 정확 감지
        assertTrue(expMetrics.isShockwaveBreakdown)
        assertTrue(expMetrics.confidencePct >= 85)
    }

    @Test
    fun selfCalibrationTightensThresholdOnFalseAlarmAndRelaxesOnHit() {
        val base = RoadFlowProfile(emaSpeedKmh = 55.0, sampleCount = 6, emaVariance = 25.0, adaptiveZThreshold = 2.0)
        // 10분 뒤 실제 원활(54km/h) -> 오탐 판정 -> Z 임계값 자동 상향(2.3)
        val tightened = SelfCalibratingTrafficAnalyzer.calibrateFromOutcome(base, 54.0, "신천대로")
        assertTrue(tightened.adaptiveZThreshold > base.adaptiveZThreshold)
        assertTrue(tightened.falseAlarms == 1)

        // 10분 뒤 실제 정체(18km/h) -> 적중 판정 -> Z 임계값 소폭 복원
        val hit = SelfCalibratingTrafficAnalyzer.calibrateFromOutcome(tightened, 18.0, "신천대로")
        assertTrue(hit.adaptiveZThreshold < tightened.adaptiveZThreshold)
        assertTrue(hit.verifiedHits == 1)
    }
}
