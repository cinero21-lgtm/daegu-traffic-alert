# BLOCKED — 사람 개입 또는 외부 키·기기 필요 항목

실시간 ITS 9,004링크 수집·목적지 최단시간 경로 탐색·맥미니 앱·Android Debug APK 빌드는 모두 완료·실증되었으며, 아래 외부 키·실기기 단계만 사용자 입력/설치가 필요하다.

1. **Google Maps API 키 (`GOOGLE_MAPS_API_KEY`, 선택·구글 경로 직접 사용 시 필수)**
   - Google Cloud Console에서 `Places API` + `Directions API` 활성화 후 API 키 발급 → 앱 내 `04. API 연결·프로필 설정` 4번째 칸 입력.
   - 미입력 시 내장 실시간 9,004링크 ITS 그래프가 자동 폴백으로 동작한다.

2. **Firebase 프로젝트 연결 & 삼성폰 실기기 푸시 수신**
   - `android/app/google-services.json` 배치 후 `bash android/scripts/build-apk.sh` 재빌드 → 삼성폰에 `app-debug.apk` 설치(앱 실행 시 FCM 토큰이 `/devices/samsung/register`로 자동 전송됨).
   - Firebase 콘솔 → 서비스 계정 비공개 키 JSON 다운로드 후 맥미니 앱 `04. 설정`의 `Firebase 서비스 계정 JSON 절대경로`에 입력 → `[삼성폰 테스트 알림 발송]`으로 실기기 도착 검증.

3. **(선택) 공공데이터포털 대구 소통·돌발 키**
   - ITS 9,004링크 + 6건 돌발은 이미 실시간 연결됨. 대구 시내 이면·보조간선 추가 보완 시 ①, ②번 칸에 입력.
