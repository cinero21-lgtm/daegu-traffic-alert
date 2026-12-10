# Cycle 010 — Android Room KAPT·BuildConfig 및 HTTP 동기화 클라이언트

## 1. 기획
- 목표: `kapt(room-compiler)`·조건부 `google-services`·`BuildConfig`·`strings.xml`·`network_security_config`·`TrafficApiClient`·`ProfileSyncRepository` 구현.
- 대상: `android/build.gradle.kts`, `android/app/build.gradle.kts`, `TrafficApiClient.kt`, `DaeguTrafficApp.kt`, `MainActivity.kt`, `TrafficFcmService.kt`.

## 2. 예측
1. `google-services.json` 미존재 시 빌드 실패 → 존재 여부 조건부 플러그인 적용 및 `FirebaseApp.getApps()` 체크.
2. 서버 미기동/오프라인 시 앱 크래시 → `Dispatchers.IO`, 5초 타임아웃, `Result` 로컬 폴백.
3. `room-compiler` 누락 시 런타임 크래시 → Kotlin 2.2.21 내장 `kapt` 적용.

## 3. 문제판단 & 검수
- `verify-android-specs.mjs`에 `TODO` 0건 및 필수 XML/Proguard 리소스 검증 추가 후 통과.
- 최소검수: `PASS (0.1s): node android/scripts/verify-android-specs.mjs`

## 4. 다음 행동
- Cycle 011: `bg_splash_t800` 자산 생성 및 스플래시 화면, 카카오맵 폴리라인/돌발 마커 렌더링, 대구 축 프리셋 선택기 구현.
