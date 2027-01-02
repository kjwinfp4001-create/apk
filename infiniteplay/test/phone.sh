#!/bin/bash
# 에뮬레이터에서 앱을 깔고 PhoneTest를 돌린 뒤 화면 사진을 꺼낸다
P=com.example.infiniteplay
adb shell settings put global hide_error_dialogs 1
# 먼저 나온 버전 위에 지우지 않고 덮어 깔리는지
curl -sL -o old.apk https://github.com/kjwinfp4001-create/apk/releases/download/play-9/InfinitePlay.apk
adb install old.apk
adb install -r -g InfinitePlay.apk || exit 1
adb install -r -t test.apk
for n in picked extra; do
  adb push infiniteplay/src/androidTest/assets/a.mp3 /sdcard/Download/$n.mp3
  adb shell content call --uri content://media --method scan_file --arg /storage/emulated/0/Download/$n.mp3
done
sleep 25
adb shell am force-stop com.google.android.apps.nexuslauncher
adb logcat -c
R=$P.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -e class $P.PhoneTest $R | tee result.txt
adb shell am force-stop $P
adb shell am instrument -w -e class $P.ResumeTest $R | tee result2.txt
mkdir -p shots
for f in $(adb shell run-as $P ls files | tr -d '\r' | grep '^shot-'); do adb exec-out run-as $P cat files/$f > shots/$f; done
adb logcat -d | grep -E "바퀴:|변환 결과|자리:|AndroidRuntime|FATAL|ExoPlayer.*rror" | tail -40
grep -q "OK (3 tests)" result.txt && grep -q "OK (3 tests)" result2.txt
