package com.daegu.trafficalert.data

import android.content.Context
import androidx.glance.appwidget.updateAll
import com.daegu.trafficalert.BuildConfig
import com.daegu.trafficalert.domain.CommuteProfile
import com.daegu.trafficalert.domain.RouteDashboardSnapshot
import com.daegu.trafficalert.domain.TrafficGrade
import com.daegu.trafficalert.domain.WaypointLatLng
import com.daegu.trafficalert.widget.TrafficGlanceWidget
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 백엔드 HTTP REST API(Cloud Functions 또는 로컬 server.mjs)와 통신하는 경량 클라이언트.
 * 추가 외부 HTTP 라이브러리 없이 Android 표준 HttpURLConnection + org.json을 사용한다.
 */
data class ActiveNavigationSession(
    val profileId: String,
    val destinationLabel: String,
    val destinationLat: Double?,
    val destinationLng: Double?,
    val routeAWaypoints: List<WaypointLatLng>,
    val routeBWaypoints: List<WaypointLatLng>,
    val estimatedMin: Int,
    val dashboard: RouteDashboardSnapshot,
    val incidents: List<LiveItsIncident> = emptyList(),
)

class TrafficApiClient(
    private val baseUrl: String = BuildConfig.BACKEND_BASE_URL,
) {
    suspend fun syncProfile(profile: CommuteProfile, deviceToken: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = JSONObject().apply {
                    put("profileId", profile.profileId)
                    put("deviceToken", deviceToken)
                    put("label", profile.label)
                    put("displayArea", profile.displayArea)
                    put("activeDays", JSONArray(profile.activeDays))
                    put("watchMode", profile.watchMode)
                    put("activeNavigation", profile.activeNavigation)
                    if (profile.watchMode != "IMMEDIATE") {
                        put("departureTime", profile.departureTime)
                        put("targetArrivalTime", profile.targetArrivalTime)
                    }
                    put("baselineDurationMin", profile.baselineDurationMin)
                    put("alertThresholdMin", profile.alertThresholdMin)
                    put("bufferMin", profile.bufferMin)
                    put("quietModeEnabled", profile.quietModeEnabled)
                    put("holidayPause", profile.holidayPause)
                }
                requestJson("POST", "$baseUrl/profiles", payload)
                Unit
            }
        }

    suspend fun updateFcmToken(profileId: String, deviceToken: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = JSONObject().apply {
                    put("profileId", profileId)
                    put("deviceToken", deviceToken)
                }
                requestJson("POST", "$baseUrl/profiles/token", payload)
                registerSamsungDevice(deviceToken = deviceToken)
                Unit
            }
        }

    suspend fun registerSamsungDevice(
        googleAccount: String = "",
        deviceLabel: String = "삼성 갤럭시 폰",
        deviceToken: String,
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = JSONObject().apply {
                    put("googleAccount", googleAccount)
                    put("deviceLabel", deviceLabel)
                    put("fcmToken", deviceToken)
                }
                requestJson("POST", "$baseUrl/devices/samsung/register", payload)
                Unit
            }
        }

    suspend fun deleteProfile(profileId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                requestJson("DELETE", "$baseUrl/profiles/$profileId", null)
                Unit
            }
        }

    suspend fun searchFastestRoute(
        originText: String,
        destinationText: String,
    ): Result<JSONObject> =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = JSONObject().apply {
                    put("originText", originText)
                    put("destinationText", destinationText)
                }
                requestJson("POST", "$baseUrl/route/search", payload)
            }
        }

    suspend fun registerFastestRoute(searchResponse: JSONObject): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val res = requestJson("POST", "$baseUrl/route/register", searchResponse)
                res.optString("profileId", "")
            }
        }

    suspend fun syncCalendarRoutes(): Result<List<String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val json = requestJson("POST", "$baseUrl/calendar/sync", JSONObject())
                val arr = json.optJSONArray("autoRoutes") ?: JSONArray()
                buildList {
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val id = item.optString("profileId", "")
                        if (id.isNotBlank()) add(id)
                    }
                }
            }
        }

    suspend fun startImmediateNavigation(
        originText: String,
        destinationText: String,
        originLat: Double? = null,
        originLng: Double? = null,
    ): Result<ActiveNavigationSession> =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = JSONObject().apply {
                    put("originText", originText)
                    put("destinationText", destinationText)
                    put("watchMode", "IMMEDIATE")
                    if (originLat != null && originLng != null) {
                        put("originLat", originLat)
                        put("originLng", originLng)
                    }
                }
                val json = requestJson("POST", "$baseUrl/navigation/start", payload)
                val profileId = json.optString("profileId", "p_nav_live")
                val search = json.optJSONObject("search") ?: JSONObject()
                val destObj = search.optJSONObject("destination") ?: JSONObject()
                val fastest = search.optJSONObject("fastest") ?: JSONObject()
                val alt = search.optJSONObject("alternative")
                val dashObj = json.optJSONObject("dashboard") ?: JSONObject()
                val incArr = dashObj.optJSONArray("incidents") ?: JSONArray()
                val parsedIncs = buildList {
                    for (i in 0 until incArr.length()) {
                        val inc = incArr.optJSONObject(i) ?: continue
                        add(
                            LiveItsIncident(
                                title = inc.optString("title", "도로 이벤트"),
                                category = inc.optString("category", "EVENT"),
                                locationText = inc.optString("locationText", ""),
                                lat = if (!inc.isNull("lat")) inc.optDouble("lat") else null,
                                lng = if (!inc.isNull("lng")) inc.optDouble("lng") else null,
                                isFullControl = inc.optBoolean("isFullControl", false),
                            )
                        )
                    }
                }

                ActiveNavigationSession(
                    profileId = profileId,
                    destinationLabel = destObj.optString("label", destinationText),
                    destinationLat = if (destObj.has("lat") && !destObj.isNull("lat")) destObj.optDouble("lat") else null,
                    destinationLng = if (destObj.has("lng") && !destObj.isNull("lng")) destObj.optDouble("lng") else null,
                    routeAWaypoints = parseWaypoints(fastest.optJSONArray("waypoints")),
                    routeBWaypoints = parseWaypoints(alt?.optJSONArray("waypoints")),
                    estimatedMin = fastest.optInt("estimatedMin", 25),
                    dashboard = parseDashboardJson(dashObj, profileId),
                    incidents = parsedIncs,
                )
            }
        }

    suspend fun stopNavigation(profileId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                requestJson("POST", "$baseUrl/navigation/stop", JSONObject().apply { put("profileId", profileId) })
                Unit
            }
        }

    suspend fun fetchDashboard(profileId: String): Result<RouteDashboardSnapshot> =
        withContext(Dispatchers.IO) {
            runCatching {
                val json = requestJson("GET", "$baseUrl/dashboard/$profileId", null)
                parseDashboardJson(json, profileId)
            }
        }

    private fun parseDashboardJson(json: JSONObject, fallbackId: String): RouteDashboardSnapshot {
        val primaryInc = json.optJSONObject("primaryIncident")
        return RouteDashboardSnapshot(
            profileId = json.optString("profileId", fallbackId),
            grade = TrafficGrade.fromRaw(json.optString("grade", "NORMAL")),
            deltaMin = json.optInt("deltaMin", 0),
            routeAEstimatedMin = json.optInt("routeAEstimatedMin", 40),
            routeBEstimatedMin = if (json.isNull("routeBEstimatedMin")) null else json.optInt("routeBEstimatedMin"),
            recommendedRouteType = json.optString("recommendedRouteType", "PRIMARY_A"),
            recommendedLeaveAt = json.optString("recommendedLeaveAt", "07:40"),
            summaryOneLine = json.optString("summaryOneLine", "대기 중"),
            apiStatus = json.optString("apiStatus", "OK"),
            freshnessMin = json.optInt("freshnessMin", 0),
            updatedAtLabel = json.optString("updatedAtLabel", "--:--"),
            incidentTitle = primaryInc?.optString("title")?.ifBlank { null },
            incidentLocation = primaryInc?.optString("locationText")?.ifBlank { null },
            incidentLat = if (primaryInc != null && !primaryInc.isNull("lat")) primaryInc.optDouble("lat") else null,
            incidentLng = if (primaryInc != null && !primaryInc.isNull("lng")) primaryInc.optDouble("lng") else null,
            watchMode = json.optString("watchMode", "SCHEDULED"),
            activeNavigation = json.optBoolean("activeNavigation", false),
            displayArea = if (json.has("displayArea") && !json.isNull("displayArea")) json.optString("displayArea") else null,
        )
    }

    private fun parseWaypoints(arr: JSONArray?): List<WaypointLatLng> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (!item.isNull("lat") && !item.isNull("lng")) {
                    add(WaypointLatLng(item.optDouble("lat"), item.optDouble("lng")))
                }
            }
        }
    }

    private fun requestJson(method: String, targetUrl: String, body: JSONObject?): JSONObject {
        val conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            // [낮음] 경로 검색은 원격 서버 + 외부 API 를 거치므로 5초는 너무 짧다
            connectTimeout = 8000
            readTimeout = 15000
            setRequestProperty("Accept", "application/json")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        return try {
            if (body != null) {
                conn.outputStream.use { os ->
                    os.write(body.toString().toByteArray(Charsets.UTF_8))
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: "{}"
            if (code !in 200..299) {
                throw IllegalStateException("HTTP_$code: $text")
            }
            JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * 로컬 DataStore/Room 캐시 + 실외 독립 ITS/Google 수집 + 선택적 원격 서버 동기화를 통합 관리한다.
 * 집 밖(LTE/5G)에서 Mac/로컬 서버 연결이 없어도 StandaloneTrafficEngine으로 즉시 동작한다.
 */
class ProfileSyncRepository(
    private val context: Context,
    private val prefs: TrafficPreferencesStore = TrafficPreferencesStore(context),
    private val api: TrafficApiClient = TrafficApiClient(),
) {
    private suspend fun activeRemoteClient(): TrafficApiClient? {
        val url = prefs.customServerUrlFlow.first().trim()
        return if (url.isNotBlank()) TrafficApiClient(url) else null
    }

    suspend fun getSafeFcmToken(): String {
        if (FirebaseApp.getApps(context).isEmpty()) return ""
        return runCatching { FirebaseMessaging.getInstance().token.await() }.getOrDefault("")
    }

    suspend fun startImmediateNavigation(
        originText: String,
        destinationText: String,
        originLat: Double? = null,
        originLng: Double? = null,
    ): Result<ActiveNavigationSession> {
        val remote = activeRemoteClient()
        if (remote != null) {
            val remoteRes = remote.startImmediateNavigation(originText, destinationText, originLat, originLng)
            if (remoteRes.isSuccess) {
                remoteRes.getOrNull()?.let { session ->
                    prefs.saveSnapshot(session.dashboard)
                    runCatching { TrafficGlanceWidget().updateAll(context) }
                    CommuteMonitorWorker.schedule(context)
                }
                return remoteRes
            }
        }

        val itsKey = prefs.itsApiKeyFlow.first()
        val googleKey = prefs.googleMapsKeyFlow.first()
        val localRes = StandaloneTrafficEngine.startOutdoorImmediateDrive(
            context = context,
            originText = originText,
            destinationText = destinationText,
            originLat = originLat,
            originLng = originLng,
            itsApiKey = itsKey,
            googleMapsKey = googleKey,
        )
        localRes.onSuccess {
            runCatching { TrafficGlanceWidget().updateAll(context) }
            CommuteMonitorWorker.schedule(context)
        }
        return localRes
    }

    suspend fun stopNavigation(profileId: String) {
        activeRemoteClient()?.stopNavigation(profileId)
        val saved = prefs.getSavedProfile()
        if (saved != null) {
            prefs.saveProfile(saved.copy(activeNavigation = false, watchMode = "PAUSED"))
        }
        val cur = prefs.snapshotFlow.first()
        if (cur != null) {
            prefs.saveSnapshot(cur.copy(activeNavigation = false, watchMode = "PAUSED"))
        }
    }

    suspend fun saveAndSyncProfile(profile: CommuteProfile): Boolean {
        prefs.saveProfile(profile)
        val initialSnapshot = RouteDashboardSnapshot(
            profileId = profile.profileId,
            grade = TrafficGrade.NORMAL,
            deltaMin = 0,
            routeAEstimatedMin = profile.baselineDurationMin,
            routeBEstimatedMin = null,
            recommendedRouteType = "PRIMARY_A",
            recommendedLeaveAt = if (profile.watchMode == "IMMEDIATE") "지금 출발" else profile.departureTime,
            summaryOneLine = "${profile.displayArea} 등록 완료 — 실시간 교통 수집 중",
            apiStatus = "OK",
            freshnessMin = 0,
            updatedAtLabel = "방금",
            watchMode = profile.watchMode,
            activeNavigation = profile.activeNavigation,
        )
        prefs.saveSnapshot(initialSnapshot)

        val remote = activeRemoteClient()
        var synced = false
        if (remote != null) {
            val token = getSafeFcmToken()
            if (token.isNotBlank()) {
                remote.registerSamsungDevice(deviceToken = token)
            }
            synced = remote.syncProfile(profile, token).isSuccess
        }
        if (synced) {
            refreshDashboard(profile.profileId)
        } else {
            val itsKey = prefs.itsApiKeyFlow.first()
            val googleKey = prefs.googleMapsKeyFlow.first()
            StandaloneTrafficEngine.evaluateProfileLive(
                context = context,
                profile = profile,
                itsApiKey = itsKey,
                googleMapsKey = googleKey,
                fireAlertIfNeeded = true,
            )
            synced = true
        }
        CommuteMonitorWorker.schedule(context)
        runCatching { TrafficGlanceWidget().updateAll(context) }
        return synced
    }

    suspend fun refreshDashboard(profileId: String): Boolean {
        val remote = activeRemoteClient()
        if (remote != null) {
            val fetched = remote.fetchDashboard(profileId).getOrNull()
            if (fetched != null) {
                prefs.saveSnapshot(fetched)
                runCatching { TrafficGlanceWidget().updateAll(context) }
                return true
            }
        }
        val profile = prefs.getSavedProfile() ?: CommuteProfile(
            profileId = profileId,
            label = "대구 실시간 경로",
            displayArea = "수성구(범어동) → 대구 북구",
            activeDays = listOf(1, 2, 3, 4, 5, 6, 7),
            departureTime = "07:40",
            targetArrivalTime = "08:25",
            baselineDurationMin = 30,
            watchMode = "IMMEDIATE",
            activeNavigation = true,
        )
        val itsKey = prefs.itsApiKeyFlow.first()
        val googleKey = prefs.googleMapsKeyFlow.first()
        StandaloneTrafficEngine.evaluateProfileLive(
            context = context,
            profile = profile,
            itsApiKey = itsKey,
            googleMapsKey = googleKey,
            fireAlertIfNeeded = true,
        )
        runCatching { TrafficGlanceWidget().updateAll(context) }
        return true
    }

    suspend fun syncNewToken(profileId: String, token: String) {
        activeRemoteClient()?.updateFcmToken(profileId, token)
    }

    suspend fun deleteAll(profileId: String) {
        activeRemoteClient()?.deleteProfile(profileId)
        prefs.clearAll()
        TrafficDatabase.get(context).alertDao().clearAll()
        runCatching { TrafficGlanceWidget().updateAll(context) }
    }
}
