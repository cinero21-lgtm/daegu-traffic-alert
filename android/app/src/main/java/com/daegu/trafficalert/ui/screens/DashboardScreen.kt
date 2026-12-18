package com.daegu.trafficalert.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.daegu.trafficalert.R
import com.daegu.trafficalert.data.ActiveNavigationSession
import com.daegu.trafficalert.data.CachedAlertEntity
import com.daegu.trafficalert.data.ControlDecisionLogRepository
import com.daegu.trafficalert.data.LiveItsIncident
import com.daegu.trafficalert.data.RouteLearningRepository
import com.daegu.trafficalert.data.StandaloneTrafficEngine
import com.daegu.trafficalert.data.TrafficDatabase
import com.daegu.trafficalert.data.LiveSourceTelemetry
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.daegu.trafficalert.BuildConfig
import com.daegu.trafficalert.domain.AlertCertainty
import com.daegu.trafficalert.domain.ApproachState
import com.daegu.trafficalert.domain.CctvMatcher
import com.daegu.trafficalert.domain.CommuteAbFormatter
import com.daegu.trafficalert.domain.CommuteRouteDecision
import com.daegu.trafficalert.domain.CongestionLevel
import com.daegu.trafficalert.domain.CorridorAlert
import com.daegu.trafficalert.domain.DaeguCctvNode
import com.daegu.trafficalert.domain.ForwardExpresswayWarning
import com.daegu.trafficalert.domain.FrequentCorridor
import com.daegu.trafficalert.domain.FrequentPlace
import com.daegu.trafficalert.domain.FreshnessState
import com.daegu.trafficalert.domain.IsoTimeLabel
import com.daegu.trafficalert.domain.MatchedCctv
import com.daegu.trafficalert.domain.NotificationPolicy
import com.daegu.trafficalert.domain.PlaceCongestionForecast
import com.daegu.trafficalert.domain.RouteDashboardSnapshot
import com.daegu.trafficalert.domain.TrafficGrade
import com.daegu.trafficalert.domain.VoiceSignalTone
import com.daegu.trafficalert.domain.WaypointLatLng
import com.daegu.trafficalert.fcm.DrivingTtsAnnouncer
import com.daegu.trafficalert.fcm.DrivingVoiceForegroundService
import com.daegu.trafficalert.monitor.CarBluetoothHelper
import com.daegu.trafficalert.monitor.TrafficMonitorService
import com.daegu.trafficalert.ui.components.DaeguCctvPlayerDialog
import com.daegu.trafficalert.ui.components.LeafletTrafficMapView
import com.daegu.trafficalert.ui.components.StoppedCctvPreviewHost
import kotlinx.coroutines.launch
import com.daegu.trafficalert.ui.theme.T800Colors
import com.daegu.trafficalert.ui.theme.T800HudPanel

