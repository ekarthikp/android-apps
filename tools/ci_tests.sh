#!/usr/bin/env bash
# Waits for the GitHub Actions "Tests" workflow (unit tests, screen tests, crash robot) to
# publish test-results-<branch> for the current HEAD, prints the result.
# Exit 0 only when STATUS is ok (1 = failed, 2 = timeout).
#
#   bash tools/ci_tests.sh                     wait for the result of the already pushed HEAD
#   bash tools/ci_tests.sh --push "message"    commit, push (exactly like ci_build.sh), then wait
#
# Without --push it never commits or pushes. Only the orchestrator runs this.
set -u
cd "$(dirname "$0")/.."
BR=$(git rev-parse --abbrev-ref HEAD)
OUT="test-results-$(echo "$BR" | tr '/' '-')"

if [ "${1:-}" = "--push" ]; then
  git add -A
  git -c user.name="Claude" -c user.email="noreply@anthropic.com" commit -q -m "${2:-Tests}" 2>/dev/null || true
  git -c push.negotiate=true push -q -u origin "$BR" 2>&1 | grep -v "negotiation" | tail -3
fi

SHA=$(git rev-parse HEAD)
if git fetch -q origin "$BR" 2>/dev/null && ! git merge-base --is-ancestor "$SHA" FETCH_HEAD 2>/dev/null; then
  echo "note: HEAD $SHA is not on origin/$BR yet; push it (or use --push) or this will time out"
fi
echo "waiting for test results of $SHA on $OUT..."

show() { git show "FETCH_HEAD:$1" 2>/dev/null; }

for i in $(seq 1 160); do
  if git fetch -q origin "$OUT" 2>/dev/null && [ "$(show SOURCE_SHA)" = "$SHA" ]; then
    ST=$(show STATUS)
    echo "RESULT: $ST"
    show summary.txt
    if [ "$ST" = "ok" ]; then exit 0; fi

    echo "---- unit test failures ----"
    git ls-tree -r --name-only FETCH_HEAD -- unit/ build/ 2>/dev/null | while IFS= read -r f; do
      echo "== $f"; show "$f" | head -n 150
    done
    echo "---- screen tests (last 80 lines of screen/instrument.txt) ----"
    show screen/instrument.txt | tail -n 80
    echo "---- robot crash logs ----"
    git ls-tree -r --name-only FETCH_HEAD -- robot/ mini/ 2>/dev/null \
      | grep -E "summary\.txt|crash|/anr/|anr-analysis|mini/" | while IFS= read -r f; do
        BODY=$(show "$f")
        [ -n "$BODY" ] || continue
        echo "== $f"; printf '%s\n' "$BODY" | head -n 120
      done
    exit 1
  fi
  sleep 30
done
echo "RESULT: timeout (no test result after 80 minutes)"; exit 2
