# Codex 작업 지시 프롬프트 (복사해서 바로 붙여넣기)

아래 내용을 그대로 Codex에 붙여넣어 작업을 이어가세요.

---

```text
저장소 `cinero21-lgtm/daegu-traffic-alert` (branch: `main`)의 `HANDOFF.md`와 `AGENTS.md`를 먼저 읽고, 현재 기준 빌드 `B29`에서 이어서 작업해줘.

[현재 완료된 기준 상태 (B29)]
- 앱 내부 5-레이어 실시간 교통지도 구현 완료 (`android/app/src/main/java/com/daegu/trafficalert/ui/screens/DaeguMapScreen.kt`):
  - 외부 구글맵 의존 없이 대구교통센터 공식 GeoServer WMS(`https://car.daegu.go.kr:8443/geoserver/atms3/wms`, `atms3:moct_link`, `EPSG:3857`)의 실시간 도로 소통 색상(초록=원활, 노랑=서행, 빨강=정체)을 60초마다 갱신해 인앱 지도 위에 1:1 오버레이
  - OSRM 경로선 + 색상별 발광 핀포인트(사고·통제=빨강, 정체·급증=주황, 공사=노랑) + 회전 GPS 포인터
- 실측 교통·돌발 수집 엔진 (`android/app/src/main/java/com/daegu/trafficalert/data/StandaloneTrafficEngine.kt`):
  - 심야(23~06시) 및 1km 미만 단거리 신호대기 오탐 차단, 모든 실측 알림에 출처·발생시각 원문 표기

[이번에 Codex가 수행할 작업]
1. 인앱 교통지도 핀포인트 인터랙션 고도화 (`DaeguMapScreen.kt`):
   - 지도 위 핀포인트 마커를 손가락으로 탭했을 때(Canvas hit-test) 해당 지점의 상세 정보 팝업(유형, 출처, 발생시각, 도로명, 심각도/속도, 내 위치와의 거리)을 표시할 것.
   - 지도 배경은 풀블리드(전체 화면)로 확장하고, 상/하단 HUD 오버레이에만 `safeDrawingPadding()`을 적용해 삼성폰 전체 액정을 꽉 채우게 개선할 것.
2. 실측 알림 판별·중복 방지 로직 단위 테스트화 (`core-domain` + `StandaloneTrafficEngine.kt`):
   - 심야 오탐 차단, 단거리 신호대기 제외, 대구 핀포인트 매핑, 이벤트별 중복 알림 방지(`incidentId`/지점 키 기반)를 `core-domain` 순수 Kotlin 모듈로 분리하고 JUnit 테스트를 추가해 통과시킬 것.
3. 경로 입력 편의성 개선 (`DashboardScreen.kt`):
   - 최근 검색 출발/도착지 저장 및 원탭 `출발 ⇄ 도착` 전환 버튼 추가.

[검증 및 마감 규칙]
- 수정 후 `gradle :core-domain:test :app:assembleDebug --no-daemon`으로 컴파일과 단위 테스트 통과를 반드시 확인할 것.
- 빌드 번호는 `android/build-number.txt`를 기준으로 증가(`30`)시키고, 가짜/모의 교통 데이터를 실데이터처럼 표시하지 말 것.
- `.env`나 API 키 등 비밀값은 절대 커밋하지 말 것.
```
