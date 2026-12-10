# Cycle 007 — FCM 수신·등급별 채널, 카카오맵 A/B 및 Glance 위젯

## 1. 기획
- 목표: `TrafficFcmService`(Room·DataStore·위젯 갱신 + 4개 등급별 채널), `DaeguMapScreen`, `TrafficGlanceWidget` 구현.
- 대상: `TrafficFcmService.kt`, `DaeguMapScreen.kt`, `TrafficGlanceWidget.kt`, `traffic_widget_info.xml`.

## 2. 예측
1. Android 8+ 채널 재수정 불가 → 4등급 채널 ID·진동 패턴 고정 등록.
2. 카카오맵 키 미설정 시 크래시 → `onMapError` 시 텍스트 HUD 폴백 카드 자동 전환.
3. 위젯 갱신 누락 → FCM 수신 직후 `TrafficGlanceWidget().updateAll()` 호출.

## 3. 문제판단 & 검수
- `TrafficFcmService`: Android 13+ `POST_NOTIFICATIONS` 권한 체크 후 알림 표시, 미허용 시에도 DataStore/Room/위젯 캐시는 정상 갱신 확인.
- 최소검수: `PASS (0.1s): node android/scripts/verify-android-specs.mjs`

## 4. 다음 행동
- Cycle 008: T-800 기준 이미지(`t800_ref_master.png`) 확정 후 앱 자산 생성·리소스 배치 + 8사이클 전체 테스트 실행.
