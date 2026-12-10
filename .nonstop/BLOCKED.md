# BLOCKED — 사람 개입 또는 외부 환경 필요 항목

아래 항목은 개발자의 직접 발급·설치·연결이 필요하며, 해당 차단과 무관한 백엔드·앱 코드 개발은 중단 없이 계속 진행한다.

1. **공공데이터포털·ITS API 인증키 미발급**
   - `DAEGU_TRAFFIC_API_KEY` (대구광역시_교통소통정보(신), `data.go.kr`)
   - `DAEGU_INCIDENT_API_KEY` (대구광역시_돌발 교통정보 조회 서비스(신) `15126267`)
   - `ITS_API_KEY` (국가교통정보센터 오픈API)
   - 조치: 발급 후 `backend/.env` (서버 환경변수)에 등록하고 `node backend/scripts/verify-live-apis.mjs` 실행 필요.

2. **카카오맵 Android SDK 앱 키 및 Firebase 프로젝트 미연결**
   - `KAKAO_MAP_APP_KEY` (패키지명 + 키 해시 제한 등록)
   - `android/app/google-services.json` 및 `firebase deploy` (로그인/프로젝트 선택 필요)

3. **Android SDK 플랫폼(`platforms;android-35`, `build-tools`) 미설치, Gradle 데몬 TCP 소켓 샌드박스 제한 및 실기기 ADB 미연결**
   - 현재 `/opt/homebrew/share/android-commandlinetools`에는 `cmdline-tools`만 존재하며 `platforms/` 부재 + 샌드박스 내 Gradle 데몬 소켓(`TcpIncomingConnector`) 연결 차단.
   - 조치: 일반 터미널에서 `sdkmanager "platforms;android-35" "build-tools;35.0.0"` 설치 후 `gradle -p android :core-domain:test :app:assembleDebug` 및 실기기 `adb` Doze/FCM 테스트 실행 필요.
