// z2trap.h — 段階 0 の確認用の共通部品 (aarch64・x86_64 / Linux。CPU ごとの違いは z2arch.h)
//
// - z2_raw_svc: 処理役 (SIGSYS ハンドラ) 専用の syscall 入口。フィルタはこの場所から出た
//   syscall だけを通すので、処理役が本物の syscall を呼んでも自分のフィルタに捕まらない。
// - z2trap_install_filter: 指定した番号を RET_TRAP (印付き)、ほかは ALLOW にするフィルタを入れる。
//
// ヘッダだけで完結させる (確認プログラムと注入ライブラリの両方から使う)。
#ifndef Z2TRAP_H
#define Z2TRAP_H

#define _GNU_SOURCE
#include <linux/audit.h>
#include <linux/filter.h>
#include <linux/seccomp.h>
#include <stddef.h>
#include <stdint.h>
#include <sys/prctl.h>
#include <sys/syscall.h>

// hidden: 注入ライブラリとして読み込まれたとき、ほかのモジュールの同名の記号と混ざらないように
__attribute__((visibility("hidden"))) long z2_raw_svc(long nr, long a0, long a1, long a2, long a3, long a4, long a5);
__attribute__((visibility("hidden"))) extern char z2_raw_svc_end[];

#include "z2arch.h"

// 同じ翻訳単位に 1 回だけ置く。使う側は Z2TRAP_DEFINE_SVC を 1 つの .c で定義してから include する。
#if defined(Z2TRAP_DEFINE_SVC) && defined(__aarch64__)
__asm__(
    ".text\n"
    ".globl z2_raw_svc\n"
    ".hidden z2_raw_svc\n"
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
    ".hidden z2_raw_svc_end\n"
    "z2_raw_svc_end:\n"
    "  ret\n"
    ".size z2_raw_svc, . - z2_raw_svc\n");
#elif defined(Z2TRAP_DEFINE_SVC) && defined(__x86_64__)
// x86_64: 番号は rax、引数は rdi rsi rdx r10 r8 r9。C の呼び出しでは 7 番目 (a5) がスタックに来る
// ([rsp + 8]。rsp は戻り先)。syscall 命令は rcx と r11 を壊す (どちらも呼ばれた側が壊してよいもの)
__asm__(
    ".text\n"
    ".globl z2_raw_svc\n"
    ".hidden z2_raw_svc\n"
    ".type z2_raw_svc, @function\n"
    "z2_raw_svc:\n"
    "  mov %rdi, %rax\n"
    "  mov %rsi, %rdi\n"
    "  mov %rdx, %rsi\n"
    "  mov %rcx, %rdx\n"
    "  mov %r8, %r10\n"
    "  mov %r9, %r8\n"
    "  mov 8(%rsp), %r9\n"
    "  syscall\n"
    ".globl z2_raw_svc_end\n"
    ".hidden z2_raw_svc_end\n"
    "z2_raw_svc_end:\n"
    "  ret\n"
    ".size z2_raw_svc, . - z2_raw_svc\n");
#endif

#define Z2TRAP_MAX_NRS 96  // BPF のジャンプ幅 (255) と配列の大きさだけで決まる

