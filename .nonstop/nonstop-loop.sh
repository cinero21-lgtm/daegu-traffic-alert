#!/bin/zsh
# 범용 무정지 자율 개발 루프 (Codex / Grok / Claude / Gemini 공용)
# 실행 예: AGENT_CLI=grok caffeinate -dimsu zsh .nonstop/nonstop-loop.sh
# 정지: touch .nonstop/STOP
setopt pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DIR="$ROOT/.nonstop"
PROMPT_FILE="$DIR/AGENT_PROMPT.md"
LOGDIR="$DIR/logs/sessions"
AGENT_CLI="${AGENT_CLI:-codex}"
mkdir -p "$LOGDIR" "$DIR/cycles"
export PATH="$HOME/.grok/bin:$ROOT/bin:/opt/homebrew/bin:$HOME/.local/bin:$PATH"
cd "$ROOT" || exit 1

round=0
quick_fail=0
while [ ! -f "$DIR/STOP" ]; do
  round=$((round+1))
  log="$LOGDIR/session-$(printf %04d $round)-${AGENT_CLI}-$(date +%Y%m%d-%H%M%S).log"
  echo "=== [$(date '+%F %T')] 세션 $round 시작 ($AGENT_CLI) → $log" | tee -a "$DIR/logs/loop.log"
  start=$(date +%s)

  case "$AGENT_CLI" in
    grok)
      grok -p "$(cat "$PROMPT_FILE")" --always-approve >"$log" 2>&1
      ;;
    claude)
      claude -p "$(cat "$PROMPT_FILE")" --dangerously-skip-permissions >"$log" 2>&1
      ;;
    gemini)
      gemini -p "$(cat "$PROMPT_FILE")" --yolo >"$log" 2>&1
      ;;
    *)
      codex exec --dangerously-bypass-approvals-and-sandbox "$(cat "$PROMPT_FILE")" >"$log" 2>&1
      ;;
  esac
  code=$?
  elapsed=$(( $(date +%s) - start ))
  echo "=== [$(date '+%F %T')] 세션 $round 종료 (exit=$code, ${elapsed}초)" | tee -a "$DIR/logs/loop.log"

  if [ -f "$DIR/STOP" ]; then
    break
  fi

  if [ $elapsed -lt 90 ]; then
    quick_fail=$((quick_fail+1))
    wait_min=$(( quick_fail < 6 ? quick_fail * 10 : 60 ))
    echo "=== 빠른 종료 ${quick_fail}회 연속 (사용량 소진/인증/네트워크 가능성). ${wait_min}분 대기 후 자동 재개" | tee -a "$DIR/logs/loop.log"
    sleep $(( wait_min * 60 ))
  else
    quick_fail=0
    sleep 5
  fi
done
echo "=== STOP 신호 확인. 무정지 루프 안전 종료." | tee -a "$DIR/logs/loop.log"
