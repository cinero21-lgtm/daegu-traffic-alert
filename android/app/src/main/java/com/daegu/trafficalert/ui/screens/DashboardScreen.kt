package com.daegu.trafficalert.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.daegu.trafficalert.R
import com.daegu.trafficalert.domain.FreshnessState
import com.daegu.trafficalert.domain.RouteDashboardSnapshot
import com.daegu.trafficalert.domain.TrafficGrade
import com.daegu.trafficalert.ui.theme.T800Colors
import com.daegu.trafficalert.ui.theme.T800HudPanel

/**
 * 3초 안에 '오늘 몇 분 일찍 나가야 하는가'를 판단하게 하는 T-800 HUD 홈 대시보드
 */
@Composable
fun DashboardScreen(
    snapshot: RouteDashboardSnapshot?,
    notificationDenied: Boolean,
    drivingMode: Boolean,
    navBusy: Boolean = false,
    navError: String? = null,
    onStartImmediateDrive: (String, String) -> Unit = { _, _ -> },
    onRequestNotificationPermission: () -> Unit,
    onOpenSetup: () -> Unit,
    onOpenMap: () -> Unit,
    onOpenIncidents: () -> Unit,
    onRetrySync: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(T800Colors.BgPrimary)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "T-800 HUD · B${com.daegu.trafficalert.BuildConfig.VERSION_CODE}",
            color = T800Colors.TextMuted,
            style = MaterialTheme.typography.labelMedium,
        )
        QuickNavMiniBar(
            busy = navBusy,
            errorMsg = navError,
            onStartImmediateDrive = onStartImmediateDrive,
            onOpenScheduleSetup = onOpenSetup,
        )

        if (notificationDenied) {
            T800HudPanel(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onRequestNotificationPermission() },
                accentColor = T800Colors.HudDanger,
            ) {
                Text(
                    text = "[알림 꺼짐] 출발 전 경보 수신 불가 — 탭하여 알림 권한 허용",
                    color = T800Colors.HudDanger,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        if (snapshot == null) {
            EmptyRouteState(onOpenSetup = onOpenSetup)
            return@Column
        }

        val accent = T800Colors.colorForGrade(snapshot.grade)
        val gradeSymbol = when (snapshot.grade) {
            TrafficGrade.NORMAL -> "[OK]"
            TrafficGrade.CAUTION -> "[!]"
            TrafficGrade.WARNING -> "[!!]"
            TrafficGrade.DANGER -> "[X]"
        }

        // 상단 T-800 배경 + 어두운 오버레이 분리 + 핵심 3초 판단 숫자
        T800HudPanel(
            modifier = Modifier.fillMaxWidth(),
            accentColor = accent,
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                Image(
                    painter = painterResource(
                        id = if (snapshot.apiStatus == "OUTAGE") R.drawable.state_error_pistons
                        else R.drawable.bg_dashboard_t800
                    ),
                    contentDescription = "T-800 엔도스켈레톤 HUD 배경",
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.CenterEnd,
                    modifier = Modifier
                        .matchParentSize()
                        .background(T800Colors.BgPrimary),
                )
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(T800Colors.BgOverlay),
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "$gradeSymbol ${snapshot.grade.labelKo} · DAEGU COMMUTE",
                            color = accent,
                            style = MaterialTheme.typography.labelMedium,
                        )
                        FreshnessChip(snapshot)
                    }

                    Text(
                        text = if (snapshot.deltaMin > 0) "${snapshot.deltaMin}분 일찍 출발" else "정시 출발",
                        color = accent,
                        fontSize = if (drivingMode) 52.sp else 40.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )

                    Text(
                        text = "출발 권장 ${snapshot.recommendedLeaveAt}  |  예상 ${snapshot.routeAEstimatedMin}분",
                        style = MaterialTheme.typography.headlineMedium,
                        fontSize = if (drivingMode) 22.sp else 18.sp,
                    )

                    Text(
                        text = snapshot.summaryOneLine,
                        style = MaterialTheme.typography.bodyLarge,
                        color = T800Colors.TextPrimary,
                    )
                }
            }
        }

        if (snapshot.apiStatus == "OUTAGE" || snapshot.freshnessState == FreshnessState.STALE) {
            T800HudPanel(
                modifier = Modifier.fillMaxWidth(),
                accentColor = T800Colors.HudDanger,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "데이터 수집 지연 (${snapshot.updatedAtLabel} 마지막 정상)",
                        color = T800Colors.HudDanger,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Button(
                        onClick = onRetrySync,
                        shape = RectangleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = T800Colors.HudDanger),
                    ) {
                        Text("재시도", color = T800Colors.TextPrimary)
                    }
                }
            }
        }

        // 경로 A vs B 비교 패널 (운전 중 단순화 시에도 핵심 수치 유지)
        T800HudPanel(modifier = Modifier.fillMaxWidth(), accentColor = T800Colors.HudCyan) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("경로 A / B 비교", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    RouteCompareCell(
                        title = "주 경로(A)",
                        minutes = snapshot.routeAEstimatedMin,
                        recommended = snapshot.recommendedRouteType == "PRIMARY_A",
                    )
                    RouteCompareCell(
                        title = "우회(B)",
                        minutes = snapshot.routeBEstimatedMin,
                        recommended = snapshot.recommendedRouteType == "ALT_B",
                    )
                }
            }
        }

        if (!drivingMode) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HudActionButton("실시간 지도", Modifier.weight(1f), onOpenMap)
                HudActionButton("돌발 목록", Modifier.weight(1f), onOpenIncidents)
                HudActionButton("예약 출발", Modifier.weight(1f), onOpenSetup)
            }
        } else {
            HudActionButton("실시간 주행 지도 열기", Modifier.fillMaxWidth(), onOpenMap)
        }
    }
}

