# HANDOFF — Daegu Traffic Alert (T-800 HUD)

- **갱신 시각:** 2026-12-17
- **기준 빌드:** Android **`B52`** (`DTA-b52.apk`, GitHub Release `b52`) — `[★ 위치등록]` 스마트 등록 팝업(지도 중심/GPS 선택 + 이름/프리셋) + 지도 위 5각 황금 `★` 별 마커·이름 라벨·탭 시 정체예상/실시간 CCTV 직결 카드 + 4신호 종합 단기 정체예상 엔진(`CongestionForecastEngine`, 속도 급락 추세·2.5km 인접 돌발 전파·온디바이스 요일×시간대 EMA 기준선·코어 저속) 및 포그라운드/백그라운드 `⚠️ 정체 예상` 푸시 알림 구현
- **현재 작업 브랜치:** `handoff/ui-cctv-fixes` (기준 `main` = `b9eab2b`, 이 브랜치 빌드 번호 = **`B49`**)
- **저장소:** https://github.com/cinero21-lgtm/daegu-traffic-alert (public open-source, MIT License, default branch: `main`)

---

## 0. 핸드오프 — 브랜치 `handoff/ui-cctv-fixes` (지점 탭 연결 CCTV · UI/접근성 · 숨은 오류 수정)

> `main`(`b9eab2b`, B48)을 기준으로 새 브랜치에서 진행한 작업을 이어받기 위한 문서다.
> 아래 1~4장(기존 B24~B48 이력)은 그대로 유효하며, 이 브랜치의 변경은 1장 표의 `B49` 행과 이 0장에 함께 정리했다.
> 커밋은 리베이스 기준으로 `main` 최신 위에 올라가 있고, `build-number.txt`는 B48 릴리스와 versionCode가 겹치지 않도록 `49`로 올렸다.

### 0.1 이번에 바뀐 것 (요약)

**A. 지도에서 임의 지점을 탭하면 "그 지점을 비추는 CCTV" 우선 검색 → 영상 재생 (신규 기능)**

- 동작: 지도에서 핀·CCTV 점·팝업이 아닌 **빈 곳을 탭**하면 그 좌표를 기준으로 앱이 이미 수집해 둔 공개 CCTV 후보를 찾아 **하단 패널**에 목록으로 보여주고, 항목을 탭하면 기존 네이티브 HLS 플레이어(`DaeguCctvPlayerDialog`)로 **선택한 카메라부터** 즉시 재생한다.
- **"가장 가까운 거리순"만 쓰지 않은 이유:** 대구 ATMS CCTV 카탈로그(`POST https://car.daegu.go.kr/map/ajax/getCCTVList/`)에는 **도로명·구간·방향 필드가 없고** `facNm`(교차로/시설명) + 좌표 + 채널만 내려온다. 연결 정보로 쓸 수 있는 유일한 축이 지점 대표 지명이라서:
  1. 탭 지점의 대표 지명(`StandaloneTrafficEngine.nearestDaeguLocationLabel`, 2.2km 내 핀포인트 테이블 기준)과 CCTV 이름(`facNm`)이 정규화 후 일치(2자 이상 포함 관계)하면 그 CCTV를 **최우선**으로 올리고 `★` + "지점 이름 일치"로 표시.
  2. 일치하는 CCTV가 없으면 **직선거리 최접순**으로 폴백하고 패널 제목에 `직선거리 최접순`이라고 근거를 그대로 표기.
  - 좌표 폴백 라벨(`대구 (35.123, 129.456)`)은 지명이 아니므로 이름 비교에서 제외하고, 1자 토큰은 일반어 오인 매칭을 막기 위해 제외한다.
- 범위: 반경 5km 후보 12대 → 상위 5대 표시(가까운 순). 카드가 아니라 **하단 패널**이며 기존 기록 패널과 같은 HUD 스타일.
- 기존 동작 보존: 지도 위 파란 CCTV 점 탭(즉시 재생)·핀포인트 탭(팝업) 경로는 바꾸지 않았고, 빈 지도 탭에만 새 콜백이 걸린다.
- 위치: `DaeguMapScreen.kt` `onMapTapNearbyCctv`(476~502), 목록 패널(695~767), 플레이어 호출(770~785) / `LeafletTrafficMapView.kt` `onMapTap` 콜백(441, 687, 860) / `DaeguCctvPlayerDialog.kt` `initialIndex`(78~88).

**B. UI·접근성 수정 (27건)**

- 터치 영역 48dp 이상 + `Role.Button` 시맨틱(지도 컨트롤, 닫기 버튼, 하단 토글, 카드 ✕, CCTV 다이얼로그).
- 10/11sp 글자 -> 12sp 최소(지도 라벨, 범례, 카드, CCTV 다이얼로그). `T800Theme.kt`에 `labelSmall` 12sp 토큰 추가.
- 라이트맵 지명색 `#64748B` -> `#334155`(명도 대비 4.1:1 -> 8.7:1), 9자 잘림 라벨 -> 말줄임표 + 화면 폭 클램프.
- 지도 범례·하단 토글·CCTV 칩 `Row` 가로 스크롤, `contentDescription` 다수 추가.
- 좌표 표기 4자리 -> 3자리 + `Locale.US`.

