# ROADMAP — 대구 실시간 교통 알림 앱 무정지 개발 계획

상태 표기: `[ ]` 대기 · `[~]` 진행 중 · `[x]` 완료(로컬 코드/단위 실증) · `[!]` BLOCKED(사람 조치/외부 키·SDK 대기)

## Phase 1: 백엔드 수집기 & 판정 엔진 (데이터·로직 선행)
- [x] 01. [Cycle 001] 백엔드 프로젝트 골격, 공통 스키마·상수(등급/쿨다운/1줄 포맷), 대구 소통·돌발·ITS 정규화 파서 + 장애 폴백
- [x] 02. [Cycle 002] 지연 판정 엔진(경로 A/B 비교, 출발 권장 시각 역산, 등급·15분 쿨다운·조용한 시간·해소·복구)
- [x] 03. [Cycle 003] 가짜 돌발 10종 시나리오(발생→악화→해소, API 장애→복구) 통합 검증 + 영속 상태 저장소(`JsonStateStore` / Firestore 어댑터)
- [x] 04. [Cycle 004] Cloud Functions 핸들러(`collectTraffic`, `evaluateAndDispatch`, `syncProfile`) + 정기 브리핑(`60/30/10분`)·FCM 디스패처

## Phase 2: Android 네이티브 앱 골격 & 로컬·FCM 파이프라인
- [x] 05. [Cycle 005] Android Gradle/Compose 프로젝트 골격, Room + DataStore 모델, T-800 디자인 토큰(색상·타이포·각진 HUD 컴포넌트)
- [x] 06. [Cycle 006] 홈 대시보드·돌발 목록·알림 상세(외부 내비 딥링크)·프로필 설정·빈/오류/권한 거부 상태 화면 + 출발역산/UI 상태 로직 테스트
- [x] 07. [Cycle 007] FCM 수신 서비스(등급별 채널·소리·진동 분리), 카카오맵 경로 A/B 화면, Jetpack Glance 홈 위젯

## Phase 3: T-800 자산 생성 & 실데이터/실기기 연결 대기
- [x] 08. [Cycle 008] T-800 기준 이미지(`t800_ref_master.png`) + 핵심 화면 자산 생성 & 앱 리소스 배치 + 전체 백엔드 테스트 점검
- [x] 09. [Cycle 009] 백엔드 HTTP REST API 서버(`server.mjs`: 프로필·대시보드·돌발 목록·수집 트리거) 구현 및 HTTP 통합 검증
- [x] 10. [Cycle 010] Android Gradle Room KSP/BuildConfig 보강 + HTTP 동기화 클라이언트(`TrafficApiClient`) 및 `TODO` 제거
- [x] 11. [Cycle 011] 스플래시 자산(`bg_splash_t800`)·스플래시 화면, 카카오맵 폴리라인/마커, 경로 A/B 설정 완성
- [x] 12. [Cycle 012] Android SDK 확인 및 실제 Gradle `:core-domain:test` · `:app:assembleDebug` APK 빌드 검증
- [!] 13. [BLOCKED] 공공데이터포털/ITS/카카오맵 실API 키 발급, Firebase 배포 및 실기기 7일 병행 검증

## Phase 4: 맥미니(macOS) PC 테스트 버전 개발·설치·실행
- [x] 14. [Cycle 013] 백엔드 확장(정적 UI 서빙, 프리셋·알림이력·실키 저장/상태 조회, 실시간 이벤트 큐) 및 테스트
- [x] 15. [Cycle 014] T-800 HUD 데스크톱 UI(대시보드·대구 A/B 캔버스 지도·돌발목록·프로필·PC 시뮬레이터) 구현 및 검증
- [x] 16. [Cycle 015] macOS 네이티브 `.app`(`Swift WKWebView` + 내장 백엔드 + `.icns` + 알림 브리지) 빌드·설치·실행 검증

## Phase 5: T-800 전체 HUD 컨셉·비율 교정, 범어동⇄북구 경로 및 API 연결 가이드 고도화
- [x] 17. [Cycle 016] 오전 범어동→북구 / 오후 북구→범어동 경로 프리셋, 교통량 급증·도로 혼잡·공사 원인 판정 & API 연결 진단 엔드포인트
- [x] 18. [Cycle 017] T-800 전체 앱 HUD 디자인 리뉴얼(이미지 비율·눈 클리핑 수정, 전후면 스캔 HUD, 상세 API 연결 마법사) + Android 비율 수정
- [x] 19. [Cycle 018] 맥미니 `.app` 재빌드·재설치·재실행 및 전체 테스트 스위트 검증

## Phase 6: 구글 캘린더 연동 당일 이동 경로 자동 등록
- [x] 20. [Cycle 019] 구글 캘린더 ICS/JSON 파서 및 대구 구·동/지점 기반 당일 이동 경로 자동 추출기 구현
- [x] 21. [Cycle 020] 백엔드 `/calendar/*` API, 자동 스케줄 동기화 및 통합 테스트
- [x] 22. [Cycle 021] T-800 HUD 구글 캘린더 자동 경로 UI·연동 가이드, Android 반영 및 맥미니 `.app` 재설치·실행 검증
- [x] 23. [Cycle 022] ITS `/trafficInfo` + `/eventInfo` 대구 바운딩박스·응답헤더 검증 추가 및 맥미니·GitHub 동기화

## Phase 7: 목적지 입력 기반 최단시간(교통흐름반영) 자가용 경로 탐색
- [x] 24. [Cycle 023] 9,004링크 ITS 실시간 그래프 Dijkstra + 돌발 회피 + 대안 비교 라우터(`router.mjs`) 및 단위 테스트
- [x] 25. [Cycle 024] `/route/search` · `/route/register` API & T-800 HUD 목적지 원클릭 최단경로 탐색 UI 구현
- [x] 26. [Cycle 025] Android 연동, 맥미니 `.app` 재설치·실데이터 최단경로 E2E 실증 및 GitHub 동기화

## Phase 8: 구글지도 목적지 검색·실시간 정체 반영 & 구글계정 연동 삼성폰 푸시
- [x] 27. [Cycle 026] Google Maps Places 검색 + Directions(`departure_time=now`) 폴리라인·정체 판별 라우터 구현
- [x] 28. [Cycle 027] 삼성폰 FCM HTTP v1 푸시 모듈(`samsungPush.mjs`) & 2분 주기 백그라운드 감시 루프 구현
- [x] 29. [Cycle 028] T-800 HUD·Android 반영, 맥미니 앱·APK 재빌드 및 GitHub 최신 업로드
