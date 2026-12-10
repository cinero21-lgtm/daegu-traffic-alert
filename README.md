# DAEGU TRAFFIC ALERT (T-800 Optical HUD)

대구광역시 출퇴근 경로(`오전 수성구 범어동 → 대구 북구` / `오후 대구 북구 → 수성구 범어동` + 구글 캘린더 당일 일정 자동 경로)의 정체·차량 이동교통량 급증·도로 공사·돌발 상황을 서버에서 수집·판정해 출발 권장 시각과 1줄 이유를 알리는 프로젝트입니다.

## 구성
- `backend/`: Node.js ESM 수집기·정규화·지연 판정 엔진·구글 캘린더 ICS/JSON 파서·HTTP 서버 및 Firebase Cloud Functions 어댑터
- `desktop/`: Mac mini 네이티브 앱(`Swift AppKit + WKWebView` + 내장 백엔드 + T-800 HUD 웹 UI)
- `android/`: Android 네이티브(`Kotlin + Jetpack Compose + Room(KSP) + DataStore + KakaoMap + Glance Widget + FCM`)
- `assets/`: T-800 기준/파생 이미지 자산(`t800_ref_master.png` 외 6종)
- `.nonstop/`: `nonstop-recursive-dev` 상태 추적(`NORTH_STAR.md`, `ROADMAP.md`, `state.json`, `BLOCKED.md`, `cycles/`)

## 빠른 검증
```bash
# 1. 백엔드 전체 단위/통합 테스트 + 웹 JS + Android 정적 명세 검증
zsh .nonstop/run-minimal-check.sh "node --check desktop/web/app.js && node android/scripts/verify-android-specs.mjs && node --test backend/tests/*.test.mjs" 30

# 2. Mac mini 앱 빌드 및 설치
zsh desktop/macos/build-and-install.sh

# 3. Android Kotlin 테스트 및 Debug APK 빌드 (ANDROID_HOME 필요)
bash android/scripts/build-apk.sh
```

## 보안 및 환경변수
- API 키(`DAEGU_TRAFFIC_API_KEY`, `DAEGU_INCIDENT_API_KEY`, `ITS_API_KEY`, `GOOGLE_CALENDAR_ICS_URL`)는 절대 Git에 커밋하지 마세요.
- Mac mini 앱은 `~/Library/Application Support/DaeguTrafficAlert/.env`(권한 `0600`)에 저장합니다.
