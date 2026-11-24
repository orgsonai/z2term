// z2bench — 新エンジン構想 段階 0 の測定プログラム (aarch64 / Linux)
//
// 目的: 「syscall をどこで処理するか」の方式ごとの所要時間を、同じプログラムで比べる。
//   - そのまま実行         : 何も挟まない。z2root 下では z2root が捕まえる番号だけ ptrace を通る
//   - フィルタ通過         : seccomp フィルタを 1 本足したが、対象外の番号 (=新エンジンの「直接通過」)
//   - SIGSYS で処理        : seccomp RET_TRAP で自分のプロセスの中のハンドラが答える (=新エンジンの本命)
//   - SIGSYS で転送        : ハンドラが本物の syscall を代わりに呼ぶ (=パス変換などの形)
//
// 同じバイナリを z2root のタブと、root 端末の実 chroot のタブ (=ネイティブ) で動かして比べる。
//
// フィルタは一度入れると外せないので、各測定は fork した子プロセスで行い、結果をパイプで返す。
// 依存は libc だけ (pthread を含む)。

#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <linux/audit.h>
#include <linux/filter.h>
#include <linux/futex.h>
#include <linux/seccomp.h>
#include <pthread.h>
#include <signal.h>
#include <stdatomic.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/prctl.h>
#include <sys/syscall.h>
#include <sys/wait.h>
#include <time.h>
#include <ucontext.h>
#include <unistd.h>

#if !defined(__aarch64__)
#error "z2bench は aarch64 専用"
#endif

// ---- 時刻 ----------------------------------------------------------------------

static inline uint64_t now_ns(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);  // vDSO なので syscall にならない
    return (uint64_t)ts.tv_sec * 1000000000ull + (uint64_t)ts.tv_nsec;
}

// ---- ハンドラ専用の syscall 入口 ------------------------------------------------
// ハンドラが本物の syscall を呼ぶと、自分のフィルタに再び捕まってしまう。
// そこで「この命令の場所から出た syscall だけは通す」をフィルタに書く
// (seccomp_data.instruction_pointer で判定)。新エンジンでも同じ形を使う予定。
long z2_raw_svc(long nr, long a0, long a1, long a2, long a3, long a4, long a5);
extern char z2_raw_svc_end[];
__asm__(
    ".text\n"
    ".globl z2_raw_svc\n"
    ".type z2_raw_svc, %function\n"
    "z2_raw_svc:\n"
    "  mov x8, x0\n"
    "  mov x0, x1\n"
    "  mov x1, x2\n"
    "  mov x2, x3\n"
    "  mov x3, x4\n"
    "  mov x4, x5\n"
    "  mov x5, x6\n"
    "  svc #0\n"
    ".globl z2_raw_svc_end\n"
    "z2_raw_svc_end:\n"
    "  ret\n"
    ".size z2_raw_svc, . - z2_raw_svc\n");

// ---- seccomp フィルタ ------------------------------------------------------------

#define Z2_TRAP_TAG 0x5a32u  // SECCOMP_RET_DATA に入れる印。アプリ自身の SIGSYS と見分ける

// trap_nr を RET_TRAP、ほかは ALLOW。z2_raw_svc からの syscall は常に ALLOW。
// trap_nr < 0 のときは何も捕まえない (=フィルタの評価コストだけを測る)。
static int install_filter(int trap_nr) {
    uintptr_t start = (uintptr_t)(void *)z2_raw_svc;
    uintptr_t end = (uintptr_t)(void *)z2_raw_svc_end + 4;  // svc の次 (ret) まで含める
    if ((start >> 32) != (end >> 32)) {
        fprintf(stderr, "z2bench: 入口が 4GB 境界をまたいでいる (想定外)\n");
        return -1;
    }
    uint32_t hi = (uint32_t)(start >> 32), lo_s = (uint32_t)start, lo_e = (uint32_t)end;
    uint32_t nr = trap_nr < 0 ? 0xffffu : (uint32_t)trap_nr;
    const uint32_t ip_lo = offsetof(struct seccomp_data, instruction_pointer);
    const uint32_t ip_hi = ip_lo + 4;  // aarch64 はリトルエンディアン

    // ⚠ 番号を先に判定する。カーネルは「この番号なら引数によらず ALLOW」と分かるフィルタを
    // 素通りさせるキャッシュを持つ (5.11 以降)。先に instruction_pointer を読むと、どの番号でも
    // 引数に依存したことになりキャッシュが効かず、全 syscall で全フィルタが評価される
    // (2026-11-24 の実測で、対象外の syscall に +0.18µs 乗っていた)。
    struct sock_filter prog[] = {
        /* 0 */ BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, arch)),
        /* 1 */ BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, AUDIT_ARCH_AARCH64, 0, 2),  // → 4 ALLOW
        /* 2 */ BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr)),
        /* 3 */ BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, nr, 1, 0),                  // 一致 → 5 / 不一致 → 4
        /* 4 */ BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW),
        /* 5 */ BPF_STMT(BPF_LD | BPF_W | BPF_ABS, ip_hi),
        /* 6 */ BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, hi, 0, 4),                  // → 11 TRAP
        /* 7 */ BPF_STMT(BPF_LD | BPF_W | BPF_ABS, ip_lo),
        /* 8 */ BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, lo_s, 0, 2),                // → 11 TRAP
        /* 9 */ BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, lo_e, 1, 0),                // 範囲外 → 11 / 範囲内 → 10
        /*10 */ BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW),
        /*11 */ BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_TRAP | (Z2_TRAP_TAG & SECCOMP_RET_DATA)),
    };
    struct sock_fprog fprog = { .len = sizeof(prog) / sizeof(prog[0]), .filter = prog };
    if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) != 0) { perror("z2bench: NO_NEW_PRIVS"); return -1; }
    if (prctl(PR_SET_SECCOMP, SECCOMP_MODE_FILTER, &fprog, 0, 0) != 0) { perror("z2bench: SECCOMP"); return -1; }
    return 0;
}

