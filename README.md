# DAEGU TRAFFIC ALERT (T-800 Optical HUD) — v0.2.1

대구광역시 실시간 교통소통·돌발 상황(`수성구 범어동 ⇄ 대구 북구` 주 이용 경로, 목적지 실시간 최단경로 탐색, 구글 캘린더 당일 일정 자동 경로)을 수집·판정하여 **Mac 데스크톱 앱**과 **Android(삼성 스마트폰) 앱**으로 즉시 안내하고 푸시 알림을 보내는 시스템입니다.

---

## 1. 최신 버전 다운로드 및 설치 (`v0.2.1`)

아래 **GitHub Releases (`v0.2.1`)** 에서 OS별 설치 파일과 실행 파일을 바로 내려받을 수 있습니다:
👉 **[GitHub Releases v0.2.1 다운로드 페이지](https://github.com/cinero21-lgtm/daegu-traffic-alert/releases/tag/v0.2.1)**

| 플랫폼 | 파일명 | 용도 | 직접 다운로드 링크 |
| :--- | :--- | :--- | :--- |
| **macOS (Apple Silicon / Mac)** | `DaeguTrafficAlert-0.2.1.dmg` | 설치 디스크 이미지 (`Applications`로 드래그 설치) | [DaeguTrafficAlert-0.2.1.dmg](https://github.com/cinero21-lgtm/daegu-traffic-alert/releases/download/v0.2.1/DaeguTrafficAlert-0.2.1.dmg) |
| **macOS (실행 번들 압축)** | `DaeguTrafficAlert-0.2.1-macOS.zip` | 압축 해제 후 즉시 `DaeguTrafficAlert.app` 실행 | [DaeguTrafficAlert-0.2.1-macOS.zip](https://github.com/cinero21-lgtm/daegu-traffic-alert/releases/download/v0.2.1/DaeguTrafficAlert-0.2.1-macOS.zip) |
| **Android (삼성 스마트폰)** | `DaeguTrafficAlert-0.2.1-android-debug.apk` | 스마트폰 단독 설치 및 실행용 APK | [DaeguTrafficAlert-0.2.1-android-debug.apk](https://github.com/cinero21-lgtm/daegu-traffic-alert/releases/download/v0.2.1/DaeguTrafficAlert-0.2.1-android-debug.apk) |
| **무결성 검증** | `SHA256SUMS.txt` | 설치 파일 SHA-256 체크섬 | [SHA256SUMS.txt](https://github.com/cinero21-lgtm/daegu-traffic-alert/releases/download/v0.2.1/SHA256SUMS.txt) |

### 설치 및 실행 방법
- **Mac (macOS):**
  1. `DaeguTrafficAlert-0.2.0.dmg`를 열고 `DaeguTrafficAlert.app`을 `Applications(응용 프로그램)` 폴더로 드래그합니다. (또는 `.zip` 압축 해제)
  2. 처음 실행 시 macOS 보안 경고가 뜨면 앱 아이콘 **우클릭 → 열기** 또는 `시스템 설정 → 개인정보 보호 및 보안 → 확인 없이 열기`를 클릭하세요.
  3. Node.js (`/opt/homebrew/bin/node` 또는 `/usr/local/bin/node`)가 설치되어 있으면 앱 실행 시 내장 백엔드가 자동 기동되고 화면이 열립니다.
- **삼성 / Android 스마트폰:**
  1. 폰에서 `DaeguTrafficAlert-0.2.0-android-debug.apk`를 다운로드한 뒤 파일 관리자(내 파일)에서 탭해 **출처를 알 수 없는 앱 설치 허용 → 설치**합니다.
  2. 집 밖 LTE/5G 환경에서도 별도 PC 서버 연결 없이 **대구시 교통포털 실데이터 + OSRM 경로 + 로컬/FCM 알림**이 단독으로 동작합니다.

---

## 2. 지금까지의 개발 현황

### 아키텍처 및 핵심 기능 (`v0.2.0` 기준)
1. **실시간 대구 교통 API 하이브리드 수집 파이프라인** (`backend/src/collector.mjs`, `normalizer.mjs`, Android `StandaloneTrafficEngine.kt`)
   - **1차 무인증 공식 실시간 소스 (`car.daegu.go.kr`):** 대구광역시 교통종합정보 포털의 정체구간(`getDelayTrafficInfo/` · 32~35+개 구간), 실시간 돌발/사고/공사(`getOutbreakList/`), 통제 현황(`getTrafficRestrictList/`)을 API 키/월간 한도 제약 없이 즉시 수신합니다.
   - **보조 유료/인증키 소스 & 한도 보호:** 국가교통정보센터(`ITS`), 공공데이터포털(`data.go.kr`), Google Maps, 카카오모빌리티 키가 설정된 경우 함께 합산하며, ITS가 월간 호출 한도 초과(`4001`)를 반환할 경우 30분 쿨다운으로 격리해 장애(`OUTAGE`) 전파 없이 대구 포털 실데이터(`OK`)로 정상 동작합니다.
2. **실시간 최단시간 자가용 경로 탐색** (`backend/src/router.mjs`, `googleMapsRouter.mjs`)
   - Google Maps Directions / 카카오모빌리티 / ITS 9,004링크 Dijkstra 그래프 탐색과 함께, 키가 없어도 동작하는 **OSRM (`router.project-osrm.org`) 실도로 경로 + 실시간 대구 정체·돌발 지연 보정**을 제공합니다.
3. **1.5초 이내 무정지 실시간 운행 지도 모드 (`IDLE → LOADING → DRIVING`)**
   - `desktop/web/` (`locationTracker.mjs`, `roadEventDetector.mjs`, `alertCardStack.mjs`, `drivingMapController.mjs`) & Android `DaeguMapScreen.kt`:
   - `바로 운행 시작` 클릭 시 GPS/API 응답을 기다리느라 멈추지 않고 **1.5초 이내에 즉시 운행 지도**로 진입하며(기본 좌표: 대구 수성구 범어동 `35.8589, 128.6306`), 이후 GPS(`watchPosition`)와 공공데이터 이벤트는 백그라운드에서 자동 갱신됩니다.
   - 진행 방향(`heading`)에 따라 회전하는 **발광 점멸 포인터(화살표 ⇄ 자동차 전환)**, **내비 모드(Z17·자동 추적) ⇄ 지도 모드(Z13·2D 북쪽 고정)**, **`내 위치로 복귀` 버튼**, 우측 상단 **최대 3개 슬라이드 알림 카드 스택**(`pointer-events: none` 오버레이 투과 적용으로 지도 드래그/휠 줌 간섭 없음)을 지원합니다.
4. **구글 캘린더 연동 & 삼성폰 FCM 푸시**
   - 비공개 iCal(ICS) URL 연동으로 당일 일정 장소 기반 출퇴근/방문 경로 자동 등록 (`backend/src/calendarSync.mjs`).
   - Firebase Admin 서비스 계정 연동으로 Mac 서버·삼성폰(`com.daegu.trafficalert`) 간 FCM 실시간 푸시 및 로컬 알림 지원 (`backend/src/fcmDispatcher.mjs`).

---

## 3. 소스 구조
- `backend/`: Node.js ESM 수집기(`collector.mjs`), 정규화(`normalizer.mjs`), 지연 판정 엔진(`engine.mjs`), OSRM/Google/ITS 라우터(`router.mjs`, `googleMapsRouter.mjs`), 캘린더 동기화(`calendarSync.mjs`), HTTP 서버(`server.mjs`), Firebase Cloud Functions(`functions/`)
- `desktop/`: macOS 네이티브 앱 (`Swift AppKit + WKWebView` + 내장 Node 백엔드 + T-800 Optical HUD 웹 UI)
- `android/`: Android 네이티브 앱 (`Kotlin + Jetpack Compose + Room(KSP) + DataStore + WebView Google/OSM 지도 + Glance 위젯 + WorkManager + FCM`)
- `assets/`: T-800 HUD 그래픽 리소스

---

## 4. 개발자 빌드 및 테스트

```bash
# 1. 백엔드·프런트엔드 단위/통합 테스트 및 구문 검사
zsh .nonstop/run-minimal-check.sh "node --check desktop/web/app.js && node --test backend/tests/*.test.mjs" 30

# 2. 실시간 대구 교통 API 수집 테스트
node backend/scripts/verify-live-apis.mjs

# 3. Mac mini 앱(.app) 빌드 및 설치
zsh desktop/macos/build-and-install.sh

# 4. Android Kotlin 단위 테스트 및 Debug APK 빌드 (JDK 17 + ANDROID_HOME 필요)
cd android && gradle :core-domain:test :app:assembleDebug --no-daemon
```

## 5. 보안 및 환경변수
- API 키(`ITS_API_KEY`, `DAEGU_TRAFFIC_API_KEY`, `DAEGU_INCIDENT_API_KEY`, `GOOGLE_MAPS_API_KEY`, `KAKAO_REST_API_KEY`, `GOOGLE_CALENDAR_ICS_URL`) 및 `google-services.json`, 서비스 계정 JSON은 `.gitignore`에 의해 Git 저장소에 포함되지 않습니다.
- Mac 앱은 로컬 전용 경로 `~/Library/Application Support/DaeguTrafficAlert/.env`(권한 `0600`)에 키를 저장합니다.
