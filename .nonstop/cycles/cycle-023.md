# Cycle 023 — 실시간 교통흐름 반영 최단시간 자가용 경로 엔진

## 1. 기획
- 목표: 목적지 입력 기반 실시간 ITS 그래프 Dijkstra + 전면 통제 회피 + 2순위 대안 비교 라우터(`router.mjs`) 구현.
- 대상: `backend/src/normalizer.mjs`, `backend/src/router.mjs`, `backend/tests/router.test.mjs`.

## 2. 예측
1. `startNodeId`/`endNodeId` 누락 방지 → `normalizeTrafficLinks`에 노드 필드 보존.
2. 단방향 차선 미도달 방지 → 다중 시작/도착 노드 집합 지원.
3. 통제·공사 구간 자동 회피 → `isFullControl` 제외 및 심각도 기반 가산 페널티.

## 3. 문제판단 & 검수
- 초기 테스트에서 `collectAnchorNodes`가 `roadHints`의 `endNodeId`까지 시작 노드에 넣어 첫 도로(`동대구로`)가 건너뛰어지던 버그 및 도로명(`태전로`)이 구역 키워드(`태전`)에 가리던 버그를 적발·수정.
- 최소검수: `PASS (0.1s): node --test backend/tests/router.test.mjs`

## 4. 다음 행동
- Cycle 024: `/route/search` · `/route/register` 백엔드 API 및 T-800 HUD 목적지 빠른 탐색 바 UI 구현.
