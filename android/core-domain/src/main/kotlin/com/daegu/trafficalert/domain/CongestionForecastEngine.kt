package com.daegu.trafficalert.domain

import kotlin.math.roundToInt

enum class ForecastLevel(
    val labelKo: String,
    val shortBadge: String,
    val etaKo: String,
    val rank: Int,
) {
    CLEAR("소통 원활", "원활", "정상 흐름", 0),
    WATCH("정체 조짐", "정체조짐", "주변 감속 · CCTV 확인 권장", 1),
    LIKELY("정체 유입 주의", "유입주의", "인접 구간 정체 확산 중", 2),
    IMMINENT("정체 임박", "정체임박", "즉시 정체·우회 권장", 3),
}

data class SpeedObservation(
    val speedKmh: Double,
    val timestampMs: Long,
)

data class NearbyTrafficSignal(
    val lat: Double,
    val lng: Double,
    val speedKmh: Double?,
    val congestionLevel: CongestionLevel?,
    val isIncidentOrControl: Boolean,
    val label: String,
)

data class PlaceCongestionForecast(
    val placeId: String,
    val placeName: String,
    val level: ForecastLevel,
    val riskScore: Int,
    val currentAvgSpeedKmh: Double?,
    val speedDropPct: Int,
    val nearbySevereCount: Int,
    val nearbyIncidentCount: Int,
    val reasons: List<String>,
    val summaryOneLine: String,
    val evaluatedAtMs: Long,
)

/**
 * 등록된 '★ 자주 가는 위치'에 대해 4가지 실측 신호를 종합해 단기(10~25분) 정체 예상 지수를 산출한다.
 * 1) 속도 하락 추세(최근 3~6회 실측 기울기·급락률)
 * 2) 인접 구간(0.8~2.5km) 정체·사고·통제·레이더 정지차량 전파(Spillback)
 * 3) 기기 내부에 누적된 해당 장소의 요일×시간대 평소 속도 대비 이상 편차
 * 4) 현재 코어(0.8km) 구간 실측 속도 등급
 */
object CongestionForecastEngine {
    private const val CORE_RADIUS_KM = 0.85
    private const val SPILLBACK_RADIUS_KM = 2.5

