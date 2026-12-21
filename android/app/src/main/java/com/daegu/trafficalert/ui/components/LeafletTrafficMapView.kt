package com.daegu.trafficalert.ui.components

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Typeface
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import com.daegu.trafficalert.data.StandaloneTrafficEngine
import com.daegu.trafficalert.domain.CctvMatcher
import com.daegu.trafficalert.domain.CongestionLevel
import com.daegu.trafficalert.domain.DaeguCctvNode
import com.daegu.trafficalert.domain.FrequentCorridor
import com.daegu.trafficalert.domain.FrequentPlace
import com.daegu.trafficalert.domain.MatchedCctv
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.daegu.trafficalert.domain.ForecastLevel
import com.daegu.trafficalert.domain.PlaceCongestionForecast
import kotlinx.coroutines.delay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.daegu.trafficalert.data.LiveItsIncident
import com.daegu.trafficalert.domain.WaypointLatLng
import com.daegu.trafficalert.ui.theme.T800Colors
import kotlinx.coroutines.flow.MutableStateFlow
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private val DEFAULT_DAEGU_CENTER = WaypointLatLng(35.8714, 128.6014)
private const val MERC_ORIGIN = 20037508.342789244
private const val MIN_ZOOM_FLOAT = 10.0f
private const val MAX_ZOOM_FLOAT = 20.5f
private const val MAX_TILE_Z = 19
private const val BASE_TILE_PX = 480f
private const val APP_USER_AGENT =
    "DaeguTrafficAlert/1.0 (Android 14; NativeComposeMap; +https://github.com/cinero21-lgtm/daegu-traffic-alert)"

/**
 * WebView를 완전히 제거한 100% 네이티브 Kotlin 타일 다운로더 + 메모리 캐시.
 * - Z8~Z19 고배율 OSM 한글 도로 타일(차단/실패 시 Carto Voyager 자동 폴백) 및 다크 타일 지원
 * - 대구교통센터 공식 GeoServer WMS(atms3:moct_link) 실시간 도로 소통 투명 PNG 타일(Z10~Z19, 60초 갱신) 지원
 */