@Composable
private fun QuickNavMiniBar(
    busy: Boolean,
    errorMsg: String?,
    onStartImmediateDrive: (String, String) -> Unit,
    onOpenScheduleSetup: () -> Unit,
) {
    var originText by remember { mutableStateOf("내 위치") }
    var destText by remember { mutableStateOf("") }
    val quickChips = listOf("엑스코", "동대구역", "성서공단", "칠곡", "수성못")

    T800HudPanel(modifier = Modifier.fillMaxWidth(), accentColor = T800Colors.HudDanger) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "CYBERDYNE T-800 // 바로 운행 타겟 지정",
                    color = T800Colors.HudDanger,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "예약 출발 ▶",
                    color = T800Colors.HudAmber,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.clickable { onOpenScheduleSetup() },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = originText,
                    onValueChange = { originText = it },
                    label = { Text("출발") },
                    singleLine = true,
                    modifier = Modifier.weight(0.38f),
                )
                OutlinedTextField(
                    value = destText,
                    onValueChange = { destText = it },
                    label = { Text("목적지 입력") },
                    singleLine = true,
                    modifier = Modifier.weight(0.62f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                quickChips.forEach { chip ->
                    Text(
                        text = chip,
                        color = if (destText == chip) T800Colors.BgPrimary else T800Colors.HudCyan,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier
                            .background(if (destText == chip) T800Colors.HudCyan else T800Colors.BgPrimary)
                            .border(1.dp, T800Colors.BorderMetal, RectangleShape)
                            .clickable {
                                destText = chip
                                if (!busy) onStartImmediateDrive(originText.ifBlank { "내 위치" }, chip)
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
            }

            Button(
                onClick = {
                    val target = destText.ifBlank { "북구" }
                    onStartImmediateDrive(originText.ifBlank { "내 위치" }, target)
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                shape = RectangleShape,
                colors = ButtonDefaults.buttonColors(containerColor = T800Colors.HudCyan),
            ) {
                Text(
                    text = if (busy) "최단 경로 & 지도 여는 중..." else "바로 운행 시작 (실시간 지도 + 내 위치 + 알림)",
                    color = T800Colors.BgPrimary,
                    fontWeight = FontWeight.Bold,
                )
            }

            if (!errorMsg.isNullOrBlank()) {
                Text(
                    text = "연결 안내: $errorMsg",
                    color = T800Colors.HudAmber,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

@Composable
private fun FreshnessChip(snapshot: RouteDashboardSnapshot) {
    val color = when (snapshot.freshnessState) {
        FreshnessState.FRESH -> T800Colors.HudCyan
        FreshnessState.WARN -> T800Colors.HudAmber
        FreshnessState.STALE -> T800Colors.HudDanger
    }
    Text(
        text = "${snapshot.freshnessMin}분 전 갱신 (${snapshot.updatedAtLabel})",
        color = color,
        style = MaterialTheme.typography.labelMedium,
    )
}

@Composable
private fun RouteCompareCell(title: String, minutes: Int?, recommended: Boolean) {
    val border = if (recommended) T800Colors.HudCyan else T800Colors.BorderMetal
    Column(
        modifier = Modifier
            .border(1.dp, border, RectangleShape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = if (recommended) "$title [추천]" else title,
            color = if (recommended) T800Colors.HudCyan else T800Colors.TextMuted,
            style = MaterialTheme.typography.labelMedium,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (minutes != null) "${minutes}분" else "미등록",
            style = MaterialTheme.typography.headlineMedium,
        )
    }
}

@Composable
private fun EmptyRouteState(onOpenSetup: () -> Unit) {
    T800HudPanel(modifier = Modifier.fillMaxWidth(), accentColor = T800Colors.HudCyan) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Image(
                painter = painterResource(id = R.drawable.card_normal_hud),
                contentDescription = "대기 상태 T-800 엔도스켈레톤 HUD",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(T800Colors.BgPrimary),
            )
            Text("주 이용 경로(범어동 ⇄ 북구)를 설정하세요", style = MaterialTheme.typography.headlineMedium)
            Text(
                "상세 집/회사 주소 입력 없이 오전 범어동→북구, 오후 북구→범어동 경로를 1-탭으로 등록합니다.",
                style = MaterialTheme.typography.bodyLarge,
                color = T800Colors.TextMuted,
            )
            Button(
                onClick = onOpenSetup,
                shape = RectangleShape,
                colors = ButtonDefaults.buttonColors(containerColor = T800Colors.HudCyan),
            ) {
                Text("출퇴근 경로 설정 시작", color = T800Colors.BgPrimary, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun HudActionButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier,
        shape = RectangleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = T800Colors.BgPanel,
            contentColor = T800Colors.HudCyan,
        ),
    ) {
        Text(label, fontWeight = FontWeight.Bold)
    }
}
