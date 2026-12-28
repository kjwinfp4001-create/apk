#!/bin/sh
# 첫 글자가 잘리지 않게: 녹음 뒤 여유분을 버리지 않음 (녹음 끝은 앱이 조용한 0.25초로 채움)
set -e
f="$1/src/qwen3_tts.cpp"
grep -q "(n_ref_frames \* 80 + 3600 + 1919) / 1920" "$f"
sed -i 's|(n_ref_frames \* 80 + 3600 + 1919) / 1920|0|' "$f"