// nrs[0..count) を RET_TRAP | tag、ほかは ALLOW。z2_raw_svc からの syscall は常に ALLOW。
// extra_lo..extra_hi (0 なら無し) から出た syscall も ALLOW (同じ上位 32 ビットに収まる範囲)。
//   試作を z2root の上で確かめるとき、exec のたびに z2root が挟む自前ローダー (libz2root.so) の
//   syscall を通すために使う。本番の新エンジンは z2root の上では動かないので使わない。
// 成功 0 / 失敗 -1 (errno はそのまま)。
static inline int z2trap_install_filter_flags(const int *nrs, int count, unsigned tag,
                                              uintptr_t extra_lo, uintptr_t extra_hi, int tsync) {
    if (count < 0 || count > Z2TRAP_MAX_NRS) return -1;
    uintptr_t start = (uintptr_t)(void *)z2_raw_svc;
    uintptr_t end = (uintptr_t)(void *)z2_raw_svc_end + Z2_SVC_TAIL;
    if ((start >> 32) != (end >> 32)) return -1;
    uint32_t xhi = 0xffffffffu, xlo_s = 0, xlo_e = 0;  // 既定: どの番地にも一致しない
    if (extra_lo && extra_hi > extra_lo && (extra_lo >> 32) == ((extra_hi - 1) >> 32)) {
        xhi = (uint32_t)(extra_lo >> 32);
        xlo_s = (uint32_t)extra_lo;
        xlo_e = (uint32_t)extra_hi;
    }
    const uint32_t ip_lo = offsetof(struct seccomp_data, instruction_pointer);
    const uint32_t ip_hi = ip_lo + 4;

    // ⚠ 番号を先に判定する (捕まえない番号はカーネルのキャッシュで素通りさせるため)。
    // [0] LD arch / [1] != 自分の CPU (Z2_AUDIT_ARCH) → [3+K] ALLOW
    // [2] LD nr / [3 .. 3+K-1] 一致 → [4+K] / [3+K] ALLOW
    // [4+K] LD ip_hi / [5+K] == 入口の上位 → [6+K]、違えば [9+K]
    // [6+K] LD ip_lo / [7+K] < start → [9+K] / [8+K] >= end → [9+K]、範囲内 → [14+K] ALLOW
    // [9+K] LD ip_hi / [10+K] != 追加の上位 → TRAP / [11+K] LD ip_lo / [12+K] < 追加の下端 → TRAP
    // [13+K] >= 追加の上端 → TRAP、範囲内 → [14+K] ALLOW / [15+K] TRAP
    struct sock_filter prog[16 + Z2TRAP_MAX_NRS];
    int p = 0;
    const int K = count;
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, arch));
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, Z2_AUDIT_ARCH, 0, (uint8_t)(K + 1));
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr));
    for (int i = 0; i < K; i++)
        prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)nrs[i], (uint8_t)(K - i), 0);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, ip_hi);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)(start >> 32), 0, 3);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, ip_lo);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, (uint32_t)start, 0, 1);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, (uint32_t)end, 0, 5);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, ip_hi);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, xhi, 0, 4);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, ip_lo);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, xlo_s, 0, 2);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, xlo_e, 1, 0);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_TRAP | (tag & SECCOMP_RET_DATA));

    struct sock_fprog fprog = { .len = (unsigned short)p, .filter = prog };
    if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) != 0) return -1;
    if (tsync) {  // プロセスの全部のスレッドに (SECCOMP_FILTER_FLAG_TSYNC)。合わせられないスレッドがあれば -1
        long e = z2_raw_svc(SYS_seccomp, 1 /* SECCOMP_SET_MODE_FILTER */, 1 /* TSYNC */, (long)(uintptr_t)&fprog, 0, 0, 0);
        return e == 0 ? 0 : -1;
    }
    if (prctl(PR_SET_SECCOMP, SECCOMP_MODE_FILTER, &fprog, 0, 0) != 0) return -1;
    return 0;
}

// nrs[0..count) に ENOSYS を返すだけのフィルタ (処理役を通さない)。
// clone3 に使う: clone3 の CLONE_CLEAR_SIGHAND は子の処理役を既定に戻してしまう。指定は構造体の
// 中にあってフィルタからは見えず、処理役の中で代わりに呼ぶと子が処理役の途中から動き出して危険。
// ENOSYS を返すと C ライブラリは clone へ切り替える (clone には CLONE_CLEAR_SIGHAND が無い)。
static inline int z2trap_install_deny(const int *nrs, int count) {
    if (count < 0 || count > Z2TRAP_MAX_NRS) return -1;
    struct sock_filter prog[4 + Z2TRAP_MAX_NRS];
    int p = 0;
    const int K = count;
    // [0] LD arch / [1] != 自分の CPU (Z2_AUDIT_ARCH) → ALLOW / [2] LD nr / [3..] 一致 → DENY / [3+K] ALLOW / [4+K] DENY
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, arch));
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, Z2_AUDIT_ARCH, 0, (uint8_t)(K + 1));
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr));
    for (int i = 0; i < K; i++)
        prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)nrs[i], (uint8_t)(K - i), 0);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ERRNO | (38u /* ENOSYS */ & SECCOMP_RET_DATA));
    struct sock_fprog fprog = { .len = (unsigned short)p, .filter = prog };
    if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) != 0) return -1;
    if (prctl(PR_SET_SECCOMP, SECCOMP_MODE_FILTER, &fprog, 0, 0) != 0) return -1;
    return 0;
}

