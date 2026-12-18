package com.daegu.trafficalert.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.daegu.trafficalert.domain.CctvMatcher
import com.daegu.trafficalert.domain.ControlRuleId
import com.daegu.trafficalert.domain.DaeguCctvNode
import com.daegu.trafficalert.domain.StoppedCctvPreviewPolicy
import com.daegu.trafficalert.domain.WaypointLatLng
import com.daegu.trafficalert.monitor.TrafficMonitorService

/**
 * Rule 1/2 전방 경보 중 정차(<5km/h)일 때만 전방 CCTV 미니 프리뷰를 열고,
 * 재출발(>=10km/h)하면 닫는다.
 */
@Composable
fun StoppedCctvPreviewHost(
    catalog: List<DaeguCctvNode>,
    userLatLng: WaypointLatLng?,
) {
    val monitor by TrafficMonitorService.uiState.collectAsState()
    val visible = remember { mutableStateOf(false) }
    val userClosed = remember { mutableStateOf(false) }
    val rule = ControlRuleId.fromTag(monitor.liveRuleTag)
    val speed = monitor.liveSpeedKmh.toDouble()
    val want = StoppedCctvPreviewPolicy.nextVisible(visible.value, speed, rule)
    SideEffect {
        if (speed >= StoppedCctvPreviewPolicy.HIDE_AT_OR_ABOVE_KMH) {
            userClosed.value = false
        }
        visible.value = want && !userClosed.value
    }
    val here = userLatLng
    if (!visible.value || here == null || catalog.isEmpty()) return
    val ahead = CctvMatcher.findAhead(
        lat = here.lat,
        lng = here.lng,
        bearingDeg = monitor.liveHeadingDeg?.toDouble(),
        catalog = catalog,
    ) ?: return
    DaeguCctvPlayerDialog(
        pinTitle = "정차 · 전방 ${monitor.liveCurrentRoad.ifBlank { "도로" }}",
        matchedCctvs = listOf(ahead),
        compact = true,
        onDismiss = {
            userClosed.value = true
            visible.value = false
        },
    )
}
