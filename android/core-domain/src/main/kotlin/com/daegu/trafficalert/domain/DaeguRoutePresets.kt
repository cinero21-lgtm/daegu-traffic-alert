package com.daegu.trafficalert.domain

data class WaypointLatLng(val lat: Double, val lng: Double)

data class DaeguCommutePreset(
    val id: String,
    val label: String,
    val baselineMin: Int,
    val routeAWaypoints: List<WaypointLatLng>,
    val routeBWaypoints: List<WaypointLatLng>,
)

/**
 * 정확한 집/회사 주소 입력 없이 바로 선택할 수 있는 대구 대표 출퇴근 축 프리셋
 */
object DaeguRoutePresets {
    val presets = listOf(
        DaeguCommutePreset(
            id = "suseong_dalseo",
            label = "수성구(범어) → 달서구(성서)",
            baselineMin = 40,
            routeAWaypoints = listOf(
                WaypointLatLng(35.8590, 128.6260), // 범어네거리
                WaypointLatLng(35.8647, 128.5933), // 반월당네거리
                WaypointLatLng(35.8565, 128.5540), // 두류네거리
                WaypointLatLng(35.8515, 128.5120), // 성서IC 부근
            ),
            routeBWaypoints = listOf(
                WaypointLatLng(35.8590, 128.6260), // 범어네거리
                WaypointLatLng(35.8390, 128.6060), // 상동교
                WaypointLatLng(35.8340, 128.5670), // 앞산순환로
                WaypointLatLng(35.8515, 128.5120), // 성서IC 부근
            ),
        ),
        DaeguCommutePreset(
            id = "buk_dong",
            label = "북구(칠곡) → 동구(혁신도시)",
            baselineMin = 45,
            routeAWaypoints = listOf(
                WaypointLatLng(35.9320, 128.5540), // 칠곡 태전
                WaypointLatLng(35.9010, 128.6080), // 복현오거리
                WaypointLatLng(35.8790, 128.6650), // 방촌
                WaypointLatLng(35.8780, 128.7290), // 혁신도시
            ),
            routeBWaypoints = listOf(
                WaypointLatLng(35.9320, 128.5540), // 칠곡
                WaypointLatLng(35.9150, 128.6360), // 동명/팔공로 외곽
                WaypointLatLng(35.8780, 128.7290), // 혁신도시
            ),
        ),
    )

    fun findByArea(displayArea: String): DaeguCommutePreset =
        presets.firstOrNull { displayArea.contains("칠곡") && it.id == "buk_dong" } ?: presets.first()
}
