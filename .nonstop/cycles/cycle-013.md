# Cycle 013 — 맥미니 PC 앱용 백엔드 API 확장

## 1. 기획
- 목표: `server.mjs`에 대구 프리셋(`/presets`), 알림이력(`/alerts/:id`), 키 상태/안전 저장(`/config/*`), 알림 큐(`/notifications/poll`), 정적 파일 서빙 추가.
- 대상: `backend/src/presets.mjs`, `backend/src/stateStore.mjs`, `backend/src/server.mjs`, `backend/tests/desktop_api.test.mjs`.

## 2. 예측
1. `../` 경로 탈출 위험 → `decodeURIComponent` + `path.resolve` 경계 검증.
2. API 키 노출 위험 → `.env`(`0600`) 저장, 응답은 설정 여부(`boolean`)만 반환.
3. 데스크톱 알림 중복 위험 → `pendingNotifications` drain 방식.

## 3. 문제판단 & 검수
- 초기 테스트에서 `new URL` 정규화로 인코딩되지 않은 `..`가 404로 빠져 `%2F` 우회 차단까지 검증 보완.
- 최소검수: `PASS (0.1s): node --test backend/tests/desktop_api.test.mjs`

## 4. 다음 행동
- Cycle 014: T-800 HUD 데스크톱 UI(`desktop/web/index.html`, `styles.css`, `app.js`) 구현 및 구문/서빙 검증.
