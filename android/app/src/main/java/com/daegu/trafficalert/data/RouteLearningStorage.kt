package com.daegu.trafficalert.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import com.daegu.trafficalert.domain.FrequentRouteTracker
import com.daegu.trafficalert.domain.ForwardExpresswayDetector
import com.daegu.trafficalert.domain.RouteSequenceCompressor
import com.daegu.trafficalert.domain.RouteTarget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import java.util.Calendar
import kotlin.math.abs

@Entity(tableName = "route_profiles")
data class RouteProfileEntity(
    @PrimaryKey val routeId: String,
    val displayName: String,
    val roadName: String,
    val directionKo: String,
    val spotHint: String,
    val status: String, // CANDIDATE | CONFIRMED | PINNED
    val entryLat: Double,
    val entryLng: Double,
    val endLat: Double = 0.0,
    val endLng: Double = 0.0,
    val entryBearingDeg: Double,
    val entryRadiusM: Int = 400,
    val corridorNodesJson: String = "[]",
    val weekdayMask: Int = 127,
    val timeBucket30m: Int = -1,
    val visitCount: Int = 1,
    val distinctDays: Int = 1,
    val hasRoundTrip: Boolean = false,
    val reverseRouteId: String? = null,
    val lastVisitedMs: Long,
    val createdMs: Long,
)

@Entity(tableName = "trip_history")
data class TripHistoryEntity(
    @PrimaryKey val tripId: String,
    val matchedRouteId: String?,
    val startedMs: Long,
    val dayOfWeek: Int,
    val timeBucket30m: Int,
    val nodesJson: String,
    val distanceKm: Double,
)

@Dao
interface RouteDao {
    @Query("SELECT * FROM route_profiles ORDER BY CASE status WHEN 'PINNED' THEN 0 WHEN 'CONFIRMED' THEN 1 ELSE 2 END, visitCount DESC")
    fun observeAllProfiles(): Flow<List<RouteProfileEntity>>

    @Query("SELECT * FROM route_profiles WHERE status IN ('PINNED', 'CONFIRMED') ORDER BY visitCount DESC")
    fun observeActiveProfiles(): Flow<List<RouteProfileEntity>>

    @Query("SELECT * FROM route_profiles")
    suspend fun getAllProfiles(): List<RouteProfileEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProfile(profile: RouteProfileEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTrip(trip: TripHistoryEntity)

    @Query("DELETE FROM route_profiles WHERE status = 'CANDIDATE' AND lastVisitedMs < :cutoffMs")
    suspend fun purgeExpiredCandidates(cutoffMs: Long)

    @Query("DELETE FROM trip_history WHERE startedMs < :cutoffMs")
    suspend fun purgeOldTrips(cutoffMs: Long)

    @Query("DELETE FROM route_profiles WHERE routeId = :routeId")
    suspend fun deleteById(routeId: String)
}

/**
 * Room DB 기반 온디바이스 '자주 다니는 경로' 자동 학습 저장소.
 * - 원시 GPS 좌표를 150m 격자/표준노드 시퀀스로 RLE 압축 저장
 * - 출발점 반경·방위각·시퀀스 유사도(Jaccard >= 0.70) 및 요일/시간대별 반복 빈도를 집계해
 *   3회 이상 반복된 경로를 CONFIRMED(자주 다니는 경로)로 자동 승격한다.
 */
class RouteLearningRepository(private val dao: RouteDao) {
    private val activeNodes = mutableListOf<String>()
    private var tripStartLat: Double? = null
    private var tripStartLng: Double? = null
    private var tripStartBearing: Double? = null
    private var tripStartedMs: Long = 0L
    private var lastSampleLat: Double? = null
    private var lastSampleLng: Double? = null
    private var tripDistKm: Double = 0.0

    fun observeAllProfiles(): Flow<List<RouteProfileEntity>> = dao.observeAllProfiles()

    suspend fun renameRoute(routeId: String, displayName: String) {
        val name = displayName.trim()
        if (name.isEmpty()) return
        val current = dao.getAllProfiles().firstOrNull { it.routeId == routeId } ?: return
        dao.upsertProfile(current.copy(displayName = name))
    }

