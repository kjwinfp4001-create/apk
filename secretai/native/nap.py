# 폰의 코어가 바쁠 때, 기다리는 스레드가 잠깐 자면서 자리를 양보하게 llama.cpp를 고침.
# 원래는 빈손으로 계속 돌아서, 코어보다 스레드가 많아지면 천 배 넘게 느려짐 (A24에서 "AI 깨우는 중"에 멈춰 있던 이유)
p = 'ggml/src/ggml-cpu/ggml-cpu.c'; s = open(p).read()
def fix(a, b):
    global s
    assert s.count(a) == 1, a; s = s.replace(a, b)
fix('void ggml_barrier(struct ggml_threadpool * tp) {', '''#include <limits.h>
#include <linux/futex.h>
#include <sys/syscall.h>
#include <unistd.h>
static atomic_int nap;   // 잠든 스레드 수
void ggml_barrier(struct ggml_threadpool * tp) {''')
fix('''        atomic_fetch_add_explicit(&tp->n_barrier_passed, 1, memory_order_seq_cst);
        return;
''', '''        atomic_fetch_add_explicit(&tp->n_barrier_passed, 1, memory_order_seq_cst);
        if (atomic_load(&nap) > 0) syscall(SYS_futex, &tp->n_barrier_passed, FUTEX_WAKE_PRIVATE, INT_MAX, NULL, NULL, 0);
        return;
''')
fix('''    while (atomic_load_explicit(&tp->n_barrier_passed, memory_order_relaxed) == n_passed) {
        ggml_thread_cpu_relax();
    }
''', '''    for (int spin = 0; spin < 4000 && atomic_load_explicit(&tp->n_barrier_passed, memory_order_relaxed) == n_passed; spin++) ggml_thread_cpu_relax();
    if (atomic_load_explicit(&tp->n_barrier_passed, memory_order_relaxed) == n_passed) {
        atomic_fetch_add(&nap, 1);
        while (atomic_load(&tp->n_barrier_passed) == n_passed) syscall(SYS_futex, &tp->n_barrier_passed, FUTEX_WAIT_PRIVATE, n_passed, NULL, NULL, 0);
        atomic_fetch_sub(&nap, 1);
    }
''')
fix('const uint64_t n_rounds = 1024UL * 128 * threadpool->poll;', 'const uint64_t n_rounds = 1024UL * (threadpool->poll > 0);')
open(p, 'w').write(s); print('스레드 양보 고침 들어감')