// 番号 nr で、引数 argi の下位 32 ビットが vals のどれかと一致するときだけ RET_TRAP | tag にする
// フィルタ。ioctl のように回数が多い syscall を、特定の要求だけ捕まえるのに使う
// (ほかの番号は引数を見ずに ALLOW なので、カーネルのキャッシュで素通りする)。
// 処理役の入口 (z2_raw_svc) からの呼び出しは捕まえない。
static inline int z2trap_install_argtrap_when(int nr, int argi, const uint32_t *vals, int n,
                                            int guard_argi, uint32_t guard_value, unsigned tag) {
    if (n < 1 || n > 16 || argi < 0 || argi > 5 || guard_argi < -1 || guard_argi > 5) return -1;
    uintptr_t start = (uintptr_t)(void *)z2_raw_svc;
    uintptr_t end = (uintptr_t)(void *)z2_raw_svc_end + Z2_SVC_TAIL;
    const uint32_t ip_lo = offsetof(struct seccomp_data, instruction_pointer);
    const uint32_t ip_hi = ip_lo + 4;
    const uint32_t arg_lo = offsetof(struct seccomp_data, args) + (uint32_t)argi * 8;
    // [0] LD arch / [1] != 自分の CPU (Z2_AUDIT_ARCH) → ALLOW / [2] LD nr / [3] != nr → ALLOW
    // guard_argi があれば、その引数も guard_value と一致するときだけ次の比較へ進む。
    // vals のどれかが一致 → 入口の番地を調べて ALLOW / TRAP。不一致 → ALLOW。
    struct sock_filter prog[15 + 16];
    int p = 0;
    const int ALLOW1 = 5 + n + (guard_argi >= 0 ? 2 : 0);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, arch));
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, Z2_AUDIT_ARCH, 0, (uint8_t)(ALLOW1 - 2));
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr));
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)nr, 0, (uint8_t)(ALLOW1 - 4));
    if (guard_argi >= 0) {
        uint32_t guard_lo = offsetof(struct seccomp_data, args) + (uint32_t)guard_argi * 8;
        prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, guard_lo);
        prog[p] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, guard_value, 0, (uint8_t)(ALLOW1 - p - 1));
        p++;
    }
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, arg_lo);
    for (int i = 0; i < n; i++)
        prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, vals[i], (uint8_t)(n - i), 0);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, ip_hi);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)(start >> 32), 0, 4);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, ip_lo);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, (uint32_t)start, 0, 2);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, (uint32_t)end, 1, 0);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_TRAP | (tag & SECCOMP_RET_DATA));
    struct sock_fprog fprog = { .len = (unsigned short)p, .filter = prog };
    if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) != 0) return -1;
    if (prctl(PR_SET_SECCOMP, SECCOMP_MODE_FILTER, &fprog, 0, 0) != 0) return -1;
    return 0;
}

static inline int z2trap_install_argtrap(int nr, int argi, const uint32_t *vals, int n, unsigned tag) {
    return z2trap_install_argtrap_when(nr, argi, vals, n, -1, 0, tag);
}

