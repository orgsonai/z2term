// z2probe — 新エンジン構想 段階 0 の「落とし穴」の確認 (aarch64 / Linux)
//
// SIGSYS をプロセスの中で処理する方式が、どこで壊れるかを 1 つずつ確かめる。
// 各確認は fork した子で行う (フィルタは外せないため)。期待どおりなら「想定どおり」と出す。
// 「想定どおり」でも、それが新エンジンで対策の要る落とし穴であることに変わりはない。

#define _GNU_SOURCE
#define Z2TRAP_DEFINE_SVC
#include "z2trap.h"

#include <errno.h>
#include <pthread.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/syscall.h>
#include <sys/wait.h>
#include <ucontext.h>
#include <unistd.h>

#define TAG_A 0x5a31u
#define TAG_B 0x5a32u
#define FAKE_PPID 4242

static volatile unsigned g_last_tag;
static volatile long g_ours;

static void on_sigsys(int sig, siginfo_t *si, void *uc_) {
    (void)sig;
    ucontext_t *uc = (ucontext_t *)uc_;
    g_last_tag = (unsigned)si->si_errno;
    if (si->si_code == SYS_SECCOMP) g_ours++;
    uc->uc_mcontext.regs[0] = FAKE_PPID;  // getppid の答えを作る
}

static volatile long g_app_handler_calls;
static void app_sigsys(int sig, siginfo_t *si, void *uc_) {
    (void)sig; (void)si; (void)uc_;
    g_app_handler_calls++;  // アプリが自分で入れた SIGSYS ハンドラ (戻り値は作らない)
}

static int set_handler(void (*fn)(int, siginfo_t *, void *)) {
    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_sigaction = fn;
    sa.sa_flags = SA_SIGINFO;
    sigemptyset(&sa.sa_mask);
    return sigaction(SIGSYS, &sa, NULL);
}

static int trap_getppid(unsigned tag) {
    int nr = SYS_getppid;
    if (set_handler(on_sigsys) != 0) return -1;
    return z2trap_install_filter(&nr, 1, tag);
}

// 守りあり: マスクを変える syscall も捕まえて SIGSYS を外す (z2trap_guard)。SA_NODEFER で入れる。
static void on_sigsys_guard(int sig, siginfo_t *si, void *uc_) {
    (void)sig;
    ucontext_t *uc = (ucontext_t *)uc_;
    unsigned long long *r = uc->uc_mcontext.regs;
    g_last_tag = (unsigned)si->si_errno;
    if (si->si_code != SYS_SECCOMP || si->si_errno == 0) {  // Android 由来など: z2root と同じく ENOSYS
        r[0] = (unsigned long long)-ENOSYS;
        return;
    }
    g_ours++;
    long ret;
    if (z2trap_guard(si->si_syscall, uc, &ret)) { r[0] = (unsigned long long)ret; return; }
    r[0] = FAKE_PPID;
}

static int trap_getppid_guard(unsigned tag) {
    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_sigaction = on_sigsys_guard;
    sa.sa_flags = SA_SIGINFO | SA_NODEFER;
    sigemptyset(&sa.sa_mask);
    if (sigaction(SIGSYS, &sa, NULL) != 0) return -1;
    int base = SYS_getppid, nrs[Z2TRAP_MAX_NRS];
    int n = z2trap_with_guard(&base, 1, nrs);
    if (n < 0) return -1;
    z2trap_unblock_sigsys();
    if (z2trap_install_filter(nrs, n, tag) != 0) return -1;
    return z2trap_install_mask_guard(tag);
}

// ---- 各確認 (子プロセスの中で動く。終了コード 0 = 想定どおり) -------------------------

// 1. 基本: 処理役が getppid の答えを作れる
static int t_basic(void) {
    if (trap_getppid(TAG_A) != 0) return 10;
    long r = syscall(SYS_getppid);
    printf("    getppid = %ld (作った答え %d)、印 0x%x\n", r, FAKE_PPID, g_last_tag);
    return (r == FAKE_PPID && g_last_tag == TAG_A) ? 0 : 1;
}

