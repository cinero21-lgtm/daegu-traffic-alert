# Cycle 002 — 지연 판정·쿨다운·출발역산·1줄 포맷 엔진

## 1. 기획
- 목표: 경로 A/B 비교, 출발 권장 시각 역산, 3등급·15분 쿨다운·조용한 시간·해소·복구·1줄 포맷 구현.
- 대상: `backend/src/geo.mjs`, `backend/src/engine.mjs`, `backend/tests/engine.test.mjs`.

## 2. 예측
1. 링크 미수신 시 총 소요 축소 위험 → 평소 소요 비율로 보간 + 완성도 산출.
2. 15분 쿨다운 중 등급 상승 시 억제 위험 → `curRank > prevRank`일 때 쿨다운 우회.
3. 조용한 시간에서 주의/경고 누출 위험 → `DANGER` 등급 외 전부 차단.

## 3. 문제판단 & 검수
- 초기 테스트에서 우회(B) 선택 시 `deltaMin=0`이 되어 1줄 문구가 "소통 원활"로 오출력되는 버그 발견.
- 수정: `primaryDeltaMin`(주 경로 지연)과 `deltaMin`(권장 출발 조기분) 분리 반영 후 재검증 통과.
- 최소검수: `PASS (0.1s): node --test backend/tests/engine.test.mjs`

## 4. 다음 행동
- Cycle 003: 영속 상태 저장소(`JsonStateStore` / Firestore 어댑터) + 가짜 돌발 10종 시나리오 통합 검증.
