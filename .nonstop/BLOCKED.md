# BLOCKED — 사람 개입 또는 외부 환경 필요 항목

아래 외부 키·기기 항목만 사용자 조치가 필요하며, 앱 소스·자산·로컬 백엔드·Android Debug APK 빌드는 모두 완료·실증되었다.

1. **공공데이터포털·ITS API 인증키 미발급**
   - `DAEGU_TRAFFIC_API_KEY` (대구광역시_교통소통정보(신), `data.go.kr`)
   - `DAEGU_INCIDENT_API_KEY` (대구광역시_돌발 교통정보 조회 서비스(신) `15126267`)
   - `ITS_API_KEY` (국가교통정보센터 오픈API)
   - 조치: 발급 후 `backend/.env`에 등록하고 `node backend/scripts/verify-live-apis.mjs` 실행 필요.

2. **카카오맵 Android SDK 앱 키 및 Firebase 프로젝트 미연결**
   - `KAKAO_MAP_APP_KEY` (패키지명 `com.daegu.trafficalert` + 키 해시 제한 등록)
   - `android/app/google-services.json` 배치 및 Firebase Functions 배포 (`firebase deploy`)

3. **실기기 ADB 연결 및 7일 출퇴근 병행 검증**
   - 조치: 실기기 USB 디버깅 연결 후 `adb install -r android/app/build/outputs/apk/debug/app-debug.apk` 설치 및 앱 종료·절전(Doze)·재부팅 FCM 수신 검증 필요.
