package com.daegu.trafficalert.ui.screens

import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.daegu.trafficalert.data.TrafficBreakingNewsFetcher
import com.daegu.trafficalert.domain.CommuteProfile
import com.daegu.trafficalert.domain.DaeguRoutePresets
import com.daegu.trafficalert.domain.DepartureCalculator
import com.daegu.trafficalert.domain.NotificationPolicy
import com.daegu.trafficalert.ui.theme.T800Colors
import com.daegu.trafficalert.ui.theme.T800HudPanel
import java.util.Calendar

/**
 * 즉시 운행 vs 직관적 예약 출발 설정(원터치 시간 프리셋, +/-10분 스텝퍼, 요일 토글) 화면.
 */
/** HH:mm 입력만 허용 (잘못된 값이 "00:00" 으로 조용히 해석되는 것을 막는다) */
private fun sanitizeHmInput(raw: String): String =
    raw.filter { it.isDigit() || it == ':' }.take(5)

/**
 * 네트워크 보안 설정(network_security_config.xml) 이 평문 HTTP 를 허용하는 호스트는
 * 10.0.2.2 / 127.0.0.1 / localhost 뿐이다. 그 외 http:// 주소는 통신이 차단된다.
 */
private fun isCleartextBlocked(url: String): Boolean {
    val trimmed = url.trim()
    if (!trimmed.startsWith("http://")) return false
    val host = trimmed.removePrefix("http://").substringBefore('/').substringBefore(':').trim()
    return host.isNotEmpty() && host !in setOf("10.0.2.2", "127.0.0.1", "localhost")
}

