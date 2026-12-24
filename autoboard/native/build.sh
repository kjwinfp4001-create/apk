#!/usr/bin/env bash
# 최강용: Stockfish 19(신경망 포함) + KataGo 10블록 모델
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"; W="${WORK:-/tmp/strong}"; mkdir -p "$W"
NDK="${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK_HOME:?NDK 없음}}"
export PATH="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin:$PATH" LDFLAGS="-Wl,-z,max-page-size=16384"
if [ ! -d "$W/sf" ]; then git clone --depth 1 -b sf_19 https://github.com/official-stockfish/Stockfish "$W/sf"; git -C "$W/sf" apply "$ROOT/native/stockfish-challenge.patch"; fi      # 체스 챌린지 규칙
for P in arm64-v8a:armv8 x86_64:x86-64-sse41-popcnt; do
  OUT="$ROOT/src/main/jniLibs/${P%%:*}"; mkdir -p "$OUT"
  make -C "$W/sf/src" objclean; make -C "$W/sf/src" -j"$(nproc)" build COMP=ndk ARCH="${P##*:}"
  cp "$W/sf/src/stockfish" "$OUT/libstockfish19.so"; llvm-strip "$OUT/libstockfish19.so"; ls -la "$OUT"
done
mkdir -p "$ROOT/src/main/assets/engine"
[ -d "$W/kata" ] || git clone --depth 1 -b v1.15.3 https://github.com/lightvector/KataGo "$W/kata"
cp "$W/kata/cpp/tests/models/g170e-b10c128-s1141046784-d204142634.bin.gz" "$ROOT/src/main/assets/engine/go10.bin"

# 무적용: KataGo 18블록 모델 + Rapfi(오목)
curl -fsSL --retry 3 -A "Mozilla/5.0" -o "$ROOT/src/main/assets/engine/go18.bin" https://media.katagotraining.org/uploaded/networks/models/kata1/kata1-b18c384nbt-s9996604416-d4316597426.bin.gz
gzip -t < "$ROOT/src/main/assets/engine/go18.bin"
R="$W/rapfi"
if [ ! -d "$R" ]; then
  git init -q "$R"; git -C "$R" fetch -q --depth 1 https://github.com/dhbloo/rapfi 1387d11312190ec66665d361ff07a7c70221b78a; git -C "$R" checkout -q FETCH_HEAD
  git -C "$R" submodule update --init --depth 1 Networks
  git -C "$R" apply "$ROOT/native/rapfi-no33.patch"      # 3·3 금지를 엔진이 알게
fi
# 안드로이드는 pthread가 libc 안에 있어서 빈 파일로 대신함
mkdir -p "$W/stub"; [ -f "$W/stub/libpthread.a" ] || llvm-ar rc "$W/stub/libpthread.a"
for V in arm64-v8a:librapfi:USE_NEON arm64-v8a:librapfi_dot:USE_NEON_DOTPROD x86_64:librapfi:USE_SSE; do
  IFS=: read -r ABI NAME OPT <<< "$V"
  cmake -S "$R/Rapfi" -B "$W/rb-$ABI-$NAME" -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" -DANDROID_ABI=$ABI -DANDROID_PLATFORM=android-30 \
    -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release -D$OPT=ON -DNO_COMMAND_MODULES=ON -DCMAKE_EXE_LINKER_FLAGS="-L$W/stub -Wl,-z,max-page-size=16384"
  cmake --build "$W/rb-$ABI-$NAME" -j"$(nproc)"
  cp "$W/rb-$ABI-$NAME/pbrain-rapfi" "$ROOT/src/main/jniLibs/$ABI/$NAME.so"; llvm-strip "$ROOT/src/main/jniLibs/$ABI/$NAME.so"
done
cp "$R/Networks/mix9svq/mix9svqfreestyle_bsmix.bin.lz4" "$R/Networks/classical/model210901.bin" "$ROOT/src/main/assets/engine/"
# 안 쓰는 규칙(정확히 다섯·렌주) 모델은 뺌
python3 - "$R/Networks/config-example/config.toml" "$ROOT/src/main/assets/engine/rapfi.toml" <<'P'
import sys
s=open(sys.argv[1],encoding='utf-8').read(); a='[[model.evaluator.weights]]\nweight_file = "mix9svqstandard_bs15.bin.lz4"\n'; assert a in s
b='[[model.evaluator.weights]]\nweight_file_black = "mix9svqrenju_bs15_black.bin.lz4"\nweight_file_white = "mix9svqrenju_bs15_white.bin.lz4"\n'; assert b in s
open(sys.argv[2],'w',encoding='utf-8').write(s.replace(a,'').replace(b,''))
P
ls -la "$ROOT/src/main/assets/engine" "$ROOT"/src/main/jniLibs/*
