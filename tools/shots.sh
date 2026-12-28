#!/usr/bin/env bash
# Drives the app through menus, a shot and the kill-cam, and saves frames to look at.
# Needs a Godot 4.6 binary, xvfb and a software GL driver. usage: tools/shots.sh [out_dir]
cd "$(dirname "$0")/.."
LIBGL_ALWAYS_SOFTWARE=1 xvfb-run -a -s "-screen 0 1280x720x24" \
  godot --path . --fixed-fps 60 --rendering-driver opengl3 --resolution 1280x720 --audio-driver Dummy \
  -s res://tests/smoke.gd -- "${1:-/tmp/gc-smoke}"
