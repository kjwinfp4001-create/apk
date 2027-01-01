#!/bin/bash
# 시험한 것과 똑같은 llama.cpp 소스를 받아 $1 에 풂 (내용이 바뀌면 멈춤)
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
mkdir -p "$1" && cd "$1"
pip download -q --no-deps --no-binary :all: llama-cpp-python==0.3.38
echo "0570c9736b5e2a239b651da18687238eeba7fc2369dcdfd8cbb009dc1321e23f  llama_cpp_python-0.3.38.tar.gz" | sha256sum -c
tar xzf llama_cpp_python-0.3.38.tar.gz --strip-components=3 --wildcards '*/vendor/llama.cpp/*'
ls CMakeLists.txt
python3 "$HERE/nap.py"
