# Cycle 025 — Android 반영, 맥미니 앱 실데이터 E2E 실증 및 GitHub 동기화

## 1. 기획
- 목표: `TrafficApiClient.kt`에 최단경로 탐색·등록 API 연동, Android APK 재빌드, 맥미니 `.app` 재설치·재실행 후 실측 9,004링크 ITS 그래프 기반 목적지 탐색 E2E 검증, GitHub 동기화.
- 대상: `TrafficApiClient.kt`, `DaeguTrafficAlert.app`, `app-debug.apk`.

## 3. 문제판단 & 검수
- 초기 라이브 테스트에서 기존 캐시 스냅샷에 `startNodeId`/`endNodeId`가 빠진 점과 `suseong_beomeo`/`dong_dongdaegu` 간 `1510011600` 노드 중복을 실측 적발·수정.
- 실데이터(9,004링크 ITS 그래프) E2E 실증 결과(`127.0.0.1:18787`):
  - `범어동→엑스코`: `6m (alt 7m)`, `달구벌대로->신천대로->노원로->동북로`
  - `범어동→동대구역`: `3m`, `달구벌대로->신천대로->태평로`
  - `범어동→성서공단`: `14m (alt 15m)`, `달구벌대로->신천대로->중부내륙고속도로지선`
  - `범어동→칠곡`: `8m (alt 10m)`, `달구벌대로->신천대로`
- Android `:core-domain:test :app:assembleDebug` → `BUILD SUCCESSFUL in 3s`
- 전체 스위트: `PASS (0.3s): node --check desktop/web/app.js && node android/scripts/verify-android-specs.mjs && node --test backend/tests/*.test.mjs`
