package com.daegu.trafficalert.monitor

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.daegu.trafficalert.MainActivity
import com.daegu.trafficalert.R
import com.daegu.trafficalert.data.AlertActivationGateStore
import com.daegu.trafficalert.data.ControlDecisionLogRepository
import com.daegu.trafficalert.data.LiveItsIncident
import com.daegu.trafficalert.data.RouteLearningRepository
import com.daegu.trafficalert.data.StandaloneTrafficEngine
import com.daegu.trafficalert.data.RoadFlowLearningStore
import com.daegu.trafficalert.data.TrafficBreakingNewsFetcher
import com.daegu.trafficalert.data.TrafficDatabase
import com.daegu.trafficalert.data.TrafficPreferencesStore
import com.daegu.trafficalert.domain.ActiveDrivingGate
import com.daegu.trafficalert.domain.AlertGateBlockReason
import com.daegu.trafficalert.domain.ApproachDetector
import com.daegu.trafficalert.domain.ApproachState
import com.daegu.trafficalert.domain.CongestionLevel
import com.daegu.trafficalert.domain.CongestionTruthFilter
import com.daegu.trafficalert.domain.ControlDecisionClassifier
import com.daegu.trafficalert.domain.ControlDecisionDraft
import com.daegu.trafficalert.domain.ControlRuleId
import com.daegu.trafficalert.domain.DirectedRoadLink
import com.daegu.trafficalert.domain.ForwardIncidentSignal
import com.daegu.trafficalert.domain.FrequentRouteTracker
import com.daegu.trafficalert.domain.IntuitiveVoiceScriptBuilder
import com.daegu.trafficalert.domain.LiveRoadControlEngine
import com.daegu.trafficalert.domain.ProactiveDetourAdvisor
import com.daegu.trafficalert.domain.RawIncidentCandidate
import com.daegu.trafficalert.domain.RoutePredictor
import com.daegu.trafficalert.domain.RouteTarget
import com.daegu.trafficalert.domain.TrafficDataVerifier
import com.daegu.trafficalert.domain.TrafficGrade
import com.daegu.trafficalert.domain.TrajectoryPoint
import com.daegu.trafficalert.domain.VerificationTier
import com.daegu.trafficalert.domain.VoiceSignalTone
import com.daegu.trafficalert.fcm.TrafficNotifier
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar
import kotlin.math.roundToInt

data class TrafficMonitorUiState(
    val isRunning: Boolean = false,
    val approachState: ApproachState = ApproachState.IDLE,
    val activeRouteName: String = "",
    val predictedRouteName: String = "",
    val predictionConfidencePct: Int = 0,
    val preemptiveCardHeadline: String = "",
    val preemptiveCardDetail: String = "",
    val liveCurrentRoad: String = "",
    val liveHeadingDeg: Int? = null,
    val liveForwardLinkCount: Int = 0,
    val liveRuleTag: String = "정상 감시",
    val liveDecisionReason: String = "",
    val cooldownRemainingSec: Int = 0,
    val lastBriefingText: String = "",
    val isSpeaking: Boolean = false,
    val activeTone: VoiceSignalTone = VoiceSignalTone.GREEN_CLEAR,
    val activeVoiceLabel: String = "자연스러운 여성(HD)",
    val roundTripCount: Int = 0,
    val learningProgressText: String = "",
    val mockSimulationActive: Boolean = false,
    val mockStepLabel: String = "",
    val confirmedRouteCount: Int = 0,
    val candidateRouteCount: Int = 0,
    val liveSpeedKmh: Int = 0,
)

/**
 * 포그라운드 스마트 교통 관제 서비스 (foregroundServiceType="location").
 * - FusedLocationProviderClient(폴백 LocationManager) + ApproachDetector + Room 경로학습 + VoiceBriefingManager 오케스트레이션
 * - 실내 검증용 신천대로·신천동로 가상 GPS 시퀀스 및 강제 정체 시뮬레이터 내장
 */
