package com.daegu.trafficalert.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.daegu.trafficalert.BuildConfig
import com.daegu.trafficalert.domain.CommuteProfile
import com.daegu.trafficalert.domain.NotificationPolicy
import com.daegu.trafficalert.domain.RouteDashboardSnapshot
import com.daegu.trafficalert.domain.TrafficGrade
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.trafficDataStore by preferencesDataStore(name = "daegu_traffic_prefs")

@Entity(tableName = "cached_alerts")
data class CachedAlertEntity(
    @PrimaryKey val alertKey: String,
    val profileId: String,
    val alertType: String,
    val grade: String,
    val deltaMin: Int,
    val recommendedRouteType: String,
    val recommendedLeaveAt: String,
    val messageOneLine: String,
    val incidentTitle: String?,
    val incidentLocation: String?,
    val incidentLat: Double?,
    val incidentLng: Double?,
    val evaluatedAt: String,
)

@Dao
interface CachedAlertDao {
    @Query("SELECT * FROM cached_alerts ORDER BY evaluatedAt DESC LIMIT 50")
    fun observeRecentAlerts(): Flow<List<CachedAlertEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(alert: CachedAlertEntity)

    @Query("DELETE FROM cached_alerts WHERE profileId = :profileId")
    suspend fun deleteByProfile(profileId: String)

    @Query("DELETE FROM cached_alerts")
    suspend fun clearAll()
}

@Database(entities = [CachedAlertEntity::class], version = 1, exportSchema = false)
abstract class TrafficDatabase : RoomDatabase() {
    abstract fun alertDao(): CachedAlertDao

    companion object {
        @Volatile
        private var instance: TrafficDatabase? = null

        fun get(context: Context): TrafficDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    TrafficDatabase::class.java,
                    "daegu_traffic.db"
                ).build().also { instance = it }
            }
    }
}

/**
 * 위젯과 오프라인 대시보드가 즉시 읽는 마지막 경로 스냅샷 및 사용자 설정 저장소
 */
class TrafficPreferencesStore(private val context: Context) {
    private object Keys {
        val ACTIVE_PROFILE_ID = stringPreferencesKey("active_profile_id")
        val GRADE = stringPreferencesKey("grade")
        val DELTA_MIN = intPreferencesKey("delta_min")
        val ROUTE_A_MIN = intPreferencesKey("route_a_min")
        val ROUTE_B_MIN = intPreferencesKey("route_b_min")
        val RECOMMENDED_ROUTE = stringPreferencesKey("recommended_route")
        val RECOMMENDED_LEAVE_AT = stringPreferencesKey("recommended_leave_at")
        val SUMMARY_ONE_LINE = stringPreferencesKey("summary_one_line")
        val API_STATUS = stringPreferencesKey("api_status")
        val FRESHNESS_MIN = intPreferencesKey("freshness_min")
        val UPDATED_AT_LABEL = stringPreferencesKey("updated_at_label")
        val QUIET_MODE = booleanPreferencesKey("quiet_mode")
        val DRIVING_MODE = booleanPreferencesKey("driving_mode")
        val WATCH_MODE = stringPreferencesKey("watch_mode")
        val ACTIVE_NAVIGATION = booleanPreferencesKey("active_navigation")
        val ITS_API_KEY = stringPreferencesKey("its_api_key")
        val GOOGLE_MAPS_API_KEY = stringPreferencesKey("google_maps_api_key")
        val CUSTOM_SERVER_URL = stringPreferencesKey("custom_server_url")
        val SAVED_PROFILE_JSON = stringPreferencesKey("saved_profile_json")
        val LAST_ALERT_SENT_AT_MS = stringPreferencesKey("last_alert_sent_at_ms")
        val LAST_ALERT_GRADE = stringPreferencesKey("last_alert_grade")
        val NOTIF_ENABLED = booleanPreferencesKey("notif_enabled")
        val NOTIF_SCHEDULE_MODE = stringPreferencesKey("notif_schedule_mode")
        val NOTIF_START_HM = stringPreferencesKey("notif_start_hm")
        val NOTIF_END_HM = stringPreferencesKey("notif_end_hm")
        val NOTIF_ALLOW_CONGESTION = booleanPreferencesKey("notif_allow_congestion")
        val NOTIF_ALLOW_SURGE = booleanPreferencesKey("notif_allow_surge")
        val NOTIF_ALLOW_CONSTRUCTION = booleanPreferencesKey("notif_allow_construction")
        val NOTIF_ALLOW_ANOMALY = booleanPreferencesKey("notif_allow_anomaly")
        val NOTIF_ALLOW_EVENT = booleanPreferencesKey("notif_allow_event")
        val NOTIF_PAUSED_UNTIL_MS = longPreferencesKey("notif_paused_until_ms")
        val ALERT_CACHE_SCHEMA_VER = intPreferencesKey("alert_cache_schema_ver")
        val NEARBY_3KM_ENABLED = booleanPreferencesKey("nearby_3km_enabled")
        val NEARBY_RADIUS_KM = intPreferencesKey("nearby_radius_km")
        val NEARBY_SUMMARY_TEXT = stringPreferencesKey("nearby_summary_text")
        val NEARBY_EVENT_COUNT = intPreferencesKey("nearby_event_count")
        val NEARBY_COOLDOWNS_JSON = stringPreferencesKey("nearby_cooldowns_json")
    }

