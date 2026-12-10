# Cycle 014 — T-800 HUD 데스크톱 UI 구현

## 1. 기획
- 목표: 스플래시, 3초 판단 대시보드, 대구 A/B 캔버스 지도, 돌발 목록/상세, 프로필·API 키 설정, PC 시뮬레이터 UI 구현.
- 대상: `desktop/web/index.html`, `desktop/web/styles.css`, `desktop/web/app.js`, `backend/tests/desktop_ui.test.mjs`.

## 2. 예측
1. `innerHTML` XSS 위험 → `esc()` 이스케이프 함수 전수 적용.
2. 네이티브 앱 vs 브라우저 알림 분기 → `webkit.messageHandlers.daeguNotify` + Web Notification + HUD 토스트 지원.
3. 레티나 캔버스 흐림 → `devicePixelRatio` 스케일링 적용.

## 3. 문제판단 & 검수
- `node --check desktop/web/app.js` 구문 검사 및 HTML/CSS/JS/PNG 실제 스트림 서빙 테스트 통과.
- 최소검수: `PASS (0.1s): node --check desktop/web/app.js && node --test backend/tests/desktop_ui.test.mjs`

## 4. 다음 행동
- Cycle 015: `desktop/macos/main.swift` 컴파일 + `.icns` 아이콘 + `DaeguTrafficAlert.app` 번들 패키징·설치·실행 검증.
