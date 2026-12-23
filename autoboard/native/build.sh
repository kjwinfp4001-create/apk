#!/usr/bin/env bash
# 최강용: Stockfish 19(신경망 포함) + KataGo 10블록 모델
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"; W="${WORK:-/tmp/strong}"; mkdir -p "$W"
NDK="${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK_HOME:?NDK 없음}}"
export PATH="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin:$PATH" LDFLAGS="-Wl,-z,max-page-size=16384"
[ -d "$W/sf" ] || git clone --depth 1 -b sf_19 https://github.com/official-stockfish/Stockfish "$W/sf"
for P in arm64-v8a:armv8 x86_64:x86-64-sse41-popcnt; do
  OUT="$ROOT/src/main/jniLibs/${P%%:*}"; mkdir -p "$OUT"
  make -C "$W/sf/src" objclean; make -C "$W/sf/src" -j"$(nproc)" build COMP=ndk ARCH="${P##*:}"
  cp "$W/sf/src/stockfish" "$OUT/libstockfish19.so"; llvm-strip "$OUT/libstockfish19.so"; ls -la "$OUT"
done
mkdir -p "$ROOT/src/main/assets/engine"
[ -d "$W/kata" ] || git clone --depth 1 -b v1.15.3 https://github.com/lightvector/KataGo "$W/kata"
cp "$W/kata/cpp/tests/models/g170e-b10c128-s1141046784-d204142634.bin.gz" "$ROOT/src/main/assets/engine/go10.bin"
