# Cycle 005 — Android 골격, Room·DataStore 모델 및 T-800 HUD 테마

## 1. 기획
- 목표: `android/` 멀티모듈(`core-domain`, `app`), 위치권한 없는 매니페스트, Room/DataStore, T-800 테마 토큰 구현.
- 대상: `android/settings.gradle.kts`, `android/build.gradle.kts`, `TrafficModels.kt`, `LocalStorage.kt`, `T800Theme.kt`.

## 2. 예측
1. `ACCESS_BACKGROUND_LOCATION` 혼입 위험 → `POST_NOTIFICATIONS`·`INTERNET`만 선언.
2. Compose 둥근 모서리 혼입 위험 → `RectangleShape` + `T800HudPanel` 코너 브래킷 구현.
3. Gradle 데몬이 샌드박스에서 소켓 연결 실패(2회 확인) → `BLOCKED.md` 기록 후 정적 명세 검증기로 Pivot.

## 3. 문제판단 & 검수
- 초기 정적 검증에서 XML 주석 내 `ACCESS_BACKGROUND_LOCATION` 문자열이 오탐됨 → 주석 제거 후 태그 검사로 수정.
- 최소검수: `PASS (0.0s): node android/scripts/verify-android-specs.mjs` (APK/JVM 컴파일은 `BLOCKED.md` 기재).

## 4. 다음 행동
- Cycle 006: 홈 대시보드·돌발 목록·알림 상세(외부 내비 딥링크)·프로필 설정·빈/오류/권한 거부 화면 구현.
