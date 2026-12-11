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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.daegu.trafficalert.data.ActiveNavigationSession
import com.daegu.trafficalert.data.CachedAlertEntity
import com.daegu.trafficalert.domain.DaeguRoutePresets
import com.daegu.trafficalert.domain.RouteDashboardSnapshot
import com.daegu.trafficalert.domain.TrafficGrade
import com.daegu.trafficalert.domain.WaypointLatLng
import com.daegu.trafficalert.navigation.NaviLauncher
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
    googleMapsKey: String = "",
    onRefreshLive: () -> Unit,
    onStopNavigation: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var selectedRoute by remember { mutableStateOf(snapshot?.recommendedRouteType ?: "PRIMARY_A") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var dismissedCardIds by remember { mutableStateOf(setOf<String>()) }
    var autoFollow by remember { mutableStateOf(true) }
    var viewMode by remember { mutableStateOf("NAVI") }
    var pointerStyle by remember { mutableStateOf("ARROW") }
    var focusedLatLng by remember { mutableStateOf<WaypointLatLng?>(null) }
    var fitRouteSeq by remember { mutableIntStateOf(0) }
    var useGoogleEmbed by remember { mutableStateOf(false) }
    var cardPaused by remember { mutableStateOf(false) }
    var mapDiagnostic by remember(googleMapsKey, useGoogleEmbed) {
        mutableStateOf(
            when {
                googleMapsKey.isNotBlank() -> "Google Maps + TrafficLayer 로딩 중..."
                useGoogleEmbed -> "구글 지도 웹 뷰 로딩 중 (턴바이턴은 하단 [구글맵 내비])"
                else -> "T-800 실시간 HUD 도로 지도 · 하단 [구글맵 내비]로 바로 길안내"
            }
        )
    }
    var activeMapEngine by remember { mutableStateOf(if (googleMapsKey.isBlank()) "HUD_TILE" else "LOADING") }

    var hasLocationPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        )
    }
    var userLatLng by remember { mutableStateOf<WaypointLatLng?>(null) }
    var userSpeedKmh by remember { mutableStateOf<Int?>(null) }
    var userBearingDeg by remember { mutableStateOf(0f) }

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

    // 운행 중 20초마다 도로 이벤트 및 실시간 소통 스크래핑·갱신
    LaunchedEffect(snapshot?.profileId, activeNav?.profileId) {
        while (true) {
            delay(20_000)
            onRefreshLive()
        }
    }

    @SuppressLint("MissingPermission")
    DisposableEffect(hasLocationPermission) {
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                userLatLng = WaypointLatLng(location.latitude, location.longitude)
                userSpeedKmh = if (location.hasSpeed()) (location.speed * 3.6f).roundToInt() else null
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
                    manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 4f, listener)
                }
                if (manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                    manager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 3500L, 8f, listener)
                }
            }
        }

        onDispose {
            if (manager != null) {
                runCatching { manager.removeUpdates(listener) }
            }
        }
    }

    val preset = remember(snapshot?.summaryOneLine) {
        DaeguRoutePresets.findByArea(snapshot?.summaryOneLine ?: "수성구")
    }
    val routeAPoints = remember(activeNav, preset) {
        if (activeNav != null && activeNav.routeAWaypoints.size >= 2) activeNav.routeAWaypoints
        else preset.routeAWaypoints
    }
    val routeBPoints = remember(activeNav, preset) {
        if (activeNav != null && activeNav.routeBWaypoints.size >= 2) activeNav.routeBWaypoints
        else preset.routeBWaypoints
    }

    // 우측 상단 플로팅 알람 카드용 이벤트 목록 조합 (최근 30분 이내 실측 이벤트만 표시, 최대 3개)
    val refPos = userLatLng ?: DEFAULT_DAEGU
    val freshAlerts = remember(recentAlerts) {
        val nowMs = System.currentTimeMillis()
        val isoFmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
        recentAlerts.filter { al ->
            val ts = runCatching { isoFmt.parse(al.evaluatedAt)?.time }.getOrNull() ?: 0L
            (nowMs - ts) in 0L..(30L * 60L * 1000L)
        }
    }
    val eventCards = remember(activeNav?.incidents, freshAlerts, snapshot?.summaryOneLine, snapshot?.grade, dismissedCardIds, refPos) {
        val list = mutableListOf<MapEventCardItem>()
        freshAlerts.take(3).forEach { al ->
            val g = TrafficGrade.fromRaw(al.grade)
            val color = when {
                al.alertType.contains("CONGESTION") || g == TrafficGrade.WARNING -> Color(0xFFFF8C00)
                g == TrafficGrade.DANGER -> Color(0xFFE10600)
                else -> Color(0xFFF5B800)
            }
            val badge = when {
                al.alertType.contains("CONGESTION") -> "급정체"
                g == TrafficGrade.DANGER -> "사고·통제"
                else -> "공사·통제"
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
                    occurredLabel = al.evaluatedAt.takeLast(8).take(5).ifBlank { "방금" },
                )
            )
        }
        activeNav?.incidents?.forEachIndexed { idx, inc ->
            val cat = inc.category.uppercase()
            val isAcc = cat == "ACCIDENT" || inc.title.contains("사고")
            val isSurge = cat == "CONGESTION" || cat == "TRAFFIC_SURGE"
            val color = when {
                isAcc -> Color(0xFFE10600)
                isSurge -> Color(0xFFFF8C00)
                else -> Color(0xFFF5B800)
            }
            val badge = when {
                isAcc -> "사고"
                isSurge -> "급정체"
                else -> "공사·통제"
            }
            val sourceTag = buildString {
                append(inc.sourceName.ifBlank { "대구교통센터" })
                if (inc.timeRange.isNotBlank()) append(" ${inc.timeRange}")
            }
            list.add(
                MapEventCardItem(
                    id = "inc_${idx}_${inc.locationText}",
                    badge = "$badge · ${inc.severity.ifBlank { "실측" }}",
                    title = inc.locationText.ifBlank { "대구 구간 이벤트" },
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
                    badge = "급정체",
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
        list.filterNot { dismissedCardIds.contains(it.id) }.take(3)
    }

    // 가장 오래된 카드 8초 후 자동 닫힘 (카드 터치 중에는 타이머 일시 정지)
    val headCardId = eventCards.firstOrNull()?.id
    LaunchedEffect(headCardId, cardPaused) {
        if (headCardId == null || cardPaused) return@LaunchedEffect
        delay(8000)
        dismissedCardIds = dismissedCardIds + headCardId
    }

    // WebView 지도에 경로·위치·이벤트 실시간 동기화
    LaunchedEffect(webViewRef, userLatLng, userSpeedKmh, userBearingDeg, selectedRoute, routeAPoints, routeBPoints, activeNav?.incidents, autoFollow, focusedLatLng, viewMode, pointerStyle, fitRouteSeq, useGoogleEmbed) {
        val wv = webViewRef ?: return@LaunchedEffect
        val activePts = if (selectedRoute == "ALT_B") routeBPoints else routeAPoints
        val u = userLatLng ?: activePts.firstOrNull() ?: DEFAULT_DAEGU
        val destPt = activePts.lastOrNull() ?: WaypointLatLng(35.9080, 128.5830)
        val stateJson = JSONObject().apply {
            put("route", JSONArray().apply {
                activePts.forEach { pt ->
                    put(JSONObject().apply { put("lat", pt.lat); put("lng", pt.lng) })
                }
            })
            put("userLat", u.lat)
            put("userLng", u.lng)
            put("destLat", destPt.lat)
            put("destLng", destPt.lng)
            put("hasGps", userLatLng != null)
            put("speedKmh", userSpeedKmh ?: 0)
            put("bearingDeg", userBearingDeg)
            put("autoFollow", autoFollow)
            put("viewMode", viewMode)
            put("pointerStyle", pointerStyle)
            put("fitSeq", fitRouteSeq)
            put("useGoogleEmbed", useGoogleEmbed)
            if (focusedLatLng != null) {
                put("focusLat", focusedLatLng?.lat)
                put("focusLng", focusedLatLng?.lng)
            }
            put("incidents", JSONArray().apply {
                activeNav?.incidents?.forEach { inc ->
                    if (inc.lat != null && inc.lng != null) {
                        put(JSONObject().apply {
                            put("lat", inc.lat)
                            put("lng", inc.lng)
                            put("title", inc.locationText.ifBlank { inc.title })
                            put("detail", inc.title)
                            put("category", inc.category)
                            put("severity", inc.severity)
                            put("sourceName", inc.sourceName)
                            put("timeRange", inc.timeRange)
                        })
                    }
                }
                val sLat = snapshot?.incidentLat
                val sLng = snapshot?.incidentLng
                if (sLat != null && sLng != null) {
                    put(JSONObject().apply {
                        put("lat", sLat)
                        put("lng", sLng)
                        put("title", snapshot.incidentLocation ?: snapshot.incidentTitle ?: "돌발")
                        put("detail", snapshot.incidentTitle ?: "")
                        put("category", "돌발")
                        put("severity", "")
                        put("sourceName", "대구교통센터")
                        put("timeRange", snapshot.updatedAtLabel)
                    })
                }
            })
        }
        wv.evaluateJavascript("window.updateDriveState && window.updateDriveState($stateJson);", null)
    }

    val pulseTransition = rememberInfiniteTransition(label = "cardPulse")
    val cardBorderAlpha by pulseTransition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "cardAlpha",
    )

    val mapHtml = remember(googleMapsKey) { buildDrivingMapHtml(googleMapsKey) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(T800Colors.BgPrimary),
    ) {
        // 1) 전체 화면 실시간 이동 지도
        // - 기본값(HUD지도): 실시간 도로 타일 + OSRM 실제 경로 + 회전 발광 GPS 포인터가 즉시 뜸
        // - [구글웹] 전환 시: GPS 틱마다 리로드되지 않도록 경로 시작/도착점 고정 URL로 1회 로드
        val activePtsNow = if (selectedRoute == "ALT_B") routeBPoints else routeAPoints
        val startPtFixed = activePtsNow.firstOrNull() ?: DEFAULT_DAEGU
        val endPtNow = activePtsNow.lastOrNull() ?: WaypointLatLng(35.9080, 128.5830)
        val directGoogleMapsUrl = remember(startPtFixed, endPtNow) {
            "https://www.google.com/maps/dir/?api=1" +
                "&origin=${"%.5f".format(startPtFixed.lat)},${"%.5f".format(startPtFixed.lng)}" +
                "&destination=${"%.5f".format(endPtNow.lat)},${"%.5f".format(endPtNow.lng)}" +
                "&travelmode=driving&hl=ko"
        }

        if (googleMapsKey.isBlank() && useGoogleEmbed) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView.setWebContentsDebuggingEnabled(true)
                    WebView(ctx).apply {
                        setLayerType(View.LAYER_TYPE_HARDWARE, null)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.setGeolocationEnabled(true)
                        settings.loadsImagesAutomatically = true
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                        settings.userAgentString =
                            "Mozilla/5.0 (Linux; Android 14; SM-S918N) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
                        webChromeClient = object : WebChromeClient() {
                            override fun onGeolocationPermissionsShowPrompt(
                                origin: String?,
                                callback: GeolocationPermissions.Callback?,
                            ) {
                                callback?.invoke(origin, hasLocationPermission, false)
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val u = request?.url?.toString().orEmpty()
                                // intent://, geo:, market:// 외부 앱 강제 전환을 막아 앱 내부에서 구글 지도가 계속 열리게 유지
                                return !(u.startsWith("http://") || u.startsWith("https://"))
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                activeMapEngine = "GOOGLE_WEB"
                                mapDiagnostic = "구글 지도 활성화됨 (실시간 회전 포인터는 하단 [HUD지도] 전환)"
                            }
                        }
                        tag = directGoogleMapsUrl
                        loadUrl(directGoogleMapsUrl)
                    }
                },
                update = { wv ->
                    if ((wv.tag as? String) != directGoogleMapsUrl) {
                        wv.tag = directGoogleMapsUrl
                        wv.loadUrl(directGoogleMapsUrl)
                    }
                },
            )
        } else {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView.setWebContentsDebuggingEnabled(true)
                    WebView(ctx).apply {
                        setLayerType(View.LAYER_TYPE_HARDWARE, null)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.setGeolocationEnabled(true)
                        settings.loadsImagesAutomatically = true
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                        addJavascriptInterface(
                            AndroidMapJsBridge(
                                onDrag = { autoFollow = false },
                                onDiagnostic = { msg -> mapDiagnostic = msg },
                                onEngineReady = { eng ->
                                    activeMapEngine = eng
                                    mapDiagnostic = when (eng) {
                                        "GOOGLE" -> "Google Maps + TrafficLayer 정상 구동 중"
                                        else -> "T-800 실시간 HUD 도로타일 지도 구동 중"
                                    }
                                },
                            ),
                            "AndroidMapBridge",
                        )
                        webChromeClient = object : WebChromeClient() {
                            override fun onGeolocationPermissionsShowPrompt(
                                origin: String?,
                                callback: GeolocationPermissions.Callback?,
                            ) {
                                callback?.invoke(origin, hasLocationPermission, false)
                            }

                            override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                                val msg = cm?.message().orEmpty()
                                if (cm?.messageLevel() == ConsoleMessage.MessageLevel.ERROR && msg.isNotBlank()) {
                                    if (msg.contains("RefererNotAllowedMapError")) {
                                        mapDiagnostic = "Google Maps 도메인 제한(RefererNotAllowedMapError) — 콘솔 허용 또는 도로타일 사용 중"
                                    } else if (msg.contains("InvalidKeyMapError")) {
                                        mapDiagnostic = "Google Maps 키 오류(InvalidKeyMapError) — API 키 확인 필요"
                                    } else if (msg.contains("BillingNotEnabledMapError")) {
                                        mapDiagnostic = "Google Cloud 결제 미활성(BillingNotEnabledMapError) — 도로타일 폴백 중"
                                    } else if (msg.contains("Google Maps", ignoreCase = true)) {
                                        mapDiagnostic = "Google Maps 콘솔: ${msg.take(72)}"
                                    }
                                }
                                return super.onConsoleMessage(cm)
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                webViewRef = view
                            }
                        }
                        tag = googleMapsKey
                        loadDataWithBaseURL("https://localhost/", mapHtml, "text/html", "UTF-8", null)
                    }
                },
                update = { wv ->
                    if ((wv.tag as? String) != googleMapsKey) {
                        wv.tag = googleMapsKey
                        wv.loadDataWithBaseURL("https://localhost/", buildDrivingMapHtml(googleMapsKey), "text/html", "UTF-8", null)
                    }
                },
            )
        }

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
                text = "${snapshot?.routeAEstimatedMin ?: activeNav?.estimatedMin ?: 25}분 예상${if ((snapshot?.deltaMin ?: 0) > 0) " (+${snapshot?.deltaMin}분)" else ""}",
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
                        .border(1.dp, T800Colors.BorderMetal, RectangleShape)
                        .clickable { onBack() }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            val diagColor = when {
                !hasLocationPermission -> T800Colors.HudDanger
                activeMapEngine == "GOOGLE" -> T800Colors.HudCyan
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

        // 3) 우측 상단: 최대 3개 플로팅 알림 카드 스택 (사고=빨강, 급정체=주황, 공사·통제=노랑)
        if (eventCards.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .widthIn(max = 225.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                eventCards.forEach { card ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xEB101620))
                            .border(2.dp, card.accentColor.copy(alpha = cardBorderAlpha), RectangleShape)
                            .clickable {
                                if (card.lat != null && card.lng != null) {
                                    autoFollow = false
                                    focusedLatLng = WaypointLatLng(card.lat, card.lng)
                                } else {
                                    cardPaused = !cardPaused
                                }
                            }
                            .padding(9.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = card.badge,
                                color = card.accentColor,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "${card.occurredLabel}${card.distanceKm?.let { " · ${it}km" } ?: ""}",
                                color = T800Colors.TextMuted,
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Text(
                                text = "✕",
                                color = T800Colors.TextMuted,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.clickable {
                                    dismissedCardIds = dismissedCardIds + card.id
                                },
                            )
                        }
                        Text(
                            text = card.title,
                            color = T800Colors.TextPrimary,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = card.message,
                            color = Color(0xFFDCE4EF),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }

        // 내 위치로 복귀 플로팅 버튼 (지도 드래그 또는 이벤트 포커스 시 노출)
        if (!autoFollow) {
            Button(
                onClick = {
                    autoFollow = true
                    focusedLatLng = null
                },
                shape = RectangleShape,
                colors = ButtonDefaults.buttonColors(containerColor = T800Colors.HudCyan),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, bottom = 110.dp),
            ) {
                Text("내 위치로 복귀", color = T800Colors.BgPrimary, fontWeight = FontWeight.Bold)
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
                        "내 위치 수신 중 (${"%.4f".format(it.lat)}, ${"%.4f".format(it.lng)}$sp)"
                    } ?: if (hasLocationPermission) "GPS 위치 수신 대기 중..." else "위치 권한 허용 필요",
                    color = if (userLatLng != null) T800Colors.HudCyan else T800Colors.HudAmber,
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = if (useGoogleEmbed) "구글웹" else "HUD지도",
                        color = if (useGoogleEmbed) T800Colors.BgPrimary else T800Colors.HudCyan,
                        modifier = Modifier
                            .background(if (useGoogleEmbed) T800Colors.HudCyan else T800Colors.BgPrimary)
                            .border(1.dp, T800Colors.HudCyan, RectangleShape)
                            .clickable { useGoogleEmbed = !useGoogleEmbed }
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                    Text(
                        text = "전체경로",
                        color = T800Colors.HudAmber,
                        modifier = Modifier
                            .border(1.dp, T800Colors.HudAmber, RectangleShape)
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
                            .border(1.dp, T800Colors.BorderMetal, RectangleShape)
                            .clickable { pointerStyle = if (pointerStyle == "ARROW") "CAR" else "ARROW" }
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                    Text(
                        text = if (selectedRoute == "PRIMARY_A") "[A]" else "A",
                        color = if (selectedRoute == "PRIMARY_A") T800Colors.HudCyan else T800Colors.TextMuted,
                        modifier = Modifier
                            .border(1.dp, T800Colors.BorderMetal, RectangleShape)
                            .clickable { selectedRoute = "PRIMARY_A" }
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                    Text(
                        text = if (selectedRoute == "ALT_B") "[B]" else "B",
                        color = if (selectedRoute == "ALT_B") T800Colors.HudCyan else T800Colors.TextMuted,
                        modifier = Modifier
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
let driveState = { route: [], incidents: [], userLat: 35.8589, userLng: 128.6306, destLat: 35.9080, destLng: 128.5830, hasGps: false, speedKmh: 0, autoFollow: true, viewMode: "NAVI", pointerStyle: "ARROW", fitSeq: 0, useGoogleEmbed: true };
let lastEmbedUrl = "";
let viewCenter = { lat: 35.8589, lng: 128.6306 };
let dragActive = false, dragPrev = null, pinchStartDist = null, pinchStartZoom = 16;
let tileZoom = 16, lastFitSeq = 0, lastModeTile = "NAVI", canvasStarted = false, canvasAnimId = null;
const tileCache = new Map();
let gmap = null, gPoly = null, gIncMarkers = [], gUserOverlay = null, lastGMode = "NAVI";

function buildPointerSvg(style, deg) {
  const r = Math.round(deg || 0);
  const g = style === "CAR"
    ? '<g transform="rotate(' + r + ' 26 26)"><rect x="17" y="12" width="18" height="28" rx="5" fill="#00f5ff" stroke="#ffffff" stroke-width="2"/><polygon points="26,6 31,12 21,12" fill="#ffe66d"/></g>'
    : '<g transform="rotate(' + r + ' 26 26)"><polygon points="26,7 38,37 26,31 14,37" fill="#00f5ff" stroke="#ffffff" stroke-width="2.5" stroke-linejoin="round"/></g>';
  return '<svg width="52" height="52" viewBox="0 0 52 52"><circle class="beacon-halo" cx="26" cy="26" r="14"/>' + g + '</svg>';
}

function getOsmTile(z, x, y) {
  const k = z + "/" + x + "/" + y;
  if (tileCache.has(k)) return tileCache.get(k);
  const img = new Image();
  const rec = { img, loaded: false, triedOsm: false };
  img.onload = () => { rec.loaded = true; };
  img.onerror = () => {
    if (!rec.triedOsm) {
      rec.triedOsm = true;
      img.src = "https://tile.openstreetmap.org/" + z + "/" + x + "/" + y + ".png";
    }
  };
  img.src = "https://a.basemaps.cartocdn.com/dark_all/" + z + "/" + x + "/" + y + ".png";
  tileCache.set(k, rec);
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

  ctx.save();
  ctx.filter = "brightness(1.05) contrast(1.06)";
  for (let tx = minTx; tx <= maxTx; tx++) {
    for (let ty = minTy; ty <= maxTy; ty++) {
      const t = getOsmTile(z, tx, ty);
      if (t.loaded) ctx.drawImage(t.img, tx * 256 - topLeftX, ty * 256 - topLeftY, 256, 256);
    }
  }
  ctx.restore();

  const proj = (lat, lng) => {
    const p = latLngToWorld(lat, lng, z);
    return { x: p.wx - topLeftX, y: p.wy - topLeftY };
  };

  if (driveState.route && driveState.route.length >= 2) {
    ctx.save();
    ctx.strokeStyle = "#00c2d1";
    ctx.lineWidth = 7;
    ctx.beginPath();
    driveState.route.forEach((pt, idx) => {
      const p = proj(pt.lat, pt.lng);
      if (idx === 0) ctx.moveTo(p.x, p.y); else ctx.lineTo(p.x, p.y);
    });
    ctx.stroke();
    ctx.restore();
  }

  const pinPulse = (Math.sin(Date.now() / 260) + 1) / 2;
  for (const inc of (driveState.incidents || [])) {
    const p = proj(inc.lat, inc.lng);
    const cat = String(inc.category || "");
    const det = String(inc.detail || inc.title || "");
    const isAcc = cat.includes("사고") || cat.includes("통제") || det.includes("사고") || det.includes("통제");
    const isCong = cat.includes("정체") || cat.includes("급증") || cat.includes("CONGESTION") || cat.includes("SURGE");
    const pinColor = isAcc ? "#e10600" : (isCong ? "#ff8c00" : "#f5b800");
    const badge = isAcc ? "사고·통제" : (cat.includes("급증") ? "급증" : (isCong ? "정체" : "공사"));

    // 발광 레이더 링
    ctx.save();
    ctx.beginPath();
    ctx.arc(p.x, p.y, 12 + pinPulse * 14, 0, Math.PI * 2);
    ctx.strokeStyle = pinColor;
    ctx.globalAlpha = 0.25 + (1 - pinPulse) * 0.55;
    ctx.lineWidth = 2.5;
    ctx.stroke();
    ctx.restore();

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

    // 라벨 박스 ([유형] 지점명 · 시각/속도)
    const meta = inc.severity || inc.timeRange || "";
    const label = "[" + badge + "] " + (inc.title || "지점").slice(0, 16) + (meta ? " (" + meta + ")" : "");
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
  }

  const me = proj(uLat, uLng);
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

function syncGoogleEmbed() {
  const frame = document.getElementById("gmapEmbed");
  const cv = document.getElementById("tileCanvas");
  const gm = document.getElementById("gmap");
  if (!frame || !cv) return;
  if (!GOOGLE_KEY && driveState.useGoogleEmbed !== false) {
    const sLat = (driveState.userLat || 35.8589).toFixed(5);
    const sLng = (driveState.userLng || 128.6306).toFixed(5);
    const dLat = (driveState.destLat || 35.9080).toFixed(5);
    const dLng = (driveState.destLng || 128.5830).toFixed(5);
    const url = "https://maps.google.com/maps?saddr=" + sLat + "," + sLng + "&daddr=" + dLat + "," + dLng + "&dirflg=d&hl=ko&output=embed";
    if (url !== lastEmbedUrl) {
      lastEmbedUrl = url;
      frame.src = url;
    }
    gm.style.display = "none";
    cv.style.display = "none";
    frame.style.display = "block";
    window.AndroidMapBridge?.onMapEngineReady?.("GOOGLE_EMBED");
  } else if (!GOOGLE_KEY) {
    frame.style.display = "none";
    startFallbackCanvas("T-800 실시간 HUD 도로타일 지도 활성");
  }
}

window.updateDriveState = function(next) {
  if (next) driveState = next;
  if (GOOGLE_KEY && window.google?.maps && gmap) {
    syncGoogleMap();
  } else if (!GOOGLE_KEY) {
    syncGoogleEmbed();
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
