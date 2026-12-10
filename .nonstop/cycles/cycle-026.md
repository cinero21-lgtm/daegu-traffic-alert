# Cycle 026 — Google Maps 목적지 검색 + 실시간 정체 반영 라우터

## 1. 기획
- 목표: Google Maps Places + Directions(`departure_time=now`) 폴리라인 디코딩 및 정체·교통량 급증 반영 라우터 구현.
- 대상: `backend/src/googleMapsRouter.mjs`, `backend/src/router.mjs`, `backend/tests/googleMapsRouter.test.mjs`.

## 2. 예측
1. `overview_polyline` 디코딩 누락 → 표준 Polyline 디코더 및 40포인트 샘플링 구현.
2. `duration_in_traffic` 미제공 시 → `duration` 폴백.
3. 키 미설정 시 → `GOOGLE_MAPS_KEY_NOT_CONFIGURED` 명시 후 ITS 9,004링크 Dijkstra 자동 폴백.

## 3. 문제판단 & 검수
- 최소검수: `PASS (0.1s): node --test backend/tests/googleMapsRouter.test.mjs`

## 4. 다음 행동
- Cycle 027: 무의존성 FCM HTTP v1 삼성폰 푸시(`samsungPush.mjs`) & 2분 주기 실시간 감시 루프 구현.
