package com.daegu.trafficalert.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.daegu.trafficalert.data.LiveItsIncident
import com.daegu.trafficalert.domain.WaypointLatLng
import org.json.JSONArray
import org.json.JSONObject

private val DEFAULT_DAEGU_CENTER = WaypointLatLng(35.8714, 128.6014)

@Volatile
private var cachedInlinedLeafletHtml: String? = null

/**
 * Android targetSdk=35 환경에서 file:// 상대경로 차단 및 OSM Referer 누락(418 Access blocked)을
 * 완벽히 우회하기 위해 assets/leaflet/{leaflet.css, leaflet.js, daegu_map.html}을 단일 HTML로 인라인 조합해
 * 유효한 HTTPS BaseURL("https://daegu-traffic-alert.app/")로 로드한다.
 */
private fun loadInlinedLeafletHtml(context: Context): String {
    cachedInlinedLeafletHtml?.let { return it }
    val css = context.assets.open("leaflet/leaflet.css").bufferedReader(Charsets.UTF_8).use { it.readText() }
    val js = context.assets.open("leaflet/leaflet.js").bufferedReader(Charsets.UTF_8).use { it.readText() }
    val tpl = context.assets.open("leaflet/daegu_map.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
    val full = tpl
        .replace("<!-- __LEAFLET_CSS__ -->", "<style>\n$css\n</style>")
        .replace("<!-- __LEAFLET_JS__ -->", "<script>\n$js\n</script>")
    cachedInlinedLeafletHtml = full
    return full
}

private class LeafletJsBridge(
    private val mainHandler: Handler = Handler(Looper.getMainLooper()),
    private val onDrag: () -> Unit,
    private val onEngineReady: (String) -> Unit,
) {
    @JavascriptInterface
    fun onUserDrag() {
        mainHandler.post { onDrag() }
    }

    @JavascriptInterface
    fun onMapEngineReady(engine: String) {
        mainHandler.post { onEngineReady(engine) }
    }
}

/**
 * 대시보드 내장 지도와 전체화면 주행 지도가 공유하는 Leaflet 1.9.4 + 대구교통센터 WMS/WFS 핀포인트 지도 뷰.
 * - LAYER_TYPE_HARDWARE 강제 지정을 제거해 삼성 OneUI 세로 스크롤(verticalScroll) 내 검은 텍스처 현상을 방지.
 * - MATCH_PARENT LayoutParams + ResizeObserver(invalidateSize) + HTTPS BaseURL 인라인 로딩 적용.
 */
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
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
    val context = LocalContext.current
    val inlinedHtml = remember { loadInlinedLeafletHtml(context) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var mapReady by remember { mutableStateOf(false) }

    LaunchedEffect(
        webViewRef,
        mapReady,
        userLatLng,
        speedKmh,
        bearingDeg,
        routePoints,
        pinpoints,
        autoFollow,
        focusedLatLng,
        viewMode,
        pointerStyle,
        fitRouteSeq,
        fitPinsSeq,
        showTrafficLayer,
        mapTheme,
        nearbyEnabled,
        nearbyRadiusKm,
    ) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (!mapReady) return@LaunchedEffect
        val u = userLatLng ?: routePoints.firstOrNull() ?: DEFAULT_DAEGU_CENTER
        val destPt = routePoints.lastOrNull() ?: WaypointLatLng(35.9080, 128.5830)
        val stateJson = JSONObject().apply {
            put("route", JSONArray().apply {
                routePoints.forEach { pt ->
                    put(JSONObject().apply { put("lat", pt.lat); put("lng", pt.lng) })
                }
            })
            put("userLat", u.lat)
            put("userLng", u.lng)
            put("destLat", destPt.lat)
            put("destLng", destPt.lng)
            put("hasGps", userLatLng != null)
            put("speedKmh", speedKmh ?: 0)
            put("bearingDeg", bearingDeg)
            put("autoFollow", autoFollow)
            put("viewMode", viewMode)
            put("pointerStyle", pointerStyle)
            put("fitSeq", fitRouteSeq)
            put("fitPinsSeq", fitPinsSeq)
            put("showTraffic", showTrafficLayer)
            put("mapTheme", mapTheme)
            put("nearbyEnabled", nearbyEnabled)
            put("nearbyRadiusKm", nearbyRadiusKm)
            if (focusedLatLng != null) {
                put("focusLat", focusedLatLng.lat)
                put("focusLng", focusedLatLng.lng)
            }
            put("incidents", JSONArray().apply {
                pinpoints.forEach { inc ->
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
            })
        }
        wv.evaluateJavascript("window.updateDriveState && window.updateDriveState($stateJson);", null)
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView.setWebContentsDebuggingEnabled(true)
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                setBackgroundColor(Color.parseColor("#DDE5ED"))
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.setGeolocationEnabled(true)
                settings.loadsImagesAutomatically = true
                settings.setSupportZoom(true)
                settings.builtInZoomControls = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                settings.userAgentString =
                    "Mozilla/5.0 (Linux; Android 14; SM-S918N) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

                setOnTouchListener { v, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_POINTER_DOWN ->
                            v.parent?.requestDisallowInterceptTouchEvent(true)
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                            v.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    false
                }

                addJavascriptInterface(
                    LeafletJsBridge(
                        onDrag = onUserDrag,
                        onEngineReady = onEngineReady,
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
                }
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        webViewRef = view
                        mapReady = true
                    }
                }
                loadDataWithBaseURL(
                    "https://daegu-traffic-alert.app/",
                    inlinedHtml,
                    "text/html",
                    "UTF-8",
                    null,
                )
            }
        },
        update = { wv ->
            wv.requestLayout()
        },
    )
}
