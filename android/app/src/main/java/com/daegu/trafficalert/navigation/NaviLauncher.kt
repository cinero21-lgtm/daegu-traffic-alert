package com.daegu.trafficalert.navigation

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * 앱 내부 대시보드/경로 감시 후 길안내 실행 시 Google Maps · 카카오내비 · 티맵 · 웹 지도 순으로 연결한다.
 */
object NaviLauncher {
    fun launchExternalNavigation(context: Context, destinationLabel: String, lat: Double?, lng: Double?): Boolean {
        val candidates = buildList {
            if (lat != null && lng != null) {
                add(Uri.parse("google.navigation:q=$lat,$lng&mode=d"))
                add(Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$lat,$lng&travelmode=driving"))
                add(Uri.parse("kakaonavi://navigate?name=${Uri.encode(destinationLabel)}&x=$lng&y=$lat&coord_type=wgs84"))
                add(Uri.parse("tmap://route?goalname=${Uri.encode(destinationLabel)}&goalx=$lng&goaly=$lat"))
            } else {
                add(Uri.parse("https://www.google.com/maps/search/?api=1&query=${Uri.encode("대구 $destinationLabel")}"))
            }
        }

        for (uri in candidates) {
            val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (intent.resolveActivity(context.packageManager) != null) {
                context.startActivity(intent)
                return true
            }
        }
        return false
    }
}
