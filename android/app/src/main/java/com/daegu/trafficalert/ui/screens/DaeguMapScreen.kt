package com.daegu.trafficalert.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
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
import kotlin.math.roundToInt

private data class MapEventCardItem(
    val id: String,
    val badge: String,
    val title: String,
    val message: String,
    val grade: TrafficGrade,
)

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
    var cardIndex by remember { mutableIntStateOf(0) }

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

    // 우측 상단 플로팅 알람 카드용 이벤트 목록 조합
    val eventCards = remember(activeNav?.incidents, recentAlerts, snapshot?.summaryOneLine, snapshot?.grade, dismissedCardIds) {
        val list = mutableListOf<MapEventCardItem>()
        recentAlerts.take(3).forEach { al ->
            val g = TrafficGrade.fromRaw(al.grade)
            list.add(
                MapEventCardItem(
                    id = "al_${al.alertKey}",
                    badge = "수신 알람 · ${g.labelKo}",
                    title = al.incidentLocation ?: al.recommendedLeaveAt,
                    message = al.messageOneLine,
                    grade = g,
                )
            )
        }
        activeNav?.incidents?.forEachIndexed { idx, inc ->
            val g = if (inc.isFullControl) TrafficGrade.DANGER else TrafficGrade.WARNING
            list.add(
                MapEventCardItem(
                    id = "inc_${idx}_${inc.locationText}",
                    badge = "도로 이벤트 · ${inc.category}",
                    title = inc.locationText.ifBlank { "대구 구간 이벤트" },
                    message = inc.title,
                    grade = g,
                )
            )
        }
        if (list.isEmpty() && snapshot != null && snapshot.grade != TrafficGrade.NORMAL) {
            list.add(
                MapEventCardItem(
                    id = "snap_${snapshot.updatedAtLabel}",
                    badge = "실시간 소통 · ${snapshot.grade.labelKo}",
                    title = "${snapshot.routeAEstimatedMin}분 예상 (+${snapshot.deltaMin}분)",
                    message = snapshot.summaryOneLine,
                    grade = snapshot.grade,
                )
            )
        }
        list.filterNot { dismissedCardIds.contains(it.id) }
    }

    // WebView 지도에 경로·위치·이벤트 실시간 동기화
    LaunchedEffect(webViewRef, userLatLng, userSpeedKmh, selectedRoute, routeAPoints, routeBPoints, activeNav?.incidents) {
        val wv = webViewRef ?: return@LaunchedEffect
        val activePts = if (selectedRoute == "ALT_B") routeBPoints else routeAPoints
        val stateJson = JSONObject().apply {
            put("route", JSONArray().apply {
                activePts.forEach { pt ->
                    put(JSONObject().apply { put("lat", pt.lat); put("lng", pt.lng) })
                }
            })
            val u = userLatLng ?: activePts.firstOrNull()
            if (u != null) {
                put("userLat", u.lat)
                put("userLng", u.lng)
                put("hasGps", userLatLng != null)
                put("speedKmh", userSpeedKmh ?: 0)
            }
            put("incidents", JSONArray().apply {
                activeNav?.incidents?.forEach { inc ->
                    if (inc.lat != null && inc.lng != null) {
                        put(JSONObject().apply {
                            put("lat", inc.lat)
                            put("lng", inc.lng)
                            put("title", inc.locationText.ifBlank { inc.title })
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
        // 1) 전체 화면 실시간 이동 지도 (Google Maps JS 또는 OSM 도로 타일 + 빛나는 점멸 내 위치)
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            webViewRef = view
                        }
                    }
                    loadDataWithBaseURL("https://localhost/", mapHtml, "text/html", "UTF-8", null)
                }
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
        }

        // 3) 우측 상단: 도로 이벤트 / 수신 알람 플로팅 카드
        if (eventCards.isNotEmpty()) {
            val idx = cardIndex.coerceIn(0, eventCards.lastIndex)
            val card = eventCards[idx]
            val accent = T800Colors.colorForGrade(card.grade)

            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .widthIn(max = 220.dp)
                    .background(Color(0xEB101620))
                    .border(2.dp, accent.copy(alpha = cardBorderAlpha), RectangleShape)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = card.badge,
                        color = accent,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "닫기",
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
                if (eventCards.size > 1) {
                    Text(
                        text = "다음 이벤트 (${idx + 1}/${eventCards.size}) ▶",
                        color = T800Colors.HudCyan,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.clickable {
                            cardIndex = (idx + 1) % eventCards.size
                        },
                    )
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
                        "내 위치 수신 중 (${"%.4f".format(it.lat)}, ${"%.4f".format(it.lng)}$sp)"
                    } ?: if (hasLocationPermission) "GPS 위치 수신 대기 중..." else "위치 권한 허용 필요",
                    color = if (userLatLng != null) T800Colors.HudCyan else T800Colors.HudAmber,
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = if (selectedRoute == "PRIMARY_A") "[A]" else "A",
                        color = if (selectedRoute == "PRIMARY_A") T800Colors.HudCyan else T800Colors.TextMuted,
                        modifier = Modifier
                            .border(1.dp, T800Colors.BorderMetal, RectangleShape)
                            .clickable { selectedRoute = "PRIMARY_A" }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                    Text(
                        text = if (selectedRoute == "ALT_B") "[B]" else "B",
                        color = if (selectedRoute == "ALT_B") T800Colors.HudCyan else T800Colors.TextMuted,
                        modifier = Modifier
                            .border(1.dp, T800Colors.BorderMetal, RectangleShape)
                            .clickable { selectedRoute = "ALT_B" }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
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
                HudActionButton(
                    label = "구글맵 내비",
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
  html, body { margin:0; padding:0; width:100%; height:100%; background:#080b0f; overflow:hidden; font-family:sans-serif; }
  #gmap { position:absolute; inset:0; display:none; }
  #tileCanvas { position:absolute; inset:0; width:100%; height:100%; display:block; }
  .beacon-wrap { position:relative; width:36px; height:36px; transform:translate(-18px,-18px); pointer-events:none; }
  .beacon-ring {
    position:absolute; inset:0; border-radius:50%;
    background:rgba(0,245,255,0.45);
    animation:beaconPulse 1.1s ease-in-out infinite;
  }
  .beacon-core {
    position:absolute; left:9px; top:9px; width:18px; height:18px; border-radius:50%;
    background:#00f5ff; border:3px solid #ffffff;
    box-shadow:0 0 18px #00f5ff, 0 0 32px #ffffff;
  }
  @keyframes beaconPulse {
    0%, 100% { transform:scale(0.8); opacity:0.95; }
    50% { transform:scale(1.6); opacity:0.25; }
  }
</style>
</head>
<body>
<div id="gmap"></div>
<canvas id="tileCanvas"></canvas>
<script>
const GOOGLE_KEY = "$safeKey";
let driveState = { route: [], incidents: [], userLat: 35.859, userLng: 128.626, hasGps: false, speedKmh: 0 };
const tileCache = new Map();
let gmap = null, gPoly = null, gIncMarkers = [], gUserOverlay = null;

function getOsmTile(z, x, y) {
  const k = z + "/" + x + "/" + y;
  if (tileCache.has(k)) return tileCache.get(k);
  const img = new Image();
  img.crossOrigin = "anonymous";
  const rec = { img, loaded: false };
  img.onload = () => { rec.loaded = true; };
  img.src = "https://tile.openstreetmap.org/" + z + "/" + x + "/" + y + ".png";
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
  const w = window.innerWidth, h = window.innerHeight;
  if (c.width !== w * dpr || c.height !== h * dpr) {
    c.width = w * dpr; c.height = h * dpr;
  }
  const ctx = c.getContext("2d");
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  ctx.fillStyle = "#0b1118";
  ctx.fillRect(0, 0, w, h);

  const z = 14;
  const cLat = driveState.userLat || 35.859;
  const cLng = driveState.userLng || 128.626;
  const cw = latLngToWorld(cLat, cLng, z);
  const topLeftX = cw.wx - w / 2;
  const topLeftY = cw.wy - h / 2;
  const minTx = Math.floor(topLeftX / 256), maxTx = Math.floor((topLeftX + w) / 256);
  const minTy = Math.floor(topLeftY / 256), maxTy = Math.floor((topLeftY + h) / 256);

  ctx.save();
  ctx.filter = "brightness(0.84) contrast(1.08)";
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

  for (const inc of (driveState.incidents || [])) {
    const p = proj(inc.lat, inc.lng);
    ctx.fillStyle = "#e10600";
    ctx.fillRect(p.x - 8, p.y - 8, 16, 16);
    ctx.strokeStyle = "#ffffff";
    ctx.lineWidth = 2;
    ctx.strokeRect(p.x - 8, p.y - 8, 16, 16);
    ctx.font = "bold 12px sans-serif";
    ctx.fillStyle = "#ffe082";
    ctx.fillText(inc.title || "돌발", p.x + 12, p.y + 4);
  }

  const me = proj(cLat, cLng);
  const pulse = (Math.sin(Date.now() / 240) + 1) / 2;
  const haloR = 18 + pulse * 22;
  const g = ctx.createRadialGradient(me.x, me.y, 4, me.x, me.y, haloR);
  g.addColorStop(0, "rgba(0, 245, 255, 0.98)");
  g.addColorStop(0.45, "rgba(0, 230, 255, " + (0.45 + pulse * 0.4).toFixed(2) + ")");
  g.addColorStop(1, "rgba(0, 194, 209, 0)");
  ctx.fillStyle = g;
  ctx.beginPath(); ctx.arc(me.x, me.y, haloR, 0, Math.PI * 2); ctx.fill();

  ctx.fillStyle = "#ffffff";
  ctx.beginPath(); ctx.arc(me.x, me.y, 9, 0, Math.PI * 2); ctx.fill();
  ctx.strokeStyle = "#00f5ff"; ctx.lineWidth = 3.5; ctx.stroke();

  requestAnimationFrame(drawOsmCanvas);
}

function syncGoogleMap() {
  if (!gmap || !window.google?.maps) return;
  const c = { lat: driveState.userLat || 35.859, lng: driveState.userLng || 128.626 };
  gmap.panTo(c);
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
  gIncMarkers = (driveState.incidents || []).map(inc => new google.maps.Marker({
    position: { lat: inc.lat, lng: inc.lng },
    title: inc.title || "돌발",
    map: gmap
  }));
  if (gUserOverlay) gUserOverlay.updatePos(c);
}

window.updateDriveState = function(next) {
  if (next) driveState = next;
  if (GOOGLE_KEY && window.google?.maps) syncGoogleMap();
};

if (GOOGLE_KEY) {
  window.__initGMap = function() {
    document.getElementById("tileCanvas").style.display = "none";
    const el = document.getElementById("gmap");
    el.style.display = "block";
    gmap = new google.maps.Map(el, {
      center: { lat: driveState.userLat || 35.859, lng: driveState.userLng || 128.626 },
      zoom: 15,
      disableDefaultUI: true
    });
    new google.maps.TrafficLayer().setMap(gmap);

    class BeaconOverlay extends google.maps.OverlayView {
      constructor(pos) { super(); this.pos = pos; this.div = null; }
      onAdd() {
        const d = document.createElement("div");
        d.className = "beacon-wrap";
        d.innerHTML = '<div class="beacon-ring"></div><div class="beacon-core"></div>';
        this.div = d;
        this.getPanes().overlayMouseTarget.appendChild(d);
      }
      draw() {
        if (!this.div) return;
        const p = this.getProjection().fromLatLngToDivPixel(new google.maps.LatLng(this.pos.lat, this.pos.lng));
        if (p) { this.div.style.left = p.x + "px"; this.div.style.top = p.y + "px"; }
      }
      updatePos(next) { this.pos = next; this.draw(); }
    }
    gUserOverlay = new BeaconOverlay({ lat: driveState.userLat || 35.859, lng: driveState.userLng || 128.626 });
    gUserOverlay.setMap(gmap);
    syncGoogleMap();
  };
  const s = document.createElement("script");
  s.src = "https://maps.googleapis.com/maps/api/js?key=" + encodeURIComponent(GOOGLE_KEY) + "&language=ko&callback=__initGMap";
  s.onerror = () => { requestAnimationFrame(drawOsmCanvas); };
  document.head.appendChild(s);
} else {
  requestAnimationFrame(drawOsmCanvas);
}
</script>
</body>
</html>
    """.trimIndent()
}