// 2. 守りなしのスレッド: glibc は新しいスレッドの始まりで全シグナルをブロックしたまま
//    set_robust_list を呼び、Android のフィルタが SIGSYS を出す。カーネルはブロック中の
//    seccomp の SIGSYS で処理を既定に戻すので、次の捕捉でプロセスごと落ちるはず。
static void *thr(void *a) { (void)a; return (void *)syscall(SYS_getppid); }
static int expect_sigsys_death(int (*inner)(void), const char *what) {
    pid_t p = fork();
    if (p == 0) _exit(inner());
    int st;
    waitpid(p, &st, 0);
    if (WIFSIGNALED(st)) {
        printf("    %s → シグナル %d (%s) で終了\n", what, WTERMSIG(st), strsignal(WTERMSIG(st)));
        return WTERMSIG(st) == SIGSYS ? 0 : 1;
    }
    if (WEXITSTATUS(st) == 1) {
        // 落ちずに「違う答え」が返る場合もある (処理役が外れた瞬間の取り合い)。どちらも処理役が効いていない
        printf("    %s → 落ちなかったが作った答えが返らなかった (処理役が効いていない)\n", what);
        return 0;
    }
    printf("    %s → 終了コード %d (想定外)\n", what, WEXITSTATUS(st));
    return 1;
}
static int inner_thread(void) {
    if (trap_getppid(TAG_A) != 0) return 10;
    pthread_t t;
    void *ret;
    if (pthread_create(&t, NULL, thr, NULL) != 0) return 11;
    pthread_join(t, &ret);
    return (long)ret == FAKE_PPID ? 0 : 1;
}
static int t_thread(void) { return expect_sigsys_death(inner_thread, "スレッドで捕捉"); }

// 3. 守りなしの fork: 子の始まりも同じ理由で処理役が外れ、子が落ちるはず
static int inner_fork(void) {
    if (trap_getppid(TAG_A) != 0) return 10;
    pid_t p = fork();
    if (p == 0) _exit(syscall(SYS_getppid) == FAKE_PPID ? 0 : 1);
    int st;
    waitpid(p, &st, 0);
    if (WIFSIGNALED(st)) {  // 子の落ち方をそのまま外へ伝える (自分の処理役は外してから)
        signal(WTERMSIG(st), SIG_DFL);
        raise(WTERMSIG(st));
    }
    return WIFEXITED(st) && WEXITSTATUS(st) == 0 ? 0 : 1;
}
static int t_fork(void) { return expect_sigsys_death(inner_fork, "fork の子で捕捉"); }

// 2b / 3b. 守りありで同じことをする (glibc がスレッド・fork の始まりにシグナルを全部ブロックしても落ちない)
static int t_thread_guard(void) {
    if (trap_getppid_guard(TAG_A) != 0) return 10;
    pthread_t t;
    void *ret;
    if (pthread_create(&t, NULL, thr, NULL) != 0) return 11;
    pthread_join(t, &ret);
    printf("    スレッドの getppid = %ld\n", (long)ret);
    return (long)ret == FAKE_PPID ? 0 : 1;
}
static int t_fork_guard(void) {
    if (trap_getppid_guard(TAG_A) != 0) return 10;
    pid_t p = fork();
    if (p == 0) _exit(syscall(SYS_getppid) == FAKE_PPID ? 0 : 1);
    int st;
    waitpid(p, &st, 0);
    if (WIFSIGNALED(st)) printf("    子はシグナル %d (%s) で終了\n", WTERMSIG(st), strsignal(WTERMSIG(st)));
    else printf("    子の結果: %s\n", WEXITSTATUS(st) == 0 ? "作った答えが返った" : "違う");
    return WIFEXITED(st) && WEXITSTATUS(st) == 0 ? 0 : 1;
}

