# Cycle 018 — 맥미니 앱 재빌드·재설치·재실행 및 Android APK 재빌드

## 1. 기획
- 목표: T-800 전체 HUD·비율 교정·범어동⇄북구 프리셋을 반영한 맥미니 `.app` 및 Android APK 재빌드·실행 검증.
- 대상: `DaeguTrafficAlert.app`, `app-debug.apk`, `.nonstop/` 상태 파일.

## 2. 예측
1. 이전 실행의 자식 `server.mjs` 프로세스가 포트 `18787`을 점유해 구 프리셋이 응답될 위험 → `pkill -f "DaeguTrafficAlert.app"`로 구 프로세스 일괄 정리 후 재기동.

## 3. 문제판단 & 검수
- 1차 재기동 시 구 Node PID(`80081`)가 남아 `18787`에서 구 프리셋이 응답되는 문제를 `pgrep`+`/presets` 검수로 즉시 적발해 정리 후 재검증.
- 실프로세스 확인: `80614` + `80618`, `GET /presets` → `beomeo_to_buk_am`, `UI_HTTP=200`.
- Android `:core-domain:test :app:assembleDebug` → `BUILD SUCCESSFUL in 7s`.
- 전체 스위트: `PASS (0.2s): node --check desktop/web/app.js && node android/scripts/verify-android-specs.mjs && node --test backend/tests/*.test.mjs`
