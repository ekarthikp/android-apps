#!/bin/bash
# last touch on the mix: a little less sub and air, more of what a phone's speaker can play; then the usual level
cd "$(dirname "$0")"
for f in v h; do
  EQ="lowshelf=f=95:g=-2.6:t=q:w=0.7,highshelf=f=9000:g=-3.2:t=q:w=0.7"
  g=$(ffmpeg -hide_banner -i $f.wav -af "$EQ,ebur128" -f null - 2>&1 | grep 'I:' | tail -1 | awk '{print -13.9-$2}')
  ffmpeg -y -loglevel error -i $f.wav -af "$EQ,volume=${g}dB,aresample=192000,alimiter=limit=0.855:attack=2:release=60:level=false:latency=1,aresample=48000" -t 25 -c:a pcm_s24le $f-master.wav
  echo "$f gain $g"; python3 ear.py $f-master.wav
done
