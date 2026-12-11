package com.daegu.trafficalert.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.daegu.trafficalert.BuildConfig
import com.daegu.trafficalert.data.ActiveNavigationSession
import com.daegu.trafficalert.data.CachedAlertEntity
import com.daegu.trafficalert.domain.DaeguRoutePresets
import com.daegu.trafficalert.domain.RouteDashboardSnapshot
import com.daegu.trafficalert.domain.TrafficGrade
import com.daegu.trafficalert.domain.WaypointLatLng
import com.daegu.trafficalert.navigation.NaviLauncher
import com.daegu.trafficalert.ui.theme.T800Colors
import com.daegu.trafficalert.ui.theme.T800HudPanel
import com.kakao.vectormap.KakaoMap
import com.kakao.vectormap.KakaoMapReadyCallback
import com.kakao.vectormap.LatLng
import com.kakao.vectormap.MapLifeCycleCallback
import com.kakao.vectormap.MapView
import com.kakao.vectormap.camera.CameraUpdateFactory
import com.kakao.vectormap.route.RouteLineOptions
import com.kakao.vectormap.route.RouteLineSegment
import com.kakao.vectormap.route.RouteLineStyle
import kotlinx.coroutines.delay
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 실시간 주행 지도 화면:
 * - 시간 설정 없는 '바로 운행' 및 예약 경로 모두에서 실시간 이동 위치(GPS) + 경로 + 동시 교통 알림을 한 화면에 표시한다.
 * - 카카오맵 SDK 키 미등록 시에도 T-800 레이더 캔버스 지도로 내 위치와 정체 구간을 즉시 렌더링한다.
 */
