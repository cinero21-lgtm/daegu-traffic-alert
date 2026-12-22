package com.daegu.trafficalert.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.daegu.trafficalert.data.ActiveNavigationSession
import com.daegu.trafficalert.data.CachedAlertEntity
import com.daegu.trafficalert.data.LiveItsIncident
import com.daegu.trafficalert.data.LiveSourceTelemetry
import com.daegu.trafficalert.domain.AlertCertainty
import com.daegu.trafficalert.domain.CommuteRouteDecision
import com.daegu.trafficalert.domain.CongestionLevel
import com.daegu.trafficalert.domain.CorridorAlert
import com.daegu.trafficalert.domain.DaeguCctvNode
import com.daegu.trafficalert.domain.ForwardExpresswayWarning
import com.daegu.trafficalert.domain.FrequentCorridor
import com.daegu.trafficalert.domain.FrequentPlace
import com.daegu.trafficalert.domain.NotificationPolicy
import com.daegu.trafficalert.domain.PlaceCongestionForecast
import com.daegu.trafficalert.domain.RouteDashboardSnapshot
import com.daegu.trafficalert.domain.TrafficDataVerifier
import com.daegu.trafficalert.domain.WaypointLatLng
import com.daegu.trafficalert.monitor.TrafficMonitorService
import com.daegu.trafficalert.ui.components.LeafletTrafficMapView
import com.daegu.trafficalert.ui.theme.T800Colors

/**
 * 지도 중심 풀스크린 메인 화면:
 * - 커다란 네모 알림 카드/패널을 모두 제거하고 실시간 지도가 화면을 꽉 채움
 * - 실시간 검증을 통과한 도로 정체·공사 정보만 박스 없는 순수 글자 문구로 표시
 */
