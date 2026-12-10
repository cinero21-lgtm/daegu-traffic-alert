package com.daegu.trafficalert.domain

data class WaypointLatLng(val lat: Double, val lng: Double)

data class DaeguCommutePreset(
    val id: String,
    val label: String,
    val baselineMin: Int,
    val departureTime: String,
    val targetArrivalTime: String,
    val routeAWaypoints: List<WaypointLatLng>,
    val routeBWaypoints: List<WaypointLatLng>,
)

/**
 * 주 이용 경로(오전 수성구 범어동 → 대구 북구 / 오후 북구 → 수성구 범어동) 프리셋
 */
object DaeguRoutePresets {
    val presets = listOf(
        DaeguCommutePreset(
            id = "beomeo_to_buk_am",
            label = "오전 | 수성구(범어동) → 대구 북구",
            baselineMin = 30,
            departureTime = "07:40",
            targetArrivalTime = "08:15",
            routeAWaypoints = listOf(
                WaypointLatLng(35.8590, 128.6260), // 범어네거리
                WaypointLatLng(35.8624, 128.6062), // 수성교(신천대로)
                WaypointLatLng(35.8878, 128.6036), // 도청교
                WaypointLatLng(35.8948, 128.5912), // 침산교
                WaypointLatLng(35.9080, 128.5830), // 북구(산격·칠곡방면)
            ),
            routeBWaypoints = listOf(
                WaypointLatLng(35.8590, 128.6260), // 범어네거리
                WaypointLatLng(35.8778, 128.6285), // 동대구역네거리
                WaypointLatLng(35.8902, 128.6280), // 아양교
                WaypointLatLng(35.9010, 128.6080), // 복현오거리
                WaypointLatLng(35.9080, 128.5830), // 북구
            ),
        ),
        DaeguCommutePreset(
            id = "buk_to_beomeo_pm",
            label = "오후 | 대구 북구 → 수성구(범어동)",
            baselineMin = 30,
            departureTime = "18:10",
            targetArrivalTime = "18:45",
            routeAWaypoints = listOf(
                WaypointLatLng(35.9080, 128.5830), // 북구(산격·침산)
                WaypointLatLng(35.8948, 128.5912), // 침산교
                WaypointLatLng(35.8878, 128.6036), // 도청교
                WaypointLatLng(35.8624, 128.6062), // 수성교
                WaypointLatLng(35.8590, 128.6260), // 수성구(범어동)
            ),
            routeBWaypoints = listOf(
                WaypointLatLng(35.9080, 128.5830), // 북구
                WaypointLatLng(35.9010, 128.6080), // 복현오거리
                WaypointLatLng(35.8902, 128.6280), // 아양교
                WaypointLatLng(35.8778, 128.6285), // 동대구역네거리
                WaypointLatLng(35.8590, 128.6260), // 수성구(범어동)
            ),
        ),
    )

    fun findByArea(displayArea: String): DaeguCommutePreset =
        presets.firstOrNull {
            (displayArea.contains("오후") || displayArea.startsWith("북구") || displayArea.contains("북구 →")) &&
                it.id == "buk_to_beomeo_pm"
        } ?: presets.first()
}
