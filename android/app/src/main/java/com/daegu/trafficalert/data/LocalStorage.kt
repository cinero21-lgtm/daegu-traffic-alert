package com.daegu.trafficalert.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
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
import com.daegu.trafficalert.domain.RouteDashboardSnapshot
import com.daegu.trafficalert.domain.TrafficGrade
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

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
        )
    }

    val quietModeFlow: Flow<Boolean> = context.trafficDataStore.data.map { it[Keys.QUIET_MODE] ?: false }
    val drivingModeFlow: Flow<Boolean> = context.trafficDataStore.data.map { it[Keys.DRIVING_MODE] ?: false }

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
}