**C. 숨은 오류 수정 (13건)** — 상세 이유는 0.2 파일 표에.

### 0.2 변경 파일 목록과 변경 이유

| 파일 | 변경 이유 |
| :--- | :--- |
| `android/app/src/main/java/com/daegu/trafficalert/MainActivity.kt` | `navBusy`가 항상 false로만 설정돼 로딩 표시가 죽어 있었고, 실패해도 지도 화면으로 넘어가 `navError`가 보이지 않던 문제 수정(진행 중 true -> 완료 false, 실패 시 대시보드 유지 + 오류 문구). `startImmediateNavigation()`이 이미 `Result<ActiveNavigationSession>`을 반환하는데 `runCatching`으로 한 번 더 감싸 **이중 Result**가 되던 컴파일 오류 수정. 조합(composition) 중 `readLastKnownGps()` 동기 호출을 30초 주기 상태로 이관. `hasSavedProfile`로 "경로 미설정"과 "로딩 중" 구분. |
| `.../data/CommuteMonitorWorker.kt` | 수집 결과가 `OUTAGE`인데도 `Result.success()`를 반환해 WorkManager 재시도가 동작하지 않던 문제를 `Result.retry()`로 수정. |
| `.../data/LocalStorage.kt` | 프로필의 `displayArea`(예: "수성구(범어동) -> 대구 북구")를 스냅샷에 저장/복원하기 위한 `DISPLAY_AREA` DataStore 키 추가. |
| `.../data/StandaloneTrafficEngine.kt` | 시각 저장을 UTC ISO로 통일하고 스냅샷에 `displayArea`를 채움(프리셋 판별·시각 어긋남 문제의 기반 수정). |
| `.../data/TrafficApiClient.kt` | 백엔드 호출 타임아웃을 5초 -> 연결 8초/읽기 15초로 조정. |
| `.../fcm/TrafficFcmService.kt` | 서비스 종료 시 `serviceScope.cancel()` 누수 수정. 알림 작은 아이콘을 래스터 -> 벡터(`ic_stat_traffic`)로 교체(알파 마스크 깨짐 방지). 시각 표기를 `IsoTimeLabel.hhmm()`으로 교체. |
| `.../ui/components/DaeguCctvPlayerDialog.kt` | `initialIndex` 추가(지점 탭 CCTV 목록에서 고른 카메라부터 재생). 48dp 터치 + 시맨틱, 12sp 최소 글자, 칩 가로 스크롤, "공식 뷰어 열기" 실패 시 Toast 안내. |
| `.../ui/components/LeafletTrafficMapView.kt` | 타일 `LruCache`를 개수 -> **바이트 상한 24MB**(`sizeOf = w*h*4`), 첨부 이미지 `inSampleSize` 샘플링, `Paint.textSize` px 변환, 탭/히트 반경 dp 변환, `worstPin`을 `firstOrNull` -> `maxWithOrNull`(등급 최악값), 팝업 배지/거리 실시간 재계산, 라벨 ellipsis/클램프, 라이트맵 대비, 48dp+시맨틱, **`onMapTap` 콜백** 추가. |
| `.../ui/screens/DaeguMapScreen.kt` | **지점 탭 연결 CCTV 기능**(0.1-A), `IsoTimeLabel`, `displayArea` 우선 프리셋 판별(오후 프리셋 미적용 수정), `selectedRoute` 스냅샷 동기화, 카드 자동 닫힘 타이머에 마지막 상호작용 반영, 카드 정렬 거리순 -> 위험도(적색->주황->노랑)->거리, GPS 미수신 시 기본좌표(범어동) 스캔/알림 제거, 하드코딩 "25분" 제거, 좌표 3자리, 48dp, 가로 스크롤. |
| `.../ui/screens/DashboardScreen.kt` | 위치 권한 상태를 `DisposableEffect(ON_RESUME)`로 재확인, 지도 높이 `coerceAtLeast(640.dp)` -> `coerceIn(280.dp, 화면높이)`, 12sp, 범례 가로 스크롤, 48dp+시맨틱, 로딩/미설정 상태 구분(`hasSavedProfile`). **리베이스 병합:** 업스트림 B48의 자주길 관리 행(Row)을 유지하면서 그 안의 10sp 텍스트를 12sp로, 관리 버튼에 48dp+시맨틱을 적용. |
| `.../ui/screens/ProfileSetupScreen.kt` | `HH:mm` 입력 검증(`sanitizeHmInput`) 추가, 평문(`http://`) 서버 URL 전송 경고(`isCleartextBlocked`) 추가. |
| `.../ui/theme/T800Theme.kt` | `labelSmall` 12sp 토큰, 48dp 최소 터치 + `Role.Button`을 보장하는 `HudChipButton` 헬퍼 추가. |
| `android/app/src/main/res/drawable/ic_stat_traffic.xml` | **신규.** 알림 small icon용 24dp 벡터(알파 마스크). |
| `android/core-domain/src/main/kotlin/com/daegu/trafficalert/domain/TrafficModels.kt` | `IsoTimeLabel`(ISO 문자열 -> `HH:mm` 안전 추출) 추가, `RouteDashboardSnapshot.displayArea` 필드 추가. |
| `android/build-number.txt` | 48 -> **49**. 업스트림에 이미 B48 릴리스가 있어 versionCode 충돌을 피하기 위함. |
| `HANDOFF.md` | 이 문서. |

