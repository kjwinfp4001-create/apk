#!/usr/bin/env bash
# 앱에 든 엔진을 가상 폰에서 그대로 실행해 한 수씩 두게 함
set -e
D=/data/local/tmp/e; adb shell mkdir -p $D; adb push u/lib/x86_64/. $D/ > /dev/null; adb push u/assets/engine/. $D/ > /dev/null
adb shell "chmod 755 $D/*.so; mv $D/go18.bin $D/go18.bin.gz"
cat > om.txt <<'T'
INFO thread_num 3
INFO max_memory 300000000
START 15
INFO rule 0
INFO timeout_turn 3000
YXBLOCKRESET
BOARD
7,7,2
7,8,1
8,8,2
DONE
T
cat > go.txt <<'T'
boardsize 19
komi 6.5
clear_board
set_position b D4 w Q16
kata-set-param maxVisits 1000000
kata-set-param maxTime 15
kata-search_analyze b 100000
quit
T
printf 'rules = japanese\nallowResignation = false\nresignThreshold = -0.99\nresignConsecTurns = 20\nreportAnalysisWinratesAs = SIDETOMOVE\nmaxVisits = 200\nmaxTime = 4\nponderingEnabled = false\nlagBuffer = 0.1\nnumSearchThreads = 3\nnumNNServerThreadsPerModel = 1\nnumEigenThreadsPerModel = 3\nlogAllGTPCommunication = false\nlogSearchInfo = false\nlogToStderr = false\nnnCacheSizePowerOfTwo = 16\nnnMutexPoolSizePowerOfTwo = 12\n' > g.cfg
adb push om.txt go.txt g.cfg $D/ > /dev/null
adb shell "cd $D; (cat om.txt; sleep 8; echo END) | RAPFI_NO33=3 ./librapfi.so --config $D/rapfi.toml" | tr -d '\r' > om.log; tail -4 om.log; grep -qE '^[0-9]+,[0-9]+$' om.log
adb shell "cd $D; ./libkatago.so gtp -model go18.bin.gz -config g.cfg < go.txt" | tr -d '\r' > go.log; grep -oE 'move [A-T0-9]+ visits [0-9]+ ' go.log | head -3; grep -E '^play' go.log
