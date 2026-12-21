package com.daegu.trafficalert.domain

import kotlin.math.roundToInt

enum class VerificationTier(val labelKo: String) {
    VERIFIED_ALERT("검증 확정"), // confidence >= 75: 음성·푸시 관제 허용
    INFO_ONLY("참고(미검증)"),   // 50..74: 지도 표시만, 긴급 알림 억제
    REJECTED("오탐 폐기"),       // < 50: 지도·알림 모두 제외
}

data class RawIncidentCandidate(
    val title: String,
    val category: String,
    val locationText: String,
    val sourceName: String,
    val lat: Double?,
    val lng: Double?,
    val isFullControlRaw: Boolean,
    val startEpochMs: Long? = null,
    val endEpochMs: Long? = null,
    val updatedEpochMs: Long? = null,
)

data class VerifiedIncidentResult(
    val tier: VerificationTier,
    val confidencePct: Int,
    val isTrueFullControl: Boolean,
    val nearbyMeasuredSpeedKmh: Int?,
    val rejectOrDowngradeReason: String,
)

/**
 * Zero-Trust 공공교통 데이터 5단계 교차검증기.
 * "공공 API 원데이터를 그대로 신뢰하지 않는다"는 전제 하에
 * 1) 초단거리(80m 미만 교차로/정지선) 링크 및 이면 골목길(~길) 제거
 * 2) 동일 도로 연속 정체 길이(250m 이상) 검증
 * 3) 돌발 종료 시각 만료 · 레이더 10분 경과 · 비교통(보행자/자전거길) 제거
 * 4) 돌발 지점 반경 350m 내 WFS 실측 속도와의 이종 교차검증
 * 5) 신뢰도 점수(0~100%) 기반 3등급(VERIFIED_ALERT / INFO_ONLY / REJECTED) 분류
 */
object TrafficDataVerifier {
    const val MIN_VALID_LINK_LENGTH_M = 80.0
    const val MIN_CONTINUOUS_CONGESTED_LENGTH_M = 250.0
    const val MAX_RADAR_AGE_MS = 10L * 60_000L
    const val MAX_REALTIME_TRAFFIC_AGE_MS = 15L * 60_000L
    const val MAX_FUTURE_START_TOLERANCE_MS = 5L * 60_000L
    const val CORROBORATION_RADIUS_KM = 0.35

    /**
     * 도로 정체·소통 속도 레코드가 실시간 유효 창(기본 15분 이내, 미래 시각 제외)인지 검증한다.
     * 타임스탬프가 없거나 15분을 초과한 과거/캐시 데이터는 실시간 정보가 아니므로 제외한다.
     */
    fun isRealtimeTrafficRecord(
        observedAtEpochMs: Long?,
        nowMs: Long,
        maxAgeMs: Long = MAX_REALTIME_TRAFFIC_AGE_MS,
    ): Boolean {
        if (observedAtEpochMs == null || observedAtEpochMs <= 0L) return false
        val ageMs = nowMs - observedAtEpochMs
        if (ageMs < -MAX_FUTURE_START_TOLERANCE_MS) return false
        return ageMs <= maxAgeMs
    }

    private val nonTrafficKeywords = listOf(
        "보행자", "자전거길", "자전거도로", "보도블록", "인도공사", "횡단보도보수", "행사안내",
    )

    private val partialLaneRegex = Regex("""[1-5]\s*차로\s*(공사|작업|부분|통제)""")

    /**
     * Gate 1: WFS 링크가 신뢰 가능한 실제 주행 도로 구간인지 판별한다.
     * 실측 분석 결과 80m 미만(11~23m) 교차로 정지선 링크가 전체 오탐의 54%를 차지하므로 원천 제외한다.
     */
    fun isReliableRoadLink(
        roadName: String,
        roadRank: String,
        lanes: Int,
        maxSpeedKmh: Double,
        lengthM: Double,
    ): Boolean {
        val clean = roadName.trim()
        if (clean.isBlank()) return false
        if (lengthM > 0.0 && lengthM < MIN_VALID_LINK_LENGTH_M) return false
        if (roadRank.trim() in setOf("107", "108")) return false
        if (lanes == 1) return false
        if (maxSpeedKmh > 0.0 && maxSpeedKmh <= 45.0) return false
        // road_rank='104'로 잘못 태깅된 골목길(~길, 자전거길 등) 차단
        if (clean.endsWith("길") || clean.contains("자전거") || clean.contains("보도")) return false
        return true
    }

    /**
     * Gate 2: 동일 도로 정체 링크들의 물리적 총 길이가 실제 정체 꼬리(≥250m)인지 검증.
     */
    fun hasSufficientCongestedLength(lengthsM: List<Double>): Boolean {
        if (lengthsM.size < 2) return false
        val total = lengthsM.sumOf { if (it > 0.0) it else MIN_VALID_LINK_LENGTH_M }
        return total >= MIN_CONTINUOUS_CONGESTED_LENGTH_M
    }

