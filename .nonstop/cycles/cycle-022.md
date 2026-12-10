# Cycle 022 — ITS trafficInfo + eventInfo 대구 바운딩박스 및 헤더 검증

## 1. 기획
- 목표: 발급된 ITS 인증키로 즉시 대구 영역(`minX=128.45..128.78`, `minY=35.75..35.98`) 소통(`trafficInfo`)·돌발(`eventInfo`)을 수집하고 `resultCode` 오류를 탐지한다.
- 대상: `backend/src/normalizer.mjs`, `backend/src/collector.mjs`, `backend/tests/normalizer.test.mjs`.

## 2. 예측
1. ITS `eventType`이 영문 코드(`acc`, `cor`, `wea`)로 내려올 때 `OTHER`로 분류될 위험 → `mapIncidentCategory`에 영문 코드 매핑 추가.
2. API 키 오류 시 HTTP 200 본문에 `header.resultCode != "0"/"00"`만 내려와 빈 성공으로 오인될 위험 → `assertHeaderOk`로 명시적 에러 발생.