/**
 * 3초 안에 '오늘 몇 분 일찍 나가야 하는가'를 판단하게 하는 T-800 HUD 홈 대시보드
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
    /** null = 프로필 확인 중, true = 경로 등록됨, false = 미등록 */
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
    var isMapInteracting by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(T800Colors.BgPrimary)
            .verticalScroll(rememberScrollState(), enabled = !isMapInteracting),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        var showPauseMenu by remember { mutableStateOf(false) }
        var showFrequentManager by remember { mutableStateOf(false) }
        var showBlackbox by remember { mutableStateOf(false) }
        var showLearnedRoutes by remember { mutableStateOf(false) }
        val isNotifPaused = !notificationPolicy.enabled || notificationPolicy.isPaused()
        val context = LocalContext.current
        val sheetScope = rememberCoroutineScope()
        val routeRepo = remember { RouteLearningRepository(TrafficDatabase.get(context).routeDao()) }
        val decisionLogRepo = remember { ControlDecisionLogRepository(TrafficDatabase.get(context).decisionLogDao()) }
        val learnedProfiles by routeRepo.observeAllProfiles().collectAsState(initial = emptyList())
        val decisionLogs by decisionLogRepo.observeRecent().collectAsState(initial = emptyList())
        // [높음 수정] 위치 권한 요청은 Activity 레벨에서 실행되므로 remember 로 값을 고정하면
        // 사용자가 승인한 뒤에도 "위치 권한 없음" 이 계속 표시된다. lifecycle resume 마다 다시 확인한다.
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

        val dashPinpoints = remember(activeNav?.incidents, livePinpoints, recentAlerts) {
            val list = mutableListOf<LiveItsIncident>()
            activeNav?.incidents?.let { list.addAll(it) }
            list.addAll(livePinpoints)
            recentAlerts.take(10).forEach { al ->
                if (al.incidentLat != null && al.incidentLng != null) {
                    list.add(
                        LiveItsIncident(
                            title = al.incidentTitle ?: al.messageOneLine,
                            category = al.alertType,
                            locationText = al.incidentLocation ?: al.recommendedLeaveAt,
                            lat = al.incidentLat,
                            lng = al.incidentLng,
                            isFullControl = al.grade == "DANGER",
                            sourceName = "기록",
                            timeRange = IsoTimeLabel.hhmm(al.evaluatedAt),
                            severity = "",
                        )
                    )
                }
            }
            list.filter { it.lat != null && it.lng != null }
                .distinctBy { "${it.locationText}_${it.category}" }
                .take(30)
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "T-800 HUD · B${com.daegu.trafficalert.BuildConfig.VERSION_CODE}",
                color = T800Colors.TextMuted,
                style = MaterialTheme.typography.labelMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (isNotifPaused) {
                    Text(
                        text = "▶ 알림 다시 받기",
                        color = T800Colors.BgPrimary,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .background(Color(0xFF00E676))
                            .border(1.dp, Color(0xFF00E676), RectangleShape)
                            .semantics { role = Role.Button }
                            .clickable {
                                showPauseMenu = false
                                onResumeNotifications()
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    )
                } else {
                    Text(
                        text = "⏸ 알림 일시중지",
                        color = T800Colors.BgPrimary,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .background(T800Colors.HudCyan)
                            .border(1.dp, T800Colors.HudCyan, RectangleShape)
                            .semantics { role = Role.Button }
                            .clickable { showPauseMenu = !showPauseMenu }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    )
                }
                Text(
                    text = notificationPolicy.summaryLabel(),
                    color = if (isNotifPaused) T800Colors.HudDanger else T800Colors.HudAmber,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .border(1.dp, if (isNotifPaused) T800Colors.HudDanger else T800Colors.BorderMetal, RectangleShape)
                        .semantics { role = Role.Button }
                        .clickable { onOpenSetup() }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                )
            }
        }

        // 직관적 신호등 컬러 대형 원터치 음성 관제 바 (0.4초 이어콘 · 3초 결론 화법 · 차량 블루투스 자동 시작)
        val monState by TrafficMonitorService.uiState.collectAsState()
        var savedCarBt by remember { mutableStateOf(CarBluetoothHelper.getSavedCarName(context)) }
        var showCarBtPicker by remember { mutableStateOf(false) }
        val cooldownLabel = if (monState.cooldownRemainingSec > 0) {
            val mm = monState.cooldownRemainingSec / 60
            val ss = monState.cooldownRemainingSec % 60
            "쿨다운 %02d:%02d".format(mm, ss)
        } else {
            "즉시 브리핑 가능"
        }
        val signalColor = when (monState.activeTone) {
            VoiceSignalTone.RED_DANGER -> T800Colors.HudDanger
            VoiceSignalTone.AMBER_CAUTION -> T800Colors.HudAmber
            VoiceSignalTone.GREEN_CLEAR -> Color(0xFF00E676)
        }
        val signalBg = when {
            monState.isSpeaking && monState.activeTone == VoiceSignalTone.RED_DANGER -> Color(0xFF330A0E)
            monState.isSpeaking && monState.activeTone == VoiceSignalTone.AMBER_CAUTION -> Color(0xFF2E1E06)
            monState.isSpeaking -> Color(0xFF0A2B1A)
            monState.isRunning -> Color(0xFF0A1D24)
            else -> T800Colors.BgPanel
        }
        val pulseTransition = rememberInfiniteTransition(label = "voice_wave")
        val waveAlpha by pulseTransition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(tween(420, easing = LinearEasing), RepeatMode.Reverse),
            label = "wave_alpha",
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp)
                .background(signalBg)
                .border(
                    width = if (monState.isSpeaking) 2.dp else 1.dp,
                    color = if (monState.isSpeaking || monState.isRunning) signalColor.copy(alpha = if (monState.isSpeaking) waveAlpha else 0.85f) else T800Colors.BorderMetal,
                    shape = RoundedCornerShape(10.dp),
                )
                .clickable { TrafficMonitorService.requestManualBriefing(context) }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val trafficDot = when (monState.activeTone) {
                        VoiceSignalTone.RED_DANGER -> "🔴"
                        VoiceSignalTone.AMBER_CAUTION -> "🟡"
                        VoiceSignalTone.GREEN_CLEAR -> "🟢"
                    }
                    val roadBadge = if (monState.liveCurrentRoad.isNotBlank()) {
                        "📍 ${monState.liveCurrentRoad}${monState.liveHeadingDeg?.let { " ${it}°" } ?: ""} · 전방 ${monState.liveForwardLinkCount}링크"
                    } else {
                        "노선 관제 [${monState.approachState.labelKo}]"
                    }
                    val speakingTag = if (monState.isSpeaking) " ılılı 음성 중"
                    else " · ${monState.liveRuleTag}"
                    Text(
                        text = "$trafficDot $roadBadge$speakingTag",
                        color = signalColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = monState.preemptiveCardHeadline.ifBlank {
                            monState.mockStepLabel.ifBlank {
                                monState.lastBriefingText.ifBlank { "여기를 누르면 현재 주행 도로·전방 3km를 음성 브리핑합니다" }
                            }
                        },
                        color = T800Colors.TextPrimary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subDiag = monState.liveDecisionReason.ifBlank {
                        monState.preemptiveCardDetail.ifBlank {
                            "${monState.activeVoiceLabel} · ${monState.learningProgressText}"
                        }
                    }
                    if (subDiag.isNotBlank()) {
                        Text(
                            text = "$subDiag · $cooldownLabel",
                            color = T800Colors.TextMuted,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "🗣음성",
                        color = T800Colors.HudAmber,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 44.dp, minHeight = 36.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(T800Colors.BgPrimary)
                            .border(1.dp, T800Colors.HudAmber, RoundedCornerShape(6.dp))
                            .semantics { role = Role.Button }
                            .clickable { TrafficMonitorService.cycleVoicePersona(context) }
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                    )
                    Text(
                        text = if (savedCarBt.isNotBlank()) "🚗BT" else "🚗연동",
                        color = if (savedCarBt.isNotBlank()) Color(0xFF00E676) else T800Colors.HudCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 36.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(T800Colors.BgPrimary)
                            .border(1.dp, if (savedCarBt.isNotBlank()) Color(0xFF00E676) else T800Colors.HudCyan, RoundedCornerShape(6.dp))
                            .semantics { role = Role.Button }
                            .clickable { showCarBtPicker = true }
                            .padding(horizontal = 7.dp, vertical = 6.dp),
                    )
                    Text(
                        text = if (monState.isRunning) "■ 중지" else "▶ 관제",
                        color = Color(0xFF09090B),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 36.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (monState.isRunning) T800Colors.HudDanger else Color(0xFF00E676))
                            .semantics { role = Role.Button }
                            .clickable {
                                if (monState.isRunning) {
                                    TrafficMonitorService.stop(context)
                                } else {
                                    TrafficMonitorService.start(context)
                                }
                            }
                            .padding(horizontal = 9.dp, vertical = 6.dp),
                    )
                }
            }
            if (BuildConfig.DEBUG) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (monState.mockSimulationActive) "🧪 중지" else "🧪 신천대로",
                        color = if (monState.mockSimulationActive) Color(0xFF09090B) else T800Colors.HudAmber,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (monState.mockSimulationActive) T800Colors.HudAmber else T800Colors.BgPrimary)
                            .border(1.dp, T800Colors.HudAmber, RoundedCornerShape(5.dp))
                            .semantics { role = Role.Button }
                            .clickable {
                                TrafficMonitorService.toggleMockSimulation(context, !monState.mockSimulationActive, "SINCHEON_DAERO")
                            }
                            .padding(horizontal = 7.dp, vertical = 4.dp),
                    )
                    if (!monState.mockSimulationActive) {
                        Text(
                            text = "🧪 신천동로",
                            color = T800Colors.HudCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(T800Colors.BgPrimary)
                                .border(1.dp, T800Colors.HudCyan, RoundedCornerShape(5.dp))
                                .semantics { role = Role.Button }
                                .clickable {
                                    TrafficMonitorService.toggleMockSimulation(context, true, "SINCHEON_DONGRO")
                                }
                                .padding(horizontal = 7.dp, vertical = 4.dp),
                        )
                    }
                    Text(
                        text = "🔴 강제 정체",
                        color = T800Colors.HudDanger,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(T800Colors.BgPrimary)
                            .border(1.dp, T800Colors.HudDanger, RoundedCornerShape(5.dp))
                            .semantics { role = Role.Button }
                            .clickable { TrafficMonitorService.forceCongestionMock(context) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }

        if (showCarBtPicker) {
            val paired = remember(showCarBtPicker) { CarBluetoothHelper.listPairedDeviceNames(context) }
            Dialog(onDismissRequest = { showCarBtPicker = false }) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(T800Colors.BgPanel, RoundedCornerShape(12.dp))
                        .border(1.dp, T800Colors.HudCyan, RoundedCornerShape(12.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "🚗 내 차 블루투스 자동 시작 연동",
                        color = T800Colors.HudCyan,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        text = if (savedCarBt.isNotBlank()) "현재 등록: $savedCarBt (시동 ON 자동 관제 · OFF 자동 종료)"
                        else "페어링된 차량 오디오를 선택하면 차에 탈 때 무조작으로 음성 관제가 자동 시작됩니다.",
                        color = T800Colors.TextMuted,
                        fontSize = 11.sp,
                    )
                    if (paired.isEmpty()) {
                        Text(
                            text = "페어링된 기기를 읽을 수 없습니다. 삼성 설정 → 앱 → 권한에서 '근처 기기'를 허용해 주세요.",
                            color = T800Colors.HudAmber,
                            fontSize = 11.sp,
                        )
                    } else {
                        paired.take(8).forEach { name ->
                            val selected = name.equals(savedCarBt, ignoreCase = true)
                            Text(
                                text = if (selected) "✓ $name (등록됨)" else "○ $name",
                                color = if (selected) Color(0xFF00E676) else T800Colors.TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(T800Colors.BgPrimary, RoundedCornerShape(6.dp))
                                    .clickable {
                                        CarBluetoothHelper.saveCarName(context, name)
                                        savedCarBt = name
                                        showCarBtPicker = false
                                    }
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        if (savedCarBt.isNotBlank()) {
                            Text(
                                text = "연동 해제",
                                color = T800Colors.HudDanger,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clickable {
                                        CarBluetoothHelper.saveCarName(context, "")
                                        savedCarBt = ""
                                        showCarBtPicker = false
                                    }
                                    .padding(6.dp),
                            )
                        } else {
                            Spacer(Modifier.size(1.dp))
                        }
                        Text(
                            text = "닫기",
                            color = T800Colors.TextMuted,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .clickable { showCarBtPicker = false }
                                .padding(6.dp),
                        )
                    }
                }
            }
        }

        // [3회 리서치 기반] 출퇴근·주행 A/B 실측 소요시간(공간평균속도) & P50/P85·우회 의사결정 카드
        if (commuteDecision != null) {
            val isDetourRec = commuteDecision.recommendedRoute == "DETOUR_B"
            val cardBorder = if (isDetourRec) T800Colors.HudAmber else Color(0xFF00E676)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp)
                    .background(Color(0xFF0E1621), RoundedCornerShape(9.dp))
                    .border(1.dp, cardBorder, RoundedCornerShape(9.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (isDetourRec) "🟠 ${commuteDecision.decisionBadgeKo}" else "🟢 ${commuteDecision.decisionBadgeKo}",
                        color = cardBorder,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        val nextId = if (commuteDecision.presetId == "beomeo_to_buk_am") "buk_to_beomeo_pm" else "beomeo_to_buk_am"
                        val modeChip = when (commuteDecision.presetId) {
                            "beomeo_to_buk_am" -> "오전출근⇄"
                            "buk_to_beomeo_pm" -> "오후퇴근⇄"
                            else -> when (commuteDecision.routeSource) {
                                "LEARNED" -> "학습노선⇄"
                                "STARRED" -> "등록위치⇄"
                                else -> "맞춤경로⇄"
                            }
                        }
                        Text(
                            text = modeChip,
                            color = T800Colors.HudCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(T800Colors.BgPrimary)
                                .border(1.dp, T800Colors.HudCyan, RoundedCornerShape(5.dp))
                                .clickable { onSwitchCommutePreset(nextId) }
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                        )
                        Text(
                            text = "🔊브리핑",
                            color = Color(0xFF09090B),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(cardBorder)
                                .clickable {
                                    TrafficMonitorService.speakCustomBriefing(context, commuteDecision.voiceBriefingKo)
                                }
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                        )
                    }
                }
                val sourceKo = when (commuteDecision.routeSource) {
                    "LEARNED" -> "학습노선"
                    "STARRED" -> "★등록위치"
                    "CUSTOM" -> "맞춤경로"
                    else -> "기본프리셋"
                }
                Text(
                    text = CommuteAbFormatter.comparisonLine(
                        commuteDecision.primaryA.estimatedMinutes,
                        commuteDecision.detourB.estimatedMinutes,
                        commuteDecision.divergedDetour,
                    ),
                    color = T800Colors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "$sourceKo · ${commuteDecision.titleKo}",
                    color = T800Colors.TextMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "A ${commuteDecision.primaryA.spaceMeanSpeedKmh}km/h·${commuteDecision.primaryA.matchedLinkCount}링크 | B ${commuteDecision.detourB.spaceMeanSpeedKmh}km/h·${commuteDecision.detourB.matchedLinkCount}링크",
                    color = T800Colors.TextPrimary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "P85 권장출발 ${commuteDecision.recommendedLeaveAtHm} · 지체상한 ${commuteDecision.reliability.p85Min}분 · 평소(P50) ${commuteDecision.reliability.p50Min}분",
                    color = T800Colors.TextMuted,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "블랙박스",
                        color = T800Colors.BgPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(T800Colors.HudCyan)
                            .semantics { role = Role.Button }
                            .clickable { showBlackbox = true }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                    Text(
                        text = "학습노선 ${learnedProfiles.count { it.status != "CANDIDATE" }}/${learnedProfiles.size}",
                        color = Color(0xFF09090B),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xFFFFD54F))
                            .semantics { role = Role.Button }
                            .clickable { showLearnedRoutes = true }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }
        if (showBlackbox) {
            ControlBlackboxDialog(logs = decisionLogs, onDismiss = { showBlackbox = false })
        }
        if (showLearnedRoutes) {
            LearnedRouteManagerDialog(
                profiles = learnedProfiles,
                onDismiss = { showLearnedRoutes = false },
                onRename = { id, name -> sheetScope.launch { routeRepo.renameRoute(id, name) } },
                onPin = { id ->
                    sheetScope.launch {
                        routeRepo.pinRouteNow(id)
                        StandaloneTrafficEngine.refreshCommuteRouteDecision(context)
                    }
                },
                onDelete = { id ->
                    sheetScope.launch {
                        routeRepo.deleteRoute(id)
                        StandaloneTrafficEngine.refreshCommuteRouteDecision(context)
                    }
                },
            )
        }
        StoppedCctvPreviewHost(catalog = cctvCatalog, userLatLng = userLatLng)

        // 알림 일시중지 간편 선택 바 (수동 중지 / 30분 / 1시간 / 2시간)
        if (showPauseMenu && !isNotifPaused) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(T800Colors.BgPanel)
                    .border(1.dp, T800Colors.HudAmber, RectangleShape)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "알림 중지:",
                    color = T800Colors.HudAmber,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "지금 중지" to null,
                        "30분" to 30,
                        "1시간" to 60,
                        "2시간" to 120,
                    ).forEach { (label, mins) ->
                        Text(
                            text = label,
                            color = T800Colors.TextPrimary,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .background(T800Colors.BgPrimary)
                                .border(1.dp, T800Colors.HudCyan, RectangleShape)
                                .semantics { role = Role.Button }
                                .clickable {
                                    showPauseMenu = false
                                    onPauseNotifications(mins)
                                }
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }
        val config = LocalConfiguration.current
        // [중간 수정] coerceAtLeast(640.dp) 는 화면 높이가 640dp 이하인 단말에서 지도가 화면을 넘어
        // 스크롤을 방해했다. "화면의 90%" 라는 의도는 유지하되 화면 높이를 넘지 않도록 상한을 둔다.
        val adaptiveMapHeight = (config.screenHeightDp * 0.90f).dp.coerceIn(280.dp, config.screenHeightDp.dp)

        // 대시보드 최대한도 100% 풀-블리드 실시간 교통 핀포인트 지도 (화면 높이 90% · 좌우 여백 0dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(T800Colors.BgPanel),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(adaptiveMapHeight),
            ) {
                LeafletTrafficMapView(
                    modifier = Modifier.fillMaxSize(),
                    routePoints = activeNav?.routeAWaypoints?.takeIf { it.size >= 2 }
                        ?: commuteDecision?.routeAWaypoints?.takeIf { it.size >= 2 }
                        ?: emptyList(),
                    pinpoints = dashPinpoints,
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
                    frequentPlaces = frequentPlaces,
                    frequentCorridors = frequentCorridors,
                    placeForecasts = placeForecasts,
                    cctvCatalog = cctvCatalog,
                    customAlertImagePath = customAlertImagePath,
                    onAttachAlertImage = onAttachAlertImage,
                    onPinCurrentLocation = onPinCurrentLocation,
                    onRegisterPlace = onRegisterPlace,
                    onDeletePlace = onDeleteFrequentPlace,
                    onMapTouchingChange = { isMapInteracting = it },
                )

                // 우측 상단 슬림 라운드 글래스 툴바 ([◎ 내위치] 복구 + 핵심 버튼 배치)
                val toolPill = RoundedCornerShape(10.dp)
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        text = "◎ 내위치",
                        color = T800Colors.BgPrimary,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(toolPill)
                            .background(Color(0xF200E676))
                            .clickable {
                                dashFocused = null
                                dashMyLocSeq += 1
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    )
                    Text(
                        text = "핀전체",
                        color = T800Colors.HudAmber,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(toolPill)
                            .background(Color(0xDC0A0F18))
                            .border(1.dp, Color(0xAAFFB74D), toolPill)
                            .semantics { role = Role.Button }
                            .clickable {
                                dashFocused = null
                                dashFitPinsSeq += 1
                            }
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                    )
                    Text(
                        text = if (customAlertImagePath != null) "🖼변경" else "🖼",
                        color = Color(0xFFFFD54F),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(toolPill)
                            .background(Color(0xDC0A0F18))
                            .border(1.dp, Color(0xAAFFD54F), toolPill)
                            .semantics { role = Role.Button }
                            .clickable { onAttachAlertImage() }
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                    )
                    Text(
                        text = if (dashTheme == "LIGHT") "☀️" else "🌙",
                        color = T800Colors.HudCyan,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(toolPill)
                            .background(Color(0xDC0A0F18))
                            .border(1.dp, Color(0xAA00E5FF), toolPill)
                            .semantics { role = Role.Button }
                            .clickable { dashTheme = if (dashTheme == "LIGHT") "DARK" else "LIGHT" }
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                    )
                    Text(
                        text = "⛶ 전체",
                        color = T800Colors.BgPrimary,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(toolPill)
                            .background(Color(0xF000E5FF))
                            .semantics { role = Role.Button }
                            .clickable { onOpenMap() }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    )
                }
            }

            // 전국 고속도로(5·10·15km) 및 도심 고속화도로 조기 경보 배너 ([확정 돌발] vs [추정 정체] 구분 + CCTV 원클릭)
            var dashForwardCctvTitle by remember { mutableStateOf<String?>(null) }
            var dashForwardCctvs by remember { mutableStateOf<List<MatchedCctv>>(emptyList()) }
            val dashBannerHead = corridorAlert?.headline ?: forwardWarning?.let { "[추정 정체] ${it.headline}" }
            val dashBannerDetail = corridorAlert?.detailOneLine ?: forwardWarning?.detailOneLine.orEmpty()
            val dashBannerLat = corridorAlert?.lat ?: forwardWarning?.lat
            val dashBannerLng = corridorAlert?.lng ?: forwardWarning?.lng
            val dashBannerRoad = corridorAlert?.roadName ?: forwardWarning?.roadName.orEmpty()
            val dashIsConfirmed = corridorAlert?.certainty == AlertCertainty.CONFIRMED_INCIDENT
            val dashAccent = if (dashIsConfirmed) T800Colors.HudDanger else T800Colors.HudAmber
            val dashBg = if (dashIsConfirmed) Color(0xEE24090B) else Color(0xEC1B1108)
            if (dashBannerHead != null && dashBannerLat != null && dashBannerLng != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp)
                        .background(dashBg)
                        .border(1.dp, dashAccent, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = if (dashIsConfirmed) "🚨 $dashBannerHead" else "⚠ $dashBannerHead",
                            color = dashAccent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = dashBannerDetail,
                            color = T800Colors.TextPrimary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = "📹 CCTV",
                        color = Color(0xFF09090B),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 36.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(dashAccent)
                            .semantics { role = Role.Button }
                            .clickable {
                                val near = CctvMatcher.findNearby(
                                    lat = dashBannerLat,
                                    lng = dashBannerLng,
                                    catalog = cctvCatalog,
                                    maxRadiusKm = 3.0,
                                    maxCount = 3,
                                )
                                if (near.isNotEmpty()) {
                                    dashForwardCctvTitle = "$dashBannerRoad 전방 CCTV"
                                    dashForwardCctvs = near
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
            }
            val fwdCctvTitle = dashForwardCctvTitle
            if (fwdCctvTitle != null && dashForwardCctvs.isNotEmpty()) {
                DaeguCctvPlayerDialog(
                    pinTitle = fwdCctvTitle,
                    matchedCctvs = dashForwardCctvs,
                    initialIndex = 0,
                    onDismiss = {
                        dashForwardCctvTitle = null
                        dashForwardCctvs = emptyList()
                    },
                )
            }

            // 실시간 ATMS + ITS 연결 상태 및 자주 가는 위치/경로 관리 버튼 1줄 표시
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val filterSuffix = if (sourceTelemetry.rawWfsLinkCount > 0) {
                    " · 필터 ${sourceTelemetry.rawWfsLinkCount}→검증${sourceTelemetry.verifiedWfsRoadCount}"
                } else ""
                Text(
                    text = "📡 ${sourceTelemetry.itsStatusText}$filterSuffix",
                    color = if (sourceTelemetry.itsCctvCount > 0 || sourceTelemetry.itsLinkCount > 0) Color(0xFF00E676) else T800Colors.TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                val confirmedPlacesCount = frequentPlaces.count { it.isConfirmed }
                val learningPlacesCount = frequentPlaces.size - confirmedPlacesCount
                Text(
                    text = "★ 자주길 확정$confirmedPlacesCount${if (learningPlacesCount > 0) "·학습$learningPlacesCount" else ""}",
                    color = Color(0xFF09090B),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFFFFD54F))
                        .semantics { role = Role.Button }
                        .clickable { showFrequentManager = true }
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }

            if (showFrequentManager) {
                val dlgShape = RoundedCornerShape(14.dp)
                Dialog(
                    onDismissRequest = { showFrequentManager = false },
                    properties = DialogProperties(usePlatformDefaultWidth = false),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp)
                            .clip(dlgShape)
                            .background(Color(0xFA090D16))
                            .border(1.5.dp, Color(0xFFFFD54F), dlgShape)
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "★ 내 자주 가는 위치 · 경로 학습 현황",
                                color = Color(0xFFFFD54F),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.ExtraBold,
                            )
                            Text(
                                text = "✕ 닫기",
                                color = Color.White,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xFF1E293B))
                                    .clickable { showFrequentManager = false }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                        Text(
                            text = "확정 기준: 다른 날짜 2일 이상 방문(또는 수동 ★위치등록) 시 자동 확정 · 18km/h 이상 단순 통과 제외 · 기기 내부만 저장",
                            color = T800Colors.TextMuted,
                            fontSize = 10.sp,
                        )
                        Text(
                            text = "자주 가는 위치 (${frequentPlaces.size})",
                            color = T800Colors.HudCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        frequentPlaces.take(6).forEach { fp ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF0E1522))
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${if (fp.isConfirmed) "★ [확정]" else "○ [학습중]"} ${fp.name}",
                                        color = if (fp.isConfirmed) Color(0xFFFFD54F) else Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        text = "${fp.distinctVisitDays}일 방문 · ${fp.visitCount}회 · 체류 ${fp.dwellMinutes}분",
                                        color = T800Colors.TextMuted,
                                        fontSize = 10.sp,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (!fp.isConfirmed) {
                                        Text(
                                            text = "확정",
                                            color = T800Colors.BgPrimary,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(Color(0xFF00E676))
                                                .clickable { onConfirmFrequentPlace(fp.id) }
                                                .padding(horizontal = 6.dp, vertical = 3.dp),
                                        )
                                    }
                                    Text(
                                        text = "삭제",
                                        color = Color(0xFFFF5252),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .border(1.dp, Color(0xFFFF5252), RoundedCornerShape(6.dp))
                                            .clickable { onDeleteFrequentPlace(fp.id) }
                                            .padding(horizontal = 6.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }
                        if (frequentCorridors.isNotEmpty()) {
                            Text(
                                text = "자주 다니는 경로 (${frequentCorridors.size})",
                                color = T800Colors.HudCyan,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            frequentCorridors.take(4).forEach { fc ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xFF0E1522))
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${if (fc.isConfirmed) "★ [확정]" else "○ [후보]"} ${fc.label}",
                                            color = if (fc.isConfirmed) Color(0xFFFFD54F) else Color.White,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Text(
                                            text = "반복 ${fc.tripCount}회 · 주요 시간대 ${fc.typicalHour}시",
                                            color = T800Colors.TextMuted,
                                            fontSize = 10.sp,
                                        )
                                    }
                                    Text(
                                        text = "삭제",
                                        color = Color(0xFFFF5252),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .border(1.dp, Color(0xFFFF5252), RoundedCornerShape(6.dp))
                                            .clickable { onDeleteFrequentCorridor(fc.id) }
                                            .padding(horizontal = 6.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 5단계 정체등급 초간결 1줄 범례 (글자 안내 최소화)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // [접근성] 보조 글자 10sp -> 12sp. 좁은 화면에서 넘치지 않도록 가로 스크롤로 전환한다.
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "■극심",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier
                            .background(Color(0xFF09090B))
                            .border(1.dp, Color(0xFFFF1744), RectangleShape)
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                    Text("●심함", color = Color(0xFFFF1744), fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                    Text("●정체", color = Color(0xFFF97316), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("●경미", color = Color(0xFFEAB308), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("⚪CCTV없음", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("★자주길", color = Color(0xFFFFD54F), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }

            // 핵심 1줄만 요약 표시 (탭 시 해당 핀으로 이동)
            val topEvent = dashPinpoints.firstOrNull()
            if (topEvent != null) {
                val topColor = when (CongestionLevel.fromRaw(topEvent.congestionLevel)) {
                    CongestionLevel.EXTREME -> Color(0xFFFF5252)
                    CongestionLevel.SEVERE -> Color(0xFFFF1744)
                    CongestionLevel.MODERATE -> Color(0xFFF97316)
                    CongestionLevel.LIGHT -> Color(0xFFEAB308)
                    else -> if (topEvent.isFullControl) Color(0xFFFF1744) else T800Colors.HudAmber
                }
                Text(
                    text = "${if (topEvent.frequentRouteTag.isNotBlank()) "★ " else "▶ "}[${topEvent.category}] ${topEvent.locationText} ${topEvent.severity}",
                    color = topColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .background(Color(0xFF0E141D))
                        .semantics { role = Role.Button }
                        .clickable {
                            if (topEvent.lat != null && topEvent.lng != null) {
                                dashFocused = WaypointLatLng(topEvent.lat, topEvent.lng)
                            }
                        }
                        .padding(horizontal = 7.dp, vertical = 4.dp),
                )
            }
        }

        // 1줄 컴팩트 주변 감시 상태 (탭 시 전체 지도 이동)
        Text(
            text = if (nearbyEnabled) nearbySummary else "내 주변 ${nearbyRadiusKm}km 감시 꺼짐",
            color = if (nearbyCount > 0 && nearbyEnabled) T800Colors.HudAmber else T800Colors.HudCyan,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .semantics { role = Role.Button }
                .clickable { onOpenMap() }
                .padding(horizontal = 2.dp),
        )

        QuickNavMiniBar(
            busy = navBusy,
            errorMsg = navError,
            onStartImmediateDrive = onStartImmediateDrive,
            onOpenScheduleSetup = onOpenSetup,
        )

        if (notificationDenied) {
            T800HudPanel(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics { role = Role.Button }
                    .clickable { onRequestNotificationPermission() },
                accentColor = T800Colors.HudDanger,
            ) {
                Text(
                    text = "[알림 꺼짐] 출발 전 경보 수신 불가 — 탭하여 알림 권한 허용",
                    color = T800Colors.HudDanger,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        if (snapshot == null) {
            // [높음 수정] "경로 미설정" 과 "데이터 로딩 중" 을 구분한다.
            // 경로가 등록돼 있는데 아직 스냅샷이 없으면 "설정 필요" 안내가 잘못 표시된다.
            if (hasSavedProfile == null) {
                LoadingRouteState()
            } else if (hasSavedProfile) {
                LoadingRouteState(message = "경로 교통 데이터를 불러오는 중입니다…")
            } else {
                EmptyRouteState(onOpenSetup = onOpenSetup)
            }
            return@Column
        }

        val accent = T800Colors.colorForGrade(snapshot.grade)
        val gradeSymbol = when (snapshot.grade) {
            TrafficGrade.NORMAL -> "[OK]"
            TrafficGrade.CAUTION -> "[!]"
            TrafficGrade.WARNING -> "[!!]"
            TrafficGrade.DANGER -> "[X]"
        }

        // 상단 PC 버전과 동일한 T-800 붉은 눈 레이저 빔 광학 뷰포트 + 3초 판단 숫자
        T800HudPanel(
            modifier = Modifier.fillMaxWidth(),
            accentColor = accent,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                T800LaserOpticViewport(
                    drawableRes = when {
                        snapshot.apiStatus == "OUTAGE" -> R.drawable.state_error_pistons
                        snapshot.grade == TrafficGrade.DANGER || snapshot.grade == TrafficGrade.WARNING -> R.drawable.card_danger_eye
                        else -> R.drawable.bg_dashboard_t800
                    },
                    statusTag = when {
                        snapshot.apiStatus == "OUTAGE" -> "OPTIC // OFFLINE"
                        snapshot.grade == TrafficGrade.DANGER || snapshot.grade == TrafficGrade.WARNING -> "TARGET LOCK // ALERT"
                        else -> "CPU 6502 // OPTIC SCAN 085"
                    },
                    accent = accent,
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "$gradeSymbol ${snapshot.grade.labelKo} · DAEGU COMMUTE",
                            color = accent,
                            style = MaterialTheme.typography.labelMedium,
                        )
                        FreshnessChip(snapshot)
                    }

                    Text(
                        text = if (snapshot.deltaMin > 0) "${snapshot.deltaMin}분 일찍 출발" else "정시 출발",
                        color = accent,
                        fontSize = if (drivingMode) 52.sp else 40.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )

                    Text(
                        text = "출발 권장 ${snapshot.recommendedLeaveAt}  |  예상 ${snapshot.routeAEstimatedMin}분",
                        style = MaterialTheme.typography.headlineMedium,
                        fontSize = if (drivingMode) 22.sp else 18.sp,
                    )

                    Text(
                        text = snapshot.summaryOneLine,
                        style = MaterialTheme.typography.bodyLarge,
                        color = T800Colors.TextPrimary,
                    )
                }
            }
        }

        if (snapshot.apiStatus == "OUTAGE" || snapshot.freshnessState == FreshnessState.STALE) {
            T800HudPanel(
                modifier = Modifier.fillMaxWidth(),
                accentColor = T800Colors.HudDanger,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "데이터 수집 지연 (${snapshot.updatedAtLabel} 마지막 정상)",
                        color = T800Colors.HudDanger,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Button(
                        onClick = onRetrySync,
                        shape = RectangleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = T800Colors.HudDanger),
                    ) {
                        Text("재시도", color = T800Colors.TextPrimary)
                    }
                }
            }
        }

        // 경로 A vs B 비교 패널 (운전 중 단순화 시에도 핵심 수치 유지)
        T800HudPanel(modifier = Modifier.fillMaxWidth(), accentColor = T800Colors.HudCyan) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("경로 A / B 비교", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    RouteCompareCell(
                        title = "주 경로(A)",
                        minutes = snapshot.routeAEstimatedMin,
                        recommended = snapshot.recommendedRouteType == "PRIMARY_A",
                    )
                    RouteCompareCell(
                        title = "우회(B)",
                        minutes = snapshot.routeBEstimatedMin,
                        recommended = snapshot.recommendedRouteType == "ALT_B",
                    )
                }
            }
        }

        if (!drivingMode) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HudActionButton("실시간 지도", Modifier.weight(1f), onOpenMap)
                HudActionButton("돌발 목록", Modifier.weight(1f), onOpenIncidents)
                HudActionButton("예약 출발", Modifier.weight(1f), onOpenSetup)
            }
        } else {
            HudActionButton("실시간 주행 지도 열기", Modifier.fillMaxWidth(), onOpenMap)
        }
    }
}

