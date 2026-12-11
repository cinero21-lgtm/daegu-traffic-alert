# HANDOFF — Daegu Traffic Alert (T-800 HUD)

작성: 2026-12-11 · 기준 빌드: Android `B24` (`DTA-b24.apk`) · 저장소: https://github.com/cinero21-lgtm/daegu-traffic-alert (private)

## 1. 현재 상태 (사실만)
| 영역 | 상태 |
| --- | --- |
| 백엔드 실데이터 | `car.daegu.go.kr` 무인증(정체/돌발/통제) 정상. ITS 키는 월 한도 초과(4001) → 30분 쿨다운. 공공데이터포털/Google/Kakao 키 미설정 |
| 경로 | OSRM 실도로 + 포털 정체 보정. Google 키 없으면 Google 지도는 도로타일 폴백 |
| Mac 앱 | `/Applications/DaeguTrafficAlert.app` (WKWebView + 내장 Node). 키 파일: `~/Library/Application Support/DaeguTrafficAlert/.env` |
| Android | Compose + WebView 지도. 실기기(삼성) 화면 비율/인셋 수정 B24에 반영 — **실기기 확인 미완료** |
| FCM 푸시 | google-services.json/서비스계정 연결됨, 실기기 수신 미검증 |
| 네이버 지도 | **보류** (사용자 결정) |

## 2. 이번 수정: 삼성폰 메뉴가 화면 밖으로 벗어나는 문제
- **원인(추정 근거 있음):** `targetSdk=35` → Android 15에서 edge-to-edge 강제. 기존 코드는 인셋 처리(`safeDrawingPadding`/`enableEdgeToEdge`)가 없어 컴포저블이 상태바·제스처바·노치 아래로 그려짐.
- **조치:** `MainActivity.kt` — `enableEdgeToEdge()` + 루트 `Box(...safeDrawingPadding())`; `AndroidManifest.xml` — `adjustResize`, `configChanges`(회전/폰트/밀도 변경 시 재시작 방지).
- **미검증 항목(실기기 필요):** 접이식/폴드, 가로 모드, 폰트 크기 "아주 크게", 제스처 vs 3버튼 내비.
- **권장 후속:** 지도 화면은 현재 인셋 안쪽으로만 그려짐 → 지도만 풀블리드로 하고 HUD만 인셋 적용하도록 개선(Muse 과제 2).

## 3. 빌드 규칙 (고정)
- 빌드번호 단일 소스: `android/build-number.txt`
- 릴리스: `bash scripts/release-android.sh` → 번호 +1 → `dist/DTA-b{N}.apk` (+SHA256). 앱 대시보드 상단에 `B{N}` 표시.
- GitHub Release 제목은 **`b{N}`** 한 단어 형식, 자산명은 `DTA-b{N}.apk` / `DTA-b{N}-mac.zip`.
- 규칙: APK 이름·제목에 버전 설명 문장을 넣지 않는다 (변경 내용은 릴리스 노트 본문에).

## 4. 검증 명령
```bash
zsh .nonstop/run-minimal-check.sh "node --check desktop/web/app.js && node --test backend/tests/*.test.mjs" 30
bash scripts/release-android.sh
zsh desktop/macos/build-and-install.sh
```

## 5. 알려진 한계 (과장 없이)
1. 사고·공사 알림 품질은 `car.daegu.go.kr` 응답에 종속(비공식 포털 엔드포인트, 예고 없이 변경될 수 있음).
2. OSRM 공개 서버는 SLA 없음 → 장애 시 직선 축 폴백.
3. Android 디버그 서명 APK(Play 배포 불가). Google Maps 키 없으면 구글 지도 아님.
4. 유선 기기 없이 개발 → Android UI는 컴파일·단위테스트까지만 자동 검증.
5. 비밀값(`.env`, `google-services.json`, 서비스계정 JSON)은 저장소에 없음 — 사용자 로컬에만 존재.
