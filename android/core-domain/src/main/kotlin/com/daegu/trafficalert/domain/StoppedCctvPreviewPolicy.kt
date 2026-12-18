package com.daegu.trafficalert.domain

/**
 * 전방 돌발(Rule 1)·정체 진입(Rule 2) 중에만, 신호대기 등 정차 시에 한해 CCTV 프리뷰를 연다.
 * 다시 주행하면 프리뷰를 닫는다. 5~10km/h 사이는 히스테리시스로 깜빡임을 막는다.
 */
object StoppedCctvPreviewPolicy {
    const val SHOW_BELOW_KMH = 5.0
    const val HIDE_AT_OR_ABOVE_KMH = 10.0

    fun isForwardAlert(rule: ControlRuleId): Boolean =
        rule == ControlRuleId.RULE_1_CONFIRMED_INCIDENT || rule == ControlRuleId.RULE_2_ACTIVE_CONGESTION

    fun nextVisible(currentlyVisible: Boolean, speedKmh: Double, rule: ControlRuleId): Boolean {
        if (!isForwardAlert(rule)) return false
        return if (currentlyVisible) {
            speedKmh < HIDE_AT_OR_ABOVE_KMH
        } else {
            speedKmh < SHOW_BELOW_KMH
        }
    }
}
