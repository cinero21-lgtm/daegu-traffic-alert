# Cycle 004 — Cloud Functions 오케스트레이터 & FCM 디스패처

## 1. 기획
- 목표: KST 요일·시간창 필터, High Priority Data FCM 빌더, Firestore 어댑터 및 실API 검증 CLI 구현.
- 대상: `backend/src/fcmDispatcher.mjs`, `backend/src/worker.mjs`, `backend/functions/index.mjs`, `backend/scripts/verify-live-apis.mjs`, `backend/tests/worker.test.mjs`.

## 2. 예측
1. UTC/KST 시차 버그 → `Asia/Seoul` 명시 변환(`toKstClock`).
2. Doze 모드 누락 → `android.priority: "high"` + `data`-only 페이로드.
3. 시간창 밖 오알림 → 활성 요일 + `T-90 ~ T+15분` 필터.

## 3. 문제판단 & 검수
- 발견 결함: `alert_logs` 엔트리에 `profileId` 필드가 빠져 Firestore `.where("profileId", "==", ...)` 쿼리가 빈 결과를 반환할 수 있는 문제 적발 및 `engine.mjs` 보완.
- 최소검수: `PASS (0.1s): node --test backend/tests/worker.test.mjs`

## 4. 다음 행동
- Cycle 005: Android 네이티브 프로젝트 골격(Kotlin + Compose + Room + DataStore + T-800 HUD 테마 토큰).
