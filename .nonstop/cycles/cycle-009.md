# Cycle 009 — 백엔드 HTTP REST API 서버 구현

## 1. 기획
- 목표: 프로필 CRUD, 대시보드 조회, 실수집(`/collect/live`) 및 개발 스냅샷(`/dev/snapshot`) HTTP 서버 구현.
- 대상: `backend/src/server.mjs`, `backend/tests/server.test.mjs`.

## 2. 예측
1. 잘못된 JSON/대용량 바디 위험 → `64KB` 상한 및 `400` 반환.
2. 프로필 등록 직후 빈 응답 위험 → `routeA`/`routeB` 동시 저장 및 최신 스냅샷 즉시 재판정.
3. 실수집과 테스트 주입 혼동 → `/collect/live`와 `/dev/snapshot` 엄격 분리.

## 3. 문제판단 & 검수
- 샌드박스 내 TCP 포트 바인딩이 `EPERM`으로 제한되어 `createRequestHandler`를 분리해 실제 Node Stream(`PassThrough`) 파이프라인으로 검증 완료.
- 최소검수: `PASS (0.1s): node --test backend/tests/server.test.mjs`

## 4. 다음 행동
- Cycle 010: Android `room-compiler` KSP, `BuildConfig`, `strings.xml`, `network_security_config`, `TrafficApiClient` & `ProfileSyncRepository` 구현(`TODO` 제거).