class TrafficMonitorService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var briefingManager: VoiceBriefingManager
    private lateinit var routeRepo: RouteLearningRepository

    private var fusedClient: FusedLocationProviderClient? = null
    private var fusedCallback: LocationCallback? = null
    private var fallbackLocationManager: LocationManager? = null
    private var fallbackListener: LocationListener? = null

    private var pollJob: Job? = null
    private var uiTickJob: Job? = null
    private var mockJob: Job? = null

    @Volatile
    private var activeTargets: List<RouteTarget> = emptyList()
    @Volatile
    private var visitCountMap: Map<String, Int> = emptyMap()
    @Volatile
    private var latestLivePins: List<LiveItsIncident> = emptyList()
    @Volatile
    private var latestDirectedLinks: List<DirectedRoadLink> = emptyList()
    @Volatile
    private var lastBboxLat: Double = 0.0
    @Volatile
    private var lastBboxLng: Double = 0.0
    @Volatile
    private var lastLiveRoadName: String? = null
    @Volatile
    private var lastMatchedLink: DirectedRoadLink? = null
    @Volatile
    private var lastForwardAvgSpeed: Double? = null
    @Volatile
    private var lastLiveHeadingDeg: Int? = null
    @Volatile
    private var lastForwardLinkCount: Int = 0
    @Volatile
    private var lastLiveRuleTag: String = "정상 감시"
    @Volatile
    private var lastLiveDecisionReason: String = ""
    private val recentTrail = ArrayDeque<TrajectoryPoint>()
    @Volatile
    private var lastPredictedRouteName: String = ""
    @Volatile
    private var lastPredictionConfidence: Int = 0
    @Volatile
    private var lastPreemptiveHeadline: String = ""
    @Volatile
    private var lastPreemptiveDetail: String = ""
    @Volatile
    private var currentApproachState: ApproachState = ApproachState.IDLE
    @Volatile
    private var currentRouteTarget: RouteTarget? = null
    @Volatile
    private var lastGradeByRoute: MutableMap<String, CongestionLevel> = mutableMapOf()
    @Volatile
    private var lastLat: Double = 35.8625
    @Volatile
    private var lastLng: Double = 128.6035
    @Volatile
    private var lastSpeedKmh: Double = 0.0
    @Volatile
    private var stationarySinceMs: Long = System.currentTimeMillis()
    @Volatile
    private var forcedMockLevel: CongestionLevel? = null
    @Volatile
    private var lastDecisionDraft: ControlDecisionDraft? = null
    @Volatile
    private var lastNewsPollAtMs: Long = 0L
    @Volatile
    private var lastFlowLearnAtMs: Long = 0L
    @Volatile
    private var isHighPrecisionGps: Boolean = false
    private val activeDrivingGate = ActiveDrivingGate()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        StandaloneTrafficEngine.attachContext(applicationContext)
        // V2 단일 관제 규칙: 동일 도로·동일 규칙 4분 쿨다운 (신규 도로·등급 악화 시 즉시 아나운서 나레이션)
        briefingManager = VoiceBriefingManager(applicationContext, cooldownMinutes = 4)
        routeRepo = RouteLearningRepository(TrafficDatabase.get(applicationContext).routeDao())

        serviceScope.launch {
            routeRepo.ensureSeededDaeguPresets()
            launch {
                routeRepo.observeActiveTargets().collect { targets ->
                    activeTargets = targets
                }
            }
            launch {
                briefingManager.isSpeaking.collect { speaking ->
                    _uiState.value = _uiState.value.copy(
                        isSpeaking = speaking,
                        activeTone = briefingManager.activeTone.value,
                    )
                }
            }
            launch {
                briefingManager.activeVoiceLabel.collect { vLabel ->
                    _uiState.value = _uiState.value.copy(activeVoiceLabel = vLabel)
                }
            }
            launch {
                routeRepo.observeAllProfiles().collect { all ->
                    visitCountMap = all.associate { it.routeId to it.visitCount }
                    val confirmed = all.count { it.status == "CONFIRMED" || it.status == "PINNED" }
                    val candidate = all.count { it.status == "CANDIDATE" }
                    val roundTrips = all.count { it.hasRoundTrip }
                    val topCand = all.firstOrNull { it.status == "CANDIDATE" }
                    val prog = if (topCand != null) {
                        "학습 ${topCand.distinctDays}/5일${if (topCand.hasRoundTrip) "·왕복" else ""}"
                    } else {
                        "확정노선 ${confirmed}·왕복 ${roundTrips}"
                    }
                    _uiState.value = _uiState.value.copy(
                        confirmedRouteCount = confirmed,
                        candidateRouteCount = candidate,
                        roundTripCount = roundTrips,
                        learningProgressText = prog,
                    )
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopMockSimulation()
                serviceScope.launch {
                    routeRepo.commitActiveTripIfReady(
                        roadHint = currentRouteTarget?.roadName ?: "대구 간선도로",
                        spotHint = currentRouteTarget?.spotHint ?: "",
                    )
                }
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_MANUAL_BRIEF -> {
                ensureForegroundStarted()
                speakManualBriefing()
                return START_STICKY
            }
            ACTION_START_MOCK -> {
                ensureForegroundStarted()
                val routeKind = intent.getStringExtra(EXTRA_MOCK_ROUTE) ?: "SINCHEON_DAERO"
                startMockSimulation(routeKind)
                return START_STICKY
            }
            ACTION_STOP_MOCK -> {
                stopMockSimulation()
                return START_STICKY
            }
            ACTION_AUTO_GREET_START -> {
                ensureForegroundStarted()
                startLocationUpdates()
                startTrafficPollingLoop()
                startUiTicker()
                speakManualBriefing()
                return START_STICKY
            }
            ACTION_SPEAK_CUSTOM -> {
                ensureForegroundStarted()
                val text = intent.getStringExtra(EXTRA_SPEAK_TEXT).orEmpty()
                if (text.isNotBlank()) {
                    briefingManager.speakIfAllowed(
                        trigger = BriefingTrigger.MANUAL,
                        dedupKey = "commute_manual",
                        message = text,
                        tone = VoiceSignalTone.GREEN_CLEAR,
                        speedKmh = lastSpeedKmh,
                        stationaryDurationMs = 0L,
                    )
                    syncUiState()
                }
                return START_STICKY
            }
            ACTION_CYCLE_VOICE -> {
                ensureForegroundStarted()
                val next = briefingManager.cyclePersona()
                briefingManager.speakIfAllowed(
                    trigger = BriefingTrigger.MANUAL,
                    dedupKey = "voice_cycle",
                    message = "안녕하세요. ${next.labelKo} 음성으로 도로 상황을 안내해 드릴게요.",
                    tone = VoiceSignalTone.GREEN_CLEAR,
                    speedKmh = lastSpeedKmh,
                    stationaryDurationMs = 0L,
                )
                syncUiState()
                return START_STICKY
            }
            ACTION_FORCE_CONGESTION -> {
                forcedMockLevel = CongestionLevel.SEVERE
                val route = currentRouteTarget ?: activeTargets.firstOrNull()
                val road = lastLiveRoadName ?: route?.roadName ?: "신천대로"
                val liveSpeeds = latestDirectedLinks
                    .filter { it.roadName.isNotBlank() && it.speedKmh > 0.0 && it.lanes >= 2 }
                    .groupBy { it.roadName }
                    .mapValues { (_, list) -> list.map { it.speedKmh }.average() }
                val adj = ProactiveDetourAdvisor.evaluateVerifiedComparison(
                    primaryRoadName = road,
                    primaryLevel = CongestionLevel.SEVERE,
                    primarySpeedKmh = 14.0,
                    liveSpeedByRoad = liveSpeeds,
                )
                val adjTail = if (adj.factualNote.isNotBlank()) " ${adj.factualNote}" else ""
                val msg = "정체 구간. 전방 1.2킬로미터 $road 구간이 시속 14킬로로 막혀 있습니다.$adjTail"
                lastPreemptiveHeadline = adj.shortHeadline
                lastPreemptiveDetail = "실측 기반 정체 테스트 (허위 우회 시간단축 없음)"
                briefingManager.speakIfAllowed(
                    trigger = BriefingTrigger.GRADE_WORSENED,
                    dedupKey = "force_${road}_${System.currentTimeMillis() / 10_000}",
                    message = msg,
                    tone = adj.tone,
                    speedKmh = 42.0,
                    stationaryDurationMs = 0L,
                )
                syncUiState(mockLabel = "🔴 ${adj.shortHeadline}")
                return START_STICKY
            }
        }

        ensureForegroundStarted()
        startLocationUpdates()
        startTrafficPollingLoop()
        startUiTicker()
        return START_STICKY
    }

    private fun ensureForegroundStarted() {
        ensureChannel()
        val notif = buildNotification("스마트 관제 대기 중 · 진입 조짐 감시")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIF_ID, notif)
        }
        _uiState.value = _uiState.value.copy(isRunning = true)
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        if (!hasLocationPermission()) return
        if (fusedCallback != null || fallbackListener != null) return
        // 초기 대기 상태는 저전력(20초/25m)으로 시작해 실제 이동 감지 시 2초 고정밀로 자동 전환
        requestFusedLocationMode(highPrecision = false)
    }

    @SuppressLint("MissingPermission")
    private fun requestFusedLocationMode(highPrecision: Boolean) {
        if (!hasLocationPermission()) return
        if (fusedCallback != null && isHighPrecisionGps == highPrecision) return
        fusedCallback?.let { cb -> runCatching { fusedClient?.removeLocationUpdates(cb) } }
        fusedCallback = null

        val startedFused = runCatching {
            val client = fusedClient ?: LocationServices.getFusedLocationProviderClient(this)
            val req = if (highPrecision) {
                LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2_000L)
                    .setMinUpdateIntervalMillis(1_500L)
                    .setMinUpdateDistanceMeters(3f)
                    .setGranularity(com.google.android.gms.location.Granularity.GRANULARITY_FINE)
                    .build()
            } else {
                LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 20_000L)
                    .setMinUpdateIntervalMillis(12_000L)
                    .setMinUpdateDistanceMeters(25f)
                    .build()
            }
            val cb = object : LocationCallback() {
                override fun onLocationResult(result: LocationResult) {
                    val loc = result.lastLocation ?: return
                    if (!_uiState.value.mockSimulationActive) {
                        onLocationSample(
                            lat = loc.latitude,
                            lng = loc.longitude,
                            bearingDeg = if (loc.hasBearing()) loc.bearing.toDouble() else null,
                            speedKmh = if (loc.hasSpeed()) loc.speed * 3.6 else 0.0,
                            accuracyMeters = if (loc.hasAccuracy()) loc.accuracy else null,
                        )
                    }
                }
            }
            client.requestLocationUpdates(req, cb, Looper.getMainLooper())
            fusedClient = client
            fusedCallback = cb
            isHighPrecisionGps = highPrecision
            true
        }.getOrDefault(false)

        if (!startedFused && fallbackListener == null) {
            val mgr = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
            val l = object : LocationListener {
                override fun onLocationChanged(loc: Location) {
                    if (!_uiState.value.mockSimulationActive) {
                        onLocationSample(
                            lat = loc.latitude,
                            lng = loc.longitude,
                            bearingDeg = if (loc.hasBearing()) loc.bearing.toDouble() else null,
                            speedKmh = if (loc.hasSpeed()) loc.speed * 3.6 else 0.0,
                            accuracyMeters = if (loc.hasAccuracy()) loc.accuracy else null,
                        )
                    }
                }
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
            }
            fallbackLocationManager = mgr
            fallbackListener = l
            runCatching {
                if (mgr.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    mgr.requestLocationUpdates(LocationManager.GPS_PROVIDER, 5_000L, 8f, l, Looper.getMainLooper())
                }
            }
        }
    }

    private fun startTrafficPollingLoop() {
        if (pollJob?.isActive == true) return
        pollJob = serviceScope.launch {
            val prefs = TrafficPreferencesStore(applicationContext)
            while (isActive) {
                val nowLoopMs = System.currentTimeMillis()
                val stationaryNowMs = (nowLoopMs - stationarySinceMs).coerceAtLeast(0L)
                // 1) 15분 이상 완전 정차(주차/실내) 시 자동 종료로 배터리 보호
                if (!_uiState.value.mockSimulationActive && stationaryNowMs >= 15L * 60_000L) {
                    runCatching {
                        routeRepo.commitActiveTripIfReady(
                            roadHint = currentRouteTarget?.roadName ?: "대구 간선도로",
                            spotHint = currentRouteTarget?.spotHint ?: "",
                            nowMs = nowLoopMs,
                        )
                    }
                    stopSelf()
                    break
                }
                // 2) 3분 이상 정차·실내 대기 중에는 저전력 모드 전환 및 API 폴링 중지 (배터리·데이터 절약)
                if (!_uiState.value.mockSimulationActive && stationaryNowMs >= 3L * 60_000L) {
                    if (isHighPrecisionGps) {
                        android.os.Handler(Looper.getMainLooper()).post {
                            requestFusedLocationMode(highPrecision = false)
                        }
                    }
                    updateNotification("정차 절전 대기 중 (이동 시 자동 관제 재개)")
                    delay(25_000L)
                    continue
                }

                runCatching {
                    val itsKey = prefs.itsApiKeyFlow.first()
                    // V2: 내 실시간 GPS 중심 ±3.5km 전체 방향성 도로 링크(f_node->t_node) 수집
                    val directed = StandaloneTrafficEngine.fetchLiveLocalDirectedLinks(lastLat, lastLng)
                    if (directed.isNotEmpty()) {
                        latestDirectedLinks = directed
                        lastBboxLat = lastLat
                        lastBboxLng = lastLng
                        // 5분마다 도로별 실측 속도를 요일×시간대 EMA로 자동 학습 (사고·극심정체 <10km/h는 기준선 오염 방지를 위해 제외)
                        if ((nowLoopMs - lastFlowLearnAtMs) >= 5L * 60_000L) {
                            lastFlowLearnAtMs = nowLoopMs
                            val (isWeekday, hour) = RoadFlowLearningStore.currentSlot()
                            val activeIncidentRoads = latestLivePins
                                .filter { it.isFullControl || it.category.contains("사고") || it.category.contains("통제") }
                                .map { it.locationText }
                                .toSet()
                            val liveMedByRoad = mutableMapOf<String, Double>()
                            directed
                                .filter { it.roadName.isNotBlank() && it.speedKmh > 1.0 && it.lanes >= 2 }
                                .groupBy { it.roadName }
                                .forEach { (road, list) ->
                                    val med = CongestionTruthFilter.medianOf(list.map { it.speedKmh })
                                    liveMedByRoad[road] = med
                                    if (med >= 10.0 && activeIncidentRoads.none { inc -> inc.contains(road) || road.contains(inc) }) {
                                        RoadFlowLearningStore.recordObservation(applicationContext, road, med, isWeekday, hour)
                                    }
                                }
                            // 5~12분 전 '정체예상' 예측 결과를 현재 실측 속도와 대조해 Z-Score 민감도를 자가 보정
                            RoadFlowLearningStore.auditPendingPredictions(applicationContext, liveMedByRoad, nowLoopMs)
                        }
                    }
                    val pins = StandaloneTrafficEngine.fetchDaeguAllLivePinpoints(itsApiKey = itsKey)
                    // 실시간 정체·돌발이 해소되면 지난 데이터를 즉시 비운다 (이전 핀 잔존 방지)
                    latestLivePins = pins

                    // 3분 주기로 실시간 교통 속보 뉴스 확인 (5분 이상 실제 주행 중 + ON 설정 시에만 아나운서 나레이션)
                    val nowMs = System.currentTimeMillis()
                    if ((nowMs - lastNewsPollAtMs) >= 180_000L &&
                        TrafficBreakingNewsFetcher.isEnabled(applicationContext) &&
                        activeDrivingGate.isConfirmedActiveDriving(nowMs) &&
                        !briefingManager.isSpeaking.value
                    ) {
                        val gate = AlertActivationGateStore.evaluateNow(applicationContext, userStartedMonitorSession = true)
                        if (gate == AlertGateBlockReason.ALLOWED) {
                            lastNewsPollAtMs = nowMs
                            val news = TrafficBreakingNewsFetcher.fetchVerifiedBreakingNews(
                                context = applicationContext,
                                currentRoadName = lastLiveRoadName,
                                nowMs = nowMs,
                            )
                            if (news != null) {
                                val spoken = briefingManager.speakIfAllowed(
                                    trigger = BriefingTrigger.APPROACHING,
                                    dedupKey = news.dedupKey,
                                    message = news.narrationScript,
                                    tone = VoiceSignalTone.AMBER_CAUTION,
                                    speedKmh = lastSpeedKmh,
                                    stationaryDurationMs = 0L,
                                    nowMs = nowMs,
                                )
                                if (spoken) {
                                    TrafficBreakingNewsFetcher.markSpoken(applicationContext, news)
                                    lastPreemptiveHeadline = "[교통 속보] ${news.cleanTitle}"
                                    lastPreemptiveDetail = "${news.source} · ${news.matchedKeyword}"
                                    syncUiState()
                                }
                            }
                        }
                    }
                }
                delay(25_000L)
            }
        }
    }

    private fun startUiTicker() {
        if (uiTickJob?.isActive == true) return
        uiTickJob = serviceScope.launch {
            while (isActive) {
                syncUiState()
                delay(1_000L)
            }
        }
    }

    private fun onLocationSample(
        lat: Double,
        lng: Double,
        bearingDeg: Double?,
        speedKmh: Double,
        accuracyMeters: Float? = null,
    ) {
        val nowMs = System.currentTimeMillis()
        // GPS 정밀도 검증 (오차 30m 초과 저정밀 측위는 경로 오판 방지를 위해 폐기) 및 5분 이상 실제 이동 추적
        if (!_uiState.value.mockSimulationActive) {
            val accurate = activeDrivingGate.onLocationFix(lat, lng, speedKmh, accuracyMeters, nowMs)
            if (!accurate) return
        }
        lastLat = lat
        lastLng = lng
        lastSpeedKmh = speedKmh
        if (speedKmh >= 5.0) {
            stationarySinceMs = nowMs
            // 실제 이동 감지 시 즉시 2초 고정밀 GPS 모드로 승격
            if (!_uiState.value.mockSimulationActive && !isHighPrecisionGps && speedKmh >= 8.0) {
                requestFusedLocationMode(highPrecision = true)
            }
        }
        val stationaryMs = (nowMs - stationarySinceMs).coerceAtLeast(0L)

        // Phase 2: 온디바이스 경로 궤적 압축 누적 (정차 5분 지속 시 트립 확정 및 3회 반복 승격)
        routeRepo.recordDrivingSample(lat, lng, bearingDeg, speedKmh, nowMs)
        if (stationaryMs >= 5L * 60_000L) {
            serviceScope.launch {
                routeRepo.commitActiveTripIfReady(
                    roadHint = currentRouteTarget?.roadName ?: "대구 간선도로",
                    spotHint = currentRouteTarget?.spotHint ?: "",
                    nowMs = nowMs,
                )
            }
        }

        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val dow = ((cal.get(Calendar.DAY_OF_WEEK) + 5) % 7) + 1
        val bucket30m = cal.get(Calendar.HOUR_OF_DAY) * 2 + (cal.get(Calendar.MINUTE) / 30)

        // 최근 5개 GPS 궤적 버퍼로 이동 동선 평활화 및 향후 진입 노선 예측 (RoutePredictor)
        synchronized(recentTrail) {
            if (recentTrail.size >= 5) recentTrail.removeFirst()
            recentTrail.addLast(TrajectoryPoint(lat, lng, speedKmh, bearingDeg, nowMs))
        }
        val trailSnap = synchronized(recentTrail) { recentTrail.toList() }
        val prediction = RoutePredictor.predictNextRoute(
            trail = trailSnap,
            targets = activeTargets,
            visitCountByRouteId = visitCountMap,
            dayOfWeek1to7 = dow,
            timeBucket30m = bucket30m,
        )
        lastPredictedRouteName = prediction.primary?.target?.displayName.orEmpty()
        lastPredictionConfidence = prediction.primary?.confidencePct ?: 0

        // V2: 차량이 마지막 BBOX 중심에서 1.2km 이상 이동하면 즉시 주변 방향성 링크 재조회
        if (!_uiState.value.mockSimulationActive &&
            FrequentRouteTracker.haversineKm(lastBboxLat, lastBboxLng, lat, lng) >= 1.2
        ) {
            serviceScope.launch {
                val refreshed = StandaloneTrafficEngine.fetchLiveLocalDirectedLinks(lat, lng)
                if (refreshed.isNotEmpty()) {
                    latestDirectedLinks = refreshed
                    lastBboxLat = lat
                    lastBboxLng = lng
                }
            }
        }

        val effectiveBearing = prediction.smoothedBearingDeg ?: bearingDeg

        // V2 Zero-Trust 교차검증: 모든 실시간 돌발·레이더 이벤트를 주변 WFS 실측 속도와 대조해 VERIFIED_ALERT(75%+)만 통과시킨다.
        val suppressionNotes = mutableListOf<Triple<String, String, String>>()
        val liveIncidents = latestLivePins.mapNotNull { pin ->
            val la = pin.lat ?: return@mapNotNull null
            val ln = pin.lng ?: return@mapNotNull null
            if (!pin.isVerifiedRealtime || !TrafficDataVerifier.isRealtimeTrafficRecord(pin.observedAtEpochMs, nowMs)) {
                return@mapNotNull null
            }
            val verified = TrafficDataVerifier.verifyIncident(
                candidate = RawIncidentCandidate(
                    title = pin.title,
                    category = pin.category,
                    locationText = pin.locationText,
                    sourceName = pin.sourceName,
                    lat = la,
                    lng = ln,
                    isFullControlRaw = pin.isFullControl,
                    updatedEpochMs = pin.observedAtEpochMs,
                ),
                nearbyDirectedLinks = latestDirectedLinks,
                nowMs = nowMs,
            )
            if (verified.tier != VerificationTier.VERIFIED_ALERT) {
                val tag = ControlDecisionClassifier.suppressionTag(verified.rejectOrDowngradeReason)
                if (tag != null) {
                    suppressionNotes.add(
                        Triple(
                            pin.locationText.ifBlank { pin.title }.ifBlank { "주변 도로" },
                            tag,
                            verified.rejectOrDowngradeReason,
                        )
                    )
                }
                return@mapNotNull null
            }
            ForwardIncidentSignal(pin.title, pin.locationText, la, ln, isOfficialOrRadar = true)
        }
        val (isWk, hr) = RoadFlowLearningStore.currentSlot()
        val learnedProfile = lastLiveRoadName?.let { RoadFlowLearningStore.getProfile(applicationContext, it, isWk, hr) }
        val liveSnap = LiveRoadControlEngine.evaluate(
            lat = lat,
            lng = lng,
            gpsBearingDeg = effectiveBearing,
            userSpeedKmh = speedKmh,
            localLinks = latestDirectedLinks,
            incidents = liveIncidents,
            previousRoadName = lastLiveRoadName,
            previousForwardAvgSpeedKmh = lastForwardAvgSpeed,
            isManualRequest = false,
            previousLink = lastMatchedLink,
            learnedRoadProfile = learnedProfile,
        )
        if (liveSnap.matchedByLiveRoad) {
            lastLiveRoadName = liveSnap.currentRoadName
            lastMatchedLink = latestDirectedLinks.firstOrNull { it.linkId == liveSnap.currentLinkId }
        }
        liveSnap.forwardAvgSpeedKmh?.let { lastForwardAvgSpeed = it.toDouble() }
        lastLiveHeadingDeg = liveSnap.currentHeadingDeg
        lastForwardLinkCount = liveSnap.forwardLinkCount
        lastLiveRuleTag = liveSnap.activeRule.tagKo
        lastLiveDecisionReason = liveSnap.decisionReason
        suppressionNotes.distinctBy { it.first + it.second }.take(2).forEach { (road, tag, reason) ->
            recordControlDecision(road, liveSnap.forwardLinkCount, liveSnap.forwardAvgSpeedKmh, tag, reason)
        }
        if (liveSnap.suppressedRuleKo.isNotBlank()) {
            recordControlDecision(
                liveSnap.currentRoadName,
                liveSnap.forwardLinkCount,
                liveSnap.forwardAvgSpeedKmh,
                liveSnap.suppressedRuleKo,
                liveSnap.decisionReason,
            )
        }
        recordControlDecision(
            liveSnap.currentRoadName,
            liveSnap.forwardLinkCount,
            liveSnap.forwardAvgSpeedKmh,
            liveSnap.activeRule.tagKo,
            liveSnap.decisionReason,
        )

        val liveNarration = liveSnap.spokenNarration
        // 다음날 1회 첫 실행 게이트 & 야간(22~06시) 사용자 직접 구동 전용 게이트 검증
        val alertGate = AlertActivationGateStore.evaluateNow(applicationContext, userStartedMonitorSession = true)
        if (alertGate == AlertGateBlockReason.NOT_LAUNCHED_TODAY && !_uiState.value.mockSimulationActive) {
            // 자정이 지나 다음날이 되었고 아직 사용자가 앱을 1회 구동하지 않았다면 관제 자동 대기(종료)
            stopSelf()
            return
        }
        val isConfirmedMoving5Min = _uiState.value.mockSimulationActive ||
            activeDrivingGate.isConfirmedActiveDriving(nowMs)
        val spotDistKm = liveSnap.targetDistanceKm
        val isApproaching = spotDistKm == null ||
            _uiState.value.mockSimulationActive ||
            activeDrivingGate.isApproachingSpot(liveSnap.dedupKey, spotDistKm)
        val withinMax2PerSpot = _uiState.value.mockSimulationActive ||
            activeDrivingGate.canAnnounceSpot(liveSnap.dedupKey, nowMs)

        if (alertGate == AlertGateBlockReason.ALLOWED &&
            isConfirmedMoving5Min &&
            isApproaching &&
            withinMax2PerSpot &&
            liveSnap.activeRule != ControlRuleId.NONE &&
            !liveNarration.isNullOrBlank()
        ) {
            lastPreemptiveHeadline = liveSnap.headline
            lastPreemptiveDetail = "${liveSnap.decisionReason} · 전방 ${liveSnap.forwardLinkCount}링크"
            val trigger = when (liveSnap.activeRule) {
                ControlRuleId.RULE_1_CONFIRMED_INCIDENT -> BriefingTrigger.INCIDENT
                ControlRuleId.RULE_2_ACTIVE_CONGESTION -> BriefingTrigger.GRADE_WORSENED
                ControlRuleId.RULE_3_EXPECTED_CONGESTION -> BriefingTrigger.APPROACHING
                else -> BriefingTrigger.APPROACHING
            }
            val spoken = if (liveSnap.activeRule == ControlRuleId.RULE_1_CONFIRMED_INCIDENT ||
                liveSnap.activeRule == ControlRuleId.RULE_3_EXPECTED_CONGESTION
            ) {
                // 사고·도로공사·정체예상 긴급 상황: 피아노음 없이 영어 여성 아나운서("Traffic situation detected.") + 한국어 안내
                briefingManager.speakUrgentEnglishFemaleAlert(
                    dedupKey = liveSnap.dedupKey,
                    koreanDetail = liveNarration,
                    speedKmh = speedKmh,
                    stationaryDurationMs = stationaryMs,
                    nowMs = nowMs,
                )
            } else {
                briefingManager.speakIfAllowed(
                    trigger = trigger,
                    dedupKey = liveSnap.dedupKey,
                    message = liveNarration,
                    tone = liveSnap.tone,
                    speedKmh = speedKmh,
                    stationaryDurationMs = stationaryMs,
                    nowMs = nowMs,
                )
            }
            if (spoken) {
                activeDrivingGate.recordSpotAnnounced(liveSnap.dedupKey, nowMs)
                if (liveSnap.activeRule == ControlRuleId.RULE_3_EXPECTED_CONGESTION) {
                    RoadFlowLearningStore.registerSurgePrediction(
                        roadName = liveSnap.currentRoadName,
                        speedAtPredictionKmh = (liveSnap.forwardAvgSpeedKmh ?: 30).toDouble(),
                        nowMs = nowMs,
                    )
                }
                val grade = if (liveSnap.activeRule == ControlRuleId.RULE_1_CONFIRMED_INCIDENT) TrafficGrade.DANGER else TrafficGrade.WARNING
                TrafficNotifier.show(applicationContext, grade, 0, liveSnap.activeRule.tagKo, "${liveSnap.headline} · $liveNarration")
            }
        }

        val eval = ApproachDetector.evaluate(
            previousState = currentApproachState,
            previousRouteId = currentRouteTarget?.routeId,
            lat = lat,
            lng = lng,
            bearingDeg = effectiveBearing,
            speedKmh = speedKmh,
            targets = activeTargets,
            dayOfWeek1to7 = dow,
            timeBucket30m = bucket30m,
        )

        currentApproachState = eval.state
        currentRouteTarget = eval.matchedTarget ?: prediction.primary?.target

        // V2 단일 음성 관제 원칙: 구버전 사전 지정 멘트(ApproachDetector/ProactiveDetourAdvisor 반복 발화)를 전면 제거.
        // 모든 자동 음성 안내는 위 LiveRoadControlEngine(실시간 GPS BBOX 방향 그래프 5규칙)만 발화한다.
        val notifStatus = if (!lastLiveRoadName.isNullOrBlank()) {
            "📍 $lastLiveRoadName · 전방 ${lastForwardLinkCount}링크 · $lastLiveRuleTag"
        } else {
            "실시간 위치 도로 매칭 대기 중"
        }
        updateNotification(notifStatus)
        syncUiState()
    }

    private fun evaluateForwardRouteTraffic(target: RouteTarget): Triple<CongestionLevel, Double?, String?> {
        forcedMockLevel?.let { mockLv ->
            val mockSpd = when (mockLv) {
                CongestionLevel.EXTREME -> 8.0
                CongestionLevel.SEVERE -> 14.0
                CongestionLevel.MODERATE -> 24.0
                CongestionLevel.LIGHT -> 38.0
                CongestionLevel.FREE -> 62.0
            }
            return Triple(mockLv, mockSpd, null)
        }

        val nearPins = latestLivePins.filter { pin ->
            val la = pin.lat ?: return@filter false
            val ln = pin.lng ?: return@filter false
            val dKm = FrequentRouteTracker.haversineKm(target.entryLat, target.entryLng, la, ln)
            dKm <= 4.5 && (pin.locationText.contains(target.roadName) || pin.title.contains(target.roadName))
        }.take(5)

        val incident = nearPins.firstOrNull {
            it.isFullControl || it.category.contains("사고") || it.category.contains("통제")
        }?.title
        val worst = nearPins.mapNotNull { CongestionLevel.fromRaw(it.congestionLevel) }
            .maxByOrNull { it.rank } ?: CongestionLevel.FREE
        val avgSpd = nearPins.mapNotNull { it.speedKmh }.takeIf { it.isNotEmpty() }?.average()
        return Triple(worst, avgSpd, incident)
    }

    private fun speakManualBriefing() {
        // V2: 수동 브리핑도 동일한 LiveRoadControlEngine(Rule 5)으로 현재 주행 도로 + 전방 3km 상태를 일관 보고
        val bearing = synchronized(recentTrail) { RoutePredictor.computeSmoothedBearing(recentTrail.toList()) }
        val liveIncidents = latestLivePins.mapNotNull { pin ->
            val la = pin.lat ?: return@mapNotNull null
            val ln = pin.lng ?: return@mapNotNull null
            val official = pin.isFullControl || pin.category.contains("사고") || pin.category.contains("통제")
            if (!official) return@mapNotNull null
            ForwardIncidentSignal(pin.title, pin.locationText, la, ln, isOfficialOrRadar = true)
        }
        val snap = LiveRoadControlEngine.evaluate(
            lat = lastLat,
            lng = lastLng,
            gpsBearingDeg = bearing,
            userSpeedKmh = lastSpeedKmh.takeIf { it >= 10.0 } ?: 40.0,
            localLinks = latestDirectedLinks,
            incidents = liveIncidents,
            previousRoadName = lastLiveRoadName,
            previousForwardAvgSpeedKmh = lastForwardAvgSpeed,
            isManualRequest = true,
        )
        lastPreemptiveHeadline = snap.headline
        lastLiveDecisionReason = snap.decisionReason
        briefingManager.speakIfAllowed(
            trigger = BriefingTrigger.MANUAL,
            dedupKey = "manual",
            message = snap.spokenNarration ?: "현재 도로 소통이 원활합니다.",
            tone = snap.tone,
            speedKmh = lastSpeedKmh,
            stationaryDurationMs = 0L,
        )
        syncUiState()
    }

    /**
     * 실내 검증용 대구 신천대로(남행) / 신천동로(북행) 가상 GPS 동선 이동 + 강제 정체 시뮬레이션.
     */
    private fun startMockSimulation(routeKind: String) {
        stopMockSimulation()
        synchronized(recentTrail) { recentTrail.clear() }
        currentApproachState = ApproachState.IDLE
        currentRouteTarget = null
        forcedMockLevel = CongestionLevel.MODERATE
        val isDongRo = routeKind == "SINCHEON_DONGRO"
        val bearing = if (isDongRo) 0.0 else 180.0
        _uiState.value = _uiState.value.copy(mockSimulationActive = true, mockStepLabel = "시뮬레이션 준비 중")
        mockJob = serviceScope.launch {
            routeRepo.ensureSeededDaeguPresets()
            if (activeTargets.isEmpty()) {
                activeTargets = routeRepo.observeActiveTargets().first()
            }
            val steps = if (isDongRo) {
                listOf(
                    Triple(35.8620 to 128.6080, 36.0 to CongestionLevel.FREE, "1/4 대기 (신천동로 북행 780m 전)"),
                    Triple(35.8663 to 128.6080, 40.0 to CongestionLevel.MODERATE, "2/4 진입 감지 (신천동로 300m 전 · 서행)"),
                    Triple(35.8686 to 128.6080, 46.0 to CongestionLevel.MODERATE, "3/4 노선 관제 중 (신천동로 본선 진입)"),
                    Triple(35.8750 to 128.6080, 22.0 to CongestionLevel.SEVERE, "4/4 정체 악화 (서행→심한 정체)"),
                )
            } else {
                listOf(
                    Triple(35.8700 to 128.6035, 38.0 to CongestionLevel.FREE, "1/4 대기 (신천대로 남행 800m 전)"),
                    Triple(35.8652 to 128.6035, 42.0 to CongestionLevel.MODERATE, "2/4 진입 감지 (신천대로 300m 전 · 서행)"),
                    Triple(35.8628 to 128.6035, 48.0 to CongestionLevel.MODERATE, "3/4 노선 관제 중 (신천대로 본선 진입)"),
                    Triple(35.8560 to 128.6040, 28.0 to CongestionLevel.SEVERE, "4/4 정체 악화 (서행→심한 정체)"),
                )
            }
            for ((coord, spdAndLv, label) in steps) {
                if (!isActive) break
                forcedMockLevel = spdAndLv.second
                syncUiState(mockLabel = label)
                onLocationSample(
                    lat = coord.first,
                    lng = coord.second,
                    bearingDeg = bearing,
                    speedKmh = spdAndLv.first,
                )
                delay(4_500L)
            }
            syncUiState(mockLabel = "시뮬레이션 1회 완료 (강제 정체 테스트 가능)")
        }
    }

    private fun stopMockSimulation() {
        mockJob?.cancel()
        mockJob = null
        forcedMockLevel = null
        _uiState.value = _uiState.value.copy(mockSimulationActive = false, mockStepLabel = "")
    }

    private fun syncUiState(mockLabel: String? = null) {
        _uiState.value = _uiState.value.copy(
            isRunning = true,
            approachState = currentApproachState,
            activeRouteName = currentRouteTarget?.displayName.orEmpty(),
            predictedRouteName = lastPredictedRouteName,
            predictionConfidencePct = lastPredictionConfidence,
            preemptiveCardHeadline = lastPreemptiveHeadline,
            preemptiveCardDetail = lastPreemptiveDetail,
            liveCurrentRoad = lastLiveRoadName.orEmpty(),
            liveHeadingDeg = lastLiveHeadingDeg,
            liveForwardLinkCount = lastForwardLinkCount,
            liveRuleTag = lastLiveRuleTag,
            liveDecisionReason = lastLiveDecisionReason,
            liveSpeedKmh = lastSpeedKmh.roundToInt(),
            cooldownRemainingSec = briefingManager.remainingCooldownSec(),
            lastBriefingText = briefingManager.lastBriefingText,
            mockStepLabel = mockLabel ?: _uiState.value.mockStepLabel,
        )
    }

    private fun recordControlDecision(
        road: String,
        forwardLinks: Int,
        spaceMeanKmh: Int?,
        rule: String,
        reason: String,
    ) {
        val draft = ControlDecisionDraft(
            recordedAtMs = System.currentTimeMillis(),
            roadName = road.ifBlank { "도로 미상" },
            forwardLinkCount = forwardLinks,
            spaceMeanSpeedKmh = spaceMeanKmh,
            ruleTagKo = rule,
            decisionReason = reason,
        )
        if (!ControlDecisionClassifier.shouldRecord(lastDecisionDraft, draft)) return
        lastDecisionDraft = draft
        val appContext = applicationContext
        serviceScope.launch {
            runCatching {
                ControlDecisionLogRepository(TrafficDatabase.get(appContext).decisionLogDao()).append(draft)
            }
        }
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        val ch = NotificationChannel(CHANNEL_ID, "스마트 교통 관제 서비스", NotificationManager.IMPORTANCE_LOW).apply {
            enableVibration(false)
            setSound(null, null)
        }
        mgr.createNotificationChannel(ch)
    }

    private fun buildNotification(content: String): Notification {
        val openPi = PendingIntent.getActivity(
            this, 801,
            Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopPi = PendingIntent.getService(
            this, 802,
            Intent(this, TrafficMonitorService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_traffic)
            .setContentTitle("🎙 스마트 교통 관제 (${currentApproachState.labelKo})")
            .setContentText(content)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPi)
            .addAction(0, "관제 종료", stopPi)
            .build()
    }

    private fun updateNotification(content: String) {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        runCatching { mgr.notify(NOTIF_ID, buildNotification(content)) }
    }

    override fun onDestroy() {
        stopMockSimulation()
        pollJob?.cancel()
        uiTickJob?.cancel()
        fusedCallback?.let { cb -> runCatching { fusedClient?.removeLocationUpdates(cb) } }
        fallbackListener?.let { l -> runCatching { fallbackLocationManager?.removeUpdates(l) } }
        briefingManager.release()
        serviceScope.cancel()
        _uiState.value = _uiState.value.copy(
            isRunning = false,
            approachState = ApproachState.IDLE,
            mockSimulationActive = false,
            mockStepLabel = "",
        )
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "smart_traffic_monitor"
        private const val NOTIF_ID = 7801
        private const val ACTION_STOP = "com.daegu.trafficalert.monitor.STOP"
        private const val ACTION_MANUAL_BRIEF = "com.daegu.trafficalert.monitor.MANUAL_BRIEF"
        private const val ACTION_START_MOCK = "com.daegu.trafficalert.monitor.START_MOCK"
        private const val ACTION_STOP_MOCK = "com.daegu.trafficalert.monitor.STOP_MOCK"
        private const val ACTION_FORCE_CONGESTION = "com.daegu.trafficalert.monitor.FORCE_CONGESTION"
        private const val ACTION_AUTO_GREET_START = "com.daegu.trafficalert.monitor.AUTO_GREET_START"
        private const val ACTION_CYCLE_VOICE = "com.daegu.trafficalert.monitor.CYCLE_VOICE"
        private const val ACTION_SPEAK_CUSTOM = "com.daegu.trafficalert.monitor.SPEAK_CUSTOM"
        private const val EXTRA_MOCK_ROUTE = "mock_route_kind"
        private const val EXTRA_SPEAK_TEXT = "speak_custom_text"

        private val _uiState = MutableStateFlow(TrafficMonitorUiState())
        val uiState: StateFlow<TrafficMonitorUiState> = _uiState.asStateFlow()

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context.applicationContext,
                Intent(context.applicationContext, TrafficMonitorService::class.java),
            )
        }

        fun startWithAutoGreeting(context: Context) {
            ContextCompat.startForegroundService(
                context.applicationContext,
                Intent(context.applicationContext, TrafficMonitorService::class.java).apply {
                    action = ACTION_AUTO_GREET_START
                },
            )
        }

        fun stop(context: Context) {
            runCatching {
                context.applicationContext.startService(
                    Intent(context.applicationContext, TrafficMonitorService::class.java).apply { action = ACTION_STOP }
                )
            }
        }

        fun requestManualBriefing(context: Context) {
            ContextCompat.startForegroundService(
                context.applicationContext,
                Intent(context.applicationContext, TrafficMonitorService::class.java).apply { action = ACTION_MANUAL_BRIEF },
            )
        }

        fun toggleMockSimulation(context: Context, enable: Boolean, routeKind: String = "SINCHEON_DAERO") {
            val act = if (enable) ACTION_START_MOCK else ACTION_STOP_MOCK
            ContextCompat.startForegroundService(
                context.applicationContext,
                Intent(context.applicationContext, TrafficMonitorService::class.java).apply {
                    action = act
                    putExtra(EXTRA_MOCK_ROUTE, routeKind)
                },
            )
        }

        fun forceCongestionMock(context: Context) {
            ContextCompat.startForegroundService(
                context.applicationContext,
                Intent(context.applicationContext, TrafficMonitorService::class.java).apply { action = ACTION_FORCE_CONGESTION },
            )
        }

        fun cycleVoicePersona(context: Context) {
            ContextCompat.startForegroundService(
                context.applicationContext,
                Intent(context.applicationContext, TrafficMonitorService::class.java).apply { action = ACTION_CYCLE_VOICE },
            )
        }

        fun speakCustomBriefing(context: Context, text: String) {
            ContextCompat.startForegroundService(
                context.applicationContext,
                Intent(context.applicationContext, TrafficMonitorService::class.java).apply {
                    action = ACTION_SPEAK_CUSTOM
                    putExtra(EXTRA_SPEAK_TEXT, text)
                },
            )
        }
    }
}