// (番号, 引数の位置, 値) の組のどれかに当たるとき (引数の下位 32 ビットが値と等しいとき。bits が 0 でなければ
// 値のビットのどれかが立っているとき) だけ RET_TRAP | tag。
// 1 つのフィルタにまとめる (フィルタの数だけ、全部の syscall で評価が増えるカーネルがある)。
// 処理役の入口 (z2_raw_svc) からの呼び出しは捕まえない。
struct z2trap_argeq { int nr, argi; uint32_t val; int bits; };
static inline int z2trap_install_argeq(const struct z2trap_argeq *t, int n, unsigned tag) {
    if (n < 1 || n > 24) return -1;  // 24 組まで (1.0.334: futex の共有の PI の lock で 10 組・1.1.1: 外からの tkill・tgkill で 19 組)。ジャンプ幅 (255) の上限は 63 組
    uintptr_t start = (uintptr_t)(void *)z2_raw_svc;
    uintptr_t end = (uintptr_t)(void *)z2_raw_svc_end + Z2_SVC_TAIL;
    const uint32_t ip_lo = offsetof(struct seccomp_data, instruction_pointer);
    const uint32_t ip_hi = ip_lo + 4;
    // [0] LD arch / [1] != 自分の CPU (Z2_AUDIT_ARCH) → ALLOW
    // 組ごとに 4 命令: LD nr / != nr → 次の組 / LD arg / == val → TRAPIP (違えば次の組)
    // [2+4n] ALLOW / [3+4n] TRAPIP: LD ip_hi / != 上位 → TRAP / LD ip_lo / < start → TRAP / >= end → TRAP / ALLOW / TRAP
    struct sock_filter prog[2 + 4 * 24 + 8];
    int p = 0;
    const int ALLOW = 2 + 4 * n, TRAPIP = ALLOW + 1;
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, arch));
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, Z2_AUDIT_ARCH, 0, (uint8_t)(ALLOW - 2));
    for (int i = 0; i < n; i++) {
        if (t[i].argi < 0 || t[i].argi > 5) return -1;
        prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr));
        prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)t[i].nr, 0, 2);   // 違えば次の組
        prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS,
                                                 offsetof(struct seccomp_data, args) + (uint32_t)t[i].argi * 8);
        prog[p] = (struct sock_filter)BPF_JUMP(BPF_JMP | (t[i].bits ? BPF_JSET : BPF_JEQ) | BPF_K, t[i].val, (uint8_t)(TRAPIP - p - 1), 0);
        p++;
    }
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);           // [ALLOW]
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, ip_hi);               // [TRAPIP]
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)(start >> 32), 0, 4);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, ip_lo);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, (uint32_t)start, 0, 2);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, (uint32_t)end, 1, 0);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_TRAP | (tag & SECCOMP_RET_DATA));
    struct sock_fprog fprog = { .len = (unsigned short)p, .filter = prog };
    if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) != 0) return -1;
    if (prctl(PR_SET_SECCOMP, SECCOMP_MODE_FILTER, &fprog, 0, 0) != 0) return -1;
    return 0;
}

