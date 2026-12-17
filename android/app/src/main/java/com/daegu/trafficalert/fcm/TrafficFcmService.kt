package com.daegu.trafficalert.fcm

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.glance.appwidget.updateAll
import com.daegu.trafficalert.MainActivity
import com.daegu.trafficalert.R
import com.daegu.trafficalert.data.CachedAlertEntity
import com.daegu.trafficalert.data.ProfileSyncRepository
import com.daegu.trafficalert.data.TrafficDatabase
import com.daegu.trafficalert.data.TrafficPreferencesStore
import com.daegu.trafficalert.domain.NotificationPolicyEvaluator
import com.daegu.trafficalert.domain.RouteDashboardSnapshot
import com.daegu.trafficalert.domain.IsoTimeLabel
import com.daegu.trafficalert.domain.TrafficGrade
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.daegu.trafficalert.widget.TrafficGlanceWidget
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

object TrafficNotificationChannels {
    fun ensureCreated(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        val notifSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .build()

        val channels = listOf(
            NotificationChannel(TrafficGrade.NORMAL.channelId, "정상/해소 브리핑", NotificationManager.IMPORTANCE_LOW).apply {
                enableVibration(false)
            },
            NotificationChannel(TrafficGrade.CAUTION.channelId, "주의 (+5~9분 지연)", NotificationManager.IMPORTANCE_DEFAULT).apply {
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 150)
                setSound(notifSound, audioAttrs)
            },
            NotificationChannel(TrafficGrade.WARNING.channelId, "경고 (+10~19분 지연)", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 200, 100, 200)
                setSound(notifSound, audioAttrs)
            },
            NotificationChannel(TrafficGrade.DANGER.channelId, "위험 (+20분 이상/통제)", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 400, 150, 400, 150, 400)
                setSound(alarmSound, audioAttrs)
                setBypassDnd(true)
            },
        )
        manager.createNotificationChannels(channels)
    }
}

class TrafficFcmService : FirebaseMessagingService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        if (data.isEmpty()) return

        TrafficNotificationChannels.ensureCreated(this)

        val grade = TrafficGrade.fromRaw(data["grade"])
        val deltaMin = data["deltaMin"]?.toIntOrNull() ?: 0
        val estimatedMin = data["estimatedMin"]?.toIntOrNull() ?: 40
        val recommendedRouteType = data["recommendedRouteType"] ?: "PRIMARY_A"
        val recommendedLeaveAt = data["recommendedLeaveAt"] ?: "07:40"
        val messageOneLine = data["messageOneLine"] ?: "대구 교통 상태가 갱신되었습니다."
        val evaluatedAt = data["evaluatedAt"] ?: "--:--"

        val snapshot = RouteDashboardSnapshot(
            profileId = data["profileId"] ?: "p_default",
            grade = grade,
            deltaMin = deltaMin,
            routeAEstimatedMin = estimatedMin,
            routeBEstimatedMin = null,
            recommendedRouteType = recommendedRouteType,
            recommendedLeaveAt = recommendedLeaveAt,
            summaryOneLine = messageOneLine,
            apiStatus = data["apiStatus"] ?: "OK",
            freshnessMin = 0,
            updatedAtLabel = IsoTimeLabel.hhmm(evaluatedAt),
            incidentTitle = data["incidentTitle"]?.ifBlank { null },
            incidentLocation = data["incidentLocation"]?.ifBlank { null },
            incidentLat = data["incidentLat"]?.toDoubleOrNull(),
            incidentLng = data["incidentLng"]?.toDoubleOrNull(),
        )

        val alertEntity = CachedAlertEntity(
            alertKey = data["alertKey"] ?: "${snapshot.profileId}_${System.currentTimeMillis()}",
            profileId = snapshot.profileId,
            alertType = data["alertType"] ?: "INCIDENT",
            grade = grade.name,
            deltaMin = deltaMin,
            recommendedRouteType = recommendedRouteType,
            recommendedLeaveAt = recommendedLeaveAt,
            messageOneLine = messageOneLine,
            incidentTitle = snapshot.incidentTitle,
            incidentLocation = snapshot.incidentLocation,
            incidentLat = snapshot.incidentLat,
            incidentLng = snapshot.incidentLng,
            evaluatedAt = evaluatedAt,
        )

        serviceScope.launch {
            val store = TrafficPreferencesStore(applicationContext)
            store.saveSnapshot(snapshot)
            TrafficDatabase.get(applicationContext).alertDao().upsert(alertEntity)
            TrafficGlanceWidget().updateAll(applicationContext)

            val policy = store.notificationPolicyFlow.first()
            val nowHm = SimpleDateFormat("HH:mm", Locale.KOREA).format(Date())
            val kind = NotificationPolicyEvaluator.classifyEventKind(alertEntity.alertType, messageOneLine)
            if (NotificationPolicyEvaluator.shouldAllow(policy, kind, nowHm)) {
                TrafficNotifier.show(applicationContext, grade, deltaMin, recommendedLeaveAt, messageOneLine)
            }
        }
    }

    override fun onDestroy() {
        // [중간 수정] 서비스 종료 시 코루틴 스코프를 해제하지 않아 스코프가 누수된다
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onNewToken(token: String) {
        serviceScope.launch {
            val profileId = TrafficPreferencesStore(applicationContext)
                .snapshotFlow
                .first()
                ?.profileId ?: "p_default"
            ProfileSyncRepository(applicationContext).syncNewToken(profileId, token)
        }
    }
}

object TrafficNotifier {
    fun show(
        context: Context,
        grade: TrafficGrade,
        deltaMin: Int,
        recommendedLeaveAt: String,
        messageOneLine: String,
    ) {
        TrafficNotificationChannels.ensureCreated(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val whenTag = if (recommendedLeaveAt == "지금 출발") "실시간 주행" else "${recommendedLeaveAt} 출발"
        val title = when (grade) {
            TrafficGrade.NORMAL -> "[정상] 정시 출발 ($whenTag)"
            TrafficGrade.CAUTION -> "[주의] +${deltaMin}분 지연 · $whenTag"
            TrafficGrade.WARNING -> "[경고] +${deltaMin}분 지연 · $whenTag"
            TrafficGrade.DANGER -> "[위험] +${deltaMin}분 지연/통제 · $whenTag"
        }

        val notification = NotificationCompat.Builder(context, grade.channelId)
            // [중간 수정] 알림 작은 아이콘은 알파 마스크로 렌더되므로 벡터 실루엣을 사용한다
            .setSmallIcon(R.drawable.ic_stat_traffic)
            .setContentTitle(title)
            .setContentText(messageOneLine)
            .setStyle(NotificationCompat.BigTextStyle().bigText(messageOneLine))
            .setPriority(
                if (grade.rank >= TrafficGrade.WARNING.rank) NotificationCompat.PRIORITY_HIGH
                else NotificationCompat.PRIORITY_DEFAULT
            )
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        NotificationManagerCompat.from(context).notify(grade.rank * 100 + 1, notification)
    }
}
