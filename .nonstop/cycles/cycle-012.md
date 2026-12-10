# Cycle 012 — Android SDK 35 설치 및 실제 Debug APK 빌드 완주

## 1. 기획
- 목표: `DaeguRoutePresetsTest.kt`, `build-apk.sh` 추가 및 실제 `:core-domain:test` · `:app:assembleDebug` APK 빌드.
- 대상: `DaeguRoutePresetsTest.kt`, `android/scripts/build-apk.sh`, `android/build.gradle.kts`, `android/app/build.gradle.kts`, `LocalStorage.kt`, `DaeguMapScreen.kt`.

## 2. 예측
1. `platforms;android-35` 미설치 → `sdkmanager`로 `platforms;android-35`, `build-tools;35.0.0`, `platform-tools` 설치 후 `local.properties` 연결.
2. `kapt` + Room `2.6.1`이 Kotlin `2.2.21` 메타데이터 버전과 충돌 → `KSP 2.2.21-2.0.4` + `Room 2.7.1`로 즉시 Pivot해 해결.
3. 크로스 모듈 스마트캐스트(`routeBEstimatedMin`, `incidentLat`) → 로컬 불변 변수 바인딩으로 해결.

## 3. 문제판단 & 검수
- `:core-domain:test` + `:app:assembleDebug` 43개 Gradle 태스크 통과 및 `app-debug.apk` 생성 확인.
- 전체 정적/백엔드 검수: `PASS (0.2s): node android/scripts/verify-android-specs.mjs && node --test backend/tests/*.test.mjs`

## 4. 다음 행동
- `.nonstop/BLOCKED.md`의 외부 키(`KAKAO_MAP_APP_KEY`, `google-services.json`, 공공데이터 키) 입력 후 재빌드·실기기 설치 및 7일 병행 검증.
