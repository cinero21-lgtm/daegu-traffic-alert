# Cycle 024 — /route/search·/route/register API 및 목적지 최단경로 UI

## 1. 기획
- 목표: `/route/search`, `/route/register`, `/destinations` API 및 T-800 HUD 목적지 빠른 탐색 바 UI 구현.
- 대상: `backend/src/server.mjs`, `desktop/web/index.html`, `styles.css`, `app.js`, `backend/tests/route_api.test.mjs`.

## 2. 예측
1. 초기 실행 직후 스냅샷이 없을 때 탐색 실패 → `links.length === 0` 시 `runLiveCollection` 자동 1회 호출.
2. 등록된 내비 경로 감시 시 속도 지연 누락 → `useSpeedProbe: true` 저장.

## 3. 문제판단 & 검수
- 최소검수: `PASS (0.1s): node --check desktop/web/app.js && node --test backend/tests/route_api.test.mjs`

## 4. 다음 행동
- Cycle 025: Android `TrafficApiClient.kt` 반영, 맥미니 앱 재설치·실행, 실제 9,004링크 라이브 최단경로 E2E 실증 및 GitHub 동기화.
