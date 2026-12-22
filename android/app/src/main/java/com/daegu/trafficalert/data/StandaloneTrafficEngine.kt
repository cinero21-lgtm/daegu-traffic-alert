package com.daegu.trafficalert.data

import android.content.Context
import android.net.Uri
import com.daegu.trafficalert.domain.AlertCertainty
import com.daegu.trafficalert.domain.AlertEventKind
import com.daegu.trafficalert.domain.CctvMatcher
import com.daegu.trafficalert.domain.CommuteAbFormatter
import com.daegu.trafficalert.domain.CommuteAbPolylineExtractor
import com.daegu.trafficalert.domain.CommuteCorridorEngine
import com.daegu.trafficalert.domain.CommuteOd
import com.daegu.trafficalert.domain.CommuteOdResolver
import com.daegu.trafficalert.domain.CommuteProfile
import com.daegu.trafficalert.domain.CommuteRouteDecision
import com.daegu.trafficalert.domain.DaeguCommutePreset
import com.daegu.trafficalert.domain.LearnedCommuteRoute
import com.daegu.trafficalert.domain.NamedPoint
import com.daegu.trafficalert.domain.OsrmRouteOption
import com.daegu.trafficalert.domain.StarPlace
import com.daegu.trafficalert.domain.CongestionForecastEngine
import com.daegu.trafficalert.domain.CongestionGradeEvaluator
import com.daegu.trafficalert.domain.CongestionLevel
import com.daegu.trafficalert.domain.CongestionTruthFilter
import com.daegu.trafficalert.domain.CorridorAlert
import com.daegu.trafficalert.domain.CorridorEarlyWarningEngine
import com.daegu.trafficalert.domain.DaeguCctvNode
import com.daegu.trafficalert.domain.DaeguRoutePresets
import com.daegu.trafficalert.domain.DepartureCalculator
import com.daegu.trafficalert.domain.DirectedRoadLink
import com.daegu.trafficalert.domain.DrivingTelemetry
import com.daegu.trafficalert.domain.ForecastLevel
import com.daegu.trafficalert.domain.ForwardExpresswayDetector
import com.daegu.trafficalert.domain.ForwardExpresswayWarning
import com.daegu.trafficalert.domain.ForwardIncidentSignal
import com.daegu.trafficalert.domain.FrequentCorridor
import com.daegu.trafficalert.domain.FrequentPlace
import com.daegu.trafficalert.domain.FrequentRouteTracker
import com.daegu.trafficalert.domain.MatchedCctv
import com.daegu.trafficalert.domain.NearbyEventInput
import com.daegu.trafficalert.domain.NearbyEventMatch
import com.daegu.trafficalert.domain.NearbyRadiusEvaluator
import com.daegu.trafficalert.domain.NearbyTrafficSignal
import com.daegu.trafficalert.domain.NotificationPolicyEvaluator
import com.daegu.trafficalert.domain.PlaceCongestionForecast
import com.daegu.trafficalert.domain.RawIncidentCandidate
import com.daegu.trafficalert.domain.RawWfsRoadLink
import com.daegu.trafficalert.domain.RoadCycleRecord
import com.daegu.trafficalert.domain.RouteDashboardSnapshot
import com.daegu.trafficalert.domain.SpeedObservation
import com.daegu.trafficalert.domain.TrafficDataVerifier
import com.daegu.trafficalert.domain.TrafficGrade
import com.daegu.trafficalert.domain.VerificationTier
import com.daegu.trafficalert.domain.VerifiedCongestedRoad
import com.daegu.trafficalert.domain.WaypointLatLng
import java.util.concurrent.ConcurrentHashMap
import androidx.glance.appwidget.updateAll
import com.daegu.trafficalert.fcm.DrivingTtsAnnouncer
import com.daegu.trafficalert.fcm.TrafficNotifier
import com.daegu.trafficalert.widget.TrafficGlanceWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class DaeguHub(
    val id: String,
    val label: String,
    val lat: Double,
    val lng: Double,
    val roadHints: List<String>,
    val keywords: List<String>,
)

data class LiveItsLink(
    val roadName: String,
    val speedKmh: Double,
    val travelTimeSec: Double,
    val distKm: Double = 1.0,
)

data class LiveItsIncident(
    val title: String,
    val category: String,
    val locationText: String,
    val lat: Double?,
    val lng: Double?,
    val isFullControl: Boolean,
    val sourceName: String = "대구교통센터",
    val timeRange: String = "",
    val severity: String = "",
    val speedKmh: Double? = null,
    val roadClass: String = "",
    val congestionLevel: String = "",
    val standstillScore: Int = 0,
    val frequentRouteTag: String = "",
    val nearbyCctvs: List<MatchedCctv> = emptyList(),
    val cctvCatalogLoaded: Boolean = false,
    val observedAtEpochMs: Long = System.currentTimeMillis(),
    val isVerifiedRealtime: Boolean = true,
)

data class LiveSourceTelemetry(
    val atmsCctvCount: Int = 0,
    val itsCctvCount: Int = 0,
    val itsLinkCount: Int = 0,
    val itsIncidentCount: Int = 0,
    val rawWfsLinkCount: Int = 0,
    val verifiedWfsRoadCount: Int = 0,
    val itsStatusText: String = "대구 ATMS 단독 (ITS 키 미입력)",
)

/**
 * 집 밖(LTE/5G) 환경에서 Mac/로컬 서버 연결 없이도 삼성폰 단독으로
 * ITS 국가교통정보센터 및 Google Maps 실시간 정체를 직접 조회하고 로컬 푸시 알림을 띄우는 독립 엔진.
 */
object StandaloneTrafficEngine {
    @Volatile
    private var appContextRef: Context? = null

    fun attachContext(context: Context) {
        appContextRef = context.applicationContext
    }

    private const val DAEGU_BBOX = "minX=128.450000&maxX=128.780000&minY=35.750000&maxY=35.980000"
    private val _telemetryFlow = MutableStateFlow(LiveSourceTelemetry())
    val telemetryFlow: StateFlow<LiveSourceTelemetry> = _telemetryFlow.asStateFlow()
    private val _cctvCatalogFlow = MutableStateFlow<List<DaeguCctvNode>>(emptyList())
    val cctvCatalogFlow: StateFlow<List<DaeguCctvNode>> = _cctvCatalogFlow.asStateFlow()
    private val _placeForecastsFlow = MutableStateFlow<Map<String, PlaceCongestionForecast>>(emptyMap())
    val placeForecastsFlow: StateFlow<Map<String, PlaceCongestionForecast>> = _placeForecastsFlow.asStateFlow()
    private val _forwardWarningFlow = MutableStateFlow<ForwardExpresswayWarning?>(null)
    val forwardWarningFlow: StateFlow<ForwardExpresswayWarning?> = _forwardWarningFlow.asStateFlow()
    private val _corridorAlertFlow = MutableStateFlow<CorridorAlert?>(null)
    val corridorAlertFlow: StateFlow<CorridorAlert?> = _corridorAlertFlow.asStateFlow()
    private val _commuteDecisionFlow = MutableStateFlow<CommuteRouteDecision?>(null)
    val commuteDecisionFlow: StateFlow<CommuteRouteDecision?> = _commuteDecisionFlow.asStateFlow()
    private val placeSpeedHistory = ConcurrentHashMap<String, MutableList<SpeedObservation>>()
    private val forwardCooldowns = ConcurrentHashMap<String, Long>()
    private val corridorCooldowns = ConcurrentHashMap<String, Pair<Long, Int>>()
    private val wfsLock = Any()
    @Volatile
    private var wfsCycleHistory: Map<String, RoadCycleRecord> = emptyMap()
    @Volatile
    private var lastVerifiedWfsRoads: List<VerifiedCongestedRoad> = emptyList()
    @Volatile
    private var lastWfsFetchedAtMs: Long = 0L
    @Volatile
    private var cachedNationwideKey: String = ""
    @Volatile
    private var cachedNationwideAtMs: Long = 0L
    @Volatile
    private var cachedNationwideIncidents: List<ForwardIncidentSignal> = emptyList()
    @Volatile
    private var cachedNationwideRoads: List<VerifiedCongestedRoad> = emptyList()
    private val cctvFetchLock = Any()
    @Volatile
    private var cachedCctvCatalog: List<DaeguCctvNode> = emptyList()
    @Volatile
    private var cachedCctvFetchedAtMs: Long = 0L
    @Volatile
    private var cachedCctvItsKeyHash: Int = 0

    private val hubs = listOf(
        DaeguHub("beomeo", "수성구(범어동)", 35.8590, 128.6260, listOf("달구벌대로", "동대구로", "범어네거리"), listOf("범어", "수성구", "범어동")),
        DaeguHub("bukgu", "대구 북구", 35.9080, 128.5830, listOf("신천대로", "침산교", "노원로"), listOf("북구", "침산", "산격", "복현")),
        DaeguHub("exco", "북구 엑스코(EXCO)", 35.9069, 128.6119, listOf("유통단지로", "엑스코로", "신천대로", "동북로"), listOf("엑스코", "exco", "유통단지")),
        DaeguHub("dongdaegu", "동대구역", 35.8778, 128.6285, listOf("동대구로", "효신로", "신암남로"), listOf("동대구", "동대구역", "신세계")),
        DaeguHub("seongseo", "성서공단", 35.8520, 128.5100, listOf("달구벌대로", "성서공단로", "신천대로"), listOf("성서", "성서공단", "계명대", "달서")),
        DaeguHub("chilgok", "북구 칠곡", 35.9390, 128.5560, listOf("칠곡중앙대로", "팔거천동로", "신천대로"), listOf("칠곡", "태전", "학정", "읍내")),
        DaeguHub("suseongmot", "수성못", 35.8280, 128.6180, listOf("수성못길", "무학로", "신천대로"), listOf("수성못", "지산", "범물")),
        DaeguHub("banwoldang", "반월당", 35.8648, 128.5933, listOf("달구벌대로", "중앙대로", "반월당"), listOf("반월당", "중구", "동성로")),
        DaeguHub("innov", "대구 혁신도시", 35.8825, 128.7280, listOf("안심로", "이노밸리로", "동대구로"), listOf("혁신", "각산", "신서")),
        DaeguHub("seodaegu", "서대구역", 35.8814, 128.5401, listOf("와룡로", "신천대로", "서대구로"), listOf("서대구", "이현")),
    )

    // 대구 주요 교차로·간선도로 핀포인트 좌표 테이블 (정체/교통량 급증 구간 지도 핀포인트 매핑용)
    private val pinpointTable = listOf(
        "범어네거리" to (35.8590 to 128.6260),
        "수성구청" to (35.8586 to 128.6284),
        "범어" to (35.8590 to 128.6260),
        "동대구역" to (35.8778 to 128.6285),
        "동대구로" to (35.8685 to 128.6275),
        "달구벌대로" to (35.8620 to 128.6100),
        "신천대로" to (35.8840 to 128.6020),
        "침산교" to (35.8942 to 128.5910),
        "침산" to (35.8910 to 128.5900),
        "경대교" to (35.8860 to 128.6115),
        "공고네거리" to (35.8815 to 128.6170),
        "복현오거리" to (35.8995 to 128.6235),
        "엑스코" to (35.9069 to 128.6119),
        "유통단지" to (35.9050 to 128.6150),
        "산격" to (35.9020 to 128.6010),
        "반월당" to (35.8648 to 128.5933),
        "중앙대로" to (35.8690 to 128.5935),
        "두산오거리" to (35.8330 to 128.6225),
        "수성못" to (35.8280 to 128.6180),
        "수성호텔" to (35.8265 to 128.6195),
        "황금네거리" to (35.8475 to 128.6245),
        "앞산네거리" to (35.8415 to 128.5830),
        "성당네거리" to (35.8495 to 128.5565),
        "두류공원" to (35.8515 to 128.5580),
        "두류네거리" to (35.8570 to 128.5560),
        "팔달교" to (35.9025 to 128.5565),
        "만평네거리" to (35.8905 to 128.5625),
        "상인" to (35.8190 to 128.5370),
        "월곡네거리" to (35.8165 to 128.5450),
        "월촌역" to (35.8265 to 128.5425),
        "진천" to (35.8130 to 128.5230),
        "성서IC" to (35.8505 to 128.5160),
        "성서" to (35.8520 to 128.5100),
        "매천대교" to (35.8995 to 128.5415),
        "칠곡" to (35.9390 to 128.5560),
        "다사" to (35.8675 to 128.4630),
        "강창교" to (35.8555 to 128.4810),
        "서대구" to (35.8814 to 128.5401),
        "안심" to (35.8750 to 128.7200),
        "혁신도시" to (35.8825 to 128.7280),
        "원대" to (35.8872 to 128.5795),
        "학정" to (35.9455 to 128.5630),
        "팔거" to (35.9360 to 128.5565),
        "만촌" to (35.8625 to 128.6460),
        "효목" to (35.8765 to 128.6435),
        "태전" to (35.9235 to 128.5485),
        "죽전" to (35.8575 to 128.5365),
        "용산" to (35.8550 to 128.5250),
        "이천" to (35.8558 to 128.5982),
        "동덕" to (35.8693 to 128.6040),
        "호국" to (35.9320 to 128.5620),
        "시지" to (35.8405 to 128.7030),
        "율하" to (35.8665 to 128.6935),
    )

