# Cycle 022 — ITS trafficInfo + eventInfo 대구 바운딩박스 및 헤더 검증

## 1. 기획
- 목표: 발급된 ITS 인증키로 즉시 대구 영역(`minX=128.45..128.78`, `minY=35.75..35.98`) 소통(`trafficInfo`)·돌발(`eventInfo`)을 수집하고 `resultCode` 오류를 탐지한다.
- 대상: `backend/src/normalizer.mjs`, `backend/src/collector.mjs`, `backend/tests/normalizer.test.mjs`.

## 3. 문제판단 & 검수
- 실ITS 키 테스트 중 `its_event` 8초 타임아웃, `eventInfo` `fallbackId` 충돌, `presets.mjs` 가상 링크 ID(`DG_BB_A1`)를 실측 대구 `신천대로`/`침산로`/`동대구로`/`복현로` 링크 ID로 교체·해결.
- 최소검수: `PASS (0.4s): node --check desktop/web/app.js && node android/scripts/verify-android-specs.mjs && node --test backend/tests/*.test.mjs`
