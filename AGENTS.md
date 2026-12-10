# AGENTS.md — Codex / Multi-Agent 100% Sync Instructions

이 저장소(`daegu-traffic-alert`)는 Antigravity ↔ Codex 간 **무손실·100% 동기화**를 유지하도록 설계되었다. 작업을 이어받기 전 반드시 아래 규칙과 상태를 따른다.

## 1. 세션 시작 시 최소 읽기 규칙 (Context Rot 방지)
작업 시작 시 아래 4개 파일만 먼저 읽고 현재 상태를 파악한다:
1. `.nonstop/NORTH_STAR.md`
2. `.nonstop/ROADMAP.md`
3. `.nonstop/state.json`
4. 가장 최근 `.nonstop/cycles/cycle-NNN.md` **단 1개** (과거 사이클 일괄 읽기 금지)
- 외부 차단 사항은 `.nonstop/BLOCKED.md`를 확인한다.

## 2. 확정된 제품·디자인·경로 사양 (임의 변경 금지)
- **주 이용 경로**:
  - 오전 출근(`p_am_beomeo_buk`): **대구 수성구(범어동) → 대구 북구** (`07:40` 출발 / `08:15` 도착, 평소 `30분`)
    - 주 경로(A): 신천대로 북행 축 (`범어네거리→수성교→도청교→침산교→북구`)
    - 우회(B): 동대구로·복현오거리 축
  - 오후 퇴근(`p_pm_buk_beomeo`): **대구 북구 → 대구 수성구(범어동)** (`18:10` 출발 / `18:45` 도착, 평소 `30분`)
  - 당일 일정 자동 등록: Google Calendar ICS/JSON (`backend/src/calendarSync.mjs`) 연동 시 당일 대구 이동 일정(`p_cal_<YYYY-MM-DD>_*`)을 자동 추가하고 구날짜 자동 경로는 삭제.
- **감지 원인 분류**:
  - `CONSTRUCTION` (경로상 도로 공사) / `ACCIDENT` / `CONTROL` / `TRAFFIC_SURGE` (차량 이동교통량 급증) / `CONGESTION` (차량 도로 혼잡).
- **등급 및 쿨다운 (숫자 고정)**:
  - `NORMAL` (`+4분 이하`), `CAUTION` (`+5~9분`), `WARNING` (`+10~19분`), `DANGER` (`+20분 이상` 또는 전면 통제)
  - 동일 돌발 `15분` 쿨다운 (등급 상승·해소 시 예외), 조용한 시간·휴일 모드 `DANGER`만 통과.
- **디자인 시스템 (T-800 엔도스켈레톤 전체 HUD 컨셉 필수)**:
  - 배경 `#0B0E13`, 패널 `#10151E`/`#121720`, 정상 청록 `#00C2D1`, 위험/T-800 광학 센서 적색 `#E10600`.
  - 각진 `0px`/`0dp` 코너 브래킷 HUD 프레임 유지. 아이보리·파스텔·둥근 카드(`RoundedCornerShape`) 금지.
  - **이미지 비율 규칙**: T-800 이미지(`assets/*.png`)는 절대 `object-fit: cover` 고정 높이 크롭으로 눈·두개골 상단을 자르지 말고 `aspect-ratio: 16/9` + `contain`/`ContentScale.Fit`으로 전신을 유지한다.
- **개인정보/보안 규칙**:
  - 집·회사 상세 주소 저장 금지, `ACCESS_BACKGROUND_LOCATION`·`ACCESS_FINE_LOCATION` 금지.
  - API 키(`.env`, `backend/data/`, `google-services.json`, `*.apk`) 절대 커밋·로그 출력 금지.

## 3. 단일 검수 및 빌드 명령 (실제 동작 코드·검수 필수)
- **전체 백엔드 + 정적 Android 명세 검수 (1초 이내)**:
  ```bash
  zsh .nonstop/run-minimal-check.sh "node --check desktop/web/app.js && node android/scripts/verify-android-specs.mjs && node --test backend/tests/*.test.mjs" 30
  ```
- **단일 모듈 테스트 예시**:
  ```bash
  zsh .nonstop/run-minimal-check.sh "node --test backend/tests/engine.test.mjs" 30
  ```
- **Android 단위 테스트 + Debug APK 빌드**:
  ```bash
  JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home ANDROID_HOME=$HOME/Library/Android/sdk gradle -p android :core-domain:test :app:assembleDebug
  ```
- **Mac mini 네이티브 앱(`DaeguTrafficAlert.app`) 빌드·설치**:
  ```bash
  zsh desktop/macos/build-and-install.sh
  ```

## 4. 무정지 6단계 사이클 & 가짜 완료 금지
- 모든 개발 작업은 `[1. 기획 → 2. 예측 → 3. 개발 → 4. 문제판단 → 5. 최소검수 → 6. 수정·커밋]` 사이클을 따른다.
- Mock/Stub 통과를 실데이터 API 또는 실기기 완료로 선언하지 않는다. API 키 발급 후 `node backend/scripts/verify-live-apis.mjs` 또는 `POST /config/test-live`로 실응답을 검증한 뒤에만 실데이터 완료로 표기한다.
