package com.daegu.trafficalert

import android.app.Application
import com.daegu.trafficalert.data.CommuteMonitorWorker
import com.daegu.trafficalert.fcm.TrafficNotificationChannels
import com.kakao.vectormap.KakaoMapSdk

class DaeguTrafficApp : Application() {
    override fun onCreate() {
        super.onCreate()
        TrafficNotificationChannels.ensureCreated(this)
        CommuteMonitorWorker.schedule(this)
        if (BuildConfig.KAKAO_MAP_APP_KEY.isNotBlank()) {
            runCatching { KakaoMapSdk.init(this, BuildConfig.KAKAO_MAP_APP_KEY) }
        }
    }
}
