# 삼성 Android 실기기 구글 지도 미구동 원인 분석 및 조치 기록 (2026-12-11)

## 1. 확인된 실제 원인 (파일 및 코드 라인 기준)
1. **Google Maps API 키 미주입 및 AndroidView 비동기 키 갱신 누락**
   - `~/Library/Application Support/DaeguTrafficAlert/.env`에 `GOOGLE_MAPS_API_KEY`가 설정되지 않아 `android/app/build.gradle.kts` (`line 26, 31`)의 `BuildConfig.DEFAULT_GOOGLE_MAPS_API_KEY`가 빈 문자열 `""`로 빌드됨.
   - 설령 사용자가 앱 설정(`ProfileSetupScreen`)에 Google Maps 키를 입력해 DataStore에 저장하더라도, `MainActivity.kt` (`line 65`)가 `collectAsState(initial = "")`로 첫 프레임에 `""`를 전달하고, `DaeguMapScreen.kt` (`line 366-380`)의 `AndroidView(factory = ...)`에 **`update = { ... }` 블록이 없어** DataStore 비동기 로드 후에도 `GOOGLE_KEY = ""` 상태가 재로드되지 않는 버그 확인.
2. **AdvancedMarkerElement `mapId` 누락 (`drivingMapController.mjs` `line 221`)**
   - `google.maps.Map` 초기화 시 Cloud `mapId` 없이 `google.maps.marker.AdvancedMarkerElement`를 호출해 Google Maps JS SDK 최신 버전에서 마커 초기화 오류가 발생할 수 있는 구조였음. `OverlayView` 기반 커스텀 발광 회전 포인터로 통일.
3. **Android WebView `WebChromeClient`·권한·혼합콘텐츠·터치 제스처 설정 누락 (`DaeguMapScreen.kt` `line 369-378`)**
   - `WebChromeClient` 미등록으로 `onGeolocationPermissionsShowPrompt` 및 실기기 콘솔 에러(`RefererNotAllowedMapError`, `InvalidKeyMapError`, `BillingNotEnabledMapError`) 진단 경로가 없었음.
   - `#tileCanvas` (`line 623`)에 `touch-action: none` 및 핀치 줌(`touchstart`/`touchmove`)이 없고, `loadDataWithBaseURL("https://localhost/", ...)` 환경에서 `img.crossOrigin = "anonymous"`가 OSM 타일 로드를 차단해 폴백 지도까지 검은 화면으로 보일 위험이 있었음.
4. **모바일 뷰포트 높이 및 `resize` 트리거 보완 (`DaeguMapScreen.kt` `line 621`, `styles.css`)**
   - `#gmap`/`#tileCanvas`가 초기 레이아웃 타이밍에 `0px` 높이가 되거나 리사이즈 누락 시 빈 화면으로 남을 수 있어 `100dvh` 명시 + `google.maps.event.trigger(gmap, "resize")` + `gm_authFailure`/3초 워치독 자동 폴백 추가.
5. **실기기 진단 배너 부재**
   - 실기기에서는 브라우저 DevTools 콘솔 확인이 불가하므로, 지도 엔진 상태(`GOOGLE` vs `TILE`), 키 미입력/인증·도메인 제한 에러, GPS 권한 상태를 화면 좌측 상단 `[진단]` 배너로 즉시 출력하도록 보강.
