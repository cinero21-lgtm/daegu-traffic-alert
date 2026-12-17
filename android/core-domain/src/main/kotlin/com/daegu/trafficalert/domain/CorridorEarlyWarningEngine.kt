package com.daegu.trafficalert.domain

import kotlin.math.roundToInt

enum class AlertCertainty(val badgeKo: String) {
    CONFIRMED_INCIDENT("[확정 돌발]"),
    ESTIMATED_CONGESTION("[추정 정체]"),
}

enum class CorridorZone(
    val labelKo: String,
    val minKm: Double,
    val maxKm: Double,
    val weight: Double,
    val escalationRank: Int,
) {
    NEAR_5KM("전방 5km 이내", 0.4, 5.0, 1.0, 2),
    MID_10KM("전방 10km 구간", 5.0, 10.0, 0.85, 1),
    FAR_15KM("전방 15km 예비", 10.0, 15.0, 0.60, 0),
    ;

    companion object {
        fun fromDistanceKm(distKm: Double): CorridorZone? = when {
            distKm in NEAR_5KM.minKm..NEAR_5KM.maxKm -> NEAR_5KM
            distKm > MID_10KM.minKm && distKm <= MID_10KM.maxKm -> MID_10KM
            distKm > FAR_15KM.minKm && distKm <= FAR_15KM.maxKm -> FAR_15KM
            else -> null
        }
    }
}

data class CorridorAlert(
    val certainty: AlertCertainty,
    val zone: CorridorZone,
    val ewiScore: Int,
    val roadName: String,
    val distanceKm: Double,
    val aheadSpeedKmh: Double?,
    val speedDropPct: Int,
    val upstreamDiffKmh: Int,
    val dataAgeMin: Int,
    val sourceLabel: String,
    val lat: Double,
    val lng: Double,
    val headline: String,
    val detailOneLine: String,
    val ttsScript: String,
    val cooldownKey: String,
    val cooldownMin: Int,
    val escalationRank: Int,
)

data class GpsPollingPlan(
    val intervalMs: Long,
    val minDistanceM: Float,
    val modeLabel: String,
)

/**
 * 전국 고속도로 · 도심 고속화도로 전방 5km · 10km · 15km 코리더 조기 경보 엔진.
 * - EWI(0~100) = 속도하락률(최대 35) + 상하류 속도차(최대 30) + 돌발·교통량 플래그(최대 45)
 * - [확정 돌발] vs [추정 정체] 완전 분리, 데이터 지연(10분 초과) 시 자동 경보 차단
 * - 주행 속도 기반 적응형 GPS 배터리 절전 정책 포함
 */
object CorridorEarlyWarningEngine {
    const val MAX_FRESH_DATA_AGE_MIN = 10
    private const val BEARING_TOLERANCE_EXPRESSWAY_DEG = 40.0
    private const val BEARING_TOLERANCE_URBAN_DEG = 45.0

    /**
     * 주행 속도 및 정차 지속 시간에 따른 GPS 배터리 최적화 폴링 주기 산출.
     */
    fun recommendGpsPolling(speedKmh: Int?, stationaryDurationMs: Long): GpsPollingPlan {
        val spd = speedKmh ?: 0
        return when {
            spd >= 60 -> GpsPollingPlan(3_000L, 10f, "고속주행(3초)")
            spd >= 20 -> GpsPollingPlan(5_000L, 8f, "도심주행(5초)")
            spd >= 5 -> GpsPollingPlan(10_000L, 5f, "서행(10초)")
            stationaryDurationMs >= 5L * 60_000L -> GpsPollingPlan(60_000L, 30f, "정차절전(60초)")
            else -> GpsPollingPlan(15_000L, 10f, "대기(15초)")
        }
    }

    /**
     * 동일 병목 쿨다운 중에도 15km→5km 근접 승격 또는 신규 확정 돌발 시 1회 재알림 허용 여부 판정.
     */
    fun shouldNotifyWithEscalation(
        lastNotifiedMs: Long?,
        lastEscalationRank: Int?,
        alert: CorridorAlert,
        nowMs: Long,
    ): Boolean {
        if (lastNotifiedMs == null) return true
        val elapsedMs = nowMs - lastNotifiedMs
        if (elapsedMs >= alert.cooldownMin * 60_000L) return true
        // 쿨다운 이내라도 근접 승격(예: 15km->5km 또는 추정->확정 돌발)이면서 최소 3분 경과 시 1회 허용
        val prevRank = lastEscalationRank ?: -1
        return alert.escalationRank > prevRank && elapsedMs >= 3L * 60_000L
    }

