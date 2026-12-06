// libz2probe.so — 実際のプログラムに SIGSYS の処理役を差し込む確認用ライブラリ (LD_PRELOAD)
//
//   LD_PRELOAD=/tmp/z2bench/libz2probe.so Z2PROBE_TRAP=getcwd,getppid <コマンド>
//
// 起動時 (constructor) に処理役を入れ、Z2PROBE_TRAP の syscall を SIGSYS で受けて、
// 本物の syscall を代わりに呼んで返す (=新エンジンの「転送」と同じ形。答えは変えない)。
// Python・Node.js・Java などが、処理役が入った状態でも普通に動くかを見る。
//
// わざと対策していないこと (段階 1 で作る):
//   - exec の後: フィルタは残るが処理役は消えるので、新しいプログラムの起動処理 (ld.so) が
//     捕まえる番号を使うとそこで落ちる。openat を入れると子プロセスの起動が落ちるはず
// 守り (既定で入る。Z2PROBE_GUARD=0 で外す): マスクを変える syscall を捕まえて SIGSYS を外す
//   (glibc がスレッド・fork の始まりに全シグナルをブロックしたまま Android に止められる
//    syscall を呼ぶと、カーネルが処理役を外してしまうため。z2trap.h の説明を参照)
// Z2PROBE_VERBOSE=1 で、終了時に「捕まえた回数」を標準エラーへ出す。

#define _GNU_SOURCE
#define Z2TRAP_DEFINE_SVC
#include "z2trap.h"

#include <errno.h>
#include <signal.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/syscall.h>
#include <ucontext.h>
#include <unistd.h>

#define Z2PROBE_TAG 0x5a33u

static atomic_long g_trapped;
static atomic_long g_foreign;

static void on_sigsys(int sig, siginfo_t *si, void *uc_) {
    (void)sig;
    ucontext_t *uc = (ucontext_t *)uc_;
    unsigned long long *r = uc->uc_mcontext.regs;
    if (si->si_code != SYS_SECCOMP || (unsigned)si->si_errno != Z2PROBE_TAG) {
        // Android のフィルタ由来 (印 0) など。z2root の外では z2root と同じく ENOSYS で答える
        atomic_fetch_add(&g_foreign, 1);
        r[0] = (unsigned long long)-ENOSYS;
        return;
    }
    atomic_fetch_add(&g_trapped, 1);
    int saved = errno;
    long ret;
    if (!z2trap_guard(si->si_syscall, uc, &ret))
        ret = z2trap_fwd6(si->si_syscall, r);
    r[0] = (unsigned long long)ret;
    errno = saved;
}

struct name_nr { const char *name; int nr; };
static const struct name_nr kNames[] = {
    { "getcwd", SYS_getcwd },         { "getppid", SYS_getppid },
    { "getpid", SYS_getpid },         { "openat", SYS_openat },
    { "newfstatat", SYS_newfstatat }, { "statx", SYS_statx },
    { "faccessat", SYS_faccessat },   { "readlinkat", SYS_readlinkat },
    { "getdents64", SYS_getdents64 }, { "close", SYS_close },
    { "read", SYS_read },             { "write", SYS_write },
    { "mmap", SYS_mmap },             { "futex", SYS_futex },
    { "clock_gettime", SYS_clock_gettime },
};

static void report(void) {
    if (getenv("Z2PROBE_VERBOSE"))
        fprintf(stderr, "z2probe: pid %d 捕まえた %ld 回 / よその SIGSYS %ld 回\n", (int)getpid(),
                atomic_load(&g_trapped), atomic_load(&g_foreign));
}

__attribute__((constructor)) static void z2probe_init(void) {
    const char *spec = getenv("Z2PROBE_TRAP");
    if (!spec || !*spec) return;
    int nrs[Z2TRAP_MAX_NRS];
    int n = 0;
    char buf[512];
    snprintf(buf, sizeof(buf), "%s", spec);
    for (char *save = NULL, *tok = strtok_r(buf, ",", &save); tok; tok = strtok_r(NULL, ",", &save)) {
        int found = 0;
        for (size_t i = 0; i < sizeof(kNames) / sizeof(kNames[0]); i++)
            if (!strcmp(tok, kNames[i].name) && n < Z2TRAP_MAX_NRS) { nrs[n++] = kNames[i].nr; found = 1; }
        if (!found) fprintf(stderr, "z2probe: 知らない名前 %s (無視)\n", tok);
    }
    if (n == 0) return;
    const char *g = getenv("Z2PROBE_GUARD");
    int guarded = !(g && !strcmp(g, "0"));
    if (guarded) {
        int all[Z2TRAP_MAX_NRS];
        int m = z2trap_with_guard(nrs, n, all);
        if (m < 0) { fprintf(stderr, "z2probe: 捕まえる syscall が多すぎる\n"); return; }
        memcpy(nrs, all, sizeof(int) * (size_t)m);
        n = m;
    }
    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_sigaction = on_sigsys;
    // SA_ONSTACK: スタックを切り替えるプログラム (Go 等) に備える
    // SA_NODEFER: 処理中に SIGSYS がブロックされない (処理役の中で捕まっても落ちない)
    sa.sa_flags = SA_SIGINFO | SA_ONSTACK | SA_NODEFER;
    sigemptyset(&sa.sa_mask);
    if (sigaction(SIGSYS, &sa, NULL) != 0) { perror("z2probe: sigaction"); return; }
    z2trap_unblock_sigsys();
    if (z2trap_install_filter(nrs, n, Z2PROBE_TAG) != 0) { perror("z2probe: seccomp"); return; }
    if (guarded && z2trap_install_mask_guard(Z2PROBE_TAG) != 0) { perror("z2probe: seccomp (mask guard)"); return; }
    atexit(report);
}
