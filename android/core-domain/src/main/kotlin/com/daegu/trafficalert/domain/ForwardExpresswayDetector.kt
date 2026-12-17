package com.daegu.trafficalert.domain

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

data class DrivingTelemetry(
    val lat: Double,
    val lng: Double,
    val speedKmh: Double,
    val bearingDeg: Double? = null,
)

data class ForwardIncidentSignal(
    val title: String,
    val roadName: String,
    val lat: Double,
    val lng: Double,
    val isOfficialOrRadar: Boolean = true,
)

enum class ForwardWarningMode(val badgeKo: String, val cooldownMin: Int) {
    MAINLINE_AHEAD("전방 정체 조짐", 20),
    APPROACH_ENTRY("고속화도로 유입 주의", 30),
}

data class ForwardExpresswayWarning(
    val roadName: String,
    val mode: ForwardWarningMode,
    val distanceKm: Double,
    val medianSpeedKmh: Double?,
    val speedDropPct: Int,
    val baselineDeltaPct: Int?,
    val lat: Double,
    val lng: Double,
    val headline: String,
    val detailOneLine: String,
    val cooldownKey: String,
    val cooldownMin: Int,
)

/**
 * 신천대로·신천동로 등 대구 고속화도로 진입 전 / 본선 주행 중
 * 전방 정체 조짐을 보수적으로 감지하는 조기 경보 엔진.
 * (포그라운드 주행 모드 전용, 정차·반대방향·단일링크 오탐 차단)
 */
object ForwardExpresswayDetector {
    private const val MIN_ENTRY_SPEED_KMH = 15.0
    private const val MIN_MAINLINE_SPEED_KMH = 20.0
    private const val ENTRY_RADIUS_KM = 1.5
    private const val MAINLINE_MIN_DIST_KM = 1.5
    private const val MAINLINE_MAX_DIST_KM = 4.5
    private const val MAINLINE_BEARING_TOLERANCE_DEG = 45.0
    private const val ENTRY_AWAY_REJECT_DEG = 110.0

    fun bearingDeg(fromLat: Double, fromLng: Double, toLat: Double, toLng: Double): Double {
        val phi1 = Math.toRadians(fromLat)
        val phi2 = Math.toRadians(toLat)
        val dLambda = Math.toRadians(toLng - fromLng)
        val y = sin(dLambda) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLambda)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    fun angularDiffDeg(a: Double, b: Double): Double {
        val diff = abs(((a - b) % 360.0 + 540.0) % 360.0 - 180.0)
        return diff
    }

