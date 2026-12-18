package com.daegu.trafficalert.navigation

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

/**
 * 구글맵 네비게이션(턴바이턴)을 최우선으로 실행하고, 미설치 시 웹 구글지도/카카오내비/티맵 순으로 연결한다.
 * Android 11+ 패키지 가시성 제한으로 resolveActivity()가 null을 반환하는 문제를 피하기 위해
 * <queries> 선언과 함께 직접 startActivity를 try/catch로 시도한다.
 */
object NaviLauncher {
    private const val GOOGLE_MAPS_PKG = "com.google.android.apps.maps"
    private const val TMAP_PKG = "com.skt.tmap.ku"
    private const val KAKAO_NAVI_PKG = "com.locnall.KimGiSa"

    /**
     * 위젯 출발 버튼용. 티맵을 먼저 시도하고, 없으면 카카오내비, 둘 다 없으면 기존 외부 안내로 넘긴다.
     */
    fun launchTmapOrKakao(context: Context, destinationLabel: String, lat: Double?, lng: Double?): Boolean {
        if (lat == null || lng == null) {
            Toast.makeText(context, "목적지 좌표가 아직 없습니다. 위젯을 한 번 새로고침해 주세요.", Toast.LENGTH_SHORT).show()
            return false
        }
        val label = destinationLabel.ifBlank { "출퇴근 목적지" }
        val attempts = listOf(
            Intent(Intent.ACTION_VIEW, Uri.parse("tmap://route?goalname=${Uri.encode(label)}&goalx=$lng&goaly=$lat"))
                .setPackage(TMAP_PKG)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            Intent(Intent.ACTION_VIEW, Uri.parse("tmap://route?goalname=${Uri.encode(label)}&goalx=$lng&goaly=$lat"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            Intent(Intent.ACTION_VIEW, Uri.parse("kakaonavi://navigate?name=${Uri.encode(label)}&x=$lng&y=$lat&coord_type=wgs84"))
                .setPackage(KAKAO_NAVI_PKG)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            Intent(Intent.ACTION_VIEW, Uri.parse("kakaonavi://navigate?name=${Uri.encode(label)}&x=$lng&y=$lat&coord_type=wgs84"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        for (intent in attempts) {
            val ok = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (ok) return true
        }
        return launchExternalNavigation(context, label, lat, lng)
    }

    fun launchExternalNavigation(context: Context, destinationLabel: String, lat: Double?, lng: Double?): Boolean {
        val attempts = buildList<Intent> {
            if (lat != null && lng != null) {
                // 1순위: 설치된 구글 지도 앱의 실시간 턴바이턴 내비게이션 직접 실행
                add(
                    Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$lat,$lng&mode=d"))
                        .setPackage(GOOGLE_MAPS_PKG)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                // 2순위: 구글 지도 앱 길찾기 화면
                add(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$lat,$lng&travelmode=driving")
                    )
                        .setPackage(GOOGLE_MAPS_PKG)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                // 3순위: 기본 브라우저/지도 앱으로 구글 지도 길찾기
                add(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$lat,$lng&travelmode=driving")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                // 4순위: 카카오내비 / 티맵
                add(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("kakaonavi://navigate?name=${Uri.encode(destinationLabel)}&x=$lng&y=$lat&coord_type=wgs84")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                add(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("tmap://route?goalname=${Uri.encode(destinationLabel)}&goalx=$lng&goaly=$lat")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } else {
                add(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("google.navigation:q=${Uri.encode("대구 $destinationLabel")}&mode=d")
                    )
                        .setPackage(GOOGLE_MAPS_PKG)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                add(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://www.google.com/maps/search/?api=1&query=${Uri.encode("대구 $destinationLabel")}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }

        for (intent in attempts) {
            val ok = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (ok) return true
        }

        Toast.makeText(context, "구글 지도 앱을 찾을 수 없어 실행하지 못했습니다.", Toast.LENGTH_SHORT).show()
        return false
    }
}