### 0.3 API 연결이 필요한 지점 (키는 코드에 넣지 않음)

**원칙:** 키/자격증명은 코드·저장소에 넣지 않는다. 빌드 타임 환경변수(`android/app/build.gradle.kts:25~33`의 `buildConfigField`) 또는 앱 안 "실외 API/서버 설정" 화면 입력 중 하나로만 주입한다.

| 용도 | 호출부(파일:행) | 필요한 인증/설정 | 넣는 위치 | 키가 없을 때 |
| :--- | :--- | :--- | :--- | :--- |
| 대구 ATMS CCTV 목록 | `StandaloneTrafficEngine.kt:1020` (`getCCTVList`) | 없음(무인증) | - | 항상 동작 |
| 대구 ATMS CCTV HLS 영상 | `CctvMatcher.buildDaeguHlsUrl`, `DaeguCctvPlayerDialog.kt:270` | 없음(Referer 헤더만) | - | 항상 동작 |
| 대구 실시간 소통 WMS | `StandaloneTrafficEngine.kt:906` | 없음 | - | 항상 동작 |
| 대구 돌발/공사/지체 | `StandaloneTrafficEngine.kt:818, 832, 868` | 없음 | - | 항상 동작 |
| OSRM 경로 | `StandaloneTrafficEngine.kt:963` | 없음 | - | 항상 동작 |
| ITS CCTV(고속/국도) | `StandaloneTrafficEngine.kt:1097` `openapi.its.go.kr:9443/cctvInfo` | `ITS_API_KEY` (data.go.kr/ITS 인증키) | ① 앱 설정 화면 `ProfileSetupScreen.kt:481~496` -> `LocalStorage.saveOutdoorConfig`(`LocalStorage.kt:272`) ② 또는 빌드 환경변수 `ITS_API_KEY` | ITS CCTV 미사용, 상태 문구 "대구 ATMS N대 단독 (ITS 미입력)" |
| ITS 실시간 소통/돌발 | `StandaloneTrafficEngine.kt:1156, 1170` | 같은 `ITS_API_KEY` | 위와 동일 | ITS 데이터 미수집 |
| Google 경로(교통 반영 소요시간) | `StandaloneTrafficEngine.kt:545` `queryGoogleDirections` | `GOOGLE_MAPS_API_KEY` | 앱 설정 화면 `ProfileSetupScreen.kt` 또는 빌드 환경변수 `GOOGLE_MAPS_API_KEY` | OSRM 기반 경로 사용 |
| 자체 백엔드 서버 | `TrafficApiClient.kt:39` `baseUrl = BuildConfig.BACKEND_BASE_URL`, `LocalStorage.kt:168~169` | 서버 URL(키 아님) | 앱 설정 화면 `serverUrlInput`(`ProfileSetupScreen.kt:481`) 또는 빌드 환경변수 `DAEGU_BACKEND_URL` | 기본 URL 비어 있으면 즉시 경로 조회 실패 -> 오류 문구 표시(0.2 MainActivity 참고) |
| Kakao Map SDK | `DaeguTrafficApp.kt:13~14` | `KAKAO_MAP_APP_KEY` | 빌드 환경변수 `KAKAO_MAP_APP_KEY`(`build.gradle.kts:25,29,30`) | 미사용 SDK라 없어도 무해 |
| FCM 푸시 | `android/app/build.gradle.kts`의 `google-services.json` 존재 시에만 플러그인 적용 | Firebase 서비스 계정/구글서비스 JSON | 저장소 밖(로컬)에만 두고 커밋 금지(`google-services.json`은 .gitignore 대상) | FCM 없이 로컬 알림만 동작 |

- **실제 API 응답은 이번 작업에서 새로 호출해 확인하지 않았다.** 기존 코드에 있던 엔드포인트·헤더·무인증 여부를 그대로 재사용했고, 키는 어떤 파일에도 기록하지 않았다.

### 0.4 빌드·검증 결과

- **Gradle:** `:core-domain:test` + `:app:assembleDebug` -> **BUILD SUCCESSFUL**. (컴파일 경고 2건은 기존 `LocalLifecycleOwner` deprecated 경고)
- **core-domain JUnit:** 19 tests / 0 failures.
- **백엔드 Node 테스트:** 저장소 루트에서 `node --test --test-concurrency=1 backend/tests/*.test.mjs` -> 34/34 통과. (`calendar_api` 1건은 동시 실행 시 flaky)
- **안드로이드 스펙 검증:** `node android/scripts/verify-android-specs.mjs` -> `ANDROID_SPEC_OK`.
- **APK:** `com.daegu.trafficalert`, `versionCode 49`, `versionName 0.3.49`, minSdk 26, targetSdk 35.
- **실기기/에뮬레이터 실행 검증은 하지 않았다.** (adb 연결 기기 없음, 에뮬레이터 미설치) -> UI 배치·CCTV 실제 영상 재생은 컴파일/정적/단위테스트까지만 확인된 상태다.

