#!/bin/bash
# 시험한 것과 똑같은 llama.cpp 소스를 받아 $1 에 풂 (내용이 바뀌면 멈춤)
set -e
mkdir -p "$1" && cd "$1"
pip download -q --no-deps --no-binary :all: llama-cpp-python==0.3.38
echo "0570c9736b5e2a239b651da18687238eeba7fc2369dcdfd8cbb009dc1321e23f  llama_cpp_python-0.3.38.tar.gz" | sha256sum -c
tar xzf llama_cpp_python-0.3.38.tar.gz --strip-components=3 --wildcards '*/vendor/llama.cpp/*'
ls CMakeLists.txt
# 폰의 코어가 바쁠 때 기다리는 스레드가 자리를 양보하게 함.
# 원래는 빈손으로 계속 돌아서, 코어보다 스레드가 많아지면 천 배 넘게 느려짐 (A24에서 "AI 깨우는 중"에 멈춰 있던 이유)
python3 - <<'P'
p = 'ggml/src/ggml-cpu/ggml-cpu.c'; s = open(p).read()
a = '''    while (atomic_load_explicit(&tp->n_barrier_passed, memory_order_relaxed) == n_passed) {
        ggml_thread_cpu_relax();
    }
'''
b = '''    for (int spin = 0; atomic_load_explicit(&tp->n_barrier_passed, memory_order_relaxed) == n_passed; spin++) {
        if (spin < 4000) ggml_thread_cpu_relax(); else sched_yield();
    }
'''
assert s.count(a) == 1; s = s.replace(a, b)
a = 'const uint64_t n_rounds = 1024UL * 128 * threadpool->poll;'; assert s.count(a) == 1
s = s.replace(a, 'const uint64_t n_rounds = 1024UL * (threadpool->poll > 0);'); open(p, 'w').write(s); print('스레드 양보 고침 들어감')
P