    fun evaluatePlace(
        place: FrequentPlace,
        signals: List<NearbyTrafficSignal>,
        recentSpeedHistory: List<SpeedObservation>,
        historicalHourBaselineKmh: Double?,
        nowMs: Long,
    ): PlaceCongestionForecast {
        val coreSignals = mutableListOf<NearbyTrafficSignal>()
        val ringSignals = mutableListOf<NearbyTrafficSignal>()

        for (sig in signals) {
            val d = FrequentRouteTracker.haversineKm(place.lat, place.lng, sig.lat, sig.lng)
            if (d <= CORE_RADIUS_KM) {
                coreSignals.add(sig)
            } else if (d <= SPILLBACK_RADIUS_KM) {
                ringSignals.add(sig)
            }
        }

        val allNearSpeeds = (coreSignals + ringSignals).mapNotNull { it.speedKmh }.filter { it > 0.0 }
        val currentAvgSpeed = if (allNearSpeeds.isNotEmpty()) allNearSpeeds.average() else null

        var score = 0
        val reasons = mutableListOf<String>()

        // 신호 1: 최근 실측 속도 하락 추세 (최대 40점)
        val validHistory = recentSpeedHistory
            .filter { (nowMs - it.timestampMs) in 0L..(35L * 60L * 1000L) && it.speedKmh > 0.0 }
            .sortedBy { it.timestampMs }
        var speedDropPct = 0
        if (currentAvgSpeed != null && validHistory.isNotEmpty()) {
            val prevPeak = validHistory.maxOf { it.speedKmh }
            if (prevPeak >= 12.0) {
                speedDropPct = (((prevPeak - currentAvgSpeed) / prevPeak) * 100.0).roundToInt().coerceAtLeast(0)
            }
            val recentTail = (validHistory.map { it.speedKmh } + currentAvgSpeed).takeLast(3)
            val consecutiveDrop = recentTail.size >= 3 && recentTail[0] > recentTail[1] && recentTail[1] > recentTail[2]

            when {
                speedDropPct >= 35 -> {
                    score += 40
                    reasons.add("속도 급락 ${prevPeak.roundToInt()}→${currentAvgSpeed.roundToInt()}km/h (-$speedDropPct%)")
                }
                speedDropPct >= 22 -> {
                    score += 28
                    reasons.add("속도 하락 추세 ${prevPeak.roundToInt()}→${currentAvgSpeed.roundToInt()}km/h (-$speedDropPct%)")
                }
                consecutiveDrop && speedDropPct >= 12 -> {
                    score += 20
                    reasons.add("2회 연속 감속 중 (현재 ${currentAvgSpeed.roundToInt()}km/h)")
                }
            }
        }

        // 신호 2: 코어 및 인접(2.5km) 정체·사고·통제 전파(Spillback, 최대 40점)
        val coreIncidents = coreSignals.count { it.isIncidentOrControl }
        val ringIncidents = ringSignals.count { it.isIncidentOrControl }
        val totalIncidents = coreIncidents + ringIncidents

        val coreSevere = coreSignals.count { (it.congestionLevel?.rank ?: 0) >= CongestionLevel.SEVERE.rank }
        val ringSevere = ringSignals.count { (it.congestionLevel?.rank ?: 0) >= CongestionLevel.SEVERE.rank }
        val ringModerate = ringSignals.count { it.congestionLevel == CongestionLevel.MODERATE }
        val totalSevere = coreSevere + ringSevere

        if (coreIncidents > 0) {
            score += 35
            reasons.add("지점 인근(0.8km) 돌발·통제 ${coreIncidents}건")
        } else if (ringIncidents > 0) {
            score += 22
            reasons.add("인접 구간(2.5km) 사고·공사 ${ringIncidents}건 유입 주의")
        }

        when {
            coreSevere >= 1 -> {
                score += 30
                reasons.add("인근 도로 심한·극심 정체 ${coreSevere}건 진행")
            }
            ringSevere >= 2 -> {
                score += 26
                reasons.add("주변 간선도로 심한 정체 ${ringSevere}건 확산 중")
            }
            ringSevere == 1 -> {
                score += 15
                reasons.add("주변 간선도로 심한 정체 1건 근접")
            }
            ringModerate >= 2 -> {
                score += 12
                reasons.add("주변 도로 서행 구간 ${ringModerate}건 증가")
            }
        }

        // 신호 3: 기기 학습된 요일×시간대 평소 속도 대비 이상 편차 (최대 20점)
        if (currentAvgSpeed != null && historicalHourBaselineKmh != null && historicalHourBaselineKmh >= 15.0) {
            val anomalyPct = (((historicalHourBaselineKmh - currentAvgSpeed) / historicalHourBaselineKmh) * 100.0).roundToInt()
            if (anomalyPct >= 28) {
                score += 20
                reasons.add("평소 동시간대(${historicalHourBaselineKmh.roundToInt()}km/h) 대비 -${anomalyPct}%")
            } else if (anomalyPct >= 18) {
                score += 12
                reasons.add("평소 동시간대 대비 -${anomalyPct}% 느림")
            }
        }

        // 신호 4: 코어 실측 속도가 이미 저속인 경우 하한 보정
        if (currentAvgSpeed != null) {
            when {
                currentAvgSpeed <= 10.0 -> score = maxOf(score, 82)
                currentAvgSpeed <= 16.0 -> score = maxOf(score, 62)
                currentAvgSpeed <= 22.0 -> score = maxOf(score, 38)
            }
        }

        val finalScore = score.coerceIn(0, 100)
        val level = when {
            finalScore >= 80 -> ForecastLevel.IMMINENT
            finalScore >= 60 -> ForecastLevel.LIKELY
            finalScore >= 35 -> ForecastLevel.WATCH
            else -> ForecastLevel.CLEAR
        }

        val summary = if (reasons.isNotEmpty()) {
            "[${place.name}] ${level.labelKo} (${finalScore}점) · ${reasons.first()}"
        } else {
            "[${place.name}] ${level.labelKo} · 반경 2.5km 특이사항 없음"
        }

        return PlaceCongestionForecast(
            placeId = place.id,
            placeName = place.name,
            level = level,
            riskScore = finalScore,
            currentAvgSpeedKmh = currentAvgSpeed,
            speedDropPct = speedDropPct,
            nearbySevereCount = totalSevere,
            nearbyIncidentCount = totalIncidents,
            reasons = reasons,
            summaryOneLine = summary,
            evaluatedAtMs = nowMs,
        )
    }

    /** 온디바이스 요일×시간대 평균 속도 지수 이동 평균(EMA) 갱신 */
    fun updateBaselineEma(previousKmh: Double?, observedKmh: Double): Double {
        if (observedKmh <= 0.0) return previousKmh ?: 0.0
        return if (previousKmh == null || previousKmh <= 0.0) {
            observedKmh
        } else {
            (previousKmh * 0.75) + (observedKmh * 0.25)
        }
    }
}
