package com.daegu.trafficalert.ui.components

import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Typeface
import android.util.LruCache
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.daegu.trafficalert.data.LiveItsIncident
import com.daegu.trafficalert.domain.WaypointLatLng
import com.daegu.trafficalert.ui.theme.T800Colors
import kotlinx.coroutines.flow.MutableStateFlow
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private val DEFAULT_DAEGU_CENTER = WaypointLatLng(35.8714, 128.6014)
private const val MERC_ORIGIN = 20037508.342789244
private const val APP_USER_AGENT =
    "DaeguTrafficAlert/1.0 (Android 14; NativeComposeMap; +https://github.com/cinero21-lgtm/daegu-traffic-alert)"

/**
 * WebView를 완전히 제거한 100% 네이티브 Kotlin 타일 다운로더 + 메모리 캐시.
 * - OSM 한글 도로 타일(차단/실패 시 Carto Voyager 자동 폴백) 및 다크 타일 지원
 * - 대구교통센터 공식 GeoServer WMS(atms3:moct_link) 실시간 도로 소통 투명 PNG 타일(60초 갱신) 지원
 */
private object NativeTileStore {
    private val cache = object : LruCache<String, ImageBitmap>(220) {}
    private val inFlight = Collections.synchronizedSet(HashSet<String>())
    private val pool = Executors.newFixedThreadPool(6)
    val versionFlow = MutableStateFlow(0)
    @Volatile
    var loadedBaseTilesCount: Int = 0
        private set
    @Volatile
    var loadedWmsTilesCount: Int = 0
        private set

    fun getBaseTile(z: Int, x: Int, y: Int, dark: Boolean): ImageBitmap? {
        val maxIdx = (1 shl z) - 1
        if (z !in 8..18 || x !in 0..maxIdx || y !in 0..maxIdx) return null
        val mode = if (dark) "D" else "L"
        val key = "BASE_${mode}_${z}_${x}_$y"
        synchronized(cache) { cache.get(key)?.let { return it } }
        if (!inFlight.add(key)) return null

        pool.execute {
            try {
                val urls = if (dark) {
                    listOf(
                        "https://a.basemaps.cartocdn.com/dark_all/$z/$x/$y.png",
                        "https://b.basemaps.cartocdn.com/dark_all/$z/$x/$y.png",
                    )
                } else {
                    listOf(
                        "https://tile.openstreetmap.org/$z/$x/$y.png",
                        "https://a.basemaps.cartocdn.com/rastertiles/voyager/$z/$x/$y.png",
                        "https://b.basemaps.cartocdn.com/rastertiles/voyager/$z/$x/$y.png",
                    )
                }
                for (u in urls) {
                    val bytes = downloadBytes(u) ?: continue
                    // OSM 418 차단 플레이스홀더(6672 bytes) 감지 시 즉시 Voyager 폴백
                    if (bytes.size == 6672 && u.contains("openstreetmap")) continue
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
                    val img = bmp.asImageBitmap()
                    synchronized(cache) { cache.put(key, img) }
                    loadedBaseTilesCount += 1
                    versionFlow.value += 1
                    break
                }
            } catch (_: Throwable) {
            } finally {
                inFlight.remove(key)
            }
        }
        return null
    }

    fun getDaeguWmsTile(z: Int, x: Int, y: Int): ImageBitmap? {
        if (z !in 10..18) return null
        val span = (2.0 * MERC_ORIGIN) / (1 shl z)
        val minX = -MERC_ORIGIN + x * span
        val maxX = minX + span
        val maxY = MERC_ORIGIN - y * span
        val minY = maxY - span
        // 대구 광역 EPSG:3857 범위 밖은 불필요한 WMS 호출 생략
        if (maxX < 14282000 || minX > 14350000 || maxY < 4252000 || minY > 4308000) return null

        val minuteBucket = System.currentTimeMillis() / 60_000L
        val key = "WMS_${z}_${x}_${y}_$minuteBucket"
        synchronized(cache) { cache.get(key)?.let { return it } }
        if (!inFlight.add(key)) return null

        pool.execute {
            try {
                val url = "https://car.daegu.go.kr:8443/geoserver/atms3/wms" +
                    "?SERVICE=WMS&VERSION=1.1.1&REQUEST=GetMap&FORMAT=image/png&TRANSPARENT=true" +
                    "&LAYERS=atms3:moct_link&SRS=EPSG:3857&WIDTH=256&HEIGHT=256" +
                    "&BBOX=${"%.2f".format(minX)},${"%.2f".format(minY)},${"%.2f".format(maxX)},${"%.2f".format(maxY)}" +
                    "&_t=$minuteBucket"
                val bytes = downloadBytes(url)
                if (bytes != null && bytes.size > 120) {
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (bmp != null) {
                        synchronized(cache) { cache.put(key, bmp.asImageBitmap()) }
                        loadedWmsTilesCount += 1
                        versionFlow.value += 1
                    }
                }
            } catch (_: Throwable) {
            } finally {
                inFlight.remove(key)
            }
        }
        return null
    }

