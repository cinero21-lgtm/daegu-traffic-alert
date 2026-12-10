# Cycle 008 — T-800 기준·파생 이미지 자산 생성 및 전체 검수

## 1. 기획
- 목표: `t800_ref_master.png` 확정 후 파생 자산 4종·아이콘·위젯 실루엣 배치 및 8사이클 전체 검수.
- 대상: `assets/`, `android/app/src/main/res/drawable-nodpi/`, `mipmap-xxxhdpi/ic_launcher.png`, `verify-android-specs.mjs`.

## 2. 예측
1. 일반 해골/텍스트 삽입 위험 → 생성물 전수 육안 검사(무텍스트·동일 크롬 두개골·붉은 광학 센서 확인).
2. `card_normal_hud` 503 일시 오류 → 타 생성기 완료 후 재시도해 정상 확보.
3. 리소스 누락 위험 → `verify-android-specs.mjs`에 drawable/mipmap 실존 검증 추가.

## 3. 문제판단 & 검수
- `ffmpeg` WebP 인코더 부재로 `sips` PNG 변환으로 전환해 Android `drawable-nodpi` 배치 완료.
- 8사이클 전체 검수: `PASS (0.2s): node android/scripts/verify-android-specs.mjs && node --test backend/tests/*.test.mjs`

## 4. 다음 행동
- `.nonstop/BLOCKED.md` 항목(공공데이터/카카오맵 키 발급, Firebase 연결, Android SDK `platforms` 설치 및 실기기 테스트) 해소 후 실데이터·APK 빌드·7일 병행 검증 진행.