    val snapshotFlow: Flow<RouteDashboardSnapshot?> = context.trafficDataStore.data.map { prefs ->
        val profileId = prefs[Keys.ACTIVE_PROFILE_ID] ?: return@map null
        RouteDashboardSnapshot(
            profileId = profileId,
            grade = TrafficGrade.fromRaw(prefs[Keys.GRADE]),
            deltaMin = prefs[Keys.DELTA_MIN] ?: 0,
            routeAEstimatedMin = prefs[Keys.ROUTE_A_MIN] ?: 40,
            routeBEstimatedMin = prefs[Keys.ROUTE_B_MIN],
            recommendedRouteType = prefs[Keys.RECOMMENDED_ROUTE] ?: "PRIMARY_A",
            recommendedLeaveAt = prefs[Keys.RECOMMENDED_LEAVE_AT] ?: "07:40",
            summaryOneLine = prefs[Keys.SUMMARY_ONE_LINE] ?: "대기 중",
            apiStatus = prefs[Keys.API_STATUS] ?: "OK",
            freshnessMin = prefs[Keys.FRESHNESS_MIN] ?: 0,
            updatedAtLabel = prefs[Keys.UPDATED_AT_LABEL] ?: "--:--",
            watchMode = prefs[Keys.WATCH_MODE] ?: "SCHEDULED",
            activeNavigation = prefs[Keys.ACTIVE_NAVIGATION] ?: false,
        )
    }

    val quietModeFlow: Flow<Boolean> = context.trafficDataStore.data.map { it[Keys.QUIET_MODE] ?: false }
    val drivingModeFlow: Flow<Boolean> = context.trafficDataStore.data.map { it[Keys.DRIVING_MODE] ?: false }
    val itsApiKeyFlow: Flow<String> = context.trafficDataStore.data.map {
        it[Keys.ITS_API_KEY]?.ifBlank { null } ?: BuildConfig.DEFAULT_ITS_API_KEY
    }
    val googleMapsKeyFlow: Flow<String> = context.trafficDataStore.data.map {
        it[Keys.GOOGLE_MAPS_API_KEY]?.ifBlank { null } ?: BuildConfig.DEFAULT_GOOGLE_MAPS_API_KEY
    }
    val customServerUrlFlow: Flow<String> = context.trafficDataStore.data.map {
        it[Keys.CUSTOM_SERVER_URL]?.ifBlank { null } ?: BuildConfig.BACKEND_BASE_URL
    }
    val nearby3kmEnabledFlow: Flow<Boolean> = context.trafficDataStore.data.map {
        it[Keys.NEARBY_3KM_ENABLED] ?: true
    }
    val nearbyRadiusKmFlow: Flow<Int> = context.trafficDataStore.data.map {
        (it[Keys.NEARBY_RADIUS_KM] ?: 3).coerceIn(1, 5)
    }
    val nearbySummaryFlow: Flow<String> = context.trafficDataStore.data.map {
        it[Keys.NEARBY_SUMMARY_TEXT] ?: "내 주변 3km 도로상황 감시 대기 중"
    }
    val nearbyEventCountFlow: Flow<Int> = context.trafficDataStore.data.map {
        it[Keys.NEARBY_EVENT_COUNT] ?: 0
    }

    val notificationPolicyFlow: Flow<NotificationPolicy> = context.trafficDataStore.data.map { prefs ->
        NotificationPolicy(
            enabled = prefs[Keys.NOTIF_ENABLED] ?: true,
            scheduleMode = prefs[Keys.NOTIF_SCHEDULE_MODE] ?: "ALWAYS",
            startHm = prefs[Keys.NOTIF_START_HM] ?: "07:00",
            endHm = prefs[Keys.NOTIF_END_HM] ?: "22:00",
            allowCongestion = prefs[Keys.NOTIF_ALLOW_CONGESTION] ?: true,
            allowSurge = prefs[Keys.NOTIF_ALLOW_SURGE] ?: true,
            allowConstruction = prefs[Keys.NOTIF_ALLOW_CONSTRUCTION] ?: true,
            allowAnomaly = prefs[Keys.NOTIF_ALLOW_ANOMALY] ?: true,
            allowEvent = prefs[Keys.NOTIF_ALLOW_EVENT] ?: true,
            pausedUntilEpochMs = prefs[Keys.NOTIF_PAUSED_UNTIL_MS] ?: 0L,
        )
    }

