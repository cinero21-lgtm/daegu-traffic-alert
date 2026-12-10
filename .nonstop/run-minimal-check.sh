#!/bin/zsh
# 최소 검수 실행기 (Context Rot 원천 차단용)
# 사용법: ./run-minimal-check.sh "<검수 명령>" [제한초=30]
# 동작: 원본 출력은 파일로만 저장하고, 성공 시 PASS 1줄 / 실패 시 핵심 에러 25줄만 출력해 AI 컨텍스트 오염을 막는다.
setopt pipefail
CMD="$1"
TIMEOUT_SEC="${2:-30}"
if [ -z "$CMD" ]; then
  echo "USAGE: run-minimal-check.sh \"<command>\" [timeout_sec]" >&2
  exit 2
fi

LOG_DIR="${NONSTOP_LOG_DIR:-.nonstop/logs}"
mkdir -p "$LOG_DIR"
OUT_FILE="$LOG_DIR/last-verify.log"
START_TS=$(date +%s)

python3 - "$CMD" "$TIMEOUT_SEC" "$OUT_FILE" <<'PY'
import subprocess, sys, time
cmd, timeout_s, out_path = sys.argv[1], int(sys.argv[2]), sys.argv[3]
t0 = time.time()
try:
    with open(out_path, "w", encoding="utf-8", errors="replace") as f:
        proc = subprocess.run(cmd, shell=True, stdout=f, stderr=subprocess.STDOUT, timeout=timeout_s)
    elapsed = round(time.time() - t0, 1)
    if proc.returncode == 0:
        print(f"PASS ({elapsed}s): {cmd}")
        sys.exit(0)
    print(f"FAIL (exit={proc.returncode}, {elapsed}s): {cmd}  [raw: {out_path}]")
    with open(out_path, "r", encoding="utf-8", errors="replace") as f:
        lines = [ln.rstrip() for ln in f.readlines() if ln.strip()]
    for ln in lines[-25:]:
        print("  " + ln[:240])
    sys.exit(proc.returncode)
except subprocess.TimeoutExpired:
    print(f"TIMEOUT (>{timeout_s}s): {cmd} — 테스트 범위가 너무 넓거나 무한 대기 중입니다. 단일 모듈 검사로 줄이세요.")
    sys.exit(124)
PY
