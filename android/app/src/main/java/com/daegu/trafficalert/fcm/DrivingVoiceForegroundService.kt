package com.daegu.trafficalert.fcm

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
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.daegu.trafficalert.MainActivity
import com.daegu.trafficalert.R
import com.daegu.trafficalert.data.StandaloneTrafficEngine
import com.daegu.trafficalert.data.TrafficPreferencesStore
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
import kotlin.math.roundToInt

/**
 * 화면이 꺼져 있거나 타 내비(티맵·카카오내비)를 사용하는 백그라운드 상태에서도
 * 전방 고속도로·도심 고속화도로 정체 조짐 및 확정 돌발을 수신해
 * 고품질 무료 한국어 TTS로 음성 보고하는 배터리 절약형 포그라운드 서비스.
 *
 * 배터리 절약 설계:
 * 1) 속도 기반 적응형 GPS (고속 5초 / 도심 8초 / 서행 15초 / 정차 5분+ 절전 60초)
 * 2) 네트워크 API 호출 60~90초 스로틀링 (GPS 틱마다 호출 금지)
 * 3) 20분 이상 정차(주차) 시 자동 종료하여 밤새 배터리 방전 원천 차단
 */
class DrivingVoiceForegroundService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null
    private var locationManager: LocationManager? = null
    private var locationListener: LocationListener? = null
    private var currentGpsIntervalMs: Long = -1L

    @Volatile
    private var latestLocation: Location? = null
    @Volatile
    private var stationarySinceMs: Long = System.currentTimeMillis()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (!hasLocationPermission()) {
            _statusText.value = "위치 권한 필요"
            stopSelf()
            return START_NOT_STICKY
        }

        ensureChannel()
        val notif = buildNotification("백그라운드 음성 교통 감시 준비 중 (배터리 절약)")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIF_ID, notif)
        }

        _isRunning.value = true
        stationarySinceMs = System.currentTimeMillis()
        DrivingTtsAnnouncer.setEnabled(true)
        DrivingTtsAnnouncer.speak(
            this,
            "백그라운드 음성 교통 감시를 시작합니다. 화면을 끄거나 다른 내비를 사용하셔도 전방 정체와 돌발을 음성으로 알려드립니다."
        )

        registerAdaptiveLocation(intervalMs = 8_000L, minDistanceM = 20f, label = "도심절전(8초)")
        startPollingLoop()
        return START_STICKY
    }

    private fun startPollingLoop() {
        pollJob?.cancel()
        pollJob = serviceScope.launch {
            val prefs = TrafficPreferencesStore(applicationContext)
            while (isActive) {
                runCatching {
                    val loc = latestLocation ?: readInitialLastKnown()
                    val nowMs = System.currentTimeMillis()
                    if (loc != null) {
                        val speedKmh = if (loc.hasSpeed()) (loc.speed * 3.6f).roundToInt() else 0
                        val bearingDeg = if (loc.hasBearing()) loc.bearing else null
                        if (speedKmh >= 5) {
                            stationarySinceMs = nowMs
                        }
                        val stationaryMs = (nowMs - stationarySinceMs).coerceAtLeast(0L)

                        // 20분 이상 정차(주차) 시 배터리 보호를 위해 자동 종료
                        if (stationaryMs >= AUTO_STOP_STATIONARY_MS) {
                            DrivingTtsAnnouncer.speak(
                                applicationContext,
                                "장시간 정차로 백그라운드 음성 감시를 자동 종료합니다."
                            )
                            delay(3_500L)
                            stopSelf()
                            return@launch
                        }

                        // 속도별 배터리 최적화 GPS 주기 재조정
                        val (targetInterval, targetDist, modeLabel) = backgroundGpsTier(speedKmh, stationaryMs)
                        if (targetInterval != currentGpsIntervalMs) {
                            registerAdaptiveLocation(targetInterval, targetDist, modeLabel)
                        }

                        val itsKey = prefs.itsApiKeyFlow.first()
                        val radiusKm = prefs.nearbyRadiusKmFlow.first().toDouble()
                        StandaloneTrafficEngine.evaluateNearbyRadius(
                            context = applicationContext,
                            userLat = loc.latitude,
                            userLng = loc.longitude,
                            userBearingDeg = bearingDeg,
                            userSpeedKmh = speedKmh,
                            radiusKm = radiusKm,
                            itsApiKey = itsKey,
                            fireAlertIfNeeded = true,
                        )

                        val statusLine = "음성 감시 중 · ${speedKmh}km/h · $modeLabel"
                        _statusText.value = statusLine
                        updateNotification(statusLine)
                    } else {
                        _statusText.value = "GPS 신호 대기 중 (배터리 절약)"
                        updateNotification("GPS 신호 대기 중 · 화면 꺼짐 음성 안내 대기")
                    }
                }
                // 정차 중이면 90초, 주행 중이면 60초 간격으로 네트워크 절약
                val curSpd = latestLocation?.let { if (it.hasSpeed()) (it.speed * 3.6f).roundToInt() else 0 } ?: 0
                delay(if (curSpd >= 10) 60_000L else 90_000L)
            }
        }
    }

    private fun backgroundGpsTier(speedKmh: Int, stationaryMs: Long): Triple<Long, Float, String> = when {
        speedKmh >= 60 -> Triple(5_000L, 25f, "고속절전(5초)")
        speedKmh >= 20 -> Triple(8_000L, 20f, "도심절전(8초)")
        speedKmh >= 5 -> Triple(15_000L, 15f, "서행절전(15초)")
        stationaryMs >= 5L * 60_000L -> Triple(60_000L, 40f, "정차슬립(60초)")
        else -> Triple(20_000L, 20f, "대기절전(20초)")
    }

    @SuppressLint("MissingPermission")
    private fun registerAdaptiveLocation(intervalMs: Long, minDistanceM: Float, label: String) {
        if (!hasLocationPermission()) return
        val mgr = (locationManager ?: getSystemService(Context.LOCATION_SERVICE) as? LocationManager)
            ?.also { locationManager = it } ?: return

        locationListener?.let { old -> runCatching { mgr.removeUpdates(old) } }

        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                latestLocation = location
                if (location.hasSpeed() && location.speed * 3.6f >= 5f) {
                    stationarySinceMs = System.currentTimeMillis()
                }
            }

            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        locationListener = listener
        currentGpsIntervalMs = intervalMs
        _statusText.value = "백그라운드 음성 ON · $label"

        runCatching {
            if (mgr.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                mgr.requestLocationUpdates(LocationManager.GPS_PROVIDER, intervalMs, minDistanceM, listener, mainLooper)
            }
            if (mgr.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                mgr.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, maxOf(15_000L, intervalMs), minDistanceM, listener, mainLooper)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun readInitialLastKnown(): Location? {
        if (!hasLocationPermission()) return null
        val mgr = locationManager ?: getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        return runCatching {
            mgr.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: mgr.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        }.getOrNull()
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        val ch = NotificationChannel(
            CHANNEL_ID,
            "백그라운드 음성 교통 감시",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "화면 꺼짐·타 내비 사용 중 전방 정체 및 돌발을 음성으로 보고합니다."
            enableVibration(false)
            setSound(null, null)
        }
        mgr.createNotificationChannel(ch)
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPi = PendingIntent.getActivity(
            this,
            701,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = Intent(this, DrivingVoiceForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPi = PendingIntent.getService(
            this,
            702,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_traffic)
            .setContentTitle("🚗 백그라운드 음성 주행 감시 활성")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPi)
            .addAction(0, "감시 종료", stopPi)
            .build()
    }

    private fun updateNotification(text: String) {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        runCatching { mgr.notify(NOTIF_ID, buildNotification(text)) }
    }

    override fun onDestroy() {
        pollJob?.cancel()
        locationListener?.let { l -> runCatching { locationManager?.removeUpdates(l) } }
        locationListener = null
        serviceScope.cancel()
        _isRunning.value = false
        _statusText.value = "백그라운드 음성 대기"
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "driving_voice_bg"
        private const val NOTIF_ID = 7701
        private const val ACTION_STOP = "com.daegu.trafficalert.ACTION_STOP_VOICE_BG"
        private const val AUTO_STOP_STATIONARY_MS = 20L * 60_000L

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _statusText = MutableStateFlow("백그라운드 음성 대기")
        val statusText: StateFlow<String> = _statusText.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context.applicationContext, DrivingVoiceForegroundService::class.java)
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context.applicationContext, DrivingVoiceForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.applicationContext.startService(intent) }
        }
    }
}