@Composable
fun DaeguMapScreen(
    snapshot: RouteDashboardSnapshot?,
    activeNav: ActiveNavigationSession?,
    recentAlerts: List<CachedAlertEntity>,
    onRefreshLive: () -> Unit,
    onStopNavigation: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var selectedRoute by remember { mutableStateOf(snapshot?.recommendedRouteType ?: "PRIMARY_A") }
    var mapError by remember {
        mutableStateOf(if (BuildConfig.KAKAO_MAP_APP_KEY.isBlank()) "T-800 레이더 지도 모드" else null)
    }
    var kakaoMapRef by remember { mutableStateOf<KakaoMap?>(null) }

    var hasLocationPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        )
    }
    var userLatLng by remember { mutableStateOf<WaypointLatLng?>(null) }
    var userSpeedKmh by remember { mutableStateOf<Int?>(null) }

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

    // 주행 지도 열려 있는 동안 15초마다 실시간 소통·알림 갱신
    LaunchedEffect(snapshot?.profileId, activeNav?.profileId) {
        while (true) {
            delay(15_000)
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
                    manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2500L, 5f, listener)
                }
                if (manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                    manager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 4000L, 10f, listener)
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

    LaunchedEffect(kakaoMapRef, selectedRoute, snapshot?.grade, userLatLng, routeAPoints) {
        val map = kakaoMapRef ?: return@LaunchedEffect
        runCatching {
            val layer = map.routeLineManager?.layer ?: return@LaunchedEffect
            layer.removeAll()
            val pts = if (selectedRoute == "ALT_B") routeBPoints else routeAPoints
            if (pts.size < 2) return@LaunchedEffect
            val linePoints = pts.map { LatLng.from(it.lat, it.lng) }
            val lineColor = if (selectedRoute == "ALT_B") {
                T800Colors.HudCyan.toArgb()
            } else {
                snapshot?.let { T800Colors.colorForGrade(it.grade).toArgb() } ?: T800Colors.HudCyan.toArgb()
            }
            val style = RouteLineStyle.from(12f, lineColor)
            val segment = RouteLineSegment.from(linePoints).setStyles(style)
            layer.addRouteLine(RouteLineOptions.from(segment))

            val center = userLatLng?.let { LatLng.from(it.lat, it.lng) }
                ?: snapshot?.let { s ->
                    val iLat = s.incidentLat
                    val iLng = s.incidentLng
                    if (iLat != null && iLng != null) LatLng.from(iLat, iLng) else null
                }
                ?: linePoints[linePoints.size / 2]
            map.moveCamera(CameraUpdateFactory.newCenterPosition(center, 13))
        }
    }

    val latestAlert = recentAlerts.firstOrNull()
    val liveAlertGrade = latestAlert?.let { TrafficGrade.fromRaw(it.grade) } ?: snapshot?.grade ?: TrafficGrade.NORMAL
    val liveAlertColor = T800Colors.colorForGrade(liveAlertGrade)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(T800Colors.BgPrimary)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (activeNav != null) "운행 중: ${activeNav.destinationLabel}" else "실시간 주행 & 알림 지도",
                style = MaterialTheme.typography.headlineMedium,
            )
            HudActionButton("대시보드", onClick = onBack)
        }

        // 실시간 동시 알림 배너 (지도 위에 항상 표시)
        T800HudPanel(modifier = Modifier.fillMaxWidth(), accentColor = liveAlertColor) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = "[${liveAlertGrade.labelKo} · 실시간 동시 알림]",
                        color = liveAlertColor,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = userLatLng?.let {
                            val sp = userSpeedKmh?.let { k -> " · ${k}km/h" } ?: ""
                            "내 위치 ${"%.4f".format(it.lat)}, ${"%.4f".format(it.lng)}$sp"
                        } ?: if (hasLocationPermission) "GPS 위치 탐색 중..." else "위치 권한 필요",
                        color = if (userLatLng != null) T800Colors.HudCyan else T800Colors.HudAmber,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                Text(
                    text = latestAlert?.messageOneLine
                        ?: snapshot?.summaryOneLine
                        ?: "경로상 정체·교통량 급증·도로 공사 발생 시 즉시 이 화면과 푸시로 알림을 받습니다.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = T800Colors.TextPrimary,
                )
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HudActionButton(
                label = if (selectedRoute == "PRIMARY_A") "[*] 주 경로(A)" else "주 경로(A)",
                modifier = Modifier.weight(1f),
                onClick = { selectedRoute = "PRIMARY_A" },
            )
            HudActionButton(
                label = if (selectedRoute == "ALT_B") "[*] 우회(B)" else "우회(B)",
                modifier = Modifier.weight(1f),
                onClick = { selectedRoute = "ALT_B" },
            )
        }

        // 지도 뷰포트 (카카오맵 또는 T-800 실시간 레이더 캔버스)
        T800HudPanel(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            accentColor = liveAlertColor,
        ) {
            if (mapError != null) {
                Box(modifier = Modifier.fillMaxSize()) {
                    RadarLiveCanvas(
                        routeAPoints = routeAPoints,
                        routeBPoints = routeBPoints,
                        selectedRoute = selectedRoute,
                        gradeColor = liveAlertColor,
                        userLocation = userLatLng,
                        incidentLat = snapshot?.incidentLat,
                        incidentLng = snapshot?.incidentLng,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .background(T800Colors.BgOverlay)
                            .border(1.dp, T800Colors.BorderMetal, RectangleShape)
                            .padding(8.dp),
                    ) {
                        Text(
                            text = "시안 원: 실시간 내 위치  |  실선: 선택 경로  |  적색 사각: 돌발",
                            style = MaterialTheme.typography.labelMedium,
                            color = T800Colors.HudCyan,
                        )
                    }
                }
            } else {
                Box(modifier = Modifier.fillMaxSize()) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            MapView(ctx).apply {
                                start(
                                    object : MapLifeCycleCallback() {
                                        override fun onMapDestroy() {
                                            kakaoMapRef = null
                                        }

                                        override fun onMapError(error: Exception?) {
                                            mapError = error?.message ?: "T-800 레이더 지도 모드"
                                        }
                                    },
                                    object : KakaoMapReadyCallback() {
                                        override fun onMapReady(kakaoMap: KakaoMap) {
                                            kakaoMapRef = kakaoMap
                                        }
                                    },
                                )
                            }
                        },
                    )
                }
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
                    Text("내 위치 허용", color = T800Colors.BgPrimary, fontWeight = FontWeight.Bold)
                }
            } else {
                HudActionButton("새로고침", Modifier.weight(1f), onRefreshLive)
            }
            HudActionButton(
                label = "구글맵 안내",
                modifier = Modifier.weight(1f),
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
            )
            if (activeNav != null || snapshot?.activeNavigation == true) {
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

@Composable
private fun RadarLiveCanvas(
    routeAPoints: List<WaypointLatLng>,
    routeBPoints: List<WaypointLatLng>,
    selectedRoute: String,
    gradeColor: Color,
    userLocation: WaypointLatLng?,
    incidentLat: Double?,
    incidentLng: Double?,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.background(Color(0xFF080B0F))) {
        val w = size.width
        val h = size.height
        val gridColor = Color(0x1A00C2D1)
        var gx = 0f
        while (gx < w) {
            drawLine(gridColor, Offset(gx, 0f), Offset(gx, h), strokeWidth = 1f)
            gx += 72f
        }
        var gy = 0f
        while (gy < h) {
            drawLine(gridColor, Offset(0f, gy), Offset(w, gy), strokeWidth = 1f)
            gy += 72f
        }

        val allPts = buildList {
            addAll(routeAPoints)
            addAll(routeBPoints)
            if (userLocation != null) add(userLocation)
            if (incidentLat != null && incidentLng != null) add(WaypointLatLng(incidentLat, incidentLng))
        }
        if (allPts.isEmpty()) return@Canvas

        var minLat = allPts.minOf { it.lat }
        var maxLat = allPts.maxOf { it.lat }
        var minLng = allPts.minOf { it.lng }
        var maxLng = allPts.maxOf { it.lng }
        val latPad = max(0.012, (maxLat - minLat) * 0.22)
        val lngPad = max(0.015, (maxLng - minLng) * 0.22)
        minLat -= latPad
        maxLat += latPad
        minLng -= lngPad
        maxLng += lngPad

        fun project(pt: WaypointLatLng): Offset {
            val x = (((pt.lng - minLng) / max(0.001, maxLng - minLng)) * (w - 80f) + 40f).toFloat()
            val y = (h - (((pt.lat - minLat) / max(0.001, maxLat - minLat)) * (h - 80f) + 40f)).toFloat()
            return Offset(x, y)
        }

        fun drawRouteLine(pts: List<WaypointLatLng>, color: Color, active: Boolean) {
            if (pts.size < 2) return
            val path = Path()
            pts.forEachIndexed { idx, wp ->
                val p = project(wp)
                if (idx == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            drawPath(
                path = path,
                color = color,
                style = Stroke(
                    width = if (active) 9f else 4f,
                    pathEffect = if (active) null else PathEffect.dashPathEffect(floatArrayOf(16f, 12f), 0f),
                ),
            )
            val startP = project(pts.first())
            val endP = project(pts.last())
            drawRect(color = color, topLeft = Offset(startP.x - 8f, startP.y - 8f), size = Size(16f, 16f))
            drawRect(color = Color.White, topLeft = Offset(endP.x - 10f, endP.y - 10f), size = Size(20f, 20f))
        }

        drawRouteLine(routeBPoints, if (selectedRoute == "ALT_B") T800Colors.HudCyan else Color(0xFF2D5A63), selectedRoute == "ALT_B")
        drawRouteLine(routeAPoints, if (selectedRoute == "PRIMARY_A") gradeColor else Color(0xFF3A4352), selectedRoute == "PRIMARY_A")

        if (incidentLat != null && incidentLng != null) {
            val incP = project(WaypointLatLng(incidentLat, incidentLng))
            drawRect(
                color = T800Colors.HudDanger,
                topLeft = Offset(incP.x - 16f, incP.y - 16f),
                size = Size(32f, 32f),
                style = Stroke(width = 4f),
            )
            drawRect(
                color = T800Colors.HudDanger,
                topLeft = Offset(incP.x - 6f, incP.y - 6f),
                size = Size(12f, 12f),
            )
        }

        if (userLocation != null) {
            val me = project(userLocation)
            drawCircle(color = Color(0x6600C2D1), radius = 34f, center = me, style = Stroke(width = 4f))
            drawCircle(color = T800Colors.HudCyan, radius = 14f, center = me)
            drawCircle(color = Color.White, radius = 14f, center = me, style = Stroke(width = 4f))
        }
    }
}
