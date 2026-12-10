# Cycle 001 — 백엔드 골격 및 대구 소통·돌발·ITS 정규화 파서

## 1. 기획
- 목표: `backend/` 초기화, 규칙 상수 정의, 대구 소통·돌발·ITS 정규화기 및 장애 폴백 구현.
- 대상: `backend/package.json`, `backend/src/constants.mjs`, `backend/src/normalizer.mjs`, `backend/src/collector.mjs`, `backend/tests/normalizer.test.mjs`.

## 2. 예측
1. `items.item` 단일 객체/배열/`null` 혼재 → `extractItems()`로 일괄 배열 정규화.
2. `speedKmh <= 0` 시 `Infinity`/`NaN` 위험 → `MIN_SPEED_KMH` 하한 및 유한수 가드.
3. 일부 API 실패 시 전체 데이터 소실 → `Promise.allSettled` + 직전 정상 스냅샷 유지(`DEGRADED`).

## 3. 문제판단 & 검수
- `collector.mjs`: 키 누락 시 가짜 성공 없이 `MISSING_API_KEY` 에러 발생 확인.
- 최소검수: `PASS (0.2s): node --test backend/tests/normalizer.test.mjs`

## 4. 다음 행동
- Cycle 002: 지연 판정 엔진(경로 A/B 비교, 출발 권장 시각 역산, 3등급·15분 쿨다운·조용한 시간·해소·복구·1줄 포맷).