    suspend fun pinRouteNow(routeId: String) {
        val current = dao.getAllProfiles().firstOrNull { it.routeId == routeId } ?: return
        dao.upsertProfile(current.copy(status = "PINNED"))
    }

    suspend fun deleteRoute(routeId: String) {
        dao.deleteById(routeId)
    }

    fun observeActiveTargets(): Flow<List<RouteTarget>> =
        dao.observeActiveProfiles().map { list -> list.map { it.toRouteTarget() } }

    suspend fun ensureSeededDaeguPresets() {
        val existing = dao.getAllProfiles()
        if (existing.isNotEmpty()) return
        val now = System.currentTimeMillis()
        val presets = listOf(
            RouteProfileEntity(
                routeId = "pin_sincheon_south",
                displayName = "신천대로 남행 (중동교 방면)",
                roadName = "신천대로",
                directionKo = "남쪽",
                spotHint = "중동교 부근",
                status = "PINNED",
                entryLat = 35.8625,
                entryLng = 128.6035,
                entryBearingDeg = 180.0,
                entryRadiusM = 400,
                weekdayMask = 127,
                timeBucket30m = -1,
                visitCount = 5,
                distinctDays = 5,
                hasRoundTrip = true,
                reverseRouteId = "pin_sincheon_north",
                lastVisitedMs = now,
                createdMs = now,
            ),
            RouteProfileEntity(
                routeId = "pin_sincheon_north",
                displayName = "신천대로 북행 (침산교 방면)",
                roadName = "신천대로",
                directionKo = "북쪽",
                spotHint = "침산교 부근",
                status = "PINNED",
                entryLat = 35.8740,
                entryLng = 128.6015,
                entryBearingDeg = 0.0,
                entryRadiusM = 400,
                weekdayMask = 127,
                timeBucket30m = -1,
                visitCount = 5,
                distinctDays = 5,
                hasRoundTrip = true,
                reverseRouteId = "pin_sincheon_south",
                lastVisitedMs = now,
                createdMs = now,
            ),
            RouteProfileEntity(
                routeId = "pin_sincheondong_north",
                displayName = "신천동로 북행 (경대교 방면)",
                roadName = "신천동로",
                directionKo = "북쪽",
                spotHint = "경대교 부근",
                status = "PINNED",
                entryLat = 35.8690,
                entryLng = 128.6080,
                entryBearingDeg = 0.0,
                entryRadiusM = 400,
                weekdayMask = 127,
                timeBucket30m = -1,
                visitCount = 5,
                distinctDays = 5,
                hasRoundTrip = false,
                lastVisitedMs = now,
                createdMs = now,
            ),
        )
        presets.forEach { dao.upsertProfile(it) }
    }

    /**
     * 주행 중 GPS 샘플을 압축 노드 시퀀스로 누적한다.
     */
    fun recordDrivingSample(lat: Double, lng: Double, bearingDeg: Double?, speedKmh: Double, nowMs: Long) {
        if (speedKmh < 10.0) return
        if (tripStartLat == null) {
            tripStartLat = lat
            tripStartLng = lng
            tripStartBearing = bearingDeg
            tripStartedMs = nowMs
        }
        val prevLat = lastSampleLat
        val prevLng = lastSampleLng
        if (prevLat != null && prevLng != null) {
            val stepKm = FrequentRouteTracker.haversineKm(prevLat, prevLng, lat, lng)
            if (stepKm < 0.06) return // 60m 미만 중복 샘플 스킵
            tripDistKm += stepKm
        }
        lastSampleLat = lat
        lastSampleLng = lng
        val node = RouteSequenceCompressor.toGridNodeId(lat, lng, bearingDeg)
        if (activeNodes.lastOrNull() != node) {
            activeNodes.add(node)
        }
    }

