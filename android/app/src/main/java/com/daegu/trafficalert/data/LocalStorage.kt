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
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.daegu.trafficalert.BuildConfig
import com.daegu.trafficalert.domain.CommuteProfile
import com.daegu.trafficalert.domain.CongestionForecastEngine
import com.daegu.trafficalert.domain.FrequentCorridor
import com.daegu.trafficalert.domain.FrequentPlace
import com.daegu.trafficalert.domain.FrequentRouteTracker
import com.daegu.trafficalert.domain.NotificationPolicy
import com.daegu.trafficalert.domain.RouteDashboardSnapshot
import com.daegu.trafficalert.domain.TrafficGrade
import android.net.Uri
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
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

@Database(
    entities = [CachedAlertEntity::class, RouteProfileEntity::class, TripHistoryEntity::class, ControlDecisionLogEntity::class],
    version = 4,
    exportSchema = false,
)
abstract class TrafficDatabase : RoomDatabase() {
    abstract fun alertDao(): CachedAlertDao
    abstract fun routeDao(): RouteDao
    abstract fun decisionLogDao(): ControlDecisionLogDao

    companion object {
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `control_decision_logs` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`recordedAtMs` INTEGER NOT NULL, " +
                        "`roadName` TEXT NOT NULL, " +
                        "`forwardLinkCount` INTEGER NOT NULL, " +
                        "`spaceMeanSpeedKmh` INTEGER, " +
                        "`ruleTagKo` TEXT NOT NULL, " +
                        "`decisionReason` TEXT NOT NULL)"
                )
            }
        }

        @Volatile
        private var instance: TrafficDatabase? = null

        fun get(context: Context): TrafficDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    TrafficDatabase::class.java,
                    "daegu_traffic.db"
                ).addMigrations(MIGRATION_3_4)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { instance = it }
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
        val FREQUENT_PLACES_JSON = stringPreferencesKey("frequent_places_json")
        val FREQUENT_CORRIDORS_JSON = stringPreferencesKey("frequent_corridors_json")
        val LAST_FREQUENT_PLACE_ID = stringPreferencesKey("last_frequent_place_id")
        val CUSTOM_ALERT_IMAGE_PATH = stringPreferencesKey("custom_alert_image_path")
        val DISPLAY_AREA = stringPreferencesKey("display_area")
        val PLACE_SPEED_BASELINES_JSON = stringPreferencesKey("place_speed_baselines_json")
        val FORECAST_COOLDOWNS_JSON = stringPreferencesKey("forecast_cooldowns_json")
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
            displayArea = prefs[Keys.DISPLAY_AREA]?.takeIf { it.isNotBlank() },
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
    val customAlertImagePathFlow: Flow<String?> = context.trafficDataStore.data.map {
        it[Keys.CUSTOM_ALERT_IMAGE_PATH]?.takeIf { p -> p.isNotBlank() && File(p).exists() }
    }
    val frequentPlacesFlow: Flow<List<FrequentPlace>> = context.trafficDataStore.data.map { prefs ->
        parseFrequentPlaces(prefs[Keys.FREQUENT_PLACES_JSON])
    }
    val frequentCorridorsFlow: Flow<List<FrequentCorridor>> = context.trafficDataStore.data.map { prefs ->
        parseFrequentCorridors(prefs[Keys.FREQUENT_CORRIDORS_JSON])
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
            prefs[Keys.DISPLAY_AREA] = snapshot.displayArea ?: ""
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

    private fun parseFrequentPlaces(raw: String?): List<FrequentPlace> {
        val now = System.currentTimeMillis()
        if (raw.isNullOrBlank()) return FrequentRouteTracker.defaultDaeguPlaces(now)
        return runCatching {
            val arr = JSONArray(raw)
            val list = mutableListOf<FrequentPlace>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(
                    FrequentPlace(
                        id = o.optString("id", "fp_$i"),
                        name = o.optString("name", "자주 가는 곳"),
                        lat = o.optDouble("lat", 35.8714),
                        lng = o.optDouble("lng", 128.6014),
                        visitCount = o.optInt("visitCount", 1),
                        lastVisitedEpochMs = o.optLong("lastVisitedEpochMs", now),
                        pinnedByUser = o.optBoolean("pinnedByUser", false),
                        distinctVisitDays = o.optInt("distinctVisitDays", 1),
                        lastVisitDayKey = o.optString("lastVisitDayKey", ""),
                        dwellMinutes = o.optInt("dwellMinutes", 0),
                    )
                )
            }
            if (list.isEmpty()) FrequentRouteTracker.defaultDaeguPlaces(now) else list
        }.getOrElse { FrequentRouteTracker.defaultDaeguPlaces(now) }
    }

    private fun parseFrequentCorridors(raw: String?): List<FrequentCorridor> {
        val now = System.currentTimeMillis()
        if (raw.isNullOrBlank()) return FrequentRouteTracker.defaultDaeguCorridors(now)
        return runCatching {
            val arr = JSONArray(raw)
            val list = mutableListOf<FrequentCorridor>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(
                    FrequentCorridor(
                        id = o.optString("id", "fc_$i"),
                        label = o.optString("label", "수성구(범어동) ⇄ 대구 북구"),
                        fromLat = o.optDouble("fromLat", 35.8590),
                        fromLng = o.optDouble("fromLng", 128.6260),
                        toLat = o.optDouble("toLat", 35.8942),
                        toLng = o.optDouble("toLng", 128.5910),
                        tripCount = o.optInt("tripCount", 1),
                        typicalHour = o.optInt("typicalHour", 8),
                        lastUsedEpochMs = o.optLong("lastUsedEpochMs", now),
                    )
                )
            }
            if (list.isEmpty()) FrequentRouteTracker.defaultDaeguCorridors(now) else list
        }.getOrElse { FrequentRouteTracker.defaultDaeguCorridors(now) }
    }

    private fun encodeFrequentPlaces(places: List<FrequentPlace>): String {
        val arr = JSONArray()
        places.forEach { p ->
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("lat", p.lat)
                    .put("lng", p.lng)
                    .put("visitCount", p.visitCount)
                    .put("lastVisitedEpochMs", p.lastVisitedEpochMs)
                    .put("pinnedByUser", p.pinnedByUser)
                    .put("distinctVisitDays", p.distinctVisitDays)
                    .put("lastVisitDayKey", p.lastVisitDayKey)
                    .put("dwellMinutes", p.dwellMinutes)
            )
        }
        return arr.toString()
    }

    private fun encodeFrequentCorridors(corridors: List<FrequentCorridor>): String {
        val arr = JSONArray()
        corridors.forEach { c ->
            arr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("label", c.label)
                    .put("fromLat", c.fromLat)
                    .put("fromLng", c.fromLng)
                    .put("toLat", c.toLat)
                    .put("toLng", c.toLng)
                    .put("tripCount", c.tripCount)
                    .put("typicalHour", c.typicalHour)
                    .put("lastUsedEpochMs", c.lastUsedEpochMs)
            )
        }
        return arr.toString()
    }

    /**
     * 스마트폰 GPS 위치를 기기 내부에만 누적 학습해 자주 가는 위치·경로를 자동 갱신한다.
     * - 18km/h 이상 단순 통과 지점은 오등록 차단
     * - 서로 다른 날짜 2일 이상 방문 또는 수동 [★ 위치등록] 시 확정 승격
     */
    suspend fun recordGpsForFrequentLearning(
        lat: Double,
        lng: Double,
        labelHint: String = "",
        pinnedByUser: Boolean = false,
        speedKmh: Int? = null,
    ) {
        val now = System.currentTimeMillis()
        val cal = Calendar.getInstance()
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val dayKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
        val prefs = context.trafficDataStore.data.first()
        val existingPlaces = parseFrequentPlaces(prefs[Keys.FREQUENT_PLACES_JSON])
        val existingCorridors = parseFrequentCorridors(prefs[Keys.FREQUENT_CORRIDORS_JSON])
        val lastPlaceId = prefs[Keys.LAST_FREQUENT_PLACE_ID]
        val prevPlace = existingPlaces.firstOrNull { it.id == lastPlaceId }

        val (nextPlaces, currentPlace) = FrequentRouteTracker.recordLocationVisit(
            existingPlaces = existingPlaces,
            lat = lat,
            lng = lng,
            labelHint = labelHint,
            nowMs = now,
            pinnedByUser = pinnedByUser,
            speedKmh = speedKmh,
            dayKey = dayKey,
        )
        val nextCorridors = if (prevPlace != null && currentPlace != null && prevPlace.id != currentPlace.id) {
            FrequentRouteTracker.recordTripTransition(
                existingCorridors = existingCorridors,
                from = prevPlace,
                to = currentPlace,
                nowMs = now,
                hourOfDay = hour,
            )
        } else {
            existingCorridors
        }

        context.trafficDataStore.edit { edit ->
            edit[Keys.FREQUENT_PLACES_JSON] = encodeFrequentPlaces(nextPlaces)
            edit[Keys.FREQUENT_CORRIDORS_JSON] = encodeFrequentCorridors(nextCorridors)
            if (currentPlace != null) {
                edit[Keys.LAST_FREQUENT_PLACE_ID] = currentPlace.id
            }
        }
    }

    suspend fun confirmFrequentPlace(placeId: String) {
        val prefs = context.trafficDataStore.data.first()
        val existing = parseFrequentPlaces(prefs[Keys.FREQUENT_PLACES_JSON])
        val updated = existing.map { p ->
            if (p.id == placeId) p.copy(pinnedByUser = true, distinctVisitDays = maxOf(p.distinctVisitDays, 2)) else p
        }
        context.trafficDataStore.edit { it[Keys.FREQUENT_PLACES_JSON] = encodeFrequentPlaces(updated) }
    }

    suspend fun deleteFrequentPlace(placeId: String) {
        val prefs = context.trafficDataStore.data.first()
        val existing = parseFrequentPlaces(prefs[Keys.FREQUENT_PLACES_JSON])
        val updated = existing.filterNot { it.id == placeId }
        context.trafficDataStore.edit { it[Keys.FREQUENT_PLACES_JSON] = encodeFrequentPlaces(updated) }
    }

    suspend fun deleteFrequentCorridor(corridorId: String) {
        val prefs = context.trafficDataStore.data.first()
        val existing = parseFrequentCorridors(prefs[Keys.FREQUENT_CORRIDORS_JSON])
        val updated = existing.filterNot { it.id == corridorId }
        context.trafficDataStore.edit { it[Keys.FREQUENT_CORRIDORS_JSON] = encodeFrequentCorridors(updated) }
    }

    suspend fun getPlaceHourBaseline(placeId: String, isWeekday: Boolean, hourOfDay: Int): Double? {
        val raw = context.trafficDataStore.data.first()[Keys.PLACE_SPEED_BASELINES_JSON] ?: return null
        val key = "${placeId}_${if (isWeekday) "W" else "E"}_$hourOfDay"
        return runCatching {
            val obj = JSONObject(raw)
            if (obj.has(key)) obj.optDouble(key, Double.NaN).takeIf { !it.isNaN() && it > 0.0 } else null
        }.getOrNull()
    }

    suspend fun updatePlaceHourBaseline(placeId: String, isWeekday: Boolean, hourOfDay: Int, observedKmh: Double) {
        if (observedKmh <= 0.0) return
        val key = "${placeId}_${if (isWeekday) "W" else "E"}_$hourOfDay"
        val raw = context.trafficDataStore.data.first()[Keys.PLACE_SPEED_BASELINES_JSON]
        val obj = runCatching { if (raw.isNullOrBlank()) JSONObject() else JSONObject(raw) }.getOrElse { JSONObject() }
        val prev = if (obj.has(key)) obj.optDouble(key, Double.NaN).takeIf { !it.isNaN() } else null
        obj.put(key, CongestionForecastEngine.updateBaselineEma(prev, observedKmh))
        context.trafficDataStore.edit { it[Keys.PLACE_SPEED_BASELINES_JSON] = obj.toString() }
    }

    suspend fun canFireForecastAlert(placeId: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val raw = context.trafficDataStore.data.first()[Keys.FORECAST_COOLDOWNS_JSON] ?: return true
        val lastMs = runCatching { JSONObject(raw).optLong(placeId, 0L) }.getOrDefault(0L)
        return (nowMs - lastMs) >= 30L * 60L * 1000L
    }

    suspend fun recordForecastAlertFired(placeId: String, nowMs: Long = System.currentTimeMillis()) {
        val raw = context.trafficDataStore.data.first()[Keys.FORECAST_COOLDOWNS_JSON]
        val obj = runCatching { if (raw.isNullOrBlank()) JSONObject() else JSONObject(raw) }.getOrElse { JSONObject() }
        obj.put(placeId, nowMs)
        context.trafficDataStore.edit { it[Keys.FORECAST_COOLDOWNS_JSON] = obj.toString() }
    }

    /**
     * 사용자가 갤러리에서 선택한 이미지를 앱 내부 저장소로 복사해 자주 가는 경로 팝업 이미지로 영구 저장한다.
     */
    suspend fun saveCustomAlertImageFromUri(uri: Uri): String? {
        return runCatching {
            val dir = File(context.filesDir, "custom_alert_images").apply { mkdirs() }
            val outFile = File(dir, "frequent_alert_popup_${System.currentTimeMillis()}.jpg")
            dir.listFiles()?.forEach { old -> if (old.name != outFile.name) old.delete() }
            context.contentResolver.openInputStream(uri)?.use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            } ?: return null
            if (!outFile.exists() || outFile.length() == 0L) return null
            context.trafficDataStore.edit { it[Keys.CUSTOM_ALERT_IMAGE_PATH] = outFile.absolutePath }
            outFile.absolutePath
        }.getOrNull()
    }

    suspend fun clearCustomAlertImage() {
        val current = context.trafficDataStore.data.first()[Keys.CUSTOM_ALERT_IMAGE_PATH]
        if (!current.isNullOrBlank()) {
            runCatching { File(current).delete() }
        }
        context.trafficDataStore.edit { it.remove(Keys.CUSTOM_ALERT_IMAGE_PATH) }
    }
}