### 0.5 남은 한계와 주의사항

1. **"지점을 비추는 CCTV" 판정은 확정적이지 않다.** 대구 ATMS 카탈로그에 도로명/구간/방향이 없어 `facNm` 이름 일치 -> 최접순 폴백으로 근사했다. 지명 일치가 없으면 직선거리 최접순이므로, 실제로 그 지점을 비추는 CCTV가 맞는지는 현장에서 영상으로 확인해야 한다.
2. **CCTV 후보 반경 5km는 고정값**이다. 도심 외곽은 후보가 0~1대일 수 있다.
3. **실기기 미검증 항목:** 48dp 터치 레이아웃, 12sp 가독성, 하단 패널이 기존 하단 토글/카드와 겹치지 않는지(패널 `bottom = 108.dp`, 높이 최대 240dp), CCTV 영상 재생.
4. **리베이스 병합 1건:** `DashboardScreen.kt`의 자주길 관리 행. 업스트림 B48 구조를 유지하고 우리 48dp/12sp만 얹었으니, 그 행의 레이아웃을 바꿀 때는 두 변경을 함께 고려해야 한다.
5. **권고만 남긴 것(코드 변경 안 함):** 죽은 코드 약 560줄(`AndroidMapJsBridge`, `buildDrivingMapHtml`), 미사용 KakaoMap SDK 의존, OSM attribution 누락, 백엔드 20초/30초 중복 수집, `calendar_api` 테스트 flaky, ITS 키 저장 방식.
6. **배포용 APK/QR/툴체인은 저장소에 커밋하지 않는다.** `.gitignore`가 `*.apk`, `dist/`, `android/**/build/`, `android/.gradle/`, `android/.kotlin/`, `toolchain/`를 제외한다. 키·인증 정보도 어떤 파일에도 없다.
7. **브랜치 push는 이 PC에 GitHub 인증이 없으면 로컬 커밋까지만** 되어 있을 수 있다. 그 경우 사용자가 인증 후 `git push -u origin handoff/ui-cctv-fixes`를 실행하면 된다.

---

## 1. 현재 구현 완료 상태 (`B24` → `B29`)

