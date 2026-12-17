# 대구 실시간 교통 · CCTV 알림 앱 (Daegu Traffic Alert · T-800 HUD)

[![License: MIT](https://img.shields.io/badge/License-MIT-00E5FF.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-Jetpack%20Compose%20%7C%20Kotlin-3DDC84.svg)](android/)
[![Latest Release](https://img.shields.io/github/v/release/cinero21-lgtm/daegu-traffic-alert?label=Latest%20APK)](https://github.com/cinero21-lgtm/daegu-traffic-alert/releases/latest)

대구광역시 실시간 도로 소통·돌발·공사·정체와 **실시간 공개 CCTV(HLS) 영상**을 한눈에 확인하고, 내 주변 및 자주 다니는 경로의 이상 상황을 즉시 알려주는 **오픈소스 안드로이드 교통 관제 앱**입니다.

> 별도 서버나 유료 API 키 없이도 **스마트폰 단독**으로 대구교통센터 공식 실시간 지도(WMS), 실측 정체 구간(WFS), 레이더 돌발, 공개 CCTV 186대가 즉시 동작합니다.

---

## 최신 Android APK 다운로드 (로그인 불필요 · 바로 설치)

👉 **[GitHub Releases 최신 버전 (`b61`) 다운로드](https://github.com/cinero21-lgtm/daegu-traffic-alert/releases/tag/b61)**  
👉 **[APK 파일 바로 받기 (`DTA-b61.apk`)](https://github.com/cinero21-lgtm/daegu-traffic-alert/releases/download/b61/DTA-b61.apk)**

<p align="left">
  <img src="docs/qr_install_b61.png" width="220" alt="DTA b61 바로 설치 QR 코드" />
</p>

> 스마트폰 카메라로 위 QR 코드를 촬영하면 GitHub 로그인 없이 **`DTA-b61.apk`**가 바로 다운로드됩니다.  
> 설치 시 *"출처를 알 수 없는 앱"* 안내가 나오면 **`설정 → 이 출처 허용`**을 켜고 **`설치`**를 눌러 주세요.

| 플랫폼 | 파일명 | 설명 |
| :--- | :--- | :--- |
| **Android (삼성 갤럭시 / 폴드 최적화)** | `DTA-b61.apk` | 스마트폰 단독 설치 및 실행용 APK (`minSdk 26`, `targetSdk 35`) |

---

## 주요 기능 (`b61` 기준)

### 1. 100% 순수 네이티브 Jetpack Compose GIS 지도 엔진 (WebView 미사용)
- **풀-블리드 초대형 지도:** 앱 첫 화면의 `90%` 이상을 지도가 채우며, 갤럭시 폴드(펼침/접힘) 및 일반 스마트폰 배율에 자동 대응합니다.
- **실시간 도로 소통 오버레이:** OpenStreetMap / Carto 타일 위에 대구광역시 공식 GeoServer WMS(`atms3:moct_link`) 실시간 소통 색상을 60초 주기로 합성합니다.
- **멀티터치 조작:** 두 손가락 핀치 줌(`Z10.0 ~ Z20.5` 초고배율), 한 손가락 드래그, 원클릭 **`[◎ 내 위치]`** 즉시 이동을 지원합니다.

### 2. 도로유형별 5단계 정체등급 & 직관적 핀포인트 시각화
시간대가 아닌 **도로유형별 평균 통행속도(km/h)와 자유류 대비 비율**로 정체 등급을 판정합니다.

| 등급 | 고속도로 | 도시고속·국도 | 도심 일반도로 | 자유류 대비 | 핀포인트 표현 |
| :--- | :---: | :---: | :---: | :---: | :--- |
| **원활** | 80 이상 | 50 이상 | 30 이상 | 85% 이상 | 초록 (`#10B981`) |
| **경미한 정체** | 60~80 | 40~50 | 20~30 | 65~85% | 노랑 (`#EAB308`) |
| **정체 (서행)** | 40~60 | 30~40 | 15~20 | 45~65% | 주황 (`#F97316`) |
| **심한 정체** | 20~40 | 15~30 | 5~15 | 25~45% | **강렬한 붉은색 + 고속 점멸** |
| **극심한 정체** | 20 미만 | 15 미만 | 5 미만 | 25% 미만 | **검정 코어 + 강렬한 붉은색 이중 점멸** (정지보조신호 포함) |
| **CCTV 미연결 구간** | — | — | — | — | **흰색 (`#FFFFFF`) + 어두운 테두리·그림자** |

### 3. 실시간 공개 CCTV 영상 연동 (대구 ATMS 186대 + ITS 고속도로·국도)
- **지도 스크롤 중심 실시간 연동:** 지도를 어느 지역으로 옮기든 화면 중앙 조준점(`+`) 기준 반경 `2km`의 정체 현황과 가장 가까운 공개 CCTV를 좌측 하단 라이브 카드에 즉시 표시합니다.
- **핀포인트 · 지도 CCTV 점 직접 재생:** 정체 핀포인트(`📹`)나 지도 위 파란색 CCTV 점을 탭하면 WebView 없이 Android 네이티브 **`TextureView + MediaPlayer`**로 실시간 HLS(`.m3u8`) 영상을 바로 재생합니다.
- **제스처 조작:** CCTV 영상 위에서 **두 손가락 핀치 줌(`1.0x~5.0x`)**, 확대 드래그 이동, **더블 탭(또는 `[⛶ 최대]` 버튼)으로 화면 전체 최대 크기 전환**을 지원합니다.
- **리소스 안전 해제:** 앱 백그라운드 전환(`ON_PAUSE`/`ON_STOP`) 및 팝업 닫기 시 스트림·디코더 리소스를 즉시 해제합니다.

### 4. GPS 자주 가는 경로·위치 자동 학습 & 맞춤형 알림
- **온디바이스 GPS 학습:** 위치 정보는 외부 서버로 전송하지 않고 기기 내부에만 저장해 자주 가는 위치·경로를 자동 학습하며, `[★ 위치등록]` 1탭 즐겨찾기와 사용자 갤러리 첨부 이미지 팝업을 지원합니다.
- **유연한 알림 정책:** 내 주변 반경 `1/3/5km` 실시간 감시, 원탭 `⏸ 알림 일시중지(수동/30분/1시간/2시간)` 및 `▶ 알림 다시 받기`, 허용/거절 시간대 설정을 제공합니다.

---

## 기술 스택 및 프로젝트 구조

```text
daegu-traffic-alert/
├── android/
│   ├── core-domain/          # 순수 Kotlin 도메인 로직 & JUnit 단위 테스트
│   │   ├── CongestionGradeEvaluator.kt   # 도로유형별 5단계 정체등급 & 정지보조신호
│   │   ├── CctvMatcher.kt                # 대구 ATMS + ITS CCTV 반경 매칭 & 병합
│   │   ├── FrequentRouteTracker.kt       # 온디바이스 GPS 자주 가는 경로 학습
│   │   ├── NearbyRadiusEvaluator.kt      # 내 주변 반경 3km 레이더 필터
│   │   └── NotificationPolicy.kt         # 알림 일시중지·시간대·유형 정책
│   └── app/                  # Jetpack Compose UI, 네이티브 GIS 지도, HLS CCTV 뷰어
│       ├── data/StandaloneTrafficEngine.kt
│       ├── ui/components/LeafletTrafficMapView.kt
│       ├── ui/components/DaeguCctvPlayerDialog.kt
│       └── ui/screens/DashboardScreen.kt
├── backend/                  # (선택) Node.js 로컬/원격 백엔드 및 테스트
├── desktop/                  # (선택) macOS 데스크톱 HUD 웹/래퍼
└── scripts/release-android.sh # 단위 테스트 + 단일 빌드번호 자동 증가 + APK 패키징
```

---

## 로컬 빌드 및 테스트 방법

### 요구 사항
- JDK 17+
- Android SDK (API 35)

### 단위 테스트 & Debug APK 빌드
```bash
git clone https://github.com/cinero21-lgtm/daegu-traffic-alert.git
cd daegu-traffic-alert

# 도메인 단위 테스트만 실행
cd android && ./gradlew :core-domain:test

# 단위 테스트 + APK 빌드 (dist/DTA-b{N}.apk 생성)
cd ..
bash scripts/release-android.sh
```

### (선택) 국가교통정보센터 ITS API 키 연결
대구 시내 ATMS 실시간 지도·정체·CCTV 186대는 **API 키 없이 바로 작동**합니다. 고속도로·국도 CCTV와 ITS 소통/돌발 정보까지 확장하려면:
1. [국가교통정보센터 오픈API](https://www.its.go.kr/opendata/opendataList)에서 개인 무료 인증키 발급
2. 앱 내 **`출발 예약 · 운행 설정` → `실외 단독 데이터 · API 연결 설정` → `ITS 국가교통정보센터 API 키`**에 붙여넣고 저장
   - 또는 빌드 시 환경변수로 주입: `ITS_API_KEY="본인키" bash scripts/release-android.sh`

---

## 공공데이터 출처 및 이용 안내 (면책 사항)
- **대구광역시 교통종합정보센터 (`car.daegu.go.kr`):** 실시간 소통 WMS/WFS, 돌발·공사 정보, 공개 CCTV 목록 및 HLS 스트림
- **국토교통부 국가교통정보센터 (ITS Open API):** 고속도로·국도 교통소통, 돌발, CCTV 화상자료 (사용자 개별 인증키 사용)
- **OpenStreetMap / Carto:** 배경 지도 타일 (`© OpenStreetMap contributors`)
- 본 프로젝트는 **학습·연구·공익 목적의 오픈소스**입니다. 각 공공기관 API 및 타일 서버의 이용 정책을 준수하며, 과도한 단시간 반복 호출을 자제해 주세요.
- 운전 중 스마트폰 직접 조작은 위험하므로, 반드시 정차 중 또는 동승자 조작으로 안전하게 이용해 주세요.

---

## 기여하기 (Contributing)
다른 지역(서울, 부산, 대전, 광주 등) 지자체 교통·CCTV API 확장, UI/UX 개선, 버그 수정 등 모든 PR과 Issue를 환영합니다!
자세한 가이드는 [CONTRIBUTING.md](CONTRIBUTING.md)를 참고해 주세요.

## 라이선스
이 프로젝트는 [MIT License](LICENSE)를 따릅니다.
