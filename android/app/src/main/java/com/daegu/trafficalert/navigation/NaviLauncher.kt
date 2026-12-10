package com.daegu.trafficalert.navigation

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * 앱 내부 턴바이턴 길안내를 만들지 않고 기존 내비 앱(카카오내비/티맵/웹)으로 연결한다.
 */
object NaviLauncher {
    fun launchExternalNavigation(context: Context, destinationLabel: String, lat: Double?, lng: Double?): Boolean {
        val candidates = buildList {
            if (lat != null && lng != null) {
                add(Uri.parse("kakaonavi://navigate?name=${Uri.encode(destinationLabel)}&x=$lng&y=$lat&coord_type=wgs84"))
                add(Uri.parse("tmap://route?goalname=${Uri.encode(destinationLabel)}&goalx=$lng&goaly=$lat"))
                add(Uri.parse("https://map.kakao.com/link/to/${Uri.encode(destinationLabel)},$lat,$lng"))
            } else {
                add(Uri.parse("https://map.kakao.com/link/search/${Uri.encode(destinationLabel)}"))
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