| 빌드 | 핵심 반영 사항 | 핵심 파일 |
| :---: | :--- | :--- |
| `B24` | Android 15(`targetSdk=35`) edge-to-edge 인셋(`enableEdgeToEdge` + `safeDrawingPadding`) 보정, 단일 빌드번호 체계 도입 | `MainActivity.kt`, `AndroidManifest.xml`, `android/build-number.txt`, `scripts/release-android.sh` |
| `B25` | 알림 정책(`NotificationPolicy`: 전체 ON/OFF, 상시/허용시간/거절시간 및 야간 걸침, 5대 이벤트 카테고리 토글) + 직관적 경로 타이핑/자동완성 칩 UI | `core-domain/.../NotificationPolicy.kt`, `NotificationPolicyTest.kt`, `DashboardScreen.kt`, `ProfileSetupScreen.kt` |
| `B26` | T-800 레이저 옵틱 뷰포트(`T800LaserOpticViewport`), 심야 `+19분 지체` 과장 버그 1차 수정 | `DashboardScreen.kt`, `StandaloneTrafficEngine.kt` |
| `B27` | Android 11+ `<queries>` 추가 및 `NaviLauncher` 직접 실행 수정, 심야(23~06시)·단거리(`dist < 1km`) `getDelayTrafficInfo` 신호대기 오탐 차단, 모든 실측 돌발/공사에 `[대구교통센터 HH:mm~HH:mm]` 출처·시각 원문 표기, 이전 빌드 미검증 캐시 알림 1회 자동 정리 | `AndroidManifest.xml`, `NaviLauncher.kt`, `StandaloneTrafficEngine.kt`, `LocalStorage.kt`, `MainActivity.kt` |
| `B28` | 대구 주요 교차로·간선도로 핀포인트 좌표 테이블 추가, 확인된 정체·교통량 급증·공사·사고·통제 지점을 지도 위 색상별 발광 물방울 핀포인트 마커(사고·통제=빨강 / 정체·급증=주황 / 공사=노랑) + 라벨 박스로 표시하고 즉시 알림 발송 | `StandaloneTrafficEngine.kt`, `DaeguMapScreen.kt` |
| `B29` | **앱 내부 5-레이어 실시간 교통지도 엔진 완성**: 외부 구글맵 이탈·웹 iframe 차단 제거, **대구교통센터 공식 GeoServer WMS(`https://car.daegu.go.kr:8443/geoserver/atms3/wms`, `atms3:moct_link`, `EPSG:3857`)** 실시간 도로 소통 색상(초록=원활 · 노랑=서행 · 빨강=정체, 60초 자동 갱신)을 인앱 지도 위에 1:1 픽셀 정합 오버레이. `[교통ON/OFF]`, `[다크/주간]` 토글 + 상단 범례 HUD 추가 | `DaeguMapScreen.kt` |
| `B30` | **내 주변 반경 3km(1/3/5km 선택) 도로상황 레이더 감시 & 알림 완성**: 대구 권역 가드, Haversine 3km 필터, 주행 중 전방 `±60°` 우선 정렬, 이벤트 단위 30분 중복 차단(`NearbyRadiusEvaluator` + JUnit 테스트), 지도 위 실제 축척 반경 원 + 반경 내외 핀포인트 강약 구분, 대시보드 1탭 ON/OFF & `1km/3km/5km` 토글, `CommuteMonitorWorker` 백그라운드 연동 | `NearbyRadiusEvaluator.kt`, `NearbyRadiusEvaluatorTest.kt`, `StandaloneTrafficEngine.kt`, `CommuteMonitorWorker.kt`, `LocalStorage.kt`, `DaeguMapScreen.kt`, `DashboardScreen.kt`, `MainActivity.kt` |
| `B31` | **T-800 눈동자 레이저 픽셀 정밀 정렬 + 반경 3km 30초 실시간 수신/알림 + 알람 메뉴 카드 제거(문구만 표시)**: 1080×607 각 드로어블(`bg_dashboard_t800`, `card_normal_hud`, `card_danger_eye`)의 실제 붉은 눈동자 픽셀 좌표에 맞춰 레이저·크로스헤어 1:1 정렬, 포그라운드 30초 주기 반경 3km 자동 수신·알림, 지도/대시보드 알람 메뉴 카드 제거 후 문구만 깔끔하게 표시 | `DashboardScreen.kt`, `DaeguMapScreen.kt`, `MainActivity.kt` |
| `B32` | **알림 일시중지 & 원탭 재개 메뉴 완성**: 대시보드 상단 `⏸ 알림 일시중지` (`지금 중지 / 30분 / 1시간 / 2시간`) 및 `▶ 알림 다시 받기` 1탭 버튼, 지도 하단 `알림중지/알림재개` 즉시 토글, `NotificationPolicy.pausedUntilEpochMs` 영구 저장 및 JUnit 단위 테스트 통과 | `NotificationPolicy.kt`, `NotificationPolicyTest.kt`, `LocalStorage.kt`, `DashboardScreen.kt`, `DaeguMapScreen.kt`, `MainActivity.kt` |
| `B33` | **대구 실측 WFS(`atms3:moct_link`)+레이더 돌발(`getCenterOutbrk/`) 연동 + 한 화면 컴팩트 알림 카드 + 현황 기록 패널 + 지도 핀포인트 시각화**: 지도 색상과 100% 동일한 원본 WFS 실측 정체 링크(실제 GPS+속도)와 실시간 레이더 돌발을 수집해 경로 미설정 상태에서도 지도 핀포인트로 즉시 시각화, 우측 상단 초소형 실시간 알림 카드(최대 4개), 좌측 상단 `기록(N)` 토글로 현황 이력 조회 및 핀포인트 이동 | `StandaloneTrafficEngine.kt`, `DaeguMapScreen.kt`, `MainActivity.kt` |
| `B34` | **구글맵 대체 정식 인앱 GIS 엔진(Leaflet 1.9.4 로컬 번들) 전면 교체 + 대구 전역 핀포인트 항시 표시**: 기존 `<canvas>` 제거, `assets/leaflet/daegu_map.html` + 한글 주간 OSM 기본 + 대구 WMS(`atms3:moct_link`) + `fetchDaeguAllLivePinpoints()`로 3km/경로 여부와 무관하게 대구 전역 실측 이벤트 최대 35건 발광 핀포인트 마커(탭 시 상세 팝업) + 초기 줌 `13` + `[핀전체]` 버튼 | `assets/leaflet/*`, `StandaloneTrafficEngine.kt`, `DaeguMapScreen.kt`, `MainActivity.kt` |
| `B35` | **대시보드 내장 실시간 교통 핀포인트 지도 중심 구동 전환**: 앱 첫 화면(교통이벤트 알림 현황 대시보드) 최상단 핵심 영역에 실시간 Leaflet 핀포인트 지도 직접 배치 (`LeafletTrafficMapView` 공통 컴포넌트 분리, `requestDisallowInterceptTouchEvent`로 스크롤-지도 터치 충돌 방지, `mapReady` 타이밍 보강), 지도 아래 실시간 이벤트 문구 탭 시 대시보드 지도에서 즉시 핀포인트 포커스+팝업, `[전체화면]` 1탭 확장 | `LeafletTrafficMapView.kt`, `DashboardScreen.kt`, `DaeguMapScreen.kt`, `MainActivity.kt` |
| `B36` | **대시보드 검은 화면(지도 미표현) 4중 원인 완벽 복구 (WebView 시도)** | `LeafletTrafficMapView.kt`, `daegu_map.html` |
| `B37` | **WebView 완전 폐기 → 100% 순수 네이티브 Jetpack Compose GIS 지도 엔진 전면 전환(Pivot)**: 삼성폰에서 `AndroidView(WebView)` 자체가 검은 화면으로 실패하던 근본 원인을 완전히 제거. T-800 그래픽에서 실기기 렌더링이 이미 검증된 **순수 Compose `Canvas` + Kotlin `HttpURLConnection`/`BitmapFactory` + `LruCache`**로 아키텍처 전면 전환. ① 0ms 즉시 대구 벡터 간선도로·한글 지명 베이스 표시(절대 검은 화면 불가), ② 네이티브 HTTP 타일 로더(OSM 한글 타일 + Voyager 폴백 + 대구교통센터 공식 WMS 소통 투명 PNG 타일), ③ 한글 라벨 발광 핀포인트 + 네이티브 탭 팝업 카드 + `[+]/[-]` 줌 & 드래그 | `LeafletTrafficMapView.kt`, `StandaloneTrafficEngine.kt`, `DaeguMapScreen.kt` |
| `B38` | **원클릭 `[◎ 내 위치]` 이동 + 두 손가락 핀치 줌(Pinch-to-Zoom) + `Z20.5` 초고배율 확대 (대시보드 & 전체화면 공통)**: 단일 `awaitEachGesture` 멀티터치 루프로 핀 탭·1손 드래그·2손 손가락 중심점 기준 60fps 연속 확대/축소 통합, 타일 `Z19` + 연속 오버줌 `Z20.5` 지원, 대시보드·전체화면 양쪽 모두 `[◎ 내 위치]` 원클릭 이동 및 하단 컨트롤 여백(`controlsBottomPadding=116.dp`) 정렬 | `LeafletTrafficMapView.kt`, `DaeguMapScreen.kt`, `DashboardScreen.kt` |
| `B39` | **도로유형별 5단계 정체등급(극심=검정+적점멸 · 심함=적점멸 · 정체=주황 · 경미=노랑) + GPS 자주 가는 경로 학습 & 사용자 첨부 이미지 팝업 + 대형 지도 UI**: 고속도로/도시고속·국도/도심 일반도로별 평균속도 임계값과 극심정체 자체 정지보조신호(`CongestionGradeEvaluator` + JUnit 테스트) 적용, 폰 GPS 기반 자주 가는 위치·경로 자동 학습 및 원클릭 `[★ 위치등록]` + 출발시각 이벤트 `★` 우선 표시(`FrequentRouteTracker`), 갤러리 이미지 첨부(`[🖼첨부]`/`[🖼 팝업 이미지 변경]`) 영구 저장 및 핀 팝업 출력, 대시보드 지도 `440dp` 대형화 및 글자 안내 최소화 | `CongestionGradeEvaluator.kt`, `FrequentRouteTracker.kt`, `CongestionGradeEvaluatorTest.kt`, `StandaloneTrafficEngine.kt`, `LocalStorage.kt`, `LeafletTrafficMapView.kt`, `DashboardScreen.kt`, `DaeguMapScreen.kt`, `MainActivity.kt` |
| `B40` | **대구교통센터 공개 CCTV 186대 실시간 HLS 영상 연결 + CCTV 미연결 핀 흰색 표시**: `POST https://car.daegu.go.kr/map/ajax/getCCTVList/`(`fac_typ_cd=04`, 무인증)로 대구 전역 공개 CCTV 186대 좌표·채널 수집(30분 캐시), 반경 `1.2km` 이내 최대 3대 자동 매칭(`CctvMatcher` + JUnit 테스트), 핀포인트 탭 시 `[📹 인근 실시간 CCTV 보기]` 버튼으로 WebView 없이 Android 네이티브 `VideoView`에서 `https://carcctv.daegu.go.kr/live{1..5}/_definst_/ch{N}.stream/playlist.m3u8` 실시간 HLS 영상 즉시 재생(`DaeguCctvPlayerDialog`), 반경 `1.2km` 이내 연결 가능한 CCTV가 없는 핀포인트는 **흰색(`#FFFFFF`)**으로 자동 표시 | `CctvMatcher.kt`, `CctvMatcherTest.kt`, `DaeguCctvPlayerDialog.kt`, `StandaloneTrafficEngine.kt`, `LeafletTrafficMapView.kt`, `DashboardScreen.kt` |
| `B41` | **실시간 CCTV 프로덕션 완성판 (대구 ATMS + ITS `cctvInfo` 듀얼 연동 · Single-flight 캐시 · 라이프사이클 리소스 해제 · 흰색 핀 그림자)**: ITS API 키 입력 시 `openapi.its.go.kr:9443/cctvInfo` 고속도로·국도 HLS CCTV 자동 병합(80m 중복 제거), Single-flight 잠금+30분 캐시로 중복 요청 방지, CCTV 플레이어에 로딩 스피너·`[↻ 재시도]`·`LifecycleEventObserver(ON_PAUSE/ON_STOP)` 즉시 스트림 해제 적용, CCTV 없는 흰색 핀에 밝은 지도 가독성용 드롭 섀도우+어두운 테두리 및 `"인근에 연결 가능한 CCTV가 없습니다."` 안내 적용 | `CctvMatcher.kt`, `CctvMatcherTest.kt`, `StandaloneTrafficEngine.kt`, `DaeguCctvPlayerDialog.kt`, `LeafletTrafficMapView.kt` |
| `B42` | **CCTV 정보화면 두 손가락 핀치 확대·축소(`1.0x~5.0x`) 및 확대 드래그 이동**: `VideoView(SurfaceView)`의 확대/클리핑 제약을 제거하기 위해 **`TextureView + MediaPlayer`**로 전환하고, `detectTransformGestures` + 하드웨어 `scaleX/scaleY/translationX/translationY` + `clipToBounds()`를 적용해 실시간 HLS CCTV 영상을 두 손가락으로 60fps 연속 확대·축소(최대 5배), 확대 상태 드래그 이동, `[1x]` 초기화 및 `[＋]/[－]` 버튼 제어 지원 | `DaeguCctvPlayerDialog.kt` |
| `B43` | **갤럭시 폴드(펼침/접힘) 화면 배율 맞춤형 초대형 풀-블리드 지도 UI**: `LocalConfiguration` 기반 동적 지도 높이(폴드 펼침 `78%`·최소 `560dp` / 접힘 `72%`·최소 `520dp`) 및 좌우 `4dp` 풀-블리드 확장, 고해상도 폴드 화면 시인성을 위해 타일 렌더링 배율(`BASE_TILE_PX 384→480`)·초기 줌(`12.5→13.2`)·핀포인트 라벨(`26→31px`)·지명 텍스트(`24→28px`) 일괄 확대 | `DashboardScreen.kt`, `LeafletTrafficMapView.kt` |
| `B44` | **지도·CCTV 두 손가락 핀치 줌 스크롤 가로채기 원천 수정 + ITS 실시간 연결 상태/수집 건수 텔레메트리 표시**: ① 대시보드 지도 터치 시 부모 `verticalScroll`을 즉시 잠그고(`onMapTouchingChange`), `LeafletTrafficMapView`와 `DaeguCctvPlayerDialog` 모두 두 손가락 거리 비율(`currDist/prevDist`)을 직접 계산해 100% 핀치 확대·축소 보장(CCTV `TextureView` 위 투명 터치 캡처 레이어 추가), ② ITS API 키 저장 즉시 `fetchDaeguCctvCatalog(forceRefresh=true)` + 핀포인트 재수집 실행 및 대시보드 지도 하단에 `📡 ITS 활성 · 고속/국도 CCTV +N대 · 소통 N건 · 돌발 N건` 실시간 상태 배지 표시 | `LeafletTrafficMapView.kt`, `DaeguCctvPlayerDialog.kt`, `DashboardScreen.kt`, `StandaloneTrafficEngine.kt`, `MainActivity.kt` |
| `B45` | **지도 화면 최대한도(화면 높이 `90%` · 최소 `640dp` · 좌우 여백 `0dp`) 풀-블리드 확장**: 대시보드 좌우 패딩과 별도 지도 헤더 바를 제거해 지도 영역이 폰 화면 좌우 끝까지 100% 꽉 차도록 극대화하고, `[내위치]/[핀전체]/[🖼첨부]/[주간·다크]/[전체화면]` 버튼은 지도 우측 상단 내부에 반투명 플로팅 배치 | `DashboardScreen.kt` |
| `B46` | **지도 스크롤 중심 실시간 정체·CCTV 라이브 패널 + `+/-` 버튼 전면 제거 + 라운드 글래스 UI 개편**: ① 지도를 어느 지역으로 스크롤하든 화면 중심 조준점(`+`) 기준 반경 2km의 정체 현황과 가장 가까운 공개 CCTV를 좌측 하단 라이브 카드에 즉시 갱신하고 1탭으로 실시간 재생(지도 위 파란 CCTV 점 직접 탭 재생도 지원), ② 지도·CCTV 뷰어 양쪽에서 중복 `＋/－` 버튼 및 중복 상단 `내위치` 버튼·기술 디버그 배지(`Z13.2`) 삭제, ③ 모든 플로팅 컨트롤·팝업·CCTV 다이얼로그를 세련된 라운드 글래스(`RoundedCornerShape`) 스타일로 통일 | `LeafletTrafficMapView.kt`, `DaeguCctvPlayerDialog.kt`, `DashboardScreen.kt`, `DaeguMapScreen.kt`, `StandaloneTrafficEngine.kt`, `MainActivity.kt` |
| `B47` | **CCTV 팝업 더블 탭 & 원탭 최대 크기(`fillMaxSize`) 전환**: CCTV 영상 위를 빠르게 **더블 탭(`320ms` 이내)**하거나 헤더의 **`[⛶ 최대]`/`[🗗 기본]`** 버튼을 누르면 기본 팝업 창 크기(`265dp`)와 화면 전체 최대 크기(`fillMaxSize`)를 즉시 왕복 전환(두 손가락 핀치 줌·드래그와 무충돌 공존) | `DaeguCctvPlayerDialog.kt` |
| **`B48`** | **자주 가는 위치·경로 학습/확정 알고리즘 정밀화 + 백그라운드 학습 + 관리 UI 추가**: ① 시속 `18km/h` 이상 단순 주행 통과 지점 오등록 차단, ② **서로 다른 날짜 2일 이상 방문(`distinctVisitDays >= 2`)** 또는 체류 `15분+`·`3회+` 또는 수동 `[★ 위치등록]` 시에만 확정 승격(1회 방문/1일 체류 과다 확정 방지, 30일 미방문 후보 자동 정리, 경로도 `2회+` 반복 시 확정), ③ `CommuteMonitorWorker` 백그라운드 주기 학습 연동, ④ 대시보드 **`[★ 자주길 확정N·학습M]`** 관리 모달에서 학습 현황·방문일수 조회 및 `[확정]`/`[삭제]` 제어 지원 | `FrequentRouteTracker.kt`, `CongestionGradeEvaluatorTest.kt`, `LocalStorage.kt`, `CommuteMonitorWorker.kt`, `DashboardScreen.kt`, `MainActivity.kt` |

