#!/usr/bin/env bash
# Self-test for close-released-features.sh: it closes every open section, touches nothing else, and does nothing twice.
set -uo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CLOSE="$SCRIPT_DIR/close-released-features.sh"
REAL="$SCRIPT_DIR/../../contract/src/jvmTest/resources/what-clients-send.txt"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

failures=0

check() {
  local label="$1"
  shift
  if "$@" >"$WORK/out" 2>&1; then
    echo "ok   — $label"
  else
    echo "FAIL — $label" >&2
    sed 's/^/       /' "$WORK/out" >&2
    failures=$((failures + 1))
  fi
}

refuses() { ! "$@"; }

cat >"$WORK/record" <<'RECORD'
#   [A_FEATURE] new #fingerprint   may still grow

[OPEN_ONE] new #0123456789ab
BookService.anything new(id)

[OPEN_AND_EMPTY] new #ba9876543210

[CLOSED] #aaaaaaaaaaaa
Request.field

[harmless: what is new here takes nothing from anyone]
Request.other
RECORD
sed -e 's/^\[OPEN_ONE\] new /[OPEN_ONE] /' -e 's/^\[OPEN_AND_EMPTY\] new /[OPEN_AND_EMPTY] /' \
  "$WORK/record" >"$WORK/want"

check "runs" bash "$CLOSE" "$WORK/record"
check "closes the open sections, and changes nothing else" diff "$WORK/want" "$WORK/record"
check "runs again" bash "$CLOSE" "$WORK/record"
check "changes nothing the second time" diff "$WORK/want" "$WORK/record"

{ cat "$REAL"; printf '\n[THROWAWAY] new #0123456789ab\n'; } >"$WORK/real"
check "runs on the committed record" bash "$CLOSE" "$WORK/real"
check "leaves nothing open there" refuses grep -E '^\[.*\] new' "$WORK/real"

printf '[TWO SPACES]  new #0123456789ab\n' >"$WORK/typo"
check "refuses a heading it can't close" refuses bash "$CLOSE" "$WORK/typo"
check "refuses a missing record" refuses bash "$CLOSE" "$WORK/does-not-exist"

if [ "$failures" -gt 0 ]; then
  echo "close-released-features.test: $failures case(s) wrong" >&2
  exit 1
fi
echo "close-released-features.test: all cases behave."
