package com.daegu.trafficalert.data

import android.content.Context
import com.daegu.trafficalert.domain.RoadFlowLearningEngine
import com.daegu.trafficalert.domain.RoadFlowProfile
import java.util.Calendar

/**
 * 온디바이스 도로명 × 평일/주말 × 시간대별 실측 속도 학습 저장소 (외부 전송 없음).
 */
object RoadFlowLearningStore {
    private const val PREFS_NAME = "road_flow_ema_learning"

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
        return RoadFlowProfile(ema, cnt)
    }

    fun recordObservation(context: Context, roadName: String, speedKmh: Double, isWeekday: Boolean, hourOfDay: Int) {
        if (roadName.isBlank() || speedKmh <= 1.0) return
        val prev = getProfile(context, roadName, isWeekday, hourOfDay)
        val next = RoadFlowLearningEngine.updateProfile(prev, speedKmh)
        val key = RoadFlowLearningEngine.bucketKey(roadName, isWeekday, hourOfDay)
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(key, "${"%.1f".format(next.emaSpeedKmh)},${next.sampleCount}")
            .apply()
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