---

## 2. 검증된 실데이터 엔드포인트 (무인증 · 실측 확인 완료)

1. **대구 실시간 도로 소통 타일 (WMS, PNG 투명 오버레이)**
   - `https://car.daegu.go.kr:8443/geoserver/atms3/wms?SERVICE=WMS&VERSION=1.1.1&REQUEST=GetMap&FORMAT=image/png&TRANSPARENT=true&LAYERS=atms3:moct_link&SRS=EPSG:3857&WIDTH=256&HEIGHT=256&BBOX={minX},{minY},{maxX},{maxY}`
   - SSL: Sectigo 공식 인증서 (2027-06-09까지 유효, Android WebView 기본 신뢰)
   - 색상: 초록(원활) / 노랑(서행) / 빨강(정체) / 회색(미수집)
2. **대구 실시간 돌발·공사·사고 목록 (POST JSON)**
   - `https://car.daegu.go.kr/map/ajax/getOutbreakList/` (`endYn == "ING"`, `coordx`, `coordy`, `startdateFull`, `enddateFull`, `incidenttitle`, `troublegradeInfo`)
3. **대구 지체 구간 목록 (POST JSON)**
   - `https://car.daegu.go.kr/ajax/getDelayTrafficInfo/` (주의: 0.4km 단거리 신호대기도 `'정체'`로 내려오므로 심야 23~06시 및 `dist < 1.0km`는 정체 알림 근거에서 제외함)