@Composable
fun DashboardScreen(
    snapshot: RouteDashboardSnapshot?,
    notificationDenied: Boolean,
    notificationPolicy: NotificationPolicy = NotificationPolicy(),
    drivingMode: Boolean,
    navBusy: Boolean = false,
    navError: String? = null,
    nearbyEnabled: Boolean = true,
    nearbyRadiusKm: Int = 3,
    nearbySummary: String = "내 주변 3km 도로상황 감시 대기 중",
    nearbyCount: Int = 0,
    livePinpoints: List<LiveItsIncident> = emptyList(),
    recentAlerts: List<CachedAlertEntity> = emptyList(),
    activeNav: ActiveNavigationSession? = null,
    userLatLng: WaypointLatLng? = null,
    frequentPlaces: List<FrequentPlace> = emptyList(),
    frequentCorridors: List<FrequentCorridor> = emptyList(),
    placeForecasts: Map<String, PlaceCongestionForecast> = emptyMap(),
    forwardWarning: ForwardExpresswayWarning? = null,
    corridorAlert: CorridorAlert? = null,
    commuteDecision: CommuteRouteDecision? = null,
    onSwitchCommutePreset: (String) -> Unit = {},
    cctvCatalog: List<DaeguCctvNode> = emptyList(),
    customAlertImagePath: String? = null,
    sourceTelemetry: LiveSourceTelemetry = LiveSourceTelemetry(),
    hasSavedProfile: Boolean? = null,
    onAttachAlertImage: () -> Unit = {},
    onPinCurrentLocation: (Double, Double) -> Unit = { _, _ -> },
    onRegisterPlace: (String, Double, Double) -> Unit = { _, _, _ -> },
    onConfirmFrequentPlace: (String) -> Unit = {},
    onDeleteFrequentPlace: (String) -> Unit = {},
    onDeleteFrequentCorridor: (String) -> Unit = {},
    onToggleNearby: (Boolean) -> Unit = {},
    onSelectNearbyRadius: (Int) -> Unit = {},
    onToggleNotifications: (Boolean) -> Unit = {},
    onPauseNotifications: (Int?) -> Unit = {},
    onResumeNotifications: () -> Unit = {},
    onStartImmediateDrive: (String, String) -> Unit = { _, _ -> },
    onRequestNotificationPermission: () -> Unit,
    onOpenSetup: () -> Unit,
    onOpenMap: () -> Unit,
    onOpenIncidents: () -> Unit,
    onRetrySync: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var permissionRefreshTick by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) permissionRefreshTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val hasLocPerm = remember(permissionRefreshTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    var dashFitPinsSeq by remember { mutableIntStateOf(0) }
    var dashMyLocSeq by remember { mutableIntStateOf(0) }
    var dashTheme by remember { mutableStateOf("LIGHT") }
    var dashFocused by remember { mutableStateOf<WaypointLatLng?>(null) }

    val monState by TrafficMonitorService.uiState.collectAsState()
    val isNotifPaused = !notificationPolicy.enabled || notificationPolicy.isPaused()

    // 실시간 교통 정보만 엄격 필터링 (과거 기록 recentAlerts·만료·미검증 데이터는 지도에 절대 표시하지 않음)
    val realtimePinpoints = remember(activeNav?.incidents, livePinpoints) {
        val nowMs = System.currentTimeMillis()
        val list = mutableListOf<LiveItsIncident>()
        activeNav?.incidents?.let { list.addAll(it) }
        list.addAll(livePinpoints)
        list.filter { inc ->
            inc.lat != null &&
                inc.lng != null &&
                inc.isVerifiedRealtime &&
                TrafficDataVerifier.isRealtimeTrafficRecord(inc.observedAtEpochMs, nowMs)
        }
            .distinctBy { "${it.locationText}_${it.category}" }
            .take(30)
    }

    val textShadow = remember(dashTheme) {
        Shadow(
            color = if (dashTheme == "LIGHT") Color(0xE6FFFFFF) else Color(0xF0000000),
            offset = Offset(0f, 1.5f),
            blurRadius = 6f,
        )
    }
    val primaryTextColor = if (dashTheme == "LIGHT") Color(0xFF0B1220) else Color(0xFFF8FAFC)
    val mutedTextColor = if (dashTheme == "LIGHT") Color(0xFF1E293B) else Color(0xFFCBD5E1)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(T800Colors.BgPrimary),
    ) {
        // 1. 메인 화면 전체를 꽉 채우는 실시간 교통 지도
        LeafletTrafficMapView(
            modifier = Modifier.fillMaxSize(),
            routePoints = activeNav?.routeAWaypoints ?: emptyList(),
            pinpoints = realtimePinpoints,
            userLatLng = userLatLng,
            autoFollow = false,
            viewMode = "MAP",
            fitPinsSeq = dashFitPinsSeq,
            centerMyLocationSeq = dashMyLocSeq,
            focusedLatLng = dashFocused,
            showTrafficLayer = true,
            mapTheme = dashTheme,
            nearbyEnabled = nearbyEnabled,
            nearbyRadiusKm = nearbyRadiusKm,
            hasLocationPermission = hasLocPerm,
            showBottomCenterCard = false,
            showTopFrequentPill = false,
            frequentPlaces = frequentPlaces,
            frequentCorridors = frequentCorridors,
            placeForecasts = placeForecasts,
            cctvCatalog = cctvCatalog,
            customAlertImagePath = customAlertImagePath,
            onAttachAlertImage = onAttachAlertImage,
            onPinCurrentLocation = onPinCurrentLocation,
            onRegisterPlace = onRegisterPlace,
            onDeletePlace = onDeleteFrequentPlace,
        )

        // 2. 우측 상단 최소 텍스트 컨트롤 (박스/카드 없이 글자만 배치)
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlainMapActionText(
                label = "◎ 내위치",
                color = if (dashTheme == "LIGHT") Color(0xFF047857) else Color(0xFF00E676),
                shadow = textShadow,
                onClick = {
                    dashFocused = null
                    dashMyLocSeq += 1
                },
            )
            PlainMapActionText(
                label = "핀전체",
                color = if (dashTheme == "LIGHT") Color(0xFFB45309) else T800Colors.HudAmber,
                shadow = textShadow,
                onClick = {
                    dashFocused = null
                    dashFitPinsSeq += 1
                },
            )
            PlainMapActionText(
                label = "🔊 브리핑",
                color = if (dashTheme == "LIGHT") Color(0xFF0369A1) else T800Colors.HudCyan,
                shadow = textShadow,
                onClick = { TrafficMonitorService.requestManualBriefing(context) },
            )
            PlainMapActionText(
                label = if (monState.isRunning) "■ 관제중" else "▶ 관제",
                color = if (monState.isRunning) Color(0xFFDC2626) else primaryTextColor,
                shadow = textShadow,
                onClick = {
                    if (monState.isRunning) TrafficMonitorService.stop(context)
                    else TrafficMonitorService.start(context)
                },
            )
            PlainMapActionText(
                label = if (dashTheme == "LIGHT") "🌙" else "☀️",
                color = primaryTextColor,
                shadow = textShadow,
                onClick = { dashTheme = if (dashTheme == "LIGHT") "DARK" else "LIGHT" },
            )
            PlainMapActionText(
                label = "⚙ 설정",
                color = mutedTextColor,
                shadow = textShadow,
                onClick = onOpenSetup,
            )
        }

        // 3. 박스·테두리·배경 없는 순수 글자 문구 실시간 교통 알림 (좌측 상단 단독 영역 — 하단 버튼·카드와 겹침 없음)
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .padding(top = 46.dp, start = 12.dp, end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (notificationDenied) {
                Text(
                    text = "알림 권한 꺼짐 · 여기를 눌러 알림 권한 허용",
                    style = TextStyle(
                        color = Color(0xFFDC2626),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                        shadow = textShadow,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .semantics { role = Role.Button }
                        .clickable { onRequestNotificationPermission() },
                )
            }

            if (isNotifPaused) {
                Text(
                    text = "알림 일시중지 중 · 여기를 눌러 다시 받기",
                    style = TextStyle(
                        color = if (dashTheme == "LIGHT") Color(0xFFB45309) else T800Colors.HudAmber,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        shadow = textShadow,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .semantics { role = Role.Button }
                        .clickable { onResumeNotifications() },
                )
            }

            // 실시간 전방 경보가 있을 때만 박스 없는 글자 1줄 표시
            val liveBannerHead = corridorAlert?.headline ?: forwardWarning?.headline
            if (!liveBannerHead.isNullOrBlank()) {
                val isConfirmed = corridorAlert?.certainty == AlertCertainty.CONFIRMED_INCIDENT
                Text(
                    text = if (isConfirmed) "● [실시간 돌발] $liveBannerHead" else "▲ [실시간 주의] $liveBannerHead",
                    style = TextStyle(
                        color = if (isConfirmed) Color(0xFFDC2626) else Color(0xFFD97706),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                        shadow = textShadow,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable {
                        val lat = corridorAlert?.lat ?: forwardWarning?.lat
                        val lng = corridorAlert?.lng ?: forwardWarning?.lng
                        if (lat != null && lng != null) {
                            dashFocused = WaypointLatLng(lat, lng)
                        }
                    },
                )
            }

            // 실시간 검증 통과한 정체·공사·돌발 최대 3건만 순수 문구로 표시 (박스 없음)
            if (realtimePinpoints.isNotEmpty()) {
                realtimePinpoints.take(3).forEach { ev ->
                    val isWork = ev.category.contains("공사") || ev.title.contains("공사")
                    val isForecast = ev.category.contains("예상") || ev.category.contains("급증")
                    val level = CongestionLevel.fromRaw(ev.congestionLevel)
                    val evColor = when {
                        ev.isFullControl || level == CongestionLevel.EXTREME || level == CongestionLevel.SEVERE ->
                            if (dashTheme == "LIGHT") Color(0xFFB91C1C) else Color(0xFFFF5252)
                        isForecast ->
                            if (dashTheme == "LIGHT") Color(0xFFC2410C) else Color(0xFFFF6E40)
                        isWork || level == CongestionLevel.MODERATE ->
                            if (dashTheme == "LIGHT") Color(0xFFC2410C) else Color(0xFFFFAB40)
                        else ->
                            if (dashTheme == "LIGHT") Color(0xFF92400E) else Color(0xFFFFD54F)
                    }
                    val tag = when {
                        isWork -> "실시간 공사"
                        isForecast -> "정체예상·급증"
                        ev.isFullControl || ev.category.contains("사고") || ev.category.contains("통제") -> "실시간 돌발"
                        else -> "실시간 정체"
                    }
                    val detail = buildString {
                        append("• [$tag] ")
                        append(ev.locationText.ifBlank { ev.title })
                        if (ev.severity.isNotBlank() && ev.severity != "실시간") {
                            append(" ")
                            append(ev.severity)
                        }
                        if (ev.timeRange.isNotBlank()) {
                            append(" (")
                            append(ev.timeRange)
                            append(")")
                        }
                    }
                    Text(
                        text = detail,
                        style = TextStyle(
                            color = evColor,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.ExtraBold,
                            shadow = textShadow,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { role = Role.Button }
                            .clickable {
                                if (ev.lat != null && ev.lng != null) {
                                    dashFocused = WaypointLatLng(ev.lat, ev.lng)
                                }
                            },
                    )
                }
            } else {
                Text(
                    text = "실시간 도로 정체·공사 없음 · 대구 도로 소통 원활",
                    style = TextStyle(
                        color = if (dashTheme == "LIGHT") Color(0xFF047857) else Color(0xFF00E676),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        shadow = textShadow,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PlainMapActionText(
    label: String,
    color: Color,
    shadow: Shadow,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        style = TextStyle(
            color = color,
            fontSize = 13.sp,
            fontWeight = FontWeight.ExtraBold,
            shadow = shadow,
        ),
        modifier = Modifier
            .semantics { role = Role.Button }
            .clickable { onClick() }
            .padding(vertical = 4.dp),
    )
}

@Composable
fun HudActionButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier,
        shape = RectangleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = T800Colors.BgPanel,
            contentColor = T800Colors.HudCyan,
        ),
    ) {
        Text(label, fontWeight = FontWeight.Bold)
    }
}
