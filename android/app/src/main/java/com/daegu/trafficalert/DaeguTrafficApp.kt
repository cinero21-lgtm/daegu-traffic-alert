package com.daegu.trafficalert

import android.app.Application
import com.daegu.trafficalert.fcm.TrafficNotificationChannels

class DaeguTrafficApp : Application() {
    override fun onCreate() {
        super.onCreate()
        TrafficNotificationChannels.ensureCreated(this)
    }
}
