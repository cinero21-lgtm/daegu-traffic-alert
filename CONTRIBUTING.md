# 기여 가이드 (CONTRIBUTING)

**Daegu Traffic Alert** 오픈소스 프로젝트에 관심을 가져 주셔서 감사합니다!
버그 제보, 기능 제안, UI 개선, 타 지역(서울·부산·대전·인천 등) 교통/CCTV API 확장 등 모든 기여를 환영합니다.

---

## 1. 기여 절차

1. 이 저장소를 **Fork** 합니다.
2. 작업 브랜치를 생성합니다.
   ```bash
   git checkout -b feat/my-improvement
   ```
3. 코드를 수정하고 단위 테스트를 통과시킵니다.
   ```bash
   cd android
   ./gradlew :core-domain:test :app:assembleDebug
   ```
4. 변경 사항을 명확한 커밋 메시지로 커밋하고 Push 한 뒤, `main` 브랜치로 **Pull Request(PR)**를 열어 주세요.

---

## 2. 코드 작성 규칙

- **도메인 로직 분리:** 정체 등급 계산, 반경 필터, 알림 정책, CCTV 매칭 같은 순수 비즈니스 로직은 `android/core-domain` 모듈에 작성하고 JUnit 단위 테스트를 함께 추가해 주세요.
- **지도 렌더링:** 지도 화면(`LeafletTrafficMapView.kt`)은 WebView 없이 순수 Jetpack Compose `Canvas`로 구현되어 있습니다. WebView 회귀 없이 네이티브 성능을 유지해 주세요.
- **민감정보 절대 커밋 금지:** `.env`, ITS/Google API 키, `google-services.json`, 서명 키스토어(`.jks`), 개인 이메일 주소는 절대 커밋하지 마세요.
- **공공데이터 호출 예절:** CCTV 목록 등 준정적 데이터는 캐싱(TTL)과 중복 요청 방지(Single-flight)를 유지해 공공 API 서버에 부담을 주지 않도록 해 주세요.

---

## 3. 추천 기여 아이디어

- **전국 지자체 확장:** 서울시 TOPIS, 부산 ITS, 대전 교통정보센터 등 지자체별 WMS/WFS/CCTV 어댑터 추가
- **안드로이드 위젯 / Wear OS / Android Auto:** 홈 화면 실시간 정체 요약 위젯 또는 음성 TTS 알림 강화
- **지도 UX 개선:** 다크 모드 커스텀 도로 스타일링, 즐겨찾기 경로 관리 화면 고도화
- **iOS / 멀티플랫폼:** Kotlin Multiplatform(KMP)을 활용한 `core-domain` 공유

궁금한 점이나 제안은 언제든 **GitHub Issues**에 한글로 편하게 남겨 주세요!