private object NativeTileStore {
    // [치명 수정] 타일 캐시 상한을 "엔트리 280개"가 아니라 실제 픽셀 바이트 기준으로 변경.
    // 256x256 ARGB_8888 타일 1장 = 256KB, 280장 ≈ 70MB 상주가 저RAM 기기 OOM 을 유발했다.
    private const val TILE_CACHE_BUDGET_BYTES = 24 * 1024 * 1024
    private val cache = object : LruCache<String, ImageBitmap>(TILE_CACHE_BUDGET_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            maxOf(1, value.width * value.height * 4)
    }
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
        if (z !in 8..MAX_TILE_Z || x !in 0..maxIdx || y !in 0..maxIdx) return null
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
        if (z !in 10..MAX_TILE_Z) return null
        val span = (2.0 * MERC_ORIGIN) / (1 shl z)
        val minX = -MERC_ORIGIN + x * span
        val maxX = minX + span
        val maxY = MERC_ORIGIN - y * span
        val minY = maxY - span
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

private val DAEGU_VECTOR_ROADS = listOf(
    listOf(35.8520 to 128.5100, 35.8570 to 128.5560, 35.8648 to 128.5933, 35.8590 to 128.6260, 35.8430 to 128.6800),
    listOf(35.8280 to 128.6120, 35.8580 to 128.6105, 35.8730 to 128.6095, 35.8860 to 128.6115, 35.8942 to 128.5910, 35.9025 to 128.5565),
    listOf(35.8280 to 128.6180, 35.8475 to 128.6245, 35.8590 to 128.6260, 35.8778 to 128.6285, 35.8995 to 128.6235, 35.9069 to 128.6119),
    listOf(35.8190 to 128.5370, 35.8415 to 128.5830, 35.8330 to 128.6225),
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

private fun zoomParams(zoomFloat: Float): Pair<Int, Float> {
    val clamped = zoomFloat.coerceIn(MIN_ZOOM_FLOAT, MAX_ZOOM_FLOAT)
    val baseZ = min(MAX_TILE_Z, floor(clamped).toInt().coerceAtLeast(10))
    val subScale = 2.0.pow((clamped - baseZ).toDouble()).toFloat()
    return baseZ to (BASE_TILE_PX * subScale)
}

private fun latLngToWorldPx(lat: Double, lng: Double, zoomFloat: Float): Pair<Double, Double> {
    val (baseZ, tilePx) = zoomParams(zoomFloat)
    val clampedLat = lat.coerceIn(-85.0511, 85.0511)
    val sinY = sin(clampedLat * PI / 180.0).coerceIn(-0.9999, 0.9999)
    val scale = tilePx.toDouble() * (1 shl baseZ)
    val wx = ((lng + 180.0) / 360.0) * scale
    val wy = (0.5 - ln((1.0 + sinY) / (1.0 - sinY)) / (4.0 * PI)) * scale
    return wx to wy
}

private fun worldPxToLatLng(wx: Double, wy: Double, zoomFloat: Float): WaypointLatLng {
    val (baseZ, tilePx) = zoomParams(zoomFloat)
    val scale = tilePx.toDouble() * (1 shl baseZ)
    val lng = (wx / scale) * 360.0 - 180.0
    val n = PI - (2.0 * PI * wy) / scale
    val lat = (180.0 / PI) * atan(0.5 * (exp(n) - exp(-n)))
    return WaypointLatLng(lat.coerceIn(35.45, 36.25), lng.coerceIn(128.15, 129.10))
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
    val borderColor: Color,
    val isFlashing: Boolean,
    val isExtremeBlack: Boolean,
    val isNoCctvWhite: Boolean,
    val distKm: Double,
)

private data class PinVisualStyle(
    val badge: String,
    val fillColor: Color,
    val ringColor: Color,
    val isFlashing: Boolean,
    val isExtremeBlack: Boolean,
    val isNoCctvWhite: Boolean,
)

private fun resolvePinVisualStyle(inc: LiveItsIncident): PinVisualStyle {
    val noCctv = inc.cctvCatalogLoaded && inc.nearbyCctvs.isEmpty()
    val level = CongestionLevel.fromRaw(inc.congestionLevel)
    val isForecastSurge = inc.category.contains("예상") || inc.category.contains("급증") || inc.title.contains("정체예상")
    val base = if (isForecastSurge) {
        PinVisualStyle(
            badge = "정체예상·급증",
            fillColor = Color(0xFFFF3D00),      // 정체예상·교통량급증: 강렬한 주홍-적색 대형 램프
            ringColor = Color(0xFFFF1744),
            isFlashing = true,
            isExtremeBlack = false,
            isNoCctvWhite = false,
        )
    } else if (level != null) {
        when (level) {
            CongestionLevel.EXTREME -> PinVisualStyle(
                badge = "극심정체",
                fillColor = Color(0xFF09090B),      // 극심한 정체: 검정색 코어
                ringColor = Color(0xFFFF1744),      // + 강렬한 붉은색 이중 고속 점멸
                isFlashing = true,
                isExtremeBlack = true,
                isNoCctvWhite = false,
            )
            CongestionLevel.SEVERE -> PinVisualStyle(
                badge = "심한정체",
                fillColor = Color(0xFFFF1744),      // 심한 정체: 강렬한 붉은색
                ringColor = Color(0xFFFF1744),      // + 고속 점멸
                isFlashing = true,
                isExtremeBlack = false,
                isNoCctvWhite = false,
            )
            CongestionLevel.MODERATE -> PinVisualStyle(
                badge = "정체",
                fillColor = Color(0xFFF97316),      // 정체(서행): 주황색
                ringColor = Color(0xFFF97316),
                isFlashing = false,
                isExtremeBlack = false,
                isNoCctvWhite = false,
            )
            CongestionLevel.LIGHT -> PinVisualStyle(
                badge = "경미정체",
                fillColor = Color(0xFFEAB308),      // 경미한 정체: 노랑색
                ringColor = Color(0xFFEAB308),
                isFlashing = false,
                isExtremeBlack = false,
                isNoCctvWhite = false,
            )
            CongestionLevel.FREE -> PinVisualStyle(
                badge = "원활",
                fillColor = Color(0xFF10B981),
                ringColor = Color(0xFF10B981),
                isFlashing = false,
                isExtremeBlack = false,
                isNoCctvWhite = false,
            )
        }
    } else {
        val cat = inc.category
        val det = inc.title
        val isAcc = cat.contains("사고") || cat.contains("통제") || det.contains("사고") || det.contains("통제") || inc.isFullControl
        val isWork = cat.contains("공사") || cat.contains("작업") || det.contains("공사") || det.contains("작업")
        val isStop = cat.contains("정지")
        val isCong = cat.contains("정체") || cat.contains("급증") || cat.contains("CONGESTION") || cat.contains("SURGE")
        when {
            isAcc -> PinVisualStyle("사고·통제", Color(0xFFFF1744), Color(0xFFFF1744), isFlashing = true, isExtremeBlack = false, isNoCctvWhite = false)
            isWork -> PinVisualStyle("도로공사", Color(0xFFFF1744), Color(0xFFFF1744), isFlashing = true, isExtremeBlack = false, isNoCctvWhite = false)
            isStop -> PinVisualStyle("정지차량", Color(0xFF09090B), Color(0xFFFF1744), isFlashing = true, isExtremeBlack = true, isNoCctvWhite = false)
            isCong -> PinVisualStyle("정체", Color(0xFFFF1744), Color(0xFFFF1744), isFlashing = true, isExtremeBlack = false, isNoCctvWhite = false)
            else -> PinVisualStyle("돌발", Color(0xFFFF1744), Color(0xFFFF1744), isFlashing = true, isExtremeBlack = false, isNoCctvWhite = false)
        }
    }
    // 주변에 연결 가능한 공개 CCTV가 없으면 핀포인트를 흰색으로 표현
    return if (noCctv) {
        base.copy(
            fillColor = Color(0xFFFFFFFF),
            ringColor = Color(0xFFCBD5E1),
            isFlashing = false,
            isExtremeBlack = false,
            isNoCctvWhite = true,
        )
    } else {
        base
    }
}

/**
 * 대시보드 내장 지도 및 전체화면 지도가 100% 동일하게 공유하는 순수 네이티브 Compose GIS 지도.
 * 1) [◎ 내 위치] 원클릭 내 위치 즉시 이동 (권한 미허용 시 즉시 권한 요청 후 이동)
 * 2) 두 손가락 벌리기/좁히기(Pinch-to-Zoom) 60fps 연속 확대·축소 (손가락 중심점 기준 정밀 줌)
 * 3) Z10.0 ~ Z20.5 초고배율(교차로·차로·건물 수준) 확대 지원
 * 4) 대시보드와 전체화면 양쪽 모두 동일한 터치·버튼·핀포인트 팝업 동작 보장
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
    centerMyLocationSeq: Int = 0,
    focusedLatLng: WaypointLatLng? = null,
    showTrafficLayer: Boolean = true,
    mapTheme: String = "LIGHT",
    nearbyEnabled: Boolean = true,
    nearbyRadiusKm: Int = 3,
    hasLocationPermission: Boolean = false,
    controlsBottomPadding: Dp = 8.dp,
    showBottomCenterCard: Boolean = true,
    showTopFrequentPill: Boolean = true,
    frequentPlaces: List<FrequentPlace> = emptyList(),
    frequentCorridors: List<FrequentCorridor> = emptyList(),
    placeForecasts: Map<String, PlaceCongestionForecast> = emptyMap(),
    cctvCatalog: List<DaeguCctvNode> = emptyList(),
    customAlertImagePath: String? = null,
    onAttachAlertImage: () -> Unit = {},
    onPinCurrentLocation: (Double, Double) -> Unit = { _, _ -> },
    onRegisterPlace: (String, Double, Double) -> Unit = { _, _, _ -> },
    onDeletePlace: (String) -> Unit = {},
    onMapTouchingChange: (Boolean) -> Unit = {},
    onUserDrag: () -> Unit = {},
    /**
     * 사용자가 핀/CCTV 점이 아닌 "빈 지도" 를 탭했을 때 그 지점의 위경도를 알린다.
     *上层(화면) 이 좌표로 앱이 이미 수집한 공개 CCTV 중 가까운 것 찾아 목록·재생으로 연결한다.
     */
    onMapTap: (Double, Double) -> Unit = { _, _ -> },
    onMyLocationClicked: () -> Unit = {},
    onEngineReady: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val tileVersion by NativeTileStore.versionFlow.collectAsState()
    var wmsMinuteTick by remember { mutableStateOf(0) }
    LaunchedEffect(showTrafficLayer) {
        if (!showTrafficLayer) return@LaunchedEffect
        while (true) {
            delay(60_000L)
            wmsMinuteTick += 1
        }
    }
    var canvasSize by remember { mutableStateOf(IntSize(800, 600)) }
    var zoomFloat by remember { mutableFloatStateOf(if (viewMode == "NAVI") 16.2f else 13.2f) }
    var liveGps by remember { mutableStateOf<WaypointLatLng?>(null) }
    var liveBearing by remember { mutableFloatStateOf(0f) }

    var localLocPerm by remember(hasLocationPermission) {
        mutableStateOf(
            hasLocationPermission ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        )
    }
    var pendingMoveToMyLoc by remember { mutableStateOf(false) }

    val effectiveUserPos = userLatLng ?: liveGps
    val effectiveBearing = if (bearingDeg != 0f) bearingDeg else liveBearing

    var centerLat by remember { mutableStateOf(effectiveUserPos?.lat ?: DEFAULT_DAEGU_CENTER.lat) }
    var centerLng by remember { mutableStateOf(effectiveUserPos?.lng ?: DEFAULT_DAEGU_CENTER.lng) }
    var selectedPin by remember { mutableStateOf<DrawnPinScreenPos?>(null) }
    var selectedStarPlace by remember { mutableStateOf<FrequentPlace?>(null) }
    var showRegisterPlaceDialog by remember { mutableStateOf(false) }
    var registerUseGps by remember { mutableStateOf(false) }
    var registerNameInput by remember { mutableStateOf("") }
    var toastBanner by remember { mutableStateOf<String?>(null) }
    var activeCctvDialogTitle by remember { mutableStateOf<String?>(null) }
    var activeCctvDialogList by remember { mutableStateOf<List<MatchedCctv>>(emptyList()) }
    var hasCenteredOnUserAtLaunch by remember { mutableStateOf(effectiveUserPos != null) }
    var hasAutoFittedInitialPins by remember { mutableStateOf(false) }
    val renderedPins = remember { CopyOnWriteArrayList<DrawnPinScreenPos>() }
    val renderedStarPlaces = remember { CopyOnWriteArrayList<Triple<FrequentPlace, Float, Float>>() }
    val renderedCctvDots = remember { CopyOnWriteArrayList<Triple<DaeguCctvNode, Float, Float>>() }

    LaunchedEffect(toastBanner) {
        if (toastBanner != null) {
            delay(3200)
            toastBanner = null
        }
    }

    val locPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { res ->
        val granted = res[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            res[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        localLocPerm = granted
        if (granted) {
            pendingMoveToMyLoc = true
        }
    }

    // 대시보드 및 전체화면 어디서든 실시간 내 위치(GPS/네트워크) 능동 수신
    @SuppressLint("MissingPermission")
    DisposableEffect(localLocPerm) {
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val listener = object : LocationListener {
            override fun onLocationChanged(loc: Location) {
                val next = WaypointLatLng(loc.latitude, loc.longitude)
                liveGps = next
                if (loc.hasBearing()) liveBearing = loc.bearing
                if (pendingMoveToMyLoc) {
                    pendingMoveToMyLoc = false
                    centerLat = next.lat
                    centerLng = next.lng
                    zoomFloat = max(zoomFloat, 16.5f)
                }
            }
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        if (localLocPerm && manager != null) {
            runCatching {
                val initial = manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                    ?: manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                if (initial != null) {
                    liveGps = WaypointLatLng(initial.latitude, initial.longitude)
                    if (pendingMoveToMyLoc) {
                        pendingMoveToMyLoc = false
                        centerLat = initial.latitude
                        centerLng = initial.longitude
                        zoomFloat = max(zoomFloat, 16.5f)
                    }
                }
                if (manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 3f, listener)
                }
                if (manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                    manager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 3500L, 6f, listener)
                }
            }
        }
        onDispose {
            if (manager != null) {
                runCatching { manager.removeUpdates(listener) }
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun jumpToMyLocation() {
        onMyLocationClicked()
        selectedPin = null
        if (!localLocPerm) {
            pendingMoveToMyLoc = true
            locPermLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                )
            )
            return
        }
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val freshLastKnown = runCatching {
            val candidates = listOfNotNull(
                manager?.getLastKnownLocation(LocationManager.GPS_PROVIDER),
                manager?.getLastKnownLocation(LocationManager.NETWORK_PROVIDER),
                manager?.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER),
            )
            candidates.maxByOrNull { it.time }?.let { WaypointLatLng(it.latitude, it.longitude) }
        }.getOrNull()
        val target = liveGps ?: freshLastKnown ?: userLatLng
        if (target != null) {
            liveGps = target
            centerLat = target.lat
            centerLng = target.lng
            zoomFloat = max(zoomFloat, 16.5f)
            pendingMoveToMyLoc = false
        } else {
            pendingMoveToMyLoc = true
        }
        // 최신 실시간 GPS 좌표 능동 1회 요청 (Android 11+ getCurrentLocation)
        if (manager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val provider = when {
                manager.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
                manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                else -> null
            }
            if (provider != null) {
                runCatching {
                    manager.getCurrentLocation(provider, null, context.mainExecutor) { loc ->
                        if (loc != null) {
                            val next = WaypointLatLng(loc.latitude, loc.longitude)
                            liveGps = next
                            if (loc.hasBearing()) liveBearing = loc.bearing
                            centerLat = next.lat
                            centerLng = next.lng
                            zoomFloat = max(zoomFloat, 16.5f)
                            pendingMoveToMyLoc = false
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        onEngineReady("NATIVE_COMPOSE_GIS")
    }

    LaunchedEffect(viewMode) {
        zoomFloat = if (viewMode == "NAVI") max(zoomFloat, 16.5f) else min(zoomFloat, 13.0f)
    }

    // 앱 로딩 완료 시 내 현재 위치를 파악해 내 위치 중심으로 지도를 즉시 펼친다.
    LaunchedEffect(localLocPerm) {
        if (localLocPerm && !hasCenteredOnUserAtLaunch) {
            jumpToMyLocation()
        }
    }

    LaunchedEffect(effectiveUserPos, autoFollow) {
        if (effectiveUserPos != null && !hasCenteredOnUserAtLaunch) {
            hasCenteredOnUserAtLaunch = true
            centerLat = effectiveUserPos.lat
            centerLng = effectiveUserPos.lng
            zoomFloat = max(zoomFloat, 15.2f)
        } else if (autoFollow && effectiveUserPos != null) {
            centerLat = effectiveUserPos.lat
            centerLng = effectiveUserPos.lng
        }
    }

    LaunchedEffect(centerMyLocationSeq) {
        if (centerMyLocationSeq > 0) {
            jumpToMyLocation()
        }
    }

    // 정체가 풀려 핀포인트 목록에서 사라진 이벤트가 선택 팝업으로 남아 있지 않도록 즉시 정리
    LaunchedEffect(pinpoints) {
        val currentSel = selectedPin
        if (currentSel != null) {
            val stillExists = pinpoints.any {
                it.locationText == currentSel.incident.locationText &&
                    it.category == currentSel.incident.category
            }
            if (!stillExists) {
                selectedPin = null
            }
        }
    }

    LaunchedEffect(pinpoints.size) {
        // 위치 권한이 없고 내 위치가 아직 없을 때만 대구 전체 핀 중심으로 폴백 (내 위치가 있으면 내 위치 중심 유지)
        if (!hasAutoFittedInitialPins && !hasCenteredOnUserAtLaunch && !localLocPerm && pinpoints.isNotEmpty() && !autoFollow) {
            hasAutoFittedInitialPins = true
            val lats = pinpoints.mapNotNull { it.lat } + listOfNotNull(effectiveUserPos?.lat)
            val lngs = pinpoints.mapNotNull { it.lng } + listOfNotNull(effectiveUserPos?.lng)
            if (lats.isNotEmpty() && lngs.isNotEmpty()) {
                centerLat = (lats.min() + lats.max()) / 2.0
                centerLng = (lngs.min() + lngs.max()) / 2.0
                val spanDeg = max(lats.max() - lats.min(), lngs.max() - lngs.min())
                zoomFloat = when {
                    spanDeg > 0.14 -> 11.4f
                    spanDeg > 0.07 -> 12.3f
                    spanDeg > 0.03 -> 13.3f
                    else -> 14.3f
                }
            }
        }
    }

    LaunchedEffect(fitPinsSeq) {
        if (fitPinsSeq > 0 && pinpoints.isNotEmpty()) {
            val lats = pinpoints.mapNotNull { it.lat } + listOfNotNull(effectiveUserPos?.lat)
            val lngs = pinpoints.mapNotNull { it.lng } + listOfNotNull(effectiveUserPos?.lng)
            if (lats.isNotEmpty() && lngs.isNotEmpty()) {
                centerLat = (lats.min() + lats.max()) / 2.0
                centerLng = (lngs.min() + lngs.max()) / 2.0
                val spanDeg = max(lats.max() - lats.min(), lngs.max() - lngs.min())
                zoomFloat = when {
                    spanDeg > 0.14 -> 11.4f
                    spanDeg > 0.07 -> 12.3f
                    spanDeg > 0.03 -> 13.3f
                    else -> 14.3f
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
            zoomFloat = if (spanDeg > 0.08) 12.8f else 13.8f
        }
    }

    LaunchedEffect(focusedLatLng) {
        val target = focusedLatLng ?: return@LaunchedEffect
        centerLat = target.lat
        centerLng = target.lng
        zoomFloat = max(zoomFloat, 16.0f)
        val matched = pinpoints.firstOrNull {
            it.lat != null && it.lng != null &&
                abs(it.lat - target.lat) < 0.0008 &&
                abs(it.lng - target.lng) < 0.0008
        }
        if (matched != null) {
            val u = effectiveUserPos ?: DEFAULT_DAEGU_CENTER
            val st = resolvePinVisualStyle(matched)
            selectedPin = DrawnPinScreenPos(
                incident = matched,
                x = 0f,
                y = 0f,
                badge = st.badge,
                color = st.fillColor,
                borderColor = st.ringColor,
                isFlashing = st.isFlashing,
                isExtremeBlack = st.isExtremeBlack,
                isNoCctvWhite = st.isNoCctvWhite,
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
    val fastFlash by pulseAnim.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(420, easing = LinearEasing), RepeatMode.Reverse),
        label = "extremeFastFlash",
    )
    val customAlertBitmap = remember(customAlertImagePath) {
        customAlertImagePath?.let { path ->
            runCatching {
                // [치명 수정] 카메라 원본(4000x3000 등)을 그대로 디코드하면 ARGB_8888 기준 약 48MB 를
                // 메인 스레드에서 단발 할당해 ANR/OOM 이 난다. 경계만 먼저 읽어 축소 비율을 구한 뒤 샘플링한다.
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                val longEdge = maxOf(bounds.outWidth, bounds.outHeight)
                var sample = 1
                while (longEdge > 0 && longEdge / sample > 1024) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeFile(path, opts)?.asImageBitmap()
            }.getOrNull()
        }
    }
    // [신규] 지도 탭 좌표 → 위경도 변환. pointerInput 의 키가 density 로 고정되어 있어
    // 매重组마다 갱신되는 좌표 참조가 필요하다 (rememberUpdatedState).
    val tapToLatLng = rememberUpdatedState<(Float, Float) -> WaypointLatLng?> { sx, sy ->
        val (cwx, cwy) = latLngToWorldPx(centerLat, centerLng, zoomFloat)
        val topLeftX = cwx - canvasSize.width / 2.0
        val topLeftY = cwy - canvasSize.height / 2.0
        worldPxToLatLng(topLeftX + sx, topLeftY + sy, zoomFloat)
    }
    val onMapTapState = rememberUpdatedState(onMapTap)
    val frequentActivePins = remember(pinpoints) {
        pinpoints.filter { it.frequentRouteTag.isNotBlank() }
    }
    // 지도 스크롤 중 현재 화면 중심(centerLat, centerLng) 기준 반경 2km 정체·돌발 & 가장 가까운 실시간 CCTV 실시간 계산
    val centerAreaLabel = remember(centerLat, centerLng) {
        StandaloneTrafficEngine.nearestDaeguLocationLabel(centerLat, centerLng)
    }
    val centerNearbyPins = remember(centerLat, centerLng, pinpoints) {
        pinpoints.filter { inc ->
            val la = inc.lat ?: return@filter false
            val ln = inc.lng ?: return@filter false
            haversineKmMap(centerLat, centerLng, la, ln) <= 2.0
        }
    }
    val centerNearbyCctvs = remember(centerLat, centerLng, cctvCatalog) {
        CctvMatcher.findNearby(centerLat, centerLng, cctvCatalog, maxRadiusKm = 2.0, maxCount = 3)
    }

    // [높음 수정] Canvas 라벨 글자 크기는 px 단위라 그대로 두면 3x 밀도 기기에서 10sp 수준으로 뭉개진다.
    // density 와 시스템 글꼴 배율(fontScale) 을 반영해 12sp 기준으로 환산한다.
    val density = LocalDensity.current
    val mapTextSizePx = 12f * density.fontScale * density.density
    val tapSlopPx = 8f * density.density
    val pinHitRadiusPx = 26f * density.density
    val cctvHitRadiusPx = 24f * density.density

    val isDark = mapTheme == "DARK"
    val bgPaper = if (isDark) Color(0xFF141E2B) else Color(0xFFE8EEF5)

    val labelPaint = remember(density, isDark) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = mapTextSizePx
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
    }
    val landmarkPaint = remember(density, isDark) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            // [중간 수정] 라이트맵 배경(#E8EEF5) 위 지명색 #64748B 는 대비 약 4.1:1 로 AA(4.5:1) 미달.
            // 테마에 따라 진/밝은 지명색을 갈라 대비를 확보한다.
            color = android.graphics.Color.parseColor(if (isDark) "#CBD5E1" else "#334155")
            textSize = mapTextSizePx
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
    }

    Box(
        modifier = modifier
            .background(bgPaper)
            .clipToBounds()
            .onSizeChanged { if (it.width > 0 && it.height > 0) canvasSize = it },
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                // 부모 스크롤(verticalScroll) 가로채기 원천 차단 + 두 손가락 거리 비율 직접 계산(Pinch Zoom) + 드래그 + 핀 탭
                .pointerInput(density) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        onMapTouchingChange(true)
                        var totalMovePx = 0f
                        var maxPointers = 1
                        val tapStart = down.position
                        var prevPinchDist = 0f
                        var prevPinchMid: Offset? = null
                        var prevSinglePos = down.position

                        try {
                            do {
                                val event = awaitPointerEvent()
                                val active = event.changes.filter { it.pressed }
                                val pressedCount = active.size
                                if (pressedCount > maxPointers) maxPointers = pressedCount

                                val cw = max(1, canvasSize.width).toDouble()
                                val ch = max(1, canvasSize.height).toDouble()
                                val oldZoom = zoomFloat

                                if (pressedCount >= 2) {
                                    val p0 = active[0].position
                                    val p1 = active[1].position
                                    val currDist = hypot((p1.x - p0.x).toDouble(), (p1.y - p0.y).toDouble()).toFloat()
                                    val currMid = Offset((p0.x + p1.x) / 2f, (p0.y + p1.y) / 2f)

                                    if (prevPinchDist > 10f && currDist > 10f && prevPinchMid != null) {
                                        val scaleRatio = (currDist / prevPinchDist).coerceIn(0.5f, 2.0f)
                                        val panDx = (currMid.x - prevPinchMid.x).toDouble()
                                        val panDy = (currMid.y - prevPinchMid.y).toDouble()
                                        if (abs(scaleRatio - 1f) > 0.002f || hypot(panDx, panDy) > 0.5) {
                                            totalMovePx += 50f
                                            onUserDrag()
                                            val (oldCwx, oldCwy) = latLngToWorldPx(centerLat, centerLng, oldZoom)
                                            val focalDx = currMid.x.toDouble() - cw / 2.0
                                            val focalDy = currMid.y.toDouble() - ch / 2.0
                                            val focalLatLng = worldPxToLatLng(oldCwx + focalDx, oldCwy + focalDy, oldZoom)

                                            val nextZoom = (oldZoom + log2(scaleRatio)).coerceIn(MIN_ZOOM_FLOAT, MAX_ZOOM_FLOAT)
                                            val (newFocalWx, newFocalWy) = latLngToWorldPx(focalLatLng.lat, focalLatLng.lng, nextZoom)
                                            val newCenter = worldPxToLatLng(
                                                newFocalWx - focalDx - panDx,
                                                newFocalWy - focalDy - panDy,
                                                nextZoom,
                                            )
                                            zoomFloat = nextZoom
                                            centerLat = newCenter.lat
                                            centerLng = newCenter.lng
                                        }
                                    }
                                    prevPinchDist = currDist
                                    prevPinchMid = currMid
                                    event.changes.forEach { it.consume() }
                                } else if (pressedCount == 1) {
                                    val curPos = active[0].position
                                    if (prevPinchDist > 0f) {
                                        // 2손가락→1손가락 전환 직후 좌표 점프 방지
                                        prevPinchDist = 0f
                                        prevPinchMid = null
                                        prevSinglePos = curPos
                                    } else {
                                        val dx = curPos.x - prevSinglePos.x
                                        val dy = curPos.y - prevSinglePos.y
                                        val stepDist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                                        if (stepDist > 1.0f) {
                                            totalMovePx += stepDist
                                            onUserDrag()
                                            val (cwx, cwy) = latLngToWorldPx(centerLat, centerLng, oldZoom)
                                            val next = worldPxToLatLng(
                                                cwx - dx.toDouble(),
                                                cwy - dy.toDouble(),
                                                oldZoom,
                                            )
                                            centerLat = next.lat
                                            centerLng = next.lng
                                            prevSinglePos = curPos
                                        }
                                    }
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                        } finally {
                            onMapTouchingChange(false)
                        }

                        // 움직임이 거의 없는 단일 터치였다면 핀포인트 탭(Hit-test)으로 처리
                        // [높음 수정] 탭 임계값/히트반경을 px 하드코딩하지 않고 dp 기준으로 환산
                        if (maxPointers == 1 && totalMovePx < tapSlopPx) {
                            val snapshotPins = renderedPins.toList()
                            val hit = snapshotPins.minByOrNull {
                                hypot((it.x - tapStart.x).toDouble(), (it.y - tapStart.y).toDouble())
                            }
                            if (hit != null && hypot((hit.x - tapStart.x).toDouble(), (hit.y - tapStart.y).toDouble()) <= pinHitRadiusPx) {
                                selectedPin = hit
                                selectedStarPlace = null
                                if (hit.incident.lat != null && hit.incident.lng != null) {
                                    centerLat = hit.incident.lat
                                    centerLng = hit.incident.lng
                                }
                            } else {
                                // 등록된 ★ 별 마커 탭 시 정체예상 + 인근 실시간 CCTV 카드 열기
                                val starHit = renderedStarPlaces.toList().minByOrNull {
                                    hypot((it.second - tapStart.x).toDouble(), (it.third - tapStart.y).toDouble())
                                }
                                if (starHit != null && hypot((starHit.second - tapStart.x).toDouble(), (starHit.third - tapStart.y).toDouble()) <= pinHitRadiusPx) {
                                    selectedStarPlace = starHit.first
                                    selectedPin = null
                                    centerLat = starHit.first.lat
                                    centerLng = starHit.first.lng
                                } else {
                                    // 지도 위 CCTV 카메라 아이콘 직접 탭 시 실시간 CCTV 즉시 열기
                                    val cctvHit = renderedCctvDots.toList().minByOrNull {
                                        hypot((it.second - tapStart.x).toDouble(), (it.third - tapStart.y).toDouble())
                                    }
                                    if (cctvHit != null && hypot((cctvHit.second - tapStart.x).toDouble(), (cctvHit.third - tapStart.y).toDouble()) <= cctvHitRadiusPx) {
                                        val node = cctvHit.first
                                        val nearList = CctvMatcher.findNearby(node.lat, node.lng, cctvCatalog, maxRadiusKm = 1.5, maxCount = 3)
                                            .ifEmpty { listOf(MatchedCctv(node, 0.0)) }
                                        activeCctvDialogTitle = node.name
                                        activeCctvDialogList = nearList
                                        selectedPin = null
                                        selectedStarPlace = null
                                    } else {
                                        // [신규] 핀도 ★도 CCTV도 아닌 지도를 탭하면 탭한 좌표를 알린다.
                                        selectedPin = null
                                        selectedStarPlace = null
                                        val tapped = tapToLatLng.value(tapStart.x, tapStart.y)
                                        if (tapped != null) onMapTapState.value(tapped.lat, tapped.lng)
                                    }
                                }
                            }
                        }
                    }
                },
        ) {
            @Suppress("UNUSED_VARIABLE")
            val vTick = tileVersion + wmsMinuteTick

            val w = size.width
            val h = size.height
            drawRect(color = bgPaper)

            val (baseZ, tileRenderPx) = zoomParams(zoomFloat)
            val (cwx, cwy) = latLngToWorldPx(centerLat, centerLng, zoomFloat)
            val topLeftX = cwx - w / 2.0
            val topLeftY = cwy - h / 2.0

            fun project(lat: Double, lng: Double): Offset {
                val (wx, wy) = latLngToWorldPx(lat, lng, zoomFloat)
                return Offset((wx - topLeftX).toFloat(), (wy - topLeftY).toFloat())
            }

            // 1) 오프라인/초기 0ms 대구 벡터 간선도로 & 지명 스켈레톤
            val skeletonRoadColor = if (isDark) Color(0xFF263547) else Color(0xFFCBD5E1)
            DAEGU_VECTOR_ROADS.forEach { poly ->
                for (i in 0 until poly.lastIndex) {
                    val p1 = project(poly[i].first, poly[i].second)
                    val p2 = project(poly[i + 1].first, poly[i + 1].second)
                    drawLine(color = skeletonRoadColor, start = p1, end = p2, strokeWidth = 8f)
                }
            }
            DAEGU_LANDMARKS.forEach { (name, lat, lng) ->
                val p = project(lat, lng)
                if (p.x in -60f..(w + 60f) && p.y in -30f..(h + 30f)) {
                    drawCircle(color = Color(0xFF64748B), radius = 5f, center = p)
                    drawContext.canvas.nativeCanvas.drawText(name, p.x + 9f, p.y + 8f, landmarkPaint)
                }
            }

            // 2) 실시간 OSM/Carto 도로 타일 + 대구교통센터 공식 WMS 소통 타일 (연속 핀치 줌 스케일 적용)
            val minTx = floor(topLeftX / tileRenderPx).toInt()
            val maxTx = floor((topLeftX + w) / tileRenderPx).toInt()
            val minTy = floor(topLeftY / tileRenderPx).toInt()
            val maxTy = floor((topLeftY + h) / tileRenderPx).toInt()
            val tInt = tileRenderPx.roundToInt() + 2

            for (tx in minTx..maxTx) {
                for (ty in minTy..maxTy) {
                    val dx = (tx * tileRenderPx - topLeftX).roundToInt()
                    val dy = (ty * tileRenderPx - topLeftY).roundToInt()
                    val baseBmp = NativeTileStore.getBaseTile(baseZ, tx, ty, isDark)
                    if (baseBmp != null) {
                        drawImage(
                            image = baseBmp,
                            dstOffset = IntOffset(dx, dy),
                            dstSize = IntSize(tInt, tInt),
                        )
                    }
                    if (showTrafficLayer) {
                        val wmsBmp = NativeTileStore.getDaeguWmsTile(baseZ, tx, ty)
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

            // 3.5) 스마트폰 GPS로 학습된 자주 가는 경로선(황금 점선) & 자주 가는 위치 마커
            frequentCorridors.forEach { corr ->
                val pFrom = project(corr.fromLat, corr.fromLng)
                val pTo = project(corr.toLat, corr.toLng)
                drawLine(
                    color = Color(0xAAFFD54F),
                    start = pFrom,
                    end = pTo,
                    strokeWidth = 6f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f), 0f),
                )
            }
            val newStarPlaces = mutableListOf<Triple<FrequentPlace, Float, Float>>()
            frequentPlaces.filter { it.isConfirmed }.forEach { fp ->
                val p = project(fp.lat, fp.lng)
                if (p.x in -80f..(w + 80f) && p.y in -60f..(h + 60f)) {
                    val fc = placeForecasts[fp.id]
                    val fcLevel = fc?.level ?: ForecastLevel.CLEAR
                    // 정체 조짐/예상/임박 시 별 마커 주변에 발광 경고 링 표시
                    if (fcLevel.rank >= ForecastLevel.WATCH.rank) {
                        val haloColor = when (fcLevel) {
                            ForecastLevel.IMMINENT -> Color(0xFFFF1744)
                            ForecastLevel.LIKELY -> Color(0xFFFF9100)
                            else -> Color(0xFFFFD54F)
                        }
                        drawCircle(
                            color = haloColor.copy(alpha = (1f - pulse) * 0.75f),
                            radius = 22f + pulse * 30f,
                            center = p,
                            style = Stroke(width = 4.5f),
                        )
                    }
                    // 5각 황금 별(★) 벡터 마커 + 그림자
                    drawCircle(color = Color(0x66000000), radius = 22f, center = Offset(p.x + 2f, p.y + 3f))
                    drawCircle(color = Color(0xF00B1220), radius = 21f, center = p)
                    drawCircle(color = Color(0xFFFFD54F), radius = 21f, center = p, style = Stroke(width = 3f))
                    val starPath = Path().apply {
                        val outerR = 14.5f
                        val innerR = 6.5f
                        for (i in 0 until 10) {
                            val angle = Math.toRadians(-90.0 + i * 36.0)
                            val r = if (i % 2 == 0) outerR else innerR
                            val sx = p.x + (r * cos(angle)).toFloat()
                            val sy = p.y + (r * sin(angle)).toFloat()
                            if (i == 0) moveTo(sx, sy) else lineTo(sx, sy)
                        }
                        close()
                    }
                    drawPath(path = starPath, color = Color(0xFFFFD54F))
                    drawPath(path = starPath, color = Color(0xFF09090B), style = Stroke(width = 1.5f))

                    // 등록 위치 이름 + 정체 예상 라벨 알약
                    val fcTag = if (fcLevel.rank >= ForecastLevel.WATCH.rank) " · ${fcLevel.shortBadge}" else ""
                    val starLabel = "★ ${fp.name.take(8)}$fcTag"
                    val tw = labelPaint.measureText(starLabel)
                    val lx = (p.x - tw / 2f - 10f).coerceIn(4f, (w - tw - 24f).coerceAtLeast(4f))
                    val ly = p.y + 24f
                    val borderC = when (fcLevel) {
                        ForecastLevel.IMMINENT -> Color(0xFFFF1744)
                        ForecastLevel.LIKELY -> Color(0xFFFF9100)
                        else -> Color(0xFFFFD54F)
                    }
                    drawRoundRect(
                        color = Color(0xEC090D16),
                        topLeft = Offset(lx, ly),
                        size = Size(tw + 20f, 36f),
                        cornerRadius = CornerRadius(8f, 8f),
                    )
                    drawRoundRect(
                        color = borderC,
                        topLeft = Offset(lx, ly),
                        size = Size(tw + 20f, 36f),
                        cornerRadius = CornerRadius(8f, 8f),
                        style = Stroke(width = 2.2f),
                    )
                    drawContext.canvas.nativeCanvas.drawText(starLabel, lx + 10f, ly + 26f, labelPaint)
                    newStarPlaces.add(Triple(fp, p.x, p.y))
                }
            }
            renderedStarPlaces.clear()
            renderedStarPlaces.addAll(newStarPlaces)

            // 4) 내 위치 기준 반경 N km(기본 3km) 점선 레이더 원
            val uPos = effectiveUserPos ?: DEFAULT_DAEGU_CENTER
            val meScreen = project(uPos.lat, uPos.lng)
            if (nearbyEnabled && nearbyRadiusKm > 0) {
                val edgeLat = uPos.lat + (nearbyRadiusKm / 111.32)
                val edgeScreen = project(edgeLat, uPos.lng)
                val radPx = abs(meScreen.y - edgeScreen.y)
                if (radPx in 12f..6000f) {
                    drawCircle(
                        color = Color(0x1400A8FF),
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

            // 4.5) 현재 지도 화면 중심 주변 실시간 공개 CCTV 카메라 모양 대형 아이콘(탭 시 바로 재생)
            val newCctvDots = mutableListOf<Triple<DaeguCctvNode, Float, Float>>()
            if (zoomFloat >= 11.5f && cctvCatalog.isNotEmpty()) {
                val visibleCctvs = CctvMatcher.findNearby(centerLat, centerLng, cctvCatalog, maxRadiusKm = 4.0, maxCount = 16)
                visibleCctvs.forEach { m ->
                    val cp = project(m.node.lat, m.node.lng)
                    if (cp.x in 32f..(w - 32f) && cp.y in 32f..(h - 32f)) {
                        // 1) 그림자 + 대형 원형 시안 테두리 배지 (반지름 27px — 폴드 고해상도에서도 한눈에 식별)
                        drawCircle(color = Color(0x66000000), radius = 29f, center = Offset(cp.x + 2.5f, cp.y + 3.5f))
                        drawCircle(color = Color(0xF20A1220), radius = 27f, center = cp)
                        drawCircle(color = Color(0xFF00E5FF), radius = 27f, center = cp, style = Stroke(width = 3.5f))

                        // 2) CCTV 카메라 실루엣 (기둥 마운트 + 경사진 카메라 본체 + 전면 렌즈 후드 + 붉은 LIVE LED)
                        // 마운트 기둥(좌측) & 지지 암
                        drawLine(
                            color = Color(0xFF94A3B8),
                            start = Offset(cp.x - 16f, cp.y - 4f),
                            end = Offset(cp.x - 16f, cp.y + 13f),
                            strokeWidth = 3.5f,
                        )
                        drawLine(
                            color = Color(0xFF94A3B8),
                            start = Offset(cp.x - 16f, cp.y + 7f),
                            end = Offset(cp.x - 5f, cp.y + 3f),
                            strokeWidth = 3.2f,
                        )
                        // 카메라 본체 (도로를 비추듯 살짝 아래로 기울어진 사다리꼴 바디)
                        val camBody = Path().apply {
                            moveTo(cp.x - 11f, cp.y - 11f)
                            lineTo(cp.x + 12f, cp.y - 4f)
                            lineTo(cp.x + 9f, cp.y + 7f)
                            lineTo(cp.x - 14f, cp.y + 0f)
                            close()
                        }
                        drawPath(path = camBody, color = Color.White)
                        // 전면 렌즈 & 차양(후드)
                        val camLens = Path().apply {
                            moveTo(cp.x + 12f, cp.y - 2f)
                            lineTo(cp.x + 19f, cp.y + 0f)
                            lineTo(cp.x + 16f, cp.y + 8f)
                            lineTo(cp.x + 9f, cp.y + 6f)
                            close()
                        }
                        drawPath(path = camLens, color = Color(0xFF00E5FF))
                        // 상단 실시간 녹화 표시 붉은 LED 점
                        drawCircle(color = Color(0xFFFF1744), radius = 3.4f, center = Offset(cp.x - 5f, cp.y - 5.5f))

                        newCctvDots.add(Triple(m.node, cp.x, cp.y))
                    }
                }
            }
            renderedCctvDots.clear()
            renderedCctvDots.addAll(newCctvDots)

            // 현재 지도 화면 중심 조준점(스크롤 시 이 지점 기준 정체·CCTV 자동 탐색)
            val cx = w / 2f
            val cy = h / 2f
            drawLine(color = Color(0xAA00E5FF), start = Offset(cx - 12f, cy), end = Offset(cx + 12f, cy), strokeWidth = 2.5f)
            drawLine(color = Color(0xAA00E5FF), start = Offset(cx, cy - 12f), end = Offset(cx, cy + 12f), strokeWidth = 2.5f)
            drawCircle(color = Color(0x8800E5FF), radius = 16f, center = Offset(cx, cy), style = Stroke(width = 1.8f))

            // 5) 대구 전역 실시간 정체·정체예상·돌발 대형 원형 램프 마커 + 2D 라벨 겹침 방지
            val newDrawnPins = mutableListOf<DrawnPinScreenPos>()
            val placedLabelRects = mutableListOf<android.graphics.RectF>()
            pinpoints.forEach { inc ->
                val lat = inc.lat ?: return@forEach
                val lng = inc.lng ?: return@forEach
                val p = project(lat, lng)
                val dKm = (haversineKmMap(uPos.lat, uPos.lng, lat, lng) * 10.0).roundToInt() / 10.0
                val inRad = !nearbyEnabled || dKm <= nearbyRadiusKm
                val st = resolvePinVisualStyle(inc)
                val isFrequent = inc.frequentRouteTag.isNotBlank()
                val isCongestionLamp = st.isFlashing ||
                    st.badge.contains("정체") ||
                    st.badge.contains("사고") ||
                    st.badge.contains("통제")

                if (p.x in -140f..(w + 140f) && p.y in -140f..(h + 140f)) {
                    val lampR = when {
                        st.isNoCctvWhite -> 22f
                        st.isFlashing -> 28f
                        isCongestionLamp -> 24f
                        else -> 20f
                    }
                    val lampCenter = Offset(p.x, p.y)

                    // 1) 대형 원형 램프 외곽 확산 펄스 링 & 발광 글로우
                    if (st.isFlashing || isCongestionLamp) {
                        val glowColor = if (st.isNoCctvWhite) Color(0xFF94A3B8) else Color(0xFFFF1744)
                        drawCircle(
                            color = glowColor.copy(alpha = 0.28f + fastFlash * 0.24f),
                            radius = lampR + 10f + fastFlash * 10f,
                            center = lampCenter,
                        )
                        drawCircle(
                            color = glowColor.copy(alpha = (1f - pulse) * 0.88f),
                            radius = lampR + 8f + pulse * 44f,
                            center = lampCenter,
                            style = Stroke(width = 5.5f),
                        )
                    } else {
                        drawCircle(
                            color = st.ringColor.copy(alpha = (1f - pulse) * (if (inRad) 0.55f else 0.30f)),
                            radius = lampR + 6f + pulse * 24f,
                            center = lampCenter,
                            style = Stroke(width = 3.5f),
                        )
                    }

                    // 자주 가는 경로/위치에 발생한 이벤트는 황금 링 추가 강조
                    if (isFrequent) {
                        drawCircle(
                            color = Color(0xFFFFD54F).copy(alpha = 0.95f),
                            radius = lampR + 7f,
                            center = lampCenter,
                            style = Stroke(width = 3.8f),
                        )
                    }

                    // 2) 입체 그림자 + 대형 원형 램프 본체
                    drawCircle(
                        color = Color(0x66000000),
                        radius = lampR + 2f,
                        center = Offset(lampCenter.x + 2.5f, lampCenter.y + 3.5f),
                    )
                    val mainLampColor = when {
                        st.isNoCctvWhite -> Color(0xFFFFFFFF)
                        st.isExtremeBlack -> Color(0xFFFF1744).copy(alpha = 0.60f + 0.40f * fastFlash) // 극심정체: 깜빡이는 대형 적색 램프 + 검정 코어
                        st.isFlashing -> Color(0xFFFF1744).copy(alpha = 0.55f + 0.45f * fastFlash)     // 사고·공사·정체예상·심한정체: 붉은색 깜빡임 점멸
                        isCongestionLamp -> Color(0xFFFF1744)                                           // 일반 정체 지점: 대형 붉은 원형 램프
                        else -> st.fillColor
                    }
                    drawCircle(color = mainLampColor, radius = lampR, center = lampCenter)
                    drawCircle(
                        color = when {
                            st.isNoCctvWhite -> Color(0xFF1E293B)
                            st.isExtremeBlack -> Color(0xFFFFD54F).copy(alpha = fastFlash)
                            else -> Color.White
                        },
                        radius = lampR,
                        center = lampCenter,
                        style = Stroke(width = 3.8f),
                    )
                    if (st.isExtremeBlack) {
                        // 극심 정체: 대형 적색 램프 중앙에 검정 코어
                        drawCircle(color = Color(0xFF09090B), radius = lampR * 0.46f, center = lampCenter)
                    } else {
                        // 램프 렌즈 광택 하이라이트
                        drawCircle(
                            color = if (st.isNoCctvWhite) Color(0xFF475569) else Color.White.copy(alpha = 0.65f),
                            radius = lampR * 0.25f,
                            center = Offset(lampCenter.x - lampR * 0.28f, lampCenter.y - lampR * 0.28f),
                        )
                    }

                    // 3) 2D 충돌 회피 라벨 (인접 핀 글자가 서로 겹치지 않도록 자동 배치/생략)
                    val shortTitle = inc.locationText.ifBlank { inc.title }.let { raw ->
                        if (raw.length > 9) raw.take(8).trimEnd() + "…" else raw
                    }
                    val sev = if (inc.severity.isNotBlank() && inc.severity != "실시간") " ${inc.severity}" else ""
                    val starPrefix = if (isFrequent) "★" else ""
                    val cctvSuffix = if (inc.nearbyCctvs.isNotEmpty()) " 📹" else ""
                    val label = "$starPrefix[${st.badge}] $shortTitle$sev$cctvSuffix"
                    val tw = labelPaint.measureText(label)
                    val boxW = tw + 24f
                    val boxH = 40f
                    val baseLx = (lampCenter.x + lampR + 8f).coerceIn(4f, (w - boxW - 4f).coerceAtLeast(4f))
                    val candidateYs = listOf(
                        lampCenter.y - boxH / 2f,
                        lampCenter.y - lampR - boxH - 6f,
                        lampCenter.y + lampR + 6f,
                    )
                    var chosenRect: android.graphics.RectF? = null
                    for (candY in candidateYs) {
                        val clampedY = candY.coerceIn(88f, (h - boxH - 88f).coerceAtLeast(88f))
                        val rect = android.graphics.RectF(baseLx - 4f, clampedY - 4f, baseLx + boxW + 4f, clampedY + boxH + 4f)
                        if (placedLabelRects.none { android.graphics.RectF.intersects(it, rect) }) {
                            chosenRect = android.graphics.RectF(baseLx, clampedY, baseLx + boxW, clampedY + boxH)
                            placedLabelRects.add(rect)
                            break
                        }
                    }
                    if (chosenRect != null) {
                        drawRoundRect(
                            color = if (st.isExtremeBlack) Color(0xF509090B) else Color(0xE60B0E14),
                            topLeft = Offset(chosenRect.left, chosenRect.top),
                            size = Size(boxW, boxH),
                            cornerRadius = CornerRadius(6f, 6f),
                        )
                        drawRoundRect(
                            color = if (st.isFlashing) st.ringColor.copy(alpha = fastFlash) else st.ringColor,
                            topLeft = Offset(chosenRect.left, chosenRect.top),
                            size = Size(boxW, boxH),
                            cornerRadius = CornerRadius(6f, 6f),
                            style = Stroke(width = if (st.isFlashing) 2.8f else 2.0f),
                        )
                        drawContext.canvas.nativeCanvas.drawText(label, chosenRect.left + 12f, chosenRect.top + 29f, labelPaint)
                    }
                }

                newDrawnPins.add(
                    DrawnPinScreenPos(
                        incident = inc,
                        x = p.x,
                        y = p.y,
                        badge = st.badge,
                        color = st.fillColor,
                        borderColor = st.ringColor,
                        isFlashing = st.isFlashing,
                        isExtremeBlack = st.isExtremeBlack,
                        isNoCctvWhite = st.isNoCctvWhite,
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
            rotate(degrees = effectiveBearing, pivot = meScreen) {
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

        val pillShape = RoundedCornerShape(10.dp)
        val cardShape = RoundedCornerShape(14.dp)

        // 좌측 상단: 자주 가는 경로/위치 현재 출발시각 이벤트 발생 시 원클릭 팝업 배지
        if (showTopFrequentPill && frequentActivePins.isNotEmpty() && selectedPin == null) {
            val topFreq = frequentActivePins.first()
            val topSt = resolvePinVisualStyle(topFreq)
            Text(
                text = "★ 자주가는길 ${topSt.badge} ${frequentActivePins.size}건",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(pillShape)
                    .background(if (topSt.isExtremeBlack) Color(0xE809090B) else Color(0xE6B91C1C))
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .border(1.5.dp, Color(0xFFFFD54F), pillShape)
                    .clickable {
                        val u = effectiveUserPos ?: DEFAULT_DAEGU_CENTER
                        val lat = topFreq.lat ?: DEFAULT_DAEGU_CENTER.lat
                        val lng = topFreq.lng ?: DEFAULT_DAEGU_CENTER.lng
                        centerLat = lat
                        centerLng = lng
                        zoomFloat = max(zoomFloat, 15.5f)
                        selectedPin = DrawnPinScreenPos(
                            incident = topFreq,
                            x = 0f,
                            y = 0f,
                            badge = topSt.badge,
                            color = topSt.fillColor,
                            borderColor = topSt.ringColor,
                            isFlashing = topSt.isFlashing,
                            isExtremeBlack = topSt.isExtremeBlack,
                            isNoCctvWhite = topSt.isNoCctvWhite,
                            distKm = (haversineKmMap(u.lat, u.lng, lat, lng) * 10.0).roundToInt() / 10.0,
                        )
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }

        // 우측 하단: 세련된 라운드 글래스 [◎ 내 위치] + [★ 위치등록] (두 손가락 핀치 줌 지원으로 +/- 버튼 제거)
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 10.dp, bottom = controlsBottomPadding),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "★ 위치등록",
                color = Color(0xFF09090B),
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(pillShape)
                    .background(Color(0xF0FFD54F))
                    .clickable {
                        registerUseGps = false
                        registerNameInput = centerAreaLabel.replace(" 인근", "")
                        showRegisterPlaceDialog = true
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
            Text(
                text = if (effectiveUserPos != null) "◎ 내 위치" else "◎ 위치찾기",
                color = T800Colors.BgPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(pillShape)
                    .background(Color(0xF200E5FF))
                    .clickable { jumpToMyLocation() }
                    .padding(horizontal = 11.dp, vertical = 8.dp),
            )
        }

        // 좌측 하단: 지도 스크롤 연동 '이 화면 중심 도로정체 · 실시간 CCTV' 라이브 카드
        if (showBottomCenterCard) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 10.dp, bottom = controlsBottomPadding, end = 108.dp)
                .clip(cardShape)
                .background(Color(0xE80A0F18))
                .border(1.dp, Color(0x6600E5FF), cardShape)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // 화면에 가장 위험한 구간이 표기되도록 "첫 번째 핀"이 아니라 등급 최악값을 고른다
            val worstPin = centerNearbyPins.maxWithOrNull(
                compareBy<LiveItsIncident> { it.isFullControl }
                    .thenBy { CongestionLevel.fromRaw(it.congestionLevel)?.rank ?: 0 }
            )
            val statusSummary = if (centerNearbyPins.isNotEmpty()) {
                val worstBadge = worstPin?.let { resolvePinVisualStyle(it).badge } ?: "정체"
                "정체·돌발 ${centerNearbyPins.size}건 ($worstBadge)"
            } else {
                "반경 2km 소통 원활"
            }
            Text(
                text = "📍 $centerAreaLabel · $statusSummary",
                color = if (centerNearbyPins.isNotEmpty()) Color(0xFFFFB74D) else Color(0xFF69F0AE),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
            if (centerNearbyCctvs.isNotEmpty()) {
                val nearest = centerNearbyCctvs.first()
                Text(
                    text = "📹 이 구역 CCTV 보기 · ${nearest.node.name} (${nearest.distanceKm}km)",
                    color = T800Colors.BgPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF00E5FF))
                        .clickable {
                            activeCctvDialogTitle = centerAreaLabel
                            activeCctvDialogList = centerNearbyCctvs
                        }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                )
            } else {
                Text(
                    text = "⚪ 이 구역 반경 2km 내 공개 CCTV 없음",
                    color = T800Colors.TextMuted,
                    fontSize = 12.sp,
                )
            }
        }
        }

        // 핀포인트 탭 또는 자주 가는 경로 이벤트 선택 시 나타나는 세련된 글래스 상세 팝업 카드
        val sel = selectedPin
        if (sel != null) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 46.dp, start = 10.dp, end = 10.dp)
                    .widthIn(max = 310.dp)
                    .clip(cardShape)
                    .background(if (sel.isExtremeBlack) Color(0xFA09090B) else Color(0xF20B101A))
                    .border(1.5.dp, sel.borderColor, cardShape)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        // 등급 배지는 탭 순간 스냅샷이 아니라 현재 이벤트 기준으로 다시 계산한다
                        text = "[${resolvePinVisualStyle(sel.incident).badge}] ${sel.incident.locationText.ifBlank { "대구 구간" }}",
                        color = if (sel.isExtremeBlack) Color(0xFFFF5252) else sel.borderColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        text = "✕",
                        color = T800Colors.TextMuted,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics {
                                contentDescription = "상세 팝업 닫기"
                                role = Role.Button
                            }
                            .clickable { selectedPin = null },
                    )
                }
                if (customAlertBitmap != null) {
                    Image(
                        bitmap = customAlertBitmap,
                        contentDescription = "사용자 첨부 알림 이미지",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(115.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, sel.borderColor, RoundedCornerShape(8.dp)),
                    )
                }
                if (sel.incident.frequentRouteTag.isNotBlank()) {
                    Text(
                        text = "★ ${sel.incident.frequentRouteTag}",
                        color = Color(0xFFFFD54F),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    text = sel.incident.title,
                    color = T800Colors.TextPrimary,
                    fontSize = 12.sp,
                )
                // 거리도 탭 순간 스냅샷이 아니라 현재 위치 기준으로 다시 계산한다
                val liveDistKm = remember(sel.incident.lat, sel.incident.lng, effectiveUserPos) {
                    val lat = sel.incident.lat
                    val lng = sel.incident.lng
                    if (lat == null || lng == null) {
                        sel.distKm
                    } else {
                        val u = effectiveUserPos ?: DEFAULT_DAEGU_CENTER
                        (haversineKmMap(u.lat, u.lng, lat, lng) * 10.0).roundToInt() / 10.0
                    }
                }
                val extraInfo = buildString {
                    if (sel.incident.roadClass.isNotBlank()) append("${sel.incident.roadClass} · ")
                    if (sel.incident.standstillScore >= 50) append("정지보조 ${sel.incident.standstillScore}% · ")
                    append("${sel.incident.sourceName.ifBlank { "대구교통센터" }}")
                    if (sel.incident.timeRange.isNotBlank()) append(" ${sel.incident.timeRange}")
                    append(" · ${liveDistKm}km")
                }
                Text(
                    text = extraInfo,
                    color = T800Colors.TextMuted,
                    fontSize = 12.sp,
                )
                if (sel.incident.nearbyCctvs.isNotEmpty()) {
                    val nearestCctv = sel.incident.nearbyCctvs.first()
                    Text(
                        text = "📹 인근 실시간 CCTV 보기 · ${nearestCctv.node.name} (${nearestCctv.distanceKm}km)",
                        color = T800Colors.BgPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF00E5FF))
                            .clickable {
                                activeCctvDialogTitle = sel.incident.locationText.ifBlank { sel.incident.title }
                                activeCctvDialogList = sel.incident.nearbyCctvs
                            }
                            .padding(horizontal = 9.dp, vertical = 7.dp),
                    )
                } else if (sel.isNoCctvWhite) {
                    Text(
                        text = "⚪ 인근에 연결 가능한 CCTV가 없습니다.",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF1E293B))
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (customAlertBitmap != null) "🖼 팝업 이미지 변경" else "🖼 알림 팝업 이미지 첨부",
                        color = T800Colors.BgPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(Color(0xFF38BDF8))
                            .clickable { onAttachAlertImage() }
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                    )
                    Text(
                        text = "닫기",
                        color = T800Colors.TextMuted,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .border(1.dp, T800Colors.BorderMetal, RoundedCornerShape(7.dp))
                            .clickable { selectedPin = null }
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                    )
                }
            }
        }

        // 등록 완료 토스트 배너
        val banner = toastBanner
        if (banner != null) {
            Text(
                text = banner,
                color = Color(0xFF09090B),
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 60.dp, start = 16.dp, end = 16.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xF5FFD54F))
                    .border(1.5.dp, Color.White, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }

        // ★ 등록 위치 탭 시 나타나는 스마트 정체예상 + 인근 실시간 CCTV 직결 카드
        val starSel = selectedStarPlace
        if (starSel != null) {
            val fc = placeForecasts[starSel.id]
            val fcLevel = fc?.level ?: ForecastLevel.CLEAR
            val fcColor = when (fcLevel) {
                ForecastLevel.IMMINENT -> Color(0xFFFF1744)
                ForecastLevel.LIKELY -> Color(0xFFFF9100)
                ForecastLevel.WATCH -> Color(0xFFFFD54F)
                ForecastLevel.CLEAR -> Color(0xFF00E676)
            }
            val starCctvs = remember(starSel.id, cctvCatalog) {
                CctvMatcher.findNearby(starSel.lat, starSel.lng, cctvCatalog, maxRadiusKm = 2.5, maxCount = 3)
            }
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 56.dp, start = 12.dp, end = 12.dp)
                    .widthIn(max = 320.dp)
                    .clip(cardShape)
                    .background(Color(0xF6090D16))
                    .border(2.dp, fcColor, cardShape)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "★ ${starSel.name} · ${fcLevel.labelKo}${if (fc != null) " (${fc.riskScore}점)" else ""}",
                        color = fcColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "✕",
                        color = T800Colors.TextMuted,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 36.dp, minHeight = 36.dp)
                            .clickable { selectedStarPlace = null },
                    )
                }
                val avgSpd = fc?.currentAvgSpeedKmh
                Text(
                    text = "예측: ${fcLevel.etaKo}${if (avgSpd != null) " · 주변 평균 ${avgSpd.roundToInt()}km/h" else ""}",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (fc != null && fc.reasons.isNotEmpty()) {
                    fc.reasons.take(3).forEach { r ->
                        Text(
                            text = "• $r",
                            color = Color(0xFFFFE082),
                            fontSize = 11.sp,
                        )
                    }
                } else {
                    Text(
                        text = "• 반경 2.5km 내 속도 급락·돌발 유입 징후 없음",
                        color = T800Colors.TextMuted,
                        fontSize = 11.sp,
                    )
                }
                if (starCctvs.isNotEmpty()) {
                    val c0 = starCctvs.first()
                    Text(
                        text = "📹 이 위치 실시간 CCTV 보기 · ${c0.node.name} (${c0.distanceKm}km)",
                        color = T800Colors.BgPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 44.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF00E5FF))
                            .clickable {
                                activeCctvDialogTitle = "★ ${starSel.name}"
                                activeCctvDialogList = starCctvs
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                } else {
                    Text(
                        text = "⚪ 반경 2.5km 내 연결 가능한 공개 CCTV가 없습니다.",
                        color = T800Colors.TextMuted,
                        fontSize = 11.sp,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "🗑 이 위치 삭제",
                        color = Color(0xFFFF5252),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .border(1.dp, Color(0xFFFF5252), RoundedCornerShape(7.dp))
                            .clickable {
                                onDeletePlace(starSel.id)
                                selectedStarPlace = null
                                toastBanner = "★ '${starSel.name}' 위치를 삭제했습니다"
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    )
                    Text(
                        text = "닫기",
                        color = T800Colors.TextMuted,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .border(1.dp, T800Colors.BorderMetal, RoundedCornerShape(7.dp))
                            .clickable { selectedStarPlace = null }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    )
                }
            }
        }

        // [★ 위치등록] 스마트 등록 팝업 (지도 중심 또는 현재 GPS 선택 + 이름/프리셋 지정)
        if (showRegisterPlaceDialog) {
            val targetLat = if (registerUseGps && effectiveUserPos != null) effectiveUserPos.lat else centerLat
            val targetLng = if (registerUseGps && effectiveUserPos != null) effectiveUserPos.lng else centerLng
            val targetAreaHint = StandaloneTrafficEngine.nearestDaeguLocationLabel(targetLat, targetLng)
            Dialog(
                onDismissRequest = { showRegisterPlaceDialog = false },
                properties = DialogProperties(usePlatformDefaultWidth = false),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFA090D16))
                        .border(1.5.dp, Color(0xFFFFD54F), RoundedCornerShape(16.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "★ 자주 가는 위치 등록 (정체예상 · CCTV 감시)",
                        color = Color(0xFFFFD54F),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "📍 현재 지도 중심",
                            color = if (!registerUseGps) Color(0xFF09090B) else Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (!registerUseGps) Color(0xFFFFD54F) else Color(0xFF1E293B))
                                .clickable {
                                    registerUseGps = false
                                    registerNameInput = StandaloneTrafficEngine.nearestDaeguLocationLabel(centerLat, centerLng).replace(" 인근", "")
                                }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                        )
                        Text(
                            text = if (effectiveUserPos != null) "◎ 내 현재 GPS" else "◎ GPS 대기중",
                            color = if (registerUseGps) Color(0xFF09090B) else Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (registerUseGps) Color(0xFF00E676) else Color(0xFF1E293B))
                                .clickable {
                                    if (effectiveUserPos != null) {
                                        registerUseGps = true
                                        registerNameInput = StandaloneTrafficEngine.nearestDaeguLocationLabel(effectiveUserPos.lat, effectiveUserPos.lng).replace(" 인근", "")
                                    } else {
                                        jumpToMyLocation()
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                        )
                    }
                    Text(
                        text = "선택 좌표: $targetAreaHint (${"%.4f".format(targetLat)}, ${"%.4f".format(targetLng)})",
                        color = T800Colors.TextMuted,
                        fontSize = 11.sp,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("집", "회사", "학교·학원", "단골").forEach { preset ->
                            Text(
                                text = preset,
                                color = Color(0xFFFFD54F),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF141C2B))
                                    .border(1.dp, Color(0x88FFD54F), RoundedCornerShape(8.dp))
                                    .clickable { registerNameInput = preset }
                                    .padding(horizontal = 9.dp, vertical = 5.dp),
                            )
                        }
                    }
                    OutlinedTextField(
                        value = registerNameInput,
                        onValueChange = { registerNameInput = it },
                        label = { Text("위치 이름 (예: 회사, 범어동 집)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "취소",
                            color = T800Colors.TextMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .border(1.dp, T800Colors.BorderMetal, RoundedCornerShape(8.dp))
                                .clickable { showRegisterPlaceDialog = false }
                                .padding(vertical = 10.dp, horizontal = 12.dp),
                        )
                        Text(
                            text = "★ 위치 등록 저장",
                            color = Color(0xFF09090B),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier
                                .weight(2f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFFFFD54F))
                                .clickable {
                                    val finalName = registerNameInput.trim().ifBlank { targetAreaHint }
                                    onRegisterPlace(finalName, targetLat, targetLng)
                                    showRegisterPlaceDialog = false
                                    toastBanner = "★ '$finalName' 등록 완료 · 정체예상 감시 시작!"
                                }
                                .padding(vertical = 10.dp, horizontal = 12.dp),
                        )
                    }
                }
            }
        }

        // 실시간 대구 ATMS + ITS 공개 CCTV 네이티브 HLS 뷰어 다이얼로그
        val cctvTitle = activeCctvDialogTitle
        if (cctvTitle != null && activeCctvDialogList.isNotEmpty()) {
            DaeguCctvPlayerDialog(
                pinTitle = cctvTitle,
                matchedCctvs = activeCctvDialogList,
                onDismiss = {
                    activeCctvDialogTitle = null
                    activeCctvDialogList = emptyList()
                },
            )
        }
    }
}