// 3c. 守りあり: マスクの変更が処理役から戻った後も残る (uc_sigmask を書き換える方式の確認)
static int t_mask_guard(void) {
    if (trap_getppid_guard(TAG_A) != 0) return 10;
    sigset_t want, got;
    sigemptyset(&want);
    sigaddset(&want, SIGUSR1);
    sigaddset(&want, SIGSYS);  // SIGSYS も頼むが、守りが外すはず
    if (sigprocmask(SIG_BLOCK, &want, NULL) != 0) return 11;
    if (sigprocmask(SIG_BLOCK, NULL, &got) != 0) return 12;
    int usr1 = sigismember(&got, SIGUSR1), sys = sigismember(&got, SIGSYS);
    // 実際にブロックされているかを /proc でも見る (SigBlk の SIGUSR1 = bit 9)
    FILE *f = fopen("/proc/self/status", "r");
    char line[256];
    unsigned long long blk = 0;
    while (f && fgets(line, sizeof(line), f))
        if (!strncmp(line, "SigBlk:", 7)) blk = strtoull(line + 7, NULL, 16);
    if (f) fclose(f);
    printf("    SIGUSR1 ブロック: %s / SIGSYS ブロック: %s / /proc の SigBlk=%016llx\n",
           usr1 ? "はい" : "いいえ", sys ? "はい" : "いいえ", blk);
    return (usr1 && !sys && (blk & (1ull << (SIGUSR1 - 1))) && !(blk & (1ull << (SIGSYS - 1)))) ? 0 : 1;
}

// 4. exec: フィルタは残るが処理役は消える → 捕まえた syscall で SIGSYS により落ちるはず
static int t_exec(void) {
    if (trap_getppid(TAG_A) != 0) return 10;
    pid_t p = fork();
    if (p == 0) {
        // bash は起動時に getppid を呼んで $PPID を作る
        char *argv[] = { "bash", "-c", "echo \"    exec 先の PPID=$PPID\"", NULL };
        execv("/usr/bin/bash", argv);
        _exit(127);
    }
    int st;
    waitpid(p, &st, 0);
    if (WIFSIGNALED(st)) {
        printf("    exec 先はシグナル %d (%s) で終了\n", WTERMSIG(st), strsignal(WTERMSIG(st)));
        return WTERMSIG(st) == SIGSYS ? 0 : 1;
    }
    printf("    exec 先は終了コード %d で正常終了 (想定外)\n", WEXITSTATUS(st));
    return 1;
}

// 5. SIGSYS のブロック: アプリがブロックすると、カーネルが既定の動作に戻して落とすはず
static int t_blocked(void) {
    if (trap_getppid(TAG_A) != 0) return 10;
    pid_t p = fork();
    if (p == 0) {
        sigset_t s;
        sigemptyset(&s);
        sigaddset(&s, SIGSYS);
        sigprocmask(SIG_BLOCK, &s, NULL);
        syscall(SYS_getppid);
        _exit(0);
    }
    int st;
    waitpid(p, &st, 0);
    if (WIFSIGNALED(st)) {
        printf("    ブロック中に捕まえた → シグナル %d (%s) で終了\n", WTERMSIG(st), strsignal(WTERMSIG(st)));
        return WTERMSIG(st) == SIGSYS ? 0 : 1;
    }
    printf("    落ちずに続いた (想定外)\n");
    return 1;
}

// 6. SIGSYS を無視に: これもカーネルが既定に戻して落とすはず
static int t_ignored(void) {
    if (trap_getppid(TAG_A) != 0) return 10;
    pid_t p = fork();
    if (p == 0) {
        signal(SIGSYS, SIG_IGN);
        syscall(SYS_getppid);
        _exit(0);
    }
    int st;
    waitpid(p, &st, 0);
    if (WIFSIGNALED(st)) {
        printf("    無視にして捕まえた → シグナル %d (%s) で終了\n", WTERMSIG(st), strsignal(WTERMSIG(st)));
        return WTERMSIG(st) == SIGSYS ? 0 : 1;
    }
    printf("    落ちずに続いた (想定外)\n");
    return 1;
}

// 7. 処理役の横取り: アプリが自分の SIGSYS ハンドラを入れると、処理役は呼ばれず答えも作られない
static int t_replaced(void) {
    if (trap_getppid(TAG_A) != 0) return 10;
    if (set_handler(app_sigsys) != 0) return 11;
    long before = g_ours;
    long r = syscall(SYS_getppid);
    printf("    getppid = %ld、アプリのハンドラ %ld 回、処理役 %ld 回\n", r, g_app_handler_calls, g_ours - before);
    return (g_app_handler_calls == 1 && g_ours == before && r != FAKE_PPID) ? 0 : 1;
}

