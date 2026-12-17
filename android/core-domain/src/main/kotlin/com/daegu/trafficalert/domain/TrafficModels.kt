package com.daegu.trafficalert.domain

/**
 * 대구 교통 알림 3+1 등급 체계 (설계서 7장 고정 숫자 기준)
 */
enum class TrafficGrade(val rank: Int, val labelKo: String, val channelId: String) {
    NORMAL(0, "정상", "traffic_normal"),
    CAUTION(1, "주의", "traffic_caution"),
    WARNING(2, "경고", "traffic_warning"),
    DANGER(3, "위험", "traffic_danger");

    companion object {
        fun fromRaw(raw: String?): TrafficGrade =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: NORMAL
    }
}

enum class FreshnessState {
    FRESH, // 0~4분
    WARN,  // 5~9분
    STALE, // 10분 이상 또는 API 장애
}

data class CommuteProfile(
    val profileId: String,
    val label: String,
    val displayArea: String,
    val activeDays: List<Int>,
    val departureTime: String,      // HH:mm (IMMEDIATE 모드에서는 공란/현재시각)
    val targetArrivalTime: String,  // HH:mm
    val baselineDurationMin: Int,
    val alertThresholdMin: Int = 5,
    val bufferMin: Int = 5,
    val quietModeEnabled: Boolean = false,
    val holidayPause: Boolean = false,
    val routeAName: String = "주 경로(A)",
    val routeBName: String = "우회 경로(B)",
    val watchMode: String = "SCHEDULED", // SCHEDULED | IMMEDIATE
    val activeNavigation: Boolean = false,
)

data class RouteDashboardSnapshot(
    val profileId: String,
    val grade: TrafficGrade,
    val deltaMin: Int,
    val routeAEstimatedMin: Int,
    val routeBEstimatedMin: Int?,
    val recommendedRouteType: String, // PRIMARY_A | ALT_B
    val recommendedLeaveAt: String,   // HH:mm or "지금 출발"
    val summaryOneLine: String,
    val apiStatus: String,            // OK | DEGRADED | OUTAGE
    val freshnessMin: Int,
    val updatedAtLabel: String,
    val incidentTitle: String? = null,
    val incidentLocation: String? = null,
    val incidentLat: Double? = null,
    val incidentLng: Double? = null,
    val watchMode: String = "SCHEDULED",
    val activeNavigation: Boolean = false,
    /** 경로 요약(출발지 → 도착지). 오전/오후 프리셋 판별에 사용된다. */
    val displayArea: String? = null,
) {
    val freshnessState: FreshnessState
        get() = when {
            apiStatus == "OUTAGE" || freshnessMin >= 10 -> FreshnessState.STALE
            freshnessMin >= 5 -> FreshnessState.WARN
            else -> FreshnessState.FRESH
        }
}

/**
 * ISO/백엔드 시각 문자열에서 "HH:mm" 만 안전하게 추출한다.
 * 기존 `takeLast(8).take(5)` 방식은 밀리초가 포함된 UTC 문자열
 * ("2026-12-17T03:08:19.123Z") 에서 ":19.1" 같은 깨진 값을 만들어 화면에 노출했다.
 */
object IsoTimeLabel {
    private val HHMM = Regex("""(\d{2}):(\d{2})""")

    fun hhmm(raw: String?): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return "--:--"
        val m = HHMM.find(text)
        return if (m != null) "${m.groupValues[1]}:${m.groupValues[2]}" else text.takeLast(5)
    }
}

object DepartureCalculator {
    fun parseHmToMinutes(hm: String): Int {
        val parts = hm.split(":")
        if (parts.size != 2) return 0
        val h = parts[0].toIntOrNull() ?: 0
        val m = parts[1].toIntOrNull() ?: 0
        return ((h * 60 + m) % 1440 + 1440) % 1440
    }

    fun formatMinutesToHm(totalMin: Int): String {
        val norm = ((totalMin % 1440) + 1440) % 1440
        val h = (norm / 60).toString().padStart(2, '0')
        val m = (norm % 60).toString().padStart(2, '0')
        return "$h:$m"
    }

    /** 도착 희망 시각 - 현재 예상 소요 - 여유분 */
    fun computeRecommendedDeparture(
        targetArrivalHm: String,
        estimatedDurationMin: Int,
        bufferMin: Int = 5,
    ): String {
        val arrival = parseHmToMinutes(targetArrivalHm)
        return formatMinutesToHm(arrival - estimatedDurationMin - bufferMin)
    }

    fun classifyGrade(deltaMin: Int, hasFullControl: Boolean = false): TrafficGrade = when {
        hasFullControl || deltaMin >= 20 -> TrafficGrade.DANGER
        deltaMin >= 10 -> TrafficGrade.WARNING
        deltaMin >= 5 -> TrafficGrade.CAUTION
        else -> TrafficGrade.NORMAL
    }
}
