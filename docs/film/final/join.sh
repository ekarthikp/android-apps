#!/bin/bash
# joins the scenes of one shape, adds the sound; writes master-$1.mp4 and the copy people get
set -e
cd "$(dirname "$0")"; f=$1; name=$2
ls $f-*-*.mp4 | sort | sed "s/^/file '/; s/$/'/" > cat-$f.txt
ffmpeg -y -loglevel error -f concat -safe 0 -i cat-$f.txt -i ../snd/$f-master.wav -map 0:v -map 1:a -c:v copy -c:a aac -b:a 320k -ar 48000 -movflags +faststart master-$f.mp4
ffmpeg -y -loglevel error -i master-$f.mp4 -c:v libx264 -preset slow -crf 17.5 -maxrate 24M -bufsize 36M -profile:v high -pix_fmt yuv420p -g 30 -colorspace bt709 -color_primaries bt709 -color_trc bt709 -c:a copy -movflags +faststart $name.mp4
for x in master-$f.mp4 $name.mp4; do ffprobe -v error -count_frames -show_entries stream=codec_name,width,height,nb_read_frames,duration,bit_rate,sample_rate -of csv=p=0 $x; ls -la $x | awk '{print $5}'; done
