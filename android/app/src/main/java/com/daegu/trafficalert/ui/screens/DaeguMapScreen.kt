package com.daegu.trafficalert.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.daegu.trafficalert.data.ActiveNavigationSession
import com.daegu.trafficalert.data.CachedAlertEntity
import com.daegu.trafficalert.data.LiveItsIncident
import com.daegu.trafficalert.data.LiveSourceTelemetry
import com.daegu.trafficalert.domain.AlertCertainty
import com.daegu.trafficalert.domain.CommuteRouteDecision
import com.daegu.trafficalert.domain.CorridorAlert
import com.daegu.trafficalert.domain.CorridorEarlyWarningEngine
import com.daegu.trafficalert.domain.DaeguCctvNode
import com.daegu.trafficalert.domain.DaeguRoutePresets
import com.daegu.trafficalert.domain.ForwardExpresswayWarning
import com.daegu.trafficalert.domain.FrequentCorridor
import com.daegu.trafficalert.fcm.DrivingTtsAnnouncer
import com.daegu.trafficalert.domain.FrequentPlace
import com.daegu.trafficalert.domain.PlaceCongestionForecast
import com.daegu.trafficalert.domain.RouteDashboardSnapshot
import com.daegu.trafficalert.data.StandaloneTrafficEngine
import com.daegu.trafficalert.domain.CctvMatcher
import com.daegu.trafficalert.domain.IsoTimeLabel
import com.daegu.trafficalert.domain.MatchedCctv
import com.daegu.trafficalert.domain.TrafficGrade
import com.daegu.trafficalert.domain.WaypointLatLng
import com.daegu.trafficalert.navigation.NaviLauncher
import com.daegu.trafficalert.ui.components.LeafletTrafficMapView
import com.daegu.trafficalert.ui.components.DaeguCctvPlayerDialog
import com.daegu.trafficalert.ui.components.StoppedCctvPreviewHost
import com.daegu.trafficalert.ui.theme.T800Colors
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private val DEFAULT_DAEGU = WaypointLatLng(35.8589, 128.6306)

private data class MapEventCardItem(
    val id: String,
    val badge: String,
    val title: String,
    val message: String,
    val accentColor: Color,
    val distanceKm: Double?,
    val lat: Double?,
    val lng: Double?,
    val occurredLabel: String,
)

private fun mapDistanceKm(a: WaypointLatLng, lat2: Double?, lng2: Double?): Double? {
    if (lat2 == null || lng2 == null) return null
    val r = 6371.0
    val dLat = Math.toRadians(lat2 - a.lat)
    val dLng = Math.toRadians(lng2 - a.lng)
    val h = sin(dLat / 2) * sin(dLat / 2) +
        cos(Math.toRadians(a.lat)) * cos(Math.toRadians(lat2)) * sin(dLng / 2) * sin(dLng / 2)
    return ((r * 2.0 * atan2(sqrt(h), sqrt(max(0.0, 1.0 - h)))) * 10.0).roundToInt() / 10.0
}

private class AndroidMapJsBridge(
    private val mainHandler: Handler = Handler(Looper.getMainLooper()),
    private val onDrag: () -> Unit,
    private val onDiagnostic: (String) -> Unit,
    private val onEngineReady: (String) -> Unit,
) {
    @JavascriptInterface
    fun onUserDrag() {
        mainHandler.post { onDrag() }
    }

    @JavascriptInterface
    fun onMapDiagnostic(msg: String) {
        mainHandler.post { onDiagnostic(msg) }
    }

    @JavascriptInterface
    fun onMapEngineReady(engine: String) {
        mainHandler.post { onEngineReady(engine) }
    }
}

