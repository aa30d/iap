#!/usr/bin/env bash
# Emits Gradle diagnostics as ::error:: workflow commands so they show up as check-run
# annotations (and in the Actions UI) without needing to download logs or artifacts.
#
# Usage: emit_annotations.sh <log-file> <tag>
set -uo pipefail

LOG="${1:?log file required}"
TAG="${2:-gradle}"
MAX_LINES=900

esc() {
  printf '%s' "$1" | tr -d '\r' | sed 's/%/%25/g' | cut -c1-"$MAX_LINES"
}

emit() {
  local title="$1" line="$2"
  printf '::error title=%s::%s\n' "$title" "$(esc "$line")"
}

emit_block() {
  local title="$1" count="$2"
  local n=0
  while IFS= read -r line; do
    [ -z "$line" ] && continue
    emit "$title" "$line"
    n=$((n + 1))
    [ "$n" -ge "$count" ] && break
  done
}

# 1. Compiler / task error lines.
emit_block "$TAG" 25 < <(
  grep -E '^e: |error:|FAILED|Execution failed|Caused by:|> Task .* FAILED|Unresolved reference|Could not (resolve|find|GET)' "$LOG" \
    | awk '!seen[$0]++' | head -n 25
)

# 2. The "What went wrong" section, which carries the actual cause.
if grep -q 'What went wrong' "$LOG"; then
  emit_block "$TAG-why" 20 < <(awk '/What went wrong/{f=1} f' "$LOG" | head -n 20)
fi

# 3. Tail of the log for context.
emit_block "$TAG-tail" 30 < <(tail -n 30 "$LOG")

# 4. Print the tail to the step log as well.
echo "---- tail of $LOG ----"
tail -n 30 "$LOG"
