#!/usr/bin/env bash
# Commits whatever is staged/changed, pushes the branch, waits for the GitHub
# Actions build and prints the result. Exit 0 only when the APK was built.
# Only the orchestrator runs this (one build at a time).
set -u
cd "$(dirname "$0")/.."
BR=$(git rev-parse --abbrev-ref HEAD)
OUT="apk-builds-$(echo "$BR" | tr '/' '-')"
git add -A
git -c user.name="Claude" -c user.email="noreply@anthropic.com" commit -q -m "${1:-Build}" 2>/dev/null || true
git -c push.negotiate=true push -q -u origin "$BR" 2>&1 | grep -v "negotiation" | tail -3
SHA=$(git rev-parse HEAD)
echo "pushed $SHA, waiting for build..."
for i in $(seq 1 36); do
  if git fetch -q origin "$OUT" 2>/dev/null && [ "$(git show FETCH_HEAD:SOURCE_SHA 2>/dev/null)" = "$SHA" ]; then
    ST=$(git show FETCH_HEAD:STATUS)
    echo "RESULT: $ST"
    if [ "$ST" = "ok" ]; then exit 0; fi
    git show FETCH_HEAD:errors.txt 2>/dev/null | head -n 200
    echo "---- log tail ----"
    git show FETCH_HEAD:build-log.txt 2>/dev/null | grep -vE "^\s+at |^$" | tail -n 40
    exit 1
  fi
  sleep 30
done
echo "RESULT: timeout (no build result after 18 minutes)"; exit 2
