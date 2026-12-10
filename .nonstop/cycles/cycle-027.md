# Cycle 027 — 삼성폰 FCM HTTP v1 푸시 모듈 및 2분 감시 루프

## 1. 기획
- 목표: 무의존성 RS256 OAuth2 FCM HTTP v1 발송기(`samsungPush.mjs`), `/devices/samsung/*` API 및 2분 주기 감시 루프 구현.
- 대상: `backend/src/samsungPush.mjs`, `backend/src/stateStore.mjs`, `backend/src/server.mjs`, `backend/tests/samsungPush.test.mjs`.

## 2. 예측
1. 서비스 계정 누락 시 가짜 성공 위험 → 필수 필드 검증 후 명시적 에러 반환.
2. 매 발송 시 OAuth2 토큰 재요청 지연 → 만료 60초 전까지 메모리 캐시 재사용.
3. 백그라운드 감시 루프 예외 중단 위험 → `try/catch` 안전 격리.

## 3. 문제판단 & 검수
- 최소검수: `PASS (0.1s): node --test backend/tests/samsungPush.test.mjs`

## 4. 다음 행동
- Cycle 028: T-800 HUD 구글지도 목적지·삼성폰 푸시 패널, Android `NaviLauncher`/`TrafficApiClient` 반영, 맥미니 앱·APK 빌드 및 GitHub 업로드.