    /**
     * 트립 종료(정차 지속 또는 관제 중지) 시 압축 시퀀스를 저장하고,
     * 동일 패턴 3회 이상 반복 시 '자주 다니는 경로(CONFIRMED)'로 자동 승격한다.
     */
    suspend fun commitActiveTripIfReady(
        roadHint: String,
        spotHint: String,
        nowMs: Long = System.currentTimeMillis(),
    ): RouteProfileEntity? {
        val sLat = tripStartLat ?: return null
        val sLng = tripStartLng ?: return null
        val eLat = lastSampleLat ?: sLat
        val eLng = lastSampleLng ?: sLng
        val sBearing = tripStartBearing ?: 0.0
        val compressed = RouteSequenceCompressor.compressNodes(activeNodes)
        val dist = tripDistKm

        // 버퍼 초기화
        activeNodes.clear()
        tripStartLat = null
        tripStartLng = null
        tripStartBearing = null
        lastSampleLat = null
        lastSampleLng = null
        tripDistKm = 0.0

        if (dist < 1.0 || compressed.size < 3) return null

        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val dow = ((cal.get(Calendar.DAY_OF_WEEK) + 5) % 7) + 1 // 월=1..일=7
        val dayBit = 1 shl (dow - 1)
        val bucket30m = cal.get(Calendar.HOUR_OF_DAY) * 2 + (cal.get(Calendar.MINUTE) / 30)

        val all = dao.getAllProfiles()
        val bestMatch = all.maxByOrNull { prof ->
            val profNodes = parseNodesJson(prof.corridorNodesJson)
            val sim = if (profNodes.isNotEmpty()) RouteSequenceCompressor.jaccardSimilarity(compressed, profNodes) else 0.0
            val distM = FrequentRouteTracker.haversineKm(sLat, sLng, prof.entryLat, prof.entryLng) * 1000.0
            val angDiff = ForwardExpresswayDetector.angularDiffDeg(sBearing, prof.entryBearingDeg)
            val timeOk = prof.timeBucket30m < 0 || abs(prof.timeBucket30m - bucket30m) <= 2
            if ((sim >= 0.70 || (distM <= 350.0 && angDiff <= 35.0)) && distM <= 500.0 && angDiff <= 45.0 && timeOk) {
                sim + 0.5
            } else {
                0.0
            }
        }?.takeIf { prof ->
            val distM = FrequentRouteTracker.haversineKm(sLat, sLng, prof.entryLat, prof.entryLng) * 1000.0
            val angDiff = ForwardExpresswayDetector.angularDiffDeg(sBearing, prof.entryBearingDeg)
            distM <= 500.0 && angDiff <= 45.0
        }

        // 왕복(귀가/복귀) 페어 탐색: 반대 방위각(180° ± 45°) AND 출발↔도착 800m 이내 교차 매칭
        val reverseMatch = all.firstOrNull { other ->
            val oppAngle = abs(ForwardExpresswayDetector.angularDiffDeg(sBearing, other.entryBearingDeg) - 180.0)
            if (oppAngle > 45.0) return@firstOrNull false
            val startNearOtherEnd = other.endLat != 0.0 &&
                FrequentRouteTracker.haversineKm(sLat, sLng, other.endLat, other.endLng) * 1000.0 <= 800.0
            val endNearOtherStart = FrequentRouteTracker.haversineKm(eLat, eLng, other.entryLat, other.entryLng) * 1000.0 <= 800.0
            startNearOtherEnd || endNearOtherStart
        }

        val updated = if (bestMatch != null) {
            val isNewDay = (nowMs - bestMatch.lastVisitedMs) >= 12L * 3600_000L
            val nextVisits = bestMatch.visitCount + 1
            val nextDays = bestMatch.distinctDays + if (isNewDay) 1 else 0
            val roundTripNow = bestMatch.hasRoundTrip || reverseMatch != null
            // 5일 이상 데이터 누적 + 왕복(또는 5회 이상) 시 '자주 다니는 경로(CONFIRMED)' 자동 인정
            val nextStatus = if (bestMatch.status == "PINNED" || (nextDays >= REQUIRED_DAYS_FOR_PROMOTION && (roundTripNow || nextVisits >= 5))) {
                "CONFIRMED"
            } else {
                "CANDIDATE"
            }
            bestMatch.copy(
                status = nextStatus,
                visitCount = nextVisits,
                distinctDays = nextDays,
                hasRoundTrip = roundTripNow,
                reverseRouteId = bestMatch.reverseRouteId ?: reverseMatch?.routeId,
                weekdayMask = bestMatch.weekdayMask or dayBit,
                entryLat = bestMatch.entryLat * 0.8 + sLat * 0.2,
                entryLng = bestMatch.entryLng * 0.8 + sLng * 0.2,
                endLat = if (bestMatch.endLat == 0.0) eLat else bestMatch.endLat * 0.8 + eLat * 0.2,
                endLng = if (bestMatch.endLng == 0.0) eLng else bestMatch.endLng * 0.8 + eLng * 0.2,
                corridorNodesJson = encodeNodesJson(compressed),
                lastVisitedMs = nowMs,
            )
        } else {
            val dirKo = bearingToKoreanDir(sBearing)
            val road = roadHint.ifBlank { "학습 경로" }
            RouteProfileEntity(
                routeId = "rp_${dow}_${bucket30m}_${(sLat * 1000).toInt()}_${(sLng * 1000).toInt()}",
                displayName = "$road $dirKo 방면",
                roadName = road,
                directionKo = dirKo,
                spotHint = spotHint.ifBlank { "$road 진입부" },
                status = "CANDIDATE",
                entryLat = sLat,
                entryLng = sLng,
                endLat = eLat,
                endLng = eLng,
                entryBearingDeg = sBearing,
                entryRadiusM = 400,
                corridorNodesJson = encodeNodesJson(compressed),
                weekdayMask = dayBit,
                timeBucket30m = bucket30m,
                visitCount = 1,
                distinctDays = 1,
                hasRoundTrip = reverseMatch != null,
                reverseRouteId = reverseMatch?.routeId,
                lastVisitedMs = nowMs,
                createdMs = nowMs,
            )
        }

        dao.upsertProfile(updated)
        if (reverseMatch != null && !reverseMatch.hasRoundTrip) {
            val revStatus = if (reverseMatch.status == "PINNED" || reverseMatch.distinctDays >= REQUIRED_DAYS_FOR_PROMOTION) {
                "CONFIRMED"
            } else {
                reverseMatch.status
            }
            dao.upsertProfile(
                reverseMatch.copy(
                    status = revStatus,
                    hasRoundTrip = true,
                    reverseRouteId = updated.routeId,
                )
            )
        }
        dao.insertTrip(
            TripHistoryEntity(
                tripId = "trip_$nowMs",
                matchedRouteId = updated.routeId,
                startedMs = tripStartedMs.takeIf { it > 0L } ?: nowMs,
                dayOfWeek = dow,
                timeBucket30m = bucket30m,
                nodesJson = encodeNodesJson(compressed),
                distanceKm = dist,
            )
        )
        val cutoff = nowMs - 30L * 86_400_000L
        dao.purgeExpiredCandidates(cutoff)
        dao.purgeOldTrips(cutoff)
        return updated
    }

    private fun RouteProfileEntity.toRouteTarget(): RouteTarget = RouteTarget(
        routeId = routeId,
        displayName = displayName,
        roadName = roadName,
        directionKo = directionKo,
        spotHint = spotHint,
        entryLat = entryLat,
        entryLng = entryLng,
        entryBearingDeg = entryBearingDeg,
        entryRadiusM = entryRadiusM.toDouble(),
        corridorNodes = parseNodesJson(corridorNodesJson),
        weekdayMask = weekdayMask,
        timeBucket30m = timeBucket30m,
        isPinned = status == "PINNED",
    )

    private fun encodeNodesJson(nodes: List<String>): String = JSONArray(nodes).toString()

    private fun parseNodesJson(raw: String): List<String> = runCatching {
        val arr = JSONArray(raw)
        List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
    }.getOrDefault(emptyList())

    private fun bearingToKoreanDir(deg: Double): String = when {
        deg >= 315.0 || deg < 45.0 -> "북쪽"
        deg < 135.0 -> "동쪽"
        deg < 225.0 -> "남쪽"
        else -> "서쪽"
    }

    companion object {
        const val REQUIRED_DAYS_FOR_PROMOTION = 5
    }
}