    private fun resolveDaeguPinpoint(text: String): Pair<Double, Double>? {
        val clean = text.trim()
        if (clean.isBlank()) return null
        return pinpointTable.firstOrNull { (kw, _) -> clean.contains(kw) }?.second
    }

    fun resolveHub(query: String): DaeguHub {
        val q = query.trim()
        val coordMatch = Regex("""^(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)$""").find(q)
        if (coordMatch != null) {
            val lat = coordMatch.groupValues[1].toDoubleOrNull() ?: 35.8714
            val lng = coordMatch.groupValues[2].toDoubleOrNull() ?: 128.6014
            val nearest = hubs.minByOrNull { (it.lat - lat) * (it.lat - lat) + (it.lng - lng) * (it.lng - lng) }
            return DaeguHub(
                id = "gps_origin",
                label = "내 현재 위치",
                lat = lat,
                lng = lng,
                roadHints = nearest?.roadHints ?: listOf("신천대로", "달구벌대로"),
                keywords = emptyList(),
            )
        }
        val lower = q.lowercase()
        val matched = hubs.firstOrNull { hub -> hub.keywords.any { lower.contains(it.lowercase()) } }
        if (matched != null) return matched
        return DaeguHub(
            id = "custom_${q.hashCode().toString().replace("-", "n")}",
            label = q.ifBlank { "대구 중심" },
            lat = 35.8714,
            lng = 128.6014,
            roadHints = listOf(q, "달구벌대로", "신천대로"),
            keywords = listOf(q),
        )
    }

    suspend fun startOutdoorImmediateDrive(
        context: Context,
        originText: String,
        destinationText: String,
        originLat: Double? = null,
        originLng: Double? = null,
        itsApiKey: String,
        googleMapsKey: String,
    ): Result<ActiveNavigationSession> = withContext(Dispatchers.IO) {
        runCatching {
            val resolvedOriginText = if (originLat != null && originLng != null &&
                (originText.isBlank() || originText == "범어동" || originText == "내 위치")
            ) {
                "$originLat,$originLng"
            } else {
                originText.ifBlank { "범어동" }
            }

            val originHub = resolveHub(resolvedOriginText)
            val destHub = resolveHub(destinationText)
            val profileId = "p_nav_${destHub.id}"

            val profile = CommuteProfile(
                profileId = profileId,
                label = "[바로 운행] ${destHub.label}",
                displayArea = "${originHub.label} → ${destHub.label}",
                activeDays = listOf(1, 2, 3, 4, 5, 6, 7),
                departureTime = currentHm(),
                targetArrivalTime = DepartureCalculator.formatMinutesToHm(
                    DepartureCalculator.parseHmToMinutes(currentHm()) + 30
                ),
                baselineDurationMin = 25,
                alertThresholdMin = 5,
                watchMode = "IMMEDIATE",
                activeNavigation = true,
            )

            val session = evaluateRouteLive(
                context = context,
                profile = profile,
                originHub = originHub,
                destHub = destHub,
                itsApiKey = itsApiKey,
                googleMapsKey = googleMapsKey,
                fireAlertIfNeeded = true,
            )
            TrafficPreferencesStore(context).saveProfile(profile)
            session
        }
    }

    suspend fun evaluateProfileLive(
        context: Context,
        profile: CommuteProfile,
        itsApiKey: String,
        googleMapsKey: String,
        fireAlertIfNeeded: Boolean,
    ): RouteDashboardSnapshot = withContext(Dispatchers.IO) {
        val parts = profile.displayArea.split("→").map { it.trim() }
        val originHub = resolveHub(parts.firstOrNull() ?: "범어동")
        val destHub = resolveHub(parts.getOrNull(1) ?: "대구 북구")
        evaluateRouteLive(
            context = context,
            profile = profile,
            originHub = originHub,
            destHub = destHub,
            itsApiKey = itsApiKey,
            googleMapsKey = googleMapsKey,
            fireAlertIfNeeded = fireAlertIfNeeded,
        ).dashboard
    }

    /**
     * 경로 설정·GPS 유무·3km 범위와 무관하게 대구 전역의 실측 교통 이벤트
     * (WFS 5단계 정체 링크 + 레이더 돌발 + 공식 돌발·공사 + ITS)를 수집해
     * 도로유형별 5단계 정체등급과 자주 가는 경로 매칭을 입혀 지도 핀포인트로 반환한다.
     */
    suspend fun fetchDaeguAllLivePinpoints(
        itsApiKey: String = "",
        frequentPlaces: List<FrequentPlace> = emptyList(),
        frequentCorridors: List<FrequentCorridor> = emptyList(),
    ): List<LiveItsIncident> = withContext(Dispatchers.IO) {
        val (portalLinks, portalIncidents, _) = fetchDaeguPortalLive()
        val officialRoads = portalIncidents.map { it.locationText }.filter { it.isNotBlank() }.toSet()
        val wfsCongested = fetchDaeguWfsCongestedLinks(officialRoads)
        val cctvCatalog = fetchDaeguCctvCatalog(itsApiKey = itsApiKey)
        val catalogLoaded = cctvCatalog.isNotEmpty()
        val (itsLinks, itsIncidents, itsOk) = if (itsApiKey.isNotBlank()) {
            fetchItsLive(itsApiKey)
        } else {
            Triple(emptyList(), emptyList(), false)
        }
        val curTel = _telemetryFlow.value
        val itsStatus = when {
            itsApiKey.isBlank() -> "대구 ATMS ${curTel.atmsCctvCount}대 단독 (ITS 미입력)"
            itsOk || curTel.itsCctvCount > 0 ->
                "ITS 활성 · 고속/국도 CCTV +${curTel.itsCctvCount}대 · 소통 ${itsLinks.size}건 · 돌발 ${itsIncidents.size}건"
            else -> "ITS 키 확인 필요 (응답 없음 · 대구 ATMS ${curTel.atmsCctvCount}대 동작 중)"
        }
        _telemetryFlow.value = curTel.copy(
            itsLinkCount = itsLinks.size,
            itsIncidentCount = itsIncidents.size,
            itsStatusText = itsStatus,
        )
        // getDelayTrafficInfo(portalLinks)는 타임스탬프·다중링크 검증이 없는 포털 요약 캐시로
        // 지난 정체 잔존의 주원인이므로 지도 핀포인트 생성에서 완전 제외한다.
        // 오직 실시간 시각·다중링크 검증을 통과한 WFS 정체/정체예상 및 공식 돌발/공사만 표시하며,
        // 정상 속도(CongestionLevel.FREE)로 회복된 구간은 반드시 핀포인트에서 즉시 제거한다.
        val nowFilterMs = System.currentTimeMillis()
        (portalIncidents + itsIncidents + wfsCongested)
            .filter { inc ->
                if (!inc.isVerifiedRealtime || !TrafficDataVerifier.isRealtimeTrafficRecord(inc.observedAtEpochMs, nowFilterMs)) {
                    return@filter false
                }
                val spd = inc.speedKmh
                if (spd != null && spd > 0.0 && !inc.isFullControl) {
                    val evalLevel = CongestionGradeEvaluator.evaluate(inc.locationText, spd).level
                    if (evalLevel == CongestionLevel.FREE) return@filter false
                }
                true
            }
            .mapNotNull { inc ->
                val lat = inc.lat ?: resolveDaeguPinpoint(inc.locationText)?.first ?: return@mapNotNull null
                val lng = inc.lng ?: resolveDaeguPinpoint(inc.locationText)?.second ?: return@mapNotNull null
                val freqMatch = if (frequentPlaces.isNotEmpty() || frequentCorridors.isNotEmpty()) {
                    FrequentRouteTracker.matchEvent(lat, lng, frequentPlaces, frequentCorridors)
                } else {
                    null
                }
                val nearCctvs = if (catalogLoaded) {
                    CctvMatcher.findNearby(lat, lng, cctvCatalog, maxRadiusKm = CctvMatcher.DEFAULT_MATCH_RADIUS_KM, maxCount = 3)
                } else {
                    emptyList()
                }
                inc.copy(
                    lat = lat,
                    lng = lng,
                    frequentRouteTag = freqMatch?.label ?: inc.frequentRouteTag,
                    nearbyCctvs = nearCctvs,
                    cctvCatalogLoaded = catalogLoaded,
                )
            }
            .distinctBy { "${it.locationText}_${it.congestionLevel.ifBlank { it.category }}" }
            .sortedWith(
                compareByDescending<LiveItsIncident> { it.frequentRouteTag.isNotBlank() }
                    .thenByDescending { CongestionLevel.fromRaw(it.congestionLevel)?.rank ?: if (it.isFullControl) 4 else 2 }
                    .thenByDescending { it.standstillScore }
            )
            .take(40)
    }

    fun nearestDaeguLocationLabel(lat: Double, lng: Double): String {
        val nearest = pinpointTable.minByOrNull { (_, pt) ->
            val dLat = pt.first - lat
            val dLng = pt.second - lng
            dLat * dLat + dLng * dLng
        }
        if (nearest != null) {
            val dKm = FrequentRouteTracker.haversineKm(lat, lng, nearest.second.first, nearest.second.second)
            if (dKm <= 2.2) return "${nearest.first} 인근"
        }
        return "대구 (${"%.3f".format(lat)}, ${"%.3f".format(lng)})"
    }

    /**
     * 등록된 '★ 자주 가는 위치' 전체에 대해 4신호(속도 급락 추세 · 인접 2.5km 돌발/정체 전파 ·
     * 온디바이스 요일×시간대 평소 속도 편차 · 코어 저속)를 종합해 '정체 예상'을 산출하고,
     * 위험도 60점 이상(정체 예상 / 정체 임박) 시 알림 정책과 30분 쿨다운을 준수해 상태바 알림을 발송한다.
     */
    suspend fun evaluateRegisteredPlaceForecasts(
        context: Context,
        places: List<FrequentPlace>,
        livePinpoints: List<LiveItsIncident>,
        fireAlertIfNeeded: Boolean = true,
    ): Map<String, PlaceCongestionForecast> = withContext(Dispatchers.IO) {
        val confirmedPlaces = places.filter { it.isConfirmed }
        if (confirmedPlaces.isEmpty()) {
            _placeForecastsFlow.value = emptyMap()
            return@withContext emptyMap()
        }
        val prefs = TrafficPreferencesStore(context)
        val nowMs = System.currentTimeMillis()
        val cal = Calendar.getInstance()
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        val isWeekday = dow != Calendar.SATURDAY && dow != Calendar.SUNDAY
        val hourOfDay = cal.get(Calendar.HOUR_OF_DAY)

        val signals = livePinpoints.mapNotNull { inc ->
            val la = inc.lat ?: return@mapNotNull null
            val ln = inc.lng ?: return@mapNotNull null
            val level = CongestionLevel.fromRaw(inc.congestionLevel)
            val isInc = inc.isFullControl ||
                inc.category.contains("사고") || inc.category.contains("통제") ||
                inc.category.contains("공사") || inc.category.contains("정지")
            NearbyTrafficSignal(
                lat = la,
                lng = ln,
                speedKmh = inc.speedKmh,
                congestionLevel = level,
                isIncidentOrControl = isInc,
                label = inc.locationText.ifBlank { inc.title },
            )
        }

        val policy = prefs.notificationPolicyFlow.first()
        val quiet = prefs.quietModeFlow.first()
        val nowHm = currentHm()
        val policyAllows = !quiet && NotificationPolicyEvaluator.shouldAllow(policy, AlertEventKind.CONGESTION, nowHm)

        val results = LinkedHashMap<String, PlaceCongestionForecast>()
        for (place in confirmedPlaces) {
            val history = placeSpeedHistory[place.id]?.toList().orEmpty()
            val baseline = prefs.getPlaceHourBaseline(place.id, isWeekday, hourOfDay)
            val forecast = CongestionForecastEngine.evaluatePlace(
                place = place,
                signals = signals,
                recentSpeedHistory = history,
                historicalHourBaselineKmh = baseline,
                nowMs = nowMs,
            )
            results[place.id] = forecast

            // 실측 평균 속도가 있으면 롤링 이력(35분/6회) 및 온디바이스 시간대 기준선(EMA) 자동 누적
            val obsSpeed = forecast.currentAvgSpeedKmh
            if (obsSpeed != null && obsSpeed > 0.0) {
                val list = placeSpeedHistory.getOrPut(place.id) { mutableListOf() }
                synchronized(list) {
                    val last = list.lastOrNull()
                    if (last == null || (nowMs - last.timestampMs) >= 4L * 60L * 1000L) {
                        list.add(SpeedObservation(obsSpeed, nowMs))
                        while (list.size > 6) list.removeAt(0)
                    }
                }
                runCatching { prefs.updatePlaceHourBaseline(place.id, isWeekday, hourOfDay, obsSpeed) }
            }

            // 허위 반복 알림 원천 차단: 즐겨찾기 지점 예측은 지도 UI 배지 갱신만 수행하고 상태바 푸시는 발송하지 않는다.
            if (false && fireAlertIfNeeded && policyAllows && forecast.level.rank >= ForecastLevel.LIKELY.rank) {
                if (prefs.canFireForecastAlert(place.id, nowMs)) {
                    prefs.recordForecastAlertFired(place.id, nowMs)
                    val grade = if (forecast.level == ForecastLevel.IMMINENT) TrafficGrade.DANGER else TrafficGrade.WARNING
                    TrafficNotifier.show(
                        context = context,
                        grade = grade,
                        deltaMin = if (forecast.level == ForecastLevel.IMMINENT) 15 else 10,
                        recommendedLeaveAt = "${place.name} ${forecast.level.shortBadge}",
                        messageOneLine = "⚠️ ${forecast.summaryOneLine} (탭하여 CCTV 확인)",
                    )
                }
            }
        }
        _placeForecastsFlow.value = results
        results
    }

