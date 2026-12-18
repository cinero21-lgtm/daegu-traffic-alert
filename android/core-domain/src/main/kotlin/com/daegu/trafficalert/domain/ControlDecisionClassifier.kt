package com.daegu.trafficalert.domain

data class ControlDecisionDraft(
    val recordedAtMs: Long,
    val roadName: String,
    val forwardLinkCount: Int,
    val spaceMeanSpeedKmh: Int?,
    val ruleTagKo: String,
    val decisionReason: String,
)

/**
 * 관제 블랙박스(최근 30건)에 남길 판정 문구와 중복·정상복귀 기록 규칙.
 */
object ControlDecisionClassifier {
    const val SHORT_LINK_DISCARD = "초단거리 오탐 폐기"
    const val FREEFLOW_WORK_SUPPRESS = "주변 원활로 공사 알림 억제"
    const val GENERIC_REJECT = "오탐 폐기"

    private val alertRules = setOf("돌발 확정", "정체 진입", "정체 예상", "수동 브리핑")

    fun suppressionTag(reason: String): String? {
        val text = reason.trim()
        if (text.isEmpty()) return null
        if (text.contains("초단") || text.contains("정지선") || text.contains("80m")) return SHORT_LINK_DISCARD
        val construction = text.contains("공사") || text.contains("부분차로")
        val freeFlow = text.contains("원활") || text.contains("소통 정상") || text.contains("정체 미확인")
        if (construction && freeFlow) return FREEFLOW_WORK_SUPPRESS
        if (text.contains("오탐 폐기")) return GENERIC_REJECT
        return null
    }

    fun shouldRecord(previous: ControlDecisionDraft?, next: ControlDecisionDraft): Boolean {
        if (previous != null &&
            previous.ruleTagKo == next.ruleTagKo &&
            previous.decisionReason == next.decisionReason &&
            previous.roadName == next.roadName
        ) {
            return false
        }
        if (next.ruleTagKo == ControlRuleId.NONE.tagKo) {
            val prev = previous?.ruleTagKo ?: return false
            return prev in alertRules
        }
        return true
    }
}

object ControlDecisionLogBook {
    const val MAX_ENTRIES = 30

    fun prepend(
        existingNewestFirst: List<ControlDecisionDraft>,
        next: ControlDecisionDraft,
    ): List<ControlDecisionDraft> {
        if (!ControlDecisionClassifier.shouldRecord(existingNewestFirst.firstOrNull(), next)) {
            return existingNewestFirst
        }
        return (listOf(next) + existingNewestFirst).take(MAX_ENTRIES)
    }
}