/**
 * 실시간 운행 지도 모드:
 * - "바로 운행 시작" 후 전체 지도 위에 밝게 빛나는 점멸(Pulse) 내 위치 마커가 GPS 이동에 맞춰 실시간 이동.
 * - GOOGLE_MAPS_API_KEY 설정 시 공식 Google Maps + TrafficLayer, 미설정 시 실시간 도로 타일 지도(OSM)로 동작.
 * - 도로 돌발/공사/사고/정체 이벤트 수신 시 지도 우측 상단에 플로팅 알람 카드가 자동 표시됨.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun DaeguMapScreen(
    snapshot: RouteDashboardSnapshot?,
    activeNav: ActiveNavigationSession?,
    recentAlerts: List<CachedAlertEntity>,
    nearbyPinpoints: List<LiveItsIncident> = emptyList(),
    googleMapsKey: String = "",
    nearbyEnabled: Boolean = true,
    nearbyRadiusKm: Int = 3,
    notificationsPaused: Boolean = false,
    frequentPlaces: List<FrequentPlace> = emptyList(),
    frequentCorridors: List<FrequentCorridor> = emptyList(),
    placeForecasts: Map<String, PlaceCongestionForecast> = emptyMap(),
    forwardWarning: ForwardExpresswayWarning? = null,
    corridorAlert: CorridorAlert? = null,
    commuteDecision: CommuteRouteDecision? = null,
    sourceTelemetry: LiveSourceTelemetry = LiveSourceTelemetry(),
    cctvCatalog: List<DaeguCctvNode> = emptyList(),
    customAlertImagePath: String? = null,
    onAttachAlertImage: () -> Unit = {},
    onPinCurrentLocation: (Double, Double) -> Unit = { _, _ -> },
    onRegisterPlace: (String, Double, Double) -> Unit = { _, _, _ -> },
    onDeletePlace: (String) -> Unit = {},
    onTogglePauseNotifications: () -> Unit = {},
    onScanNearby: (Double, Double, Float?, Int?) -> Unit = { _, _, _, _ -> },
    onRefreshLive: () -> Unit,
    onStopNavigation: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var selectedRoute by remember { mutableStateOf(snapshot?.recommendedRouteType ?: "PRIMARY_A") }
    // [높음 수정] remember 의 초기값은 최초 합성 1회만 평가된다. 스냅샷이 null 인 상태에서 고정되어
    // 서버가 추천한 우회 경로(B) 가 반영되지 않았다. 스냅샷 갱신 시 동기화한다.
    LaunchedEffect(snapshot?.recommendedRouteType) {
        snapshot?.recommendedRouteType?.let { selectedRoute = it }
    }
    var dismissedCardIds by remember { mutableStateOf(setOf<String>()) }
    var autoFollow by remember { mutableStateOf(false) }
    var viewMode by remember { mutableStateOf("MAP") }
    var pointerStyle by remember { mutableStateOf("ARROW") }
    var focusedLatLng by remember { mutableStateOf<WaypointLatLng?>(null) }
    var fitRouteSeq by remember { mutableIntStateOf(0) }
    var fitPinsSeq by remember { mutableIntStateOf(0) }
    var centerMyLocSeq by remember { mutableIntStateOf(0) }
    var showTrafficLayer by remember { mutableStateOf(true) }
    var mapTheme by remember { mutableStateOf("LIGHT") }
    var showHistoryLog by remember { mutableStateOf(false) }
    var cardPaused by remember { mutableStateOf(false) }
    var lastCardInteractionMs by remember { mutableStateOf(0L) }
    // [신규] 지도 임의 지점 탭 → 인근 공개 CCTV 검색 결과
    var nearbyCctvPick by remember { mutableStateOf<WaypointLatLng?>(null) }
    var nearbyCctvList by remember { mutableStateOf<List<MatchedCctv>>(emptyList()) }
    var nearbyCctvNameHitIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var nearbyCctvBasis by remember { mutableStateOf("거리순") }
    var nearbyCctvDialogInitialIdx by remember { mutableStateOf(0) }
    var nearbyCctvRadiusKm by remember { mutableStateOf(0.0) }
    var nearbyCctvDialogTitle by remember { mutableStateOf<String?>(null) }
    var nearbyCctvDialogList by remember { mutableStateOf<List<MatchedCctv>>(emptyList()) }
    var mapDiagnostic by remember(showTrafficLayer) {
        mutableStateOf(
            if (showTrafficLayer) "Leaflet 대구 실시간 교통지도(원활·서행·정체) 활성"
            else "Leaflet 대구 기본 한글 지도 활성"
        )
    }
    var activeMapEngine by remember { mutableStateOf("LEAFLET_DAEGU") }

    var hasLocationPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        )
    }
    var userLatLng by remember { mutableStateOf<WaypointLatLng?>(null) }
    var userSpeedKmh by remember { mutableStateOf<Int?>(null) }
    var userBearingDeg by remember { mutableStateOf(0f) }
    var stationarySinceMs by remember { mutableStateOf(System.currentTimeMillis()) }
    var voiceAlertEnabled by remember { mutableStateOf(DrivingTtsAnnouncer.isEnabled()) }
    val gpsPlan = remember(userSpeedKmh, stationarySinceMs) {
        val stDur = if ((userSpeedKmh ?: 0) < 5) (System.currentTimeMillis() - stationarySinceMs).coerceAtLeast(0L) else 0L
        CorridorEarlyWarningEngine.recommendGpsPolling(userSpeedKmh, stDur)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        hasLocationPermission = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
    }

    LaunchedEffect(Unit) {
        if (!hasLocationPermission) {
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                )
            )
        }
    }

    // 운행 중 20초마다 도로 이벤트 및 실시간 소통 + 내 주변 반경 N km 감시 갱신
    LaunchedEffect(snapshot?.profileId, activeNav?.profileId, nearbyEnabled, nearbyRadiusKm) {
        while (true) {
            delay(20_000)
            onRefreshLive()
            // [높음 수정] 실제 위치가 없으면 대구 기본 좌표를 위치로 삼아 스캔·알림이 발생했다
            val cur = userLatLng
            if (nearbyEnabled && cur != null) {
                onScanNearby(cur.lat, cur.lng, userBearingDeg, userSpeedKmh)
            }
        }
    }

    // 최초 GPS 수신 즉시 1회 반경 N km 스캔
    LaunchedEffect(userLatLng != null, nearbyEnabled, nearbyRadiusKm) {
        if (nearbyEnabled) {
            val cur = userLatLng
            // [높음 수정] 위치 미수신 시 기본 좌표로 스캔하지 않는다
            if (cur != null) onScanNearby(cur.lat, cur.lng, userBearingDeg, userSpeedKmh)
        }
    }

    @SuppressLint("MissingPermission")
    DisposableEffect(hasLocationPermission, gpsPlan.intervalMs) {
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                userLatLng = WaypointLatLng(location.latitude, location.longitude)
                val spd = if (location.hasSpeed()) (location.speed * 3.6f).roundToInt() else null
                userSpeedKmh = spd
                if ((spd ?: 0) >= 5) {
                    stationarySinceMs = System.currentTimeMillis()
                }
                if (location.hasBearing()) userBearingDeg = location.bearing
            }

            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }

        if (hasLocationPermission && manager != null) {
            runCatching {
                val lastGps = manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                val lastNet = manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                val initialLoc = lastGps ?: lastNet
                if (initialLoc != null) {
                    userLatLng = WaypointLatLng(initialLoc.latitude, initialLoc.longitude)
                }
                if (manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, gpsPlan.intervalMs, gpsPlan.minDistanceM, listener)
                }
                if (manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                    manager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, maxOf(3500L, gpsPlan.intervalMs), gpsPlan.minDistanceM, listener)
                }
            }
        }

        onDispose {
            if (manager != null) {
                runCatching { manager.removeUpdates(listener) }
            }
        }
    }

    // [높음 수정] 프리셋 판별에 교통 요약문(summaryOneLine) 을 넘겨 오후 프리셋이 절대 선택되지 않았다.
    // 프로필의 경로 요약(displayArea) 을 함께 사용한다.
    val preset = remember(snapshot?.displayArea, snapshot?.summaryOneLine) {
        DaeguRoutePresets.findByArea(snapshot?.displayArea ?: snapshot?.summaryOneLine ?: "수성구")
    }
    val routeAPoints = remember(activeNav, preset, commuteDecision) {
        when {
            activeNav != null && activeNav.routeAWaypoints.size >= 2 -> activeNav.routeAWaypoints
            commuteDecision != null && commuteDecision.routeAWaypoints.size >= 2 -> commuteDecision.routeAWaypoints
            else -> preset.routeAWaypoints
        }
    }
    val routeBPoints = remember(activeNav, preset, commuteDecision) {
        when {
            activeNav != null && activeNav.routeBWaypoints.size >= 2 -> activeNav.routeBWaypoints
            commuteDecision != null && commuteDecision.routeBWaypoints.size >= 2 -> commuteDecision.routeBWaypoints
            else -> preset.routeBWaypoints
        }
    }
    StoppedCctvPreviewHost(catalog = cctvCatalog, userLatLng = userLatLng)

    // 모든 실측 교통 이벤트 핀포인트 통합 (경로 이벤트 + 반경 3km/실측 WFS/레이더 이벤트 + 최근 알림)
    val mergedPinpoints = remember(activeNav?.incidents, nearbyPinpoints, recentAlerts) {
        val list = mutableListOf<LiveItsIncident>()
        activeNav?.incidents?.let { list.addAll(it) }
        list.addAll(nearbyPinpoints)
        recentAlerts.take(12).forEach { al ->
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

    // 우측 상단 컴팩트 실시간 알림 카드 목록 (한 화면에 최대 4개)
    val refPos = userLatLng ?: DEFAULT_DAEGU
    val freshAlerts = remember(recentAlerts) {
        val nowMs = System.currentTimeMillis()
        // [높음 수정] 'Z' 를 리터럴로 붙인 패턴은 로컬 시간으로 파싱되어 백엔드/FCM UTC 시각과 9시간 어긋났다
        val isoFmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        recentAlerts.filter { al ->
            val ts = runCatching { isoFmt.parse(al.evaluatedAt)?.time }.getOrNull() ?: 0L
            (nowMs - ts) in 0L..(30L * 60L * 1000L)
        }
    }
    val eventCards = remember(mergedPinpoints, freshAlerts, snapshot?.summaryOneLine, snapshot?.grade, dismissedCardIds, refPos) {
        val list = mutableListOf<MapEventCardItem>()
        freshAlerts.take(4).forEach { al ->
            val g = TrafficGrade.fromRaw(al.grade)
            val color = when {
                al.alertType.contains("CONGESTION") || al.alertType.contains("SURGE") || g == TrafficGrade.WARNING -> Color(0xFFFF8C00)
                g == TrafficGrade.DANGER -> Color(0xFFE10600)
                else -> Color(0xFFF5B800)
            }
            val badge = when {
                al.alertType.contains("SURGE") -> "급증"
                al.alertType.contains("CONGESTION") || al.alertType.contains("DELAY") -> "정체"
                al.alertType.contains("CONSTRUCTION") -> "공사"
                g == TrafficGrade.DANGER -> "사고·통제"
                else -> "돌발"
            }
            list.add(
                MapEventCardItem(
                    id = "al_${al.alertKey}",
                    badge = badge,
                    title = al.incidentLocation ?: al.recommendedLeaveAt,
                    message = al.messageOneLine,
                    accentColor = color,
                    distanceKm = mapDistanceKm(refPos, al.incidentLat, al.incidentLng),
                    lat = al.incidentLat,
                    lng = al.incidentLng,
                    occurredLabel = IsoTimeLabel.hhmm(al.evaluatedAt),
                )
            )
        }
        mergedPinpoints.forEachIndexed { idx, inc ->
            val cat = inc.category.uppercase()
            val isAcc = cat.contains("ACCIDENT") || inc.category.contains("사고") || inc.category.contains("통제") || inc.category.contains("정지")
            val isSurge = cat.contains("CONGESTION") || cat.contains("SURGE") || inc.category.contains("정체") || inc.category.contains("급증")
            val color = when {
                isAcc -> Color(0xFFE10600)
                isSurge -> Color(0xFFFF8C00)
                else -> Color(0xFFF5B800)
            }
            val badge = when {
                inc.category.contains("정지") -> "정지차량"
                isAcc -> "사고·통제"
                inc.category.contains("급증") -> "급증"
                isSurge -> "정체"
                else -> "공사"
            }
            val sourceTag = buildString {
                append(inc.sourceName.ifBlank { "대구실측" })
                if (inc.timeRange.isNotBlank()) append(" ${inc.timeRange}")
            }
            list.add(
                MapEventCardItem(
                    id = "inc_${idx}_${inc.locationText}_${inc.category}",
                    badge = badge,
                    title = inc.locationText.ifBlank { "대구 구간" },
                    message = "[$sourceTag] ${inc.title}",
                    accentColor = color,
                    distanceKm = mapDistanceKm(refPos, inc.lat, inc.lng),
                    lat = inc.lat,
                    lng = inc.lng,
                    occurredLabel = inc.timeRange.ifBlank { snapshot?.updatedAtLabel ?: "방금" },
                )
            )
        }
        if (list.isEmpty() && snapshot != null && snapshot.grade != TrafficGrade.NORMAL) {
            list.add(
                MapEventCardItem(
                    id = "snap_${snapshot.updatedAtLabel}",
                    badge = "정체",
                    title = "${snapshot.routeAEstimatedMin}분 예상 (+${snapshot.deltaMin}분)",
                    message = snapshot.summaryOneLine,
                    accentColor = if (snapshot.grade == TrafficGrade.DANGER) Color(0xFFE10600) else Color(0xFFFF8C00),
                    distanceKm = mapDistanceKm(refPos, snapshot.incidentLat, snapshot.incidentLng),
                    lat = snapshot.incidentLat,
                    lng = snapshot.incidentLng,
                    occurredLabel = snapshot.updatedAtLabel,
                )
            )
        }
        list.distinctBy { "${it.title}_${it.badge}" }
            .filterNot { dismissedCardIds.contains(it.id) }
            // [중간 수정] 거리순 정렬은 가장 위험한(사고·통제) 카드를 화면 밖으로 밀어냈다.
            // 위험도(적색 → 주황 → 노랑) → 거리 순으로 정렬한다.
            .sortedWith(
                compareByDescending<MapEventCardItem> { it.accentColor == Color(0xFFE10600) }
                    .thenByDescending { it.accentColor == Color(0xFFFF8C00) }
                    .thenBy { it.distanceKm ?: 99.0 }
            )
            .take(4)
    }

    // 가장 오래된 카드 8초 후 자동 닫힘 (카드 터치 중에는 타이머 일시 정지)
    val headCardId = eventCards.firstOrNull()?.id
    // [높음 수정] 주석의 "카드 터치 중 타이머 일시정지" 가 실제로는 동작하지 않아 사용자가 카드를
    // 읽는 사이에 카드가 사라졌다. 마지막 상호작용 후 4초간 정지시킨 뒤 닫는다.
    LaunchedEffect(headCardId, cardPaused) {
        if (headCardId == null) return@LaunchedEffect
        while (true) {
            delay(1000)
            if (cardPaused) continue
            if (System.currentTimeMillis() - lastCardInteractionMs < 4000L) continue
            dismissedCardIds = dismissedCardIds + headCardId
            break
        }
    }

    val pulseTransition = rememberInfiniteTransition(label = "cardPulse")
    val cardBorderAlpha by pulseTransition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "cardAlpha",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(T800Colors.BgPrimary),
    ) {
        // [신규] 지도 어디를 탭하든 그 지점의 좌표를 기준으로, 앱이 이미 수집해 둔 공개 CCTV 중
        // 가까운 것을 거리순으로 찾아 하단 목록으로 제시하고 선택 시 영상을 재생한다.
        // 반경 기준: 2km 우선(지도 라이브 카드와 동일), 0건이면 5km 로 1회 확장. 최대 5대.
        val onMapTapNearbyCctv: (Double, Double) -> Unit = { lat, lng ->
            // [신규] "이 지점을 비추는 CCTV" 를 먼저 찾는다.
            // 대구 ATMS CCTV 카탈로그에는 도로명·구간·방향 필드가 없고
            // 교차로/시설명(facNm) + 좌표 + 채널만 있다. 그래서
            // (1) 터치 지점의 대표 지명과 CCTV 이름이 일치하면 그 CCTV 가 해당 지점을 비추는 CCTV 로 본다.
            // (2) 일치하는 CCTV 가 없으면 직선거리 최접순을 사용한다.
            // 대표 지명 라벨: "OOO 인근" 형태일 때만 실제 지명이다.
            // 좌표 폴백("대구 (35.123, 129.456)")은 지명이 아니므로 이름 일치 비교에서 제외한다.
            val rawLandmarkLabel = StandaloneTrafficEngine.nearestDaeguLocationLabel(lat, lng)
            val isNamedSpot = rawLandmarkLabel.contains("인근")
            val landmarkToken = rawLandmarkLabel.replace(" 인근", "").trim()
            val normalizeName: (String) -> String = { raw -> raw.filter { it.isLetterOrDigit() } }
            val normLandmark = if (isNamedSpot) normalizeName(landmarkToken) else ""
            val candidates = CctvMatcher.findNearby(lat, lng, cctvCatalog, maxRadiusKm = 5.0, maxCount = 12)
            val nameMatched = candidates.filter { m ->
                val n = normalizeName(m.node.name)
                // 너무 짧은 토큰(1~1자)은 "사거리" 같은 일반어 오인 가능성이 있어 제외
                normLandmark.length >= 2 && n.length >= 2 &&
                    (n.contains(normLandmark) || normLandmark.contains(n))
            }
            val nameMatchedIds = nameMatched.map { it.node.id }.toSet()
            val ordered = (nameMatched + candidates.filterNot { it.node.id in nameMatchedIds }).take(5)
            nearbyCctvNameHitIds = nameMatchedIds
            nearbyCctvBasis = if (nameMatched.isNotEmpty()) "지점 이름 일치 우선" else "직선거리 최접순"
            nearbyCctvList = ordered
            nearbyCctvRadiusKm = 5.0
            nearbyCctvPick = WaypointLatLng(lat, lng)
        }

        // 1) 앱 내장 Leaflet 1.9.4 + 대구교통센터 공식 WMS(atms3:moct_link) + 인터랙티브 핀포인트 지도
        LeafletTrafficMapView(
            modifier = Modifier.fillMaxSize(),
            routePoints = if (selectedRoute == "ALT_B") routeBPoints else routeAPoints,
            pinpoints = mergedPinpoints,
            userLatLng = userLatLng,
            speedKmh = userSpeedKmh,
            bearingDeg = userBearingDeg,
            autoFollow = autoFollow,
            viewMode = viewMode,
            pointerStyle = pointerStyle,
            fitRouteSeq = fitRouteSeq,
            fitPinsSeq = fitPinsSeq,
            centerMyLocationSeq = centerMyLocSeq,
            focusedLatLng = focusedLatLng,
            showTrafficLayer = showTrafficLayer,
            mapTheme = mapTheme,
            nearbyEnabled = nearbyEnabled,
            nearbyRadiusKm = nearbyRadiusKm,
            hasLocationPermission = hasLocationPermission,
            controlsBottomPadding = 116.dp,
            frequentPlaces = frequentPlaces,
            frequentCorridors = frequentCorridors,
            placeForecasts = placeForecasts,
            cctvCatalog = cctvCatalog,
            customAlertImagePath = customAlertImagePath,
            onAttachAlertImage = onAttachAlertImage,
            onPinCurrentLocation = onPinCurrentLocation,
            onRegisterPlace = onRegisterPlace,
            onDeletePlace = onDeletePlace,
            onUserDrag = { autoFollow = false },
            onMapTap = onMapTapNearbyCctv,
            onMyLocationClicked = {
                autoFollow = true
                focusedLatLng = null
            },
            onEngineReady = { eng ->
                activeMapEngine = eng
                mapDiagnostic = "두 손가락 핀치 줌(최대 Z20.5) · [◎ 내 위치] 지원"
            },
        )

        // 2) 좌측 상단: 운행 모드 미니 헤더
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(12.dp)
                .widthIn(max = 190.dp)
                .background(Color(0xDE0B0E13))
                .border(1.dp, T800Colors.HudCyan, RectangleShape)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = if (activeNav != null) "운행 중 · ${activeNav.destinationLabel}" else "실시간 운행 지도",
                color = T800Colors.HudCyan,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                // [높음 수정] 데이터가 없는데 하드코딩 "25분" 을 실측값처럼 표시하던 문제
                text = when {
                    snapshot != null -> "${snapshot.routeAEstimatedMin}분 예상${if (snapshot.deltaMin > 0) " (+${snapshot.deltaMin}분)" else ""}"
                    activeNav != null -> "${activeNav.estimatedMin}분 예상"
                    else -> "경로 예상 시간 불러오는 중…"
                },
                color = T800Colors.TextPrimary,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "◀ 대시보드",
                    color = T800Colors.HudCyan,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .border(1.dp, T800Colors.BorderMetal, RectangleShape)
                        .clickable { onBack() }
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                )
                Text(
                    text = if (showHistoryLog) "기록 닫기" else "기록(${recentAlerts.size + mergedPinpoints.size})",
                    color = if (showHistoryLog) T800Colors.BgPrimary else T800Colors.HudAmber,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .background(if (showHistoryLog) T800Colors.HudAmber else T800Colors.BgPrimary)
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .border(1.dp, T800Colors.HudAmber, RectangleShape)
                        .clickable { showHistoryLog = !showHistoryLog }
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("● 원활", color = Color(0xFF00E676), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                Text("● 서행", color = Color(0xFFFFD600), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                Text("● 정체", color = Color(0xFFFF1744), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (voiceAlertEnabled) "🔊 음성 ON" else "🔇 음성 OFF",
                    color = if (voiceAlertEnabled) Color(0xFF00E676) else T800Colors.TextMuted,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .border(1.dp, if (voiceAlertEnabled) Color(0xFF00E676) else T800Colors.BorderMetal, RectangleShape)
                        .clickable {
                            voiceAlertEnabled = !voiceAlertEnabled
                            DrivingTtsAnnouncer.setEnabled(voiceAlertEnabled)
                        }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
                Text(
                    text = "GPS ${gpsPlan.modeLabel}",
                    color = T800Colors.HudCyan,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            Text(
                text = if (sourceTelemetry.rawWfsLinkCount > 0) {
                    "핀 ${mergedPinpoints.size}건 · 필터 ${sourceTelemetry.rawWfsLinkCount}→검증${sourceTelemetry.verifiedWfsRoadCount}"
                } else {
                    "핀포인트 ${mergedPinpoints.size}건 표시 중 · 탭하여 상세 확인"
                },
                color = if (mergedPinpoints.isNotEmpty()) T800Colors.HudAmber else T800Colors.TextMuted,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
            )
            val diagColor = when {
                !hasLocationPermission -> T800Colors.HudDanger
                activeMapEngine == "NATIVE_COMPOSE_GIS" || activeMapEngine == "LEAFLET_DAEGU" -> T800Colors.HudCyan
                else -> T800Colors.HudAmber
            }
            val diagText = if (!hasLocationPermission) {
                "[진단] GPS 위치 권한 미허용 — 하단 '위치 켜기'를 눌러주세요."
            } else {
                "[진단/$activeMapEngine] $mapDiagnostic"
            }
            Text(
                text = diagText,
                color = diagColor,
                style = MaterialTheme.typography.labelSmall,
            )
        }

        // 3) 우측 상단: 크기를 줄인 컴팩트 실시간 알림 미니 카드 (한 화면 최대 4개, 탭 시 핀포인트 이동)
        if (eventCards.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 10.dp, end = 10.dp)
                    .widthIn(max = 192.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                eventCards.forEach { card ->
                    val distText = card.distanceKm?.let { " ${it}km" } ?: ""
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xD90B0E14))
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .border(1.dp, card.accentColor.copy(alpha = cardBorderAlpha), RectangleShape)
                            .clickable {
                                if (card.lat != null && card.lng != null) {
                                    autoFollow = false
                                    focusedLatLng = WaypointLatLng(card.lat, card.lng)
                                }
                                lastCardInteractionMs = System.currentTimeMillis()
                            }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${card.badge}$distText · ${card.occurredLabel}",
                                color = card.accentColor,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "✕",
                                color = T800Colors.TextMuted,
                                fontSize = 12.sp,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .semantics {
                                        contentDescription = "알림 카드 닫기"
                                        role = Role.Button
                                    }
                                    .clickable {
                                        dismissedCardIds = dismissedCardIds + card.id
                                        lastCardInteractionMs = System.currentTimeMillis()
                                    },
                            )
                        }
                        Text(
                            text = card.message,
                            color = T800Colors.TextPrimary,
                            fontSize = 12.sp,
                            lineHeight = 15.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // 3.5) [신규] 지도 임의 지점 탭 → 선택 지점 인근 공개 CCTV 목록(탭하면 즉시 영상 재생)
        if (nearbyCctvPick != null) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 10.dp, end = 10.dp, bottom = 108.dp)
                    .fillMaxWidth()
                    .heightIn(max = 240.dp)
                    .background(Color(0xF00B0E14))
                    .border(1.dp, T800Colors.HudCyan, RectangleShape)
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "📹 선택 지점 연결 CCTV (${nearbyCctvBasis} · 반경 ${nearbyCctvRadiusKm}km · ${nearbyCctvList.size}대)",
                        color = T800Colors.HudCyan,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "닫기 ✕",
                        color = T800Colors.TextMuted,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics {
                                contentDescription = "인근 CCTV 목록 닫기"
                                role = Role.Button
                            }
                            .clickable {
                                nearbyCctvPick = null
                                nearbyCctvList = emptyList()
                            },
                    )
                }
                if (nearbyCctvList.isEmpty()) {
                    Text(
                        text = "반경 ${nearbyCctvRadiusKm}km 안에 공개 CCTV가 없습니다. 지도에서 다른 지점을 탭해 보세요.",
                        color = T800Colors.TextMuted,
                        fontSize = 12.sp,
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        nearbyCctvList.forEach { matched ->
                            val nameHit = matched.node.id in nearbyCctvNameHitIds
                            Text(
                                text = "${if (nameHit) "★" else "📹"} ${matched.node.name} · ${matched.distanceKm}km${if (nameHit) " · 지점 이름 일치" else ""}",
                                color = Color(0xFFDCE4EF),
                                fontSize = 12.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .background(Color(0xFF121822))
                                    .semantics { role = Role.Button }
                                    .clickable {
                                        nearbyCctvDialogTitle = matched.node.name
                                        nearbyCctvDialogList = nearbyCctvList
                                        nearbyCctvDialogInitialIdx = nearbyCctvList.indexOfFirst { it.node.id == matched.node.id }
                                            .coerceAtLeast(0)
                                        nearbyCctvPick = null
                                    }
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
        }

        // 3.6) [신규] 선택한 CCTV 실시간 영상 재생(기존 네이티브 HLS 플레이어 재사용)
        val nearbyCctvTitle = nearbyCctvDialogTitle
        if (nearbyCctvTitle != null && nearbyCctvDialogList.isNotEmpty()) {
            DaeguCctvPlayerDialog(
                pinTitle = nearbyCctvTitle,
                matchedCctvs = nearbyCctvDialogList,
                initialIndex = nearbyCctvDialogInitialIdx,
                onDismiss = {
                    nearbyCctvDialogTitle = null
                    nearbyCctvDialogList = emptyList()
                },
            )
        }

        // 3.65) 전국 고속도로(5·10·15km 코리더) 및 도심 고속화도로 조기 경보 배너 ([확정 돌발] vs [추정 정체] 구분 + CCTV 원클릭)
        val bannerHeadline: String? = corridorAlert?.headline ?: forwardWarning?.let { "[추정 정체] ${it.headline}" }
        val bannerDetail: String = corridorAlert?.detailOneLine ?: forwardWarning?.detailOneLine.orEmpty()
        val bannerLat: Double? = corridorAlert?.lat ?: forwardWarning?.lat
        val bannerLng: Double? = corridorAlert?.lng ?: forwardWarning?.lng
        val bannerRoad: String = corridorAlert?.roadName ?: forwardWarning?.roadName.orEmpty()
        val isConfirmedBanner: Boolean = corridorAlert?.certainty == AlertCertainty.CONFIRMED_INCIDENT
        val bannerAccent = if (isConfirmedBanner) T800Colors.HudDanger else T800Colors.HudAmber
        val bannerBg = if (isConfirmedBanner) Color(0xEE24090B) else Color(0xEC1B1108)

        if (bannerHeadline != null && bannerLat != null && bannerLng != null && !showHistoryLog) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 10.dp, end = 10.dp, bottom = 114.dp)
                    .fillMaxWidth()
                    .background(bannerBg)
                    .border(1.5.dp, bannerAccent, RectangleShape)
                    .clickable {
                        autoFollow = false
                        focusedLatLng = WaypointLatLng(bannerLat, bannerLng)
                    }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = if (isConfirmedBanner) "🚨 $bannerHeadline" else "⚠ $bannerHeadline",
                        color = bannerAccent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = bannerDetail,
                        color = T800Colors.TextPrimary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = "📹 CCTV",
                    color = T800Colors.BgPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 40.dp)
                        .background(bannerAccent)
                        .semantics { role = Role.Button }
                        .clickable {
                            autoFollow = false
                            focusedLatLng = WaypointLatLng(bannerLat, bannerLng)
                            val near = CctvMatcher.findNearby(
                                lat = bannerLat,
                                lng = bannerLng,
                                catalog = cctvCatalog,
                                maxRadiusKm = 3.0,
                                maxCount = 3,
                            )
                            if (near.isNotEmpty()) {
                                nearbyCctvDialogTitle = "$bannerRoad 전방 CCTV"
                                nearbyCctvDialogList = near
                                nearbyCctvDialogInitialIdx = 0
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
        }

        // 3.7) 실시간 현황 기록 패널 ([기록] 버튼 탭 시 최근 알림·감지 이력을 한눈에 확인하고 탭으로 핀포인트 이동)
        if (showHistoryLog) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 10.dp, end = 10.dp, bottom = 108.dp)
                    .fillMaxWidth()
                    .heightIn(max = 210.dp)
                    .background(Color(0xF00B0E14))
                    .border(1.dp, T800Colors.HudAmber, RectangleShape)
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "실시간 교통 현황 기록 (핀포인트 ${mergedPinpoints.size}건 · 알림 ${recentAlerts.size}건)",
                        color = T800Colors.HudAmber,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "닫기 ✕",
                        color = T800Colors.TextMuted,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics {
                                contentDescription = "기록 패널 닫기"
                                role = Role.Button
                            }
                            .clickable { showHistoryLog = false },
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (recentAlerts.isEmpty() && mergedPinpoints.isEmpty()) {
                        Text(
                            text = "현재 기록된 교통 이벤트가 없습니다. (소통 원활)",
                            color = T800Colors.TextMuted,
                            fontSize = 12.sp,
                        )
                    } else {
                        recentAlerts.take(12).forEach { al ->
                            val dKm = mapDistanceKm(refPos, al.incidentLat, al.incidentLng)?.let { " · ${it}km" } ?: ""
                            Text(
                                text = "[${IsoTimeLabel.hhmm(al.evaluatedAt)}$dKm] ${al.messageOneLine}",
                                color = T800Colors.TextPrimary,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color(0xFF121822))
                                    .clickable {
                                        if (al.incidentLat != null && al.incidentLng != null) {
                                            autoFollow = false
                                            focusedLatLng = WaypointLatLng(al.incidentLat, al.incidentLng)
                                            showHistoryLog = false
                                        }
                                    }
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                            )
                        }
                        mergedPinpoints.take(12).forEach { inc ->
                            val dKm = mapDistanceKm(refPos, inc.lat, inc.lng)?.let { " · ${it}km" } ?: ""
                            Text(
                                text = "[${inc.category} · ${inc.sourceName} ${inc.timeRange}$dKm] ${inc.title}",
                                color = Color(0xFFDCE4EF),
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color(0xFF10151E))
                                    .clickable {
                                        if (inc.lat != null && inc.lng != null) {
                                            autoFollow = false
                                            focusedLatLng = WaypointLatLng(inc.lat, inc.lng)
                                            showHistoryLog = false
                                        }
                                    }
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
        }

        // 4) 하단 컴팩트 주행 HUD 컨트롤 바
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color(0xE60B0E13))
                .border(1.dp, T800Colors.BorderMetal, RectangleShape)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = userLatLng?.let {
                        val sp = userSpeedKmh?.let { k -> " · ${k}km/h" } ?: ""
                        // [중간 수정] 위경도 4자리 노출(개인정보) + 로케일 의존 표기 → 3자리 + Locale.US 고정
                        "내 위치 수신 중 (${"%.3f".format(java.util.Locale.US, it.lat)}, ${"%.3f".format(java.util.Locale.US, it.lng)}$sp)"
                    } ?: if (hasLocationPermission) "GPS 위치 수신 대기 중..." else "위치 권한 허용 필요",
                    color = if (userLatLng != null) T800Colors.HudCyan else T800Colors.HudAmber,
                    style = MaterialTheme.typography.labelMedium,
                )
                // [접근성] 토글 9개가 한 Row 에 들어간다. 12sp 로 키운 만큼 좁은 화면에서 넘칠 수 있어
                // 가로 스크롤로 전환하고 각 토글의 터치 영역을 48dp 로 확보한다.
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        text = if (notificationsPaused) "알림재개" else "알림중지",
                        color = if (notificationsPaused) T800Colors.BgPrimary else T800Colors.HudAmber,
                        modifier = Modifier
                            .background(if (notificationsPaused) Color(0xFF00E676) else T800Colors.BgPrimary)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .border(1.dp, if (notificationsPaused) Color(0xFF00E676) else T800Colors.HudAmber, RectangleShape)
                            .clickable { onTogglePauseNotifications() }
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                    Text(
                        text = if (showTrafficLayer) "교통ON" else "교통OFF",
                        color = if (showTrafficLayer) T800Colors.BgPrimary else T800Colors.TextMuted,
                        modifier = Modifier
                            .background(if (showTrafficLayer) Color(0xFF00E676) else T800Colors.BgPrimary)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .border(1.dp, if (showTrafficLayer) Color(0xFF00E676) else T800Colors.BorderMetal, RectangleShape)
                            .clickable { showTrafficLayer = !showTrafficLayer }
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                    Text(
                        text = if (mapTheme == "DARK") "다크" else "주간",
                        color = T800Colors.HudCyan,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .border(1.dp, T800Colors.HudCyan, RectangleShape)
                            .clickable { mapTheme = if (mapTheme == "DARK") "LIGHT" else "DARK" }
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                    Text(
                        text = "핀전체",
                        color = T800Colors.HudAmber,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .border(1.dp, T800Colors.HudAmber, RectangleShape)
                            .clickable {
                                viewMode = "MAP"
                                autoFollow = false
                                focusedLatLng = null
                                fitPinsSeq += 1
                            }
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                    Text(
                        text = "경로",
                        color = T800Colors.HudCyan,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .border(1.dp, T800Colors.HudCyan, RectangleShape)
                            .clickable {
                                viewMode = "MAP"
                                autoFollow = false
                                focusedLatLng = null
                                fitRouteSeq += 1
                            }
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                    Text(
                        text = if (viewMode == "NAVI") "내비모드" else "지도모드",
                        color = T800Colors.HudCyan,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .border(1.dp, T800Colors.HudCyan, RectangleShape)
                            .clickable {
                                viewMode = if (viewMode == "NAVI") "MAP" else "NAVI"
                                autoFollow = viewMode == "NAVI"
                                if (autoFollow) focusedLatLng = null
                            }
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                    Text(
                        text = if (pointerStyle == "CAR") "차량" else "화살표",
                        color = T800Colors.TextPrimary,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .border(1.dp, T800Colors.BorderMetal, RectangleShape)
                            .clickable { pointerStyle = if (pointerStyle == "ARROW") "CAR" else "ARROW" }
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                    Text(
                        text = if (selectedRoute == "PRIMARY_A") "[A]" else "A",
                        color = if (selectedRoute == "PRIMARY_A") T800Colors.HudCyan else T800Colors.TextMuted,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .border(1.dp, T800Colors.BorderMetal, RectangleShape)
                            .clickable { selectedRoute = "PRIMARY_A" }
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                    Text(
                        text = if (selectedRoute == "ALT_B") "[B]" else "B",
                        color = if (selectedRoute == "ALT_B") T800Colors.HudCyan else T800Colors.TextMuted,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .border(1.dp, T800Colors.BorderMetal, RectangleShape)
                            .clickable { selectedRoute = "ALT_B" }
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!hasLocationPermission) {
                    Button(
                        onClick = {
                            permissionLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION,
                                )
                            )
                        },
                        modifier = Modifier.weight(1f),
                        shape = RectangleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = T800Colors.HudCyan),
                    ) {
                        Text("위치 켜기", color = T800Colors.BgPrimary, fontWeight = FontWeight.Bold)
                    }
                } else {
                    HudActionButton("새로고침", Modifier.weight(1f), onRefreshLive)
                }
                Button(
                    onClick = {
                        val dest = activeNav?.destinationLabel ?: preset.label
                        val endPt = routeAPoints.lastOrNull()
                        NaviLauncher.launchExternalNavigation(
                            context = context,
                            destinationLabel = dest,
                            lat = activeNav?.destinationLat ?: endPt?.lat,
                            lng = activeNav?.destinationLng ?: endPt?.lng,
                        )
                    },
                    modifier = Modifier.weight(1.2f),
                    shape = RectangleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = T800Colors.HudCyan),
                ) {
                    Text("구글맵 내비", color = T800Colors.BgPrimary, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = onStopNavigation,
                    modifier = Modifier.weight(1f),
                    shape = RectangleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = T800Colors.HudDanger),
                ) {
                    Text("운행 종료", color = T800Colors.TextPrimary, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

private fun buildDrivingMapHtml(googleMapsKey: String): String {
    val safeKey = googleMapsKey.replace("\"", "").replace("<", "").replace(">", "")
    return """
<!DOCTYPE html>
<html lang="ko">
<head>
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
<style>
  html, body { margin:0; padding:0; width:100%; height:100%; min-height:100dvh; background:#080b0f; overflow:hidden; font-family:sans-serif; }
  #gmap { position:fixed; inset:0; width:100vw; height:100vh; height:100dvh; display:none; touch-action:none; }
  #gmapEmbed { position:fixed; inset:0; width:100vw; height:100vh; height:100dvh; border:0; display:none; }
  #tileCanvas { position:fixed; inset:0; width:100vw; height:100vh; height:100dvh; display:block; touch-action:none; }
  .beacon-wrap { position:relative; width:52px; height:52px; transform:translate(-26px,-26px); pointer-events:none; }
  .beacon-halo { fill:rgba(0,245,255,0.34); transform-origin:center; animation:beaconHalo 1.1s ease-in-out infinite; }
  @keyframes beaconHalo {
    0%, 100% { r:13; opacity:0.95; }
    50% { r:24; opacity:0.18; }
  }
</style>
</head>
<body>
<div id="gmap"></div>
<iframe id="gmapEmbed" loading="eager" referrerpolicy="no-referrer-when-downgrade" allowfullscreen></iframe>
<canvas id="tileCanvas"></canvas>
<script>
const GOOGLE_KEY = "$safeKey";
let driveState = { route: [], incidents: [], userLat: 35.8589, userLng: 128.6306, destLat: 35.9080, destLng: 128.5830, hasGps: false, speedKmh: 0, autoFollow: true, viewMode: "NAVI", pointerStyle: "ARROW", fitSeq: 0, showTraffic: true, mapTheme: "DARK" };
let viewCenter = { lat: 35.8589, lng: 128.6306 };
let dragActive = false, dragPrev = null, pinchStartDist = null, pinchStartZoom = 15;
let tileZoom = 15, lastFitSeq = 0, lastModeTile = "NAVI", canvasStarted = false, canvasAnimId = null;
const tileCache = new Map();
const wmsCache = new Map();
let wmsLoadedCount = 0;
let gmap = null, gPoly = null, gIncMarkers = [], gUserOverlay = null, lastGMode = "NAVI";
const MERC_ORIGIN = 20037508.342789244;

function buildPointerSvg(style, deg) {
  const r = Math.round(deg || 0);
  const g = style === "CAR"
    ? '<g transform="rotate(' + r + ' 26 26)"><rect x="17" y="12" width="18" height="28" rx="5" fill="#00f5ff" stroke="#ffffff" stroke-width="2"/><polygon points="26,6 31,12 21,12" fill="#ffe66d"/></g>'
    : '<g transform="rotate(' + r + ' 26 26)"><polygon points="26,7 38,37 26,31 14,37" fill="#00f5ff" stroke="#ffffff" stroke-width="2.5" stroke-linejoin="round"/></g>';
  return '<svg width="52" height="52" viewBox="0 0 52 52"><circle class="beacon-halo" cx="26" cy="26" r="14"/>' + g + '</svg>';
}

function getOsmTile(z, x, y, theme) {
  const mode = theme === "LIGHT" ? "L" : "D";
  const k = mode + "/" + z + "/" + x + "/" + y;
  if (tileCache.has(k)) return tileCache.get(k);
  const img = new Image();
  const rec = { img, loaded: false, triedAlt: false };
  img.onload = () => { rec.loaded = true; };
  img.onerror = () => {
    if (!rec.triedAlt) {
      rec.triedAlt = true;
      img.src = mode === "D"
        ? "https://tile.openstreetmap.org/" + z + "/" + x + "/" + y + ".png"
        : "https://a.basemaps.cartocdn.com/rastertiles/voyager/" + z + "/" + x + "/" + y + ".png";
    }
  };
  img.src = mode === "D"
    ? "https://a.basemaps.cartocdn.com/dark_all/" + z + "/" + x + "/" + y + ".png"
    : "https://tile.openstreetmap.org/" + z + "/" + x + "/" + y + ".png";
  tileCache.set(k, rec);
  return rec;
}

function getDaeguTrafficTile(z, x, y) {
  if (z < 10) return null;
  const tileSizeM = (2 * MERC_ORIGIN) / (1 << z);
  const minX = -MERC_ORIGIN + x * tileSizeM;
  const maxX = -MERC_ORIGIN + (x + 1) * tileSizeM;
  const maxY = MERC_ORIGIN - y * tileSizeM;
  const minY = MERC_ORIGIN - (y + 1) * tileSizeM;
  // 대구 광역 EPSG:3857 영역 밖은 요청 생략
  if (maxX < 14282000 || minX > 14350000 || maxY < 4252000 || minY > 4308000) return null;
  const bucket = Math.floor(Date.now() / 60000);
  const k = z + "/" + x + "/" + y + "/" + bucket;
  if (wmsCache.has(k)) return wmsCache.get(k);
  const img = new Image();
  const rec = { img, loaded: false };
  img.onload = () => {
    rec.loaded = true;
    wmsLoadedCount += 1;
    if (wmsLoadedCount === 1) {
      window.AndroidMapBridge?.onMapEngineReady?.("DAEGU_WMS");
    }
  };
  img.src = "https://car.daegu.go.kr:8443/geoserver/atms3/wms"
    + "?SERVICE=WMS&VERSION=1.1.1&REQUEST=GetMap&FORMAT=image/png&TRANSPARENT=true"
    + "&LAYERS=atms3:moct_link&SRS=EPSG:3857&WIDTH=256&HEIGHT=256"
    + "&BBOX=" + minX.toFixed(2) + "," + minY.toFixed(2) + "," + maxX.toFixed(2) + "," + maxY.toFixed(2)
    + "&_t=" + bucket;
  if (wmsCache.size > 160) wmsCache.clear();
  wmsCache.set(k, rec);
  return rec;
}

function latLngToWorld(lat, lng, z) {
  const siny = Math.min(Math.max(Math.sin((lat * Math.PI) / 180), -0.9999), 0.9999);
  const scale = 256 * (1 << z);
  return {
    wx: ((lng + 180) / 360) * scale,
    wy: (0.5 - Math.log((1 + siny) / (1 - siny)) / (4 * Math.PI)) * scale
  };
}

function drawOsmCanvas() {
  const c = document.getElementById("tileCanvas");
  if (!c) return;
  const dpr = window.devicePixelRatio || 1;
  const w = Math.max(320, c.clientWidth || window.innerWidth || 360);
  const h = Math.max(480, c.clientHeight || window.innerHeight || 640);
  if (c.width !== Math.round(w * dpr) || c.height !== Math.round(h * dpr)) {
    c.width = Math.round(w * dpr); c.height = Math.round(h * dpr);
  }
  const ctx = c.getContext("2d");
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  ctx.fillStyle = "#080b0f";
  ctx.fillRect(0, 0, w, h);

  if ((driveState.viewMode || "NAVI") !== lastModeTile) {
    lastModeTile = driveState.viewMode || "NAVI";
    tileZoom = lastModeTile === "MAP" ? 13 : 16;
  }
  if ((driveState.fitSeq || 0) > lastFitSeq) {
    lastFitSeq = driveState.fitSeq;
    const pts = driveState.route || [];
    if (pts.length >= 2) {
      let minLat = 90, maxLat = -90, minLng = 180, maxLng = -180;
      pts.forEach(p => { minLat = Math.min(minLat, p.lat); maxLat = Math.max(maxLat, p.lat); minLng = Math.min(minLng, p.lng); maxLng = Math.max(maxLng, p.lng); });
      viewCenter = { lat: (minLat + maxLat) / 2, lng: (minLng + maxLng) / 2 };
      tileZoom = 12;
    }
  } else {
    const uLat = driveState.userLat || 35.8589;
    const uLng = driveState.userLng || 128.6306;
    if (driveState.focusLat != null && driveState.focusLng != null) {
      viewCenter = { lat: driveState.focusLat, lng: driveState.focusLng };
    } else if (driveState.autoFollow !== false) {
      viewCenter = { lat: uLat, lng: uLng };
    }
  }

  const z = tileZoom;
  const uLat = driveState.userLat || 35.8589;
  const uLng = driveState.userLng || 128.6306;
  const cw = latLngToWorld(viewCenter.lat, viewCenter.lng, z);
  const topLeftX = cw.wx - w / 2;
  const topLeftY = cw.wy - h / 2;
  const minTx = Math.floor(topLeftX / 256), maxTx = Math.floor((topLeftX + w) / 256);
  const minTy = Math.floor(topLeftY / 256), maxTy = Math.floor((topLeftY + h) / 256);

  const theme = driveState.mapTheme || "DARK";
  ctx.save();
  ctx.filter = theme === "DARK" ? "brightness(0.95) contrast(1.08)" : "none";
  for (let tx = minTx; tx <= maxTx; tx++) {
    for (let ty = minTy; ty <= maxTy; ty++) {
      const t = getOsmTile(z, tx, ty, theme);
      if (t.loaded) ctx.drawImage(t.img, tx * 256 - topLeftX, ty * 256 - topLeftY, 256, 256);
    }
  }
  ctx.restore();

  // Layer 2: 대구교통센터 공식 실시간 교통소통 WMS (원활=초록 / 서행=노랑 / 정체=빨강)
  if (driveState.showTraffic !== false) {
    ctx.save();
    ctx.globalAlpha = theme === "DARK" ? 0.92 : 0.88;
    for (let tx = minTx; tx <= maxTx; tx++) {
      for (let ty = minTy; ty <= maxTy; ty++) {
        const wt = getDaeguTrafficTile(z, tx, ty);
        if (wt && wt.loaded) {
          ctx.drawImage(wt.img, tx * 256 - topLeftX, ty * 256 - topLeftY, 256, 256);
        }
      }
    }
    ctx.restore();
  }

  const proj = (lat, lng) => {
    const p = latLngToWorld(lat, lng, z);
    return { x: p.wx - topLeftX, y: p.wy - topLeftY };
  };

  // Layer 3: OSRM 주행 경로선 (어두운 외곽선 + 시안 발광 코어)
  if (driveState.route && driveState.route.length >= 2) {
    ctx.save();
    ctx.lineJoin = "round";
    ctx.lineCap = "round";
    ctx.beginPath();
    driveState.route.forEach((pt, idx) => {
      const p = proj(pt.lat, pt.lng);
      if (idx === 0) ctx.moveTo(p.x, p.y); else ctx.lineTo(p.x, p.y);
    });
    ctx.strokeStyle = "rgba(5, 12, 20, 0.88)";
    ctx.lineWidth = 10;
    ctx.stroke();
    ctx.strokeStyle = "#00f5ff";
    ctx.lineWidth = 4.5;
    ctx.stroke();
    ctx.restore();
  }

  // Layer 3.5: 내 위치 중심 반경 N km(기본 3km) 레이더 원
  const me = proj(uLat, uLng);
  const radKm = Number(driveState.nearbyRadiusKm || 3);
  if (driveState.nearbyEnabled !== false && radKm > 0) {
    const metersPerPx = (156543.03392 * Math.cos((uLat * Math.PI) / 180)) / (1 << z);
    const radiusPx = (radKm * 1000) / Math.max(0.1, metersPerPx);
    if (radiusPx >= 14 && radiusPx <= 3000) {
      ctx.save();
      ctx.beginPath();
      ctx.arc(me.x, me.y, radiusPx, 0, Math.PI * 2);
      ctx.fillStyle = "rgba(0, 245, 255, 0.05)";
      ctx.fill();
      ctx.setLineDash([8, 6]);
      ctx.strokeStyle = "rgba(0, 245, 255, 0.72)";
      ctx.lineWidth = 2;
      ctx.stroke();
      ctx.setLineDash([]);
      ctx.font = "bold 11px sans-serif";
      ctx.fillStyle = "#00f5ff";
      ctx.fillText("반경 " + radKm + "km", me.x - 24, me.y - radiusPx - 6);
      ctx.restore();
    }
  }

  const distKmJs = (lat1, lng1, lat2, lng2) => {
    const R = 6371;
    const dLat = ((lat2 - lat1) * Math.PI) / 180;
    const dLng = ((lng2 - lng1) * Math.PI) / 180;
    const a = Math.sin(dLat / 2) ** 2 + Math.cos((lat1 * Math.PI) / 180) * Math.cos((lat2 * Math.PI) / 180) * Math.sin(dLng / 2) ** 2;
    return R * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(Math.max(0, 1 - a)));
  };

  const pinPulse = (Math.sin(Date.now() / 260) + 1) / 2;
  for (const inc of (driveState.incidents || [])) {
    const p = proj(inc.lat, inc.lng);
    const dKm = distKmJs(uLat, uLng, inc.lat, inc.lng);
    const inRadius = driveState.nearbyEnabled === false || dKm <= radKm;
    const cat = String(inc.category || "");
    const det = String(inc.detail || inc.title || "");
    const isAcc = cat.includes("사고") || cat.includes("통제") || det.includes("사고") || det.includes("통제");
    const isCong = cat.includes("정체") || cat.includes("급증") || cat.includes("CONGESTION") || cat.includes("SURGE");
    const pinColor = isAcc ? "#e10600" : (isCong ? "#ff8c00" : "#f5b800");
    const badge = isAcc ? "사고·통제" : (cat.includes("급증") ? "급증" : (isCong ? "정체" : "공사"));

    ctx.save();
    ctx.globalAlpha = inRadius ? 1.0 : 0.42;

    // 발광 레이더 링 (반경 내 이벤트만 펄스 강조)
    if (inRadius) {
      ctx.save();
      ctx.beginPath();
      ctx.arc(p.x, p.y, 12 + pinPulse * 14, 0, Math.PI * 2);
      ctx.strokeStyle = pinColor;
      ctx.globalAlpha = 0.25 + (1 - pinPulse) * 0.55;
      ctx.lineWidth = 2.5;
      ctx.stroke();
      ctx.restore();
    }

    // 핀포인트 물방울 마커
    ctx.save();
    ctx.translate(p.x, p.y);
    ctx.fillStyle = pinColor;
    ctx.strokeStyle = "#ffffff";
    ctx.lineWidth = 2.2;
    ctx.beginPath();
    ctx.moveTo(0, 0);
    ctx.bezierCurveTo(-11, -12, -12, -26, 0, -26);
    ctx.bezierCurveTo(12, -26, 11, -12, 0, 0);
    ctx.closePath();
    ctx.fill();
    ctx.stroke();
    ctx.fillStyle = "#ffffff";
    ctx.beginPath();
    ctx.arc(0, -16, 4.2, 0, Math.PI * 2);
    ctx.fill();
    ctx.restore();

    // 라벨 박스 ([유형] 지점명 · 거리/속도)
    const meta = dKm.toFixed(1) + "km" + (inc.severity ? " · " + inc.severity : "");
    const label = "[" + badge + "] " + (inc.title || "지점").slice(0, 14) + " (" + meta + ")";
    ctx.font = "bold 11px sans-serif";
    const tw = ctx.measureText(label).width;
    const lx = p.x + 14;
    const ly = p.y - 24;
    ctx.fillStyle = "rgba(11, 14, 19, 0.88)";
    ctx.fillRect(lx - 4, ly - 12, tw + 10, 18);
    ctx.strokeStyle = pinColor;
    ctx.lineWidth = 1.2;
    ctx.strokeRect(lx - 4, ly - 12, tw + 10, 18);
    ctx.fillStyle = "#ffffff";
    ctx.fillText(label, lx + 1, ly + 1);
    ctx.restore();
  }

  const pulse = (Math.sin(Date.now() / 220) + 1) / 2;
  const haloR = 20 + pulse * 22;
  const g = ctx.createRadialGradient(me.x, me.y, 4, me.x, me.y, haloR);
  g.addColorStop(0, "rgba(0, 245, 255, 0.98)");
  g.addColorStop(0.45, "rgba(0, 230, 255, " + (0.45 + pulse * 0.4).toFixed(2) + ")");
  g.addColorStop(1, "rgba(0, 194, 209, 0)");
  ctx.fillStyle = g;
  ctx.beginPath(); ctx.arc(me.x, me.y, haloR, 0, Math.PI * 2); ctx.fill();

  const rad = ((driveState.bearingDeg || 0) * Math.PI) / 180;
  ctx.save();
  ctx.translate(me.x, me.y);
  ctx.rotate(rad);
  if (driveState.pointerStyle === "CAR") {
    ctx.fillStyle = "#00f5ff";
    ctx.strokeStyle = "#ffffff";
    ctx.lineWidth = 2;
    ctx.fillRect(-9, -15, 18, 30);
    ctx.strokeRect(-9, -15, 18, 30);
    ctx.fillStyle = "#ffe66d";
    ctx.beginPath(); ctx.moveTo(0, -21); ctx.lineTo(5, -15); ctx.lineTo(-5, -15); ctx.closePath(); ctx.fill();
  } else {
    ctx.beginPath();
    ctx.moveTo(0, -17);
    ctx.lineTo(13, 14);
    ctx.lineTo(0, 8);
    ctx.lineTo(-13, 14);
    ctx.closePath();
    ctx.fillStyle = "#00f5ff";
    ctx.fill();
    ctx.strokeStyle = "#ffffff";
    ctx.lineWidth = 2.8;
    ctx.stroke();
  }
  ctx.restore();

  canvasAnimId = requestAnimationFrame(drawOsmCanvas);
}

function startFallbackCanvas(diagMsg) {
  if (diagMsg) window.AndroidMapBridge?.onMapDiagnostic?.(diagMsg);
  window.AndroidMapBridge?.onMapEngineReady?.("TILE");
  document.getElementById("gmap").style.display = "none";
  const cv = document.getElementById("tileCanvas");
  cv.style.display = "block";
  if (canvasStarted) return;
  canvasStarted = true;

  cv.addEventListener("pointerdown", (e) => {
    if (pinchStartDist !== null) return;
    dragActive = true;
    dragPrev = { x: e.clientX, y: e.clientY };
  });
  cv.addEventListener("pointermove", (e) => {
    if (!dragActive || !dragPrev || pinchStartDist !== null) return;
    const dx = e.clientX - dragPrev.x, dy = e.clientY - dragPrev.y;
    dragPrev = { x: e.clientX, y: e.clientY };
    if (Math.abs(dx) + Math.abs(dy) < 2) return;
    window.AndroidMapBridge?.onUserDrag?.();
    const scale = 256 * (1 << tileZoom);
    const cw = latLngToWorld(viewCenter.lat, viewCenter.lng, tileZoom);
    const nx = cw.wx - dx, ny = cw.wy - dy;
    const nLng = (nx / scale) * 360 - 180;
    const n = Math.PI - (2 * Math.PI * ny) / scale;
    const nLat = (180 / Math.PI) * Math.atan(0.5 * (Math.exp(n) - Math.exp(-n)));
    viewCenter = { lat: nLat, lng: nLng };
  });
  cv.addEventListener("pointerup", () => { dragActive = false; dragPrev = null; });
  cv.addEventListener("pointercancel", () => { dragActive = false; dragPrev = null; });
  cv.addEventListener("touchstart", (e) => {
    if (e.touches && e.touches.length === 2) {
      dragActive = false;
      const dx = e.touches[0].clientX - e.touches[1].clientX;
      const dy = e.touches[0].clientY - e.touches[1].clientY;
      pinchStartDist = Math.hypot(dx, dy);
      pinchStartZoom = tileZoom;
    }
  }, { passive: true });
  cv.addEventListener("touchmove", (e) => {
    if (e.touches && e.touches.length === 2 && pinchStartDist) {
      const dx = e.touches[0].clientX - e.touches[1].clientX;
      const dy = e.touches[0].clientY - e.touches[1].clientY;
      const ratio = Math.hypot(dx, dy) / Math.max(10, pinchStartDist);
      tileZoom = Math.max(11, Math.min(18, Math.round(pinchStartZoom + Math.log2(ratio))));
    }
  }, { passive: true });
  cv.addEventListener("touchend", (e) => {
    if (!e.touches || e.touches.length < 2) pinchStartDist = null;
  });
  canvasAnimId = requestAnimationFrame(drawOsmCanvas);
}

function syncGoogleMap() {
  if (!gmap || !window.google?.maps) return;
  const c = { lat: driveState.userLat || 35.8589, lng: driveState.userLng || 128.6306 };
  if (driveState.viewMode !== lastGMode) {
    lastGMode = driveState.viewMode || "NAVI";
    if (lastGMode === "MAP") {
      try { gmap.setTilt(0); gmap.setHeading(0); } catch {}
      gmap.setZoom(13);
    } else {
      try { gmap.setTilt(45); gmap.setHeading(driveState.bearingDeg || 0); } catch {}
      gmap.setZoom(17);
    }
  }
  if ((driveState.fitSeq || 0) > lastFitSeq) {
    lastFitSeq = driveState.fitSeq;
    const pts = driveState.route || [];
    if (pts.length >= 2) {
      const bounds = new google.maps.LatLngBounds();
      pts.forEach(p => bounds.extend({ lat: p.lat, lng: p.lng }));
      bounds.extend(c);
      gmap.fitBounds(bounds, 64);
    }
  } else if (driveState.focusLat != null && driveState.focusLng != null) {
    gmap.panTo({ lat: driveState.focusLat, lng: driveState.focusLng });
  } else if (driveState.autoFollow !== false) {
    gmap.panTo(c);
    if ((driveState.viewMode || "NAVI") === "NAVI") {
      try { gmap.setHeading(Math.round(driveState.bearingDeg || 0)); } catch {}
    }
  }
  if (gPoly) gPoly.setMap(null);
  if (driveState.route && driveState.route.length >= 2) {
    gPoly = new google.maps.Polyline({
      path: driveState.route,
      strokeColor: "#00c2d1",
      strokeWeight: 6,
      map: gmap
    });
  }
  gIncMarkers.forEach(m => m.setMap(null));
  gIncMarkers = (driveState.incidents || []).map(inc => {
    const cat = String(inc.category || "");
    const isAcc = cat.includes("사고") || cat.includes("통제");
    const isCong = cat.includes("정체") || cat.includes("급증");
    const fillColor = isAcc ? "#e10600" : (isCong ? "#ff8c00" : "#f5b800");
    return new google.maps.Marker({
      position: { lat: inc.lat, lng: inc.lng },
      title: "[" + (cat || "이벤트") + "] " + (inc.detail || inc.title || "지점"),
      icon: {
        path: google.maps.SymbolPath.CIRCLE,
        scale: 9,
        fillColor,
        fillOpacity: 0.95,
        strokeColor: "#ffffff",
        strokeWeight: 2,
      },
      map: gmap
    });
  });
  if (gUserOverlay) gUserOverlay.updatePos(c, driveState.pointerStyle || "ARROW", driveState.bearingDeg || 0);
}

function syncInAppMap() {
  const frame = document.getElementById("gmapEmbed");
  if (frame) frame.style.display = "none";
  if (!GOOGLE_KEY) {
    startFallbackCanvas("대구교통센터 실시간 교통지도(원활·서행·정체) 활성");
  }
}

window.updateDriveState = function(next) {
  if (next) driveState = next;
  if (GOOGLE_KEY && window.google?.maps && gmap) {
    syncGoogleMap();
  } else if (!GOOGLE_KEY) {
    syncInAppMap();
  }
};

window.gm_authFailure = function() {
  startFallbackCanvas("Google Maps 키 인증/도메인(Referer) 오류 발생 — 도로타일 지도로 자동 전환됨");
};

if (GOOGLE_KEY) {
  const sdkWatchdog = setTimeout(() => {
    if (!gmap) startFallbackCanvas("Google Maps SDK 응답 지연(3초) — 도로타일 지도로 자동 전환됨");
  }, 3000);
  window.__initGMap = function() {
    clearTimeout(sdkWatchdog);
    document.getElementById("tileCanvas").style.display = "none";
    const el = document.getElementById("gmap");
    el.style.display = "block";
    gmap = new google.maps.Map(el, {
      center: { lat: driveState.userLat || 35.8589, lng: driveState.userLng || 128.6306 },
      zoom: 17,
      tilt: 45,
      gestureHandling: "greedy",
      disableDefaultUI: false,
      zoomControl: true,
      rotateControl: true,
      mapTypeControl: false,
      streetViewControl: false
    });
    new google.maps.TrafficLayer().setMap(gmap);
    gmap.addListener("dragstart", () => { window.AndroidMapBridge?.onUserDrag?.(); });

    class BeaconOverlay extends google.maps.OverlayView {
      constructor(pos) { super(); this.pos = pos; this.style = "ARROW"; this.deg = 0; this.div = null; }
      onAdd() {
        const d = document.createElement("div");
        d.className = "beacon-wrap";
        d.innerHTML = buildPointerSvg(this.style, this.deg);
        this.div = d;
        this.getPanes().overlayMouseTarget.appendChild(d);
      }
      draw() {
        if (!this.div) return;
        const p = this.getProjection()?.fromLatLngToDivPixel(new google.maps.LatLng(this.pos.lat, this.pos.lng));
        if (p) { this.div.style.left = p.x + "px"; this.div.style.top = p.y + "px"; }
      }
      updatePos(next, style, deg) {
        this.pos = next;
        if (this.div && (this.style !== style || Math.abs(this.deg - deg) >= 3)) {
          this.style = style; this.deg = deg;
          this.div.innerHTML = buildPointerSvg(style, deg);
        }
        this.draw();
      }
    }
    gUserOverlay = new BeaconOverlay({ lat: driveState.userLat || 35.8589, lng: driveState.userLng || 128.6306 });
    gUserOverlay.setMap(gmap);
    setTimeout(() => { try { google.maps.event.trigger(gmap, "resize"); } catch {} }, 150);
    window.addEventListener("resize", () => { try { google.maps.event.trigger(gmap, "resize"); } catch {} });
    window.AndroidMapBridge?.onMapEngineReady?.("GOOGLE");
    syncGoogleMap();
  };
  const s = document.createElement("script");
  s.src = "https://maps.googleapis.com/maps/api/js?key=" + encodeURIComponent(GOOGLE_KEY) + "&language=ko&callback=__initGMap";
  s.onerror = () => {
    clearTimeout(sdkWatchdog);
    startFallbackCanvas("Google Maps 스크립트 네트워크 로드 실패 — 도로타일 지도 전환됨");
  };
  document.head.appendChild(s);
} else {
  startFallbackCanvas("T-800 실시간 HUD 도로타일 지도 활성");
}
</script>
</body>
</html>
    """.trimIndent()
}