    /**
     * 내 현재 GPS 위치 기준 대구 반경 N km(기본 3km) 이내 실측 도로상황(사고·통제·공사·정체·급증)을
     * 평가하고, 신규 감지 지점에 대해 출처·거리·시각을 포함한 상태바 알림을 발송한다.
     */
    suspend fun evaluateNearbyRadius(
        context: Context,
        userLat: Double,
        userLng: Double,
        userBearingDeg: Float? = null,
        userSpeedKmh: Int? = null,
        radiusKm: Double = NearbyRadiusEvaluator.DEFAULT_RADIUS_KM,
        itsApiKey: String = "",
        fireAlertIfNeeded: Boolean = true,
    ): List<NearbyEventMatch> = withContext(Dispatchers.IO) {
        val prefs = TrafficPreferencesStore(context)
        val rInt = radiusKm.roundToInt().coerceIn(1, 5)
        val insideDaegu = NearbyRadiusEvaluator.isInsideDaegu(userLat, userLng)
        if (!insideDaegu) {
            // 대구 권역 밖에서도 ITS 키가 있으면 전국 고속도로(type=ex) 전방 5·10·15km 코리더 경보를 동작시킨다.
            if (itsApiKey.isNotBlank()) {
                evaluateNationwideCorridorWarning(
                    context = context,
                    prefs = prefs,
                    userLat = userLat,
                    userLng = userLng,
                    userSpeedKmh = userSpeedKmh,
                    userBearingDeg = userBearingDeg,
                    itsApiKey = itsApiKey,
                    localIncidents = emptyList(),
                    fireAlertIfNeeded = fireAlertIfNeeded,
                )
                prefs.saveNearbySummary("전국 고속도로 전방 5·10·15km 코리더 감시 활성 (ITS)", 0)
            } else {
                prefs.saveNearbySummary("대구 권역 외 위치 — ITS 키 입력 시 전국 고속도로 감시 가능", 0)
            }
            return@withContext emptyList()
        }

        val (portalLinks, portalIncidents, _) = fetchDaeguPortalLive()
        val officialRoads = portalIncidents.map { it.locationText }.filter { it.isNotBlank() }.toSet()
        val wfsCongested = fetchDaeguWfsCongestedLinks(officialRoads)
        val (itsLinks, itsIncidents, _) = if (itsApiKey.isNotBlank()) {
            fetchItsLive(itsApiKey)
        } else {
            Triple(emptyList(), emptyList(), false)
        }

        // 포그라운드 주행 텔레메트리 기반 전방 고속화도로(신천대로·신천동로 등) + 전국 고속도로 5·10·15km 코리더 경보 평가
        evaluateForwardExpresswayWarning(
            context = context,
            prefs = prefs,
            userLat = userLat,
            userLng = userLng,
            userSpeedKmh = userSpeedKmh,
            userBearingDeg = userBearingDeg,
            incidents = portalIncidents + itsIncidents,
            fireAlertIfNeeded = fireAlertIfNeeded,
        )
        evaluateNationwideCorridorWarning(
            context = context,
            prefs = prefs,
            userLat = userLat,
            userLng = userLng,
            userSpeedKmh = userSpeedKmh,
            userBearingDeg = userBearingDeg,
            itsApiKey = itsApiKey,
            localIncidents = portalIncidents + itsIncidents,
            fireAlertIfNeeded = fireAlertIfNeeded,
        )

        val currentHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val isLateNight = currentHour >= 23 || currentHour < 6

        val candidates = buildList<NearbyEventInput> {
            (portalIncidents + itsIncidents + wfsCongested).forEachIndexed { idx, inc ->
                val lat = inc.lat ?: resolveDaeguPinpoint(inc.locationText)?.first ?: return@forEachIndexed
                val lng = inc.lng ?: resolveDaeguPinpoint(inc.locationText)?.second ?: return@forEachIndexed
                add(
                    NearbyEventInput(
                        id = "${inc.locationText}_${inc.category}_$idx",
                        title = inc.title,
                        category = inc.category,
                        locationText = inc.locationText,
                        lat = lat,
                        lng = lng,
                        isFullControl = inc.isFullControl,
                        sourceName = inc.sourceName,
                        timeRange = inc.timeRange,
                        severity = inc.severity,
                    )
                )
            }
            itsLinks.filter { it.speedKmh <= 18.0 }.forEach { link ->
                val pt = resolveDaeguPinpoint(link.roadName) ?: return@forEach
                val isSurge = link.speedKmh <= 12.0
                add(
                    NearbyEventInput(
                        id = "its_${link.roadName}",
                        title = "${link.roadName} 평균 ${link.speedKmh.roundToInt()}km/h ${if (isSurge) "교통량 급증" else "도로 정체"}",
                        category = if (isSurge) "교통량 급증" else "정체",
                        locationText = link.roadName,
                        lat = pt.first,
                        lng = pt.second,
                        sourceName = "ITS 실측",
                        timeRange = currentHm(),
                        severity = "${link.speedKmh.roundToInt()}km/h",
                    )
                )
            }
            if (!isLateNight) {
                portalLinks.filter { it.distKm >= 1.0 && it.speedKmh <= 15.0 }.forEach { link ->
                    val pt = resolveDaeguPinpoint(link.roadName) ?: return@forEach
                    add(
                        NearbyEventInput(
                            id = "portal_${link.roadName}",
                            title = "${link.roadName} (${"%.1f".format(link.distKm)}km · ${link.speedKmh.roundToInt()}km/h 정체)",
                            category = "정체",
                            locationText = link.roadName,
                            lat = pt.first,
                            lng = pt.second,
                            sourceName = "대구교통센터",
                            timeRange = currentHm(),
                            severity = "${link.speedKmh.roundToInt()}km/h",
                        )
                    )
                }
            }
        }.distinctBy { "${it.locationText}_${it.category}" }

        val matches = NearbyRadiusEvaluator.filterAndRank(
            userLat = userLat,
            userLng = userLng,
            userBearingDeg = userBearingDeg,
            userSpeedKmh = userSpeedKmh,
            radiusKm = radiusKm,
            events = candidates,
        )

        val nowHm = currentHm()
        if (matches.isEmpty()) {
            prefs.saveNearbySummary("내 주변 ${rInt}km 도로 소통 원활 (최근 확인 $nowHm)", 0)
            return@withContext emptyList()
        }

        val accCount = matches.count { it.event.isFullControl || it.event.category.contains("사고") || it.event.category.contains("통제") }
        val congCount = matches.count { it.event.category.contains("정체") || it.event.category.contains("급증") }
        val workCount = matches.count { it.event.category.contains("공사") }
        prefs.saveNearbySummary(
            "내 주변 ${rInt}km 감지 ${matches.size}건 (사고·통제 $accCount · 정체 $congCount · 공사 $workCount · $nowHm)",
            matches.size,
        )

        if (!fireAlertIfNeeded) return@withContext matches

        val policy = prefs.notificationPolicyFlow.first()
        val nowMs = System.currentTimeMillis()
        val cooldowns = prefs.getNearbyCooldowns()
        val freshMatches = NearbyRadiusEvaluator.filterNewAlerts(matches, cooldowns, nowMs)
        val sentKeys = mutableListOf<String>()

        freshMatches.take(2).forEach { match ->
            val kind = NotificationPolicyEvaluator.classifyEventKind(match.event.category, match.event.title)
            if (!NotificationPolicyEvaluator.shouldAllow(policy, kind, nowHm)) return@forEach
            val msg = NearbyRadiusEvaluator.formatNotificationText(match)
            val grade = when {
                match.event.isFullControl || match.event.category.contains("사고") -> TrafficGrade.DANGER
                match.event.category.contains("급증") || match.event.category.contains("정체") -> TrafficGrade.WARNING
                else -> TrafficGrade.CAUTION
            }
            val alertEntity = CachedAlertEntity(
                alertKey = "${match.dedupKey}_${nowMs / 1_800_000L}",
                profileId = "nearby_${rInt}km",
                alertType = kind.name,
                grade = grade.name,
                deltaMin = 0,
                recommendedRouteType = "PRIMARY_A",
                recommendedLeaveAt = "${match.directionLabel} ${match.distanceKm}km",
                messageOneLine = msg,
                incidentTitle = match.event.title,
                incidentLocation = match.event.locationText,
                incidentLat = match.event.lat,
                incidentLng = match.event.lng,
                evaluatedAt = currentIso(),
            )
            TrafficDatabase.get(context).alertDao().upsert(alertEntity)
            // 허위 반복 알림 차단: 반경 스캔은 인앱 목록/지도 핀포인트만 갱신하고 상태바 푸시는 단일 LiveRoadControlEngine만 담당한다.
            sentKeys.add(match.dedupKey)
        }
        prefs.recordNearbyCooldowns(sentKeys, nowMs)
        matches
    }

