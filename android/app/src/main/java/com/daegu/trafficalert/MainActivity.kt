package com.daegu.trafficalert

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.daegu.trafficalert.data.CachedAlertEntity
import com.daegu.trafficalert.data.TrafficDatabase
import com.daegu.trafficalert.data.TrafficPreferencesStore
import com.daegu.trafficalert.domain.RouteDashboardSnapshot
import com.daegu.trafficalert.domain.TrafficGrade
import com.daegu.trafficalert.ui.screens.AlertDetailScreen
import com.daegu.trafficalert.ui.screens.DaeguMapScreen
import com.daegu.trafficalert.ui.screens.DashboardScreen
import com.daegu.trafficalert.ui.screens.IncidentListScreen
import com.daegu.trafficalert.ui.screens.ProfileSetupScreen
import com.daegu.trafficalert.ui.theme.T800Theme
import kotlinx.coroutines.launch

sealed interface AppScreen {
    data object Dashboard : AppScreen
    data object Map : AppScreen
    data object Incidents : AppScreen
    data object Setup : AppScreen
    data class Detail(val alert: CachedAlertEntity) : AppScreen
}

class MainActivity : ComponentActivity() {
    private var notificationDeniedState by mutableStateOf(false)

    private val requestNotificationLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            notificationDeniedState = !granted
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refreshNotificationPermission()

        val prefs = TrafficPreferencesStore(this)
        val alertDao = TrafficDatabase.get(this).alertDao()

        setContent {
            T800Theme {
                val scope = rememberCoroutineScope()
                val snapshot by prefs.snapshotFlow.collectAsState(initial = null)
                val drivingMode by prefs.drivingModeFlow.collectAsState(initial = false)
                val alerts by alertDao.observeRecentAlerts().collectAsState(initial = emptyList())
                var screen by remember { mutableStateOf<AppScreen>(AppScreen.Dashboard) }

                when (val current = screen) {
                    AppScreen.Dashboard -> DashboardScreen(
                        snapshot = snapshot,
                        notificationDenied = notificationDeniedState,
                        drivingMode = drivingMode,
                        onRequestNotificationPermission = { askNotificationPermission() },
                        onOpenSetup = { screen = AppScreen.Setup },
                        onOpenMap = { screen = AppScreen.Map },
                        onOpenIncidents = { screen = AppScreen.Incidents },
                        onRetrySync = {
                            // TODO: Firestore/Cloud Function 수동 동기화 트리거 연결
                        },
                    )
                    AppScreen.Map -> DaeguMapScreen(
                        snapshot = snapshot,
                        onBack = { screen = AppScreen.Dashboard },
                    )
                    AppScreen.Incidents -> IncidentListScreen(
                        alerts = alerts,
                        onSelectAlert = { screen = AppScreen.Detail(it) },
                        onBack = { screen = AppScreen.Dashboard },
                    )
                    is AppScreen.Detail -> AlertDetailScreen(
                        alert = current.alert,
                        onBack = { screen = AppScreen.Incidents },
                    )
                    AppScreen.Setup -> ProfileSetupScreen(
                        initial = null,
                        onSave = { profile ->
                            askNotificationPermission()
                            scope.launch {
                                prefs.saveSnapshot(
                                    RouteDashboardSnapshot(
                                        profileId = profile.profileId,
                                        grade = TrafficGrade.NORMAL,
                                        deltaMin = 0,
                                        routeAEstimatedMin = profile.baselineDurationMin,
                                        routeBEstimatedMin = null,
                                        recommendedRouteType = "PRIMARY_A",
                                        recommendedLeaveAt = profile.departureTime,
                                        summaryOneLine = "${profile.displayArea} 등록 완료 — 첫 수집 대기 중",
                                        apiStatus = "OK",
                                        freshnessMin = 0,
                                        updatedAtLabel = "방금",
                                    )
                                )
                                screen = AppScreen.Dashboard
                            }
                        },
                        onDeleteAllData = {
                            scope.launch {
                                prefs.clearAll()
                                alertDao.clearAll()
                                screen = AppScreen.Dashboard
                            }
                        },
                        onBack = { screen = AppScreen.Dashboard },
                    )
                }
            }
        }
    }

    private fun refreshNotificationPermission() {
        notificationDeniedState = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
        } else {
            false
        }
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestNotificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
