package com.daegu.trafficalert.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlDecisionClassifierTest {
    private fun draft(rule: String, reason: String = rule, road: String = "신천대로") = ControlDecisionDraft(
        recordedAtMs = 1L,
        roadName = road,
        forwardLinkCount = 4,
        spaceMeanSpeedKmh = 18,
        ruleTagKo = rule,
        decisionReason = reason,
    )

    @Test
    fun mapsVerifierReasonsOntoBlackboxRules() {
        assertEquals(
            ControlDecisionClassifier.SHORT_LINK_DISCARD,
            ControlDecisionClassifier.suppressionTag("호국로 11m 정지선 초단거리 링크"),
        )
        assertEquals(
            ControlDecisionClassifier.FREEFLOW_WORK_SUPPRESS,
            ControlDecisionClassifier.suppressionTag("부분차로 공사 · 주변 소통 정상(42km/h)"),
        )
        assertEquals(
            ControlDecisionClassifier.GENERIC_REJECT,
            ControlDecisionClassifier.suppressionTag("주변 실측 원활(51km/h) · 레이더 오탐 폐기"),
        )
        assertNull(ControlDecisionClassifier.suppressionTag("공식 관제센터 확인 돌발"))
    }

    @Test
    fun recordsAlertsAndReturnToNormalWithoutRepeatingSilence() {
        assertFalse(ControlDecisionClassifier.shouldRecord(null, draft("정상 감시")))
        assertTrue(ControlDecisionClassifier.shouldRecord(null, draft("정체 진입")))
        val jam = draft("정체 진입", "Rule 2: 전방 2개 링크")
        assertFalse(ControlDecisionClassifier.shouldRecord(jam, jam.copy(recordedAtMs = 2L)))
        assertTrue(ControlDecisionClassifier.shouldRecord(jam, draft("정상 감시", "전방 4링크 정상")))
        assertFalse(
            ControlDecisionClassifier.shouldRecord(
                draft("정상 감시", road = "신천대로"),
                draft("정상 감시", road = "달구벌대로"),
            )
        )
        assertFalse(
            ControlDecisionClassifier.shouldRecord(
                draft(ControlDecisionClassifier.SHORT_LINK_DISCARD),
                draft("정상 감시"),
            )
        )
    }

    @Test
    fun bookKeepsTheLatestThirtyDecisions() {
        val seed = (1..30).map { index ->
            draft("정체 진입", reason = "사건 $index", road = "도로$index").copy(recordedAtMs = index.toLong())
        }.reversed()
        val next = draft("돌발 확정", reason = "신규", road = "팔달로").copy(recordedAtMs = 99L)
        val updated = ControlDecisionLogBook.prepend(seed, next)
        assertEquals(30, updated.size)
        assertEquals("신규", updated.first().decisionReason)
        assertFalse(updated.any { it.decisionReason == "사건 1" })
    }
}
