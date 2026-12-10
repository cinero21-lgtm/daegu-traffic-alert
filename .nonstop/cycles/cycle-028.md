# Cycle 028 — T-800 HUD·Android 반영, 빌드 및 GitHub 업로드

## 1. 기획
- 목표: 구글지도 검색·삼성폰 FCM 푸시 UI, Android `NaviLauncher`/`TrafficApiClient` 반영, 맥미니 앱·APK 재빌드, 라이브 확인 및 GitHub 업로드.
- 대상: `desktop/web/index.html`, `desktop/web/app.js`, `NaviLauncher.kt`, `TrafficApiClient.kt`, `.nonstop/BLOCKED.md`.

## 2. 예측
1. `state.navResult` 폴리라인이 지도 탭에 반영 안 될 위험 → `state.direction === "NAV"`일 때 `renderMapCanvas()`가 탐색된 폴리라인을 직접 렌더링.
2. Android에서 삼성폰 FCM 토큰을 수동 복붙해야 하는 불편 → `saveAndSyncProfile` 및 `onNewToken`에서 `/devices/samsung/register` 자동 호출.