    private fun downloadBytes(urlStr: String): ByteArray? {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5000
            readTimeout = 6000
            setRequestProperty("User-Agent", APP_USER_AGENT)
            setRequestProperty("Referer", "https://daegu-traffic-alert.app/")
            setRequestProperty("Accept", "image/png,image/*,*/*;q=0.8")
        }
        return try {
            if (conn.responseCode in 200..299) {
                conn.inputStream.use { it.readBytes() }
            } else {
                null
            }
        } finally {
            conn.disconnect()
        }
    }
}

// 오프라인/타일 로딩 전 0ms 즉시 표시용 대구 핵심 간선도로 및 지명 스켈레톤
private val DAEGU_VECTOR_ROADS = listOf(
    // 달구벌대로 (성서 -> 두류 -> 반월당 -> 범어 -> 시지)
    listOf(35.8520 to 128.5100, 35.8570 to 128.5560, 35.8648 to 128.5933, 35.8590 to 128.6260, 35.8430 to 128.6800),
    // 신천대로 (상동 -> 중동 -> 수성교 -> 경대교 -> 침산교 -> 팔달교)
    listOf(35.8280 to 128.6120, 35.8580 to 128.6105, 35.8730 to 128.6095, 35.8860 to 128.6115, 35.8942 to 128.5910, 35.9025 to 128.5565),
    // 동대구로 (수성못/두산오거리 -> 황금 -> 범어 -> 동대구역 -> 복현 -> 엑스코)
    listOf(35.8280 to 128.6180, 35.8475 to 128.6245, 35.8590 to 128.6260, 35.8778 to 128.6285, 35.8995 to 128.6235, 35.9069 to 128.6119),
    // 앞산순환로·상인~수성 축
    listOf(35.8190 to 128.5370, 35.8415 to 128.5830, 35.8330 to 128.6225),
    // 칠곡중앙대로 (팔달교 -> 태전 -> 칠곡)
    listOf(35.9025 to 128.5565, 35.9220 to 128.5520, 35.9390 to 128.5560),
)

private val DAEGU_LANDMARKS = listOf(
    Triple("범어네거리", 35.8590, 128.6260),
    Triple("반월당", 35.8648, 128.5933),
    Triple("동대구역", 35.8778, 128.6285),
    Triple("북구·침산", 35.8942, 128.5910),
    Triple("엑스코", 35.9069, 128.6119),
    Triple("성서공단", 35.8520, 128.5100),
    Triple("칠곡", 35.9390, 128.5560),
    Triple("수성못", 35.8280, 128.6180),
    Triple("상인", 35.8190, 128.5370),
)

private fun latLngToWorldPx(lat: Double, lng: Double, zoom: Int, tilePx: Float): Pair<Double, Double> {
    val clampedLat = lat.coerceIn(-85.0511, 85.0511)
    val sinY = sin(clampedLat * PI / 180.0).coerceIn(-0.9999, 0.9999)
    val scale = tilePx.toDouble() * (1 shl zoom)
    val wx = ((lng + 180.0) / 360.0) * scale
    val wy = (0.5 - ln((1.0 + sinY) / (1.0 - sinY)) / (4.0 * PI)) * scale
    return wx to wy
}