    suspend fun saveNotificationPolicy(policy: NotificationPolicy) {
        context.trafficDataStore.edit { prefs ->
            prefs[Keys.NOTIF_ENABLED] = policy.enabled
            prefs[Keys.NOTIF_SCHEDULE_MODE] = policy.scheduleMode
            prefs[Keys.NOTIF_START_HM] = policy.startHm.trim().ifBlank { "07:00" }
            prefs[Keys.NOTIF_END_HM] = policy.endHm.trim().ifBlank { "22:00" }
            prefs[Keys.NOTIF_ALLOW_CONGESTION] = policy.allowCongestion
            prefs[Keys.NOTIF_ALLOW_SURGE] = policy.allowSurge
            prefs[Keys.NOTIF_ALLOW_CONSTRUCTION] = policy.allowConstruction
            prefs[Keys.NOTIF_ALLOW_ANOMALY] = policy.allowAnomaly
            prefs[Keys.NOTIF_ALLOW_EVENT] = policy.allowEvent
            prefs[Keys.NOTIF_PAUSED_UNTIL_MS] = policy.pausedUntilEpochMs
        }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        context.trafficDataStore.edit { prefs ->
            prefs[Keys.NOTIF_ENABLED] = enabled
            if (enabled) prefs[Keys.NOTIF_PAUSED_UNTIL_MS] = 0L
        }
    }

    suspend fun pauseNotifications(durationMinutes: Int?) {
        val untilMs = if (durationMinutes == null || durationMinutes <= 0) {
            NotificationPolicy.PAUSE_INDEFINITE
        } else {
            System.currentTimeMillis() + durationMinutes * 60_000L
        }
        context.trafficDataStore.edit { prefs ->
            prefs[Keys.NOTIF_PAUSED_UNTIL_MS] = untilMs
        }
    }

    suspend fun resumeNotifications() {
        context.trafficDataStore.edit { prefs ->
            prefs[Keys.NOTIF_ENABLED] = true
            prefs[Keys.NOTIF_PAUSED_UNTIL_MS] = 0L
        }
    }

    suspend fun saveSnapshot(snapshot: RouteDashboardSnapshot) {
        context.trafficDataStore.edit { prefs ->
            prefs[Keys.ACTIVE_PROFILE_ID] = snapshot.profileId
            prefs[Keys.GRADE] = snapshot.grade.name
            prefs[Keys.DELTA_MIN] = snapshot.deltaMin
            prefs[Keys.ROUTE_A_MIN] = snapshot.routeAEstimatedMin
            val routeBMin = snapshot.routeBEstimatedMin
            if (routeBMin != null) {
                prefs[Keys.ROUTE_B_MIN] = routeBMin
            } else {
                prefs.remove(Keys.ROUTE_B_MIN)
            }
            prefs[Keys.RECOMMENDED_ROUTE] = snapshot.recommendedRouteType
            prefs[Keys.RECOMMENDED_LEAVE_AT] = snapshot.recommendedLeaveAt
            prefs[Keys.SUMMARY_ONE_LINE] = snapshot.summaryOneLine
            prefs[Keys.API_STATUS] = snapshot.apiStatus
            prefs[Keys.FRESHNESS_MIN] = snapshot.freshnessMin
            prefs[Keys.UPDATED_AT_LABEL] = snapshot.updatedAtLabel
            prefs[Keys.WATCH_MODE] = snapshot.watchMode
            prefs[Keys.ACTIVE_NAVIGATION] = snapshot.activeNavigation
        }
    }

    suspend fun saveOutdoorConfig(itsKey: String?, googleMapsKey: String?, serverUrl: String?) {
        context.trafficDataStore.edit { prefs ->
            if (!itsKey.isNullOrBlank()) prefs[Keys.ITS_API_KEY] = itsKey.trim()
            if (!googleMapsKey.isNullOrBlank()) prefs[Keys.GOOGLE_MAPS_API_KEY] = googleMapsKey.trim()
            if (serverUrl != null) prefs[Keys.CUSTOM_SERVER_URL] = serverUrl.trim().trimEnd('/')
        }
    }

    suspend fun saveProfile(profile: CommuteProfile) {
        val obj = JSONObject().apply {
            put("profileId", profile.profileId)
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
            put("watchMode", profile.watchMode)
            put("activeNavigation", profile.activeNavigation)
        }
        context.trafficDataStore.edit { it[Keys.SAVED_PROFILE_JSON] = obj.toString() }
    }

