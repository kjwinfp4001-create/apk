#!/bin/bash
# 가상 폰에 깔고 AppTest를 돌린 뒤 화면 사진을 꺼낸다
P=com.example.posematch; R=$P.test/androidx.test.runner.AndroidJUnitRunner
adb shell settings put global hide_error_dialogs 1
adb install -r -g --abi arm64-v8a PoseMatch.apk || exit 1
adb install -r -t test.apk || exit 1
adb shell am force-stop com.google.android.apps.nexuslauncher
adb logcat -c
adb shell am instrument -w -e class $P.AppTest $R | tee result.txt
mkdir -p shots
for f in $(adb shell run-as $P ls files | tr -d '\r' | grep '^shot-'); do adb exec-out run-as $P cat files/$f > shots/$f; done
# 바쁜 폰 흉내: 코어를 계속 쓰면서 한 번 더
for i in 1 2 3; do adb shell 'timeout 240 sh -c "while :; do :; done"' & done
adb shell am instrument -w -e class $P.AppTest#b_장면마다_맞는사진을찾는지,$P.AppTest#c_이초뒤에_사진이뜬다 $R | tee result2.txt
adb logcat -d | grep -E "시험결과|PoseMatch|AndroidRuntime|FATAL" | cut -c1-400 | tail -150
grep -q "OK (6 tests)" result.txt && grep -q "OK (2 tests)" result2.txt
