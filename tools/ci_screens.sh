#!/usr/bin/env bash
# Commits, pushes with [shots] in the message, waits for the pictures and unpacks them into a folder.
#   bash tools/ci_screens.sh OUT_DIR "message"      without a message it only waits for the pushed HEAD
set -u
cd "$(dirname "$0")/.."
DIR=$1
BR=$(git rev-parse --abbrev-ref HEAD)
OUT="screens-$(echo "$BR" | tr '/' '-')"
if [ -n "${2:-}" ]; then
  git add -A
  git -c user.name="Claude" -c user.email="noreply@anthropic.com" commit -q --allow-empty -m "$2 [shots]"
  git -c push.negotiate=true push -q -u origin "$BR" 2>&1 | grep -v "negotiation" | tail -3
fi
SHA=$(git rev-parse HEAD)
echo "waiting for pictures of $SHA"
for i in $(seq 1 "${WAITS:-18}"); do
  if git fetch -q origin "$OUT" 2>/dev/null && [ "$(git show FETCH_HEAD:SOURCE_SHA 2>/dev/null)" = "$SHA" ]; then
    mkdir -p "$DIR" && rm -f "$DIR"/*
    git archive FETCH_HEAD | tar -x -C "$DIR"
    echo "RESULT: $(cat "$DIR/STATUS")"; ls "$DIR" | wc -l; cat "$DIR/problems.txt" 2>/dev/null | head -60; cat "$DIR/errors.txt" | head -40
    exit 0
  fi
  sleep 30
done
echo "RESULT: not ready yet"; exit 2
