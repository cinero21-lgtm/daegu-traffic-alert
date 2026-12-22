package com.daegu.trafficalert

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.Modifier
import com.daegu.trafficalert.ui.theme.T800Colors
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.daegu.trafficalert.data.ActiveNavigationSession
import com.daegu.trafficalert.data.CachedAlertEntity
import com.daegu.trafficalert.data.LiveItsIncident
import com.daegu.trafficalert.data.ProfileSyncRepository
import com.daegu.trafficalert.data.StandaloneTrafficEngine
import com.daegu.trafficalert.data.TrafficDatabase
import com.daegu.trafficalert.data.TrafficPreferencesStore
import com.daegu.trafficalert.domain.NotificationPolicy
import com.daegu.trafficalert.domain.WaypointLatLng
import com.daegu.trafficalert.ui.screens.AlertDetailScreen
import com.daegu.trafficalert.ui.screens.DaeguMapScreen
import com.daegu.trafficalert.ui.screens.DashboardScreen
import com.daegu.trafficalert.ui.screens.IncidentListScreen
import com.daegu.trafficalert.ui.screens.ProfileSetupScreen
import com.daegu.trafficalert.data.AlertActivationGateStore
import com.daegu.trafficalert.monitor.TrafficMonitorService
import com.daegu.trafficalert.ui.screens.SplashScreen
import com.daegu.trafficalert.ui.theme.T800Theme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

sealed interface AppScreen {
    data object Dashboard : AppScreen
    data object Map : AppScreen
    data object Incidents : AppScreen
    data object Setup : AppScreen
    data class Detail(val alert: CachedAlertEntity) : AppScreen
}

class MainActivity : ComponentActivity() {
    private var notificationDeniedState by mutableStateOf(false)

