#!/usr/bin/env bash
# Run one prompt through the agent while recording every state transition.
# Usage: tools/e2e_case.sh "<prompt>" [timeout_ms]
set -uo pipefail
cd "$(dirname "$0")/.."

PROMPT="$1"
TIMEOUT="${2:-60000}"
LOG=/tmp/opencode/e2e_states.log

python3 tools/mcp.py agent_run "$PROMPT" --timeout "$TIMEOUT" > /tmp/opencode/e2e_result.json 2>&1 &
RUNNER=$!

: > "$LOG"
END=$((SECONDS + TIMEOUT/1000 + 15))
LAST=""
while [ $SECONDS -lt $END ] && kill -0 $RUNNER 2>/dev/null; do
  S=$(python3 tools/mcp.py agent_status 2>/dev/null | python3 -c '
import json,sys
try:
    d=json.load(sys.stdin)
    print(d["state"], "|", d["status_message"][:70])
except Exception as e:
    print("?", "|", e)
')
  if [ "$S" != "$LAST" ]; then
    echo "$(date +%H:%M:%S.%3N)  $S" >> "$LOG"
    LAST="$S"
  fi
  sleep 0.25
done
wait $RUNNER 2>/dev/null

echo "--- state transitions ---"
cat "$LOG"
echo "--- result ---"
cat /tmp/opencode/e2e_result.json