// 番号が nrs のどれかで、argi 番目の引数 (64 ビット) が 0 でないときだけ RET_TRAP | tag にするフィルタ。
// sendto の宛先・recvfrom の送り主のように「渡したときだけ読み替えが要る」ポインタに使う
// (宛先なしの送受信は普段の通信の大半なので、それまで捕まえると全部遅くなる)。
// 処理役の入口 (z2_raw_svc) からの呼び出しは捕まえない。
static inline int z2trap_install_nonnull(const int *nrs, int n, int argi, unsigned tag) {
    if (n < 1 || n > 8 || argi < 0 || argi > 5) return -1;
    uintptr_t start = (uintptr_t)(void *)z2_raw_svc;
    uintptr_t end = (uintptr_t)(void *)z2_raw_svc_end + Z2_SVC_TAIL;
    const uint32_t ip_lo = offsetof(struct seccomp_data, instruction_pointer);
    const uint32_t ip_hi = ip_lo + 4;
    const uint32_t arg_lo = offsetof(struct seccomp_data, args) + (uint32_t)argi * 8;
    // [0] LD arch / [1] != 自分の CPU (Z2_AUDIT_ARCH) → ALLOW / [2] LD nr / [3 .. 3+n-1] 一致 → [4+n] / [3+n] ALLOW
    // [4+n] LD arg_lo / [5+n] != 0 → [9+n] / [6+n] LD arg_hi / [7+n] == 0 → [8+n] ALLOW、!= 0 → [9+n]
    // [8+n] ALLOW / [9+n] LD ip_hi / [10+n] != 上位 → TRAP / [11+n] LD ip_lo / [12+n] < start → TRAP
    // [13+n] >= end → TRAP、範囲内 → [14+n] ALLOW / [15+n] TRAP
    struct sock_filter prog[16 + 8];
    int p = 0;
    const int ALLOW1 = 3 + n;
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, arch));
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, Z2_AUDIT_ARCH, 0, (uint8_t)(ALLOW1 - 2));
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr));
    for (int i = 0; i < n; i++)
        prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)nrs[i], (uint8_t)(n - i), 0);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);           // [3+n]
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, arg_lo);              // [4+n]
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 0, 0, 3);           // != 0 → [9+n]
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, arg_lo + 4);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 0, 0, 1);           // != 0 → [9+n]
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);           // [8+n]
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, ip_hi);               // [9+n]
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)(start >> 32), 0, 4);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, ip_lo);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, (uint32_t)start, 0, 2);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, (uint32_t)end, 1, 0);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);           // [14+n]
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_TRAP | (tag & SECCOMP_RET_DATA));
    struct sock_fprog fprog = { .len = (unsigned short)p, .filter = prog };
    if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) != 0) return -1;
    if (prctl(PR_SET_SECCOMP, SECCOMP_MODE_FILTER, &fprog, 0, 0) != 0) return -1;
    return 0;
}

// 番号が nrs のどれかで、最初の引数 (fd) が [lo, hi) のときだけ RET_TRAP | tag にするフィルタ。
// エンジンが中身を受け持つ fd (netlink の代わりなど) を決まった番号の範囲に置き、その fd への送受信だけを
// 捕まえる (sendto・recvmsg などを全部捕まえると、普段の通信がすべて遅くなる)。
// 処理役の入口 (z2_raw_svc) からの呼び出しは捕まえない。
static inline int z2trap_install_fdrange(const int *nrs, int n, uint32_t lo, uint32_t hi, unsigned tag) {
    if (n < 1 || n > 32 || lo >= hi) return -1;
    uintptr_t start = (uintptr_t)(void *)z2_raw_svc;
    uintptr_t end = (uintptr_t)(void *)z2_raw_svc_end + Z2_SVC_TAIL;
    const uint32_t ip_lo = offsetof(struct seccomp_data, instruction_pointer);
    const uint32_t ip_hi = ip_lo + 4;
    const uint32_t a0_lo = offsetof(struct seccomp_data, args);
    const uint32_t a0_hi = a0_lo + 4;
    // [0] LD arch / [1] != 自分の CPU (Z2_AUDIT_ARCH) → ALLOW_A / [2] LD nr / [3 .. 3+n-1] 一致 → CHK / [3+n] ALLOW_A
    // CHK [4+n] LD a0_hi / [5+n] != 0 → ALLOW_B / [6+n] LD a0_lo / [7+n] < lo → ALLOW_B / [8+n] >= hi → ALLOW_B
    // [9+n] LD ip_hi / [10+n] != 上位 → TRAP / [11+n] LD ip_lo / [12+n] < start → TRAP / [13+n] >= end → TRAP
    // [14+n] ALLOW_B / [15+n] TRAP
    struct sock_filter prog[16 + 32];
    int p = 0;
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, arch));
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, Z2_AUDIT_ARCH, 0, (uint8_t)(n + 1));
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr));
    for (int i = 0; i < n; i++)
        prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)nrs[i], (uint8_t)(n - i), 0);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);           // [3+n] ALLOW_A
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, a0_hi);               // [4+n] CHK
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 0, 0, 8);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, a0_lo);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, lo, 0, 6);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, hi, 5, 0);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, ip_hi);               // [9+n]
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)(start >> 32), 0, 4);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, ip_lo);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, (uint32_t)start, 0, 2);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, (uint32_t)end, 1, 0);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);           // [14+n] ALLOW_B
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_TRAP | (tag & SECCOMP_RET_DATA));
    struct sock_fprog fprog = { .len = (unsigned short)p, .filter = prog };
    if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) != 0) return -1;
    if (prctl(PR_SET_SECCOMP, SECCOMP_MODE_FILTER, &fprog, 0, 0) != 0) return -1;
    return 0;
}