4. **도로 경로 Polyline + 기준 소요시간**
   - `https://router.project-osrm.org/route/v1/driving/{lng1},{lat1};{lng2},{lat2}?overview=full&geometries=geojson`
5. **선택적 보강 키 (로컬 `.env` 전용, Git 커밋 금지)**
   - `ITS_API_KEY` (월 한도 초과 4001 시 30분 쿨다운), `GOOGLE_MAPS_API_KEY` (미설정 시 인앱 대구 WMS 교통지도가 기본 동작)

---

## 3. Codex 후속 작업 우선순위

1. **인앱 교통지도 UX 고도화 (`DaeguMapScreen.kt`)**
   - 지도 핀포인트 마커를 손가락으로 직접 탭(hit-test)했을 때 하단/팝업 상세 카드(`출처 · 발생시각 · 도로명 · 심각도 · 내 위치와의 거리`) 표시
   - 지도 화면을 풀블리드(상태바/내비바 영역까지 배경 지도 확장)로 렌더링하고 HUD 버튼/카드에만 `safeDrawingPadding()` 적용
   - OSRM 경로 위 구간별 정체 여부를 대구 포털/ITS 데이터와 매칭해 경로선 자체에도 구간별 색상(시안/주황/빨강) 반영
2. **실측 알림 신뢰도 & 중복 제어 고도화 (`StandaloneTrafficEngine.kt`, `LocalStorage.kt`)**
   - `alertKey`를 `incidentId` 또는 `locationText + category` 기준으로 세분화해 동일 공사/정체 재알림은 막고 신규 발생 지점은 즉시 알림
   - `StandaloneTrafficEngine` 핵심 판별 로직(심야 필터, 단거리 신호대기 제외, 핀포인트 매핑)을 `core-domain` 순수 Kotlin으로 분리해 JUnit 단위 테스트 추가
3. **경로 입력·즐겨찾기 확장 (`DashboardScreen.kt`)**
   - 최근 검색한 출발지·도착지 히스토리 저장(DataStore) 및 원탭 왕복 전환(`출발 ⇄ 도착`)

---

## 4. 빌드·테스트·릴리스 규칙 (고정)

- **단일 빌드번호 파일:** `android/build-number.txt` (현재 `29`, 다음 빌드는 `30`)
- **원커맨드 빌드 + 테스트:**
  ```bash
  bash scripts/release-android.sh
  ```
  → `build-number.txt` +1, `:core-domain:test` + `:app:assembleDebug` 실행, `dist/DTA-b{N}.apk` 생성
- **GitHub 릴리스:** 태그명 `b{N}`, 자산명 `DTA-b{N}.apk` (`gh release create b{N} dist/DTA-b{N}.apk ...`)
- **보안 경계:** `.env`, `google-services.json`, 서비스계정 JSON, API 키를 절대 커밋하거나 로그에 출력하지 말 것.
- **가짜 완료 금지:** 모의(mock) 교통 데이터나 허위 정체 텍스트를 실데이터처럼 표시하지 말 것. 모든 알림은 출처·시각을 명시할 것.