    private val requestNotificationLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            notificationDeniedState = !granted
        }

    private val requestLocationLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
            val granted = res[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                res[Manifest.permission.ACCESS_COARSE_LOCATION] == true
            if (granted) {
                runCatching { TrafficMonitorService.start(this) }
            }
        }

    override fun onResume() {
        super.onResume()
        AlertActivationGateStore.recordUserAppLaunch(this)
    }

    override fun onPause() {
        AlertActivationGateStore.markAppPaused()
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        StandaloneTrafficEngine.attachContext(this)
        AlertActivationGateStore.recordUserAppLaunch(this)
        // Android 15(targetSdk 35)는 edge-to-edge 강제 → 상태바/제스처바/노치 인셋을 직접 반영해야 메뉴가 화면 밖으로 밀리지 않음
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        refreshNotificationPermission()

        val prefs = TrafficPreferencesStore(this)
        val alertDao = TrafficDatabase.get(this).alertDao()
        val syncRepo = ProfileSyncRepository(this, prefs)

        setContent {
            T800Theme {
                val scope = rememberCoroutineScope()
                val snapshot by prefs.snapshotFlow.collectAsState(initial = null)
                val drivingMode by prefs.drivingModeFlow.collectAsState(initial = false)
                val itsKey by prefs.itsApiKeyFlow.collectAsState(initial = "")
                val googleKey by prefs.googleMapsKeyFlow.collectAsState(initial = "")
                val serverUrl by prefs.customServerUrlFlow.collectAsState(initial = "")
                val notificationPolicy by prefs.notificationPolicyFlow.collectAsState(initial = NotificationPolicy())
                val nearbyEnabled by prefs.nearby3kmEnabledFlow.collectAsState(initial = true)
                val nearbyRadiusKm by prefs.nearbyRadiusKmFlow.collectAsState(initial = 3)
                val nearbySummary by prefs.nearbySummaryFlow.collectAsState(initial = "내 주변 3km 도로상황 감시 대기 중")
                val nearbyCount by prefs.nearbyEventCountFlow.collectAsState(initial = 0)
                val frequentPlaces by prefs.frequentPlacesFlow.collectAsState(initial = emptyList())
                val frequentCorridors by prefs.frequentCorridorsFlow.collectAsState(initial = emptyList())
                val customAlertImagePath by prefs.customAlertImagePathFlow.collectAsState(initial = null)
                val sourceTelemetry by StandaloneTrafficEngine.telemetryFlow.collectAsState()
                val cctvCatalog by StandaloneTrafficEngine.cctvCatalogFlow.collectAsState()
                val placeForecasts by StandaloneTrafficEngine.placeForecastsFlow.collectAsState()
                val forwardWarning by StandaloneTrafficEngine.forwardWarningFlow.collectAsState()
                val corridorAlert by StandaloneTrafficEngine.corridorAlertFlow.collectAsState()
                val commuteDecision by StandaloneTrafficEngine.commuteDecisionFlow.collectAsState()
                val alerts by alertDao.observeRecentAlerts().collectAsState(initial = emptyList())
                val imagePickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.GetContent()
                ) { uri ->
                    if (uri != null) {
                        scope.launch {
                            prefs.saveCustomAlertImageFromUri(uri)
                        }
                    }
                }
                var splashDone by rememberSaveable { mutableStateOf(false) }
                var screen by remember { mutableStateOf<AppScreen>(AppScreen.Dashboard) }
                var activeNav by remember { mutableStateOf<ActiveNavigationSession?>(null) }
                var nearbyPinpoints by remember { mutableStateOf<List<LiveItsIncident>>(emptyList()) }
                var navBusy by remember { mutableStateOf(false) }
                var navError by remember { mutableStateOf<String?>(null) }
                // [높음 수정] 경로 등록 여부를 별도로 관리한다. 스냅샷이 아직 없는 상태를
                // "경로 미설정" 으로 오인해 빈 화면 안내가 잘못 뜨던 문제의 원인이었다.
                var hasSavedProfile by remember { mutableStateOf<Boolean?>(null) }
                // [중간 수정] 위치 조회를 조합(composition) 중이 아니라 30초 주기로 갱신한다.
                // 조합 단계의 동기 IPC 호출은 리컴포지션마다 메인 스레드를 블로킹했다.
                var userGps by remember { mutableStateOf<Pair<Double, Double>?>(null) }
                var selectedCommutePresetId by remember { mutableStateOf<String?>(null) }

                LaunchedEffect(Unit) {
                    askLocationPermissionIfNeeded()
                    val hasLoc = ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                        ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    if (hasLoc) {
                        // 백그라운드 실시간 위치 기반 전방 정체/정체예상 음성 관제를 앱 실행 시 자동 활성화
                        runCatching { TrafficMonitorService.start(this@MainActivity) }
                    }
                    hasSavedProfile = prefs.getSavedProfile() != null
                    runCatching {
                        prefs.purgeLegacyAlertCacheIfNeeded(alertDao)
                        syncRepo.refreshDashboard("p_am_beomeo_buk")
                    }
                }

                // GPS 는 30초 주기로 갱신해 조합 단계의 블로킹 호출을 없앤다
                LaunchedEffect(Unit) {
                    while (true) {
                        userGps = readLastKnownGps()
                        delay(30_000)
                    }
                }

                // 대구 전역 실시간 교통 핀포인트(WFS 5단계 정체 + 레이더 돌발 + 공식 공사/사고 + 자주 가는 경로 매칭) 30초마다 상시 수집
                LaunchedEffect(itsKey, frequentPlaces, frequentCorridors) {
                    while (true) {
                        runCatching {
                            val allLive = StandaloneTrafficEngine.fetchDaeguAllLivePinpoints(
                                itsApiKey = itsKey,
                                frequentPlaces = frequentPlaces,
                                frequentCorridors = frequentCorridors,
                            )
                            // 실시간 정체·공사가 해소되면 이전 핀을 남기지 않고 즉시 비운다.
                            nearbyPinpoints = allLive
                            StandaloneTrafficEngine.evaluateRegisteredPlaceForecasts(
                                context = this@MainActivity,
                                places = frequentPlaces,
                                livePinpoints = nearbyPinpoints,
                                fireAlertIfNeeded = true,
                            )
                            StandaloneTrafficEngine.refreshCommuteRouteDecision(
                                context = this@MainActivity,
                                forcePresetId = selectedCommutePresetId,
                            )
                        }
                        delay(30_000)
                    }
                }

                // 앱 실행 중 반경 3km 실시간 대구 도로상황 + 스마트폰 GPS 기반 자주 가는 위치/경로 자동 학습
                LaunchedEffect(nearbyEnabled, nearbyRadiusKm, itsKey) {
                    if (!nearbyEnabled) return@LaunchedEffect
                    while (true) {
                        runCatching {
                            val loc = readLastKnownLocation()
                            if (loc != null) {
                                val speedKmh = if (loc.hasSpeed()) (loc.speed * 3.6f).toInt() else null
                                val bearingDeg = if (loc.hasBearing()) loc.bearing else null
                                val label = StandaloneTrafficEngine.nearestDaeguLocationLabel(loc.latitude, loc.longitude)
                                prefs.recordGpsForFrequentLearning(loc.latitude, loc.longitude, label, pinnedByUser = false, speedKmh = speedKmh)
                                StandaloneTrafficEngine.evaluateNearbyRadius(
                                    context = this@MainActivity,
                                    userLat = loc.latitude,
                                    userLng = loc.longitude,
                                    userBearingDeg = bearingDeg,
                                    userSpeedKmh = speedKmh,
                                    radiusKm = nearbyRadiusKm.toDouble(),
                                    itsApiKey = itsKey,
                                    fireAlertIfNeeded = true,
                                )
                            } else {
                                prefs.saveNearbySummary("GPS 위치 수신 대기 중 — 위치 권한을 허용해 주세요", 0)
                            }
                        }
                        delay(30_000)
                    }
                }

                if (!splashDone) {
                    SplashScreen(onFinished = { splashDone = true })
                    return@T800Theme
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(T800Colors.BgPrimary)
                        .safeDrawingPadding(),
                ) {
                when (val current = screen) {
                    AppScreen.Dashboard -> DashboardScreen(
                        snapshot = snapshot,
                        notificationDenied = notificationDeniedState,
                        notificationPolicy = notificationPolicy,
                        drivingMode = drivingMode,
                        navBusy = navBusy,
                        navError = navError,
                        nearbyEnabled = nearbyEnabled,
                        nearbyRadiusKm = nearbyRadiusKm,
                        nearbySummary = nearbySummary,
                        nearbyCount = nearbyCount,
                        livePinpoints = nearbyPinpoints,
                        recentAlerts = alerts,
                        activeNav = activeNav,
                        userLatLng = userGps?.let { WaypointLatLng(it.first, it.second) },
                        frequentPlaces = frequentPlaces,
                        frequentCorridors = frequentCorridors,
                        placeForecasts = placeForecasts,
                        forwardWarning = forwardWarning,
                        corridorAlert = corridorAlert,
                        commuteDecision = commuteDecision,
                        onSwitchCommutePreset = { presetId ->
                            selectedCommutePresetId = presetId
                            scope.launch {
                                StandaloneTrafficEngine.refreshCommuteRouteDecision(
                                    context = this@MainActivity,
                                    forcePresetId = presetId,
                                )
                            }
                        },
                        cctvCatalog = cctvCatalog,
                        customAlertImagePath = customAlertImagePath,
                        sourceTelemetry = sourceTelemetry,
                        hasSavedProfile = hasSavedProfile,
                        onAttachAlertImage = { imagePickerLauncher.launch("image/*") },
                        onPinCurrentLocation = { lat, lng ->
                            scope.launch {
                                val label = StandaloneTrafficEngine.nearestDaeguLocationLabel(lat, lng)
                                prefs.recordGpsForFrequentLearning(lat, lng, label, pinnedByUser = true)
                            }
                        },
                        onRegisterPlace = { name, lat, lng ->
                            scope.launch {
                                prefs.recordGpsForFrequentLearning(lat, lng, name, pinnedByUser = true)
                            }
                        },
                        onConfirmFrequentPlace = { id ->
                            scope.launch { prefs.confirmFrequentPlace(id) }
                        },
                        onDeleteFrequentPlace = { id ->
                            scope.launch { prefs.deleteFrequentPlace(id) }
                        },
                        onDeleteFrequentCorridor = { id ->
                            scope.launch { prefs.deleteFrequentCorridor(id) }
                        },
                        onToggleNearby = { enabled ->
                            scope.launch {
                                prefs.setNearby3kmEnabled(enabled)
                                if (enabled) {
                                    val gps = readLastKnownGps() ?: (35.8590 to 128.6260)
                                    StandaloneTrafficEngine.evaluateNearbyRadius(
                                        context = this@MainActivity,
                                        userLat = gps.first,
                                        userLng = gps.second,
                                        radiusKm = nearbyRadiusKm.toDouble(),
                                        itsApiKey = itsKey,
                                        fireAlertIfNeeded = true,
                                    )
                                }
                            }
                        },
                        onSelectNearbyRadius = { km ->
                            scope.launch {
                                prefs.setNearbyRadiusKm(km)
                                if (nearbyEnabled) {
                                    val gps = readLastKnownGps() ?: (35.8590 to 128.6260)
                                    StandaloneTrafficEngine.evaluateNearbyRadius(
                                        context = this@MainActivity,
                                        userLat = gps.first,
                                        userLng = gps.second,
                                        radiusKm = km.toDouble(),
                                        itsApiKey = itsKey,
                                        fireAlertIfNeeded = false,
                                    )
                                }
                            }
                        },
                        onToggleNotifications = { enabled ->
                            scope.launch { prefs.setNotificationsEnabled(enabled) }
                        },
                        onPauseNotifications = { minutes ->
                            scope.launch { prefs.pauseNotifications(minutes) }
                        },
                        onResumeNotifications = {
                            scope.launch { prefs.resumeNotifications() }
                        },
                        onStartImmediateDrive = { origin, dest ->
                            // [높음 수정] navBusy 가 항상 false 로만 설정되어 로딩 표시가 동작하지 않았고,
                            // 곧바로 지도 탭으로 전환되어 오류 메시지(navError)가 사용자에게 보이지 않았다.
                            // 실패 시 대시보드에 머물러 오류 문구를 보여 주도록 정리했다.
                            navBusy = true
                            navError = null
                            val gpsCoords = userGps ?: readLastKnownGps()
                            scope.launch {
                                // startImmediateNavigation() 이 이미 Result<ActiveNavigationSession> 를 반환하므로
                                // runCatching 으로 한 번 더 감싸면 이중 Result 가 된다. 한 겹만 벗겨서 처리한다.
                                val started: Result<ActiveNavigationSession> = runCatching {
                                    syncRepo.startImmediateNavigation(
                                        originText = origin,
                                        destinationText = dest,
                                        originLat = gpsCoords?.first,
                                        originLng = gpsCoords?.second,
                                    )
                                }.getOrElse { Result.failure(it) }
                                started
                                    .onSuccess { session ->
                                        activeNav = session
                                        screen = AppScreen.Map
                                    }
                                    .onFailure { err ->
                                        navError = err.message ?: "경로 조회에 실패했습니다. 잠시 후 다시 시도해 주세요."
                                    }
                                navBusy = false
                            }
                        },
                        onRequestNotificationPermission = { askNotificationPermission() },
                        onOpenSetup = { screen = AppScreen.Setup },
                        onOpenMap = { screen = AppScreen.Map },
                        onOpenIncidents = { screen = AppScreen.Incidents },
                        onRetrySync = {
                            scope.launch {
                                val id = snapshot?.profileId ?: "p_default"
                                syncRepo.refreshDashboard(id)
                            }
                        },
                    )
                    AppScreen.Map -> DaeguMapScreen(
                        snapshot = snapshot,
                        activeNav = activeNav,
                        recentAlerts = alerts,
                        nearbyPinpoints = nearbyPinpoints,
                        googleMapsKey = googleKey,
                        nearbyEnabled = nearbyEnabled,
                        nearbyRadiusKm = nearbyRadiusKm,
                        notificationsPaused = !notificationPolicy.enabled || notificationPolicy.isPaused(),
                        frequentPlaces = frequentPlaces,
                        frequentCorridors = frequentCorridors,
                        placeForecasts = placeForecasts,
                        forwardWarning = forwardWarning,
                        corridorAlert = corridorAlert,
                        commuteDecision = commuteDecision,
                        sourceTelemetry = sourceTelemetry,
                        cctvCatalog = cctvCatalog,
                        customAlertImagePath = customAlertImagePath,
                        onAttachAlertImage = { imagePickerLauncher.launch("image/*") },
                        onPinCurrentLocation = { lat, lng ->
                            scope.launch {
                                val label = StandaloneTrafficEngine.nearestDaeguLocationLabel(lat, lng)
                                prefs.recordGpsForFrequentLearning(lat, lng, label, pinnedByUser = true)
                            }
                        },
                        onRegisterPlace = { name, lat, lng ->
                            scope.launch {
                                prefs.recordGpsForFrequentLearning(lat, lng, name, pinnedByUser = true)
                            }
                        },
                        onDeletePlace = { id ->
                            scope.launch { prefs.deleteFrequentPlace(id) }
                        },
                        onTogglePauseNotifications = {
                            scope.launch {
                                val pausedNow = !notificationPolicy.enabled || notificationPolicy.isPaused()
                                if (pausedNow) prefs.resumeNotifications()
                                else prefs.pauseNotifications(null)
                            }
                        },
                        onScanNearby = { lat, lng, bearing, speed ->
                            scope.launch {
                                runCatching {
                                    val label = StandaloneTrafficEngine.nearestDaeguLocationLabel(lat, lng)
                                    prefs.recordGpsForFrequentLearning(
                                        lat = lat,
                                        lng = lng,
                                        labelHint = label,
                                        pinnedByUser = false,
                                        speedKmh = speed,
                                    )
                                    val allLive = StandaloneTrafficEngine.fetchDaeguAllLivePinpoints(
                                        itsApiKey = itsKey,
                                        frequentPlaces = frequentPlaces,
                                        frequentCorridors = frequentCorridors,
                                    )
                                    if (allLive.isNotEmpty()) nearbyPinpoints = allLive
                                    StandaloneTrafficEngine.evaluateNearbyRadius(
                                        context = this@MainActivity,
                                        userLat = lat,
                                        userLng = lng,
                                        userBearingDeg = bearing,
                                        userSpeedKmh = speed,
                                        radiusKm = nearbyRadiusKm.toDouble(),
                                        itsApiKey = itsKey,
                                        fireAlertIfNeeded = true,
                                    )
                                }
                            }
                        },
                        onRefreshLive = {
                            scope.launch {
                                val id = activeNav?.profileId ?: snapshot?.profileId ?: "p_default"
                                syncRepo.refreshDashboard(id)
                            }
                        },
                        onStopNavigation = {
                            scope.launch {
                                val id = activeNav?.profileId ?: snapshot?.profileId ?: "p_nav_live"
                                syncRepo.stopNavigation(id)
                                activeNav = null
                                screen = AppScreen.Dashboard
                            }
                        },
                        onBack = { screen = AppScreen.Dashboard },
                    )
                    AppScreen.Incidents -> IncidentListScreen(
                        alerts = alerts,
                        onSelectAlert = { screen = AppScreen.Detail(it) },
                        onBack = { screen = AppScreen.Dashboard },
                    )
                    is AppScreen.Detail -> AlertDetailScreen(
                        alert = current.alert,
                        onBack = { screen = AppScreen.Incidents },
                    )
                    AppScreen.Setup -> ProfileSetupScreen(
                        initial = null,
                        hasItsKey = itsKey.isNotBlank(),
                        hasGoogleMapsKey = googleKey.isNotBlank(),
                        initialServerUrl = serverUrl,
                        initialNotificationPolicy = notificationPolicy,
                        onSaveNotificationPolicy = { policy ->
                            scope.launch { prefs.saveNotificationPolicy(policy) }
                        },
                        onSaveOutdoorConfig = { newIts, newGoogle, newUrl ->
                            scope.launch {
                                prefs.saveOutdoorConfig(newIts, newGoogle, newUrl)
                                val effectiveIts = newIts?.trim()?.ifBlank { itsKey } ?: itsKey
                                runCatching {
                                    StandaloneTrafficEngine.fetchDaeguCctvCatalog(effectiveIts, forceRefresh = true)
                                    val refreshed = StandaloneTrafficEngine.fetchDaeguAllLivePinpoints(
                                        itsApiKey = effectiveIts,
                                        frequentPlaces = frequentPlaces,
                                        frequentCorridors = frequentCorridors,
                                    )
                                    if (refreshed.isNotEmpty()) nearbyPinpoints = refreshed
                                }
                            }
                        },
                        onSave = { profile ->
                            askNotificationPermission()
                            scope.launch {
                                syncRepo.saveAndSyncProfile(profile)
                                screen = AppScreen.Dashboard
                            }
                        },
                        onDeleteAllData = {
                            scope.launch {
                                val id = snapshot?.profileId ?: "p_default"
                                syncRepo.deleteAll(id)
                                screen = AppScreen.Dashboard
                            }
                        },
                        onBack = { screen = AppScreen.Dashboard },
                    )
                }
                }
            }
        }
    }

    private fun refreshNotificationPermission() {
        notificationDeniedState = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
        } else {
            false
        }
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestNotificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun askLocationPermissionIfNeeded() {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            requestLocationLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                )
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun readLastKnownLocation(): android.location.Location? {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return null
        val manager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        return runCatching {
            manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        }.getOrNull()
    }

    @SuppressLint("MissingPermission")
    private fun readLastKnownGps(): Pair<Double, Double>? {
        val loc = readLastKnownLocation() ?: return null
        return loc.latitude to loc.longitude
    }
}