private fun worldPxToLatLng(wx: Double, wy: Double, zoom: Int, tilePx: Float): WaypointLatLng {
    val scale = tilePx.toDouble() * (1 shl zoom)
    val lng = (wx / scale) * 360.0 - 180.0
    val n = PI - (2.0 * PI * wy) / scale
    val lat = (180.0 / PI) * atan(0.5 * (exp(n) - exp(-n)))
    return WaypointLatLng(lat.coerceIn(35.50, 36.20), lng.coerceIn(128.20, 129.05))
}

private fun haversineKmMap(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
    val r = 6371.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLng = Math.toRadians(lng2 - lng1)
    val a = sin(dLat / 2) * sin(dLat / 2) +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2) * sin(dLng / 2)
    return r * 2.0 * atan2(sqrt(a), sqrt(max(0.0, 1.0 - a)))
}

private data class DrawnPinScreenPos(
    val incident: LiveItsIncident,
    val x: Float,
    val y: Float,
    val badge: String,
    val color: Color,
    val distKm: Double,
)

/**
 * WebView를 전혀 사용하지 않는 100% 순수 Jetpack Compose 네이티브 실시간 교통 핀포인트 지도!
 * - 삼성폰 WebView 검은 화면 문제를 구조적으로 영구 제거.
 * - 0ms 즉시 대구 벡터 간선도로/지명 베이스 표시 + 실시간 OSM/Carto 도로 타일 + 대구교통센터 WMS 소통 색상 + 발광 핀포인트 렌더링.
 */
