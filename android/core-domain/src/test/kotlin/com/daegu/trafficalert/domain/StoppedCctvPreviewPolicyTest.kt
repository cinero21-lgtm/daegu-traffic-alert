package com.daegu.trafficalert.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StoppedCctvPreviewPolicyTest {
    @Test
    fun opensOnlyWhenStoppedOnRule1OrRule2() {
        assertTrue(
            StoppedCctvPreviewPolicy.nextVisible(
                currentlyVisible = false,
                speedKmh = 3.0,
                rule = ControlRuleId.RULE_2_ACTIVE_CONGESTION,
            )
        )
        assertTrue(
            StoppedCctvPreviewPolicy.nextVisible(
                currentlyVisible = false,
                speedKmh = 0.0,
                rule = ControlRuleId.RULE_1_CONFIRMED_INCIDENT,
            )
        )
        assertFalse(
            StoppedCctvPreviewPolicy.nextVisible(
                currentlyVisible = false,
                speedKmh = 0.0,
                rule = ControlRuleId.RULE_3_EXPECTED_CONGESTION,
            )
        )
        assertFalse(
            StoppedCctvPreviewPolicy.nextVisible(
                currentlyVisible = false,
                speedKmh = 18.0,
                rule = ControlRuleId.RULE_2_ACTIVE_CONGESTION,
            )
        )
    }

    @Test
    fun hysteresisKeepsPreviewUntilSpeedReachesTen() {
        assertTrue(
            StoppedCctvPreviewPolicy.nextVisible(
                currentlyVisible = true,
                speedKmh = 7.0,
                rule = ControlRuleId.RULE_2_ACTIVE_CONGESTION,
            )
        )
        assertFalse(
            StoppedCctvPreviewPolicy.nextVisible(
                currentlyVisible = true,
                speedKmh = 10.0,
                rule = ControlRuleId.RULE_2_ACTIVE_CONGESTION,
            )
        )
        assertFalse(
            StoppedCctvPreviewPolicy.nextVisible(
                currentlyVisible = true,
                speedKmh = 2.0,
                rule = ControlRuleId.NONE,
            )
        )
    }
}
