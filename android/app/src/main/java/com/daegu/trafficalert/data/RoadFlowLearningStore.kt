package com.daegu.trafficalert.data

import android.content.Context
import com.daegu.trafficalert.domain.PendingSurgePrediction
import com.daegu.trafficalert.domain.RoadFlowLearningEngine
import com.daegu.trafficalert.domain.RoadFlowProfile
import com.daegu.trafficalert.domain.SelfCalibratingTrafficAnalyzer
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap

/**
 * 온디바이스 도로명 × 평일/주말 × 시간대별 실측 속도(평균·분산·적응형 Z임계값) 학습 및
 * 예측 적중률 자가 보정(Self-Calibration) 저장소.
 */
object RoadFlowLearningStore {
    private const val PREFS_NAME = "road_flow_ema_learning"
    private val pendingPredictions = ConcurrentHashMap<String, PendingSurgePrediction>()

    fun currentSlot(): Pair<Boolean, Int> {
        val cal = Calendar.getInstance()
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        val isWeekday = dow != Calendar.SATURDAY && dow != Calendar.SUNDAY
        return isWeekday to cal.get(Calendar.HOUR_OF_DAY)
    }

    fun getProfile(context: Context, roadName: String, isWeekday: Boolean, hourOfDay: Int): RoadFlowProfile? {
        if (roadName.isBlank()) return null
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = RoadFlowLearningEngine.bucketKey(roadName, isWeekday, hourOfDay)
        val raw = sp.getString(key, null) ?: return null
        val parts = raw.split(",")
        val ema = parts.getOrNull(0)?.toDoubleOrNull() ?: return null
        val cnt = parts.getOrNull(1)?.toIntOrNull() ?: return null
        val variance = parts.getOrNull(2)?.toDoubleOrNull() ?: 25.0
        val zThresh = parts.getOrNull(3)?.toDoubleOrNull() ?: SelfCalibratingTrafficAnalyzer.DEFAULT_Z_THRESHOLD
        val hits = parts.getOrNull(4)?.toIntOrNull() ?: 0
        val falseAlarms = parts.getOrNull(5)?.toIntOrNull() ?: 0
        return RoadFlowProfile(
            emaSpeedKmh = ema,
            sampleCount = cnt,
            emaVariance = variance,
            adaptiveZThreshold = zThresh,
            verifiedHits = hits,
            falseAlarms = falseAlarms,
        )
    }

    private fun saveProfile(context: Context, key: String, p: RoadFlowProfile) {
        val encoded = "${"%.1f".format(p.emaSpeedKmh)},${p.sampleCount},${"%.1f".format(p.emaVariance)},${"%.2f".format(p.adaptiveZThreshold)},${p.verifiedHits},${p.falseAlarms}"
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(key, encoded)
            .apply()
    }

    fun recordObservation(context: Context, roadName: String, speedKmh: Double, isWeekday: Boolean, hourOfDay: Int) {
        if (roadName.isBlank() || speedKmh <= 1.0) return
        val prev = getProfile(context, roadName, isWeekday, hourOfDay)
        val next = RoadFlowLearningEngine.updateProfile(prev, speedKmh)
        saveProfile(context, RoadFlowLearningEngine.bucketKey(roadName, isWeekday, hourOfDay), next)
    }

    /**
     * '정체예상·급증' 예측 발동 시 자가 검수 대기열에 등록한다.
     */
    fun registerSurgePrediction(roadName: String, speedAtPredictionKmh: Double, nowMs: Long = System.currentTimeMillis()) {
        val clean = roadName.trim()
        if (clean.isBlank()) return
        pendingPredictions[clean] = PendingSurgePrediction(clean, nowMs, speedAtPredictionKmh)
    }

    /**
     * 5~12분 전 예측했던 도로의 현재 실측 속도와 대조해 적중/오탐을 자가 채점하고 Z-Score 임계값을 자동 보정한다.
     */
    fun auditPendingPredictions(
        context: Context,
        liveSpeedByRoad: Map<String, Double>,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        if (pendingPredictions.isEmpty()) return
        val (isWeekday, hour) = currentSlot()
        val iter = pendingPredictions.entries.iterator()
        while (iter.hasNext()) {
            val (road, pred) = iter.next()
            val elapsed = nowMs - pred.predictedAtMs
            if (elapsed > SelfCalibratingTrafficAnalyzer.VERIFY_WINDOW_MAX_MS) {
                iter.remove()
                continue
            }
            if (elapsed >= SelfCalibratingTrafficAnalyzer.VERIFY_WINDOW_MIN_MS) {
                val actualSpd = liveSpeedByRoad[road] ?: continue
                val prev = getProfile(context, road, isWeekday, hour)
                if (prev != null) {
                    val calibrated = SelfCalibratingTrafficAnalyzer.calibrateFromOutcome(prev, actualSpd, road)
                    saveProfile(context, RoadFlowLearningEngine.bucketKey(road, isWeekday, hour), calibrated)
                }
                iter.remove()
            }
        }
    }

    fun snapshotProfilesForCurrentHour(context: Context, roadNames: Collection<String>): Map<String, RoadFlowProfile> {
        val (isWeekday, hour) = currentSlot()
        val out = mutableMapOf<String, RoadFlowProfile>()
        for (road in roadNames) {
            getProfile(context, road, isWeekday, hour)?.let { out[road] = it }
        }
        return out
    }
}
