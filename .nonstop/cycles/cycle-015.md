# Cycle 015 — macOS 네이티브 .app 빌드·설치·실행 검증

## 1. 기획
- 목표: `DaeguTrafficAlert.app`(Swift AppKit/WKWebView + 내장 Node 백엔드 + T-800 `.icns` + macOS 알림 브리지) 빌드·설치·실행.
- 대상: `desktop/macos/main.swift`, `desktop/macos/Info.plist`, `desktop/macos/build-and-install.sh`.

## 2. 예측
1. `iconutil`의 `$TMPDIR` 샌드박스 제한 → 순수 Python `.icns`(`ic08/ic09/ic10`) 바이너리 빌더로 우회.
2. Swift `bind()`가 `NSObject` 메서드와 충돌 → `Darwin.bind(...)` 명시.
3. 백엔드 포트/경로 문제 → `18787..18815` 자동 탐색, `/opt/homebrew/bin/node` 절대 경로 및 `Application Support/DaeguTrafficAlert` 저장소 분리.

## 3. 문제판단 & 검수
- `/Users/luna/Applications/DaeguTrafficAlert.app` 및 `/Applications/DaeguTrafficAlert.app` 설치 및 실행 완료.
- 실프로세스 확인: PID `80067`(Swift 앱) + `80081`(Node 백엔드), `/health` `200`, `/` `UI_HTTP=200`.
- 전체 스위트: `PASS (0.3s): node --check desktop/web/app.js && node android/scripts/verify-android-specs.mjs && node --test backend/tests/*.test.mjs`
