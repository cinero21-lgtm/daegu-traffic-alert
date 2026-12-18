package com.daegu.trafficalert.ui.components

import android.content.Intent
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.widget.Toast
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.positionChanged
import kotlin.math.abs
import kotlin.math.hypot
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.daegu.trafficalert.domain.MatchedCctv
import com.daegu.trafficalert.ui.theme.T800Colors

/**
 * 대구광역시 ATMS & 국가교통정보센터 ITS 공개 CCTV 실시간 HLS(.m3u8) 네이티브 뷰어 다이얼로그.
 * - SurfaceView(VideoView) 대신 TextureView + MediaPlayer를 사용해 두 손가락 핀치 줌(1.0x~5.0x)과
 *   확대 상태 드래그 이동을 60fps 하드웨어 가속으로 깔끔하게 클리핑·렌더링한다.
 * - 로딩 스피너 · 재시도([↻ 재시도]) · 재생 실패 안내 · 공식 뷰어 열기 지원
 * - 앱 백그라운드 전환(ON_PAUSE/ON_STOP) 및 팝업 닫기 시 MediaPlayer·Surface 즉시 해제
 */
@Composable
fun DaeguCctvPlayerDialog(
    pinTitle: String,
    matchedCctvs: List<MatchedCctv>,
    /** 목록에서 사용자가 직접 고른 카메라부터 재생(기본 0) */
    initialIndex: Int = 0,
    /** 정차 중 전방 미니 프리뷰. 영상 높이를 줄이고 제목에 정차 안내를 붙인다. */
    compact: Boolean = false,
    onDismiss: () -> Unit,
) {
    if (matchedCctvs.isEmpty()) return
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var selectedIdx by remember(matchedCctvs) { mutableIntStateOf(initialIndex.coerceIn(0, maxOf(0, matchedCctvs.lastIndex))) }
    var retrySeq by remember { mutableIntStateOf(0) }
    val current = matchedCctvs.getOrElse(selectedIdx) { matchedCctvs.first() }
    var isLoading by remember(current.node.streamUrl, retrySeq) { mutableStateOf(true) }
    var statusText by remember(current.node.streamUrl, retrySeq) { mutableStateOf("실시간 CCTV 영상 연결 중...") }
    var hasError by remember(current.node.streamUrl, retrySeq) { mutableStateOf(false) }

    // 두 손가락 핀치 줌(1.0x ~ 5.0x) 및 확대 상태 팬(이동) 상태
    var zoomScale by remember(current.node.streamUrl) { mutableFloatStateOf(1f) }
    var panX by remember(current.node.streamUrl) { mutableFloatStateOf(0f) }
    var panY by remember(current.node.streamUrl) { mutableFloatStateOf(0f) }
    var videoBoxSize by remember { mutableStateOf(IntSize(800, 520)) }
    var isMaximized by remember { mutableStateOf(false) }
    var lastTapMs by remember { mutableLongStateOf(0L) }

    var activePlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var activeSurface by remember { mutableStateOf<Surface?>(null) }

    fun releaseStream() {
        runCatching {
            activePlayer?.stop()
            activePlayer?.reset()
            activePlayer?.release()
        }
        activePlayer = null
        runCatching { activeSurface?.release() }
        activeSurface = null
    }

    fun applyZoom(nextScale: Float, deltaX: Float = 0f, deltaY: Float = 0f) {
        val clampedScale = nextScale.coerceIn(1f, 5f)
        zoomScale = clampedScale
        if (clampedScale <= 1.01f) {
            panX = 0f
            panY = 0f
        } else {
            val maxPanX = (videoBoxSize.width * (clampedScale - 1f)) / 2f
            val maxPanY = (videoBoxSize.height * (clampedScale - 1f)) / 2f
            panX = (panX + deltaX).coerceIn(-maxPanX, maxPanX)
            panY = (panY + deltaY).coerceIn(-maxPanY, maxPanY)
        }
    }

    // 앱 백그라운드 전환(ON_PAUSE/ON_STOP) 및 다이얼로그 종료 시 즉시 스트림·디코더 리소스 해제
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                releaseStream()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            releaseStream()
        }
    }

    Dialog(
        onDismissRequest = {
            releaseStream()
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val dlgShape = if (isMaximized) RectangleShape else RoundedCornerShape(16.dp)
        Column(
            modifier = Modifier
                .then(if (isMaximized) Modifier.fillMaxSize() else Modifier.fillMaxWidth().padding(horizontal = 12.dp))
                .clip(dlgShape)
                .background(Color(0xFA090D16))
                .border(if (isMaximized) 0.dp else 1.5.dp, Color(0xAA00E5FF), dlgShape)
                .padding(if (isMaximized) 8.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${if (compact) "정차 프리뷰" else "📹 실시간 CCTV"} · ${current.node.name} (${current.distanceKm}km)",
                        color = T800Colors.HudCyan,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        text = "연결 지점: $pinTitle · ${current.node.provider}${if (current.node.channel > 0) " CH${current.node.channel}" else ""}",
                        color = T800Colors.TextMuted,
                        fontSize = 12.sp,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (isMaximized) "🗗 기본" else "⛶ 최대",
                        color = T800Colors.BgPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF00E5FF))
                            .semantics { role = Role.Button }
                            .clickable { isMaximized = !isMaximized }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                    Text(
                        text = "✕",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF1E293B))
                            .border(1.dp, T800Colors.BorderMetal, RoundedCornerShape(8.dp))
                            .clickable {
                                releaseStream()
                                onDismiss()
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            // 인근 CCTV 2~3대 전환 칩
            if (matchedCctvs.size > 1) {
                // [접근성] 글자 크기를 12sp 로 올린 만큼 칩이 넘칠 수 있으므로 가로 스크롤로 전환한다
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    matchedCctvs.forEachIndexed { idx, item ->
                        val active = idx == selectedIdx
                        Text(
                            text = "${item.node.name} (${item.distanceKm}km)",
                            color = if (active) T800Colors.BgPrimary else T800Colors.HudCyan,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .background(if (active) T800Colors.HudCyan else Color(0xFF0E141D))
                                .border(1.dp, T800Colors.HudCyan, RectangleShape)
                                .semantics { role = Role.Button }
                                .clickable {
                                    releaseStream()
                                    selectedIdx = idx
                                    retrySeq = 0
                                }
                                .padding(horizontal = 7.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            // 두 손가락 핀치 줌(1.0x~5.0x) + 팬 + 더블탭 최대/기본 전환 지원 네이티브 TextureView HLS 영상 영역
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (isMaximized) Modifier.weight(1f) else Modifier.height(if (compact) 156.dp else 265.dp))
                    .background(Color.Black)
                    .border(1.dp, T800Colors.BorderMetal, RectangleShape)
                    .clipToBounds()
                    .onSizeChanged { videoBoxSize = it },
                contentAlignment = Alignment.Center,
            ) {
                key(current.node.streamUrl, retrySeq) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            TextureView(ctx).apply {
                                isOpaque = true
                                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                        releaseStream()
                                        val surf = Surface(st)
                                        activeSurface = surf
                                        val mp = MediaPlayer()
                                        activePlayer = mp
                                        val headers = mapOf(
                                            "Referer" to "https://car.daegu.go.kr/",
                                            "User-Agent" to "Mozilla/5.0 (Linux; Android 14)",
                                        )
                                        runCatching {
                                            mp.setSurface(surf)
                                            mp.setDataSource(ctx, Uri.parse(current.node.streamUrl), headers)
                                            mp.setOnPreparedListener { player ->
                                                runCatching { player.setVolume(0f, 0f) }
                                                player.isLooping = true
                                                isLoading = false
                                                hasError = false
                                                statusText = "● LIVE · ${current.node.provider} 실시간"
                                                runCatching { player.start() }
                                            }
                                            mp.setOnErrorListener { _, what, extra ->
                                                isLoading = false
                                                hasError = true
                                                statusText = "영상 재생 실패 (코드 $what/$extra) — 재시도 또는 공식 뷰어 이용"
                                                true
                                            }
                                            mp.prepareAsync()
                                        }.onFailure {
                                            isLoading = false
                                            hasError = true
                                            statusText = "스트림 연결 실패 — 아래 재시도 버튼을 눌러 주세요"
                                        }
                                    }

                                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                        releaseStream()
                                        return true
                                    }
                                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                                }
                            }
                        },
                        update = { tv ->
                            tv.scaleX = zoomScale
                            tv.scaleY = zoomScale
                            tv.translationX = panX
                            tv.translationY = panY
                        },
                        onRelease = {
                            releaseStream()
                        },
                    )
                }

                // TextureView 위에 투명 터치 캡처 레이어를 배치해 두 손가락 확대·축소, 드래그, 더블탭 전체화면을 100% 수신
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(current.node.streamUrl) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                var prevDist = 0f
                                var prevMid: Offset? = null
                                var prevSingle = down.position
                                var maxPointers = 1
                                var totalMovePx = 0f
                                do {
                                    val ev = awaitPointerEvent()
                                    val active = ev.changes.filter { it.pressed }
                                    if (active.size > maxPointers) maxPointers = active.size
                                    if (active.size >= 2) {
                                        val p0 = active[0].position
                                        val p1 = active[1].position
                                        val dist = hypot((p1.x - p0.x).toDouble(), (p1.y - p0.y).toDouble()).toFloat()
                                        val mid = Offset((p0.x + p1.x) / 2f, (p0.y + p1.y) / 2f)
                                        if (prevDist > 10f && dist > 10f && prevMid != null) {
                                            val ratio = (dist / prevDist).coerceIn(0.5f, 2.0f)
                                            val dx = mid.x - prevMid.x
                                            val dy = mid.y - prevMid.y
                                            if (abs(ratio - 1f) > 0.002f || hypot(dx.toDouble(), dy.toDouble()) > 0.5) {
                                                totalMovePx += 50f
                                                applyZoom(zoomScale * ratio, dx, dy)
                                            }
                                        }
                                        prevDist = dist
                                        prevMid = mid
                                        ev.changes.forEach { it.consume() }
                                    } else if (active.size == 1) {
                                        val cur = active[0].position
                                        if (prevDist > 0f) {
                                            prevDist = 0f
                                            prevMid = null
                                            prevSingle = cur
                                        } else {
                                            val dx = cur.x - prevSingle.x
                                            val dy = cur.y - prevSingle.y
                                            val step = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                                            if (step > 1.0f) {
                                                totalMovePx += step
                                                if (zoomScale > 1.02f) {
                                                    applyZoom(zoomScale, dx, dy)
                                                }
                                                prevSingle = cur
                                            }
                                        }
                                        ev.changes.forEach { if (it.positionChanged()) it.consume() }
                                    }
                                } while (ev.changes.any { it.pressed })

                                // 단일 손가락 더블 탭(320ms 이내) → 최대 크기 ⇄ 기본 팝업 크기 즉시 전환
                                if (maxPointers == 1 && totalMovePx < 22f) {
                                    val now = System.currentTimeMillis()
                                    if (now - lastTapMs <= 320L) {
                                        isMaximized = !isMaximized
                                        lastTapMs = 0L
                                    } else {
                                        lastTapMs = now
                                    }
                                }
                            }
                        },
                )

                if (isLoading && !hasError) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(32.dp),
                            color = T800Colors.HudCyan,
                            strokeWidth = 3.dp,
                        )
                        Text(
                            text = "실시간 HLS 스트림 수신 중...",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }

                // 좌측 상단 상태 오버레이
                Text(
                    text = statusText,
                    color = if (hasError) Color(0xFFFFD54F) else Color(0xFF00E676),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .background(Color(0xCC09090B))
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                )

                // 좌측 하단 핀치 줌 & 더블탭 최대화 안내
                Text(
                    text = "확대 ${"%.1f".format(zoomScale)}x · 더블탭 ${if (isMaximized) "기본크기" else "최대크기"}",
                    color = T800Colors.HudCyan,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xCC09090B))
                        .padding(horizontal = 7.dp, vertical = 4.dp),
                )

                // 확대 시에만 우측 하단에 원복([1x]) 칩 표시
                if (zoomScale > 1.05f) {
                    Text(
                        text = "1x 원복",
                        color = T800Colors.BgPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xF0FFD54F))
                            .semantics { role = Role.Button }
                            .clickable { applyZoom(1f) }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "↻ 재시도",
                    color = T800Colors.BgPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .background(T800Colors.HudCyan)
                        .semantics { role = Role.Button }
                        .clickable {
                            releaseStream()
                            retrySeq += 1
                        }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                )
                Text(
                    text = "🌐 공식 뷰어 열기",
                    color = T800Colors.BgPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .background(Color(0xFFFFD54F))
                        .semantics { role = Role.Button }
                        .clickable {
                            // [중간 수정] 열 수 있는 앱이 없으면 아무 반응이 없어 오류로 오인된다
                            val opened = runCatching {
                                val target = current.node.viewerUrl.ifBlank { current.node.streamUrl }
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)))
                            }.isSuccess
                            if (!opened) {
                                Toast.makeText(context, "공식 뷰어를 열 수 있는 앱이 없습니다.", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                )
            }
        }
    }
}