@Composable
private fun QuickNavMiniBar(
    busy: Boolean,
    errorMsg: String?,
    onStartImmediateDrive: (String, String) -> Unit,
    onOpenScheduleSetup: () -> Unit,
) {
    var originText by remember { mutableStateOf("내 위치") }
    var destText by remember { mutableStateOf("") }
    val allPlaces = listOf(
        "범어동", "북구청", "엑스코", "동대구역", "침산동", "경북대",
        "칠곡", "성서공단", "반월당", "수성못", "혁신도시", "서대구역", "앞산", "수성구청",
    )
    val filteredChips = remember(destText) {
        val q = destText.trim()
        if (q.isEmpty()) listOf("북구청", "엑스코", "동대구역", "칠곡", "성서공단")
        else allPlaces.filter { it.contains(q, ignoreCase = true) }.take(5).ifEmpty { listOf("북구청", "엑스코", "동대구역", "칠곡", "성서공단") }
    }

    T800HudPanel(modifier = Modifier.fillMaxWidth(), accentColor = T800Colors.HudDanger) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "CYBERDYNE T-800 // 빠른 경로 입력",
                    color = T800Colors.HudDanger,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "알림·시간 설정 ▶",
                    color = T800Colors.HudAmber,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics { role = Role.Button }
                        .clickable { onOpenScheduleSetup() },
                )
            }

            // 원탭 주 이용 출퇴근 경로
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "오전: 범어동 → 북구",
                    color = T800Colors.HudCyan,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .background(T800Colors.BgPrimary)
                        .border(1.dp, T800Colors.HudCyan, RectangleShape)
                        .semantics { role = Role.Button }
                        .clickable {
                            originText = "범어동"
                            destText = "북구"
                            if (!busy) onStartImmediateDrive("범어동", "북구")
                        }
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                )
                Text(
                    text = "오후: 북구 → 범어동",
                    color = T800Colors.HudAmber,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .background(T800Colors.BgPrimary)
                        .border(1.dp, T800Colors.HudAmber, RectangleShape)
                        .semantics { role = Role.Button }
                        .clickable {
                            originText = "북구"
                            destText = "범어동"
                            if (!busy) onStartImmediateDrive("북구", "범어동")
                        }
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = originText,
                    onValueChange = { originText = it },
                    label = { Text("출발지") },
                    singleLine = true,
                    modifier = Modifier.weight(0.40f),
                )
                Text(
                    text = "⇄",
                    color = T800Colors.HudCyan,
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .border(1.dp, T800Colors.BorderMetal, RectangleShape)
                        .semantics { role = Role.Button }
                        .clickable {
                            val tmp = originText
                            originText = destText.ifBlank { "범어동" }
                            destText = if (tmp == "내 위치") "북구" else tmp
                        }
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                )
                OutlinedTextField(
                    value = destText,
                    onValueChange = { destText = it },
                    label = { Text("목적지 타이핑") },
                    singleLine = true,
                    modifier = Modifier.weight(0.50f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "📍현위치",
                    color = T800Colors.TextPrimary,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .border(1.dp, T800Colors.BorderMetal, RectangleShape)
                        .semantics { role = Role.Button }
                        .clickable { originText = "내 위치" }
                        .padding(horizontal = 7.dp, vertical = 6.dp),
                )
                filteredChips.take(4).forEach { chip ->
                    Text(
                        text = chip,
                        color = if (destText == chip) T800Colors.BgPrimary else T800Colors.HudCyan,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .background(if (destText == chip) T800Colors.HudCyan else T800Colors.BgPrimary)
                            .border(1.dp, T800Colors.BorderMetal, RectangleShape)
                            .semantics { role = Role.Button }
                            .clickable {
                                destText = chip
                                if (!busy) onStartImmediateDrive(originText.ifBlank { "내 위치" }, chip)
                            }
                            .padding(horizontal = 7.dp, vertical = 6.dp),
                    )
                }
            }

            Button(
                onClick = {
                    val target = destText.ifBlank { "북구" }
                    onStartImmediateDrive(originText.ifBlank { "내 위치" }, target)
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                shape = RectangleShape,
                colors = ButtonDefaults.buttonColors(containerColor = T800Colors.HudCyan),
            ) {
                Text(
                    text = if (busy) "최단 경로 & 지도 여는 중..." else "바로 운행 시작 (실시간 지도 + 내 위치 + 알림)",
                    color = T800Colors.BgPrimary,
                    fontWeight = FontWeight.Bold,
                )
            }

            if (!errorMsg.isNullOrBlank()) {
                Text(
                    text = "연결 안내: $errorMsg",
                    color = T800Colors.HudAmber,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

@Composable
private fun FreshnessChip(snapshot: RouteDashboardSnapshot) {
    val color = when (snapshot.freshnessState) {
        FreshnessState.FRESH -> T800Colors.HudCyan
        FreshnessState.WARN -> T800Colors.HudAmber
        FreshnessState.STALE -> T800Colors.HudDanger
    }
    Text(
        text = "${snapshot.freshnessMin}분 전 갱신 (${snapshot.updatedAtLabel})",
        color = color,
        style = MaterialTheme.typography.labelMedium,
    )
}

@Composable
private fun RouteCompareCell(title: String, minutes: Int?, recommended: Boolean) {
    val border = if (recommended) T800Colors.HudCyan else T800Colors.BorderMetal
    Column(
        modifier = Modifier
            .border(1.dp, border, RectangleShape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = if (recommended) "$title [추천]" else title,
            color = if (recommended) T800Colors.HudCyan else T800Colors.TextMuted,
            style = MaterialTheme.typography.labelMedium,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (minutes != null) "${minutes}분" else "미등록",
            style = MaterialTheme.typography.headlineMedium,
        )
    }
}

@Composable
private fun LoadingRouteState(message: String = "대구 교통 데이터를 불러오는 중…") {
    T800HudPanel(modifier = Modifier.fillMaxWidth(), accentColor = T800Colors.HudCyan) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(
                modifier = Modifier.size(32.dp),
                color = T800Colors.HudCyan,
                strokeWidth = 3.dp,
            )
            Text(message, style = MaterialTheme.typography.bodyLarge, color = T800Colors.TextPrimary)
        }
    }
}

@Composable
private fun EmptyRouteState(onOpenSetup: () -> Unit) {
    T800HudPanel(modifier = Modifier.fillMaxWidth(), accentColor = T800Colors.HudCyan) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            T800LaserOpticViewport(
                drawableRes = R.drawable.bg_dashboard_t800,
                statusTag = "CYBERDYNE MODEL 101 // STANDBY",
                accent = T800Colors.HudDanger,
            )
            Text("주 이용 경로(범어동 ⇄ 북구)를 설정하세요", style = MaterialTheme.typography.headlineMedium)
            Text(
                "상세 집/회사 주소 입력 없이 오전 범어동→북구, 오후 북구→범어동 경로를 1-탭으로 등록합니다.",
                style = MaterialTheme.typography.bodyLarge,
                color = T800Colors.TextMuted,
            )
            Button(
                onClick = onOpenSetup,
                shape = RectangleShape,
                colors = ButtonDefaults.buttonColors(containerColor = T800Colors.HudCyan),
            ) {
                Text("출퇴근 경로 설정 시작", color = T800Colors.BgPrimary, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun T800LaserOpticViewport(
    drawableRes: Int,
    statusTag: String,
    accent: Color,
) {
    val infinite = rememberInfiniteTransition(label = "t800Laser")
    val pulse by infinite.animateFloat(
        initialValue = 0.55f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(950, easing = LinearEasing), RepeatMode.Reverse),
        label = "irisPulse",
    )
    val scanY by infinite.animateFloat(
        initialValue = 0.08f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Reverse),
        label = "scanSweep",
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1080f / 607f)
            .background(Color(0xFF06090E))
            .border(1.dp, T800Colors.HudDanger.copy(alpha = 0.7f), RectangleShape),
    ) {
        Image(
            painter = painterResource(id = drawableRes),
            contentDescription = "T-800 광학 스캐너",
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize(),
        )
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            // 각 1080x607 드로어블에서 픽셀 실측한 정확한 T-800 붉은 눈동자 중심 좌표
            val eyeCenters = when (drawableRes) {
                R.drawable.bg_dashboard_t800 -> listOf(
                    Offset(w * 0.6246f, h * 0.3971f),
                    Offset(w * 0.7353f, h * 0.3578f),
                )
                R.drawable.card_normal_hud -> listOf(
                    Offset(w * 0.6515f, h * 0.4020f),
                    Offset(w * 0.6992f, h * 0.4005f),
                )
                R.drawable.card_danger_eye -> listOf(
                    Offset(w * 0.7636f, h * 0.5035f),
                )
                else -> emptyList()
            }
            val isCloseUp = drawableRes == R.drawable.card_danger_eye
            val irisRadius = if (isCloseUp) w * 0.085f else w * 0.042f
            val coreRadius = if (isCloseUp) w * 0.020f else w * 0.010f

            eyeCenters.forEach { eye ->
                // 눈동자 중심에서 좌측 전방 시선 방향으로 발사되는 붉은 광학 레이저 빔
                val beamPath = Path().apply {
                    moveTo(eye.x, eye.y)
                    lineTo(eye.x - w * 0.48f, eye.y + h * (0.14f + 0.10f * pulse))
                    lineTo(eye.x - w * 0.44f, eye.y + h * (0.30f + 0.08f * pulse))
                    close()
                }
                drawPath(
                    path = beamPath,
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFFE10600).copy(alpha = 0.56f * pulse),
                            Color(0xFFFF1E1E).copy(alpha = 0.18f * pulse),
                            Color.Transparent,
                        ),
                        center = eye,
                        radius = w * 0.52f,
                    ),
                )
                // 눈 홍채 강렬한 적색 발광 코어
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFFFFB3AD).copy(alpha = 0.98f * pulse),
                            Color(0xFFFF1E1E).copy(alpha = 0.85f * pulse),
                            Color.Transparent,
                        ),
                        center = eye,
                        radius = irisRadius,
                    ),
                    radius = irisRadius,
                    center = eye,
                )
                drawCircle(
                    color = Color(0xFFFFE5E0),
                    radius = coreRadius * pulse,
                    center = eye,
                )
            }

            // 실제 메인 눈동자에 정확히 정렬된 적색 타겟팅 크로스헤어 링
            eyeCenters.lastOrNull()?.let { focusEye ->
                drawCircle(
                    color = Color(0xFFFF2222).copy(alpha = 0.72f),
                    radius = h * (if (isCloseUp) 0.22f else 0.14f),
                    center = focusEye,
                    style = Stroke(width = 2.2f),
                )
                drawLine(
                    color = Color(0xFFFF2222).copy(alpha = 0.75f),
                    start = Offset(focusEye.x - h * 0.22f, focusEye.y),
                    end = Offset(focusEye.x + h * 0.22f, focusEye.y),
                    strokeWidth = 1.6f,
                )
                drawLine(
                    color = Color(0xFFFF2222).copy(alpha = 0.75f),
                    start = Offset(focusEye.x, focusEye.y - h * 0.20f),
                    end = Offset(focusEye.x, focusEye.y + h * 0.20f),
                    strokeWidth = 1.6f,
                )
            }

            // 상하 이동 붉은 레이저 스캔라인
            val yPos = h * scanY
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, Color(0xFFFF2A24).copy(alpha = 0.85f), Color.Transparent),
                ),
                start = Offset(0f, yPos),
                end = Offset(w, yPos),
                strokeWidth = 2.4f,
            )
        }
        Text(
            text = statusTag,
            color = accent,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp)
                .background(Color(0xCC080B10))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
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
