#!/bin/bash
# renders the film scene by scene; a scene that is already there is kept
cd "$(dirname "$0")"
for fmt in $1; do for r in $(cat final/list-$fmt.txt); do set -- ${r/-/ }; o=final/$fmt-$(printf %03d $1)-$(printf %03d $2).mp4; [ -f $o ] && continue; for try in 1 2 3; do node render.mjs $fmt $1 $2 $o >> final/log.txt 2>&1 && break; sleep 3; done; done; done
echo "done $(date -u +%T)" >> final/log.txt