static inline int z2trap_install_filter2(const int *nrs, int count, unsigned tag,
                                         uintptr_t extra_lo, uintptr_t extra_hi) {
    return z2trap_install_filter_flags(nrs, count, tag, extra_lo, extra_hi, 0);
}

static inline int z2trap_install_filter_tsync(const int *nrs, int count, unsigned tag) {
    return z2trap_install_filter_flags(nrs, count, tag, 0, 0, 1);
}

static inline int z2trap_install_filter(const int *nrs, int count, unsigned tag) {
    return z2trap_install_filter2(nrs, count, tag, 0, 0);
}

// ---- SIGSYS を決してブロックさせない (守り) -------------------------------------------
//
// 2026-11-24 の確認で分かったこと: glibc は新しいスレッドの始まり・fork の子で、全シグナルを
// ブロックしたまま set_robust_list(99) を呼ぶ。Android のアプリ用フィルタはこれを SIGSYS で止める。
// カーネルは「ブロック中に seccomp の SIGSYS を出すとき、その SIGSYS の処理を既定 (=落ちる) に
// 戻す」ので、処理役がプロセスごと外れ、次の捕捉でプロセスが落ちる。
// 対策: マスクを変える syscall を捕まえ、SIGSYS だけ外してから本物を呼ぶ。
// 処理役は SA_NODEFER で入れる (処理中に SIGSYS がブロックされないように)。
//
// 待つ syscall (ppoll・pselect6・epoll_pwait・epoll_pwait2) がマスクを変えるのは、マスクを渡したとき
// だけ。渡さない呼び出しは待ちのループで何百回も来るので、z2trap_install_mask_guard で
// **マスクの引数が 0 でないときだけ**捕まえる (2026-12-06。入力の接続が 1 本ある x11vnc は
// 2 ms ごとの pselect6 を全部捕まえられ、1 コアの約 25% を使っていた)。
// z2trap_with_guard を使う側は、必ず z2trap_install_mask_guard も入れる。

#include <errno.h>
#include <signal.h>
#include <string.h>
#include <sys/syscall.h>
#include <ucontext.h>

#define Z2TRAP_SIGSYS_BIT (1ull << (SIGSYS - 1))
#define Z2TRAP_NR_EPOLL_PWAIT2 441  // どの CPU でも同じ番号

static const int z2trap_guard_nrs[] = {
    SYS_rt_sigprocmask, SYS_rt_sigaction, SYS_rt_sigsuspend,
};
#define Z2TRAP_GUARD_COUNT ((int)(sizeof(z2trap_guard_nrs) / sizeof(z2trap_guard_nrs[0])))

// 待つ syscall を、マスクの引数が 0 でないときだけ捕まえる (上の説明)。引数の位置は syscall ごとに違う:
// ppoll (fds, nfds, tsp, sigmask, sigsetsize) は 3、pselect6 は 5 (マスクを包んだ構造体へのポインタ。
// 中のマスクが NULL でも捕まえるが、z2trap_guard がそのまま本物を呼ぶ)、epoll_pwait・epoll_pwait2 は 4。
// 処理役の入口 (z2_raw_svc) からの呼び出しは捕まえない。成功 0 / 失敗 -1。
static inline int z2trap_install_mask_guard(unsigned tag) {
    static const int ppoll[] = { SYS_ppoll }, pselect[] = { SYS_pselect6 };
    static const int epoll[] = { SYS_epoll_pwait, Z2TRAP_NR_EPOLL_PWAIT2 };
    if (z2trap_install_nonnull(ppoll, 1, 3, tag) != 0) return -1;
    if (z2trap_install_nonnull(pselect, 1, 5, tag) != 0) return -1;
    return z2trap_install_nonnull(epoll, 2, 4, tag);
}

