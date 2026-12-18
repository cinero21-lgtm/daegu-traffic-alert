package com.daegu.trafficalert.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import com.daegu.trafficalert.data.StandaloneTrafficEngine

class CommuteWidgetRefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        runCatching {
            StandaloneTrafficEngine.refreshCommuteRouteDecision(context.applicationContext)
        }
        runCatching { TrafficGlanceWidget().update(context, glanceId) }
    }
}
