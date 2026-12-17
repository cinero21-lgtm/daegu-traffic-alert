package com.daegu.trafficalert.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.daegu.trafficalert.domain.AlertGateBlockReason
import com.daegu.trafficalert.domain.CommuteProfile
import com.daegu.trafficalert.domain.DepartureCalculator
import kotlinx.coroutines.flow.first
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * 집 밖(LTE/5G)에서도 백그라운드에서 주기적으로 대구 실시간 교통을 조회하고
 * 정체/돌발 시 삼성폰 상태바 알림을 띄워주는 WorkManager 워커.
 */
class CommuteMonitorWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        // 다음날 앱 1회 첫 실행 전이거나 야간(22~06시)에는 백그라운드 자동 동작·알림을 전면 차단한다.
        val gate = AlertActivationGateStore.evaluateNow(applicationContext, userStartedMonitorSession = false)
        if (gate != AlertGateBlockReason.ALLOWED) {
            return Result.success()
        }

        val prefs = TrafficPreferencesStore(applicationContext)
        val itsKey = prefs.itsApiKeyFlow.first()
        val googleKey = prefs.googleMapsKeyFlow.first()
        val serverUrl = prefs.customServerUrlFlow.first()

        // 백그라운드 워커는 화면 캐시 갱신만 조용히 수행하며, 허위 반복 알림을 절대 발송하지 않는다(fireAlertIfNeeded = false).
        val nearbyEnabled = prefs.nearby3kmEnabledFlow.first()
        if (nearbyEnabled) {
            val radiusKm = prefs.nearbyRadiusKmFlow.first().toDouble()
            val lastLoc = readLastKnownLocation()
            if (lastLoc != null) {
                runCatching {
                    val locLabel = StandaloneTrafficEngine.nearestDaeguLocationLabel(lastLoc.first, lastLoc.second)
                    prefs.recordGpsForFrequentLearning(
                        lat = lastLoc.first,
                        lng = lastLoc.second,
                        labelHint = locLabel,
                        pinnedByUser = false,
                    )
                    StandaloneTrafficEngine.evaluateNearbyRadius(
                        context = applicationContext,
                        userLat = lastLoc.first,
                        userLng = lastLoc.second,
                        radiusKm = radiusKm,
                        itsApiKey = itsKey,
                        fireAlertIfNeeded = false,
                    )
                    val places = prefs.frequentPlacesFlow.first()
                    val corridors = prefs.frequentCorridorsFlow.first()
                    val livePins = StandaloneTrafficEngine.fetchDaeguAllLivePinpoints(
                        itsApiKey = itsKey,
                        frequentPlaces = places,
                        frequentCorridors = corridors,
                    )
                    StandaloneTrafficEngine.evaluateRegisteredPlaceForecasts(
                        context = applicationContext,
                        places = places,
                        livePinpoints = livePins,
                        fireAlertIfNeeded = false,
                    )
                }
            }
        }

        // 2) 등록된 출퇴근/주행 프로필 캐시 갱신 (백그라운드 자동 푸시 차단)
        val profile = prefs.getSavedProfile() ?: return Result.success()

        if (!isWithinWatchWindow(profile)) {
            return Result.success()
        }

        if (serverUrl.isNotBlank()) {
            val remoteOk = TrafficApiClient(serverUrl).fetchDashboard(profile.profileId).getOrNull()
            if (remoteOk != null) {
                prefs.saveSnapshot(remoteOk)
                return Result.success()
            }
        }

        val snapshot = StandaloneTrafficEngine.evaluateProfileLive(
            context = applicationContext,
            profile = profile,
            itsApiKey = itsKey,
            googleMapsKey = googleKey,
            fireAlertIfNeeded = false,
        )
        // [중간 수정] 공공데이터 수집 실패(OUTAGE)인데도 성공으로 보고해 WorkManager 재시도가 동작하지 않았다
        return if (snapshot.apiStatus == "OUTAGE") Result.retry() else Result.success()
    }

    private fun isWithinWatchWindow(profile: CommuteProfile): Boolean {
        if (profile.watchMode == "IMMEDIATE" || profile.activeNavigation) return true
        val cal = Calendar.getInstance()
        val javaDay = cal.get(Calendar.DAY_OF_WEEK) // Sun=1..Sat=7
        val isoDay = if (javaDay == Calendar.SUNDAY) 7 else javaDay - 1
        if (!profile.activeDays.contains(isoDay)) return false

        val depMin = DepartureCalculator.parseHmToMinutes(profile.departureTime)
        val curMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val diff = depMin - curMin
        return diff <= 90 && diff >= -15
    }

    @SuppressLint("MissingPermission")
    private fun readLastKnownLocation(): Pair<Double, Double>? {
        val fine = ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return null
        val manager = applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val loc = runCatching {
            manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        }.getOrNull() ?: return null
        return loc.latitude to loc.longitude
    }

    companion object {
        private const val WORK_NAME = "daegu_outdoor_commute_monitor"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<CommuteMonitorWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                req,
            )
        }
    }
}
