package com.daegu.trafficalert.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.daegu.trafficalert.data.ControlDecisionLogEntity
import com.daegu.trafficalert.data.RouteProfileEntity
import com.daegu.trafficalert.ui.theme.T800Colors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ControlBlackboxDialog(
    logs: List<ControlDecisionLogEntity>,
    onDismiss: () -> Unit,
) {
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.KOREA) }
    HudSheet(
        title = "관제 블랙박스 · 최근 ${logs.size.coerceAtMost(30)}건",
        accent = T800Colors.HudCyan,
        onDismiss = onDismiss,
    ) {
        if (logs.isEmpty()) {
            Text(
                text = "아직 기록된 판정이 없습니다. 주행 관제를 시작하면 정체 진입·오탐 폐기가 여기에 남습니다.",
                color = T800Colors.TextMuted,
                fontSize = 12.sp,
            )
        }
        logs.forEach { row ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF101820))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "${timeFormat.format(Date(row.recordedAtMs))}  ${row.ruleTagKo}",
                    color = T800Colors.HudCyan,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "${row.roadName} · 전방 ${row.forwardLinkCount}링크 · 공간평균 ${row.spaceMeanSpeedKmh ?: "--"}km/h",
                    color = T800Colors.TextPrimary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = row.decisionReason,
                    color = T800Colors.TextMuted,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun LearnedRouteManagerDialog(
    profiles: List<RouteProfileEntity>,
    onDismiss: () -> Unit,
    onRename: (String, String) -> Unit,
    onPin: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    HudSheet(
        title = "5일 학습 노선",
        accent = Color(0xFFFFD54F),
        onDismiss = onDismiss,
    ) {
        if (profiles.isEmpty()) {
            Text(
                text = "학습된 노선이 없습니다. 출퇴근을 반복하면 N/5일과 왕복 여부가 여기에 쌓입니다.",
                color = T800Colors.TextMuted,
                fontSize = 12.sp,
            )
        }
        profiles.forEach { profile ->
            key(profile.routeId) {
            var name by remember(profile.routeId, profile.displayName) { mutableStateOf(profile.displayName) }
            val days = profile.distinctDays.coerceAtMost(5)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF101820))
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "${profile.status} · ${days}/5일 · ${if (profile.hasRoundTrip) "왕복" else "편도"} · 방문 ${profile.visitCount}",
                    color = Color(0xFFFFD54F),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    singleLine = true,
                    label = { Text("노선 이름") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SheetAction("이름저장") { onRename(profile.routeId, name) }
                    SheetAction("즉시확정") { onPin(profile.routeId) }
                    SheetAction("삭제", danger = true) { onDelete(profile.routeId) }
                }
            }
            }
        }
    }
}

@Composable
private fun SheetAction(label: String, danger: Boolean = false, onClick: () -> Unit) {
    Text(
        text = label,
        color = if (danger) T800Colors.HudDanger else T800Colors.BgPrimary,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (danger) Color(0xFF1E293B) else T800Colors.HudCyan)
            .border(1.dp, if (danger) T800Colors.HudDanger else T800Colors.HudCyan, RoundedCornerShape(8.dp))
            .semantics { role = Role.Button }
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    )
}

@Composable
private fun HudSheet(
    title: String,
    accent: Color,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFA090D16))
                .border(1.5.dp, accent, RoundedCornerShape(14.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = title, color = accent, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                Text(
                    text = "닫기",
                    color = T800Colors.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics { role = Role.Button }
                        .clickable(onClick = onDismiss)
                        .padding(8.dp),
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = { content() },
            )
        }
    }
}
