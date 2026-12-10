package com.daegu.trafficalert.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.daegu.trafficalert.R
import com.daegu.trafficalert.data.CachedAlertEntity
import com.daegu.trafficalert.domain.TrafficGrade
import com.daegu.trafficalert.navigation.NaviLauncher
import com.daegu.trafficalert.ui.theme.T800Colors
import com.daegu.trafficalert.ui.theme.T800HudPanel

@Composable
fun IncidentListScreen(
    alerts: List<CachedAlertEntity>,
    onSelectAlert: (CachedAlertEntity) -> Unit,
    onBack: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(T800Colors.BgPrimary)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("내 경로 돌발·알림 이력", style = MaterialTheme.typography.headlineMedium)
            HudActionButton("대시보드", onClick = onBack)
        }

        if (alerts.isEmpty()) {
            T800HudPanel(modifier = Modifier.fillMaxWidth(), accentColor = T800Colors.HudCyan) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Image(
                        painter = painterResource(id = R.drawable.card_normal_hud),
                        contentDescription = "정상 상태 T-800 청록 HUD",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp),
                    )
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(T800Colors.BgOverlay),
                    )
                    Text(
                        text = "내 경로 반경 300m 내 활성 돌발이 없습니다.",
                        modifier = Modifier.padding(12.dp),
                        color = T800Colors.HudCyan,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
            return@Column
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(alerts, key = { it.alertKey }) { item ->
                val grade = TrafficGrade.fromRaw(item.grade)
                val accent = T800Colors.colorForGrade(grade)
                T800HudPanel(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectAlert(item) },
                    accentColor = accent,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (grade == TrafficGrade.DANGER || grade == TrafficGrade.WARNING) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(72.dp),
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.card_danger_eye),
                                    contentDescription = "T-800 적색 광학 센서 클로즈업",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.matchParentSize(),
                                )
                                Box(
                                    modifier = Modifier
                                        .matchParentSize()
                                        .background(T800Colors.BgOverlay),
                                )
                            }
                        }
                        Text(
                            text = "[${grade.labelKo}] ${item.incidentLocation ?: "출퇴근 경로"} · ${item.evaluatedAt}",
                            color = accent,
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Text(item.messageOneLine, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}

@Composable
fun AlertDetailScreen(
    alert: CachedAlertEntity,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val grade = TrafficGrade.fromRaw(alert.grade)
    val accent = T800Colors.colorForGrade(grade)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(T800Colors.BgPrimary)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("돌발 상세 & 우회 연결", style = MaterialTheme.typography.headlineMedium)
            HudActionButton("뒤로", onClick = onBack)
        }

        T800HudPanel(modifier = Modifier.fillMaxWidth(), accentColor = accent) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "${grade.labelKo} · 권장 출발 ${alert.recommendedLeaveAt}",
                    color = accent,
                    style = MaterialTheme.typography.headlineMedium,
                )
                Text(alert.messageOneLine, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = "권장 경로: ${if (alert.recommendedRouteType == "ALT_B") "우회 경로(B)" else "주 경로(A)"}",
                    color = T800Colors.TextMuted,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }

        Button(
            onClick = {
                NaviLauncher.launchExternalNavigation(
                    context = context,
                    destinationLabel = alert.incidentLocation ?: "대구 출퇴근 경로",
                    lat = alert.incidentLat,
                    lng = alert.incidentLng,
                )
            },
            modifier = Modifier.fillMaxWidth(),
            shape = RectangleShape,
            colors = ButtonDefaults.buttonColors(containerColor = T800Colors.HudCyan),
        ) {
            Text("기존 내비 앱으로 길찾기", color = T800Colors.BgPrimary, fontWeight = FontWeight.Bold)
        }
    }
}
