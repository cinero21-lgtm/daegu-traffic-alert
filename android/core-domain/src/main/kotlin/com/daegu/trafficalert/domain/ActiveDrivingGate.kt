package com.daegu.trafficalert.domain

/**
 * 실시간 주행 정밀도 및 알림 과잉 차단 도메인 게이트:
 * 1) GPS 오차 > 30m 저정밀 측위 폐기
 * 2) 실제 사용자가 5분 이상 지속 이동(>= 500m) 중인 이동 구간일 때만 자동 관제 허용
 * 3) 이미 지나친 지점(거리 150m 미만 또는 직전보다 멀어지는 지점) 경고 차단
 * 4) 동일 지점 최대 2회까지만 알림 허용 (3회 이상 절대 금지)
 */
class ActiveDrivingGate(
    private val minActiveDrivingMs: Long = MIN_ACTIVE_DRIVING_MS,
    private val minMovementDistKm: Double = MIN_MOVEMENT_DIST_KM,
    private val maxStopResetMs: Long = MAX_STOP_RESET_MS,
    private val maxAccuracyMeters: Float = MAX_ACCURACY_METERS,
) {
    private var drivingStartedAtMs: Long? = null
    private var lastMovedAtMs: Long = 0L
    private var accumulatedDistKm: Double = 0.0
    private var lastLat: Double? = null
    private var lastLng: Double? = null
    private val spotMinDistKm = mutableMapOf<String, Double>()
    private val spotAlertCount = mutableMapOf<String, Pair<Int, Long>>()

    fun onLocationFix(
        lat: Double,
        lng: Double,
        speedKmh: Double,
        accuracyMeters: Float?,
        nowMs: Long,
    ): Boolean {
        // 1) GPS 정밀도 검증: 오차 30m 초과 저정밀 측위는 경로 오판 방지를 위해 폐기
        if (accuracyMeters != null && accuracyMeters > maxAccuracyMeters) {
            return false
        }

        val prevLat = lastLat
        val prevLng = lastLng
        val stepKm = if (prevLat != null && prevLng != null) {
            FrequentRouteTracker.haversineKm(prevLat, prevLng, lat, lng)
        } else {
            0.0
        }

        // 비정상 GPS 순간이동(> 1.5km) 방지
        val validStepKm = if (stepKm <= 1.5) stepKm else 0.0
        val movedNow = speedKmh >= 8.0 || validStepKm >= 0.025

        if (movedNow) {
            if (drivingStartedAtMs == null || (lastMovedAtMs > 0L && (nowMs - lastMovedAtMs) > maxStopResetMs)) {
                drivingStartedAtMs = nowMs
                accumulatedDistKm = 0.0
                spotMinDistKm.clear()
            }
            accumulatedDistKm += validStepKm
            lastMovedAtMs = nowMs
        } else if (lastMovedAtMs > 0L && (nowMs - lastMovedAtMs) > maxStopResetMs) {
            // 3분 이상 완전 정차/주차 시 5분 이동 타이머 초기화
            drivingStartedAtMs = null
            accumulatedDistKm = 0.0
            spotMinDistKm.clear()
        }

        lastLat = lat
        lastLng = lng
        return true
    }

    /**
     * 사용자가 실제로 5분 이상 지속적으로 이동 중인지 확인.
     */
    fun isConfirmedActiveDriving(nowMs: Long): Boolean {
        val start = drivingStartedAtMs ?: return false
        if (lastMovedAtMs <= 0L || (nowMs - lastMovedAtMs) > maxStopResetMs) return false
        val elapsedMs = nowMs - start
        return elapsedMs >= minActiveDrivingMs && accumulatedDistKm >= minMovementDistKm
    }

    fun activeDrivingMinutes(nowMs: Long): Int {
        val start = drivingStartedAtMs ?: return 0
        if (lastMovedAtMs <= 0L || (nowMs - lastMovedAtMs) > maxStopResetMs) return 0
        return ((nowMs - start) / 60_000L).toInt().coerceAtLeast(0)
    }

    /**
     * 해당 지점이 아직 전방에 남아 접근 중인지 판별한다.
     * 이미 150m 이내로 도달했거나, 직전 최단 거리보다 40m 이상 멀어졌다면 이미 지나친 지점으로 간주해 차단한다.
     */
    fun isApproachingSpot(spotKey: String, distanceKm: Double): Boolean {
        if (spotKey.isBlank()) return true
        if (distanceKm < MIN_AHEAD_DISTANCE_KM) return false
        val prevMin = spotMinDistKm[spotKey]
        if (prevMin != null && distanceKm > prevMin + PASSED_INCREASE_TOLERANCE_KM) {
            return false
        }
        spotMinDistKm[spotKey] = if (prevMin == null) distanceKm else minOf(prevMin, distanceKm)
        return true
    }

    /**
     * 동일 지점 알림 횟수를 최대 2회로 제한한다 (3회 이상 절대 알림 금지).
     */
    fun canAnnounceSpot(spotKey: String, nowMs: Long): Boolean {
        if (spotKey.isBlank()) return true
        val rec = spotAlertCount[spotKey] ?: return true
        if ((nowMs - rec.second) >= SPOT_COUNT_RESET_MS) {
            spotAlertCount.remove(spotKey)
            return true
        }
        return rec.first < MAX_ALERTS_PER_SPOT
    }

    fun recordSpotAnnounced(spotKey: String, nowMs: Long) {
        if (spotKey.isBlank()) return
        val rec = spotAlertCount[spotKey]
        if (rec == null || (nowMs - rec.second) >= SPOT_COUNT_RESET_MS) {
            spotAlertCount[spotKey] = 1 to nowMs
        } else {
            spotAlertCount[spotKey] = (rec.first + 1) to rec.second
        }
    }

    companion object {
        const val MIN_ACTIVE_DRIVING_MS = 5L * 60_000L
        const val MIN_MOVEMENT_DIST_KM = 0.5
        const val MAX_STOP_RESET_MS = 3L * 60_000L
        const val MAX_ACCURACY_METERS = 30f
        const val MIN_AHEAD_DISTANCE_KM = 0.15
        const val PASSED_INCREASE_TOLERANCE_KM = 0.04
        const val MAX_ALERTS_PER_SPOT = 2
        const val SPOT_COUNT_RESET_MS = 60L * 60_000L
    }
}
