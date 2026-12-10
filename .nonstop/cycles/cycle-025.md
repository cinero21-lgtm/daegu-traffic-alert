# Cycle 025 — Android 반영, 맥미니 앱 실데이터 E2E 실증 및 GitHub 동기화

## 1. 기획
- 목표: `TrafficApiClient.kt`에 최단경로 탐색·등록 API 연동, Android APK 재빌드, 맥미니 `.app` 재설치·재실행 후 실측 9,004링크 ITS 그래프 기반 목적지 탐색 E2E 검증, GitHub 동기화.
- 대상: `TrafficApiClient.kt`, `DaeguTrafficAlert.app`, `app-debug.apk`.

## 2. 예측
1. 초기 실행 직후 스냅샷이 없는 상태에서 `/route/search` 호출 시 자동 수집이 `20s` 가까이 걸릴 수 있음 → `curl` 및 클라이언트 타임아웃 내 안전 처리.
2. 실데이터 등록 후 `/dashboard/p_nav_*` 조회 시 실측 평균 속도와 추천 경로가 정상 표시되어야 함.
