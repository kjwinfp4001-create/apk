#!/usr/bin/env bash
# 체스(Stockfish 11) · 바둑(KataGo 1.15.3) 엔진을 안드로이드용으로 빌드 → jniLibs
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"; W="${WORK:-/tmp/engines}"; mkdir -p "$W"
NDK="${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK_HOME:?NDK 없음}}"; API=30
BIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
[ -d "$W/sf" ] || git clone --depth 1 -b sf_11 https://github.com/official-stockfish/Stockfish "$W/sf"
[ -d "$W/kata" ] || git clone --depth 1 -b v1.15.3 https://github.com/lightvector/KataGo "$W/kata"
for ABI in arm64-v8a x86_64; do
  OUT="$ROOT/src/main/jniLibs/$ABI"; mkdir -p "$OUT"
  if [ $ABI = arm64-v8a ]; then T=aarch64-linux-android; D="-DUSE_PTHREADS"; else T=x86_64-linux-android; D="-DUSE_POPCNT -msse4.2 -mpopcnt"; fi
  # 체스
  ( cd "$W/sf/src" && "$BIN/$T$API-clang++" -O3 -std=c++11 -DNDEBUG -DIS_64BIT $D -fno-exceptions -fno-rtti -w \
      -static-libstdc++ -Wl,-z,max-page-size=16384 $(ls *.cpp syzygy/*.cpp) -o "$OUT/libstockfish.so" )
  # 바둑
  cmake -S "$W/kata/cpp" -B "$W/kb-$ABI" -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
      -DANDROID_ABI=$ABI -DANDROID_PLATFORM=android-$API -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release \
      -DUSE_BACKEND=EIGEN -DNO_GIT_REVISION=1 -DEigen3_DIR="$ROOT/native/eigen" \
      -DCMAKE_EXE_LINKER_FLAGS="-Wl,-z,max-page-size=16384" -DCMAKE_CXX_FLAGS="-w -DLITTLE_ENDIAN=1234 -DBIG_ENDIAN=4321 -DBYTE_ORDER=1234"
  cmake --build "$W/kb-$ABI" -j"$(nproc)" -- -k
  cp "$W/kb-$ABI/katago" "$OUT/libkatago.so"
  "$BIN/llvm-strip" "$OUT"/*.so; ls -la "$OUT"
done
mkdir -p "$ROOT/src/main/assets/engine"
cp "$W/kata/cpp/tests/models/g170-b6c96-s175395328-d26788732.bin.gz" "$ROOT/src/main/assets/engine/go6.bin"
