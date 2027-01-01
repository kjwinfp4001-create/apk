#!/bin/bash
# 윈도우(깃 배시)에서 exe 폴더 만들기: dll 폴더가 먼저 있어야 함
set -e
cd "$(dirname "$0")"; S=../secretai/src/main
rm -rf out && mkdir -p out/in
kotlinc -nowarn -include-runtime -jvm-target 17 -d out/in/app.jar src/*.kt $S/java/com/example/secretai/{Scorer,Store,Talk,Limit}.kt
cp $S/assets/talk.txt out/ && (cd out && jar uf in/app.jar talk.txt) && cp ../dll/*.dll out/in/
if (mkdir -p out/c && cd out/c && jar xf ../in/app.jar && grep -rl "java/net" com org/json); then echo "통신 코드가 있음"; exit 1; fi; echo "앱 코드에 통신 없음"
jpackage --type app-image --name SecretAI --input out/in --main-jar app.jar --main-class com.example.secretai.MainKt --icon icon.ico --dest out/exe --app-version 1.${GITHUB_RUN_NUMBER:-0} --vendor SecretAI --description "비밀 AI" \
  --add-modules java.base,java.desktop,java.management,jdk.management,jdk.accessibility --jlink-options "--strip-debug --no-man-pages --no-header-files --compress zip-6" \
  --java-options '-Dsecretai.lib=$APPDIR' --java-options '-Xmx700m' --java-options '-XX:+UseSerialGC' --java-options '-Dstdout.encoding=UTF-8'
cp 읽어보기.txt out/exe/SecretAI/; du -sh out/exe/SecretAI; cat out/exe/SecretAI/app/SecretAI.cfg
