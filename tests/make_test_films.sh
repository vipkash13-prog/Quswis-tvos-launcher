#!/usr/bin/env bash
# Builds two small test films for the films player test (served by tests/fake_xtream_server.py):
#   6001.mkv  English sound first (marked default), Arabic sound second, English and Arabic subtitles
#   6002.mkv  English sound only, English and Arabic subtitles
set -euo pipefail
out="${1:-/tmp/test-films}"
mkdir -p "$out"
printf '1\n00:00:00,000 --> 00:02:00,000\nEnglish test subtitle\n' > "$out/en.srt"
printf '1\n00:00:00,000 --> 00:02:00,000\nترجمة عربية للاختبار\n' > "$out/ar.srt"
common=(-hide_banner -loglevel error -y -f lavfi -i "testsrc2=size=426x240:rate=25:duration=120")
ffmpeg "${common[@]}" -f lavfi -i "sine=frequency=440:duration=120" -f lavfi -i "sine=frequency=880:duration=120" \
  -i "$out/en.srt" -i "$out/ar.srt" -map 0:v -map 1:a -map 2:a -map 3 -map 4 \
  -c:v libx264 -preset veryfast -profile:v baseline -pix_fmt yuv420p -g 25 -c:a aac -b:a 64k -c:s srt \
  -metadata:s:a:0 language=eng -metadata:s:a:1 language=ara -metadata:s:s:0 language=eng -metadata:s:s:1 language=ara \
  -disposition:a:0 default -disposition:a:1 0 -disposition:s:0 0 -disposition:s:1 0 "$out/6001.mkv"
ffmpeg "${common[@]}" -f lavfi -i "sine=frequency=440:duration=120" -i "$out/en.srt" -i "$out/ar.srt" \
  -map 0:v -map 1:a -map 2 -map 3 \
  -c:v libx264 -preset veryfast -profile:v baseline -pix_fmt yuv420p -g 25 -c:a aac -b:a 64k -c:s srt \
  -metadata:s:a:0 language=eng -metadata:s:s:0 language=eng -metadata:s:s:1 language=ara \
  -disposition:a:0 default -disposition:s:0 0 -disposition:s:1 0 "$out/6002.mkv"
ls -l "$out"