    private suspend fun evaluateRouteLive(
        context: Context,
        profile: CommuteProfile,
        originHub: DaeguHub,
        destHub: DaeguHub,
        itsApiKey: String,
        googleMapsKey: String,
        fireAlertIfNeeded: Boolean,
    ): ActiveNavigationSession {
        val distKm = haversineKm(originHub.lat, originHub.lng, destHub.lat, destHub.lng) * 1.25
        val baseMin = max(8, ((distKm / 30.0) * 60.0).roundToInt())

        // 1순위: Google Maps API 키가 있으면 Google Directions 실시간 교통 직접 조회
        if (googleMapsKey.isNotBlank()) {
            val gRes = runCatching {
                queryGoogleDirections(originHub, destHub, googleMapsKey)
            }.getOrNull()
            if (gRes != null) {
                val (wpsA, wpsB, estMin, altMin, deltaMin, roadSummary) = gRes
                val grade = DepartureCalculator.classifyGrade(deltaMin, false)
                val leaveAt = if (profile.watchMode == "IMMEDIATE") "지금 출발"
                else DepartureCalculator.computeRecommendedDeparture(profile.targetArrivalTime, estMin, profile.bufferMin)
                val summary = if (deltaMin >= 5) {
                    "$roadSummary 정체로 평소보다 ${deltaMin}분 지연 (예상 ${estMin}분)"
                } else {
                    "$roadSummary 소통 원활 (${estMin}분)"
                }
                val snap = RouteDashboardSnapshot(
                    profileId = profile.profileId,
                    grade = grade,
                    deltaMin = deltaMin,
                    routeAEstimatedMin = estMin,
                    routeBEstimatedMin = altMin,
                    recommendedRouteType = if (altMin != null && altMin + 2 < estMin) "ALT_B" else "PRIMARY_A",
                    recommendedLeaveAt = leaveAt,
                    summaryOneLine = summary,
                    apiStatus = "OK",
                    freshnessMin = 0,
                    updatedAtLabel = currentHm(),
                    watchMode = profile.watchMode,
                    activeNavigation = profile.activeNavigation,
                    displayArea = profile.displayArea,
                )
                persistAndNotify(context, profile, snap, null, deltaMin >= 15, fireAlertIfNeeded)
                return ActiveNavigationSession(
                    profileId = profile.profileId,
                    destinationLabel = destHub.label,
                    destinationLat = destHub.lat,
                    destinationLng = destHub.lng,
                    routeAWaypoints = wpsA,
                    routeBWaypoints = wpsB,
                    estimatedMin = estMin,
                    dashboard = snap,
                )
            }
        }

        // 2순위: 대구광역시 교통종합정보 포털(무인증 돌발+레이더+실측 WFS 정체링크) + ITS 백업 수집
        val (portalLinks, portalIncidents, portalOk) = fetchDaeguPortalLive()
        val wfsCongestedPinpoints = fetchDaeguWfsCongestedLinks()
        val (itsLinks, itsIncidents, itsOk) = if (itsApiKey.isNotBlank()) {
            fetchItsLive(itsApiKey)
        } else {
            Triple(emptyList(), emptyList(), false)
        }
        val incidents = (portalIncidents + itsIncidents).distinctBy { "${it.locationText}_${it.title}" }
        val apiOk = portalOk || itsOk || wfsCongestedPinpoints.isNotEmpty()

        val osrmRes = queryOsrmRoute(originHub, destHub)
        val realBaseMin = osrmRes?.durationMin ?: max(8, ((distKm / 32.0) * 60.0).roundToInt())

        val hints = (originHub.roadHints + destHub.roadHints).toSet()
        val currentHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val isLateNight = currentHour >= 23 || currentHour < 6

        // ITS 전체 소통 링크(원활 포함)에서만 전체 평균 속도를 산출한다.
        // portalLinks(getDelayTrafficInfo)는 0.4km 단거리 신호대기 구간도 '정체'로 표시되므로
        // 1km 미만 단거리 및 심야(23~06시)에는 정체 근거로 절대 사용하지 않는다.
        val itsMatched = itsLinks.filter { l -> hints.any { h -> l.roadName.contains(h) } }
        val portalMatched = if (isLateNight) {
            emptyList()
        } else {
            portalLinks.filter { l ->
                l.distKm >= 1.0 && l.speedKmh <= 15.0 && hints.any { h -> l.roadName.contains(h) }
            }
        }

        val measuredAvgSpeed: Double? = if (itsMatched.size >= 5) {
            itsMatched.map { it.speedKmh }.average()
        } else {
            null
        }

        // 확인된 실측 정체/교통량 급증 구간도 정확한 대구 핀포인트 좌표로 변환해 지도 마커 & 알림 대상으로 합류
        val verifiedDelayPinpoints = buildList {
            itsLinks.filter { it.speedKmh <= 18.0 }.take(6).forEach { link ->
                val pt = resolveDaeguPinpoint(link.roadName) ?: return@forEach
                val isSurge = link.speedKmh <= 12.0
                add(
                    LiveItsIncident(
                        title = "${link.roadName} 평균 ${link.speedKmh.roundToInt()}km/h ${if (isSurge) "교통량 급증" else "도로 정체"}",
                        category = if (isSurge) "교통량 급증" else "정체",
                        locationText = link.roadName,
                        lat = pt.first,
                        lng = pt.second,
                        isFullControl = false,
                        sourceName = "ITS 실측",
                        timeRange = currentHm(),
                        severity = "${link.speedKmh.roundToInt()}km/h",
                    )
                )
            }
            if (!isLateNight) {
                portalLinks.filter { it.distKm >= 1.0 && it.speedKmh <= 15.0 }.take(6).forEach { link ->
                    val pt = resolveDaeguPinpoint(link.roadName) ?: return@forEach
                    add(
                        LiveItsIncident(
                            title = "${link.roadName} (${"%.1f".format(link.distKm)}km · ${link.speedKmh.roundToInt()}km/h 정체)",
                            category = "정체",
                            locationText = link.roadName,
                            lat = pt.first,
                            lng = pt.second,
                            isFullControl = false,
                            sourceName = "대구교통센터",
                            timeRange = currentHm(),
                            severity = "${link.speedKmh.roundToInt()}km/h",
                        )
                    )
                }
            }
        }
        val allVerifiedEvents = (incidents + wfsCongestedPinpoints + verifiedDelayPinpoints)
            .distinctBy { "${it.locationText}_${it.category}" }

        val corridorIncidents = allVerifiedEvents.filter { inc ->
            if (inc.lat != null && inc.lng != null) {
                isNearSegment(inc.lat, inc.lng, originHub.lat, originHub.lng, destHub.lat, destHub.lng, 1.0)
            } else {
                hints.any { h -> inc.locationText.contains(h) || inc.title.contains(h) }
            }
        }

        val speedDelayMin = when {
            measuredAvgSpeed != null && measuredAvgSpeed <= 14.0 -> (realBaseMin * 0.55).roundToInt()
            measuredAvgSpeed != null && measuredAvgSpeed <= 18.0 -> (realBaseMin * 0.30).roundToInt()
            !isLateNight && measuredAvgSpeed != null && measuredAvgSpeed <= 24.0 -> (realBaseMin * 0.15).roundToInt()
            !isLateNight && portalMatched.size >= 3 -> min(5, portalMatched.size)
            else -> 0
        }
        val hasFullControl = corridorIncidents.any { it.isFullControl }
        val hasMajorIncident = corridorIncidents.any {
            it.isFullControl || it.category.contains("사고") || it.severity.contains("심각")
        }
        val incDelay = when {
            hasFullControl -> 10
            hasMajorIncident -> 4
            else -> 0
        }
        val estMin = max(6, realBaseMin + speedDelayMin + incDelay)
        val deltaMin = max(0, estMin - realBaseMin)
        val isTrueSurge = !isLateNight && itsMatched.count { it.speedKmh <= 16.0 } >= 6
        val grade = DepartureCalculator.classifyGrade(deltaMin, hasFullControl)
        val primaryInc = corridorIncidents.firstOrNull()

        val preset = DaeguRoutePresets.findByArea(profile.displayArea)
        val wpsA = osrmRes?.waypoints ?: listOf(
            WaypointLatLng(originHub.lat, originHub.lng),
            WaypointLatLng((originHub.lat + destHub.lat) / 2.0, (originHub.lng + destHub.lng) / 2.0),
            WaypointLatLng(destHub.lat, destHub.lng),
        )
        val wpsB = preset.routeBWaypoints
        val leaveAt = if (profile.watchMode == "IMMEDIATE") "지금 출발"
        else DepartureCalculator.computeRecommendedDeparture(profile.targetArrivalTime, estMin, profile.bufferMin)

        val slowRoad = itsMatched.minByOrNull { it.speedKmh }?.roadName
            ?: portalMatched.minByOrNull { it.speedKmh }?.roadName
            ?: destHub.roadHints.firstOrNull()
            ?: destHub.label
        val summary = when {
            !apiOk -> "${destHub.label} 기본 경로 안내 중 (공공데이터 응답 대기 · 예상 ${estMin}분)"
            primaryInc != null -> {
                val meta = buildString {
                    append("[${primaryInc.sourceName}")
                    if (primaryInc.timeRange.isNotBlank()) append(" ${primaryInc.timeRange}")
                    append("] ")
                }
                val sev = if (primaryInc.severity.isNotBlank()) " (${primaryInc.severity})" else ""
                "$meta${primaryInc.title}$sev · 예상 ${estMin}분"
            }
            isTrueSurge -> "[ITS 실측] $slowRoad 평균 ${measuredAvgSpeed?.roundToInt() ?: 15}km/h 교통량 급증 (+${deltaMin}분 · 예상 ${estMin}분)"
            deltaMin >= 5 -> "[실측 지체] $slowRoad 구간 +${deltaMin}분 지연 (예상 ${estMin}분)"
            else -> "${originHub.label} → ${destHub.label} 소통 원활 (실측 정상 · 예상 ${estMin}분)"
        }

        val snap = RouteDashboardSnapshot(
            profileId = profile.profileId,
            grade = grade,
            deltaMin = deltaMin,
            routeAEstimatedMin = estMin,
            routeBEstimatedMin = max(6, estMin - 1),
            recommendedRouteType = if (hasFullControl) "ALT_B" else "PRIMARY_A",
            recommendedLeaveAt = leaveAt,
            summaryOneLine = summary,
            apiStatus = if (apiOk) "OK" else "DEGRADED",
            freshnessMin = 0,
            updatedAtLabel = currentHm(),
            incidentTitle = primaryInc?.title,
            incidentLocation = primaryInc?.locationText,
            incidentLat = primaryInc?.lat,
            incidentLng = primaryInc?.lng,
            watchMode = profile.watchMode,
            activeNavigation = profile.activeNavigation,
            displayArea = profile.displayArea,
        )
        persistAndNotify(context, profile, snap, primaryInc, isTrueSurge, fireAlertIfNeeded)
        val orderedIncidents = (corridorIncidents + allVerifiedEvents.filterNot { corridorIncidents.contains(it) }).take(20)
        return ActiveNavigationSession(
            profileId = profile.profileId,
            destinationLabel = destHub.label,
            destinationLat = destHub.lat,
            destinationLng = destHub.lng,
            routeAWaypoints = wpsA,
            routeBWaypoints = wpsB,
            estimatedMin = estMin,
            dashboard = snap,
            incidents = orderedIncidents,
        )
    }

    private suspend fun persistAndNotify(
        context: Context,
        profile: CommuteProfile,
        snap: RouteDashboardSnapshot,
        primaryInc: LiveItsIncident?,
        isTrueSurge: Boolean,
        fireAlertIfNeeded: Boolean,
    ) {
        val prefs = TrafficPreferencesStore(context)
        prefs.saveSnapshot(snap)
        if (!fireAlertIfNeeded) return

        val quietBlock = profile.quietModeEnabled && snap.grade != TrafficGrade.DANGER
        val policy = prefs.notificationPolicyFlow.first()
        val nowHm = currentHm()
        val detectedKind = when {
            primaryInc != null -> NotificationPolicyEvaluator.classifyEventKind(primaryInc.category, primaryInc.title)
            isTrueSurge -> AlertEventKind.TRAFFIC_SURGE
            else -> AlertEventKind.CONGESTION
        }
        val policyAllows = NotificationPolicyEvaluator.shouldAllow(policy, detectedKind, nowHm)
        // 확인된 경로상 도로 정체/교통량 급증/공사/사고 이벤트가 있고 알림 정책이 허용하면 즉시 알림 발송
        val hasNotableEvent = primaryInc != null || snap.deltaMin >= 5 || snap.grade != TrafficGrade.NORMAL
        val notifyGrade = if (primaryInc != null && snap.grade == TrafficGrade.NORMAL) TrafficGrade.CAUTION else snap.grade
        if (!quietBlock && policyAllows && hasNotableEvent && prefs.shouldTriggerAlert(notifyGrade, 15)) {
            val alertTypeTag = when (detectedKind) {
                AlertEventKind.EVENT -> "EVENT"
                AlertEventKind.CONSTRUCTION -> "CONSTRUCTION"
                AlertEventKind.ANOMALY -> "ANOMALY"
                AlertEventKind.TRAFFIC_SURGE -> "TRAFFIC_SURGE"
                AlertEventKind.CONGESTION -> if (snap.deltaMin >= 10) "CONGESTION" else "DELAY"
            }
            val alertEntity = CachedAlertEntity(
                alertKey = "${snap.profileId}_${alertTypeTag}_${System.currentTimeMillis() / 900000}",
                profileId = snap.profileId,
                alertType = alertTypeTag,
                grade = notifyGrade.name,
                deltaMin = snap.deltaMin,
                recommendedRouteType = snap.recommendedRouteType,
                recommendedLeaveAt = snap.recommendedLeaveAt,
                messageOneLine = snap.summaryOneLine,
                incidentTitle = primaryInc?.title,
                incidentLocation = primaryInc?.locationText,
                incidentLat = primaryInc?.lat,
                incidentLng = primaryInc?.lng,
                evaluatedAt = currentIso(),
            )
            TrafficDatabase.get(context).alertDao().upsert(alertEntity)
            prefs.recordAlertSent(notifyGrade)
            // 허위 반복 알림 차단: 경로 스냅샷 갱신 시 상태바 자동 푸시 중단 (단일 LiveRoadControlEngine만 발송)
        }
    }

    private fun fetchDaeguPortalLive(): Triple<List<LiveItsLink>, List<LiveItsIncident>, Boolean> {
        val links = mutableListOf<LiveItsLink>()
        val incidents = mutableListOf<LiveItsIncident>()
        var ok = false

        runCatching {
            val json = httpPostPortalJson("https://car.daegu.go.kr/ajax/getDelayTrafficInfo/")
            val arr = json.optJSONArray("result") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val it = arr.optJSONObject(i) ?: continue
                val road = it.optString("sectionNm", "")
                val distKm = it.optDouble("dist", 0.5)
                val pasngMin = max(0.3, it.optDouble("linkPasngHr", 2.0))
                val spd = ((distKm / pasngMin) * 60.0).coerceIn(5.0, 70.0)
                if (road.isNotBlank()) links.add(LiveItsLink(road, spd, pasngMin * 60.0, distKm))
            }
            if (arr.length() > 0) ok = true
        }