    fun evaluate(
        telemetry: DrivingTelemetry,
        verifiedRoads: List<VerifiedCongestedRoad>,
        incidents: List<ForwardIncidentSignal> = emptyList(),
        historicalBaselineByRoad: Map<String, Double> = emptyMap(),
    ): ForwardExpresswayWarning? {
        // 정차·저속 주차 상태에서는 오알림 차단
        if (telemetry.speedKmh < MIN_ENTRY_SPEED_KMH) return null

        val expressways = verifiedRoads.filter { it.isExpresswayOrHighway }
        val candidates = mutableListOf<Pair<Int, ForwardExpresswayWarning>>()

        // 1) 본선 주행 중 전방 1.5~4.5km 공식 돌발/레이더 정지차량 경보 (최우선)
        if (telemetry.speedKmh >= MIN_MAINLINE_SPEED_KMH && telemetry.bearingDeg != null) {
            for (inc in incidents) {
                if (!inc.isOfficialOrRadar) continue
                val dist = FrequentRouteTracker.haversineKm(telemetry.lat, telemetry.lng, inc.lat, inc.lng)
                if (dist < MAINLINE_MIN_DIST_KM || dist > MAINLINE_MAX_DIST_KM) continue
                val bearing = bearingDeg(telemetry.lat, telemetry.lng, inc.lat, inc.lng)
                if (angularDiffDeg(telemetry.bearingDeg, bearing) > MAINLINE_BEARING_TOLERANCE_DEG) continue

                val road = inc.roadName.ifBlank { "전방 고속화도로" }
                val distText = String.format("%.1fkm", dist)
                val dirBucket = ((telemetry.bearingDeg / 90.0).roundToInt() % 4)
                val warning = ForwardExpresswayWarning(
                    roadName = road,
                    mode = ForwardWarningMode.MAINLINE_AHEAD,
                    distanceKm = dist,
                    medianSpeedKmh = null,
                    speedDropPct = 0,
                    baselineDeltaPct = null,
                    lat = inc.lat,
                    lng = inc.lng,
                    headline = "$road 전방 $distText 돌발 유입 주의",
                    detailOneLine = "${inc.title.take(36)} · CCTV 확인 권장",
                    cooldownKey = "fwd_inc_${road}_$dirBucket",
                    cooldownMin = ForwardWarningMode.MAINLINE_AHEAD.cooldownMin,
                )
                candidates.add(100 to warning)
            }
        }

        // 2) 본선 주행 중 전방 1.5~4.5km 고속화도로 속도 급감/정체 전파
        if (telemetry.speedKmh >= MIN_MAINLINE_SPEED_KMH && telemetry.bearingDeg != null) {
            for (road in expressways) {
                val dist = FrequentRouteTracker.haversineKm(telemetry.lat, telemetry.lng, road.lat, road.lng)
                if (dist < MAINLINE_MIN_DIST_KM || dist > MAINLINE_MAX_DIST_KM) continue
                val bearing = bearingDeg(telemetry.lat, telemetry.lng, road.lat, road.lng)
                if (angularDiffDeg(telemetry.bearingDeg, bearing) > MAINLINE_BEARING_TOLERANCE_DEG) continue

                val dropPct = computeDropPct(road.previousMedianSpeedKmh, road.medianSpeedKmh)
                val speedTrigger = road.medianSpeedKmh < 30.0 || (dropPct >= 25 && road.medianSpeedKmh < 45.0)
                if (!speedTrigger) continue

                val baseDelta = computeBaselineDeltaPct(historicalBaselineByRoad[road.roadName], road.medianSpeedKmh)
                val distText = String.format("%.1fkm", dist)
                val dirBucket = ((telemetry.bearingDeg / 90.0).roundToInt() % 4)
                val detail = buildDetailLine(road.medianSpeedKmh, dropPct, baseDelta, road.congestedLinkCount)
                val warning = ForwardExpresswayWarning(
                    roadName = road.roadName,
                    mode = ForwardWarningMode.MAINLINE_AHEAD,
                    distanceKm = dist,
                    medianSpeedKmh = road.medianSpeedKmh,
                    speedDropPct = dropPct,
                    baselineDeltaPct = baseDelta,
                    lat = road.lat,
                    lng = road.lng,
                    headline = "${road.roadName} 전방 $distText 정체 조짐",
                    detailOneLine = detail,
                    cooldownKey = "fwd_main_${road.roadName}_$dirBucket",
                    cooldownMin = ForwardWarningMode.MAINLINE_AHEAD.cooldownMin,
                )
                candidates.add(80 to warning)
            }
        }

        // 3) 진입 전 반경 1.5km 이내 인접 고속화도로 유입 주의
        for (road in expressways) {
            val dist = FrequentRouteTracker.haversineKm(telemetry.lat, telemetry.lng, road.lat, road.lng)
            if (dist > ENTRY_RADIUS_KM) continue
            if (telemetry.bearingDeg != null && dist > 0.25) {
                val bearing = bearingDeg(telemetry.lat, telemetry.lng, road.lat, road.lng)
                // 명확히 반대 방향으로 멀어지는 중이면 제외
                if (angularDiffDeg(telemetry.bearingDeg, bearing) > ENTRY_AWAY_REJECT_DEG) continue
            }

            val ratioLimit = if (road.maxSpeedKmh >= 60.0) road.maxSpeedKmh * 0.55 else 35.0
            val threshold = minOf(35.0, ratioLimit)
            if (road.medianSpeedKmh >= threshold) continue

            val dropPct = computeDropPct(road.previousMedianSpeedKmh, road.medianSpeedKmh)
            val baseDelta = computeBaselineDeltaPct(historicalBaselineByRoad[road.roadName], road.medianSpeedKmh)
            val distText = String.format("%.1fkm", dist)
            val detail = buildDetailLine(road.medianSpeedKmh, dropPct, baseDelta, road.congestedLinkCount)
            val warning = ForwardExpresswayWarning(
                roadName = road.roadName,
                mode = ForwardWarningMode.APPROACH_ENTRY,
                distanceKm = dist,
                medianSpeedKmh = road.medianSpeedKmh,
                speedDropPct = dropPct,
                baselineDeltaPct = baseDelta,
                lat = road.lat,
                lng = road.lng,
                headline = "${road.roadName} ($distText) 유입 주의",
                detailOneLine = detail,
                cooldownKey = "fwd_entry_${road.roadName}",
                cooldownMin = ForwardWarningMode.APPROACH_ENTRY.cooldownMin,
            )
            candidates.add(60 to warning)
        }

        return candidates
            .sortedWith(compareByDescending<Pair<Int, ForwardExpresswayWarning>> { it.first }.thenBy { it.second.distanceKm })
            .firstOrNull()
            ?.second
    }

    private fun computeDropPct(prevSpeed: Double?, currentSpeed: Double): Int {
        if (prevSpeed == null || prevSpeed < 15.0) return 0
        return (((prevSpeed - currentSpeed) / prevSpeed) * 100.0).roundToInt().coerceAtLeast(0)
    }

    private fun computeBaselineDeltaPct(baselineKmh: Double?, currentSpeed: Double): Int? {
        if (baselineKmh == null || baselineKmh < 20.0) return null
        return (((currentSpeed - baselineKmh) / baselineKmh) * 100.0).roundToInt()
    }

    private fun buildDetailLine(
        medianSpeedKmh: Double,
        dropPct: Int,
        baselineDeltaPct: Int?,
        linkCount: Int,
    ): String {
        val parts = mutableListOf("${medianSpeedKmh.roundToInt()}km/h (${linkCount}구간)")
        if (dropPct >= 20) parts.add("직전 대비 -${dropPct}%")
        if (baselineDeltaPct != null && baselineDeltaPct <= -20) {
            parts.add("평소 대비 ${baselineDeltaPct}%")
        }
        parts.add("CCTV 확인 권장")
        return parts.joinToString(" · ")
    }
}