// ---- SIGSYS ハンドラ -------------------------------------------------------------

enum handler_mode { H_EMULATE, H_FORWARD };
static volatile enum handler_mode g_hmode;
static volatile long g_foreign_sigsys;  // 自分の印が付いていない SIGSYS (Android 側のフィルタ等)

static const char kFakeCwd[] = "/root";

static void on_sigsys(int sig, siginfo_t *si, void *uc_) {
    (void)sig;
    ucontext_t *uc = (ucontext_t *)uc_;
    unsigned long long *r = uc->uc_mcontext.regs;
    if (si->si_code != SYS_SECCOMP || (unsigned)si->si_errno != Z2_TRAP_TAG) {
        g_foreign_sigsys++;
        r[0] = (unsigned long long)-ENOSYS;
        return;
    }
    long ret;
    if (g_hmode == H_FORWARD) {
        ret = z2_raw_svc(si->si_syscall, (long)r[0], (long)r[1], (long)r[2], (long)r[3], (long)r[4], (long)r[5]);
    } else {
        switch (si->si_syscall) {
        case SYS_getppid:
            ret = 4242;
            break;
        case SYS_getcwd: {
            char *buf = (char *)r[0];
            size_t len = (size_t)r[1];
            if (len < sizeof(kFakeCwd)) { ret = -ERANGE; break; }
            memcpy(buf, kFakeCwd, sizeof(kFakeCwd));
            ret = (long)sizeof(kFakeCwd);
            break;
        }
        default:
            ret = -ENOSYS;
        }
    }
    r[0] = (unsigned long long)ret;  // カーネルは syscall を実行せず、x0 を戻り値として返る
}

static int install_handler(enum handler_mode m) {
    g_hmode = m;
    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_sigaction = on_sigsys;
    sa.sa_flags = SA_SIGINFO;
    sigemptyset(&sa.sa_mask);
    if (sigaction(SIGSYS, &sa, NULL) != 0) { perror("z2bench: sigaction"); return -1; }
    return 0;
}

// ---- 測定する処理 -----------------------------------------------------------------

static const char *g_true_path;

static int op_getppid(long n) {
    for (long i = 0; i < n; i++) syscall(SYS_getppid);
    return 0;
}

static int op_getcwd(long n) {
    char buf[512];
    for (long i = 0; i < n; i++)
        if (syscall(SYS_getcwd, buf, sizeof(buf)) < 0) return -1;
    return 0;
}

static int op_open_close(long n) {
    for (long i = 0; i < n; i++) {
        int fd = (int)syscall(SYS_openat, AT_FDCWD, "/etc/passwd", O_RDONLY | O_CLOEXEC);
        if (fd < 0) return -1;
        syscall(SYS_close, fd);
    }
    return 0;
}

static int op_fork_wait(long n) {
    for (long i = 0; i < n; i++) {
        pid_t p = fork();
        if (p < 0) return -1;
        if (p == 0) _exit(0);
        int st;
        if (waitpid(p, &st, 0) < 0) return -1;
    }
    return 0;
}

static int op_fork_exec(long n) {
    for (long i = 0; i < n; i++) {
        pid_t p = fork();
        if (p < 0) return -1;
        if (p == 0) {
            char *argv[] = { (char *)g_true_path, NULL };
            char *envp[] = { NULL };
            execve(g_true_path, argv, envp);
            _exit(127);
        }
        int st;
        if (waitpid(p, &st, 0) < 0) return -1;
        if (!WIFEXITED(st) || WEXITSTATUS(st) != 0) return -1;
    }
    return 0;
}

