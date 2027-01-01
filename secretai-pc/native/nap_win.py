# 윈도우판: 기다리는 스레드가 계속 헛돌지 않고 잠깐 자게 llama.cpp를 고침 (폰 앱 nap.py와 같은 이유)
p = 'ggml/src/ggml-cpu/ggml-cpu.c'; s = open(p, encoding='utf-8').read()
def fix(a, b):
    global s
    assert s.count(a) == 1, a; s = s.replace(a, b)
fix('void ggml_barrier(struct ggml_threadpool * tp) {', '''#pragma comment(lib, "Synchronization.lib")
#include <synchapi.h>
static atomic_int nap;   // sleeping threads
void ggml_barrier(struct ggml_threadpool * tp) {''')
fix('''        atomic_fetch_add_explicit(&tp->n_barrier_passed, 1, memory_order_seq_cst);
        return;
''', '''        atomic_fetch_add_explicit(&tp->n_barrier_passed, 1, memory_order_seq_cst);
        if (atomic_load(&nap) > 0) WakeByAddressAll((PVOID) &tp->n_barrier_passed);
        return;
''')
fix('''    while (atomic_load_explicit(&tp->n_barrier_passed, memory_order_relaxed) == n_passed) {
        ggml_thread_cpu_relax();
    }
''', '''    for (int spin = 0; spin < 4000 && atomic_load_explicit(&tp->n_barrier_passed, memory_order_relaxed) == n_passed; spin++) ggml_thread_cpu_relax();
    if (atomic_load_explicit(&tp->n_barrier_passed, memory_order_relaxed) == n_passed) {
        atomic_fetch_add(&nap, 1);
        while (atomic_load(&tp->n_barrier_passed) == n_passed) WaitOnAddress((volatile VOID *) &tp->n_barrier_passed, &n_passed, sizeof(n_passed), INFINITE);
        atomic_fetch_add(&nap, -1);
    }
''')
fix('const uint64_t n_rounds = 1024UL * 128 * threadpool->poll;', 'const uint64_t n_rounds = 1024UL * (threadpool->poll > 0);')
open(p, 'w', encoding='utf-8', newline='\n').write(s); print('nap ok')
