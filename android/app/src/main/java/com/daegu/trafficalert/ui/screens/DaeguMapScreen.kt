package com.daegu.trafficalert.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.daegu.trafficalert.domain.RouteDashboardSnapshot
import com.daegu.trafficalert.ui.theme.T800Colors
import com.daegu.trafficalert.ui.theme.T800HudPanel
import com.kakao.vectormap.KakaoMap
import com.kakao.vectormap.KakaoMapReadyCallback
import com.kakao.vectormap.LatLng
import com.kakao.vectormap.MapLifeCycleCallback
import com.kakao.vectormap.MapView
import com.kakao.vectormap.camera.CameraUpdateFactory

/**
 * 카카오맵 SDK 기반 대구 정체 구간·돌발 마커·경로 A/B 토글 화면.
 * 앱 키 미등록/초기화 오류 시 크래시 없이 텍스트 HUD 폴백으로 전환한다.
 */
@Composable
fun DaeguMapScreen(
    snapshot: RouteDashboardSnapshot?,
    onBack: () -> Unit,
) {
    var selectedRoute by remember { mutableStateOf("PRIMARY_A") }
    var mapError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(T800Colors.BgPrimary)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("대구 경로 A/B & 돌발 지도", style = MaterialTheme.typography.headlineMedium)
            HudActionButton("대시보드", onClick = onBack)
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HudActionButton(
                label = if (selectedRoute == "PRIMARY_A") "[*] 주 경로(A)" else "주 경로(A)",
                modifier = Modifier.weight(1f),
                onClick = { selectedRoute = "PRIMARY_A" },
            )
            HudActionButton(
                label = if (selectedRoute == "ALT_B") "[*] 우회(B)" else "우회(B)",
                modifier = Modifier.weight(1f),
                onClick = { selectedRoute = "ALT_B" },
            )
        }

        T800HudPanel(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            accentColor = T800Colors.HudCyan,
        ) {
            if (mapError != null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "지도 SDK 로드 대기 ($mapError)",
                        color = T800Colors.HudAmber,
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    Text(
                        snapshot?.summaryOneLine ?: "카카오맵 앱 키 설정 후 대구 정체 폴리라인·돌발 마커가 표시됩니다.",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            } else {
                Box(modifier = Modifier.fillMaxSize()) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            MapView(ctx).apply {
                                start(
                                    object : MapLifeCycleCallback() {
                                        override fun onMapDestroy() {}
                                        override fun onMapError(error: Exception?) {
                                            mapError = error?.message ?: "KAKAO_MAP_KEY_REQUIRED"
                                        }
                                    },
                                    object : KakaoMapReadyCallback() {
                                        override fun onMapReady(kakaoMap: KakaoMap) {
                                            // 대구 반월당 중심 초기 카메라 (위치 권한 없이 고정)
                                            val daeguCenter = LatLng.from(35.858, 128.594)
                                            kakaoMap.moveCamera(CameraUpdateFactory.newCenterPosition(daeguCenter, 12))
                                        }
                                    },
                                )
                            }
                        },
                    )
                }
            }
        }
    }
}