static void *thread_noop(void *a) { return a; }

static int op_thread(long n) {
    for (long i = 0; i < n; i++) {
        pthread_t t;
        if (pthread_create(&t, NULL, thread_noop, NULL) != 0) return -1;
        pthread_join(t, NULL);
    }
    return 0;
}

// futex の往復: 2 つのスレッドが交互に相手を起こす。1 往復 = 待機 2 回 + 起床 2 回。
static _Atomic int g_turn;
static long g_rounds;

static void futex_wait(_Atomic int *a, int v) { syscall(SYS_futex, a, FUTEX_WAIT_PRIVATE, v, NULL, NULL, 0); }
static void futex_wake(_Atomic int *a) { syscall(SYS_futex, a, FUTEX_WAKE_PRIVATE, 1, NULL, NULL, 0); }

static void *pong(void *a) {
    for (long i = 0; i < g_rounds; i++) {
        while (atomic_load(&g_turn) == 0) futex_wait(&g_turn, 0);
        atomic_store(&g_turn, 0);
        futex_wake(&g_turn);
    }
    return a;
}

static int op_futex(long n) {
    g_rounds = n;
    atomic_store(&g_turn, 0);
    pthread_t t;
    if (pthread_create(&t, NULL, pong, NULL) != 0) return -1;
    for (long i = 0; i < n; i++) {
        while (atomic_load(&g_turn) == 1) futex_wait(&g_turn, 1);
        atomic_store(&g_turn, 1);
        futex_wake(&g_turn);
    }
    while (atomic_load(&g_turn) == 1) futex_wait(&g_turn, 1);
    pthread_join(t, NULL);
    return 0;
}

// ---- 測定の一覧 --------------------------------------------------------------------

enum setup { S_NONE, S_FILTER_ONLY, S_EMULATE, S_FORWARD };

struct test {
    const char *name;
    const char *desc;
    int (*op)(long);
    enum setup setup;
    int trap_nr;
    long default_n;  // 0 = -n に従う
    int is_syscall;  // 1 = -n で回数を変える対象
};

static const struct test kTests[] = {
    { "getppid",          "getppid をそのまま (z2root も捕まえない=ネイティブ)",         op_getppid,    S_NONE,        -1,          0,     1 },
    { "getppid.filter",   "getppid + 対象外のフィルタ 1 本 (=直接通過のコスト)",          op_getppid,    S_FILTER_ONLY, -1,          0,     1 },
    { "getppid.sigsys",   "getppid を SIGSYS で処理 (中で答えを作る)",                    op_getppid,    S_EMULATE,     SYS_getppid, 0,     1 },
    { "getppid.forward",  "getppid を SIGSYS で受けて本物を代わりに呼ぶ (ptrace が混ざらない転送)", op_getppid, S_FORWARD, SYS_getppid, 0, 1 },
    { "getcwd",           "getcwd をそのまま (z2root では ptrace を通る)",                op_getcwd,     S_NONE,        -1,          0,     1 },
    { "getcwd.sigsys",    "getcwd を SIGSYS で処理 (中で答えを作る)",                     op_getcwd,     S_EMULATE,     SYS_getcwd,  0,     1 },
    { "open_close",       "openat+close をそのまま (z2root では openat が ptrace)",      op_open_close, S_NONE,        -1,          0,     1 },
    { "open_close.sigsys","openat を SIGSYS で受けて本物を代わりに呼ぶ (転送)",           op_open_close, S_FORWARD,     SYS_openat,  0,     1 },
    { "fork_wait",        "fork して子がすぐ終わるのを待つ",                              op_fork_wait,  S_NONE,        -1,          300,   0 },
    { "fork_exec",        "fork + execve(true) + 待つ",                                   op_fork_exec,  S_NONE,        -1,          200,   0 },
    { "thread",           "スレッドを作って join",                                        op_thread,     S_NONE,        -1,          2000,  0 },
    { "futex",            "2 スレッドの futex 往復 (1 回 = 待機 2 + 起床 2)",             op_futex,      S_NONE,        -1,          20000, 0 },
};
#define NTESTS (sizeof(kTests) / sizeof(kTests[0]))

// ---- 子プロセスで測る ----------------------------------------------------------------

struct result {
    int ok;
    long foreign_sigsys;
    double ns_per_op[64];
};

static int cmp_double(const void *a, const void *b) {
    double x = *(const double *)a, y = *(const double *)b;
    return (x > y) - (x < y);
}

