package com.daegu.trafficalert.data

import android.content.Context

data class CommuteWidgetCard(
    val abLine: String = "",
    val p85LeaveHm: String = "",
    val destLabel: String = "",
    val destLat: Double? = null,
    val destLng: Double? = null,
    val updatedLabel: String = "",
    val routeSource: String = "",
) {
    val hasComparison: Boolean get() = abLine.isNotBlank()
}

/**
 * 홈 위젯과 출발 버튼이 앱 프로세스 밖에서도 바로 읽는 출퇴근 A/B 카드.
 */
object CommuteWidgetStore {
    private const val PREFS = "commute_widget_card"
    private const val AB_LINE = "ab_line"
    private const val P85 = "p85_leave"
    private const val DEST_LABEL = "dest_label"
    private const val DEST_LAT = "dest_lat"
    private const val DEST_LNG = "dest_lng"
    private const val UPDATED = "updated_label"
    private const val SOURCE = "route_source"

    fun save(context: Context, card: CommuteWidgetCard) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(AB_LINE, card.abLine)
            .putString(P85, card.p85LeaveHm)
            .putString(DEST_LABEL, card.destLabel)
            .putString(DEST_LAT, card.destLat?.toString().orEmpty())
            .putString(DEST_LNG, card.destLng?.toString().orEmpty())
            .putString(UPDATED, card.updatedLabel)
            .putString(SOURCE, card.routeSource)
            .apply()
    }

    fun read(context: Context): CommuteWidgetCard {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lat = prefs.getString(DEST_LAT, "").orEmpty().toDoubleOrNull()
        val lng = prefs.getString(DEST_LNG, "").orEmpty().toDoubleOrNull()
        return CommuteWidgetCard(
            abLine = prefs.getString(AB_LINE, "").orEmpty(),
            p85LeaveHm = prefs.getString(P85, "").orEmpty(),
            destLabel = prefs.getString(DEST_LABEL, "").orEmpty(),
            destLat = lat,
            destLng = lng,
            updatedLabel = prefs.getString(UPDATED, "").orEmpty(),
            routeSource = prefs.getString(SOURCE, "").orEmpty(),
        )
    }
}