    fun evaluate(
        telemetry: DrivingTelemetry,
        verifiedRoads: List<VerifiedCongestedRoad>,
        confirmedIncidents: List<ForwardIncidentSignal>,
        dataAgeMin: Int,
        sourceLabel: String = "ITS·대구ATMS",
    ): CorridorAlert? {
        // 데이터 지연 10분 초과 시 오경보 방지를 위해 경보 차단
        if (dataAgeMin > MAX_FRESH_DATA_AGE_MIN) return null
        // 정차·저속 주차 상태에서는 오알림 차단
        if (telemetry.speedKmh < 15.0) return null
        val bearing = telemetry.bearingDeg ?: return null

        val candidates = mutableListOf<Pair<Int, CorridorAlert>>()
        val ageText = if (dataAgeMin <= 1) "실시간" else "${dataAgeMin}분 전"
        val dirBucket = ((bearing / 90.0).roundToInt() % 4)

        // 1) 전방 0.4 ~ 15km [확정 돌발] 평가 (최우선)
        for (inc in confirmedIncidents) {
            if (!inc.isOfficialOrRadar) continue
            val dist = FrequentRouteTracker.haversineKm(telemetry.lat, telemetry.lng, inc.lat, inc.lng)
            val zone = CorridorZone.fromDistanceKm(dist) ?: continue
            val targetBearing = ForwardExpresswayDetector.bearingDeg(telemetry.lat, telemetry.lng, inc.lat, inc.lng)
            if (ForwardExpresswayDetector.angularDiffDeg(bearing, targetBearing) > BEARING_TOLERANCE_URBAN_DEG) continue

            val road = inc.roadName.ifBlank { "전방 고속화도로" }
            val distStr = String.format("%.1fkm", dist)
            val distVoice = if (dist < 1.0) "${(dist * 1000).roundToInt()}미터" else "${String.format("%.1f", dist)}킬로미터"
            val alert = CorridorAlert(
                certainty = AlertCertainty.CONFIRMED_INCIDENT,
                zone = zone,
                ewiScore = 100,
                roadName = road,
                distanceKm = dist,
                aheadSpeedKmh = null,
                speedDropPct = 0,
                upstreamDiffKmh = 0,
                dataAgeMin = dataAgeMin,
                sourceLabel = sourceLabel,
                lat = inc.lat,
                lng = inc.lng,
                headline = "${AlertCertainty.CONFIRMED_INCIDENT.badgeKo} $road 전방 $distStr",
                detailOneLine = "${inc.title.take(32)} · $ageText $sourceLabel 기준",
                ttsScript = "전방 $distVoice, $road 확정 돌발이 있습니다. 감속에 주의하세요.",
                cooldownKey = "corr_inc_${road}_$dirBucket",
                cooldownMin = 20,
                escalationRank = 3,
            )
            candidates.add((200 + zone.escalationRank * 10) to alert)
        }

        // 2) 전방 0.4 ~ 15km 고속도로·도심 고속화도로 [추정 정체] EWI 평가
        for (road in verifiedRoads) {
            if (!road.isExpresswayOrHighway) continue
            val isExpressway = road.roadRank == "101" ||
                CongestionGradeEvaluator.classifyRoadClass(road.roadName) == RoadClass.EXPRESSWAY

            val dist = FrequentRouteTracker.haversineKm(telemetry.lat, telemetry.lng, road.lat, road.lng)
            val zone = CorridorZone.fromDistanceKm(dist) ?: continue

            // 고속도로 본선은 30km/h 이상(진입 1.5km 이내 15km/h+), 도심 고속화도로는 20km/h 이상(진입 15km/h+)
            val minSpeedReq = when {
                dist <= 1.5 -> 15.0
                isExpressway -> 30.0
                else -> 20.0
            }
            if (telemetry.speedKmh < minSpeedReq) continue

            val targetBearing = ForwardExpresswayDetector.bearingDeg(telemetry.lat, telemetry.lng, road.lat, road.lng)
            val maxAngle = if (isExpressway) BEARING_TOLERANCE_EXPRESSWAY_DEG else BEARING_TOLERANCE_URBAN_DEG
            if (ForwardExpresswayDetector.angularDiffDeg(bearing, targetBearing) > maxAngle) continue

            // 속도 하락률 점수 (최대 35)
            val prevSpd = road.previousMedianSpeedKmh
            val dropPct = if (prevSpd != null && prevSpd >= 15.0) {
                (((prevSpd - road.medianSpeedKmh) / prevSpd) * 100.0).roundToInt().coerceAtLeast(0)
            } else {
                0
            }
            val dropScore = when {
                dropPct >= 35 -> 35
                dropPct >= 25 -> 25
                dropPct >= 15 && road.sustainedCycles >= 2 -> 15
                else -> 0
            }

            // 상하류 속도차 점수 (최대 30)
            val diffKmh = (telemetry.speedKmh - road.medianSpeedKmh).roundToInt().coerceAtLeast(0)
            val diffScore = if (isExpressway) {
                when {
                    diffKmh >= 35 && road.medianSpeedKmh < 45.0 -> 30
                    diffKmh >= 20 && road.medianSpeedKmh < 55.0 -> 18
                    else -> 0
                }
            } else {
                when {
                    diffKmh >= 20 && road.medianSpeedKmh < 30.0 -> 30
                    diffKmh >= 12 && road.medianSpeedKmh < 35.0 -> 18
                    else -> 0
                }
            }

            // 심각도 기본 가점 (2주기 지속 심한·극심 정체)
            val severityBonus = when {
                road.assessment.level == CongestionLevel.EXTREME -> 45
                road.assessment.level == CongestionLevel.SEVERE && road.sustainedCycles >= 2 -> 35
                road.assessment.level == CongestionLevel.MODERATE && road.sustainedCycles >= 2 -> 20
                else -> 0
            }

            val rawEwi = (dropScore + diffScore + severityBonus).coerceIn(0, 100)
            val ewiThreshold = if (isExpressway) 55 else 60

            // 10~15km 원거리는 극심 정체(20km/h 미만 + EWI 75+)만 예비 안내
            if (zone == CorridorZone.FAR_15KM) {
                if (road.medianSpeedKmh >= 20.0 || rawEwi < 75) continue
            } else if (rawEwi < ewiThreshold) {
                continue
            }

            val distStr = String.format("%.1fkm", dist)
            val spdInt = road.medianSpeedKmh.roundToInt()
            val stageLabel = if (rawEwi >= 75) "정체 예상" else "정체 조짐"
            val distVoice = if (dist < 1.0) "${(dist * 1000).roundToInt()}미터" else "${String.format("%.1f", dist)}킬로미터"
            val alert = CorridorAlert(
                certainty = AlertCertainty.ESTIMATED_CONGESTION,
                zone = zone,
                ewiScore = rawEwi,
                roadName = road.roadName,
                distanceKm = dist,
                aheadSpeedKmh = road.medianSpeedKmh,
                speedDropPct = dropPct,
                upstreamDiffKmh = diffKmh,
                dataAgeMin = dataAgeMin,
                sourceLabel = sourceLabel,
                lat = road.lat,
                lng = road.lng,
                headline = "${AlertCertainty.ESTIMATED_CONGESTION.badgeKo} ${road.roadName} 전방 $distStr $stageLabel",
                detailOneLine = "시속 ${spdInt}km · 지수 ${rawEwi}점 · $ageText $sourceLabel 기준",
                ttsScript = "전방 $distVoice, ${road.roadName} $stageLabel 구간입니다. 현재 시속 ${spdInt}킬로미터입니다.",
                cooldownKey = "corr_cong_${road.roadName}_$dirBucket",
                cooldownMin = if (dist <= 1.5) 30 else 20,
                escalationRank = zone.escalationRank,
            )
            val priority = (rawEwi * zone.weight).roundToInt()
            candidates.add(priority to alert)
        }

        return candidates
            .sortedWith(compareByDescending<Pair<Int, CorridorAlert>> { it.first }.thenBy { it.second.distanceKm })
            .firstOrNull()
            ?.second
    }
}