        runCatching {
            val json = httpPostPortalJson("https://car.daegu.go.kr/map/ajax/getOutbreakList/")
            val arr = json.optJSONArray("result") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val it = arr.optJSONObject(i) ?: continue
                val endYn = it.optString("endYn", "ING")
                if (endYn.isNotBlank() && !endYn.equals("ING", ignoreCase = true)) continue
                val title = it.optString("incidenttitle", "").ifBlank { it.optString("incidentinfo", "돌발") }
                val cat = it.optString("incidentcodeInfoKo", "돌발")
                val loc = it.optString("location", "").ifBlank { title.take(24) }
                val lng = it.optDouble("coordx", Double.NaN).takeIf { !it.isNaN() }
                val lat = it.optDouble("coordy", Double.NaN).takeIf { !it.isNaN() }
                val startHm = it.optString("startdateFull", "").takeLast(8).take(5)
                val endHm = it.optString("enddateFull", "").takeLast(8).take(5)
                val range = if (startHm.length == 5 && endHm.length == 5) "$startHm~$endHm" else startHm
                val severity = it.optString("troublegradeInfo", "")
                val full = title.contains("전면통제") || title.contains("전면 통제") ||
                    title.contains("양방향 통제") || title.contains("전차로 통제")
                val startEpoch = parseDaeguDateTimeMs(it.optString("startdateFull", ""))
                val endEpoch = parseDaeguDateTimeMs(it.optString("enddateFull", ""))
                val uptEpoch = parseDaeguDateTimeMs(it.optString("uptDate", it.optString("regDate", "")))
                val nowMs = System.currentTimeMillis()
                val verified = TrafficDataVerifier.verifyIncident(
                    candidate = RawIncidentCandidate(
                        title = title,
                        category = cat,
                        locationText = loc,
                        sourceName = "대구교통센터",
                        lat = lat,
                        lng = lng,
                        isFullControlRaw = full,
                        startEpochMs = startEpoch,
                        endEpochMs = endEpoch,
                        updatedEpochMs = uptEpoch,
                    ),
                    nearbyDirectedLinks = emptyList(),
                    nowMs = nowMs,
                )
                if (verified.tier == VerificationTier.REJECTED) continue
                incidents.add(
                    LiveItsIncident(
                        title = title,
                        category = cat,
                        locationText = loc,
                        lat = lat,
                        lng = lng,
                        isFullControl = verified.isTrueFullControl,
                        sourceName = "대구교통센터",
                        timeRange = range,
                        severity = if (verified.tier == VerificationTier.VERIFIED_ALERT) "검증 ${verified.confidencePct}%" else "실시간",
                        observedAtEpochMs = nowMs,
                        isVerifiedRealtime = true,
                    )
                )
            }
            ok = true
        }

        // 대구교통센터 실시간 레이더·CCTV 자동 감지 돌발 (정지차량·사고·보행자 등 실측 좌표+시각 포함)
        runCatching {
            val json = httpPostPortalJson("https://car.daegu.go.kr/map/ajax/getCenterOutbrk/")
            val arr = json.optJSONArray("result") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val it = arr.optJSONObject(i) ?: continue
                val evNm = it.optString("eventNm", "돌발").ifBlank { "돌발" }
                val facNm = it.optString("facNm", "")
                val addr = it.optString("address", "").ifBlank { facNm.ifBlank { "대구 구간" } }
                val lng = it.optDouble("coordX", Double.NaN).takeIf { !it.isNaN() }
                val lat = it.optDouble("coordY", Double.NaN).takeIf { !it.isNaN() }
                val uptRaw = it.optString("uptDate", "")
                val uptHm = uptRaw.takeLast(8).take(5)
                val uptEpoch = parseDaeguDateTimeMs(uptRaw)
                val full = evNm.contains("통제") || evNm.contains("사고")
                val nowMs = System.currentTimeMillis()
                val verified = TrafficDataVerifier.verifyIncident(
                    candidate = RawIncidentCandidate(
                        title = "[$evNm] $addr",
                        category = evNm,
                        locationText = addr,
                        sourceName = "대구레이더",
                        lat = lat,
                        lng = lng,
                        isFullControlRaw = full,
                        updatedEpochMs = uptEpoch,
                    ),
                    nearbyDirectedLinks = emptyList(),
                    nowMs = nowMs,
                )
                // 보행자침입·자전거길·시각 미확인·10분 초과 만료 레이더 이벤트 원천 폐기
                if (verified.tier == VerificationTier.REJECTED) continue
                incidents.add(
                    LiveItsIncident(
                        title = "[$evNm] $addr${if (facNm.isNotBlank()) " ($facNm)" else ""}",
                        category = evNm,
                        locationText = addr,
                        lat = lat,
                        lng = lng,
                        isFullControl = false,
                        sourceName = "대구레이더",
                        timeRange = uptHm,
                        severity = "실시간",
                        observedAtEpochMs = uptEpoch ?: nowMs,
                        isVerifiedRealtime = true,
                    )
                )
            }
            if (arr.length() > 0) ok = true
        }

        return Triple(links, incidents, ok)
    }

    /**
     * 지도 위 빨강/노랑/초록 도로와 100% 동일한 원본 GeoServer WFS(atms3:moct_link)에서
     * 현재 정체/서행(link_info_cd='03' 또는 '02') 링크를 수집하고,
     * 3중 진위 필터(도로규격 + 동일 도로 2링크 이상 중앙값 + 2주기 지속성)를 통과한 구간만 반환한다.
     */
    private fun fetchDaeguWfsCongestedLinks(
        officialIncidentRoads: Set<String> = emptySet(),
    ): List<LiveItsIncident> {
        return runCatching {
            val url = "https://car.daegu.go.kr:8443/geoserver/atms3/ows" +
                "?service=WFS&version=1.0.0&request=GetFeature&typeName=atms3:moct_link" +
                "&maxFeatures=240&srsName=EPSG:4326&outputFormat=application/json" +
                "&cql_filter=(link_info_cd%3D'03'%20OR%20link_info_cd%3D'02')%20AND%20link_speed%3E0"
            val json = httpGetJson(url)
            val feats = json.optJSONArray("features") ?: return emptyList()
            val rawLinks = mutableListOf<RawWfsRoadLink>()
            for (i in 0 until feats.length()) {
                val f = feats.optJSONObject(i) ?: continue
                val props = f.optJSONObject("properties") ?: continue
                val road = props.optString("road_name", "").ifBlank { props.optString("link_nm", "") }.trim()
                if (road.isBlank()) continue
                val spd = props.optDouble("link_speed", 0.0)
                if (spd <= 0.0) continue
                val obsRaw = props.optString("create_date", "")
                    .ifBlank { props.optString("created_date", "") }
                    .ifBlank { props.optString("upt_date", "") }
                if (obsRaw.isNotBlank()) {
                    val obsMs = parseDaeguDateTimeMs(obsRaw)
                    if (!TrafficDataVerifier.isRealtimeTrafficRecord(obsMs, System.currentTimeMillis())) continue
                }
                val linkId = props.optString("link_id", "lnk_$i")
                val roadRank = props.optString("road_rank", "").trim()
                val lanes = props.optInt("lanes", 0)
                val maxSpd = props.optDouble("max_spd", 0.0)
                val lengthM = props.optDouble("shape_stle", 0.0)
                val coords = f.optJSONObject("geometry")
                    ?.optJSONArray("coordinates")
                    ?.optJSONArray(0)
                    ?.optJSONArray(0) ?: continue
                val lng = coords.optDouble(0, Double.NaN)
                val lat = coords.optDouble(1, Double.NaN)
                if (lat.isNaN() || lng.isNaN()) continue
                rawLinks.add(
                    RawWfsRoadLink(
                        linkId = linkId,
                        roadName = road,
                        roadRank = roadRank,
                        lanes = lanes,
                        maxSpeedKmh = maxSpd,
                        speedKmh = spd,
                        lat = lat,
                        lng = lng,
                        lengthM = lengthM,
                    )
                )
            }
            val nowMs = System.currentTimeMillis()
            val learnedProfiles = appContextRef?.let { ctx ->
                RoadFlowLearningStore.snapshotProfilesForCurrentHour(ctx, rawLinks.map { it.roadName }.distinct())
            }.orEmpty()
            val filterResult = synchronized(wfsLock) {
                val res = CongestionTruthFilter.filter(
                    rawLinks = rawLinks,
                    previousHistory = wfsCycleHistory,
                    nowMs = nowMs,
                    officialIncidentRoads = officialIncidentRoads,
                    learnedProfilesByRoad = learnedProfiles,
                )
                wfsCycleHistory = res.updatedHistory
                lastVerifiedWfsRoads = res.verifiedRoads
                lastWfsFetchedAtMs = nowMs
                res
            }
            _telemetryFlow.value = _telemetryFlow.value.copy(
                rawWfsLinkCount = filterResult.rawLinkCount,
                verifiedWfsRoadCount = filterResult.verifiedRoads.size,
            )
            val nowHm = currentHm()
            filterResult.verifiedRoads.map { road ->
                val assess = road.assessment
                val spdInt = road.medianSpeedKmh.roundToInt()
                val catLabel = if (road.isForecastSurge) "정체예상·급증" else assess.level.labelKo
                val titleStr = if (road.isForecastSurge) {
                    "${road.roadName} · 정체예상(교통량급증 -${road.speedDropPct}% · ${spdInt}km/h · ${road.congestedLinkCount}구간 검증)"
                } else {
                    "${road.roadName} · ${assess.level.labelKo} (${assess.roadClass.labelKo} ${spdInt}km/h · ${road.congestedLinkCount}구간 검증)"
                }
                LiveItsIncident(
                    title = titleStr,
                    category = catLabel,
                    locationText = road.roadName,
                    lat = road.lat,
                    lng = road.lng,
                    isFullControl = assess.level == CongestionLevel.EXTREME,
                    sourceName = if (road.isForecastSurge) "대구실측(급증검증)" else "대구실측(검증)",
                    timeRange = nowHm,
                    severity = if (road.isForecastSurge) "-${road.speedDropPct}%·${spdInt}km/h" else "${spdInt}km/h",
                    speedKmh = road.medianSpeedKmh,
                    roadClass = assess.roadClass.labelKo,
                    congestionLevel = assess.level.name,
                    standstillScore = assess.standstillScore,
                    observedAtEpochMs = nowMs,
                    isVerifiedRealtime = true,
                )
            }
        }.getOrDefault(emptyList())
    }

    private suspend fun evaluateForwardExpresswayWarning(
        context: Context,
        prefs: TrafficPreferencesStore,
        userLat: Double,
        userLng: Double,
        userSpeedKmh: Int?,
        userBearingDeg: Float?,
        incidents: List<LiveItsIncident>,
        fireAlertIfNeeded: Boolean,
    ) {
        val speedKmh = userSpeedKmh?.toDouble() ?: 0.0
        val bearing = userBearingDeg?.toDouble()?.takeIf { speedKmh >= 15.0 }
        val verifiedRoads = lastVerifiedWfsRoads
        val nowMs = System.currentTimeMillis()
        val cal = Calendar.getInstance()
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        val isWeekday = dow != Calendar.SATURDAY && dow != Calendar.SUNDAY
        val hourOfDay = cal.get(Calendar.HOUR_OF_DAY)

        // 고속화도로 요일×시간대 온디바이스 기준선 조회 및 EMA 누적
        val baselines = mutableMapOf<String, Double>()
        for (road in verifiedRoads) {
            if (!road.isExpresswayOrHighway) continue
            val key = "road_${road.roadName}"
            prefs.getPlaceHourBaseline(key, isWeekday, hourOfDay)?.let { baselines[road.roadName] = it }
            runCatching { prefs.updatePlaceHourBaseline(key, isWeekday, hourOfDay, road.medianSpeedKmh) }
        }

        val forwardIncidents = incidents.mapNotNull { inc ->
            val la = inc.lat ?: return@mapNotNull null
            val ln = inc.lng ?: return@mapNotNull null
            ForwardIncidentSignal(
                title = inc.title,
                roadName = inc.locationText,
                lat = la,
                lng = ln,
                isOfficialOrRadar = inc.sourceName.contains("교통센터") || inc.sourceName.contains("레이더") || inc.sourceName.contains("ITS"),
            )
        }

        val warning = ForwardExpresswayDetector.evaluate(
            telemetry = DrivingTelemetry(
                lat = userLat,
                lng = userLng,
                speedKmh = speedKmh,
                bearingDeg = bearing,
            ),
            verifiedRoads = verifiedRoads,
            incidents = forwardIncidents,
            historicalBaselineByRoad = baselines,
        )
        _forwardWarningFlow.value = warning

        if (warning != null && fireAlertIfNeeded) {
            val policy = prefs.notificationPolicyFlow.first()
            val quiet = prefs.quietModeFlow.first()
            val allowed = !quiet && NotificationPolicyEvaluator.shouldAllow(policy, AlertEventKind.CONGESTION, currentHm())
            val lastFired = forwardCooldowns[warning.cooldownKey] ?: 0L
            val cooldownMs = warning.cooldownMin * 60_000L
            if (allowed && (nowMs - lastFired) >= cooldownMs) {
                forwardCooldowns[warning.cooldownKey] = nowMs
                // V2 단일 관제 원칙: 상태바 푸시 및 음성 발화는 TrafficMonitorService(LiveRoadControlEngine)만 전담한다.
            }
        }
    }

    /**
     * 전국 고속도로(ITS type=ex) + 대구 도심 고속화도로 전방 5·10·15km 코리더 EWI 조기 경보.
     * - [확정 돌발] vs [추정 정체] 분리, 데이터 지연(분) 고지, 쿨다운/근접승격 및 TTS 음성 안내 지원.
     */
    private suspend fun evaluateNationwideCorridorWarning(
        context: Context,
        prefs: TrafficPreferencesStore,
        userLat: Double,
        userLng: Double,
        userSpeedKmh: Int?,
        userBearingDeg: Float?,
        itsApiKey: String,
        localIncidents: List<LiveItsIncident>,
        fireAlertIfNeeded: Boolean,
    ) {
        val speedKmh = userSpeedKmh?.toDouble() ?: 0.0
        val bearing = userBearingDeg?.toDouble()?.takeIf { speedKmh >= 15.0 }
        if (bearing == null) {
            _corridorAlertFlow.value = null
            return
        }

        val nowMs = System.currentTimeMillis()
        // ITS 키가 있으면 현재 GPS 주변 ±0.18°(~20km) 전국 고속도로(type=ex) 돌발·소통을 60초 캐시로 조회
        val (exRoads, exIncidents) = if (itsApiKey.isNotBlank()) {
            fetchNationwideExpresswayItsCached(itsApiKey, userLat, userLng, nowMs)
        } else {
            emptyList<VerifiedCongestedRoad>() to emptyList()
        }

        val localSignals = localIncidents.mapNotNull { inc ->
            val la = inc.lat ?: return@mapNotNull null
            val ln = inc.lng ?: return@mapNotNull null
            val official = inc.sourceName.contains("교통센터") || inc.sourceName.contains("레이더") || inc.sourceName.contains("ITS")
            if (!official) return@mapNotNull null
            ForwardIncidentSignal(
                title = inc.title,
                roadName = inc.locationText,
                lat = la,
                lng = ln,
                isOfficialOrRadar = true,
            )
        }

        val allVerified = (exRoads + lastVerifiedWfsRoads).distinctBy { "${it.roadName}_${it.lat}_${it.lng}" }
        val allConfirmedIncidents = (exIncidents + localSignals).distinctBy { "${it.roadName}_${it.title}" }
        val latestFetchMs = max(cachedNationwideAtMs, lastWfsFetchedAtMs)
        // 공공데이터 표준 5분 집계 지연을 보수적으로 반영(기본 최소 3~5분)
        val rawAgeMin = if (latestFetchMs > 0L) ((nowMs - latestFetchMs) / 60_000L).toInt().coerceAtLeast(0) else 5
        val disclosedAgeMin = max(3, rawAgeMin + 3)
        val sourceLabel = if (itsApiKey.isNotBlank()) "국토부 ITS" else "대구 ATMS"

        val alert = CorridorEarlyWarningEngine.evaluate(
            telemetry = DrivingTelemetry(userLat, userLng, speedKmh, bearing),
            verifiedRoads = allVerified,
            confirmedIncidents = allConfirmedIncidents,
            dataAgeMin = disclosedAgeMin,
            sourceLabel = sourceLabel,
        )
        _corridorAlertFlow.value = alert

        if (alert != null && fireAlertIfNeeded) {
            val policy = prefs.notificationPolicyFlow.first()
            val quiet = prefs.quietModeFlow.first()
            val allowed = !quiet && NotificationPolicyEvaluator.shouldAllow(policy, AlertEventKind.CONGESTION, currentHm())
            val prev = corridorCooldowns[alert.cooldownKey]
            val canFire = CorridorEarlyWarningEngine.shouldNotifyWithEscalation(
                lastNotifiedMs = prev?.first,
                lastEscalationRank = prev?.second,
                alert = alert,
                nowMs = nowMs,
            )
            if (allowed && canFire) {
                corridorCooldowns[alert.cooldownKey] = nowMs to alert.escalationRank
                // V2 단일 관제 원칙: 중복 알림 방지를 위해 인앱 배너 상태만 갱신한다.
            }
        }
    }

    /**
     * V2 실시간 위치 중심 대구 ATMS GeoServer WFS BBOX 방향성 링크 조회.
     * 내 현재 GPS 주변 ±0.035°(약 3.5km)의 모든 도로 링크(원활·서행·정체 전체)를
     * f_node -> t_node 연결 및 시작→끝 방향 벡터(linkBearingDeg)와 함께 반환한다.
     */
    fun fetchLiveLocalDirectedLinks(
        userLat: Double,
        userLng: Double,
        deltaDeg: Double = 0.035,
        maxFeatures: Int = 300,
    ): List<DirectedRoadLink> {
        return fetchDirectedLinksInBbox(
            minLng = userLng - deltaDeg,
            minLat = userLat - deltaDeg,
            maxLng = userLng + deltaDeg,
            maxLat = userLat + deltaDeg,
            maxFeatures = maxFeatures,
        )
    }

    private fun fetchDirectedLinksInBbox(
        minLng: Double,
        minLat: Double,
        maxLng: Double,
        maxLat: Double,
        maxFeatures: Int = 350,
    ): List<DirectedRoadLink> {
        return runCatching {
            val sMinLng = String.format(Locale.US, "%.5f", minLng)
            val sMaxLng = String.format(Locale.US, "%.5f", maxLng)
            val sMinLat = String.format(Locale.US, "%.5f", minLat)
            val sMaxLat = String.format(Locale.US, "%.5f", maxLat)
            val url = "https://car.daegu.go.kr:8443/geoserver/atms3/ows" +
                "?service=WFS&version=1.0.0&request=GetFeature&typeName=atms3:moct_link" +
                "&maxFeatures=$maxFeatures&srsName=EPSG:4326&outputFormat=application/json" +
                "&bbox=$sMinLng,$sMinLat,$sMaxLng,$sMaxLat,EPSG:4326"
            val json = httpGetJson(url)
            val feats = json.optJSONArray("features") ?: return emptyList()
            val out = ArrayList<DirectedRoadLink>(feats.length())
            for (i in 0 until feats.length()) {
                val f = feats.optJSONObject(i) ?: continue
                val props = f.optJSONObject("properties") ?: continue
                val spd = props.optDouble("link_speed", 0.0)
                if (spd <= 0.0) continue
                val obsRaw = props.optString("create_date", "")
                    .ifBlank { props.optString("created_date", "") }
                    .ifBlank { props.optString("upt_date", "") }
                if (obsRaw.isNotBlank()) {
                    val obsMs = parseDaeguDateTimeMs(obsRaw)
                    if (!TrafficDataVerifier.isRealtimeTrafficRecord(obsMs, System.currentTimeMillis())) continue
                }
                val linkId = props.optString("link_id", "").trim()
                val fNode = props.optString("f_node", "").trim()
                val tNode = props.optString("t_node", "").trim()
                val road = props.optString("road_name", "").ifBlank { props.optString("link_nm", "") }.trim()
                if (linkId.isBlank() || road.isBlank()) continue
                val roadRank = props.optString("road_rank", "").trim()
                val lanes = props.optInt("lanes", 0)
                val maxSpd = props.optDouble("max_spd", 0.0)
                val infoCd = props.optString("link_info_cd", "01").trim()
                val lengthM = props.optDouble("shape_stle", 120.0).coerceAtLeast(20.0)

                val line = f.optJSONObject("geometry")
                    ?.optJSONArray("coordinates")
                    ?.optJSONArray(0) ?: continue
                if (line.length() < 2) continue
                val firstPt = line.optJSONArray(0) ?: continue
                val lastPt = line.optJSONArray(line.length() - 1) ?: continue
                val midPt = line.optJSONArray(line.length() / 2) ?: firstPt
                val sLng = firstPt.optDouble(0, Double.NaN)
                val sLat = firstPt.optDouble(1, Double.NaN)
                val eLng = lastPt.optDouble(0, Double.NaN)
                val eLat = lastPt.optDouble(1, Double.NaN)
                val mLng = midPt.optDouble(0, Double.NaN)
                val mLat = midPt.optDouble(1, Double.NaN)
                if (sLat.isNaN() || sLng.isNaN() || eLat.isNaN() || eLng.isNaN()) continue
                val bearing = ForwardExpresswayDetector.bearingDeg(sLat, sLng, eLat, eLng)
                out.add(
                    DirectedRoadLink(
                        linkId = linkId,
                        fNode = fNode,
                        tNode = tNode,
                        roadName = road,
                        roadRank = roadRank,
                        lanes = lanes,
                        maxSpeedKmh = maxSpd,
                        speedKmh = spd,
                        linkInfoCd = infoCd,
                        startLat = sLat,
                        startLng = sLng,
                        endLat = eLat,
                        endLng = eLng,
                        midLat = if (mLat.isNaN()) (sLat + eLat) / 2.0 else mLat,
                        midLng = if (mLng.isNaN()) (sLng + eLng) / 2.0 else mLng,
                        linkBearingDeg = bearing,
                        lengthM = lengthM,
                    )
                )
            }
            out
        }.getOrDefault(emptyList())
    }

    /**
     * 출퇴근 A/B 실측 비교를 갱신한다.
     * 5일 왕복 학습 노선이 출퇴근 시간대에 있으면 그 출발·도착으로,
     * 없으면 사용자가 지정한 경로 또는 ★ 위치 2곳의 OSRM 대안 경로로,
     * 그것도 없으면 범어동⇄북구 프리셋으로 공간평균속도·P85를 계산한다.
     */
    suspend fun refreshCommuteRouteDecision(
        context: Context,
        forcePresetId: String? = null,
    ): CommuteRouteDecision = withContext(Dispatchers.IO) {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val prefsStore = TrafficPreferencesStore(context)
        val profile = runCatching { prefsStore.getSavedProfile() }.getOrNull()
        val places = runCatching { prefsStore.frequentPlacesFlow.first() }.getOrDefault(emptyList())
        val learned = runCatching {
            TrafficDatabase.get(context).routeDao().getAllProfiles().map { entity ->
                LearnedCommuteRoute(
                    routeId = entity.routeId,
                    displayName = entity.displayName,
                    roadName = entity.roadName,
                    entryLat = entity.entryLat,
                    entryLng = entity.entryLng,
                    endLat = entity.endLat,
                    endLng = entity.endLng,
                    distinctDays = entity.distinctDays,
                    hasRoundTrip = entity.hasRoundTrip,
                    status = entity.status,
                    timeBucket30m = entity.timeBucket30m,
                    visitCount = entity.visitCount,
                )
            }
        }.getOrDefault(emptyList())
        val explicit = explicitOdFromProfile(profile)
        val morningArrival = profile?.targetArrivalTime
            ?.takeIf { DepartureCalculator.parseHmToMinutes(it) in 5 * 60..14 * 60 }
            ?: "08:15"
        val eveningArrival = profile?.targetArrivalTime
            ?.takeIf {
                val mins = DepartureCalculator.parseHmToMinutes(it)
                mins >= 15 * 60 || mins < 6 * 60
            }
            ?: "18:45"
        val baseline = profile?.baselineDurationMin?.takeIf { it in 8..180 } ?: 30
        val forced = forcePresetId?.let { id -> DaeguRoutePresets.presets.firstOrNull { it.id == id } }
        val resolvedOd = if (forced == null) {
            CommuteOdResolver.resolve(
                hour = hour,
                learned = learned,
                starred = places.map { StarPlace(it.id, it.name, it.lat, it.lng, it.pinnedByUser) },
                explicitOrigin = explicit?.first,
                explicitDest = explicit?.second,
                baselineMin = baseline,
                morningArrival = morningArrival,
                eveningArrival = eveningArrival,
            )
        } else {
            null
        }
        val built = if (forced != null) {
            BuiltCommuteCorridor(
                preset = forced,
                primaryLabel = "A 신천대로",
                detourLabel = "B 동대구·아양",
                routeSource = "PRESET",
                diverged = true,
                destLabel = forced.label,
            )
        } else if (resolvedOd != null) {
            buildCorridorFromOd(resolvedOd, profile)
        } else {
            val defaultId = if (hour < 14) "beomeo_to_buk_am" else "buk_to_beomeo_pm"
            val preset = DaeguRoutePresets.presets.firstOrNull { it.id == defaultId } ?: DaeguRoutePresets.presets.first()
            BuiltCommuteCorridor(
                preset = preset,
                primaryLabel = "A 신천대로",
                detourLabel = "B 동대구·아양",
                routeSource = "PRESET",
                diverged = true,
                destLabel = preset.label,
            )
        }
        val preset = built.preset

        val allWps = preset.routeAWaypoints + preset.routeBWaypoints
        val minLat = (allWps.minOfOrNull { it.lat } ?: 35.855) - 0.012
        val maxLat = (allWps.maxOfOrNull { it.lat } ?: 35.910) + 0.012
        val minLng = (allWps.minOfOrNull { it.lng } ?: 128.580) - 0.012
        val maxLng = (allWps.maxOfOrNull { it.lng } ?: 128.635) + 0.012

        val corridorLinks = fetchDirectedLinksInBbox(minLng, minLat, maxLng, maxLat, maxFeatures = 500)
        val sp = context.applicationContext.getSharedPreferences("commute_reliability_hist", Context.MODE_PRIVATE)
        val histKey = "hist_${preset.id}"
        val lastRecordKey = "last_ts_${preset.id}"
        val rawHist = sp.getString(histKey, "").orEmpty()
        val histList = rawHist.split(",").mapNotNull { it.trim().toIntOrNull() }.toMutableList()

        val decision = CommuteCorridorEngine.evaluateCommuteDecision(
            preset = preset,
            primaryRouteLabel = built.primaryLabel,
            detourRouteLabel = built.detourLabel,
            allLinks = corridorLinks,
            historyMinutes = histList,
            routeSource = built.routeSource,
            divergedDetour = built.diverged,
        )

        // 실측 성공 시 10분 간격으로 P50/P85 이력 자동 누적 (최대 최근 30회 보관)
        val nowMs = System.currentTimeMillis()
        val lastRecMs = sp.getLong(lastRecordKey, 0L)
        if (decision.primaryA.isLiveMeasured && (nowMs - lastRecMs) >= 10L * 60_000L) {
            histList.add(decision.primaryA.estimatedMinutes)
            while (histList.size > 30) histList.removeAt(0)
            sp.edit()
                .putString(histKey, histList.joinToString(","))
                .putLong(lastRecordKey, nowMs)
                .apply()
        }

        _commuteDecisionFlow.value = decision
        val destPoint = preset.routeAWaypoints.lastOrNull()
        CommuteWidgetStore.save(
            context,
            CommuteWidgetCard(
                abLine = CommuteAbFormatter.comparisonLine(
                    decision.primaryA.estimatedMinutes,
                    decision.detourB.estimatedMinutes,
                    decision.divergedDetour,
                ),
                p85LeaveHm = decision.recommendedLeaveAtHm,
                destLabel = built.destLabel,
                destLat = destPoint?.lat,
                destLng = destPoint?.lng,
                updatedLabel = currentHm(),
                routeSource = decision.routeSource,
            ),
        )
        runCatching { TrafficGlanceWidget().updateAll(context) }
        decision
    }

    private data class BuiltCommuteCorridor(
        val preset: DaeguCommutePreset,
        val primaryLabel: String,
        val detourLabel: String,
        val routeSource: String,
        val diverged: Boolean,
        val destLabel: String,
    )

    private fun explicitOdFromProfile(profile: CommuteProfile?): Pair<NamedPoint, NamedPoint>? {
        val area = profile?.displayArea?.trim().orEmpty()
        if (area.isBlank()) return null
        val parts = area.split(Regex("→|->|=>")).map { it.trim() }.filter { it.isNotBlank() }
        if (parts.size < 2) return null
        val origin = resolveKnownPlace(parts[0].substringAfter("|").trim()) ?: return null
        val dest = resolveKnownPlace(parts[1]) ?: return null
        return origin to dest
    }

    private fun resolveKnownPlace(text: String): NamedPoint? {
        val clean = text.trim()
        if (clean.isBlank()) return null
        resolveDaeguPinpoint(clean)?.let { (lat, lng) ->
            return NamedPoint(clean, lat, lng)
        }
        val lower = clean.lowercase()
        val hub = hubs.firstOrNull { candidate -> candidate.keywords.any { lower.contains(it.lowercase()) } } ?: return null
        return NamedPoint(hub.label, hub.lat, hub.lng)
    }

    private fun buildCorridorFromOd(od: CommuteOd, profile: CommuteProfile?): BuiltCommuteCorridor {
        val options = queryOsrmAlternatives(od.originLat, od.originLng, od.destLat, od.destLng)
        val extracted = CommuteAbPolylineExtractor.extract(options)
        val routeA = extracted?.routeA ?: listOf(
            WaypointLatLng(od.originLat, od.originLng),
            WaypointLatLng(od.destLat, od.destLng),
        )
        val diverged = extracted?.diverged == true
        val routeB = if (diverged) extracted!!.routeB else routeA
        val preset = DaeguCommutePreset(
            id = od.id,
            label = od.titleKo,
            baselineMin = od.baselineMin,
            departureTime = profile?.departureTime?.takeIf { it.contains(":") }
                ?: if (DepartureCalculator.parseHmToMinutes(od.targetArrivalHm) < 12 * 60) "07:40" else "18:10",
            targetArrivalTime = od.targetArrivalHm,
            routeAWaypoints = routeA,
            routeBWaypoints = routeB,
        )
        return BuiltCommuteCorridor(
            preset = preset,
            primaryLabel = "A경로",
            detourLabel = if (diverged) "B우회로" else "B분기없음",
            routeSource = od.source,
            diverged = diverged,
            destLabel = od.destLabel,
        )
    }

    private fun queryOsrmAlternatives(originLat: Double, originLng: Double, destLat: Double, destLng: Double): List<OsrmRouteOption> {
        return runCatching {
            val url = "https://router.project-osrm.org/route/v1/driving/" +
                "$originLng,$originLat;$destLng,$destLat?overview=full&geometries=geojson&alternatives=true"
            val json = httpGetJson(url)
            if (json.optString("code") != "Ok") return emptyList()
            val routes = json.optJSONArray("routes") ?: return emptyList()
            buildList {
                for (i in 0 until routes.length()) {
                    val routeObj = routes.optJSONObject(i) ?: continue
                    val coords = routeObj.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
                    val waypoints = downsampleOsrmCoords(coords)
                    if (waypoints.size < 2) continue
                    add(
                        OsrmRouteOption(
                            waypoints = waypoints,
                            durationSec = routeObj.optDouble("duration", 0.0),
                            distanceM = routeObj.optDouble("distance", 0.0),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun downsampleOsrmCoords(coords: JSONArray): List<WaypointLatLng> {
        if (coords.length() < 2) return emptyList()
        val step = max(1, coords.length() / 28)
        val list = mutableListOf<WaypointLatLng>()
        var idx = 0
        while (idx < coords.length()) {
            val pt = coords.optJSONArray(idx)
            if (pt != null && pt.length() >= 2) {
                list.add(WaypointLatLng(pt.getDouble(1), pt.getDouble(0)))
            }
            idx += step
        }
        val last = coords.optJSONArray(coords.length() - 1)
        if (last != null && last.length() >= 2) {
            val tail = WaypointLatLng(last.getDouble(1), last.getDouble(0))
            if (list.lastOrNull()?.lat != tail.lat || list.lastOrNull()?.lng != tail.lng) {
                list.add(tail)
            }
        }
        return list
    }

    private fun fetchNationwideExpresswayItsCached(
        itsKey: String,
        userLat: Double,
        userLng: Double,
        nowMs: Long,
    ): Pair<List<VerifiedCongestedRoad>, List<ForwardIncidentSignal>> {
        val gridLat = (userLat * 20.0).roundToInt() / 20.0
        val gridLng = (userLng * 20.0).roundToInt() / 20.0
        val cacheKey = "${itsKey.trim().hashCode()}_${gridLat}_$gridLng"
        if (cacheKey == cachedNationwideKey && (nowMs - cachedNationwideAtMs) < 60_000L) {
            return cachedNationwideRoads to cachedNationwideIncidents
        }

        val encodedKey = Uri.encode(itsKey.trim())
        val minX = String.format(Locale.US, "%.4f", userLng - 0.18)
        val maxX = String.format(Locale.US, "%.4f", userLng + 0.18)
        val minY = String.format(Locale.US, "%.4f", userLat - 0.18)
        val maxY = String.format(Locale.US, "%.4f", userLat + 0.18)
        val bbox = "minX=$minX&maxX=$maxX&minY=$minY&maxY=$maxY"

        val exIncidents = mutableListOf<ForwardIncidentSignal>()
        runCatching {
            val url = "https://openapi.its.go.kr:9443/eventInfo?apiKey=$encodedKey&type=ex&eventType=all&$bbox&getType=json"
            val items = extractItems(httpGetJson(url))
            for (i in 0 until items.length()) {
                val it = items.optJSONObject(i) ?: continue
                val lng = it.optString("coordX", "").toDoubleOrNull() ?: continue
                val lat = it.optString("coordY", "").toDoubleOrNull() ?: continue
                val evType = it.optString("eventType", "돌발")
                val msg = it.optString("message", it.optString("eventDetailMsg", "")).ifBlank { evType }
                val road = it.optString("roadName", "").ifBlank { "고속도로" }
                val startMs = parseDaeguDateTimeMs(it.optString("startDate", ""))
                val endMs = parseDaeguDateTimeMs(it.optString("endDate", ""))
                val verified = TrafficDataVerifier.verifyIncident(
                    candidate = RawIncidentCandidate(
                        title = msg,
                        category = evType,
                        locationText = road,
                        sourceName = "국토부 ITS",
                        lat = lat,
                        lng = lng,
                        isFullControlRaw = msg.contains("통제") || evType.contains("통제"),
                        startEpochMs = startMs,
                        endEpochMs = endMs,
                    ),
                    nearbyDirectedLinks = emptyList(),
                    nowMs = nowMs,
                )
                if (verified.tier == VerificationTier.REJECTED) continue
                exIncidents.add(ForwardIncidentSignal(msg, road, lat, lng, isOfficialOrRadar = true))
            }
        }

        val exRawLinks = mutableListOf<RawWfsRoadLink>()
        runCatching {
            val url = "https://openapi.its.go.kr:9443/trafficInfo?apiKey=$encodedKey&type=ex&$bbox&getType=json"
            val items = extractItems(httpGetJson(url))
            for (i in 0 until items.length()) {
                val it = items.optJSONObject(i) ?: continue
                val createdRaw = it.optString("createdDate", it.optString("createDate", ""))
                if (createdRaw.isNotBlank()) {
                    val createdMs = parseDaeguDateTimeMs(createdRaw)
                    if (!TrafficDataVerifier.isRealtimeTrafficRecord(createdMs, nowMs)) continue
                }
                val spd = it.optString("speed", it.optString("spd", "")).toDoubleOrNull() ?: continue
                if (spd <= 0.0 || spd >= 65.0) continue
                val road = it.optString("roadName", "").trim()
                if (road.isBlank()) continue
                val linkId = it.optString("linkId", "ex_$i")
                // ITS trafficInfo 는 좌표가 생략될 수 있으므로 있으면 사용, 없으면 주변 돌발 좌표로 보강
                val lng = it.optString("coordX", "").toDoubleOrNull()
                    ?: exIncidents.firstOrNull { inc -> inc.roadName.contains(road) }?.lng
                    ?: continue
                val lat = it.optString("coordY", "").toDoubleOrNull()
                    ?: exIncidents.firstOrNull { inc -> inc.roadName.contains(road) }?.lat
                    ?: continue
                exRawLinks.add(
                    RawWfsRoadLink(
                        linkId = linkId,
                        roadName = road,
                        roadRank = "101",
                        lanes = 4,
                        maxSpeedKmh = 100.0,
                        speedKmh = spd,
                        lat = lat,
                        lng = lng,
                    )
                )
            }
        }

        val verifiedEx = if (exRawLinks.isNotEmpty()) {
            synchronized(wfsLock) {
                val res = CongestionTruthFilter.filter(
                    rawLinks = exRawLinks,
                    previousHistory = wfsCycleHistory,
                    nowMs = nowMs,
                    officialIncidentRoads = exIncidents.map { it.roadName }.toSet(),
                )
                wfsCycleHistory = res.updatedHistory
                res.verifiedRoads
            }
        } else {
            emptyList()
        }

        cachedNationwideKey = cacheKey
        cachedNationwideAtMs = nowMs
        cachedNationwideRoads = verifiedEx
        cachedNationwideIncidents = exIncidents
        return verifiedEx to exIncidents
    }

    private data class OsrmRouteResult(
        val waypoints: List<WaypointLatLng>,
        val durationMin: Int,
        val distanceKm: Double,
    )

    private fun queryOsrmRoute(origin: DaeguHub, dest: DaeguHub): OsrmRouteResult? {
        return runCatching {
            val url = "https://router.project-osrm.org/route/v1/driving/${origin.lng},${origin.lat};${dest.lng},${dest.lat}?overview=full&geometries=geojson"
            val json = httpGetJson(url)
            if (json.optString("code") != "Ok") return null
            val routeObj = json.optJSONArray("routes")?.optJSONObject(0) ?: return null
            val durationSec = routeObj.optDouble("duration", 0.0)
            val distM = routeObj.optDouble("distance", 0.0)
            val coords = routeObj.optJSONObject("geometry")?.optJSONArray("coordinates") ?: return null
            if (coords.length() < 2) return null
            val step = max(1, coords.length() / 36)
            val list = mutableListOf<WaypointLatLng>()
            var idx = 0
            while (idx < coords.length()) {
                val pt = coords.optJSONArray(idx)
                if (pt != null && pt.length() >= 2) {
                    list.add(WaypointLatLng(pt.getDouble(1), pt.getDouble(0)))
                }
                idx += step
            }
            val last = coords.optJSONArray(coords.length() - 1)
            if (last != null && last.length() >= 2) {
                list.add(WaypointLatLng(last.getDouble(1), last.getDouble(0)))
            }
            val wps = list.takeIf { it.size >= 2 } ?: return null
            val durMin = max(5, (durationSec / 60.0).roundToInt())
            OsrmRouteResult(wps, durMin, distM / 1000.0)
        }.getOrNull()
    }

    /**
     * 대구광역시 교통종합정보센터(car.daegu.go.kr) 공식 공개 CCTV 186대(무인증) +
     * 국가교통정보센터(ITS) 오픈API cctvInfo(키 설정 시 고속도로·국도 자동 확장)를
     * 단일 요청 잠금(Single-flight)과 30분 TTL 캐시로 중복 요청 없이 수집한다.
     */
    fun fetchDaeguCctvCatalog(
        itsApiKey: String = "",
        forceRefresh: Boolean = false,
    ): List<DaeguCctvNode> {
        val now = System.currentTimeMillis()
        val keyHash = itsApiKey.trim().hashCode()
        if (!forceRefresh &&
            cachedCctvCatalog.isNotEmpty() &&
            cachedCctvItsKeyHash == keyHash &&
            (now - cachedCctvFetchedAtMs) < 30L * 60L * 1000L
        ) {
            return cachedCctvCatalog
        }
        synchronized(cctvFetchLock) {
            val nowLocked = System.currentTimeMillis()
            if (!forceRefresh &&
                cachedCctvCatalog.isNotEmpty() &&
                cachedCctvItsKeyHash == keyHash &&
                (nowLocked - cachedCctvFetchedAtMs) < 30L * 60L * 1000L
            ) {
                return cachedCctvCatalog
            }

            val atmsList = runCatching {
                val conn = (URL("https://car.daegu.go.kr/map/ajax/getCCTVList/").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 5000
                    readTimeout = 6000
                    doOutput = true
                    setRequestProperty("X-Requested-With", "XMLHttpRequest")
                    setRequestProperty("Referer", "https://car.daegu.go.kr/map/")
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                    setRequestProperty("Accept", "application/json")
                }
                val text = try {
                    conn.outputStream.use { it.write("fac_typ_cd=04".toByteArray(Charsets.UTF_8)) }
                    if (conn.responseCode !in 200..299) return@runCatching emptyList()
                    conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } finally {
                    conn.disconnect()
                }
                val arr = JSONObject(text).optJSONArray("result") ?: return@runCatching emptyList()
                val out = mutableListOf<DaeguCctvNode>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val ch = o.optInt("cctv", 0)
                    val lng = o.optDouble("coordX", Double.NaN)
                    val lat = o.optDouble("coordY", Double.NaN)
                    if (ch <= 0 || lat.isNaN() || lng.isNaN()) continue
                    val facTypCd = o.optString("facTypCd", "05").ifBlank { "05" }
                    val facSn = o.optInt("facSn", i)
                    val name = o.optString("facNm", "대구 CCTV").ifBlank { "대구 CCTV" }
                    val useYn = o.optString("useYn", "Y")
                    val statCd = o.optString("facStatCd", "01")
                    val active = !useYn.equals("N", ignoreCase = true) && statCd != "09"
                    out.add(
                        DaeguCctvNode(
                            id = "$facTypCd-$facSn",
                            name = name,
                            channel = ch,
                            lat = lat,
                            lng = lng,
                            streamUrl = CctvMatcher.buildDaeguHlsUrl(ch),
                            viewerUrl = CctvMatcher.buildDaeguViewerUrl(facTypCd, facSn),
                            active = active,
                            provider = "대구ATMS",
                        )
                    )
                }
                out
            }.getOrDefault(emptyList())

            val itsList = if (itsApiKey.isNotBlank()) fetchItsCctvCatalog(itsApiKey) else emptyList()
            val merged = CctvMatcher.mergeCatalogs(atmsList, itsList)
            _telemetryFlow.value = _telemetryFlow.value.copy(
                atmsCctvCount = atmsList.size,
                itsCctvCount = itsList.size,
                itsStatusText = if (itsApiKey.isBlank()) {
                    "대구 ATMS ${atmsList.size}대 단독 (ITS 미입력)"
                } else if (itsList.isNotEmpty()) {
                    "ITS 활성 · 고속/국도 CCTV +${itsList.size}대 병합 (총 ${merged.size}대)"
                } else {
                    "ITS 연결됨 · 대구 ATMS ${atmsList.size}대 (ITS CCTV 0건)"
                },
            )
            if (merged.isNotEmpty()) {
                cachedCctvCatalog = merged
                cachedCctvFetchedAtMs = nowLocked
                cachedCctvItsKeyHash = keyHash
                _cctvCatalogFlow.value = merged
            }
            return cachedCctvCatalog
        }
    }

    /**
     * 국가교통정보센터(ITS) 오픈API cctvInfo 연동 (API 키 설정 시 고속도로·국도 HLS CCTV 자동 확장).
     */
    private fun fetchItsCctvCatalog(itsKey: String): List<DaeguCctvNode> {
        return runCatching {
            val encodedKey = Uri.encode(itsKey.trim())
            val url = "https://openapi.its.go.kr:9443/cctvInfo?apiKey=$encodedKey&type=all&cctvType=1&$DAEGU_BBOX&getType=json"
            val json = httpGetJson(url)
            val items = extractItems(json)
            val out = mutableListOf<DaeguCctvNode>()
            for (i in 0 until items.length()) {
                val it = items.optJSONObject(i) ?: continue
                val streamUrl = it.optString("cctvurl", "").trim()
                if (!streamUrl.startsWith("http")) continue
                val lng = it.optString("coordx", "").toDoubleOrNull() ?: continue
                val lat = it.optString("coordy", "").toDoubleOrNull() ?: continue
                val name = it.optString("cctvname", "ITS CCTV").trim().ifBlank { "ITS CCTV" }
                val safeHttps = if (streamUrl.startsWith("http://")) streamUrl.replaceFirst("http://", "https://") else streamUrl
                out.add(
                    DaeguCctvNode(
                        id = "its_$i",
                        name = name,
                        channel = 0,
                        lat = lat,
                        lng = lng,
                        streamUrl = safeHttps,
                        viewerUrl = safeHttps,
                        active = true,
                        provider = "국가교통정보센터 ITS",
                    )
                )
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun httpPostPortalJson(urlStr: String): JSONObject {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 4000
            readTimeout = 5000
            doOutput = true
            setRequestProperty("X-Requested-With", "XMLHttpRequest")
            setRequestProperty("Referer", "https://car.daegu.go.kr/")
            setRequestProperty("Accept", "application/json")
        }
        return try {
            conn.outputStream.use { it.write(ByteArray(0)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: "{}"
            if (code !in 200..299) throw IllegalStateException("HTTP_$code")
            JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchItsLive(itsKey: String): Triple<List<LiveItsLink>, List<LiveItsIncident>, Boolean> {
        val encodedKey = Uri.encode(itsKey.trim())
        val links = mutableListOf<LiveItsLink>()
        val incidents = mutableListOf<LiveItsIncident>()
        var ok = false

        runCatching {
            val url = "https://openapi.its.go.kr:9443/trafficInfo?apiKey=$encodedKey&type=all&$DAEGU_BBOX&getType=json"
            val json = httpGetJson(url)
            val items = extractItems(json)
            val nowMs = System.currentTimeMillis()
            for (i in 0 until items.length()) {
                val it = items.optJSONObject(i) ?: continue
                val createdRaw = it.optString("createdDate", it.optString("createDate", ""))
                if (createdRaw.isNotBlank()) {
                    val createdMs = parseDaeguDateTimeMs(createdRaw)
                    if (!TrafficDataVerifier.isRealtimeTrafficRecord(createdMs, nowMs)) continue
                }
                val spd = it.optString("speed", it.optString("spd", "")).toDoubleOrNull() ?: continue
                val tSec = it.optString("travelTime", "60").toDoubleOrNull() ?: 60.0
                val road = it.optString("roadName", "")
                if (spd > 0) links.add(LiveItsLink(road, spd, tSec))
            }
            if (links.isNotEmpty()) ok = true
        }

        runCatching {
            val url = "https://openapi.its.go.kr:9443/eventInfo?apiKey=$encodedKey&type=all&eventType=all&$DAEGU_BBOX&getType=json"
            val json = httpGetJson(url)
            val items = extractItems(json)
            val nowMs = System.currentTimeMillis()
            for (i in 0 until items.length()) {
                val it = items.optJSONObject(i) ?: continue
                val evType = it.optString("eventType", "돌발")
                val detail = it.optString("eventDetailType", "")
                val msg = it.optString("message", it.optString("eventDetailMsg", "")).ifBlank { "$evType $detail".trim() }
                val road = it.optString("roadName", "").ifBlank { msg.take(18) }
                val lng = it.optString("coordX", "").toDoubleOrNull()
                val lat = it.optString("coordY", "").toDoubleOrNull()
                val full = msg.contains("통제") || evType.contains("통제")
                val startRaw = it.optString("startDate", "")
                val endRaw = it.optString("endDate", "")
                val startMs = parseDaeguDateTimeMs(startRaw)
                val endMs = parseDaeguDateTimeMs(endRaw)
                val verified = TrafficDataVerifier.verifyIncident(
                    candidate = RawIncidentCandidate(
                        title = msg,
                        category = evType,
                        locationText = road,
                        sourceName = "국토부 ITS",
                        lat = lat,
                        lng = lng,
                        isFullControlRaw = full,
                        startEpochMs = startMs,
                        endEpochMs = endMs,
                    ),
                    nearbyDirectedLinks = emptyList(),
                    nowMs = nowMs,
                )
                if (verified.tier == VerificationTier.REJECTED) continue
                incidents.add(
                    LiveItsIncident(
                        title = msg,
                        category = evType,
                        locationText = road,
                        lat = lat,
                        lng = lng,
                        isFullControl = verified.isTrueFullControl,
                        sourceName = "국토부 ITS",
                        timeRange = currentHm(),
                        severity = "실시간",
                        observedAtEpochMs = nowMs,
                        isVerifiedRealtime = true,
                    )
                )
            }
            ok = true
        }

        return Triple(links, incidents, ok)
    }

    private data class GoogleDirSummary(
        val wpsA: List<WaypointLatLng>,
        val wpsB: List<WaypointLatLng>,
        val estMin: Int,
        val altMin: Int?,
        val deltaMin: Int,
        val roadSummary: String,
    )

    private fun queryGoogleDirections(origin: DaeguHub, dest: DaeguHub, apiKey: String): GoogleDirSummary? {
        val url = "https://maps.googleapis.com/maps/api/directions/json" +
            "?origin=${origin.lat},${origin.lng}" +
            "&destination=${dest.lat},${dest.lng}" +
            "&departure_time=now&traffic_model=best_guess&alternatives=true&language=ko&region=kr" +
            "&key=${Uri.encode(apiKey.trim())}"
        val json = httpGetJson(url)
        if (json.optString("status") != "OK") return null
        val routes = json.optJSONArray("routes") ?: return null
        if (routes.length() == 0) return null

        val primary = routes.getJSONObject(0)
        val leg = primary.optJSONArray("legs")?.optJSONObject(0) ?: return null
        val baseSec = leg.optJSONObject("duration")?.optInt("value", 1200) ?: 1200
        val trafficSec = leg.optJSONObject("duration_in_traffic")?.optInt("value", baseSec) ?: baseSec
        val estMin = max(1, (trafficSec / 60.0).roundToInt())
        val baseMin = max(1, (baseSec / 60.0).roundToInt())
        val deltaMin = max(0, estMin - baseMin)
        val wpsA = decodePolyline(primary.optJSONObject("overview_polyline")?.optString("points").orEmpty())
        val roadSummary = primary.optString("summary", dest.label).ifBlank { dest.label }

        var altMin: Int? = null
        var wpsB: List<WaypointLatLng> = emptyList()
        if (routes.length() > 1) {
            val alt = routes.getJSONObject(1)
            val altLeg = alt.optJSONArray("legs")?.optJSONObject(0)
            val altSec = altLeg?.optJSONObject("duration_in_traffic")?.optInt("value")
                ?: altLeg?.optJSONObject("duration")?.optInt("value")
            if (altSec != null) altMin = max(1, (altSec / 60.0).roundToInt())
            wpsB = decodePolyline(alt.optJSONObject("overview_polyline")?.optString("points").orEmpty())
        }
        return GoogleDirSummary(wpsA, wpsB, estMin, altMin, deltaMin, roadSummary)
    }

    private fun extractItems(json: JSONObject): JSONArray {
        val body = json.optJSONObject("body")
            ?: json.optJSONObject("response")?.optJSONObject("body")
            ?: return JSONArray()
        val items = body.opt("items")
        return when (items) {
            is JSONArray -> items
            is JSONObject -> items.optJSONArray("item") ?: JSONArray()
            else -> JSONArray()
        }
    }

    private fun httpGetJson(urlStr: String): JSONObject {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 10000
            setRequestProperty("Accept", "application/json")
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: "{}"
            if (code !in 200..299) throw IllegalStateException("HTTP_$code")
            JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    private fun decodePolyline(encoded: String): List<WaypointLatLng> {
        if (encoded.isBlank()) return emptyList()
        val pts = mutableListOf<WaypointLatLng>()
        var index = 0
        var lat = 0
        var lng = 0
        while (index < encoded.length) {
            var b: Int
            var shift = 0
            var result = 0
            do {
                b = encoded[index++].code - 63
                result = result or ((b and 0x1f) shl shift)
                shift += 5
            } while (b >= 0x20 && index < encoded.length)
            val dLat = if ((result and 1) != 0) (result shr 1).inv() else (result shr 1)
            lat += dLat

            shift = 0
            result = 0
            while (index < encoded.length) {
                b = encoded[index++].code - 63
                result = result or ((b and 0x1f) shl shift)
                shift += 5
                if (b < 0x20) break
            }
            val dLng = if ((result and 1) != 0) (result shr 1).inv() else (result shr 1)
            lng += dLng
            pts.add(WaypointLatLng(lat / 1e5, lng / 1e5))
        }
        if (pts.size <= 40) return pts
        val step = max(1, pts.size / 40)
        return pts.filterIndexed { idx, _ -> idx == 0 || idx == pts.lastIndex || idx % step == 0 }
    }

    private fun haversineKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2) * sin(dLng / 2)
        return r * 2.0 * atan2(sqrt(a), sqrt(max(0.0, 1.0 - a)))
    }

    private fun isNearSegment(
        pLat: Double,
        pLng: Double,
        aLat: Double,
        aLng: Double,
        bLat: Double,
        bLng: Double,
        thresholdKm: Double,
    ): Boolean {
        val midLat = (aLat + bLat) / 2.0
        val midLng = (aLng + bLng) / 2.0
        return min(
            min(haversineKm(pLat, pLng, aLat, aLng), haversineKm(pLat, pLng, bLat, bLng)),
            haversineKm(pLat, pLng, midLat, midLng),
        ) <= thresholdKm
    }

    private fun parseDaeguDateTimeMs(raw: String): Long? {
        val clean = raw.trim()
        if (clean.length < 12) return null
        val patterns = listOf(
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd HH:mm",
            "yyyyMMddHHmmss",
            "yyyyMMddHHmm",
            "yyyy-MM-dd'T'HH:mm:ss",
        )
        for (p in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(p, Locale.KOREA).apply { isLenient = false }.parse(clean)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    private fun currentHm(): String =
        SimpleDateFormat("HH:mm", Locale.KOREA).format(Calendar.getInstance().time)

    private fun currentIso(): String =
        // UTC 로 저장한다. 이전 구현은 로컬(KST) 시각에 'Z' 를 붙여 저장해
        // 백엔드/FCM 이 만드는 실제 UTC 문자열과 9시간 어긋나 30분 신선도 필터가 깨졌다.
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            .format(Calendar.getInstance().time)
}