    suspend fun getSavedProfile(): CommuteProfile? {
        val raw = context.trafficDataStore.data.first()[Keys.SAVED_PROFILE_JSON] ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            val daysArr = obj.optJSONArray("activeDays") ?: JSONArray()
            val days = buildList {
                for (i in 0 until daysArr.length()) add(daysArr.optInt(i))
            }.ifEmpty { listOf(1, 2, 3, 4, 5, 6, 7) }
            CommuteProfile(
                profileId = obj.optString("profileId", "p_default"),
                label = obj.optString("label", "대구 경로"),
                displayArea = obj.optString("displayArea", "수성구(범어동) → 대구 북구"),
                activeDays = days,
                departureTime = obj.optString("departureTime", "07:40"),
                targetArrivalTime = obj.optString("targetArrivalTime", "08:25"),
                baselineDurationMin = obj.optInt("baselineDurationMin", 35),
                alertThresholdMin = obj.optInt("alertThresholdMin", 5),
                bufferMin = obj.optInt("bufferMin", 5),
                quietModeEnabled = obj.optBoolean("quietModeEnabled", false),
                holidayPause = obj.optBoolean("holidayPause", false),
                watchMode = obj.optString("watchMode", "SCHEDULED"),
                activeNavigation = obj.optBoolean("activeNavigation", false),
            )
        }.getOrNull()
    }

    suspend fun shouldTriggerAlert(grade: TrafficGrade, cooldownMin: Int = 15): Boolean {
        val prefs = context.trafficDataStore.data.first()
        val lastMs = prefs[Keys.LAST_ALERT_SENT_AT_MS]?.toLongOrNull() ?: 0L
        val lastRank = TrafficGrade.fromRaw(prefs[Keys.LAST_ALERT_GRADE]).rank
        val elapsedMin = (System.currentTimeMillis() - lastMs) / 60000L
        return grade.rank >= TrafficGrade.CAUTION.rank && (grade.rank > lastRank || elapsedMin >= cooldownMin)
    }

    suspend fun recordAlertSent(grade: TrafficGrade) {
        context.trafficDataStore.edit {
            it[Keys.LAST_ALERT_SENT_AT_MS] = System.currentTimeMillis().toString()
            it[Keys.LAST_ALERT_GRADE] = grade.name
        }
    }

    suspend fun setQuietMode(enabled: Boolean) {
        context.trafficDataStore.edit { it[Keys.QUIET_MODE] = enabled }
    }

    suspend fun setDrivingMode(enabled: Boolean) {
        context.trafficDataStore.edit { it[Keys.DRIVING_MODE] = enabled }
    }

    suspend fun clearAll() {
        context.trafficDataStore.edit { it.clear() }
    }

    suspend fun setNearby3kmEnabled(enabled: Boolean) {
        context.trafficDataStore.edit { it[Keys.NEARBY_3KM_ENABLED] = enabled }
    }

    suspend fun setNearbyRadiusKm(radiusKm: Int) {
        context.trafficDataStore.edit { it[Keys.NEARBY_RADIUS_KM] = radiusKm.coerceIn(1, 5) }
    }

    suspend fun saveNearbySummary(summary: String, count: Int) {
        context.trafficDataStore.edit {
            it[Keys.NEARBY_SUMMARY_TEXT] = summary
            it[Keys.NEARBY_EVENT_COUNT] = count
        }
    }

    suspend fun getNearbyCooldowns(): Map<String, Long> {
        val raw = context.trafficDataStore.data.first()[Keys.NEARBY_COOLDOWNS_JSON] ?: return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            val now = System.currentTimeMillis()
            val out = mutableMapOf<String, Long>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val ts = obj.optLong(k, 0L)
                if (now - ts < 60L * 60L * 1000L) out[k] = ts
            }
            out
        }.getOrDefault(emptyMap())
    }

    suspend fun recordNearbyCooldowns(newKeys: List<String>, nowMs: Long = System.currentTimeMillis()) {
        if (newKeys.isEmpty()) return
        val existing = getNearbyCooldowns().toMutableMap()
        newKeys.forEach { existing[it] = nowMs }
        val obj = JSONObject()
        existing.forEach { (k, v) -> obj.put(k, v) }
        context.trafficDataStore.edit { it[Keys.NEARBY_COOLDOWNS_JSON] = obj.toString() }
    }

    /**
     * b27 업그레이드 시 이전 빌드(b25/b26)의 오래된 미검증 캐시 알림을 1회 자동 정리한다.
     */
    suspend fun purgeLegacyAlertCacheIfNeeded(alertDao: CachedAlertDao) {
        val currentVer = context.trafficDataStore.data.first()[Keys.ALERT_CACHE_SCHEMA_VER] ?: 0
        if (currentVer < 27) {
            alertDao.clearAll()
            context.trafficDataStore.edit { it[Keys.ALERT_CACHE_SCHEMA_VER] = 27 }
        }
    }
}