static inline long z2trap_fwd6(long nr, const unsigned long long *r) {
    return z2_raw_svc(nr, (long)r[0], (long)r[1], (long)r[2], (long)r[3], (long)r[4], (long)r[5]);
}

// 守りの対象なら 1 を返して *ret に戻り値を入れる。対象外なら 0。
// レジスタは書き換えずに写しを使う。
//
// ⚠ rt_sigprocmask は本物を代わりに呼んではいけない。処理役から戻るとき (rt_sigreturn)、
//   カーネルは文脈に保存したマスク (uc_sigmask) を書き戻すので、処理役の中で変えたマスクは
//   消える。代わりに uc_sigmask を書き換える (2026-11-24、node が端末を触る前に SIGTTOU を
//   止めたつもりが止まっておらず、端末の前面にいないとき止められて固まった)。
// プログラムが SIGSYS に登録したつもりの内容 (handler, flags, restorer, mask)。z2trap_guard が使う
static unsigned long long z2trap_prog_sigsys[4];

// r は引数の写し (aarch64 の並び: r[0]〜r[5]。x86_64 は z2k の入口で詰め替えたもの。z2arch.h)。
// uc はマスク (uc_sigmask) を読み書きするために使う
static inline int z2trap_guard_r(long nr, const unsigned long long *r, ucontext_t *uc, long *ret) {
    unsigned long long a[6];
    memcpy(a, r, sizeof(a));
    // ⚠ 本物に渡す写しは、すべてこの関数の範囲に置く。case の { } の中で宣言すると、
    //   { } を抜けた後 (= 下の z2trap_fwd6) にはもう無いものとしてコンパイラが場所を使い回す
    //   (clang で rt_sigaction の登録内容が壊れ、シグナルが来たとき壊れた番地へ飛んだ)
    uint64_t set;
    unsigned long long act[4];
    unsigned long long pack[2];
    switch (nr) {
    case SYS_rt_sigprocmask: {  // (how, set, oset, sigsetsize)
        if (a[3] != 8) { *ret = -EINVAL; return 1; }
        uint64_t cur;
        memcpy(&cur, &uc->uc_sigmask, 8);  // カーネルのマスクは先頭 8 バイト (64 シグナル)
        uint64_t next = cur;
        if (a[1]) {
            memcpy(&set, (const void *)a[1], 8);
            switch ((int)a[0]) {
            case SIG_BLOCK:   next = cur | set; break;
            case SIG_UNBLOCK: next = cur & ~set; break;
            case SIG_SETMASK: next = set; break;
            default: *ret = -EINVAL; return 1;
            }
        }
        if (a[2]) memcpy((void *)a[2], &cur, 8);  // 元のマスクを返す (SIGSYS は最初から入っていない)
        next &= ~Z2TRAP_SIGSYS_BIT;
        next &= ~((1ull << (SIGKILL - 1)) | (1ull << (SIGSTOP - 1)));  // カーネルと同じく止められない
        memcpy(&uc->uc_sigmask, &next, 8);
        *ret = 0;
        return 1;
    }
    case SYS_rt_sigaction: {  // (sig, act, oact, sigsetsize)。act は {handler, flags, restorer, mask}
        if ((int)a[0] == SIGSYS) {
            // SIGSYS の処理役は渡さない。変えたふりをして、問い合わせにはプログラムが登録した内容
            // (最初は既定 = SIG_DFL) を返す。処理役そのものを返すと、gdb が起動のたびに
            // 「signal 31 に独自の処理が入っている」と警告する。fork ではメモリごと写り、
            // exec では本物と同じく既定に戻る (起動し直した z2k の 0 の値)
            if (a[3] != 8) { *ret = -EINVAL; return 1; }
            if (a[2]) memcpy((void *)a[2], z2trap_prog_sigsys, sizeof(z2trap_prog_sigsys));
            if (a[1]) memcpy(z2trap_prog_sigsys, (const void *)a[1], sizeof(z2trap_prog_sigsys));
            *ret = 0;
            return 1;
        }
        if (a[1]) {
            memcpy(act, (const void *)a[1], sizeof(act));
            act[3] &= ~Z2TRAP_SIGSYS_BIT;  // ほかのシグナルの処理中も SIGSYS をブロックさせない
            a[1] = (unsigned long long)(uintptr_t)act;
        }
        break;
    }
    case SYS_rt_sigsuspend:  // (set, sigsetsize)
        if (a[0]) {
            memcpy(&set, (const void *)a[0], 8);
            set &= ~Z2TRAP_SIGSYS_BIT;
            a[0] = (unsigned long long)(uintptr_t)&set;
        }
        break;
    case SYS_ppoll:  // (fds, nfds, tsp, sigmask, sigsetsize)
        if (a[3]) {
            memcpy(&set, (const void *)a[3], 8);
            set &= ~Z2TRAP_SIGSYS_BIT;
            a[3] = (unsigned long long)(uintptr_t)&set;
        }
        break;
    case SYS_pselect6: {  // (n, in, out, ex, tsp, {const sigset_t *ss; size_t len} *)
        if (a[5]) {
            memcpy(pack, (const void *)a[5], sizeof(pack));
            if (pack[0]) {
                memcpy(&set, (const void *)pack[0], 8);
                set &= ~Z2TRAP_SIGSYS_BIT;
                pack[0] = (unsigned long long)(uintptr_t)&set;
            }
            a[5] = (unsigned long long)(uintptr_t)pack;
        }
        *ret = z2trap_fwd6(nr, a);
        return 1;
    }
    case SYS_epoll_pwait:
    case Z2TRAP_NR_EPOLL_PWAIT2:  // (epfd, events, maxevents, timeout, sigmask, sigsetsize)
        if (a[4]) {
            memcpy(&set, (const void *)a[4], 8);
            set &= ~Z2TRAP_SIGSYS_BIT;
            a[4] = (unsigned long long)(uintptr_t)&set;
        }
        break;
    default:
        return 0;
    }
    *ret = z2trap_fwd6(nr, a);
    return 1;
}

