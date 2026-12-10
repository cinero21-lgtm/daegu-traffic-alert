package com.daegu.trafficalert.data

import android.content.Context
import androidx.glance.appwidget.updateAll
import com.daegu.trafficalert.BuildConfig
import com.daegu.trafficalert.domain.CommuteProfile
import com.daegu.trafficalert.domain.RouteDashboardSnapshot
import com.daegu.trafficalert.domain.TrafficGrade
import com.daegu.trafficalert.widget.TrafficGlanceWidget
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.Dispatchers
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
                    put("departureTime", profile.departureTime)
                    put("targetArrivalTime", profile.targetArrivalTime)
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
        googleAccount: String = "cinero21@gmail.com",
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

    suspend fun fetchDashboard(profileId: String): Result<RouteDashboardSnapshot> =
        withContext(Dispatchers.IO) {
            runCatching {
                val json = requestJson("GET", "$baseUrl/dashboard/$profileId", null)
                val primaryInc = json.optJSONObject("primaryIncident")
                RouteDashboardSnapshot(
                    profileId = json.optString("profileId", profileId),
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
                )
            }
        }

    private fun requestJson(method: String, targetUrl: String, body: JSONObject?): JSONObject {
        val conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 5000
            readTimeout = 5000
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
 * 로컬 DataStore/Room 캐시와 서버 REST API 동기화를 통합 관리한다.
 */
class ProfileSyncRepository(
    private val context: Context,
    private val prefs: TrafficPreferencesStore = TrafficPreferencesStore(context),
    private val api: TrafficApiClient = TrafficApiClient(),
) {
    suspend fun getSafeFcmToken(): String {
        if (FirebaseApp.getApps(context).isEmpty()) return ""
        return runCatching { FirebaseMessaging.getInstance().token.await() }.getOrDefault("")
    }

    suspend fun saveAndSyncProfile(profile: CommuteProfile): Boolean {
        val initialSnapshot = RouteDashboardSnapshot(
            profileId = profile.profileId,
            grade = TrafficGrade.NORMAL,
            deltaMin = 0,
            routeAEstimatedMin = profile.baselineDurationMin,
            routeBEstimatedMin = null,
            recommendedRouteType = "PRIMARY_A",
            recommendedLeaveAt = profile.departureTime,
            summaryOneLine = "${profile.displayArea} 등록 완료 — 서버 동기화 중",
            apiStatus = "OK",
            freshnessMin = 0,
            updatedAtLabel = "방금",
        )
        prefs.saveSnapshot(initialSnapshot)
        val token = getSafeFcmToken()
        if (token.isNotBlank()) {
            api.registerSamsungDevice(deviceToken = token)
        }
        val synced = api.syncProfile(profile, token).isSuccess
        if (synced) {
            refreshDashboard(profile.profileId)
        }
        runCatching { TrafficGlanceWidget().updateAll(context) }
        return synced
    }

    suspend fun refreshDashboard(profileId: String): Boolean {
        val fetched = api.fetchDashboard(profileId).getOrNull() ?: return false
        prefs.saveSnapshot(fetched)
        runCatching { TrafficGlanceWidget().updateAll(context) }
        return true
    }

    suspend fun syncNewToken(profileId: String, token: String) {
        api.updateFcmToken(profileId, token)
    }

    suspend fun deleteAll(profileId: String) {
        api.deleteProfile(profileId)
        prefs.clearAll()
        TrafficDatabase.get(context).alertDao().clearAll()
        runCatching { TrafficGlanceWidget().updateAll(context) }
    }
}
