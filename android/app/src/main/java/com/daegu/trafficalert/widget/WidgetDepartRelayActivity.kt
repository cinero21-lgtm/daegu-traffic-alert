package com.daegu.trafficalert.widget

import android.os.Bundle
import androidx.activity.ComponentActivity
import com.daegu.trafficalert.data.AlertActivationGateStore
import com.daegu.trafficalert.data.CommuteWidgetStore
import com.daegu.trafficalert.fcm.DrivingVoiceForegroundService
import com.daegu.trafficalert.navigation.NaviLauncher

/**
 * 홈 위젯 [출발 관제 ON]의 원탭 릴레이.
 * 그날의 1회 구동 게이트를 해제하고, 백그라운드 음성 관제와 티맵/카카오내비 안내를 함께 시작한다.
 */
class WidgetDepartRelayActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AlertActivationGateStore.recordUserAppLaunch(this)
        runCatching { DrivingVoiceForegroundService.start(this) }
        val card = CommuteWidgetStore.read(this)
        NaviLauncher.launchTmapOrKakao(
            context = this,
            destinationLabel = card.destLabel.ifBlank { "출퇴근 목적지" },
            lat = card.destLat,
            lng = card.destLng,
        )
        finish()
    }
}
