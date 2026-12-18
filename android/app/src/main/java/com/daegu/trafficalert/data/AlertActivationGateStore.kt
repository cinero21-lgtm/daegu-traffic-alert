package com.daegu.trafficalert.data

import android.content.Context
import com.daegu.trafficalert.domain.AlertGateBlockReason
import com.daegu.trafficalert.domain.DailyLaunchAlertGate
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * 사용자의 앱 실행 일자(YYYY-MM-DD)와 포그라운드/야간 수동 구동 여부를 영속 저장해
 * 미구동 다음날 및 야간 자동 허위 알림을 원천 차단한다.
 */
object AlertActivationGateStore {
    private const val PREFS_NAME = "alert_activation_gate"
    private const val KEY_LAST_LAUNCH_YMD = "last_user_launch_ymd"
    private const val KEY_LAST_LAUNCH_MS = "last_user_launch_ms"

    @Volatile
    var isAppForeground: Boolean = false
        private set

    fun todayYmd(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Calendar.getInstance().time)

    fun recordUserAppLaunch(context: Context) {
        val now = System.currentTimeMillis()
        val ymd = todayYmd()
        isAppForeground = true
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_LAUNCH_YMD, ymd)
            .putLong(KEY_LAST_LAUNCH_MS, now)
            .commit()
    }

    fun markAppPaused() {
        isAppForeground = false
    }

    fun getLastLaunchYmd(context: Context): String =
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAST_LAUNCH_YMD, "")
            .orEmpty()

    /**
     * 야간(22~06시)에는 사용자가 앱을 직접 실행 중이거나, 최근 2시간 이내 앱을 직접 켜서 관제를 시작한 경우만 활성으로 본다.
     */
    fun evaluateNow(context: Context, userStartedMonitorSession: Boolean = false): AlertGateBlockReason {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastYmd = prefs.getString(KEY_LAST_LAUNCH_YMD, "").orEmpty()
        val lastLaunchMs = prefs.getLong(KEY_LAST_LAUNCH_MS, 0L)
        val cal = Calendar.getInstance()
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val launchedRecentlyForNight = userStartedMonitorSession && (System.currentTimeMillis() - lastLaunchMs) <= 2L * 3600_000L
        return DailyLaunchAlertGate.evaluate(
            todayYmd = todayYmd(),
            lastUserLaunchYmd = lastYmd,
            hourOfDay = hour,
            isUserActivelyRunning = isAppForeground || launchedRecentlyForNight,
        )
    }
}
