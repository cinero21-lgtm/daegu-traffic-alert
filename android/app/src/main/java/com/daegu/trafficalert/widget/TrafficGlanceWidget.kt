package com.daegu.trafficalert.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.actionStartActivity
import androidx.glance.appwidget.action.actionRunCallback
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
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.daegu.trafficalert.data.CommuteWidgetStore
import com.daegu.trafficalert.data.TrafficPreferencesStore
import com.daegu.trafficalert.domain.RouteDashboardSnapshot
import kotlinx.coroutines.flow.first

class TrafficWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TrafficGlanceWidget()
}

class TrafficGlanceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val card = CommuteWidgetStore.read(context)
        val snapshot = TrafficPreferencesStore(context).snapshotFlow.first()
        provideContent {
            WidgetContent(cardAbLine = card.abLine, cardP85 = card.p85LeaveHm, cardSource = card.routeSource, cardUpdated = card.updatedLabel, snapshot = snapshot)
        }
    }
}

@Composable
private fun WidgetContent(
    cardAbLine: String,
    cardP85: String,
    cardSource: String,
    cardUpdated: String,
    snapshot: RouteDashboardSnapshot?,
) {
    val abLine = cardAbLine.ifBlank {
        val a = snapshot?.routeAEstimatedMin
        val b = snapshot?.routeBEstimatedMin
        if (a != null && b != null) "A경로 ${a}분 vs B우회로 ${b}분" else "출퇴근 A/B 새로고침 대기"
    }
    val p85 = cardP85.ifBlank { snapshot?.recommendedLeaveAt ?: "--:--" }
    val sourceKo = when (cardSource) {
        "LEARNED" -> "학습노선"
        "STARRED" -> "등록위치"
        "CUSTOM" -> "맞춤경로"
        "PRESET" -> "기본프리셋"
        else -> snapshot?.displayArea?.take(12) ?: "대구 출퇴근"
    }

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(Color(0xFF0B0E13))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = abLine,
            style = TextStyle(
                color = ColorProvider(Color(0xFF7CFFB2)),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            ),
            maxLines = 2,
        )
        Spacer(GlanceModifier.padding(1.dp))
        Text(
            text = "P85 권장출발 $p85 · $sourceKo${if (cardUpdated.isNotBlank()) " · $cardUpdated" else ""}",
            style = TextStyle(
                color = ColorProvider(Color(0xFFF2F5F8)),
                fontSize = 12.sp,
            ),
            maxLines = 1,
        )
        Spacer(GlanceModifier.padding(2.dp))
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "새로고침",
                style = TextStyle(
                    color = ColorProvider(Color(0xFF041018)),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                ),
                modifier = GlanceModifier
                    .background(Color(0xFF00C2D1))
                    .clickable(actionRunCallback<CommuteWidgetRefreshAction>())
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
            Spacer(GlanceModifier.padding(horizontal = 4.dp))
            Text(
                text = "출발 관제 ON",
                style = TextStyle(
                    color = ColorProvider(Color(0xFF041018)),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                ),
                modifier = GlanceModifier
                    .background(Color(0xFF7CFFB2))
                    .clickable(actionStartActivity<WidgetDepartRelayActivity>())
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}