// 8. 重ねがけ: 同じ番号を 2 本のフィルタが TRAP にしたとき、どちらの印が届くか
static int t_stacked(void) {
    int nr = SYS_getppid;
    if (set_handler(on_sigsys) != 0) return 10;
    if (z2trap_install_filter(&nr, 1, TAG_A) != 0) return 11;  // 外側 (先に入れた)
    if (z2trap_install_filter(&nr, 1, TAG_B) != 0) return 12;  // 内側 (後に入れた)
    syscall(SYS_getppid);
    const char *who = g_last_tag == TAG_B ? "内側 (後に入れた方)" : g_last_tag == TAG_A ? "外側 (先に入れた方)" : "どちらでもない";
    printf("    届いた印 0x%x = %s\n", g_last_tag, who);
    // 想定: 後に入れたフィルタから評価され、同じ重さなら先に見つかった方 (=内側) が勝つ
    return g_last_tag == TAG_B ? 0 : 1;
}

// 9. 処理役からの本物の syscall が自分のフィルタを素通りできる (z2_raw_svc の場所の判定)
static int t_raw(void) {
    if (trap_getppid(TAG_A) != 0) return 10;
    long viaraw = z2_raw_svc(SYS_getppid, 0, 0, 0, 0, 0, 0);
    long vialibc = syscall(SYS_getppid);
    printf("    入口からの getppid = %ld (本物)、libc からの getppid = %ld (作った答え)\n", viaraw, vialibc);
    return (viaraw != FAKE_PPID && viaraw > 0 && vialibc == FAKE_PPID) ? 0 : 1;
}

struct probe {
    const char *name;
    const char *desc;
    int (*fn)(void);
};

static const struct probe kProbes[] = {
    { "basic",    "処理役が答えを作れる",                                       t_basic },
    { "thread",   "守りなし: スレッド (glibc が全シグナルをブロック中に Android の SIGSYS が出ると処理役が外れる)", t_thread },
    { "fork",     "守りなし: fork の子 (同じ理由で処理役が外れて落ちる)",       t_fork },
    { "thread.guard", "守りあり: スレッドでも落ちない (SIGSYS をブロックさせない)", t_thread_guard },
    { "fork.guard",   "守りあり: fork の子でも落ちない",                             t_fork_guard },
    { "mask.guard",   "守りあり: マスクの変更が残り、SIGSYS だけは止められない",     t_mask_guard },
    { "exec",     "exec すると処理役が消えて落ちる (=自前ローダーが要る)",      t_exec },
    { "blocked",  "SIGSYS をブロックされると落ちる (=sigprocmask の肩代わりが要る)", t_blocked },
    { "ignored",  "SIGSYS を無視にされると落ちる (=sigaction の肩代わりが要る)",    t_ignored },
    { "replaced", "SIGSYS のハンドラを置き換えられると処理役が呼ばれない",      t_replaced },
    { "stacked",  "重ねがけでは内側 (後に入れた) の印が届く",                   t_stacked },
    { "raw",      "処理役の入口からの syscall は自分のフィルタを素通りする",    t_raw },
};

int main(int argc, char **argv) {
    int fails = 0;
    setvbuf(stdout, NULL, _IONBF, 0);
    for (size_t i = 0; i < sizeof(kProbes) / sizeof(kProbes[0]); i++) {
        const struct probe *pr = &kProbes[i];
        if (argc > 1) {
            int want = 0;
            for (int k = 1; k < argc; k++) if (!strcmp(argv[k], pr->name)) want = 1;
            if (!want) continue;
        }
        printf("[%s] %s\n", pr->name, pr->desc);
        pid_t p = fork();
        if (p == 0) _exit(pr->fn());
        int st;
        waitpid(p, &st, 0);
        if (WIFEXITED(st) && WEXITSTATUS(st) == 0) {
            printf("  → 想定どおり\n");
        } else {
            fails++;
            if (WIFSIGNALED(st))
                printf("  → 想定外: 確認そのものがシグナル %d (%s) で落ちた\n", WTERMSIG(st), strsignal(WTERMSIG(st)));
            else
                printf("  → 想定外 (終了コード %d)\n", WEXITSTATUS(st));
        }
    }
    return fails ? 1 : 0;
}