static void child_run(const struct test *t, long n, int reps, int wfd) {
    struct result res;
    memset(&res, 0, sizeof(res));
    int ok = 1;
    if (t->setup == S_EMULATE) ok = install_handler(H_EMULATE) == 0 && install_filter(t->trap_nr) == 0;
    else if (t->setup == S_FORWARD) ok = install_handler(H_FORWARD) == 0 && install_filter(t->trap_nr) == 0;
    else if (t->setup == S_FILTER_ONLY) ok = install_filter(-1) == 0;
    if (ok) {
        // ならし 1 回 (ページの読み込み・キャッシュを温める)。回数は 1/10。
        long warm = n / 10 > 0 ? n / 10 : 1;
        if (t->op(warm) != 0) ok = 0;
    }
    for (int r = 0; ok && r < reps; r++) {
        uint64_t a = now_ns();
        if (t->op(n) != 0) { ok = 0; break; }
        uint64_t b = now_ns();
        res.ns_per_op[r] = (double)(b - a) / (double)n;
    }
    res.ok = ok;
    res.foreign_sigsys = g_foreign_sigsys;
    ssize_t w = write(wfd, &res, sizeof(res));
    _exit(w == (ssize_t)sizeof(res) ? 0 : 1);
}

static int run_test(const struct test *t, long n_syscall, int reps) {
    long n = t->is_syscall ? n_syscall : t->default_n;
    int fds[2];
    if (pipe(fds) != 0) { perror("z2bench: pipe"); return -1; }
    fflush(stdout);
    pid_t p = fork();
    if (p < 0) { perror("z2bench: fork"); return -1; }
    if (p == 0) { close(fds[0]); child_run(t, n, reps, fds[1]); }
    close(fds[1]);
    struct result res;
    size_t got = 0;
    while (got < sizeof(res)) {
        ssize_t k = read(fds[0], (char *)&res + got, sizeof(res) - got);
        if (k < 0 && errno == EINTR) continue;
        if (k <= 0) break;
        got += (size_t)k;
    }
    close(fds[0]);
    int st;
    waitpid(p, &st, 0);
    if (got != sizeof(res) || !res.ok) {
        printf("%-18s\t%ld\t失敗\t-\t-\t(%s)\n", t->name, n,
               WIFSIGNALED(st) ? strsignal(WTERMSIG(st)) : "処理が失敗");
        return -1;
    }
    double v[64];
    memcpy(v, res.ns_per_op, sizeof(double) * (size_t)reps);
    qsort(v, (size_t)reps, sizeof(double), cmp_double);
    printf("%-18s\t%ld\t%.1f\t%.1f\t%.1f", t->name, n, v[reps / 2], v[0], v[reps - 1]);
    if (res.foreign_sigsys) printf("\t(よその SIGSYS %ld 回)", res.foreign_sigsys);
    printf("\n");
    return 0;
}

static void usage(void) {
    printf("使い方: z2bench [-n 回数] [-r 繰り返し] [測定名...]\n"
           "  -n  syscall 系の測定の回数 (既定 100000)。fork などは固定の回数\n"
           "  -r  繰り返しの回数 (既定 7、最大 64)。中央値・最小・最大を出す\n"
           "  list  測定の一覧\n"
           "出力: 測定名 / 回数 / 中央値 / 最小 / 最大 (単位はすべて 1 回あたりのナノ秒)\n");
}

int main(int argc, char **argv) {
    long n = 100000;
    int reps = 7;
    int first = 1;
    while (first < argc && argv[first][0] == '-') {
        if (!strcmp(argv[first], "-n") && first + 1 < argc) { n = atol(argv[first + 1]); first += 2; }
        else if (!strcmp(argv[first], "-r") && first + 1 < argc) { reps = atoi(argv[first + 1]); first += 2; }
        else { usage(); return 2; }
    }
    if (n <= 0 || reps <= 0 || reps > 64) { usage(); return 2; }
    if (first < argc && !strcmp(argv[first], "list")) {
        for (size_t i = 0; i < NTESTS; i++) printf("%-18s %s\n", kTests[i].name, kTests[i].desc);
        return 0;
    }
    g_true_path = access("/usr/bin/true", X_OK) == 0 ? "/usr/bin/true" : "/bin/true";

    printf("# 測定名\t回数\t中央値ns\t最小ns\t最大ns\n");
    int fails = 0;
    for (size_t i = 0; i < NTESTS; i++) {
        if (first < argc) {
            int want = 0;
            for (int k = first; k < argc; k++) if (!strcmp(argv[k], kTests[i].name)) want = 1;
            if (!want) continue;
        }
        if (run_test(&kTests[i], n, reps) != 0) fails++;
    }
    return fails ? 1 : 0;
}