@Composable
fun LeafletTrafficMapView(
    modifier: Modifier = Modifier,
    routePoints: List<WaypointLatLng> = emptyList(),
    pinpoints: List<LiveItsIncident> = emptyList(),
    userLatLng: WaypointLatLng? = null,
    speedKmh: Int? = null,
    bearingDeg: Float = 0f,
    autoFollow: Boolean = false,
    viewMode: String = "MAP",
    pointerStyle: String = "ARROW",
    fitRouteSeq: Int = 0,
    fitPinsSeq: Int = 0,
    focusedLatLng: WaypointLatLng? = null,
    showTrafficLayer: Boolean = true,
    mapTheme: String = "LIGHT",
    nearbyEnabled: Boolean = true,
    nearbyRadiusKm: Int = 3,
    hasLocationPermission: Boolean = false,
    onUserDrag: () -> Unit = {},
    onEngineReady: (String) -> Unit = {},
) {
    val tileVersion by NativeTileStore.versionFlow.collectAsState()
    var canvasSize by remember { mutableStateOf(IntSize(800, 600)) }
    var zoom by remember { mutableIntStateOf(if (viewMode == "NAVI") 15 else 12) }
    var centerLat by remember { mutableStateOf(userLatLng?.lat ?: DEFAULT_DAEGU_CENTER.lat) }
    var centerLng by remember { mutableStateOf(userLatLng?.lng ?: DEFAULT_DAEGU_CENTER.lng) }
    var selectedPin by remember { mutableStateOf<DrawnPinScreenPos?>(null) }
    var hasAutoFittedInitialPins by remember { mutableStateOf(false) }
    val renderedPins = remember { java.util.concurrent.CopyOnWriteArrayList<DrawnPinScreenPos>() }

    // 고해상도 모바일 화면에서 글씨가 선명하도록 1타일 = 384px 스케일 렌더링
    val tileRenderPx = 384f

    LaunchedEffect(Unit) {
        onEngineReady("NATIVE_COMPOSE_GIS")
    }

    LaunchedEffect(viewMode) {
        zoom = if (viewMode == "NAVI") 15 else 12
    }

    LaunchedEffect(userLatLng, autoFollow) {
        if (autoFollow && userLatLng != null) {
            centerLat = userLatLng.lat
            centerLng = userLatLng.lng
        }
    }

    // 최초 핀포인트 로드 시 대구 핀포인트들이 한 화면에 보이도록 자동 중심 맞춤
    LaunchedEffect(pinpoints.size) {
        if (!hasAutoFittedInitialPins && pinpoints.isNotEmpty() && !autoFollow) {
            hasAutoFittedInitialPins = true
            val lats = pinpoints.mapNotNull { it.lat } + listOfNotNull(userLatLng?.lat)
            val lngs = pinpoints.mapNotNull { it.lng } + listOfNotNull(userLatLng?.lng)
            if (lats.isNotEmpty() && lngs.isNotEmpty()) {
                centerLat = (lats.min() + lats.max()) / 2.0
                centerLng = (lngs.min() + lngs.max()) / 2.0
                val spanDeg = max(lats.max() - lats.min(), lngs.max() - lngs.min())
                zoom = when {
                    spanDeg > 0.14 -> 11
                    spanDeg > 0.07 -> 12
                    spanDeg > 0.03 -> 13
                    else -> 14
                }
            }
        }
    }

    LaunchedEffect(fitPinsSeq) {
        if (fitPinsSeq > 0 && pinpoints.isNotEmpty()) {
            val lats = pinpoints.mapNotNull { it.lat } + listOfNotNull(userLatLng?.lat)
            val lngs = pinpoints.mapNotNull { it.lng } + listOfNotNull(userLatLng?.lng)
            if (lats.isNotEmpty() && lngs.isNotEmpty()) {
                centerLat = (lats.min() + lats.max()) / 2.0
                centerLng = (lngs.min() + lngs.max()) / 2.0
                val spanDeg = max(lats.max() - lats.min(), lngs.max() - lngs.min())
                zoom = when {
                    spanDeg > 0.14 -> 11
                    spanDeg > 0.07 -> 12
                    spanDeg > 0.03 -> 13
                    else -> 14
                }
            }
        }
    }

    LaunchedEffect(fitRouteSeq) {
        if (fitRouteSeq > 0 && routePoints.size >= 2) {
            val lats = routePoints.map { it.lat }
            val lngs = routePoints.map { it.lng }
            centerLat = (lats.min() + lats.max()) / 2.0
            centerLng = (lngs.min() + lngs.max()) / 2.0
            val spanDeg = max(lats.max() - lats.min(), lngs.max() - lngs.min())
            zoom = if (spanDeg > 0.08) 12 else 13
        }
    }

    LaunchedEffect(focusedLatLng) {
        val target = focusedLatLng ?: return@LaunchedEffect
        centerLat = target.lat
        centerLng = target.lng
        zoom = 15
        val matched = pinpoints.firstOrNull {
            it.lat != null && it.lng != null &&
                kotlin.math.abs(it.lat - target.lat) < 0.0008 &&
                kotlin.math.abs(it.lng - target.lng) < 0.0008
        }
        if (matched != null) {
            val u = userLatLng ?: DEFAULT_DAEGU_CENTER
            val cat = matched.category
            val isAcc = cat.contains("사고") || cat.contains("통제")
            val isStop = cat.contains("정지")
            val isCong = cat.contains("정체") || cat.contains("급증")
            selectedPin = DrawnPinScreenPos(
                incident = matched,
                x = 0f,
                y = 0f,
                badge = if (isAcc) "사고·통제" else if (isStop) "정지차량" else if (cat.contains("급증")) "급증" else if (isCong) "정체" else "공사",
                color = if (isAcc) Color(0xFFE10600) else if (isStop) Color(0xFFD946EF) else if (isCong) Color(0xFFFF8C00) else Color(0xFFF5B800),
                distKm = (haversineKmMap(u.lat, u.lng, target.lat, target.lng) * 10.0).roundToInt() / 10.0,
            )
        }
    }

    val pulseAnim = rememberInfiniteTransition(label = "nativeMapPulse")
    val pulse by pulseAnim.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
        label = "pinPulse",
    )

    val labelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 26f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
    }
    val landmarkPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#475569")
            textSize = 24f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
    }

    val isDark = mapTheme == "DARK"
    val bgPaper = if (isDark) Color(0xFF141E2B) else Color(0xFFE8EEF5)

    Box(
        modifier = modifier
            .background(bgPaper)
            .clipToBounds()
            .onSizeChanged { if (it.width > 0 && it.height > 0) canvasSize = it }
            .pointerInput(zoom) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    onUserDrag()
                    val (cwx, cwy) = latLngToWorldPx(centerLat, centerLng, zoom, tileRenderPx)
                    val next = worldPxToLatLng(cwx - dragAmount.x, cwy - dragAmount.y, zoom, tileRenderPx)
                    centerLat = next.lat
                    centerLng = next.lng
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { tapOffset ->
                    val snapshotPins = renderedPins.toList()
                    val hit = snapshotPins.minByOrNull { hypot((it.x - tapOffset.x).toDouble(), (it.y - tapOffset.y).toDouble()) }
                    if (hit != null && hypot((hit.x - tapOffset.x).toDouble(), (hit.y - tapOffset.y).toDouble()) <= 72.0) {
                        selectedPin = hit
                        if (hit.incident.lat != null && hit.incident.lng != null) {
                            centerLat = hit.incident.lat
                            centerLng = hit.incident.lng
                        }
                    } else {
                        selectedPin = null
                    }
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            // tileVersion 읽기로 타일 다운로드 완료 시 즉시 재렌더링 트리거
            @Suppress("UNUSED_VARIABLE")
            val vTick = tileVersion

            val w = size.width
            val h = size.height
            drawRect(color = bgPaper)

            val (cwx, cwy) = latLngToWorldPx(centerLat, centerLng, zoom, tileRenderPx)
            val topLeftX = cwx - w / 2.0
            val topLeftY = cwy - h / 2.0

            fun project(lat: Double, lng: Double): Offset {
                val (wx, wy) = latLngToWorldPx(lat, lng, zoom, tileRenderPx)
                return Offset((wx - topLeftX).toFloat(), (wy - topLeftY).toFloat())
            }

            // 1) 오프라인/초기 0ms 대구 벡터 간선도로 & 지명 스켈레톤 (절대 검은 화면이 뜨지 않도록 보장)
            val skeletonRoadColor = if (isDark) Color(0xFF263547) else Color(0xFFCBD5E1)
            DAEGU_VECTOR_ROADS.forEach { poly ->
                for (i in 0 until poly.lastIndex) {
                    val p1 = project(poly[i].first, poly[i].second)
                    val p2 = project(poly[i + 1].first, poly[i + 1].second)
                    drawLine(color = skeletonRoadColor, start = p1, end = p2, strokeWidth = 8f)
                }
            }
            landmarkPaint.color = if (isDark) android.graphics.Color.parseColor("#64748B") else android.graphics.Color.parseColor("#64748B")
            DAEGU_LANDMARKS.forEach { (name, lat, lng) ->
                val p = project(lat, lng)
                if (p.x in -60f..(w + 60f) && p.y in -30f..(h + 30f)) {
                    drawCircle(color = Color(0xFF64748B), radius = 5f, center = p)
                    drawContext.canvas.nativeCanvas.drawText(name, p.x + 9f, p.y + 8f, landmarkPaint)
                }
            }

            // 2) 실시간 OSM/Carto 도로 타일 + 대구교통센터 공식 WMS 소통 타일(초록·노랑·빨강)
            val minTx = floor(topLeftX / tileRenderPx).toInt()
            val maxTx = floor((topLeftX + w) / tileRenderPx).toInt()
            val minTy = floor(topLeftY / tileRenderPx).toInt()
            val maxTy = floor((topLeftY + h) / tileRenderPx).toInt()
            val tInt = tileRenderPx.roundToInt() + 1

            for (tx in minTx..maxTx) {
                for (ty in minTy..maxTy) {
                    val dx = (tx * tileRenderPx - topLeftX).roundToInt()
                    val dy = (ty * tileRenderPx - topLeftY).roundToInt()
                    val baseBmp = NativeTileStore.getBaseTile(zoom, tx, ty, isDark)
                    if (baseBmp != null) {
                        drawImage(
                            image = baseBmp,
                            dstOffset = IntOffset(dx, dy),
                            dstSize = IntSize(tInt, tInt),
                        )
                    }
                    if (showTrafficLayer) {
                        val wmsBmp = NativeTileStore.getDaeguWmsTile(zoom, tx, ty)
                        if (wmsBmp != null) {
                            drawImage(
                                image = wmsBmp,
                                dstOffset = IntOffset(dx, dy),
                                dstSize = IntSize(tInt, tInt),
                                alpha = 0.90f,
                            )
                        }
                    }
                }
            }

            // 3) OSRM 주행 경로선
            if (routePoints.size >= 2) {
                val rPath = Path()
                routePoints.forEachIndexed { idx, pt ->
                    val p = project(pt.lat, pt.lng)
                    if (idx == 0) rPath.moveTo(p.x, p.y) else rPath.lineTo(p.x, p.y)
                }
                drawPath(path = rPath, color = Color(0xDD051018), style = Stroke(width = 16f))
                drawPath(path = rPath, color = Color(0xFF00F5FF), style = Stroke(width = 8f))
            }

            // 4) 내 위치 기준 반경 N km(기본 3km) 점선 레이더 원
            val uPos = userLatLng ?: DEFAULT_DAEGU_CENTER
            val meScreen = project(uPos.lat, uPos.lng)
            if (nearbyEnabled && nearbyRadiusKm > 0) {
                val edgeLat = uPos.lat + (nearbyRadiusKm / 111.32)
                val edgeScreen = project(edgeLat, uPos.lng)
                val radPx = kotlin.math.abs(meScreen.y - edgeScreen.y)
                if (radPx in 12f..3500f) {
                    drawCircle(
                        color = Color(0x1800A8FF),
                        radius = radPx,
                        center = meScreen,
                    )
                    drawCircle(
                        color = Color(0xCC0088CC),
                        radius = radPx,
                        center = meScreen,
                        style = Stroke(width = 3.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(16f, 12f), 0f)),
                    )
                }
            }

            // 5) 대구 전역 실시간 교통 이벤트 핀포인트 마커 + 한글 라벨
            val newDrawnPins = mutableListOf<DrawnPinScreenPos>()
            pinpoints.forEach { inc ->
                val lat = inc.lat ?: return@forEach
                val lng = inc.lng ?: return@forEach
                val p = project(lat, lng)
                val dKm = (haversineKmMap(uPos.lat, uPos.lng, lat, lng) * 10.0).roundToInt() / 10.0
                val inRad = !nearbyEnabled || dKm <= nearbyRadiusKm
                val cat = inc.category
                val det = inc.title
                val isStop = cat.contains("정지")
                val isAcc = cat.contains("사고") || cat.contains("통제") || det.contains("사고") || det.contains("통제")
                val isCong = cat.contains("정체") || cat.contains("급증") || cat.contains("CONGESTION") || cat.contains("SURGE")
                val pinColor = when {
                    isAcc -> Color(0xFFE10600)
                    isStop -> Color(0xFFD946EF)
                    isCong -> Color(0xFFFF8C00)
                    else -> Color(0xFFE69D00)
                }
                val badge = when {
                    isAcc -> "사고·통제"
                    isStop -> "정지차량"
                    cat.contains("급증") -> "급증"
                    isCong -> "정체"
                    else -> "공사"
                }

                if (p.x in -120f..(w + 120f) && p.y in -120f..(h + 120f)) {
                    // 발광 파동 링
                    drawCircle(
                        color = pinColor.copy(alpha = (1f - pulse) * (if (inRad) 0.65f else 0.35f)),
                        radius = 16f + pulse * 30f,
                        center = Offset(p.x, p.y - 20f),
                        style = Stroke(width = 4f),
                    )
                    // 물방울 핀 본체
                    val pinPath = Path().apply {
                        moveTo(p.x, p.y)
                        cubicTo(p.x - 22f, p.y - 20f, p.x - 24f, p.y - 46f, p.x, p.y - 46f)
                        cubicTo(p.x + 24f, p.y - 46f, p.x + 22f, p.y - 20f, p.x, p.y)
                        close()
                    }
                    drawPath(path = pinPath, color = pinColor)
                    drawPath(path = pinPath, color = Color.White, style = Stroke(width = 3.5f))
                    drawCircle(color = Color.White, radius = 7.5f, center = Offset(p.x, p.y - 28f))

                    // 핀 옆 한글 라벨 박스
                    val shortTitle = inc.locationText.ifBlank { inc.title }.take(9)
                    val sev = if (inc.severity.isNotBlank()) " ${inc.severity}" else ""
                    val label = "[$badge] $shortTitle$sev"
                    val tw = labelPaint.measureText(label)
                    val lx = p.x + 22f
                    val ly = p.y - 44f
                    drawRoundRect(
                        color = Color(0xE60B0E14),
                        topLeft = Offset(lx, ly),
                        size = Size(tw + 20f, 36f),
                        cornerRadius = CornerRadius(6f, 6f),
                    )
                    drawRoundRect(
                        color = pinColor,
                        topLeft = Offset(lx, ly),
                        size = Size(tw + 20f, 36f),
                        cornerRadius = CornerRadius(6f, 6f),
                        style = Stroke(width = 2.2f),
                    )
                    drawContext.canvas.nativeCanvas.drawText(label, lx + 10f, ly + 26f, labelPaint)
                }

                newDrawnPins.add(
                    DrawnPinScreenPos(
                        incident = inc,
                        x = p.x,
                        y = p.y - 23f,
                        badge = badge,
                        color = pinColor,
                        distKm = dKm,
                    )
                )
            }
            renderedPins.clear()
            renderedPins.addAll(newDrawnPins)

            // 6) 내 위치 발광 회전 포인터
            drawCircle(
                color = Color(0x4400D4FF),
                radius = 22f + pulse * 18f,
                center = meScreen,
            )
            rotate(degrees = bearingDeg, pivot = meScreen) {
                if (pointerStyle == "CAR") {
                    drawRoundRect(
                        color = Color(0xFF00E5FF),
                        topLeft = Offset(meScreen.x - 14f, meScreen.y - 22f),
                        size = Size(28f, 44f),
                        cornerRadius = CornerRadius(7f, 7f),
                    )
                    drawRoundRect(
                        color = Color(0xFF0B0E14),
                        topLeft = Offset(meScreen.x - 14f, meScreen.y - 22f),
                        size = Size(28f, 44f),
                        cornerRadius = CornerRadius(7f, 7f),
                        style = Stroke(width = 3f),
                    )
                } else {
                    val arrow = Path().apply {
                        moveTo(meScreen.x, meScreen.y - 24f)
                        lineTo(meScreen.x + 18f, meScreen.y + 18f)
                        lineTo(meScreen.x, meScreen.y + 9f)
                        lineTo(meScreen.x - 18f, meScreen.y + 18f)
                        close()
                    }
                    drawPath(path = arrow, color = Color(0xFF00E5FF))
                    drawPath(path = arrow, color = Color(0xFF0B0E14), style = Stroke(width = 3.5f))
                }
            }
        }

        // 우측 하단 네이티브 확대/축소 [+] [-] 컨트롤
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "＋",
                color = T800Colors.HudCyan,
                fontSize = 16.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier
                    .background(Color(0xE60B0E14))
                    .border(1.dp, T800Colors.HudCyan, RectangleShape)
                    .clickable { zoom = min(17, zoom + 1) }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            )
            Text(
                text = "－",
                color = T800Colors.HudCyan,
                fontSize = 16.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier
                    .background(Color(0xE60B0E14))
                    .border(1.dp, T800Colors.HudCyan, RectangleShape)
                    .clickable { zoom = max(10, zoom - 1) }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }

        // 좌측 하단 실시간 네이티브 지도 상태 배지
        Text(
            text = "네이티브GIS Z$zoom · 타일${NativeTileStore.loadedBaseTilesCount} · 소통${NativeTileStore.loadedWmsTilesCount} · 핀${pinpoints.size}",
            color = T800Colors.HudCyan,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(6.dp)
                .background(Color(0xD90B0E14))
                .border(1.dp, T800Colors.BorderMetal, RectangleShape)
                .padding(horizontal = 6.dp, vertical = 3.dp),
        )

        // 핀포인트 탭 시 나타나는 네이티브 상세 팝업 카드
        val sel = selectedPin
        if (sel != null) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(8.dp)
                    .widthIn(max = 280.dp)
                    .background(Color(0xF20B0E14))
                    .border(1.5.dp, sel.color, RectangleShape)
                    .padding(9.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "[${sel.badge}] ${sel.incident.locationText.ifBlank { "대구 구간" }}",
                        color = sel.color,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "✕",
                        color = T800Colors.TextMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.clickable { selectedPin = null },
                    )
                }
                Text(
                    text = sel.incident.title,
                    color = T800Colors.TextPrimary,
                    fontSize = 11.sp,
                )
                Text(
                    text = "출처: ${sel.incident.sourceName.ifBlank { "대구교통센터" }}${if (sel.incident.timeRange.isNotBlank()) " · ${sel.incident.timeRange}" else ""} · 내 위치에서 ${sel.distKm}km",
                    color = T800Colors.TextMuted,
                    fontSize = 10.sp,
                )
            }
        }
    }
}
