# Cycle 021 — T-800 HUD 구글 캘린더 자동 경로 UI 및 맥미니 재실행

## 1. 기획
- 목표: 사이드바/대시보드 당일 캘린더 자동 경로 UI, `04. 설정` iCal 연동 가이드·즉시 동기화, Android `TrafficApiClient` 캘린더 동기화 추가, 맥미니 앱 재설치·실행.
- 대상: `desktop/web/index.html`, `desktop/web/styles.css`, `desktop/web/app.js`, `TrafficApiClient.kt`.

## 2. 예측
1. 오늘 일정 중 대구 장소가 없을 때 빈 화면 오인 방지 → 오늘 일정 N건 확인 및 기본 경로 유지 안내 + 샘플 대구 일정 체험 버튼 제공.
2. 미설정 시 `/calendar/sync` 400 응답으로 `boot()` 중단 방지 → `try/catch` 격리.

## 3. 문제판단 & 검수
- `cinero21@gmail.com`의 실제 오늘(`2026-12-11`) 구글 캘린더 4건이 `calendar-cache.json` 경유로 맥미니 앱(`80962`/`80967`, `18788`) 시작 시 자동 동기화됨을 `curl /calendar/status`·`/calendar/routes`로 실증.
- Android `:core-domain:test :app:assembleDebug` → `BUILD SUCCESSFUL in 1s`.
- 전체 스위트: `PASS (0.2s): node --check desktop/web/app.js && node android/scripts/verify-android-specs.mjs && node --test backend/tests/*.test.mjs`
