# Cycle 019 — 구글 캘린더 ICS/JSON 파서 및 당일 이동 경로 추출기

## 1. 기획
- 목표: RFC 5545 ICS 및 Google Calendar JSON 일정에서 당일(KST) 대구 출발·도착·시각을 추출하는 `calendarSync.mjs` 구현.
- 대상: `backend/src/calendarSync.mjs`, `backend/tests/calendarSync.test.mjs`.

## 2. 예측
1. ICS 줄바꿈 폴딩/이스케이프 깨짐 → 언폴딩 후 파싱.
2. 종일 일정과 시간 지정 일정 구분 → `dateTime`은 `시작-소요-5분` 출발, 종일 일정은 장소 매칭 시 `09:00` 기준.
3. 구 명칭("북구")이 동 명칭("칠곡/태전")을 가릴 위험 → 광역 구 키워드(가중치 10) vs 동·지점 키워드(가중치 100) 점수화.

## 3. 문제판단 & 검수
- 초기 테스트에서 `"대구 북구 칠곡 태전동"`이 `"북구"`에 먼저 매칭되는 버그 발견 → 가중치 기반 `findZoneInText`로 교정 후 전수 통과.
- 최소검수: `PASS (0.1s): node --test backend/tests/calendarSync.test.mjs`

## 4. 다음 행동
- Cycle 020: `/calendar/status`, `/calendar/config`, `/calendar/sync`, `/calendar/routes` API 및 자동 등록 저장소 구현.
