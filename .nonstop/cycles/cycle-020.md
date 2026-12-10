# Cycle 020 — 백엔드 /calendar/* API 및 당일 자동 등록

## 1. 기획
- 목표: `/calendar/status`, `/calendar/config`, `/calendar/sync`, `/calendar/routes` 및 구날짜 프로필 자동 정리 구현.
- 대상: `backend/src/stateStore.mjs`, `backend/src/server.mjs`, `backend/tests/calendar_api.test.mjs`.

## 2. 예측
1. 구날짜 `p_cal_*` 프로필 잔존 → `purgeStaleCalendarProfiles`로 당일 외 자동 정리.
2. ICS URL 비밀 토큰 노출 → `.env`(`0600`) 저장 및 응답에 마스킹(`hasIcsUrl`만 반환).
3. ICS URL 미설정 환경 → `ICS URL` → `body.events` → `calendar-cache.json` 순차 지원.

## 3. 문제판단 & 검수
- 최소검수: `PASS (0.1s): node --test backend/tests/calendar_api.test.mjs`

## 4. 다음 행동
- Cycle 021: T-800 HUD 구글 캘린더 자동 경로 UI·연동 가이드, Android API 클라이언트 반영, 맥미니 `.app` 재설치·재실행.
