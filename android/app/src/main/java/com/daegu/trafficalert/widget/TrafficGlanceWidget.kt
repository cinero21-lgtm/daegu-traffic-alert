package com.daegu.trafficalert.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.daegu.trafficalert.MainActivity
import com.daegu.trafficalert.R
import com.daegu.trafficalert.data.TrafficPreferencesStore
import com.daegu.trafficalert.domain.RouteDashboardSnapshot
import com.daegu.trafficalert.domain.TrafficGrade
import kotlinx.coroutines.flow.first

class TrafficWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TrafficGlanceWidget()
}

class TrafficGlanceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = TrafficPreferencesStore(context).snapshotFlow.first()
        provideContent {
            WidgetContent(snapshot)
        }
    }
}

@Composable
private fun WidgetContent(snapshot: RouteDashboardSnapshot?) {
    val grade = snapshot?.grade ?: TrafficGrade.NORMAL
    val accent = when (grade) {
        TrafficGrade.NORMAL -> Color(0xFF00C2D1)
        TrafficGrade.CAUTION -> Color(0xFFFFB020)
        TrafficGrade.WARNING -> Color(0xFFFF5A1F)
        TrafficGrade.DANGER -> Color(0xFFE10600)
    }

    Row(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(Color(0xFF0B0E13))
            .padding(12.dp)
            .clickable(actionStartActivity<MainActivity>()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            provider = ImageProvider(R.drawable.widget_skull_mini),
            contentDescription = "T-800 위젯 실루엣",
            modifier = GlanceModifier.size(40.dp),
        )
        Spacer(GlanceModifier.width(10.dp))
        Column(modifier = GlanceModifier.fillMaxWidth()) {
            val headline = if (snapshot == null) {
                "대구 교통 경보 · 경로 미설정"
            } else if (snapshot.deltaMin > 0) {
                "[${grade.labelKo}] +${snapshot.deltaMin}분 일찍 (${snapshot.recommendedLeaveAt})"
            } else {
                "[정상] 정시 출발 (${snapshot.recommendedLeaveAt})"
            }

            Text(
                text = headline,
                style = TextStyle(
                    color = ColorProvider(accent),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                ),
            )
            Text(
                text = snapshot?.let { "${it.summaryOneLine} (${it.updatedAtLabel})" }
                    ?: "탭하여 출퇴근 경로를 등록하세요.",
                style = TextStyle(
                    color = ColorProvider(Color(0xFFF2F5F8)),
                    fontSize = 12.sp,
                ),
                maxLines = 1,
            )
        }
    }
}