@Composable
fun ProfileSetupScreen(
    initial: CommuteProfile?,
    hasItsKey: Boolean = false,
    hasGoogleMapsKey: Boolean = false,
    initialServerUrl: String = "",
    initialNotificationPolicy: NotificationPolicy = NotificationPolicy(),
    onSaveNotificationPolicy: (NotificationPolicy) -> Unit = {},
    onSaveOutdoorConfig: (String, String, String) -> Unit = { _, _, _ -> },
    onSave: (CommuteProfile) -> Unit,
    onDeleteAllData: () -> Unit,
    onBack: () -> Unit,
) {
    var watchMode by remember { mutableStateOf(initial?.watchMode ?: "SCHEDULED") }
    var displayArea by remember { mutableStateOf(initial?.displayArea ?: DaeguRoutePresets.presets.first().label) }
    var departureTime by remember { mutableStateOf(initial?.departureTime ?: DaeguRoutePresets.presets.first().departureTime) }
    var baselineMin by remember { mutableStateOf((initial?.baselineDurationMin ?: DaeguRoutePresets.presets.first().baselineMin).toString()) }
    var thresholdMin by remember { mutableStateOf((initial?.alertThresholdMin ?: 5).toString()) }
    var activeDays by remember { mutableStateOf(initial?.activeDays ?: listOf(1, 2, 3, 4, 5, 6, 7)) }
    var quietMode by remember { mutableStateOf(initial?.quietModeEnabled ?: false) }
    var notifEnabled by remember(initialNotificationPolicy) { mutableStateOf(initialNotificationPolicy.enabled) }
    var notifMode by remember(initialNotificationPolicy) { mutableStateOf(initialNotificationPolicy.scheduleMode) }
    var notifStartHm by remember(initialNotificationPolicy) { mutableStateOf(initialNotificationPolicy.startHm) }
    var notifEndHm by remember(initialNotificationPolicy) { mutableStateOf(initialNotificationPolicy.endHm) }
    var allowCongestion by remember(initialNotificationPolicy) { mutableStateOf(initialNotificationPolicy.allowCongestion) }
    var allowSurge by remember(initialNotificationPolicy) { mutableStateOf(initialNotificationPolicy.allowSurge) }
    var allowConstruction by remember(initialNotificationPolicy) { mutableStateOf(initialNotificationPolicy.allowConstruction) }
    var allowAnomaly by remember(initialNotificationPolicy) { mutableStateOf(initialNotificationPolicy.allowAnomaly) }
    var allowEvent by remember(initialNotificationPolicy) { mutableStateOf(initialNotificationPolicy.allowEvent) }
    var notifSavedNote by remember { mutableStateOf(false) }
    var itsKeyInput by remember { mutableStateOf("") }
    var googleKeyInput by remember { mutableStateOf("") }
    var serverUrlInput by remember { mutableStateOf(initialServerUrl) }
    var configSavedNote by remember { mutableStateOf(false) }

    val baseDur = baselineMin.toIntOrNull() ?: 35
    val computedArrival = remember(departureTime, baseDur) {
        val depTotal = DepartureCalculator.parseHmToMinutes(departureTime)
        DepartureCalculator.formatMinutesToHm(depTotal + baseDur + 5)
    }

    fun shiftDeparture(deltaMin: Int) {
        val cur = DepartureCalculator.parseHmToMinutes(departureTime)
        departureTime = DepartureCalculator.formatMinutesToHm(cur + deltaMin)
    }

    fun setOffsetFromNow(offsetMin: Int) {
        val cal = Calendar.getInstance()
        cal.add(Calendar.MINUTE, offsetMin)
        val hh = cal.get(Calendar.HOUR_OF_DAY).toString().padStart(2, '0')
        val mm = cal.get(Calendar.MINUTE).toString().padStart(2, '0')
        departureTime = "$hh:$mm"
    }

    val dayLabels = listOf(1 to "월", 2 to "화", 3 to "수", 4 to "목", 5 to "금", 6 to "토", 7 to "일")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(T800Colors.BgPrimary)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("출발 예약 · 운행 설정", style = MaterialTheme.typography.headlineMedium)
            HudActionButton("닫기", onClick = onBack)
        }

        val ctx = LocalContext.current
        var breakingNewsEnabled by remember { mutableStateOf(TrafficBreakingNewsFetcher.isEnabled(ctx)) }
        T800HudPanel(modifier = Modifier.fillMaxWidth(), accentColor = T800Colors.HudAmber) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = "실시간 교통 속보 뉴스 아나운서",
                        color = T800Colors.TextPrimary,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "5분 이상 이동 중 최근 45분 이내 대구·주행도로 교통 속보를 1회 음성 안내",
                        color = T800Colors.TextMuted,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                Switch(
                    checked = breakingNewsEnabled,
                    onCheckedChange = { checked ->
                        breakingNewsEnabled = checked
                        TrafficBreakingNewsFetcher.setEnabled(ctx, checked)
                    },
                )
            }
        }

        val pm = remember { ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager }
        val isBatteryUnrestricted = remember {
            pm?.isIgnoringBatteryOptimizations(ctx.packageName) ?: false
        }
        T800HudPanel(modifier = Modifier.fillMaxWidth(), accentColor = if (isBatteryUnrestricted) T800Colors.HudCyan else T800Colors.HudDanger) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = if (isBatteryUnrestricted) "백그라운드 배터리: 제한 없음(정상)" else "백그라운드 배터리 최적화 해제 필요",
                        color = T800Colors.TextPrimary,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "삼성 갤럭시 화면 꺼짐 중 관제 끊김 방지 (주차 15분 시 자동 절전 종료)",
                        color = T800Colors.TextMuted,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                HudActionButton(
                    label = "설정 열기",
                    onClick = {
                        runCatching {
                            ctx.startActivity(
                                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    },
                )
            }
        }

        // 모드 선택 (바로 운행 vs 예약 출발)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HudActionButton(
                label = if (watchMode == "IMMEDIATE") "[*] 바로 운행 (시간 없음)" else "바로 운행 (시간 없음)",
                modifier = Modifier.weight(1f),
                onClick = { watchMode = "IMMEDIATE" },
            )
            HudActionButton(
                label = if (watchMode == "SCHEDULED") "[*] 예약 출발 설정" else "예약 출발 설정",
                modifier = Modifier.weight(1f),
                onClick = { watchMode = "SCHEDULED" },
            )
        }

        T800HudPanel(modifier = Modifier.fillMaxWidth(), accentColor = T800Colors.HudCyan) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (watchMode == "IMMEDIATE") {
                        "바로 운행: 출발 시각을 정하지 않고 즉시 경로 정체·돌발 감시 및 실시간 푸시 알림을 시작합니다."
                    } else {
                        "예약 출발: 출발 시각만 고르면 도착 예상과 출발 60·30·10분 전 + 돌발 알림을 자동 계산합니다."
                    },
                    color = T800Colors.TextMuted,
                    style = MaterialTheme.typography.labelMedium,
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DaeguRoutePresets.presets.forEach { preset ->
                        HudActionButton(
                            label = if (displayArea == preset.label) "[*] ${preset.label.take(8)}" else preset.label.take(8),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                displayArea = preset.label
                                baselineMin = preset.baselineMin.toString()
                                departureTime = preset.departureTime
                            },
                        )
                    }
                }

                OutlinedTextField(
                    value = displayArea,
                    onValueChange = { displayArea = it },
                    label = { Text("이동 경로 요약 (예: 범어동 → 대구 북구)") },
                    modifier = Modifier.fillMaxWidth(),
                )

                if (watchMode == "SCHEDULED") {
                    Text(
                        text = "빠른 출발 시각 선택",
                        color = T800Colors.HudCyan,
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val quickTimes = listOf(
                            "+15분" to { setOffsetFromNow(15) },
                            "+30분" to { setOffsetFromNow(30) },
                            "+1시간" to { setOffsetFromNow(60) },
                            "07:40" to { departureTime = "07:40" },
                            "18:10" to { departureTime = "18:10" },
                        )
                        quickTimes.forEach { (label, action) ->
                            Text(
                                text = label,
                                color = T800Colors.HudCyan,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier
                                    .background(T800Colors.BgPrimary)
                                    .border(1.dp, T800Colors.BorderMetal, RectangleShape)
                                    .clickable { action() }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HudActionButton("-10분", Modifier.weight(0.28f)) { shiftDeparture(-10) }
                        OutlinedTextField(
                            value = departureTime,
                            // [견고성] 잘못된 값이 조용히 "00:00" 으로 해석되지 않도록 HH:mm 만 허용한다
                            onValueChange = { departureTime = sanitizeHmInput(it) },
                            label = { Text("출발 시각 (예상 도착 $computedArrival)") },
                            singleLine = true,
                            modifier = Modifier.weight(0.44f),
                        )
                        HudActionButton("+10분", Modifier.weight(0.28f)) { shiftDeparture(10) }
                    }

                    Text(
                        text = "반복 요일 선택",
                        color = T800Colors.TextMuted,
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        dayLabels.forEach { (dayNum, dayKo) ->
                            val selected = activeDays.contains(dayNum)
                            Text(
                                text = dayKo,
                                color = if (selected) T800Colors.BgPrimary else T800Colors.TextMuted,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier
                                    .weight(1f)
                                    .background(if (selected) T800Colors.HudCyan else T800Colors.BgPrimary)
                                    .border(1.dp, if (selected) T800Colors.HudCyan else T800Colors.BorderMetal, RectangleShape)
                                    .clickable {
                                        activeDays = if (selected && activeDays.size > 1) {
                                            activeDays.filterNot { it == dayNum }
                                        } else if (!selected) {
                                            (activeDays + dayNum).sorted()
                                        } else {
                                            activeDays
                                        }
                                    }
                                    .padding(vertical = 8.dp),
                            )
                        }
                    }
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
                val cleanDep = departureTime.ifBlank { "07:40" }
                onSave(
                    CommuteProfile(
                        profileId = initial?.profileId ?: "p_default",
                        label = if (watchMode == "IMMEDIATE") "바로 운행 ($displayArea)" else "예약 출발 ($displayArea)",
                        displayArea = displayArea,
                        activeDays = activeDays,
                        departureTime = cleanDep,
                        targetArrivalTime = computedArrival,
                        baselineDurationMin = baseDur,
                        alertThresholdMin = thresholdMin.toIntOrNull() ?: 5,
                        quietModeEnabled = quietMode,
                        watchMode = watchMode,
                        activeNavigation = watchMode == "IMMEDIATE",
                    )
                )
            },
            modifier = Modifier.fillMaxWidth(),
            shape = RectangleShape,
            colors = ButtonDefaults.buttonColors(containerColor = T800Colors.HudCyan),
        ) {
            Text(
                text = if (watchMode == "IMMEDIATE") "바로 운행 감시 저장" else "예약 출발 저장 (${departureTime} 출발)",
                color = T800Colors.BgPrimary,
                fontWeight = FontWeight.Bold,
            )
        }

        T800HudPanel(modifier = Modifier.fillMaxWidth(), accentColor = T800Colors.HudDanger) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "실시간 알림 켜기/끄기 · 허용/거절 시간대",
                        color = T800Colors.HudDanger,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Switch(checked = notifEnabled, onCheckedChange = { notifEnabled = it; notifSavedNote = false })
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("ALWAYS" to "항상 받기", "ALLOW_WINDOW" to "허용 시간만", "BLOCK_WINDOW" to "거절(방해금지)").forEach { (code, label) ->
                        val active = notifMode == code
                        Text(
                            text = label,
                            color = if (active) T800Colors.BgPrimary else T800Colors.TextPrimary,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier
                                .weight(1f)
                                .background(if (active) T800Colors.HudCyan else T800Colors.BgPrimary)
                                .border(1.dp, if (active) T800Colors.HudCyan else T800Colors.BorderMetal, RectangleShape)
                                .clickable { notifMode = code; notifSavedNote = false }
                                .padding(horizontal = 6.dp, vertical = 7.dp),
                        )
                    }
                }
                if (notifMode != "ALWAYS") {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = notifStartHm,
                            onValueChange = { notifStartHm = sanitizeHmInput(it); notifSavedNote = false },
                            label = { Text("시작(HH:mm)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = notifEndHm,
                            onValueChange = { notifEndHm = sanitizeHmInput(it); notifSavedNote = false },
                            label = { Text("종료(HH:mm)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            Triple("출퇴근", "06:30", "20:30"),
                            Triple("주간만", "07:00", "22:00"),
                            Triple("야간거절", "22:00", "07:00"),
                        ).forEach { (title, s, e) ->
                            Text(
                                text = "$title($s~$e)",
                                color = T800Colors.HudAmber,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier
                                    .border(1.dp, T800Colors.BorderMetal, RectangleShape)
                                    .clickable {
                                        notifStartHm = s
                                        notifEndHm = e
                                        notifMode = if (title == "야간거절") "BLOCK_WINDOW" else "ALLOW_WINDOW"
                                        notifSavedNote = false
                                    }
                                    .padding(horizontal = 6.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
                Text("수신할 실시간 이벤트 유형", color = T800Colors.TextMuted, style = MaterialTheme.typography.labelMedium)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        Triple("정체·지체", allowCongestion) { v: Boolean -> allowCongestion = v },
                        Triple("교통량급증", allowSurge) { v: Boolean -> allowSurge = v },
                        Triple("도로공사", allowConstruction) { v: Boolean -> allowConstruction = v },
                    ).forEach { (label, checked, setter) ->
                        Text(
                            text = if (checked) "✓ $label" else label,
                            color = if (checked) T800Colors.BgPrimary else T800Colors.TextMuted,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier
                                .weight(1f)
                                .background(if (checked) T800Colors.HudCyan else T800Colors.BgPrimary)
                                .border(1.dp, T800Colors.BorderMetal, RectangleShape)
                                .clickable { setter(!checked); notifSavedNote = false }
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                        )
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        Triple("사고·이상상황", allowAnomaly) { v: Boolean -> allowAnomaly = v },
                        Triple("행사·이벤트", allowEvent) { v: Boolean -> allowEvent = v },
                    ).forEach { (label, checked, setter) ->
                        Text(
                            text = if (checked) "✓ $label" else label,
                            color = if (checked) T800Colors.BgPrimary else T800Colors.TextMuted,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier
                                .weight(1f)
                                .background(if (checked) T800Colors.HudCyan else T800Colors.BgPrimary)
                                .border(1.dp, T800Colors.BorderMetal, RectangleShape)
                                .clickable { setter(!checked); notifSavedNote = false }
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                        )
                    }
                }
                Button(
                    onClick = {
                        onSaveNotificationPolicy(
                            NotificationPolicy(
                                enabled = notifEnabled,
                                scheduleMode = notifMode,
                                startHm = notifStartHm.trim().ifBlank { "07:00" },
                                endHm = notifEndHm.trim().ifBlank { "22:00" },
                                allowCongestion = allowCongestion,
                                allowSurge = allowSurge,
                                allowConstruction = allowConstruction,
                                allowAnomaly = allowAnomaly,
                                allowEvent = allowEvent,
                            )
                        )
                        notifSavedNote = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RectangleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = T800Colors.HudCyan),
                ) {
                    Text(
                        text = if (notifSavedNote) "알림 ON/OFF · 시간·유형 저장 완료" else "알림 설정 저장",
                        color = T800Colors.BgPrimary,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }

        T800HudPanel(modifier = Modifier.fillMaxWidth(), accentColor = T800Colors.BorderMetal) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "실외 단독 데이터 · API 연결 설정",
                    color = T800Colors.HudCyan,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "현재 상태: ITS 키 ${if (hasItsKey) "[연결됨]" else "[미입력]"} · Google Maps 키 ${if (hasGoogleMapsKey) "[연결됨]" else "[선택]"}",
                    color = if (hasItsKey) T800Colors.HudCyan else T800Colors.HudAmber,
                    style = MaterialTheme.typography.labelMedium,
                )
                OutlinedTextField(
                    value = itsKeyInput,
                    onValueChange = { itsKeyInput = it },
                    label = { Text("ITS 국가교통정보센터 API 키 (변경 시에만 입력)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = googleKeyInput,
                    onValueChange = { googleKeyInput = it },
                    label = { Text("Google Maps API 키 (선택 · 실시간 정체 직접 반영)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = serverUrlInput,
                    onValueChange = { serverUrlInput = it },
                    label = { Text("원격 서버 주소 (비우면 폰 단독 실외 모드 동작)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (isCleartextBlocked(serverUrlInput)) {
                    Text(
                        text = "http:// 주소는 앱 보안 설정(평문 전송 차단)으로 통신이 거부됩니다. https:// 또는 10.0.2.2 / localhost 를 사용하세요.",
                        color = T800Colors.HudAmber,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                Button(
                    onClick = {
                        onSaveOutdoorConfig(itsKeyInput, googleKeyInput, serverUrlInput)
                        configSavedNote = true
                        itsKeyInput = ""
                        googleKeyInput = ""
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RectangleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = T800Colors.BgPanel),
                ) {
                    Text(
                        text = if (configSavedNote) "실외 API/서버 설정 저장 완료" else "실외 API/서버 설정 저장",
                        color = T800Colors.HudCyan,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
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
