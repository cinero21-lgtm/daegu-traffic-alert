# Cycle 016 — 범어동⇄북구 주 경로 및 혼잡·교통량 급증·공사 판정

## 1. 기획
- 목표: 오전 `수성구(범어동)→대구 북구` / 오후 `대구 북구→수성구(범어동)` 기본 프리셋, 교통량 급증·도로 혼잡·도로 공사 원인 판별 및 `/config/test-live` 진단 추가.
- 대상: `presets.mjs`, `DaeguRoutePresets.kt`, `DaeguRoutePresetsTest.kt`, `engine.mjs`, `server.mjs`, `engine.test.mjs`, `desktop_api.test.mjs`.

## 2. 예측
1. 돌발 없는 속도 급락 시 단순 '정체' 오출력 → `classifyCauseTag`로 `TRAFFIC_SURGE`/`CONGESTION`/`CONSTRUCTION` 구분.
2. 오전·오후 역방향 링크 혼선 → `beomeo_to_buk_am`과 `buk_to_beomeo_pm` 분리 정의.

## 3. 문제판단 & 검수
- `congestedSegments` 및 `causeTag`가 `/dashboard/:id` DTO에 포함됨을 확인.
- 최소검수: `PASS (0.1s): node --test backend/tests/engine.test.mjs backend/tests/desktop_api.test.mjs`

## 4. 다음 행동
- Cycle 017: T-800 전체 앱 HUD 디자인 리뉴얼(이미지 비율·눈 클리핑 수정, 전후면 스캔 HUD, 상세 API 연결 마법사) + Android 비율 수정.
