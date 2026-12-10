# Cycle 011 — T-800 스플래시·카카오맵 폴리라인·대구 축 프리셋 완성

## 1. 기획
- 목표: `bg_splash_t800` 생성, `SplashScreen`, `DaeguRoutePresets`, `DaeguMapScreen` 경로 A/B 폴리라인 구현.
- 대상: `bg_splash_t800.png`, `SplashScreen.kt`, `DaeguRoutePresets.kt`, `DaeguMapScreen.kt`, `ProfileSetupScreen.kt`, `MainActivity.kt`.

## 2. 예측
1. `bg_splash_t800` 생성기 HTTP 503(2회 연속 실패) → `nonstop-recursive-dev` Pivot 적용해 검증된 `t800_ref_master.png`에서 `ffmpeg` 그라데이션 합성(`1080x2400`) 후 육안 검수 통과.
2. 카카오맵 파괴 후 레이어 접근 크래시 → `runCatching` 및 `onMapDestroy` null 처리.
3. 화면 회전마다 스플래시 재노출 → `rememberSaveable`로 세션 1회만 실행.

## 3. 문제판단 & 검수
- `verify-android-specs.mjs`에 `bg_splash_t800` 포함 6종 drawable + `ic_launcher.png` 검증 통과.
- 최소검수: `PASS (0.1s): node android/scripts/verify-android-specs.mjs`

## 4. 다음 행동
- Cycle 012: `android/scripts/build-apk.sh` 작성 및 Android SDK `platforms;android-35` 기반 실제 `:core-domain:test` · `:app:assembleDebug` 빌드 검증.
