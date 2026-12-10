# Cycle 003 — 영속 상태 저장소 및 가짜 돌발 10종 시나리오 검증

## 1. 기획
- 목표: Firestore 호환 `JsonStateStore` 구현 및 가짜 돌발 10종(타지역 필터, 좌표 매칭, 재시작 쿨다운, 악화, 조용한 시간, 장애·복구·해소, 삭제) 통합 검증.
- 대상: `backend/src/stateStore.mjs`, `backend/tests/scenarios10.test.mjs`.

## 2. 예측
1. `OUTAGE` 중 정상 스냅샷 유실 위험 → `lastHealthySnapshot` 분리 유지.
2. 재시작 시 쿨다운 초기화 위험 → JSON 원자적 영속화 후 재로드 검증.
3. 300m 밖 돌발 오발송 위험 → 칠곡IC 시나리오 포함.

## 3. 문제판단 & 검수
- 발견 결함: `evaluateProfile`이 `grade`로 `recommended.grade`를 반환해 우회(B) 가능 시 주 경로 A의 경보 등급과 `RESOLVED` 전이가 누락되는 버그 적발.
- 수정: `grade: evalA.grade` + `recommendedGrade: recommended.grade` 분리 후 10종 전수 통과.
- 최소검수: `PASS (0.1s): node --test backend/tests/scenarios10.test.mjs`

## 4. 다음 행동
- Cycle 004: Cloud Functions 핸들러(`collectTraffic`, `evaluateAndDispatch`, `syncProfile`) + FCM 디스패처 구현.