#if defined(__aarch64__)
// 確認用プログラム (z2probe など) 向け: レジスタをシグナルの文脈から直接読む
static inline int z2trap_guard(long nr, ucontext_t *uc, long *ret) {
    return z2trap_guard_r(nr, uc->uc_mcontext.regs, uc, ret);
}
#endif

// 守りの番号を足した一覧を作る。out は Z2TRAP_MAX_NRS 個以上。戻り値は個数 (溢れたら -1)。
static inline int z2trap_with_guard(const int *nrs, int count, int *out) {
    if (count + Z2TRAP_GUARD_COUNT > Z2TRAP_MAX_NRS) return -1;
    int n = 0;
    for (int i = 0; i < count; i++) out[n++] = nrs[i];
    for (int i = 0; i < Z2TRAP_GUARD_COUNT; i++) out[n++] = z2trap_guard_nrs[i];
    return n;
}

// いま SIGSYS がブロックされていたら外す (守りを入れる前にブロックされていた場合に備える)。
static inline void z2trap_unblock_sigsys(void) {
    uint64_t set = Z2TRAP_SIGSYS_BIT;
    z2_raw_svc(SYS_rt_sigprocmask, SIG_UNBLOCK, (long)(uintptr_t)&set, 0, 8, 0, 0);
}

#endif
