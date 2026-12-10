# Antigravity ↔ Codex / 터미널 무손실 승계 지시문 (`HANDOFF_PROMPT.md`)

## 1. Codex에서 100% 싱크로율로 이어갈 때 (복붙용 프롬프트)
아래 문구를 Codex 새 세션에 그대로 붙여넣으세요:

```text
이 저장소(cinero21-lgtm/daegu-traffic-alert)는 Antigravity에서 Cycle 021까지 개발·검증된 상태이며, 이제부터 Codex가 동일한 컨텍스트와 100% 싱크로율로 작업을 이어받는다.

1. 먼저 `AGENTS.md`, `.nonstop/NORTH_STAR.md`, `.nonstop/ROADMAP.md`, `.nonstop/state.json`, `.nonstop/BLOCKED.md`, 그리고 가장 최근 사이클 파일(`.nonstop/cycles/cycle-021.md`) 단 1개만 읽어 현재 상태를 정확히 파악하라.
2. 지금까지 완성된 코드·T-800 HUD 디자인 규칙(16:9 비율 유지, #0B0E13/#00C2D1/#E10600, 0px 각진 패널)·주 이용 경로(오전 범어동→북구, 오후 북구→범어동)·구글 캘린더 자동 등록을 절대 되돌리거나 임의로 변경하지 마라.
3. 모든 검수는 `.nonstop/run-minimal-check.sh`를 사용하고, API 키/Firebase/실기기 없이 mock 통과를 실연동 완료로 선언하지 마라.
4. 변경 작업 시 `.nonstop/cycles/cycle-NNN.md`(30줄 이내), `.nonstop/ROADMAP.md`, `.nonstop/state.json`을 함께 갱신하고 커밋하라.
```

## 2. 터미널 루프 재개 시
```bash
rm -f .nonstop/STOP
caffeinate -dimsu zsh .nonstop/nonstop-loop.sh
```
