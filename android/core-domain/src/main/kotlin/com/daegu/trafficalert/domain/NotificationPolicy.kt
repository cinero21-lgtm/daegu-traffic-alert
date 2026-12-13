package com.daegu.trafficalert.domain

/**
 * 실시간 교통 알림 마스터 ON/OFF, 허용·거절 시간대 및 이벤트 유형 필터 정책.
 */
enum class AlertEventKind {
    CONGESTION,    // 정체·지체
    TRAFFIC_SURGE, // 교통량 급증
    CONSTRUCTION,  // 도로 공사
    ANOMALY,       // 사고·통제·이상상황
    EVENT,         // 행사·이벤트
}

data class NotificationPolicy(
    val enabled: Boolean = true,
    /** "ALWAYS" | "ALLOW_WINDOW" | "BLOCK_WINDOW" */
    val scheduleMode: String = "ALWAYS",
    val startHm: String = "07:00",
    val endHm: String = "22:00",
    val allowCongestion: Boolean = true,
    val allowSurge: Boolean = true,
    val allowConstruction: Boolean = true,
    val allowAnomaly: Boolean = true,
    val allowEvent: Boolean = true,
    /** 0L = 수신 중, Long.MAX_VALUE = 수동 재개까지 일시중지, 그 외 = 해당 epochMs까지 일시중지 */
    val pausedUntilEpochMs: Long = 0L,
) {
    fun isPaused(nowEpochMs: Long = System.currentTimeMillis()): Boolean =
        pausedUntilEpochMs == PAUSE_INDEFINITE || (pausedUntilEpochMs > 0L && nowEpochMs < pausedUntilEpochMs)

    fun summaryLabel(nowEpochMs: Long = System.currentTimeMillis()): String {
        if (!enabled) return "알림 꺼짐"
        if (pausedUntilEpochMs == PAUSE_INDEFINITE) return "일시중지(수동)"
        if (pausedUntilEpochMs > 0L && nowEpochMs < pausedUntilEpochMs) {
            val remainMin = ((pausedUntilEpochMs - nowEpochMs) / 60_000L).coerceAtLeast(1L)
            return "${remainMin}분 중지 중"
        }
        return when (scheduleMode) {
            "ALLOW_WINDOW" -> "허용 $startHm~$endHm"
            "BLOCK_WINDOW" -> "거절 $startHm~$endHm"
            else -> "항상 켜짐"
        }
    }

    companion object {
        const val PAUSE_INDEFINITE = Long.MAX_VALUE
    }
}

object NotificationPolicyEvaluator {
    fun parseMinutes(hm: String): Int? {
        val parts = hm.trim().split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h * 60 + m
    }

    /**
     * currentHm이 [startHm, endHm] 범위 안에 있는지 판정한다 (자정 넘김 예: 22:00~07:00 지원).
     */
    fun isTimeInWindow(currentHm: String, startHm: String, endHm: String): Boolean {
        val cur = parseMinutes(currentHm) ?: return true
        val start = parseMinutes(startHm) ?: return true
        val end = parseMinutes(endHm) ?: return true
        return if (start <= end) {
            cur in start..end
        } else {
            cur >= start || cur <= end
        }
    }

    fun classifyEventKind(rawCategoryOrType: String, titleOrMessage: String = ""): AlertEventKind {
        val text = "${rawCategoryOrType.uppercase()} $titleOrMessage"
        return when {
            text.contains("EVENT") || text.contains("행사") || text.contains("축제") || text.contains("집회") ->
                AlertEventKind.EVENT
            text.contains("CONSTRUCTION") || text.contains("공사") || text.contains("유지보수") || text.contains("포장") ->
                AlertEventKind.CONSTRUCTION
            text.contains("SURGE") || text.contains("급증") ->
                AlertEventKind.TRAFFIC_SURGE
            text.contains("ACCIDENT") || text.contains("CONTROL") || text.contains("WEATHER") ||
                text.contains("사고") || text.contains("통제") || text.contains("이상") || text.contains("고장") || text.contains("추돌") ->
                AlertEventKind.ANOMALY
            else -> AlertEventKind.CONGESTION
        }
    }

    fun shouldAllow(
        policy: NotificationPolicy,
        kind: AlertEventKind,
        currentHm: String,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!policy.enabled) return false
        if (policy.isPaused(nowEpochMs)) return false

        val categoryAllowed = when (kind) {
            AlertEventKind.CONGESTION -> policy.allowCongestion
            AlertEventKind.TRAFFIC_SURGE -> policy.allowSurge
            AlertEventKind.CONSTRUCTION -> policy.allowConstruction
            AlertEventKind.ANOMALY -> policy.allowAnomaly
            AlertEventKind.EVENT -> policy.allowEvent
        }
        if (!categoryAllowed) return false

        return when (policy.scheduleMode) {
            "ALLOW_WINDOW" -> isTimeInWindow(currentHm, policy.startHm, policy.endHm)
            "BLOCK_WINDOW" -> !isTimeInWindow(currentHm, policy.startHm, policy.endHm)
            else -> true
        }
    }
}
