# Cycle 006 — Compose 핵심 화면, 외부 내비 딥링크 및 상태 분기

## 1. 기획
- 목표: 홈 대시보드·돌발 목록·알림 상세(외부 내비)·프로필 설정·빈/오류/권한 거부 UI 구현.
- 대상: `NaviLauncher.kt`, `DashboardScreen.kt`, `IncidentAndDetailScreens.kt`, `ProfileSetupScreen.kt`, `DaeguTrafficApp.kt`, `MainActivity.kt`.

## 2. 예측
1. T-800 이미지 위 숫자 가독성 저하 → `BgOverlay` 80% 불투명 분리 레이어 강제.
2. 내비 앱 미설치 기기 크래시 → 카카오내비 → 티맵 → 웹 지도 URI 순차 폴백.
3. 색약 사용자 구분 불가 → 등급 색상과 `[OK]/[!]/[!!]/[X]` + 한글 라벨 병기.

## 3. 문제판단 & 검수
- `ProfileSetupScreen`: 상세 집/회사 주소 입력란 제거 및 1-탭 완전 삭제(`prefs.clearAll()` + `alertDao.clearAll()`) 구현 확인.
- 최소검수: `PASS (0.0s): node android/scripts/verify-android-specs.mjs`

## 4. 다음 행동
- Cycle 007: `TrafficFcmService`(등급별 채널·소리·진동 분리), `DaeguMapScreen`(카카오맵), `TrafficGlanceWidget` 구현.
