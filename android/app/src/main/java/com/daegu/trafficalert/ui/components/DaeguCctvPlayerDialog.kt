package com.daegu.trafficalert.ui.components

import android.content.Intent
import android.net.Uri
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.daegu.trafficalert.domain.MatchedCctv
import com.daegu.trafficalert.ui.theme.T800Colors

/**
 * 대구광역시 교통관리시스템(ATMS) 공식 공개 CCTV 실시간 HLS(.m3u8) 네이티브 뷰어 다이얼로그.
 * WebView를 사용하지 않고 Android 네이티브 VideoView(SurfaceView)로 직접 재생한다.
 */
@Composable
fun DaeguCctvPlayerDialog(
    pinTitle: String,
    matchedCctvs: List<MatchedCctv>,
    onDismiss: () -> Unit,
) {
    if (matchedCctvs.isEmpty()) return
    val context = LocalContext.current
    var selectedIdx by remember(matchedCctvs) { mutableIntStateOf(0) }
    val current = matchedCctvs.getOrElse(selectedIdx) { matchedCctvs.first() }
    var statusText by remember(current.node.streamUrl) { mutableStateOf("실시간 CCTV 영상 연결 중...") }
    var hasError by remember(current.node.streamUrl) { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
                .background(Color(0xFA090D14))
                .border(2.dp, T800Colors.HudCyan, RectangleShape)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "📹 실시간 CCTV · ${current.node.name} (${current.distanceKm}km)",
                        color = T800Colors.HudCyan,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        text = "연결 지점: $pinTitle · CH${current.node.channel}",
                        color = T800Colors.TextMuted,
                        fontSize = 10.sp,
                    )
                }
                Text(
                    text = "✕ 닫기",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .background(Color(0xFF1E293B))
                        .border(1.dp, T800Colors.BorderMetal, RectangleShape)
                        .clickable { onDismiss() }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }

            // 인근 CCTV 2~3대 전환 칩
            if (matchedCctvs.size > 1) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    matchedCctvs.forEachIndexed { idx, item ->
                        val active = idx == selectedIdx
                        Text(
                            text = "${item.node.name} (${item.distanceKm}km)",
                            color = if (active) T800Colors.BgPrimary else T800Colors.HudCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .background(if (active) T800Colors.HudCyan else Color(0xFF0E141D))
                                .border(1.dp, T800Colors.HudCyan, RectangleShape)
                                .clickable { selectedIdx = idx }
                                .padding(horizontal = 7.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            // 네이티브 HLS VideoView 영역
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(235.dp)
                    .background(Color.Black)
                    .border(1.dp, T800Colors.BorderMetal, RectangleShape),
                contentAlignment = Alignment.Center,
            ) {
                key(current.node.streamUrl) {
                    AndroidView(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(235.dp),
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                val headers = mapOf(
                                    "Referer" to "https://car.daegu.go.kr/",
                                    "User-Agent" to "Mozilla/5.0 (Linux; Android 14)",
                                )
                                setOnPreparedListener { mp ->
                                    runCatching { mp.setVolume(0f, 0f) }
                                    mp.isLooping = true
                                    statusText = "● LIVE · 대구교통센터 ATMS 실시간"
                                    hasError = false
                                    start()
                                }
                                setOnErrorListener { _, what, extra ->
                                    hasError = true
                                    statusText = "영상 스트림 지연/점검 (코드 $what/$extra) — 브라우저 열기 이용 가능"
                                    true
                                }
                                runCatching {
                                    setVideoURI(Uri.parse(current.node.streamUrl), headers)
                                    requestFocus()
                                    start()
                                }.onFailure {
                                    hasError = true
                                    statusText = "스트림 연결 실패 — 아래 브라우저 보기를 눌러 주세요"
                                }
                            }
                        },
                        onRelease = { view ->
                            runCatching { view.stopPlayback() }
                        },
                    )
                }

                // 상단 상태 오버레이
                Text(
                    text = statusText,
                    color = if (hasError) Color(0xFFFFD54F) else Color(0xFF00E676),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .background(Color(0xCC09090B))
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "출처: 대구광역시 ATMS 공개 CCTV",
                    color = T800Colors.TextMuted,
                    fontSize = 10.sp,
                )
                Text(
                    text = "🌐 공식 뷰어 열기",
                    color = T800Colors.BgPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .background(Color(0xFFFFD54F))
                        .clickable {
                            runCatching {
                                val target = current.node.viewerUrl.ifBlank { current.node.streamUrl }
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)))
                            }
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}