    /**
     * Gate 3~5: 돌발·사고·공사·레이더 이벤트를 시각 신선도 + 비교통 필터 + 주변 WFS 실측 속도 교차검증으로 평가.
     */
    fun verifyIncident(
        candidate: RawIncidentCandidate,
        nearbyDirectedLinks: List<DirectedRoadLink>,
        nowMs: Long,
    ): VerifiedIncidentResult {
        val combinedText = "${candidate.category} ${candidate.locationText} ${candidate.title}"

        // 1) 비교통 이벤트(보행자 침입, 자전거길 공사 등) 즉시 폐기
        if (nonTrafficKeywords.any { combinedText.contains(it) }) {
            return VerifiedIncidentResult(
                tier = VerificationTier.REJECTED,
                confidencePct = 15,
                isTrueFullControl = false,
                nearbyMeasuredSpeedKmh = null,
                rejectOrDowngradeReason = "비교통/보행자·자전거길 이벤트 제외",
            )
        }

        // 2) 아직 시작되지 않은 미래 예정 공사/돌발 차단
        if (candidate.startEpochMs != null && candidate.startEpochMs > nowMs + MAX_FUTURE_START_TOLERANCE_MS) {
            return VerifiedIncidentResult(
                tier = VerificationTier.REJECTED,
                confidencePct = 10,
                isTrueFullControl = false,
                nearbyMeasuredSpeedKmh = null,
                rejectOrDowngradeReason = "아직 시작되지 않은 예정 공사/이벤트 제외",
            )
        }

        // 3) 종료 시각 만료 차단
        if (candidate.endEpochMs != null && candidate.endEpochMs > 0L && nowMs > candidate.endEpochMs) {
            return VerifiedIncidentResult(
                tier = VerificationTier.REJECTED,
                confidencePct = 10,
                isTrueFullControl = false,
                nearbyMeasuredSpeedKmh = null,
                rejectOrDowngradeReason = "종료 시각 만료된 이벤트",
            )
        }

        val isRadar = candidate.sourceName.contains("레이더")
        // 4) 레이더 자동감지 이벤트: 실시간 시각 필수 + 10분 초과 시 폐기
        if (isRadar) {
            val upd = candidate.updatedEpochMs
            if (upd == null || upd <= 0L || (nowMs - upd) > MAX_RADAR_AGE_MS || (upd - nowMs) > MAX_FUTURE_START_TOLERANCE_MS) {
                return VerifiedIncidentResult(
                    tier = VerificationTier.REJECTED,
                    confidencePct = 15,
                    isTrueFullControl = false,
                    nearbyMeasuredSpeedKmh = null,
                    rejectOrDowngradeReason = "레이더 실시간 시각 미확인 또는 10분 초과 만료",
                )
            }
        } else {
            // 5) 공식 공사/돌발 이벤트도 실시간 활성 시각 검증 필수:
            //    - 갱신 시각이 15분 이내이거나,
            //    - 현재 시각이 [startEpochMs, endEpochMs] 진행 구간 안에 포함될 때만 실시간으로 인정
            val hasFreshUpdate = candidate.updatedEpochMs != null &&
                isRealtimeTrafficRecord(candidate.updatedEpochMs, nowMs, MAX_REALTIME_TRAFFIC_AGE_MS)
            val hasActiveWindow = (candidate.startEpochMs != null && candidate.startEpochMs <= nowMs + MAX_FUTURE_START_TOLERANCE_MS &&
                (candidate.endEpochMs == null || candidate.endEpochMs >= nowMs)) ||
                (candidate.startEpochMs == null && candidate.endEpochMs != null && candidate.endEpochMs >= nowMs)
            if (!hasFreshUpdate && !hasActiveWindow) {
                return VerifiedIncidentResult(
                    tier = VerificationTier.REJECTED,
                    confidencePct = 15,
                    isTrueFullControl = false,
                    nearbyMeasuredSpeedKmh = null,
                    rejectOrDowngradeReason = "실시간 시각 미확인(비실시간 제외)",
                )
            }
        }

        // 4) 부분 차로 공사(1~4차로 공사)는 전면통제에서 분리
        val isPartialLane = partialLaneRegex.containsMatchIn(combinedText)
        val isTrueFullControl = candidate.isFullControlRaw && !isPartialLane
        val isAccident = combinedText.contains("사고") || combinedText.contains("추돌") || combinedText.contains("화재")

        // 5) 이종 교차검증: 반경 350m 내 신뢰 가능한 WFS 링크 실측 속도 확인
        val nearSpeeds = if (candidate.lat != null && candidate.lng != null) {
            nearbyDirectedLinks.filter { link ->
                link.speedKmh > 0.0 &&
                    isReliableRoadLink(link.roadName, link.roadRank, link.lanes, link.maxSpeedKmh, link.lengthM) &&
                    FrequentRouteTracker.haversineKm(candidate.lat, candidate.lng, link.midLat, link.midLng) <= CORROBORATION_RADIUS_KM
            }.map { it.speedKmh }
        } else {
            emptyList()
        }
        val nearMedianSpd = if (nearSpeeds.isNotEmpty()) CongestionTruthFilter.medianOf(nearSpeeds) else null
        val nearSpdInt = nearMedianSpd?.roundToInt()

        // 레이더 자동감지는 단독 신뢰 금지 -> 주변 실측 속도가 30km/h 미만으로 떨어졌을 때만 확정
        if (isRadar) {
            return when {
                nearMedianSpd != null && nearMedianSpd < 30.0 -> VerifiedIncidentResult(
                    tier = VerificationTier.VERIFIED_ALERT,
                    confidencePct = 82,
                    isTrueFullControl = false,
                    nearbyMeasuredSpeedKmh = nearSpdInt,
                    rejectOrDowngradeReason = "레이더+WFS 저속(${nearSpdInt}km/h) 교차확인",
                )
                nearMedianSpd != null && nearMedianSpd >= 35.0 -> VerifiedIncidentResult(
                    tier = VerificationTier.REJECTED,
                    confidencePct = 35,
                    isTrueFullControl = false,
                    nearbyMeasuredSpeedKmh = nearSpdInt,
                    rejectOrDowngradeReason = "주변 실측 원활(${nearSpdInt}km/h) · 레이더 오탐 폐기",
                )
                else -> VerifiedIncidentResult(
                    tier = VerificationTier.INFO_ONLY,
                    confidencePct = 55,
                    isTrueFullControl = false,
                    nearbyMeasuredSpeedKmh = null,
                    rejectOrDowngradeReason = "레이더 단독 감지 (속도 미교차 · 참고만)",
                )
            }
        }

        // 부분 차로 공사는 주변 실측 속도가 실제로 막힐 때(<25km/h)만 경보, 원활하면 참고 등급
        if (isPartialLane && !isAccident) {
            return when {
                nearMedianSpd != null && nearMedianSpd < 25.0 -> VerifiedIncidentResult(
                    tier = VerificationTier.VERIFIED_ALERT,
                    confidencePct = 80,
                    isTrueFullControl = false,
                    nearbyMeasuredSpeedKmh = nearSpdInt,
                    rejectOrDowngradeReason = "부분공사+WFS 정체(${nearSpdInt}km/h) 교차확인",
                )
                else -> VerifiedIncidentResult(
                    tier = VerificationTier.INFO_ONLY,
                    confidencePct = 58,
                    isTrueFullControl = false,
                    nearbyMeasuredSpeedKmh = nearSpdInt,
                    rejectOrDowngradeReason = "부분차로 공사 · 주변 소통 정상(${nearSpdInt ?: -1}km/h)",
                )
            }
        }

        // 공식 사고 / 전면통제
        if (isAccident || isTrueFullControl) {
            return when {
                nearMedianSpd != null && nearMedianSpd < 30.0 -> VerifiedIncidentResult(
                    tier = VerificationTier.VERIFIED_ALERT,
                    confidencePct = 95,
                    isTrueFullControl = isTrueFullControl,
                    nearbyMeasuredSpeedKmh = nearSpdInt,
                    rejectOrDowngradeReason = "공식돌발+WFS 저속(${nearSpdInt}km/h) 교차확정",
                )
                nearMedianSpd != null && nearMedianSpd >= 42.0 -> VerifiedIncidentResult(
                    tier = VerificationTier.INFO_ONLY,
                    confidencePct = 62,
                    isTrueFullControl = false,
                    nearbyMeasuredSpeedKmh = nearSpdInt,
                    rejectOrDowngradeReason = "공식돌발이나 주변 원활(${nearSpdInt}km/h) · 해제/갓길 추정",
                )
                else -> VerifiedIncidentResult(
                    tier = VerificationTier.VERIFIED_ALERT,
                    confidencePct = 80,
                    isTrueFullControl = isTrueFullControl,
                    nearbyMeasuredSpeedKmh = nearSpdInt,
                    rejectOrDowngradeReason = "공식 관제센터 확인 돌발",
                )
            }
        }

        // 기타 일반 공사·이벤트: 주변 속도 25km/h 미만 교차확인 시에만 경보
        return if (nearMedianSpd != null && nearMedianSpd < 25.0) {
            VerifiedIncidentResult(
                tier = VerificationTier.VERIFIED_ALERT,
                confidencePct = 76,
                isTrueFullControl = false,
                nearbyMeasuredSpeedKmh = nearSpdInt,
                rejectOrDowngradeReason = "돌발+WFS 저속(${nearSpdInt}km/h) 교차확인",
            )
        } else {
            VerifiedIncidentResult(
                tier = VerificationTier.INFO_ONLY,
                confidencePct = 55,
                isTrueFullControl = false,
                nearbyMeasuredSpeedKmh = nearSpdInt,
                rejectOrDowngradeReason = "일반 이벤트 · 주변 정체 미확인",
            )
        }
    }
}
