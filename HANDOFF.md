# HANDOFF — Daegu Traffic Alert (T-800 HUD)

- **갱신 시각:** 2026-12-17
- **기준 빌드:** Android **`B48`** (`DTA-b48.apk`, GitHub Release `b48`)
- **저장소:** https://github.com/cinero21-lgtm/daegu-traffic-alert (public open-source, MIT License, default branch: `main`)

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
