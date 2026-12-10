package com.daegu.trafficalert.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.daegu.trafficalert.domain.CommuteProfile
import com.daegu.trafficalert.domain.DaeguRoutePresets
import com.daegu.trafficalert.ui.theme.T800Colors
import com.daegu.trafficalert.ui.theme.T800HudPanel

/**
 * 2분 이내 초기 설정 완료 및 개인정보(상세 주소 미저장) 삭제를 지원하는 프로필 설정 화면
 */
@Composable
fun ProfileSetupScreen(
    initial: CommuteProfile?,
    onSave: (CommuteProfile) -> Unit,
    onDeleteAllData: () -> Unit,
    onBack: () -> Unit,
) {
    var displayArea by remember { mutableStateOf(initial?.displayArea ?: DaeguRoutePresets.presets.first().label) }
    var departureTime by remember { mutableStateOf(initial?.departureTime ?: DaeguRoutePresets.presets.first().departureTime) }
    var targetArrival by remember { mutableStateOf(initial?.targetArrivalTime ?: DaeguRoutePresets.presets.first().targetArrivalTime) }
    var baselineMin by remember { mutableStateOf((initial?.baselineDurationMin ?: DaeguRoutePresets.presets.first().baselineMin).toString()) }
    var thresholdMin by remember { mutableStateOf((initial?.alertThresholdMin ?: 5).toString()) }
    var quietMode by remember { mutableStateOf(initial?.quietModeEnabled ?: false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(T800Colors.BgPrimary)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("출퇴근 프로필 설정", style = MaterialTheme.typography.headlineMedium)
            HudActionButton("닫기", onClick = onBack)
        }

        T800HudPanel(modifier = Modifier.fillMaxWidth(), accentColor = T800Colors.HudCyan) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "개인정보 보호: 정확한 집/회사 주소 대신 구·간선도로 라벨만 저장합니다.",
                    color = T800Colors.TextMuted,
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DaeguRoutePresets.presets.forEach { preset ->
                        HudActionButton(
                            label = if (displayArea == preset.label) "[*] ${preset.label.take(7)}" else preset.label.take(7),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                displayArea = preset.label
                                baselineMin = preset.baselineMin.toString()
                                departureTime = preset.departureTime
                                targetArrival = preset.targetArrivalTime
                            },
                        )
                    }
                }
                OutlinedTextField(
                    value = displayArea,
                    onValueChange = { displayArea = it },
                    label = { Text("구간 요약 (예: 수성구 → 달서구)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = departureTime,
                        onValueChange = { departureTime = it },
                        label = { Text("출발 시각(HH:MM)") },
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = targetArrival,
                        onValueChange = { targetArrival = it },
                        label = { Text("도착 희망(HH:MM)") },
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = baselineMin,
                        onValueChange = { baselineMin = it.filter(Char::isDigit) },
                        label = { Text("평소 소요(분)") },
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = thresholdMin,
                        onValueChange = { thresholdMin = it.filter(Char::isDigit) },
                        label = { Text("알림 기준(+분)") },
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("조용한 시간/휴일 (위험 등급만 통과)", style = MaterialTheme.typography.bodyLarge)
                    Switch(checked = quietMode, onCheckedChange = { quietMode = it })
                }
            }
        }

        Button(
            onClick = {
                onSave(
                    CommuteProfile(
                        profileId = initial?.profileId ?: "p_default",
                        label = "출근 ($displayArea)",
                        displayArea = displayArea,
                        activeDays = listOf(1, 2, 3, 4, 5),
                        departureTime = departureTime.ifBlank { "07:40" },
                        targetArrivalTime = targetArrival.ifBlank { "08:25" },
                        baselineDurationMin = baselineMin.toIntOrNull() ?: 40,
                        alertThresholdMin = thresholdMin.toIntOrNull() ?: 5,
                        quietModeEnabled = quietMode,
                    )
                )
            },
            modifier = Modifier.fillMaxWidth(),
            shape = RectangleShape,
            colors = ButtonDefaults.buttonColors(containerColor = T800Colors.HudCyan),
        ) {
            Text("저장 및 서버 동기화", color = T800Colors.BgPrimary, fontWeight = FontWeight.Bold)
        }

        Button(
            onClick = onDeleteAllData,
            modifier = Modifier.fillMaxWidth(),
            shape = RectangleShape,
            colors = ButtonDefaults.buttonColors(containerColor = T800Colors.HudDanger),
        ) {
            Text("내 경로·알림 이력 완전 삭제", color = T800Colors.TextPrimary, fontWeight = FontWeight.Bold)
        }
    }
}
