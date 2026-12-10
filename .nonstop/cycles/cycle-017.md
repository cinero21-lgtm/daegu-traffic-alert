# Cycle 017 — T-800 전체 HUD 컨셉 리뉴얼 및 이미지 비율 교정

## 1. 기획
- 목표: 홈 대시보드 이미지 비율·클리핑 수정(`16:9`/`contain`), T-800 광학 HUD 전체 앱 컨셉, 범어동⇄북구 전환 UI, 단계별 API 연결 마법사 적용.
- 대상: `desktop/web/index.html`, `desktop/web/styles.css`, `desktop/web/app.js`, `DashboardScreen.kt`.

## 2. 예측
1. `height:140~220px` + `cover` 클리핑 현상 → `aspect-ratio:16/9` + `contain`/`Fit`로 눈·두개골·피스톤 전신 보존.
2. 오전/오후 전환 혼선 → `p_am_beomeo_buk` / `p_pm_buk_beomeo` 1-탭 스위처 분리.
3. API 키 연결 오류 혼란 → Encoding/Decoding 구분 안내 + `POST /config/test-live` 진단 박스 표시.

## 3. 문제판단 & 검수
- 최소검수: `PASS (0.2s): node --check desktop/web/app.js && node android/scripts/verify-android-specs.mjs && node --test backend/tests/desktop_ui.test.mjs`

## 4. 다음 행동
- Cycle 018: 맥미니 `.app` 재빌드·재설치·재실행 및 Android APK 재검증.
