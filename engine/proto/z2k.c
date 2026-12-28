// z2k — 新エンジンの試作: exec した先でも処理役 (SIGSYS) を続けさせるローダー (aarch64・x86_64 / Linux)
//   CPU ごとの違いは ../probe/z2arch.h にまとめ、ここでは #if defined(__x86_64__) の所だけ分ける
//   名前は「z2 (z2term の z2root・z2c・z2-* と同じ並び) + k (kernel)」。ユーザー空間で Linux カーネルの
//   互換機能を受け持つエンジンを目指しているため
//
//   z2k [--emu-ppid] [--trap=getcwd,getppid,...] <プログラム> [引数...]
//
// 仕組み:
//   1. 起動したら真っ先に SIGSYS の処理役を入れ、seccomp フィルタを入れる (初回だけ)
//   2. 対象のプログラム (と PT_INTERP の ld.so) を自分で読み込み、初期スタックを組んで飛ぶ
//   3. 対象が execve すると処理役が受け取り、本物の execve で「z2k 自身」を起動し直す
//      (z2k --reexec=<設定> <元のパス> <元の引数...>)。フィルタは exec を越えて残る
//   4. 起動し直した z2k は、捕まる syscall を一切呼ばずに処理役を入れ直し、2. に戻る
//
// ⚠ C ライブラリを使わない (-nostdlib)。libc の起動処理は、処理役を入れる前に Android や
//   自分のフィルタに捕まる syscall (set_robust_list など) を呼ぶため。
// ⚠ 固定の番地に置く (-no-pie, -Ttext-segment)。フィルタは「処理役の入口 (z2_raw_svc) の
//   番地から出た syscall だけ通す」と判定するので、起動し直しても入口が同じ番地にある必要がある。

#define _GNU_SOURCE
#include <stdarg.h>
#include <stddef.h>
#include <stdint.h>

#define Z2TRAP_DEFINE_SVC
#include "../probe/z2trap.h"

#include <elf.h>
#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <sys/mman.h>
#include <sys/syscall.h>
#include <ucontext.h>

#define Z2K_TAG 0x5a4bu
// プログラム自身の守りが目印 0 で TRAP したときの、入れる前に書き換えておく目印 (§nest)。
// 目印 0 は Android のアプリ用フィルタと同じなので、そのままでは見分けられない
#define Z2K_GUEST0_TAG 0x5a4cu

// ---- C ライブラリの代わり (コンパイラが呼ぶものも含む) ---------------------------------

void *memcpy(void *d, const void *s, size_t n) {
    unsigned char *a = d; const unsigned char *b = s;
    while (n--) *a++ = *b++;
    return d;
}
void *memmove(void *d, const void *s, size_t n) {
    unsigned char *a = d; const unsigned char *b = s;
    if (a < b) while (n--) *a++ = *b++;
    else { a += n; b += n; while (n--) *--a = *--b; }
    return d;
}
void *memset(void *d, int c, size_t n) {
    unsigned char *a = d;
    while (n--) *a++ = (unsigned char)c;
    return d;
}
int memcmp(const void *x, const void *y, size_t n) {
    const unsigned char *a = x, *b = y;
    for (; n; n--, a++, b++) if (*a != *b) return *a - *b;
    return 0;
}
size_t strlen(const char *s) { size_t n = 0; while (s[n]) n++; return n; }
static int streq(const char *a, const char *b) { while (*a && *a == *b) { a++; b++; } return *a == *b; }
static int startswith(const char *s, const char *p) { while (*p) if (*s++ != *p++) return 0; return 1; }

// z2trap.h の z2trap_install_filter が使う
int prctl(int op, ...) {
    va_list ap;
    va_start(ap, op);
    long a = va_arg(ap, long), b = va_arg(ap, long), c = va_arg(ap, long), d = va_arg(ap, long);
    va_end(ap);
    long r = z2_raw_svc(SYS_prctl, op, a, b, c, d, 0);
    return r < 0 ? -1 : (int)r;
}

static long sc(long nr, long a, long b, long c, long d, long e, long f) { return z2_raw_svc(nr, a, b, c, d, e, f); }
static void put(const char *s) { sc(SYS_write, 2, (long)s, (long)strlen(s), 0, 0, 0); }
__attribute__((noreturn)) static void die(const char *what, const char *arg, long err) {
    put("z2k: "); put(what);
    if (arg) { put(": "); put(arg); }
    if (err) {
        char b[24]; int i = 23; b[i] = 0; unsigned long v = (unsigned long)(err < 0 ? -err : err);
        do { b[--i] = (char)('0' + v % 10); v /= 10; } while (v && i);
        put(" (errno "); put(&b[i]); put(")");
    }
    put("\n");
    sc(SYS_exit_group, 127, 0, 0, 0, 0, 0);
    __builtin_unreachable();
}

#include "z2path.h"

// ゲストのパス → ホストのパス (rootfs を使わないときはそのまま写す)
static long to_host(const char *guest, int follow, char *host) {
    if (!g_z2p.root_len) {
        size_t n = strlen(guest);
        if (n + 1 > Z2P_MAX) return -ENAMETOOLONG;
        memcpy(host, guest, n + 1);
        return 0;
    }
    return z2p_resolve_at(AT_FDCWD, guest, follow, host);
}

// ---- 状態 ------------------------------------------------------------------------------

static char g_self[4096];          // z2k 自身のパス (起動し直しに使う)
static char g_prog[4096];          // いま動いているプログラムの絶対パス (/proc/self/exe の答え)
static int g_fakeroot;             // --fakeroot / -0: root に見せる (uid・gid を 0 に)
static int g_l2s;                  // --link2symlink: ハードリンクが拒否されたらシンボリックリンクで代用
static long g_real_uid = -1, g_real_gid = -1;  // 本物の uid・gid (stat の持ち主を 0 に見せるため)
static const char *g_initial_cwd;  // -w: 最初の作業フォルダ (ゲストのパス)
static int g_debug;                // --debug: 捕まえた syscall と答えを標準エラーへ出す
static int g_emu_ppid;             // --emu-ppid: getppid に 4242 を返す (exec を越えて続くかの確認用)
static char g_flags[16];
static int g_cg_freeze_filter;
static int g_no_faccessat2;
static int g_fuse_on;              // FUSE (§fuse・z2fuse.h) の fd の範囲のフィルタが入っている ("F")
#define FUSE_CARRY_FD 899          // exec のときに FUSE の fd の表を渡す番号 (z2fuse.h)
// exec の後へ渡す fd から「exec で閉じる」印 (FD_CLOEXEC) を外す。プログラムは開いている fd 全部に印を付けてから
// exec することがある (apt の子は /proc/self/fd を見て 3 番以上すべてに F_SETFD)。開いているかだけを確かめて渡すと、
// exec で本物に閉じられ、起動し直した z2k は名前空間の中にいるつもりのまま表を受け取れない (vfork の子が SIGSEGV)
static int carry_keep(long fd) {
    long fl = z2_raw_svc(SYS_fcntl, fd, 1 /* F_GETFD */, 0, 0, 0, 0);
    if (fl >= 0 && (fl & 1 /* FD_CLOEXEC */)) z2_raw_svc(SYS_fcntl, fd, 2 /* F_SETFD */, fl & ~1L, 0, 0, 0);
    return 1;
}
static int fz_carry_out(void);            // 起動し直しへ引き継ぐ設定 ("e" = emu-ppid)
static void fz_carry_undo(void);          // exec が失敗したとき (z2fuse.h)
static long memfd_reopen(const char *h, long flags);  // 開き直せない memfd の代わり (§memfd)
static long fz_exec_file(const char *guest, char *host, long *mfd);  // FUSE の中のファイルを exec 用に memfd へ (z2fuse.h)
static int uts_carry_out(void);           // exec の前の UTS・IPC の名前空間 (z2ns.h)
static void netns_carry_in(void);         // net の名前空間 (z2net.h)
static int netns_carry_out(void);
static void uts_carry_in(void);
static int g_uts_carry;
static int g_net_carry;           // 起動し直し: "N" で NS_NET_FD を受け取った (§vnet・z2net.h)
static int ipcns_carry_out(void);
static void ipcns_carry_in(void);
static int g_ipcns_carry;
static int mnt_carry_out(void);
static void mnt_carry_in(void);
static int g_mnt_carry;
static void mnt_exec_snapshot(struct z2p_ctx *snapshot);
static int mnt_is_private(void);          // 共有から外れているか ("P")
static int g_pid_carry, g_pidc_carry;     // pid の名前空間 (z2ns.h)。起動し直しの "X"・"Y"
static void pid_carry_flags(char *fl, size_t *n);
static void pid_carry_in(void);
static long pid_r_of(long v);
static long pid_wait_arg(long p);
static long pid_wait_ret(long w, int st);
static int mnt_mount(unsigned long long *r);
static int mnt_umount(unsigned long long *r);
static char g_default_root[Z2P_MAX]; // 最初の rootfs (Z2ROOT_ROOTFS= の空の値で戻る先。起動し直しへ引き継ぐ)
static size_t put_dec(char *o, unsigned long v);
#define CRED_NGROUPS 64
#define CRED_ARG_SIZE (16 * 11 + CRED_NGROUPS * 11 + 3 * 21 + 40 + 2 * 96)  // 末尾は §userns
static void cred_to_arg(char *out, int setid);
static void userns_from_arg(const char *s);    // §userns (cred の後ろ)
static size_t userns_to_arg(char *o);
static void userns_apply(void);
static size_t put_str_raw(char *o, const char *s) { size_t n = strlen(s); memcpy(o, s, n + 1); return n; }

// ---- 開ける fd の数の上限 (§nofile) ---------------------------------------------------------
// z2k は自分の fd を決まった高い番号に置く (FUSE 780〜899・記録 900〜・netlink の代わり 960〜975・IPC の台帳 980〜。
// FUSE と netlink は seccomp のフィルタに番号の範囲を焼き込んである)。プログラムが RLIMIT_NOFILE をそれより低く
// 下げると (PulseAudio は既定で 256)、その中では dup できず、FUSE・ip・SysV IPC が使えなくなる。
// そこで本物の上限は NOFILE_MIN より下げず、プログラムには頼まれた値を覚えて見せる (exec にも引き継ぐ)。
// ⚠ 見せかけの上限は強制しない (それを超えて開けてしまう)。/proc/self/limits は本物の値
#define NOFILE_MIN 1024UL
static int nofile_may_raise(void);  // root の見せかけで CAP_SYS_RESOURCE (下の cred の後)
static int g_vnof_on;               // 見せかけの上限を持っている
static unsigned long g_vnof[2];     // {soft, hard}
// RLIMIT_NOFILE 以外を本物の hard より上げる (crun は podman の頼む RLIMIT_NPROC なども setrlimit する)。
// root の見せかけで CAP_SYS_RESOURCE なら、本物の hard で止めて成功にする (⚠ 見える値は本物のまま)。受け持ったら 1
static int rlimit_raise(int res, long pid, const unsigned long *nw, unsigned long *old, long *ret) {
    if (!nw || !nofile_may_raise() || (pid != 0 && pid != z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0))) return 0;
    unsigned long real[2];
    if (z2_raw_svc(SYS_prlimit64, 0, res, 0, (long)real, 0, 0) < 0 || nw[1] <= real[1]) return 0;  // 上げないものは本物に
    if (nw[0] > nw[1]) { *ret = -EINVAL; return 1; }
    unsigned long set[2] = { nw[0] < real[1] ? nw[0] : real[1], real[1] };
    *ret = z2_raw_svc(SYS_prlimit64, 0, res, (long)set, 0, 0, 0);
    if (*ret == 0 && old) { old[0] = real[0]; old[1] = real[1]; }
    return 1;
}
static int rlimit_other(long pid, int res, const unsigned long *nw, unsigned long *old, long *ret);  // 下 (g_info の後)
static int nofile_handle(long nr, unsigned long long *r) {
    long pid = 0;
    const unsigned long *nw;
    unsigned long *old;
    if (nr == SYS_prlimit64) {
        if ((int)r[1] != 7 /* RLIMIT_NOFILE */) {
            long ret;
            if (rlimit_raise((int)r[1], (long)(int)r[0], (const unsigned long *)r[2], (unsigned long *)r[3], &ret)) { r[0] = (unsigned long long)ret; return 1; }
            if ((long)(int)r[0] != 0 && (long)(int)r[0] != z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0) &&
                rlimit_other((long)(int)r[0], (int)r[1], (const unsigned long *)r[2], (unsigned long *)r[3], &ret)) { r[0] = (unsigned long long)ret; return 1; }
            return 0;
        }
        pid = (long)(int)r[0];
        if (pid != 0 && pid != z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0)) {  // ほかのプロセス: 本物が断るときだけ予約 (rlimit_other)
            long ret;
            if (rlimit_other(pid, 7, (const unsigned long *)r[2], (unsigned long *)r[3], &ret)) { r[0] = (unsigned long long)ret; return 1; }
            return 0;
        }
        nw = (const unsigned long *)r[2]; old = (unsigned long *)r[3];
    } else if (nr == SYS_getrlimit || nr == SYS_setrlimit) {
        if ((int)r[0] != 7) {
            long ret;
            if (nr == SYS_setrlimit && rlimit_raise((int)r[0], 0, (const unsigned long *)r[1], 0, &ret)) { r[0] = (unsigned long long)ret; return 1; }
            return 0;
        }
        nw = nr == SYS_setrlimit ? (const unsigned long *)r[1] : 0;
        old = nr == SYS_getrlimit ? (unsigned long *)r[1] : 0;
        if (nr == SYS_setrlimit && !nw) { r[0] = (unsigned long long)-EFAULT; return 1; }
    } else return 0;
    unsigned long cur[2];
    long e = z2_raw_svc(SYS_prlimit64, 0, 7, 0, (long)cur, 0, 0);
    if (e < 0) { r[0] = (unsigned long long)e; return 1; }
    if (g_vnof_on) { cur[0] = g_vnof[0]; cur[1] = g_vnof[1]; }
    if (nw) {
        unsigned long want[2] = { nw[0], nw[1] };
        if (want[0] > want[1]) { r[0] = (unsigned long long)-EINVAL; return 1; }
        if (want[0] < NOFILE_MIN || want[1] < NOFILE_MIN) {
            unsigned long real[2];
            if ((e = z2_raw_svc(SYS_prlimit64, 0, 7, 0, (long)real, 0, 0)) < 0) { r[0] = (unsigned long long)e; return 1; }
            // 本物は NOFILE_MIN まで (本物の hard がそれより低ければ hard まで)。上げることはしない
            unsigned long rh = want[1] < NOFILE_MIN ? (real[1] < NOFILE_MIN ? real[1] : NOFILE_MIN) : want[1];
            unsigned long rs = want[0] < NOFILE_MIN ? NOFILE_MIN : want[0];
            if (rs > rh) rs = rh;
            if (want[1] > real[1]) { rh = want[1]; }  // hard を本物より上げるのは本物に断らせる (EPERM)
            unsigned long set[2] = { rs, rh };
            if ((e = z2_raw_svc(SYS_prlimit64, 0, 7, (long)set, 0, 0, 0)) < 0) { r[0] = (unsigned long long)e; return 1; }
            g_vnof[0] = want[0]; g_vnof[1] = want[1];
            __atomic_store_n(&g_vnof_on, 1, __ATOMIC_RELEASE);
        } else {
            e = z2_raw_svc(SYS_prlimit64, 0, 7, (long)want, 0, 0, 0);
            if (e == -EPERM && nofile_may_raise()) {
                // 本物の hard より上 (podman は 1048576 を頼む): 本物は hard まで上げ、頼まれた値を見せる。⚠ 本物の hard を超えては開けない
                unsigned long real[2];
                if ((e = z2_raw_svc(SYS_prlimit64, 0, 7, 0, (long)real, 0, 0)) < 0) { r[0] = (unsigned long long)e; return 1; }
                unsigned long set[2] = { want[0] < real[1] ? want[0] : real[1], real[1] };
                if ((e = z2_raw_svc(SYS_prlimit64, 0, 7, (long)set, 0, 0, 0)) < 0) { r[0] = (unsigned long long)e; return 1; }
                g_vnof[0] = want[0]; g_vnof[1] = want[1];
                __atomic_store_n(&g_vnof_on, 1, __ATOMIC_RELEASE);
            } else if (e < 0) { r[0] = (unsigned long long)e; return 1; }
            else __atomic_store_n(&g_vnof_on, 0, __ATOMIC_RELEASE);
        }
    }
    if (old) { old[0] = cur[0]; old[1] = cur[1]; }
    r[0] = 0;
    return 1;
}
// 起動し直しの --reexec= の後ろに ":<soft>,<hard>" を付ける / 読む
static size_t nofile_to_arg(char *o) {
    if (!g_vnof_on) return 0;
    size_t k = 0;
    o[k++] = ':';
    k += put_dec(o + k, g_vnof[0]);
    o[k++] = ',';
    k += put_dec(o + k, g_vnof[1]);
    o[k] = 0;
    return k;
}
static void nofile_from_arg(const char *p) {
    unsigned long v[2] = { 0, 0 };
    for (int i = 0; i < 2; i++) {
        if (*p < '0' || *p > '9') return;
        while (*p >= '0' && *p <= '9') v[i] = v[i] * 10 + (unsigned long)(*p++ - '0');
        if (i == 0) { if (*p != ',') return; p++; }
    }
    g_vnof[0] = v[0]; g_vnof[1] = v[1]; g_vnof_on = 1;
}

// ---- 処理役 ------------------------------------------------------------------------------

// ---- デバッガ (gdb・strace) 向け: 動いているプログラムの本当の姿 ---------------------------------
// gdb は子の exec を知ったとき /proc/<子>/exe と /proc/<子>/auxv で、実行ファイルと読み込み先を調べる。
// z2k の子ではどちらもカーネルのもの (= z2k 本体) なので、本当のプログラムと共有ライブラリが分からず、
// ブレークポイントが効かない。そこで子の z2k は、読み込みが済んだら本当のパスと組み立てた auxv を
// g_info に書いて z2k_loaded_hook を呼ぶ。z2k はどのプロセスでも同じ番地に置かれるので、デバッガ側の
// z2k は &g_info・&z2k_loaded_hook をそのまま相手の番地として使える (目印 magic で z2k の子か確かめる)。
#define Z2K_INFO_MAGIC 0x314f464e494b325aull  /* "Z2KINFO1" */
#define Z2K_INFO_AUXV 128
struct z2k_info {
    unsigned long magic;
    long loaded;                      // 1 = プログラムを読み込み、飛ぶ直前まで来た
    unsigned long nauxv;              // auxv の語数 (型と値で 2 語ずつ。AT_NULL を含む)
    unsigned long auxv[Z2K_INFO_AUXV];
    char prog[Z2P_MAX];               // 動いているプログラムのゲストのパス
};
__attribute__((used)) static struct z2k_info g_info = { Z2K_INFO_MAGIC, 0, 0, {0}, {0} };
// 何もしない。デバッガ側の z2k がここに止める命令 (BRK) を書き込んで、読み込みが済んだ時点を知る
__attribute__((noinline, used)) void z2k_loaded_hook(void) { __asm__ volatile("" ::: "memory"); }

// pid の z2k の g_info を読む。z2k の子で、読み込みが済んでいれば 1
static int remote_info(long pid, struct z2k_info *out) {
    if (pid == sc(SYS_getpid, 0, 0, 0, 0, 0, 0)) { memcpy(out, &g_info, sizeof(*out)); return g_info.loaded == 1; }
    struct { void *b; unsigned long l; } lo = { out, sizeof(*out) }, re = { &g_info, sizeof(*out) };
    long n = z2_raw_svc(SYS_process_vm_readv, pid, (long)&lo, 1, (long)&re, 1, 0);
    return n == (long)sizeof(*out) && out->magic == Z2K_INFO_MAGIC && out->loaded == 1;
}
// ほかのプロセスの上限を設定する prlimit64(pid, 資源, 新しい値, …) (1.1.32)。runc は起動した子の上限を親から prlimit(pid) で
// 設定する (crun は子が自分で setrlimit する)。Android はほかのプロセスの上限の読み書きを断る (EACCES・EPERM) ので、
// 「error setting rlimit type 7: operation not permitted」で止まっていた。相手も z2k なら、頼まれた値を相手の予約の表
// (g_rlpend。z2k はどのプロセスでも同じ番地) に書いて成功にし、相手が次に exec するとき自分に掛ける (rlpend_apply。
// 自分の setrlimit と同じ扱い: 本物の hard より上は hard で止め、RLIMIT_NOFILE は見せかけの値も覚える)。受け持ったら 1
static unsigned long g_rlpend[16][2];
static unsigned int g_rlpend_mask;
static int rlimit_other(long pid, int res, const unsigned long *nw, unsigned long *old, long *ret) {
    if (!nw || pid <= 0 || res < 0 || res >= 16) return 0;
    long rp = pid_r_of(pid);
    if (rp <= 0) return 0;
    long e = z2_raw_svc(SYS_prlimit64, rp, res, (long)nw, (long)old, 0, 0);
    if (e != -EPERM && e != -EACCES) return 0;  // 本物が答えられるならそれで
    if (nw[0] > nw[1]) { *ret = -EINVAL; return 1; }
    struct z2k_info ri;
    if (!g_fakeroot || !remote_info(rp, &ri)) return 0;
    unsigned int m = 0;
    struct { void *b; unsigned long l; } lv = { (void *)nw, 2 * sizeof(unsigned long) }, rv = { g_rlpend[res], 2 * sizeof(unsigned long) },
                                         lm = { &m, sizeof(m) }, rm = { &g_rlpend_mask, sizeof(g_rlpend_mask) };
    if (z2_raw_svc(SYS_process_vm_writev, rp, (long)&lv, 1, (long)&rv, 1, 0) != (long)(2 * sizeof(unsigned long))) return 0;
    if (z2_raw_svc(SYS_process_vm_readv, rp, (long)&lm, 1, (long)&rm, 1, 0) != (long)sizeof(m)) return 0;
    m |= 1u << res;
    if (z2_raw_svc(SYS_process_vm_writev, rp, (long)&lm, 1, (long)&rm, 1, 0) != (long)sizeof(m)) return 0;
    if (old) { old[0] = nw[0]; old[1] = nw[1]; }  // 前の値は読めない
    *ret = 0;
    return 1;
}
static int nofile_handle(long nr, unsigned long long *r);
static void rlpend_apply(void) {  // 予約された上限を自分に掛ける (exec の前)
    unsigned int m = __atomic_exchange_n(&g_rlpend_mask, 0, __ATOMIC_ACQ_REL);
    for (int res = 0; m && res < 16; res++) {
        if (!(m & (1u << res))) continue;
        m &= ~(1u << res);
        unsigned long nw[2] = { g_rlpend[res][0], g_rlpend[res][1] };
        unsigned long long rr[6] = { 0, (unsigned long long)res, (unsigned long long)(uintptr_t)nw, 0, 0, 0 };
        if (nofile_handle(SYS_prlimit64, rr)) continue;  // RLIMIT_NOFILE・hard より上 (rlimit_raise)
        long e = z2_raw_svc(SYS_prlimit64, 0, res, (long)nw, 0, 0, 0);
        if (e == -EPERM) {  // 本物の hard より上で、上げる権限が無い: hard で止める
            unsigned long real[2];
            if (z2_raw_svc(SYS_prlimit64, 0, res, 0, (long)real, 0, 0) == 0) {
                unsigned long set[2] = { nw[0] < real[1] ? nw[0] : real[1], nw[1] < real[1] ? nw[1] : real[1] };
                z2_raw_svc(SYS_prlimit64, 0, res, (long)set, 0, 0, 0);
            }
        }
    }
}
// "/proc/<数字>/<name>" なら pid を返す (self は自分)。違えば -1
static long proc_pid_of(const char *p, const char *name) {
    if (!startswith(p, "/proc/")) return -1;
    const char *q = p + 6;
    long v = 0;
    if (startswith(q, "self/")) { v = sc(SYS_getpid, 0, 0, 0, 0, 0, 0); q += 5; }
    else {
        if (*q < '0' || *q > '9') return -1;
        while (*q >= '0' && *q <= '9') v = v * 10 + (*q++ - '0');
        if (*q++ != '/') return -1;
        if ((v = pid_r_of(v)) < 0) return -1;  // pid の名前空間の中の番号 (§ns)
    }
    return streq(q, name) ? v : -1;
}

// デバッガ側: wait4 が z2k の子の exec の知らせ (PTRACE_EVENT_EXEC) を返したら、子が本当のプログラムを
// 読み込み終えるまで進めてから知らせを渡す (exec の瞬間はまだ z2k 本体しか無い)。
// 子の z2k_loaded_hook に BRK を書いて PTRACE_CONT し、止まったら元に戻す。途中の別の停止は
// シグナルを渡して進める。子が終わったらその結果を返す (呼んだ側にはそれを見せる)
extern void _start(void);
// 追っている子が、exec した直後の z2k の入口 (_start) で止まっているか。起動途中の gdb は
// exec の知らせの設定 (PTRACE_O_TRACEEXEC) をまだ入れていないので、exec はただの SIGTRAP で届く
static int stopped_at_z2k_entry(long pid) {
    unsigned long regs[34];
    struct { void *b; unsigned long l; } iov = { regs, sizeof(regs) };
    if (z2_raw_svc(SYS_ptrace, 0x4204 /* PTRACE_GETREGSET */, pid, 1 /* NT_PRSTATUS */, (long)&iov, 0, 0) != 0) return 0;
    return regs[Z2_PTRACE_PC] == (unsigned long)(void *)_start;
}
static long exec_hold(long pid, int *status) {
    struct z2k_info ri;
    struct { void *b; unsigned long l; } lo = { &ri, 16 }, re = { &g_info, 16 };
    if (z2_raw_svc(SYS_process_vm_readv, pid, (long)&lo, 1, (long)&re, 1, 0) != 16 || ri.magic != Z2K_INFO_MAGIC) return 0;
    unsigned long addr = (unsigned long)(void *)z2k_loaded_hook, orig = 0;
    if (z2_raw_svc(SYS_ptrace, 1 /* PTRACE_PEEKTEXT */, pid, (long)addr, (long)&orig, 0, 0) < 0) return 0;
    unsigned long brk = Z2_BRK_INSN(orig);  // aarch64: BRK #0・x86_64: int3
    if (z2_raw_svc(SYS_ptrace, 4 /* PTRACE_POKETEXT */, pid, (long)addr, (long)brk, 0, 0) < 0) return 0;
    long sig = 0;
    for (;;) {
        if (z2_raw_svc(SYS_ptrace, 7 /* PTRACE_CONT */, pid, 0, sig, 0, 0) < 0) break;
        int st = 0;
        long w = z2_raw_svc(SYS_wait4, pid, (long)&st, 0x40000000 /* __WALL */, 0, 0, 0);
        if (w < 0) break;
        if ((st & 0x7f) == 0 || ((st & 0x7f) != 0x7f)) { *status = st; return 1; }  // 終わった・落ちた
        int ss = (st >> 8) & 0xff;
        if (ss == 5 /* SIGTRAP */ && (st >> 16) == 0) {
            unsigned long regs[34];
            struct { void *b; unsigned long l; } iov = { regs, sizeof(regs) };
            if (z2_raw_svc(SYS_ptrace, 0x4204 /* PTRACE_GETREGSET */, pid, 1 /* NT_PRSTATUS */, (long)&iov, 0, 0) == 0 &&
                regs[Z2_PTRACE_PC] == addr + Z2_BRK_PC_ADJ) {  // pc (x86_64 は int3 の次で止まる)
                z2_raw_svc(SYS_ptrace, 4, pid, (long)addr, (long)orig, 0, 0);
#if defined(__x86_64__)
                regs[Z2_PTRACE_PC] = addr;  // int3 を元の命令に戻したので、その命令からやり直させる
                z2_raw_svc(SYS_ptrace, 0x4205 /* PTRACE_SETREGSET */, pid, 1 /* NT_PRSTATUS */, (long)&iov, 0, 0);
#endif
                return 0;  // 呼んだ側には元の exec の知らせを見せる
            }
        }
        sig = ((st >> 16) == 0 && ss != 5) ? ss : 0;  // ptrace の知らせ (fork など) ではシグナルを渡さない
    }
    z2_raw_svc(SYS_ptrace, 4, pid, (long)addr, (long)orig, 0, 0);
    return 0;
}

#define EXEC_FD 956          // fexecve の memfd を起動し直しへ渡す番号 (execveat の AT_EMPTY_PATH)
#define EXEC_FD_STR "956"
static int is_self_exe(const char *p) {
    if (streq(p, "/proc/self/exe") || streq(p, "/proc/thread-self/exe")) return 1;
    if (!startswith(p, "/proc/")) return 0;
    long pid = sc(SYS_getpid, 0, 0, 0, 0, 0, 0), v = 0;
    const char *q = p + 6;
    if (*q < '0' || *q > '9') return 0;
    while (*q >= '0' && *q <= '9') v = v * 10 + (*q++ - '0');
    return v == pid && streq(q, "/exe");
}

// /proc/<pid>/exe の本当のプログラム (z2path.h の z2p_magic_target・1.1.5)。readlinkat の答えと同じ: 自分なら g_prog、
// ほかの z2k のプロセスなら固定番地の g_info から。分からなければ 0 (カーネルに任せる)。g はゲストのパス
// (pid の名前空間の中の番号は proc_pid_of が本物に直す)
static int z2k_proc_exe(const char *g, char *out) {
    const char *src = 0;
    struct z2k_info ri;
    long self = sc(SYS_getpid, 0, 0, 0, 0, 0, 0);
    long pid = (startswith(g, "/proc/thread-self/") || startswith(g, "/proc/self/")) ? self : proc_pid_of(g, "exe");
    int has_task = 0;
    for (const char *q = g; *q && !has_task; q++) if (startswith(q, "/task/")) has_task = 1;
    if (pid < 0 && startswith(g, "/proc/") && has_task) {  // /proc/<pid>/task/<tid>/exe
        char tmp[64]; size_t k = 0; const char *q = g;
        for (int sl = 0; *q && k + 1 < sizeof(tmp); q++) { if (*q == '/' && ++sl == 3) break; tmp[k++] = *q; }
        memcpy(tmp + k, "/exe", 5);
        pid = proc_pid_of(tmp, "exe");
    }
    if (pid == self) src = g_prog;
    else if (pid > 0 && remote_info(pid, &ri)) src = ri.prog;
    if (!src || src[0] != '/') return 0;
    size_t n = strlen(src);
    if (n + 1 > Z2P_MAX) return 0;
    memcpy(out, src, n + 1);
    return 1;
}

// 本物の execve が失敗するはずの場合は、起動し直す前に同じ理由を返す。
// (PATH の候補を順に試すプログラムは「無い」と返されて次へ進む。起動し直してから
//  失敗すると、呼んだ側は exec が成功したと思ってそこで終わってしまう)
static long open_exec(const char *h);

// §foreign 別の CPU の ELF (aarch64 の端末で x86_64 のプログラムなど) は、Linux の OS に入っている
// x86_64 は条件が合えば Box64 を優先し、ほかは QEMU のユーザーモード (qemu-<CPU>[-static]) を挟んで動かす (本物のカーネルの binfmt_misc の代わり。
// QEMU はアプリに同梱しない)。探す順:
//   1. 今の rootfs の /usr/bin/qemu-<CPU>-static → /usr/bin/qemu-<CPU>
//   2. 最初の rootfs の /usr/bin/qemu-<CPU>-static (別の CPU のコンテナの中。そこには QEMU が無く、
//      動的リンクの QEMU はコンテナの ld.so を引いてしまうので、静的リンクのものだけ。binfmt_misc の F 印と同じ)
// 見つけたものもこの CPU の ELF か確かめる (別の CPU の QEMU を選んで同じ判定を繰り返さないように)
// 先頭 20 バイトから QEMU の CPU 名。この CPU の ELF・ELF でない・知らない CPU は 0 (*known に知っているか)
static const char *foreign_cpu(const unsigned char *h, long n, int *known) {
    *known = 1;
    if (n < 20 || memcmp(h, ELFMAG, SELFMAG) != 0 || h[5] != 1 /* ELFDATA2LSB */) return 0;
    unsigned int m = (unsigned int)h[18] | ((unsigned int)h[19] << 8);
    int c64 = h[4] == 2 /* ELFCLASS64 */;
    if (m == Z2_EM_MACHINE && c64) return 0;
    if (m == 62 && c64) return "x86_64";
    if (m == 3 && !c64) return "i386";
    if (m == 183 && c64) return "aarch64";
    if (m == 40 && !c64) return "arm";
    if (m == 243 && c64) return "riscv64";
    *known = 0;
    return 0;
}
static int native_elf(const char *host) {
    long fd = sc(SYS_openat, AT_FDCWD, (long)host, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    if (fd < 0) return 0;
    unsigned char h[20];
    long n = sc(SYS_pread64, fd, (long)h, sizeof(h), 0, 0, 0);
    sc(SYS_close, fd, 0, 0, 0, 0, 0);
    int known;
    return n == (long)sizeof(h) && !memcmp(h, ELFMAG, SELFMAG) && !foreign_cpu(h, n, &known) && known;
}
// host の ELF が別の CPU なら、挟む変換プログラムのゲストのパス (gpath) とホストのパス (hpath) を書いて 1。
// この CPU のもの・ELF でないものは 0。別の CPU で変換プログラムが無いときは -ENOEXEC (本物も binfmt が無ければ同じ)
enum { EMU_QEMU = 1, EMU_BOX64 };

// Box64 は QEMU の -0 を使えない。独自の argv[0] と FD 経由の実行は QEMU に任せる。
static int box64_ok(const char *path, const char *arg0, char *const *envp) {
    if (!arg0 || startswith(path, "/proc/self/fd/") || startswith(path, "/dev/fd/")) return 0;
    const char *base = path;
    for (const char *p = path; *p; p++) if (*p == '/') base = p + 1;
    if (base == path || (!streq(arg0, path) && !streq(arg0, base))) return 0;
    for (long i = 0; envp && envp[i]; i++)
        if (streq(envp[i], "Z2K_X86_64=qemu")) return 0;
    return 1;
}

static long foreign_emu(const char *host, char *gpath, char *hpath,
                        const char *path, const char *arg0, char *const *envp) {
    long fd = open_exec(host);
    if (fd < 0) return 0;  // 開けないものは今までどおり (理由は呼んだ側の処理で出る)
    unsigned char h[20];
    long n = sc(SYS_pread64, fd, (long)h, sizeof(h), 0, 0, 0);
    sc(SYS_close, fd, 0, 0, 0, 0, 0);
    int known;
    const char *cpu = foreign_cpu(h, n, &known);
    if (!cpu) return n >= 4 && !memcmp(h, ELFMAG, SELFMAG) && !known ? -ENOEXEC : 0;
    if (streq(cpu, "x86_64") && box64_ok(path, arg0, envp)) {
        for (int i = 0; i < 2; i++) {
            put_str_raw(gpath, i ? "/usr/bin/box64" : "/usr/local/bin/box64");
            if (to_host(gpath, 1, hpath) == 0 &&
                sc(SYS_faccessat, AT_FDCWD, (long)hpath, 1, 0, 0, 0) == 0 &&
                native_elf(hpath)) return EMU_BOX64;
        }
    }
    for (int i = 0; i < 3; i++) {  // 0: 今の rootfs の -static / 1: 今の rootfs / 2: 最初の rootfs の -static
        size_t o = put_str_raw(gpath, "/usr/bin/qemu-");
        o += put_str_raw(gpath + o, cpu);
        if (i != 1) o += put_str_raw(gpath + o, "-static");
        if (i < 2) {
            if (to_host(gpath, 1, hpath) < 0) continue;
        } else {
            size_t rl = strlen(g_default_root);  // 今と同じ rootfs なら 0. で見た
            if (!rl || (g_z2p.root_len && streq(g_default_root, g_z2p.root)) || rl + o + 1 > Z2P_MAX) break;
            memcpy(hpath, g_default_root, rl);
            memcpy(hpath + rl, gpath, o + 1);
        }
        if (sc(SYS_faccessat, AT_FDCWD, (long)hpath, 1 /* X_OK */, 0, 0, 0) == 0 && native_elf(hpath)) return EMU_QEMU;
    }
    return -ENOEXEC;
}

static long precheck_exec(const char *path, const char *guest, const char *arg0, char *const *envp) {
    long r = sc(SYS_faccessat, AT_FDCWD, (long)path, 1 /* X_OK */, 0, 0, 0);
    if (r < 0) return r;
    long fd = open_exec(path);
    if (fd < 0) return fd;
    unsigned char h[4] = { 0 };
    long n = sc(SYS_pread64, fd, (long)h, 4, 0, 0, 0);
    sc(SYS_close, fd, 0, 0, 0, 0, 0);
    if (n >= 4 && !memcmp(h, ELFMAG, SELFMAG)) {
        // 別の CPU で変換プログラムが無い ELF は、起動し直す前に断る (起動し直してから load_img で断ると、
        // 呼んだ側には exec が成功したように見え、z2k の「読み込めない」で終わっていた)
        char g[Z2P_MAX], hh[Z2P_MAX];  // vfork の子どうしで共有しないよう static にしない
        long f = foreign_emu(path, g, hh, guest, arg0, envp);
        return f < 0 ? f : 0;
    }
    if (n >= 2 && h[0] == '#' && h[1] == '!') return 0;
    return -ENOEXEC;  // シェルはこれを見て「スクリプトとして読む」へ進む
}

// envp の Z2ROOT_ROOTFS=<パス> で、このプロセスとその子孫の rootfs を切り替える (z2root と同じ約束。
// z2c run が使う)。値は今の環境から見たパス。空なら最初の rootfs へ戻す。バインドはそのまま。
// 切り替えたら 1 (old に前の rootfs を控える)、何もしなければ 0
static int apply_rootfs_env(char *const *envp, char *old) {
    if (!envp || !g_z2p.root_len) return 0;
    for (long i = 0; envp[i]; i++) {
        if (!startswith(envp[i], "Z2ROOT_ROOTFS=")) continue;
        const char *v = envp[i] + 14;
        char h[Z2P_MAX];
        if (!v[0]) memcpy(h, g_default_root, strlen(g_default_root) + 1);
        else if (z2p_resolve_at(AT_FDCWD, v, 1, h) == 0) z2p_canon(h, sizeof(h));
        else return 0;
        size_t hl = strlen(h);
        while (hl > 1 && h[hl - 1] == '/') hl--;
        if (!hl) return 0;
        memcpy(old, g_z2p.root, g_z2p.root_len + 1);
        memcpy(g_z2p.root, h, hl); g_z2p.root[hl] = 0; g_z2p.root_len = hl;
        return 1;
    }
    return 0;
}
static void restore_rootfs(const char *old) {
    size_t l = strlen(old);
    memcpy(g_z2p.root, old, l + 1); g_z2p.root_len = l;
}

// vfork の子の ptrace(PTRACE_TRACEME) は覚えておくだけにして、本物の execve の直前に呼ぶ。
// ⚠ gdb は vfork した子で TRACEME してから execve する。その execve は z2k が SIGSYS で受けるので、
//   追われている子は SIGSYS の時点で gdb の返事を待って止まる。gdb は vfork の中で子の exec を
//   待っているので返事ができず、両方が止まる。本物の execve の直前に呼べば、その間に SIGSYS は出ない。
// ⚠ vfork の子でなければすぐに本物を呼ぶ (gdb は起動時に fork した子で TRACEME → 自分に SIGSTOP、を
//   試す。遅らせると追われないまま止まり、gdb が待ち続ける)
static int g_traceme;
static int vm_shared_with_parent(void);
static int g_vfork_pid;  // メモリを分けた vfork (x86_64 の Android。x86_android_legacy) で生まれた自分の pid
// 親が vfork の中で待っているか (= 自分が vfork の子か)。親とメモリを共有していれば vfork の子。
// ⚠ 1.2.211 までは下の /proc/<親>/syscall だけで見ていた。親が clone の中で眠りにつく前に子が先に走ると、そこは
//   「running」で見分けられず、すぐに本物の TRACEME を呼んで、上の止まり方をした (混んでいる端末の gdb で 1% ほど)
// 残り (メモリを共有しない CLONE_VFORK をプログラムが直に呼んだとき) は、/proc/<親>/syscall が clone (220) で、
// フラグに CLONE_VFORK (0x4000) が立っていれば 1
static int parent_in_vfork(void) {
    if (vm_shared_with_parent()) return 1;
    if (g_vfork_pid && g_vfork_pid == (int)sc(SYS_getpid, 0, 0, 0, 0, 0, 0)) return 1;
    long pp = sc(SYS_getppid, 0, 0, 0, 0, 0, 0);
    char path[40], buf[96];
    size_t o = put_str_raw(path, "/proc/");
    o += put_dec(path + o, (unsigned long)pp);
    put_str_raw(path + o, "/syscall");
    long fd = sc(SYS_openat, AT_FDCWD, (long)path, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    if (fd < 0) return 0;
    long n = sc(SYS_read, fd, (long)buf, sizeof(buf) - 1, 0, 0, 0);
    sc(SYS_close, fd, 0, 0, 0, 0, 0);
    if (n <= 0) return 0;
    buf[n] = 0;
#if defined(__x86_64__)
    if (startswith(buf, "58 ")) return 1;  // x86_64 には vfork だけの番号もある
    if (!startswith(buf, "56 0x")) return 0;
    const char *arg = buf + 5;
#else
    if (!startswith(buf, "220 0x")) return 0;
    const char *arg = buf + 6;
#endif
    unsigned long fl = 0;
    for (const char *q = arg; *q && *q != ' '; q++)
        fl = fl * 16 + (unsigned long)(*q <= '9' ? *q - '0' : (*q | 32) - 'a' + 10);
    return (fl & 0x4000) != 0;
}

// ---- robust futex の代わり (§robust・1.0.302) -----------------------------------------------------
// Android はアプリに set_robust_list を許さない (ENOSYS)。本物ではスレッドが終わる・exec するとき、カーネルが届けられた
// robust list をたどり、持ったままの mutex に FUTEX_OWNER_DIED を付けて待っている者を起こす (次の者は EOWNERDEAD で立ち直る)。
// それが無いと、プロセスをまたぐ robust mutex (Podman の /dev/shm/libpod_lock) を持ったまま終わったプロセスの後で、
// 次の Podman が永久に待つ。届けられた先をスレッドごとに覚え、exit_group と exec のとき (z2k が捕まえる) に同じ片付けをする。
// ⚠ スレッドだけの exit は捕まえない (Go は手放したスタックの上で exit を呼ぶ)。SIGKILL などで突然終わったときは待つ側で拾う (下の rob_futex_wait)
#define ROB_MAX 256
static struct { int tid; unsigned long head; } g_rob[ROB_MAX];
static int g_rob_lock;
static int rob_trylock(int spins) {
    for (int k = 0; k < spins; k++) {
        if (!__atomic_exchange_n(&g_rob_lock, 1, __ATOMIC_ACQUIRE)) return 1;
        z2_raw_svc(SYS_sched_yield, 0, 0, 0, 0, 0, 0);
    }
    return 0;  // fork の時にほかのスレッドが持っていた写しなど
}
static void rob_unlock(void) { __atomic_store_n(&g_rob_lock, 0, __ATOMIC_RELEASE); }
// ⚠ /proc/self/task/<tid> は見ない (1.2.207 まで)。終わる直前の子のためにカーネルが /proc の項目を作り、すぐ壊すので、
//   fork した子が終わるだけで余計な時間がかかっていた。シグナル 0 の tgkill は同じことを答える
static int rob_task_here(int tid) {  // このプロセスのスレッドか (fork の子には親の分の写しが残る)
    return z2_raw_svc(SYS_tgkill, z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0), tid, 0, 0, 0, 0) == 0;
}
static long rob_set(unsigned long head, unsigned long len) {
    if (len != 24) return -EINVAL;  // sizeof(struct robust_list_head)
    int tid = (int)z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0), fi = -1;
    if (!rob_trylock(1000)) return -ENOMEM;
    for (int i = 0; i < ROB_MAX; i++) {
        if (g_rob[i].tid == tid) { g_rob[i].head = head; rob_unlock(); return 0; }
        if (!g_rob[i].tid && fi < 0) fi = i;
    }
    for (int i = 0; fi < 0 && i < ROB_MAX; i++) if (!rob_task_here(g_rob[i].tid)) fi = i;  // 終わったスレッドの分を使い回す
    if (fi >= 0) { g_rob[fi].tid = tid; g_rob[fi].head = head; }
    rob_unlock();
    return fi >= 0 ? 0 : -ENOMEM;
}
static long rob_get(long pid, unsigned long *headp, unsigned long *lenp) {
    int tid = (int)z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0);
    if (pid && pid != tid) return -EPERM;  // ⚠ ほかのスレッドのものは答えない
    if (!headp || !lenp) return -EFAULT;
    unsigned long h = 0;
    for (int i = 0; i < ROB_MAX; i++) if (g_rob[i].tid == tid) h = g_rob[i].head;
    *headp = h; *lenp = 24;
    return 0;
}
static int rob_rdn(unsigned long a, unsigned long *v, unsigned cnt) {  // 壊れた番地でも落ちないように process_vm_readv で読む
    struct { void *b; unsigned long l; } li = { v, 8ul * cnt }, ri = { (void *)a, 8ul * cnt };
    long n = z2_raw_svc(SYS_process_vm_readv, z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0), (long)&li, 1, (long)&ri, 1, 0);
    if (n == (long)(8ul * cnt)) return 1;
    if (n == -ENOSYS || n == -EPERM || n == -EACCES) {  // 使えない端末
        for (unsigned i = 0; i < cnt; i++) v[i] = ((volatile unsigned long *)a)[i];
        return 1;
    }
    return 0;
}
static int rob_rd(unsigned long a, unsigned long *v) { return rob_rdn(a, v, 1); }
static void rob_death_pi(unsigned long ua, int tid, int pi);
static void rob_death(unsigned long ua, int tid) { rob_death_pi(ua, tid, 0); }
// カーネルの handle_futex_death と同じ。PI (1.0.333) も持ち主の TID を消して OWNER_DIED を立てる (起こすのは PI でないものだけ。
// 次の FUTEX_LOCK_PI が TID 0 + OWNER_DIED を見て取り、glibc は EOWNERDEAD を返す)
static void rob_death_pi(unsigned long ua, int tid, int pi) {
    unsigned long w;
    if (ua & 3 || !rob_rd(ua & ~7ul, &w)) return;
    uint32_t *u = (uint32_t *)ua;
    for (int t = 0; t < 16; t++) {
        uint32_t v = __atomic_load_n(u, __ATOMIC_RELAXED);
        if ((v & 0x3fffffffu) != (uint32_t)tid) return;
        uint32_t nv = (v & 0x80000000u /* FUTEX_WAITERS */) | 0x40000000u /* FUTEX_OWNER_DIED */;
        if (__atomic_compare_exchange_n(u, &v, nv, 0, __ATOMIC_SEQ_CST, __ATOMIC_RELAXED)) {
            if (!pi && (v & 0x80000000u)) z2_raw_svc(SYS_futex, ua, 1 /* FUTEX_WAKE (共有) */, 1, 0, 0, 0);
            return;
        }
    }
}
static void rob_walk(unsigned long head, int tid) {
    unsigned long h3[3];  // struct robust_list_head: 先頭・futex までのずれ・取りかけ
    if (!rob_rdn(head, h3, 3)) return;
    unsigned long e = h3[0], off = h3[1], pend = h3[2];
    for (int lim = 0; lim < 2048 && e && e != head; lim++) {  // ROBUST_LIST_LIMIT
        unsigned long nx;
        if (!rob_rd(e & ~1ul, &nx)) break;
        if ((e & ~1ul) != (pend & ~1ul)) rob_death_pi((e & ~1ul) + off, tid, (int)(e & 1));  // 下位 1 ビットは PI
        e = nx;
    }
    if (pend) rob_death_pi((pend & ~1ul) + off, tid, (int)(pend & 1));
}
// プロセスが終わる・exec する: このプロセスのスレッドの分を全部
static void rob_exit_all(void) {
    if (!rob_trylock(1000)) return;
    for (int i = 0; i < ROB_MAX; i++) {
        if (!g_rob[i].tid) continue;
        if (g_rob[i].head && rob_task_here(g_rob[i].tid)) rob_walk(g_rob[i].head, g_rob[i].tid);
        g_rob[i].tid = 0;
    }
    rob_unlock();
}
// 持ち主が SIGKILL などで突然終わったとき (§robust・1.0.306): exit_group を通らないので上の片付けが走らない。
// 待つ側で拾う。プロセスをまたぐ futex の FUTEX_WAIT (0)・FUTEX_WAIT_BITSET (9・+CLOCK_REALTIME 265) だけ捕まえ
// (Go などの PRIVATE は捕まえない)、値が robust mutex の「持ち主 tid + WAITERS・OWNER_DIED なし」の形で、その tid が
// もう居ない (ゾンビも) ならカーネルと同じ片付けをして 0 (起こされた) で戻る。呼び手は読み直して EOWNERDEAD で立ち直る。
// 期限なしの FUTEX_WAIT は 1 秒ずつ待ち、そのたびに確かめる (待っている間に持ち主が消えたとき)。
// 期限つき・BITSET も 1 秒ずつ区切って確かめる (1.0.335)。⚠ tid が使い回されていたら居るものと見る (待ち続ける・今までどおり)
static int rob_owner_gone(int tid) {
    char p[48];
    size_t o = put_str_raw(p, "/proc/");
    o += put_dec(p + o, (unsigned long)tid);
    o += put_str_raw(p + o, "/stat");
    p[o] = 0;
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    // ⚠ 見えないだけのことがある: Android の /proc は、ほかの uid のプロセス (init の 1 など) を無いものに見せる。
    //   シグナル 0 の kill なら、居れば EPERM、居なければ ESRCH が返る (1.2.213)
    if (fd < 0) return (fd == -ENOENT || fd == -ESRCH) && z2_raw_svc(SYS_kill, tid, 0, 0, 0, 0, 0) == -ESRCH;
    char b[512];
    long n = z2_raw_svc(SYS_read, fd, (long)b, sizeof(b) - 1, 0, 0, 0);
    z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    if (n <= 0) return n == -ESRCH;
    b[n] = 0;
    const char *q = 0;
    for (const char *c = b; *c; c++) if (*c == ')') q = c;  // 名前に ) が入っていてもよいように最後の )
    return q && q[1] == ' ' && (q[2] == 'Z' || q[2] == 'X');
}
// want: 呼び手が待とうとした値。⚠ 今の値と違えば触らない (1.2.213)。本物は EAGAIN で戻って呼び手が読み直すだけの場面で、
//   robust mutex とは限らない。C++ の std::future も共有の futex で待ち、結果が入る瞬間と重なると値が 0x80000001
//   (待ちあり + 結果あり) になる。前はこれを「持ち主 1 が居ない mutex」と見て 0xc0000000 に書き換え、結果の印を消して
//   永久に待たせていた (gdb がまれに止まる)
static int rob_fix_dead(unsigned long ua, uint32_t want) {
    uint32_t v = __atomic_load_n((uint32_t *)ua, __ATOMIC_RELAXED);
    if (v != want) return 0;
    int tid = (int)(v & 0x3fffffffu);
    if ((v & 0xc0000000u) != 0x80000000u || !tid || !rob_owner_gone(tid)) return 0;
    rob_death(ua, tid);
    return 1;
}
static int rob_futex_wait(unsigned long long *r) {
    unsigned op = (unsigned)r[1];
    unsigned long ua = (unsigned long)r[0], w;
    // 共有の PI の lock (LOCK_PI 6・TRYLOCK_PI 8・LOCK_PI2 13・+CLOCK_REALTIME 269。1.0.333): 持ち主が SIGKILL などで居なくなると
    // カーネルは ESRCH を返す (本物は robust list の片付けで OWNER_DIED が立っているので起きない。glibc は assert で落ちる)。
    // 持ち主が居ない (ゾンビも) なら片付けて取り直す
    if (op == 6 || op == 8 || op == 13 || op == 269) {
        long e = z2trap_fwd6(SYS_futex, r);
        for (int t = 0; e == -ESRCH && t < 4 && ua && !(ua & 3); t++) {
            uint32_t v = __atomic_load_n((uint32_t *)ua, __ATOMIC_RELAXED);
            int tid = (int)(v & 0x3fffffffu);
            if (!tid || (v & 0x40000000u) || !rob_owner_gone(tid)) break;
            rob_death_pi(ua, tid, 1);
            e = z2trap_fwd6(SYS_futex, r);
        }
        r[0] = (unsigned long long)e;
        return 1;
    }
    if ((op != 0 && op != 9 && op != 265) || !ua || (ua & 3) || !rob_rd(ua & ~7ul, &w)) return 0;  // 番地が壊れていれば本物が EFAULT
    if (rob_fix_dead(ua, (uint32_t)r[2])) { r[0] = 0; return 1; }
    if (op != 0 || r[3]) {  // 期限つき (1.0.335): 1 秒ずつ区切って待ち、区切りごとに持ち主を確かめる。期限は元の時計で守る
        // WAIT (0) の期限は相対・WAIT_BITSET (9) は CLOCK_MONOTONIC の絶対・265 は CLOCK_REALTIME の絶対
        int clk = op == 265 ? 0 /* CLOCK_REALTIME */ : 1 /* CLOCK_MONOTONIC */;
        uint32_t bits = op == 0 ? 0xffffffffu : (uint32_t)r[5];
        struct z2ts { long s, ns; } now, dl;
        if (z2_raw_svc(SYS_clock_gettime, clk, (long)&now, 0, 0, 0, 0) < 0) return 0;
        if (!r[3]) return 0;
        const long *t = (const long *)r[3];
        if (op == 0) { dl.s = now.s + t[0]; dl.ns = now.ns + t[1]; if (dl.ns >= 1000000000L) { dl.s++; dl.ns -= 1000000000L; } }
        else { dl.s = t[0]; dl.ns = t[1]; }
        long wop = op == 265 ? 265 : 9;  // 区切りの待ちは WAIT_BITSET の絶対の期限で
        for (;;) {
            struct z2ts sl = { now.s + 1, now.ns };
            if (sl.s > dl.s || (sl.s == dl.s && sl.ns > dl.ns)) sl = dl;
            long e = z2_raw_svc(SYS_futex, (long)ua, wop, (long)(uint32_t)r[2], (long)&sl, 0, (long)bits);
            if (e != -ETIMEDOUT) { r[0] = (unsigned long long)e; return 1; }
            if (rob_fix_dead(ua, (uint32_t)r[2])) { r[0] = 0; return 1; }
            if (z2_raw_svc(SYS_clock_gettime, clk, (long)&now, 0, 0, 0, 0) < 0 || now.s > dl.s || (now.s == dl.s && now.ns >= dl.ns)) {
                r[0] = (unsigned long long)-ETIMEDOUT; return 1;
            }
        }
    }
    for (;;) {
        struct { long s, ns; } ts = { 1, 0 };
        long e = z2_raw_svc(SYS_futex, (long)ua, 0 /* FUTEX_WAIT (共有) */, (long)(uint32_t)r[2], (long)&ts, 0, 0);
        if (e != -ETIMEDOUT) { r[0] = (unsigned long long)e; return 1; }
        if (rob_fix_dead(ua, (uint32_t)r[2])) { r[0] = 0; return 1; }
    }
}

// /proc/<pid>/oom_score_adj か (crun は /proc を開いた fd からの "self/oom_score_adj")
static int oom_adj_path(long dfd, const char *p) {
    size_t n = strlen(p);
    if (n < 13 || !streq(p + n - 13, "oom_score_adj") || (n > 13 && p[n - 14] != '/')) return 0;
    if (p[0] == '/') return startswith(p, "/proc/");
    if (dfd == AT_FDCWD) return 0;
    char lk[40], t[64];
    size_t o = put_str_raw(lk, "/proc/self/fd/");
    o += put_dec(lk + o, (unsigned long)dfd);
    lk[o] = 0;
    long l = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)lk, (long)t, sizeof(t) - 1, 0, 0);
    if (l <= 0) return 0;
    t[l] = 0;
    return streq(t, "/proc") || startswith(t, "/proc/");
}
// fd の開き直し (/proc/<pid>[/task/<tid>]/fd/<N>・/proc/self/fd/<N>、または そのフォルダの fd と "<N>") なら N、違えば -1 (1.2.122)。
// 開き直しは自分の fd を指す (libpathrs の Reopen・runc の端末) ので、呼んだ側は /proc/self/fd/<N> を見る
static long proc_fd_reopen_num(long dfd, const char *p) {
    char dir[96];
    const char *name = p;
    if (!p || !*p) return -1;
    if (p[0] == '/') {
        size_t n = strlen(p), i = n;
        while (i > 0 && p[i - 1] >= '0' && p[i - 1] <= '9') i--;
        if (i == n || i < 2 || p[i - 1] != '/' || i - 1 >= sizeof(dir)) return -1;
        memcpy(dir, p, i - 1);
        dir[i - 1] = 0;
        name = p + i;
    } else {
        if (dfd == AT_FDCWD) return -1;
        char lk[40];
        size_t o = put_str_raw(lk, "/proc/self/fd/");
        o += put_dec(lk + o, (unsigned long)dfd);
        lk[o] = 0;
        long l = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)lk, (long)dir, sizeof(dir) - 1, 0, 0);
        if (l <= 0) return -1;
        dir[l] = 0;
    }
    long v = 0;
    for (const char *q = name; *q; q++) {
        if (*q < '0' || *q > '9' || v > 1 << 20) return -1;
        v = v * 10 + (*q - '0');
    }
    size_t dl = strlen(dir);
    if (!startswith(dir, "/proc/") || dl < 9 || !streq(dir + dl - 3, "/fd")) return -1;
    return v;
}
static void cmdline_reopen_fds(void);  // 下の cmdline_open
static void pid_thread_view_reset(int i);  // §ns の /proc の見え方
// ---- スレッドごとの fs の情報 (chroot・1.0.314) ---- (z2path.h の g_z2pov)
static int g_z2pov_lock;
static void fs_slot_free(int i) {  // 組を手放す (写しのメモリも)
    pid_thread_view_reset(i);
    struct z2p_ctx *c = g_z2pov[i].c;
    if (c) {
        g_z2pov[i].c = 0;
        __atomic_sub_fetch(&g_z2pov_n, 1, __ATOMIC_ACQ_REL);
        z2_raw_svc(SYS_munmap, (long)c, sizeof(struct z2p_ctx), 0, 0, 0, 0);
    }
    g_z2pov[i].fsp = 0;
    __atomic_store_n(&g_z2pov[i].tid, 0, __ATOMIC_RELEASE);
}
// 組を作る前に、居なくなったスレッド (tkill(番号, 0) が ESRCH) の組を片付ける (exit を捕まえないため。g_z2pov の ⚠)
static void fs_slots_reap(void) {
    for (int i = 0; i < Z2P_OV_MAX; i++) {
        int t = __atomic_load_n(&g_z2pov[i].tid, __ATOMIC_ACQUIRE);
        if (t > 0 && z2_raw_svc(SYS_tkill, t, 0, 0, 0, 0, 0) == -ESRCH) fs_slot_free(i);
    }
}
static void fs_thread_mark(void) {  // unshare(CLONE_FS): 主スレッドでなければ、この後の chroot はこのスレッドだけ
    int tid = (int)z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0);
    if (tid == (int)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0)) return;
    while (__atomic_exchange_n(&g_z2pov_lock, 1, __ATOMIC_ACQUIRE)) {}
    fs_slots_reap();
    int fi = -1;
    unsigned long tp = z2p_tp();
    for (int i = 0; i < Z2P_OV_MAX; i++) {
        if (g_z2pov[i].tid == tid) { if (g_z2pov[i].tp == tp) { fi = -2; break; } fs_slot_free(i); }  // 同じ番号の前のスレッドの組は捨てる
        if (!g_z2pov[i].tid && fi == -1) fi = i;
    }
    if (fi >= 0) {
        g_z2pov[fi].c = 0;
        g_z2pov[fi].pid = (int)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
        g_z2pov[fi].fsp = 1;
        g_z2pov[fi].tp = tp;
        __atomic_store_n(&g_z2pov[fi].tid, tid, __ATOMIC_RELEASE);
    }
    __atomic_store_n(&g_z2pov_lock, 0, __ATOMIC_RELEASE);
}
static int fs_thread_slot(void) {
    int tid = (int)z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0);
    for (int i = 0; i < Z2P_OV_MAX; i++)
        if (__atomic_load_n(&g_z2pov[i].tid, __ATOMIC_ACQUIRE) == tid) {
            if (g_z2pov[i].tp == z2p_tp()) return i;
            fs_slot_free(i);  // 同じ番号の、終わったスレッドの組
        }
    return -1;
}
// chroot の前: CLONE_FS を分けたスレッドなら、そのスレッドの写しを (まだ無ければ) 作って 1。g_z2p はその写しを指すようになる
static int fs_thread_private(void) {
    int i = fs_thread_slot();
    if (i < 0 || !g_z2pov[i].fsp) return 0;
    if (g_z2pov[i].c) return 1;
    long a = z2_raw_svc(SYS_mmap, 0, sizeof(struct z2p_ctx), PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (a < 0 && a > -4096) return 0;
    memcpy((void *)a, z2p_cur(), sizeof(struct z2p_ctx));
    g_z2pov[i].c = (struct z2p_ctx *)a;
    __atomic_add_fetch(&g_z2pov_n, 1, __ATOMIC_ACQ_REL);
    return 1;
}
// vfork の子 (CLONE_VM で親とメモリを共有したまま exec を待つ。Go の SysProcAttr.Chroot は子で chroot してから exec する):
// 共有の表を書き換えると親まで付け替わる (BuildKit の qemu の確かめで dockerd の /proc が消えた)。子の tid だけの写しにする
// 見分け方: 自分のスタックの上の変数に印を書き、親の同じ番地を process_vm_readv で読む。同じ値なら同じメモリ (kcmp は Android に無い)。
// ⚠ 1.1.11 までは大域の変数 (g_vmprobe) に tid を書いていたので、dockerd のように別々のスレッドから同時に vfork すると、
//   2 つの子が同じ変数へ書き合い、片方が「共有していない」と誤った (→ vnet_fork_fix が親の表の写しを外して dockerd が SIGSEGV)。
//   スタックはスレッドごとに違い、vfork の子は呼んだスレッドのスタックの上で動くので、同時に起きてもぶつからない
static int vm_shared_with_parent(void) {
    long tid = z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0), pp = z2_raw_svc(SYS_getppid, 0, 0, 0, 0, 0, 0), v = 0;
    volatile long probe[2];
    probe[0] = tid ^ 0x5a4b7a326b766d70L; probe[1] = (long)(uintptr_t)&probe[0];  // 印: tid と番地 (親の古い値と重ならない)
    long want0 = probe[0], want1 = probe[1], got[2] = { 0, 0 };
    struct { void *b; unsigned long l; } li = { got, sizeof(got) }, ri = { (void *)probe, sizeof(got) };
    long n = z2_raw_svc(SYS_process_vm_readv, pp, (long)&li, 1, (long)&ri, 1, 0);
    (void)v;
    return n == (long)sizeof(got) && got[0] == want0 && got[1] == want1;
}
static int fs_child_private(void) {
    int tid = (int)z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0), fi = -1;
    while (__atomic_exchange_n(&g_z2pov_lock, 1, __ATOMIC_ACQUIRE)) {}
    fs_slots_reap();
    for (int i = 0; i < Z2P_OV_MAX && fi < 0; i++) if (!g_z2pov[i].tid) fi = i;
    if (fi >= 0) {
        g_z2pov[fi].c = 0;
        g_z2pov[fi].pid = (int)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
        g_z2pov[fi].fsp = 1;
        g_z2pov[fi].tp = z2p_tp();
        __atomic_store_n(&g_z2pov[fi].tid, tid, __ATOMIC_RELEASE);
    }
    __atomic_store_n(&g_z2pov_lock, 0, __ATOMIC_RELEASE);
    return fi >= 0 && fs_thread_private();
}
static int fs_thread_has_root(void) {
    if (!__atomic_load_n(&g_z2pov_n, __ATOMIC_ACQUIRE)) return 0;
    int tid = (int)z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0);
    return z2p_view_slot(tid) >= 0;
}
static void fs_thread_detach(void) {  // 組だけ外す (写しのメモリは残す)
    int i = fs_thread_slot();
    if (i < 0) return;
    pid_thread_view_reset(i);
    if (g_z2pov[i].c) { g_z2pov[i].c = 0; __atomic_sub_fetch(&g_z2pov_n, 1, __ATOMIC_ACQ_REL); }
    g_z2pov[i].fsp = 0;
    __atomic_store_n(&g_z2pov[i].tid, 0, __ATOMIC_RELEASE);
}
static void fs_thread_exit(void) {
    int i = fs_thread_slot();
    if (i >= 0) fs_slot_free(i);
}

// exec の引数の写し (exec_via_self) の持ち主 (1.1.44)。vfork の子 (CLONE_VM) が取った領域は、子が exec した後も親のメモリに
// 残る (1.1.43 は起動のたびに約 200KB の領域が親に積もった)。持ち主のプロセス (tgid・tid) を覚え、居なくなったら
// (tgkill が ESRCH) 次の exec が返す (hstack_take_dead と同じ見分け方)。普通の fork の子は exec で表ごと消えるので害は無い
// ⚠ 錠は使わない (fork した子が錠を持ったまま写すと止まる)。tid の CAS だけで動かす (0 = 空き・XB_BUSY = 書き換え中)
#define XBUF_SLOTS 1024
#define XB_BUSY (-1)
static struct { int tid; int tgid; unsigned long base, size; } g_xbuf[XBUF_SLOTS];
static int g_xbuf_hi;  // 使ったことのある組の数 (探すのはここまで)
static void xbuf_reap(void) {
    int hi = __atomic_load_n(&g_xbuf_hi, __ATOMIC_ACQUIRE);
    for (int k = 0; k < hi; k++) {
        int t = __atomic_load_n(&g_xbuf[k].tid, __ATOMIC_ACQUIRE);
        if (t <= 0) continue;
        int g = g_xbuf[k].tgid;
        if (g <= 0 || sc(SYS_tgkill, g, t, 0, 0, 0, 0) != -ESRCH) continue;
        if (!__atomic_compare_exchange_n(&g_xbuf[k].tid, &t, XB_BUSY, 0, __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE)) continue;
        sc(SYS_munmap, (long)g_xbuf[k].base, (long)g_xbuf[k].size, 0, 0, 0, 0);
        g_xbuf[k].base = 0;
        __atomic_store_n(&g_xbuf[k].tid, 0, __ATOMIC_RELEASE);
    }
}
// 領域を自分の持ち物として覚える。組の番号 (表が生きている組で一杯なら -1)
static int xbuf_hold(unsigned long base, unsigned long size) {
    int tid = (int)sc(SYS_gettid, 0, 0, 0, 0, 0, 0), tgid = (int)sc(SYS_getpid, 0, 0, 0, 0, 0, 0);
    for (int k = 0; k < XBUF_SLOTS; k++) {
        int cur = 0;
        if (!__atomic_compare_exchange_n(&g_xbuf[k].tid, &cur, XB_BUSY, 0, __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE)) continue;
        g_xbuf[k].tgid = tgid; g_xbuf[k].base = base; g_xbuf[k].size = size;
        __atomic_store_n(&g_xbuf[k].tid, tid, __ATOMIC_RELEASE);
        int hi = __atomic_load_n(&g_xbuf_hi, __ATOMIC_ACQUIRE);
        while (hi < k + 1 && !__atomic_compare_exchange_n(&g_xbuf_hi, &hi, k + 1, 0, __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE)) {}
        return k;
    }
    return -1;
}
// exec が失敗して戻ったとき: 自分で返して組を空ける
static void xbuf_drop(int k) {
    sc(SYS_munmap, (long)g_xbuf[k].base, (long)g_xbuf[k].size, 0, 0, 0, 0);
    g_xbuf[k].base = 0;
    __atomic_store_n(&g_xbuf[k].tid, 0, __ATOMIC_RELEASE);
}

static long exec_via_self(const char *path, char *const *argv, char *const *envp) {
    if (g_rlpend_mask) rlpend_apply();  // ほかのプロセスから頼まれた上限 (rlimit_other)
    if (is_self_exe(path)) path = g_prog;  // 自分自身を exec し直すプログラム向け
    if (streq(path, "/proc/self/fd/" EXEC_FD_STR)) z2_raw_svc(SYS_fcntl, EXEC_FD, 2 /* F_SETFD */, 0, 0, 0, 0);  // 起動し直しへ渡す
    char host[Z2P_MAX], old_root[Z2P_MAX];
    int switched = apply_rootfs_env(envp, old_root);  // 起動するプログラムも新しい rootfs から探す
    long xfd = -1;  // FUSE の中のファイル: 確かめのために中身を memfd へ (起動し直した z2k も同じことをする)
    long e = fz_exec_file(path, host, &xfd);
    if (e == 0) e = to_host(path, 1, host);
    if (e < 0) { if (switched) restore_rootfs(old_root); return e; }
    long pre = precheck_exec(host, path, argv ? argv[0] : 0, envp);
    if (xfd >= 0) sc(SYS_close, xfd, 0, 0, 0, 0, 0);
    if (pre < 0) { if (switched) restore_rootfs(old_root); return pre; }
    int setid = 0;  // 実行ファイルの setuid(1)・setgid(2) ビット (setgid はグループの実行ビットがあるときだけ。カーネルと同じ)
    if (g_fakeroot) {
        unsigned long st[Z2ST_WORDS];
        if (z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)host, (long)st, 0, 0, 0) == 0) {
            unsigned int m = z2st_mode(st);
            if (m & 04000) setid |= 1;
            if ((m & 02010) == 02010) setid |= 2;
        }
    }
    // vfork の子は親や別の vfork の子とメモリを共有する。argv とバインドの写しは exec ごとの領域に組む。
    // 引数の数は固定しない。本物の上限は引数と環境の合計の大きさ (ARG_MAX)。
    size_t ac = 0;
    while (argv && argv[ac]) ac++;
    size_t args_size = (ac + 3 * Z2P_MAX_BINDS + 9) * sizeof(long);
    size_t mapped_size = sizeof(struct z2p_ctx) + args_size;
    xbuf_reap();  // 先に起動した vfork の子が残した写しを返す
    long mapped = sc(SYS_mmap, 0, mapped_size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (mapped < 0) { if (switched) restore_rootfs(old_root); return mapped; }
    int xslot = xbuf_hold((unsigned long)mapped, mapped_size);
    if (xslot < 0) {  // 持ち主を覚えられない領域は親に残り続けるので使わない
        sc(SYS_munmap, mapped, mapped_size, 0, 0, 0, 0);
        if (switched) restore_rootfs(old_root);
        return -ENOMEM;
    }
    struct z2p_ctx *snapshot = (struct z2p_ctx *)mapped;
    mnt_exec_snapshot(snapshot);
    int nb = snapshot->nbinds;
    long *ab = (long *)(snapshot + 1);

    // [z2k, --reexec=<flags>, <rootfs か ->, <最初の rootfs か ->, <見かけの uid・gid か ->, <バインドの数>, (ホスト, ゲスト, 素通し)..., path (ゲスト), argv[0], argv[1], ...]
    char reexec[96], cred_arg[CRED_ARG_SIZE], nbinds_arg[8];
    memcpy(reexec, "--reexec=", 9);
    size_t fl = strlen(g_flags);
    memcpy(reexec + 9, g_flags, fl + 1);
    if (__atomic_load_n(&g_cg_freeze_filter, __ATOMIC_ACQUIRE)) { reexec[9 + fl++] = 'C'; reexec[9 + fl] = 0; }
    if (uts_carry_out()) { reexec[9 + fl++] = 'U'; reexec[9 + fl] = 0; }  // UTS の名前空間 (§ns)
    if (netns_carry_out()) { reexec[9 + fl++] = 'N'; reexec[9 + fl] = 0; }  // net の名前空間 (§vnet)
    if (ipcns_carry_out()) { reexec[9 + fl++] = 'I'; reexec[9 + fl] = 0; }  // IPC の名前空間 (§ns)
    int thr_root = fs_thread_has_root();
    if (mnt_carry_out()) {  // スレッド別の表も exec の引数から復元し、共有の表で上書きしない
        reexec[9 + fl++] = 'M';
        if (switched || thr_root || mnt_is_private()) reexec[9 + fl++] = 'P';
        reexec[9 + fl] = 0;
    }
    pid_carry_flags(reexec + 9, &fl);  // pid の名前空間 (§ns): "X"・"Y"
    nofile_to_arg(reexec + 9 + fl);  // 見せかけの fd の上限 (§nofile)
    size_t n = 0;
    ab[n++] = (long)g_self;
    ab[n++] = (long)reexec;
    ab[n++] = (long)(snapshot->root_len ? snapshot->root : "-");
    ab[n++] = (long)(g_default_root[0] ? g_default_root : "-");
    if (g_fakeroot) cred_to_arg(cred_arg, setid);
    ab[n++] = (long)(g_fakeroot ? cred_arg : "-");
    nbinds_arg[put_dec(nbinds_arg, (unsigned long)nb)] = 0;
    ab[n++] = (long)nbinds_arg;
    static const char *const kBindFl[] = { "0", "1", "2", "3", "4", "5", "6", "7" };  // 1 = 素通し・2 = 読み専用・4 = mount
    for (int i = 0; i < nb; i++) {
        const struct z2p_bind *bind = &snapshot->binds[i];
        ab[n++] = (long)bind->host;
        ab[n++] = (long)bind->guest;
        ab[n++] = (long)kBindFl[(bind->raw ? 1 : 0) | (bind->ro ? 2 : 0) | (bind->mnt ? 4 : 0)];
    }
    ab[n++] = (long)path;
    for (size_t i = 0; i < ac; i++) ab[n++] = (long)argv[i];
    if (!ac) ab[n++] = (long)path;  // argv が空なら argv[0] を補う
    ab[n] = 0;
    if (g_traceme) { sc(SYS_ptrace, 0 /* PTRACE_TRACEME */, 0, 0, 0, 0, 0); g_traceme = 0; }
    int carried = g_fuse_on && fz_carry_out();  // FUSE の fd の表を新しい z2k へ (§fuse)
    if (carried) { size_t rl = strlen(reexec); if (rl + 1 < sizeof(reexec)) { reexec[rl] = 'u'; reexec[rl + 1] = 0; } }
    cmdline_reopen_fds();  // exec の後も開いたままの cmdline の写しは、本物に開き直す (読む時点の中身になるように)
    rob_exit_all();  // 本物も exec で robust list を片付ける (§robust)
    if (thr_root) fs_thread_detach();  // 組を外す (vfork の子が親の表に組を残さないように)。⚠ args は写しの中を指すので写し自体は外さない
    long er = sc(SYS_execve, (long)g_self, (long)ab, (long)envp, 0, 0, 0);
    xbuf_drop(xslot);  // ここに戻るのは失敗したときだけ
    if (carried) sc(SYS_close, FUSE_CARRY_FD, 0, 0, 0, 0, 0);
    if (g_fuse_on) fz_carry_undo();
    if (switched) restore_rootfs(old_root);  // ここに戻るのは失敗したときだけ
    return er;
}

// パスを受け取る syscall の表。dirfd / path は引数の位置 (-1 = 無し、dirfd 無しは AT_FDCWD 扱い)
enum { F_NO, F_YES, F_ATFLAG, F_ATFOLLOW, F_OPEN, F_INOTIFY, F_OPEN2 };
struct pspec { short nr; signed char dirfd, path, flags, follow; };
static const struct pspec kPath[] = {
    { SYS_openat, 0, 1, 2, F_OPEN },        { 437 /* openat2 */, 0, 1, 2, F_OPEN2 },
    { SYS_newfstatat, 0, 1, 3, F_ATFLAG },  { SYS_statx, 0, 1, 2, F_ATFLAG },
    { SYS_faccessat, 0, 1, -1, F_YES },     { 439 /* faccessat2 */, 0, 1, 3, F_ATFLAG },
    { SYS_unlinkat, 0, 1, -1, F_NO },       { SYS_mkdirat, 0, 1, -1, F_NO },
    { SYS_mknodat, 0, 1, -1, F_NO },        { SYS_fchmodat, 0, 1, -1, F_YES },
    { 452 /* fchmodat2 */, 0, 1, 3, F_ATFLAG }, { SYS_fchownat, 0, 1, 4, F_ATFLAG },
    { SYS_utimensat, 0, 1, 3, F_ATFLAG },   { SYS_truncate, -1, 0, -1, F_YES },
    { SYS_chdir, -1, 0, -1, F_YES },        { SYS_statfs, -1, 0, -1, F_YES },
    { SYS_inotify_add_watch, -1, 1, 2, F_INOTIFY },
    { SYS_setxattr, -1, 0, -1, F_YES },     { SYS_lsetxattr, -1, 0, -1, F_NO },
    { SYS_getxattr, -1, 0, -1, F_YES },     { SYS_lgetxattr, -1, 0, -1, F_NO },
    { SYS_listxattr, -1, 0, -1, F_YES },    { SYS_llistxattr, -1, 0, -1, F_NO },
    { SYS_removexattr, -1, 0, -1, F_YES },  { SYS_lremovexattr, -1, 0, -1, F_NO },
    { SYS_symlinkat, 1, 2, -1, F_NO },      // (target, newdirfd, linkpath): target は書いたまま残す
    { SYS_readlinkat, 0, 1, -1, F_NO },
};
#define NPATH ((int)(sizeof(kPath) / sizeof(kPath[0])))

static int path_follow(const struct pspec *ps, const unsigned long long *r) {
    long fl = ps->flags >= 0 ? (long)r[ps->flags] : 0;
    switch (ps->follow) {
    case F_NO: return 0;
    case F_YES: return 1;
    case F_ATFLAG: return !(fl & AT_SYMLINK_NOFOLLOW);
    case F_ATFOLLOW: return (fl & AT_SYMLINK_FOLLOW) != 0;
    case F_OPEN: return !(fl & O_NOFOLLOW);
    case F_INOTIFY: return !(fl & 0x02000000 /* IN_DONT_FOLLOW */);
    case F_OPEN2: return !(fl && (*(const unsigned long long *)fl & O_NOFOLLOW));
    }
    return 1;
}

// 1 引数分を読み替える。読み替えない場合 (パスが空・NULL) は 0 を返して a はそのまま
// OverlayFS (§ovl・z2ovl.h): 書く前の準備。op は OV_*、post は本物を呼ぶ前後の始末
enum { OV_READ, OV_WRITE, OV_CREATE, OV_MKDIR, OV_DELETE, OV_RMDIR, OV_VIEW, OV_RENSRC, OV_RENDST };
struct ovl_post { int kind; long ret; char path[Z2P_MAX]; };  // kind: 0 無し・1 呼ばずに ret を答える・2 後で opaque・3 後で whiteout
static void ovl_post_done(const struct ovl_post *post, long ret);
static long ovl_put_whiteout(const char *p);
static long ovl_prepare(int op, const char *guest, char *host, long oflags, struct ovl_post *post);
// ---- 読み専用の mount (§ro・1.1.26) ----
// mount の MS_REMOUNT|MS_RDONLY (crun の --read-only・:ro の差し込み) で、その組に ro の印を付ける (z2ns.h の mnt_mount_do)。
// 書く操作のパスが、一番長く一致する組が ro の中なら本物を呼ばずに EROFS (本物と同じ)。下に別の mount (tmpfs など) が
// あればそちらが一番長く一致するので書ける。1.1.25 までは remount を受けるだけで何もせず、--read-only でも書けた。
// exist_ok: 作る操作 (mkdir・mknod・symlink・読むだけの O_CREAT) で、もうあるなら本物に任せる (EEXIST・普通に開ける)
// ⚠ fd で書く操作 (write・fchmod・ftruncate など) は見ない (読み専用にする前に書くために開いたもの)
static int z2p_any_ro(void) {
    const struct z2p_ctx *z = z2p_cur();  // 1 回だけ調べる (z2p_cur の ⚠)
    for (int i = 0; i < z->nbinds; i++) if (z->binds[i].ro) return 1;
    return 0;
}
static long ro_check(long dirfd, const char *p, int follow, int exist_ok) {
    if (!p || !p[0]) return 0;
    char hh[Z2P_MAX], gg[Z2P_MAX];
    if (z2p_resolve_at2(dirfd, p, follow, hh, gg) < 0) return 0;  // 読み替えられない: 本物の答えに任せる
    const struct z2p_bind *b = z2p_find_bind(gg);
    if (!b || !b->ro) return 0;
    if (exist_ok) {
        unsigned long st[Z2ST_WORDS];
        if (sc(SYS_newfstatat, AT_FDCWD, (long)hh, (long)st, AT_SYMLINK_NOFOLLOW, 0, 0) == 0) return 0;
    }
    return -EROFS;
}
static long xlat_arg_op(unsigned long long *a, int dirfd_i, int path_i, int follow, char *host, int op, long oflags, struct ovl_post *post) {
    const char *gp = (const char *)a[path_i];
    if (!gp || !gp[0]) return 0;  // AT_EMPTY_PATH や utimensat(fd, NULL) は fd の操作
    long dfd = dirfd_i >= 0 ? (long)(int)a[dirfd_i] : AT_FDCWD;
    char guest[Z2P_MAX];
    long e = z2p_resolve_at2(dfd, gp, follow, host, op ? guest : 0);
    if (e < 0) return e;
    if (op && (e = ovl_prepare(op, guest, host, oflags, post)) < 0) return e;
    a[path_i] = (unsigned long long)(uintptr_t)host;
    if (dirfd_i >= 0) a[dirfd_i] = (unsigned long long)AT_FDCWD;  // ホストの絶対パスにしたので dirfd は不要
    return 0;
}

// ---- 見かけの uid・gid (root の見せかけのとき。z2root の §cred と同じ規則) --------------------
// 実体は Android のアプリ uid のまま変えられないが、「set*id は何でも成功・get*id は常に 0」にすると、
// 権限を捨てたあと元へ戻せないことを確かめるプログラム (OpenSSH の sshd の認証前の処理) が
// 「戻せてしまった」と判断して自分から落ちる。そこで「いま誰として動いているか」を覚え、
// カーネルと同じ規則で set*id の成否と get*id の値を決める。変わるのは見え方だけ。
// プロセスで 1 つ持つ (libc は全スレッドに同じ set*id を呼ばせるので、2 回目以降は同じ値への変更になる)。
// fork ではメモリごと写り、exec では起動し直しの引数で引き継ぐ。
// ⚠ z2root と違い、ほかのプロセスの値は分からない (/proc/<pid>/status の Uid は自分の分だけ正しい)
#define CRED_KEEP 0xffffffffu  // set*id の引数 -1 (= その欄は変えない)
enum { CR_REAL, CR_EFF, CR_SAVED, CR_FS };
// capprm・capeff: 見かけの capability (全部あるか無いか)。カーネルの規則 (capabilities(7) の
// 「uid を変えたときの影響」) で減らす。setpriv や権限を落とすプログラムは、PR_SET_KEEPCAPS を立ててから
// uid を変え、残した控え (permitted) で gid・グループを変える。exec では持ち越さない (起動し直しで
// uid から決め直す。カーネルも KEEPCAPS を exec で消し、ファイルの capability が無ければ落とす)
// cap*: 見かけの capability のビットの組 (§cap・1.0.270。capget・capset・PR_CAPBSET_*・PR_CAP_AMBIENT の答え)。
// capprm・capeff はその「1 つでもあるか」(前からの判定に使う。cap_bools で組から決める)
#define CAP_FULL 0x1ffffffffffull  // CAP_LAST_CAP 40 まで
static struct { unsigned int uid[4], gid[4]; int ngroups; unsigned int groups[CRED_NGROUPS]; int capprm, capeff;
                unsigned long long cap_eff, cap_prm, cap_inh, cap_bnd, cap_amb; } g_cred = { {0}, {0}, 1, {0}, 1, 1, CAP_FULL, CAP_FULL, 0, CAP_FULL, 0 };
static int nofile_may_raise(void) { return g_fakeroot && (g_cred.cap_eff & (1ull << 24 /* CAP_SYS_RESOURCE */)); }
static void cap_bools(void) { g_cred.capprm = g_cred.cap_prm != 0; g_cred.capeff = g_cred.cap_eff != 0; }
static int g_cred_lock;
static int g_cred_keepcaps;  // 見かけの uid と同じくプロセスで共有する。exec で初期値に戻る

static int cred_has(const unsigned int *id, unsigned int v, int n) {
    for (int i = 0; i < n; i++) if (id[i] == v) return 1;
    return 0;
}
static int cred_is_setter(long nr) {
    return nr == SYS_setgid || nr == SYS_setuid || nr == SYS_setregid || nr == SYS_setreuid || nr == SYS_setresuid ||
           nr == SYS_setresgid || nr == SYS_setfsuid || nr == SYS_setfsgid || nr == SYS_setgroups;
}
static long cred_apply(long nr, const unsigned long long *r, unsigned int a, unsigned int b, unsigned int d, int priv, unsigned int *id);
static unsigned int g_cred_old_uid[3];
// uid を変えた後の capability (capabilities(7)): real・effective・saved のどれかが 0 だったのが全部 0 以外に
// なれば、KEEPCAPS が無ければ控えも今使える分も失う。実効 uid が 0 から 0 以外になれば今使える分を失い、
// 0 以外から 0 になれば控えから戻す。libc の setuid は別のスレッドでも走るので、KEEPCAPS も共有する
static void cred_caps_after_uid(void) {
    const unsigned int *o = g_cred_old_uid, *u = g_cred.uid;
    if (cred_has(o, 0, 3) && !cred_has(u, 0, 3)) {
        if (!__atomic_load_n(&g_cred_keepcaps, __ATOMIC_RELAXED)) g_cred.cap_prm = 0;
        g_cred.cap_eff = 0;
        g_cred.cap_amb = 0;
    }
    if (o[CR_EFF] == 0 && u[CR_EFF] != 0) g_cred.cap_eff = 0;
    else if (o[CR_EFF] != 0 && u[CR_EFF] == 0) g_cred.cap_eff = g_cred.cap_prm;
    cap_bools();
}
// set*id を見かけの値へ当て、戻り値 (0 か -errno。setfs*id は前の値) を返す
static long cred_set_locked(long nr, const unsigned long long *r) {
    memcpy(g_cred_old_uid, g_cred.uid, sizeof(g_cred_old_uid));
    unsigned int a = (unsigned int)r[0], b = (unsigned int)r[1], d = (unsigned int)r[2];
    // 変えてよいかは capability (CAP_SETUID・CAP_SETGID) で決まる。KEEPCAPS で uid を全部 0 以外にした後に
    // 控え (permitted) が残っているときも許す (1.0.239 で capset を捕まえていなかった頃からの緩さ。setpriv は
    // その後に capset で有効へ戻してから gid を変える)。seteuid で一時的に root をやめているだけ (saved が 0)
    // のときは、本物と同じく今使える分が無いので断る
    int isg = nr == SYS_setgid || nr == SYS_setregid || nr == SYS_setresgid || nr == SYS_setfsgid || nr == SYS_setgroups;
    unsigned long long bit = 1ull << (isg ? 6 /* CAP_SETGID */ : 7 /* CAP_SETUID */);
    int priv = (g_cred.cap_eff & bit) || ((g_cred.cap_prm & bit) && !cred_has(g_cred.uid, 0, 3));
    if (nr == SYS_setgroups) isg = 0;  // 下の id は使わない (グループの表を書く)
    unsigned int *id = isg ? g_cred.gid : g_cred.uid;
    long v = cred_apply(nr, r, a, b, d, priv, id);
    if (v == 0 && !isg && nr != SYS_setgroups) cred_caps_after_uid();
    return v;
}
static long cred_apply(long nr, const unsigned long long *r, unsigned int a, unsigned int b, unsigned int d, int priv, unsigned int *id) {
    switch (nr) {
    case SYS_setuid: case SYS_setgid:
        if (a == CRED_KEEP) return -EINVAL;
        if (priv) id[CR_REAL] = id[CR_SAVED] = a;
        else if (a != id[CR_REAL] && a != id[CR_SAVED]) return -EPERM;
        id[CR_EFF] = id[CR_FS] = a;
        return 0;
    case SYS_setreuid: case SYS_setregid: {
        if (!priv && ((a != CRED_KEEP && !cred_has(id, a, 2)) || (b != CRED_KEEP && !cred_has(id, b, 3)))) return -EPERM;
        unsigned int old_real = id[CR_REAL];
        if (a != CRED_KEEP) id[CR_REAL] = a;
        if (b != CRED_KEEP) id[CR_EFF] = b;
        if (a != CRED_KEEP || (b != CRED_KEEP && b != old_real)) id[CR_SAVED] = id[CR_EFF];
        id[CR_FS] = id[CR_EFF];
        return 0;
    }
    case SYS_setresuid: case SYS_setresgid:
        if (!priv && ((a != CRED_KEEP && !cred_has(id, a, 3)) || (b != CRED_KEEP && !cred_has(id, b, 3)) ||
                      (d != CRED_KEEP && !cred_has(id, d, 3)))) return -EPERM;
        if (a != CRED_KEEP) id[CR_REAL] = a;
        if (b != CRED_KEEP) id[CR_EFF] = b;
        if (d != CRED_KEEP) id[CR_SAVED] = d;
        id[CR_FS] = id[CR_EFF];
        return 0;
    case SYS_setfsuid: case SYS_setfsgid: {
        unsigned int old = id[CR_FS];
        if (a != CRED_KEEP && (priv || cred_has(id, a, 4))) id[CR_FS] = a;
        return (long)old;
    }
    case SYS_setgroups: {
        if (!priv) return -EPERM;
        if (a > 65536) return -EINVAL;  // NGROUPS_MAX
        int n = a > CRED_NGROUPS ? CRED_NGROUPS : (int)a;
        if (n > 0 && !r[1]) return -EFAULT;
        for (int i = 0; i < n; i++) g_cred.groups[i] = ((const unsigned int *)r[1])[i];
        g_cred.ngroups = n;
        return 0;
    }
    }
    return 0;
}
static int userns_sg_denied(void);  // §userns
static long cred_set(long nr, const unsigned long long *r) {
    if (nr == SYS_setgroups && userns_sg_denied()) return -EPERM;  // setgroups に deny を書いた user 名前空間
    while (__atomic_exchange_n(&g_cred_lock, 1, __ATOMIC_ACQUIRE)) {}
    long v = cred_set_locked(nr, r);
    __atomic_store_n(&g_cred_lock, 0, __ATOMIC_RELEASE);
    return v;
}

// ---- 見かけの capability (§cap・1.0.270。L1: 呼び出しが成功し、答えに矛盾がない) ----------------------
// root の見せかけのときだけ capget・capset・prctl の PR_CAPBSET_READ/DROP・PR_SET_SECUREBITS・PR_CAP_AMBIENT を受ける。
// 組は g_cred の cap_* (fork で写り、exec では bounding・継承・ambient を起動し直しの引数で渡して uid から決め直す)。
// ⚠ 見かけだけ: どの capability を持っていても、本物のカーネルの権限は Android のアプリのまま
static int remote_cred(long pid, __typeof__(g_cred) *out);  // 下の /proc の見せかけ
static int cap_words(unsigned int ver) { return ver == 0x19980330u ? 1 : (ver == 0x20071026u || ver == 0x20080522u) ? 2 : 0; }
static long cap_get(const unsigned long long *r) {
    unsigned int *hdr = (unsigned int *)r[0];  // { version, pid }
    if (!hdr) return -EFAULT;
    int n = cap_words(hdr[0]);
    if (!n) { hdr[0] = 0x20080522u; return r[1] ? -EINVAL : 0; }
    if (!r[1]) return 0;
    long pid = (int)hdr[1];
    if (pid < 0) return -EINVAL;
    if (pid > 0 && (pid = pid_r_of(pid)) < 0) return -ESRCH;  // pid の名前空間の中の番号 (§ns)
    unsigned long long e = g_cred.cap_eff, p = g_cred.cap_prm, i = g_cred.cap_inh;
    if (pid && pid != z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0)) {  // ほかのプロセス: z2k なら見かけの組を読む
        static __typeof__(g_cred) rc;
        static int lk;
        while (__atomic_exchange_n(&lk, 1, __ATOMIC_ACQUIRE)) {}
        int ok = remote_cred(pid, &rc);
        if (ok) { e = rc.cap_eff; p = rc.cap_prm; i = rc.cap_inh; }
        __atomic_store_n(&lk, 0, __ATOMIC_RELEASE);
        if (!ok) return z2_raw_svc(SYS_capget, (long)r[0], (long)r[1], 0, 0, 0, 0);
    }
    unsigned int *d = (unsigned int *)r[1];  // { effective, permitted, inheritable } × n
    for (int k = 0; k < n; k++) { d[k * 3] = (unsigned int)(e >> (32 * k)); d[k * 3 + 1] = (unsigned int)(p >> (32 * k)); d[k * 3 + 2] = (unsigned int)(i >> (32 * k)); }
    return 0;
}
static long cap_set(const unsigned long long *r) {
    const unsigned int *hdr = (const unsigned int *)r[0];
    if (!hdr || !r[1]) return -EFAULT;
    int n = cap_words(hdr[0]);
    if (!n) { *(unsigned int *)r[0] = 0x20080522u; return -EINVAL; }
    long pid = (int)hdr[1];
    if (pid > 0) pid = pid_r_of(pid);
    if (pid && pid != z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0)) return -EPERM;  // 本物も自分にしか付けられない
    const unsigned int *d = (const unsigned int *)r[1];
    unsigned long long e = 0, p = 0, i = 0;
    for (int k = 0; k < n; k++) { e |= (unsigned long long)d[k * 3] << (32 * k); p |= (unsigned long long)d[k * 3 + 1] << (32 * k); i |= (unsigned long long)d[k * 3 + 2] << (32 * k); }
    e &= CAP_FULL; p &= CAP_FULL; i &= CAP_FULL;
    while (__atomic_exchange_n(&g_cred_lock, 1, __ATOMIC_ACQUIRE)) {}
    long ret = 0;
    unsigned long long inh_ok = g_cred.cap_inh | ((g_cred.cap_eff & (1ull << 8 /* CAP_SETPCAP */)) ? g_cred.cap_bnd : g_cred.cap_prm);
    if ((p & ~g_cred.cap_prm) || (e & ~p) || (i & ~inh_ok)) ret = -EPERM;  // capabilities(7) の capset の規則
    else {
        g_cred.cap_eff = e; g_cred.cap_prm = p; g_cred.cap_inh = i;
        g_cred.cap_amb &= p & i;
        cap_bools();
    }
    __atomic_store_n(&g_cred_lock, 0, __ATOMIC_RELEASE);
    return ret;
}
// PR_SET_DUMPABLE の見かけの値。本物は変えない: Android の /proc は hidepid=invisible で、dumpable 0 の
// プロセスは同じ uid からも /proc/<pid> が消える (crun は create の後に /proc/<pid>/stat の開始時刻で生きているか
// 確かめるが、本物の root は CAP_SYS_PTRACE で見える)。exec で 1 に戻るのは z2k の起動し直しの初めの値で同じ
static int g_dumpable = 1;
// prctl の capability の操作。受け持ったら 1
static int cap_prctl(const unsigned long long *r, long *ret) {
    long op = (long)r[0];
    unsigned long a = (unsigned long)r[1], c = (unsigned long)r[2];
    unsigned long long setpcap = g_cred.cap_eff & (1ull << 8);
    switch (op) {
    case 3: *ret = g_dumpable; return 1;  // PR_GET_DUMPABLE
    case 4:  // PR_SET_DUMPABLE
        if (a > 1) { *ret = -EINVAL; return 1; }
        g_dumpable = (int)a; *ret = 0; return 1;
    case 7:  // PR_GET_KEEPCAPS
        *ret = __atomic_load_n(&g_cred_keepcaps, __ATOMIC_RELAXED);
        return 1;
    case 8:  // PR_SET_KEEPCAPS
        if (a > 1) { *ret = -EINVAL; return 1; }
        __atomic_store_n(&g_cred_keepcaps, (int)a, __ATOMIC_RELAXED);
        *ret = 0;
        return 1;
    case 23: *ret = a > 40 ? -EINVAL : (long)((g_cred.cap_bnd >> a) & 1); return 1;  // PR_CAPBSET_READ
    case 24:  // PR_CAPBSET_DROP
        if (a > 40) { *ret = -EINVAL; return 1; }
        if (!setpcap) { *ret = -EPERM; return 1; }
        g_cred.cap_bnd &= ~(1ull << a);
        *ret = 0; return 1;
    case 28: *ret = setpcap ? 0 : -EPERM; return 1;  // PR_SET_SECUREBITS (⚠ 覚えない。PR_GET_SECUREBITS は本物の 0)
    case 47:  // PR_CAP_AMBIENT (a = 操作, c = capability)
        if (a == 4 /* CLEAR_ALL */) { g_cred.cap_amb = 0; *ret = 0; return 1; }
        if (c > 40 || a < 1 || a > 3) { *ret = -EINVAL; return 1; }
        if (a == 1) { *ret = (long)((g_cred.cap_amb >> c) & 1); return 1; }  // IS_SET
        if (a == 2) {  // RAISE: 許可と継承の両方にあるものだけ
            if (!(((g_cred.cap_prm & g_cred.cap_inh) >> c) & 1)) { *ret = -EPERM; return 1; }
            g_cred.cap_amb |= 1ull << c;
        } else g_cred.cap_amb &= ~(1ull << c);  // LOWER
        *ret = 0; return 1;
    }
    return 0;
}

// 起動し直しの引数: "u0,u1,u2,u3,g0,g1,g2,g3,<グループの数>,<グループ>..." (setid は exec するファイルの
// setuid(1)・setgid(2) ビット。成功した exec と同じく、saved・fs を実効の値にそろえる)
static void cred_to_arg(char *out, int setid) {
    unsigned int u[4], g[4];
    memcpy(u, g_cred.uid, sizeof(u)); memcpy(g, g_cred.gid, sizeof(g));
    if (setid & 1) u[CR_EFF] = 0;  // ファイルの持ち主はすべて root に見せているので 0
    if (setid & 2) g[CR_EFF] = 0;
    u[CR_SAVED] = u[CR_FS] = u[CR_EFF];
    g[CR_SAVED] = g[CR_FS] = g[CR_EFF];
    size_t o = 0;
    for (int i = 0; i < 4; i++) { o += put_dec(out + o, u[i]); out[o++] = ','; }
    for (int i = 0; i < 4; i++) { o += put_dec(out + o, g[i]); out[o++] = ','; }
    int ngroups = g_cred.ngroups;
    o += put_dec(out + o, (unsigned long)ngroups);
    for (int i = 0; i < ngroups; i++) { out[o++] = ','; o += put_dec(out + o, g_cred.groups[i]); }
    // capability の bounding・継承・ambient (§cap。exec の後の組はこれと uid から決め直す)
    out[o++] = ','; o += put_dec(out + o, g_cred.cap_bnd);
    out[o++] = ','; o += put_dec(out + o, g_cred.cap_inh);
    out[o++] = ','; o += put_dec(out + o, g_cred.cap_amb);
    out[o] = 0;
    userns_to_arg(out + o);  // user 名前空間 (§userns)
}
static void cred_from_arg(const char *s) {
    unsigned long v[8 + 1 + CRED_NGROUPS + 3];
    int n = 0;
    while (*s && n < (int)(sizeof(v) / sizeof(v[0]))) {
        unsigned long x = 0;
        while (*s >= '0' && *s <= '9') x = x * 10 + (unsigned long)(*s++ - '0');
        v[n++] = x;
        if (*s == ',') s++; else break;
    }
    if (n < 9) return;
    for (int i = 0; i < 4; i++) { g_cred.uid[i] = (unsigned int)v[i]; g_cred.gid[i] = (unsigned int)v[4 + i]; }
    int ng = (int)v[8];
    if (ng > CRED_NGROUPS) ng = CRED_NGROUPS;
    if (ng > n - 9) ng = n - 9;
    for (int i = 0; i < ng; i++) g_cred.groups[i] = (unsigned int)v[9 + i];
    g_cred.ngroups = ng;
    if (n >= 9 + ng + 3) { g_cred.cap_bnd = v[9 + ng] & CAP_FULL; g_cred.cap_inh = v[10 + ng] & CAP_FULL; g_cred.cap_amb = v[11 + ng] & CAP_FULL; }
    // exec の後は uid から決め直す (capabilities(7)。ファイルの capability は無いものとして):
    // root なら許可 = 継承 | bounding | ambient・有効 = 実効 uid が 0 なら許可。ほかは ambient だけ
    if (cred_has(g_cred.uid, 0, 3)) {
        g_cred.cap_prm = (g_cred.cap_inh | g_cred.cap_bnd | g_cred.cap_amb) & CAP_FULL;
        g_cred.cap_eff = g_cred.uid[CR_EFF] == 0 ? g_cred.cap_prm : g_cred.cap_amb;
    } else {
        g_cred.cap_prm = g_cred.cap_eff = g_cred.cap_amb;
    }
    cap_bools();
    const char *w = s;
    while (*w && *w != ';') w++;
    if (*w == ';' && w[1] == 'W') userns_from_arg(w + 2);
}

// ---- §userns: user 名前空間 (段階 4・L1。root の見せかけのときだけ) --------------------------------------
// unshare(CLONE_NEWUSER)・clone(CLONE_NEWUSER) は権限なしで成功させる (本物と同じ)。中では capability を全部持ち、
// uid・gid は対応が書かれるまで 65534 (overflowuid)。/proc/self/uid_map・gid_map・setgroups へ書いた中身は、
// 開いたときに渡した memfd の写し (見えない番号 980〜) から、次に処理役へ入ったときか exec の前に読んで当てる
// (util-linux の unshare -r は setgroups に deny・uid_map と gid_map に「0 <外の id> 1」を書いてから exec する)。
// 当てると、外の実効 uid・gid に当たる中の番号が見かけの uid・gid になる (多くは 0)。読むと覚えた対応を返す。
// 入れ子 (中でもう一度 unshare -U) は、そのときの見かけの id を外の id として同じ扱い。
// ⚠ L1: ファイルの持ち主の見え方は root の見せかけのまま (本物の uid のファイルは 0)。対応に無い外の id を
//   65534 に見せること・ほかのプロセスの uid_map を書くこと (newuidmap・crun の userns) はまだ
#define USERNS_MAP 96
static struct {
    int on;                              // user 名前空間の中
    unsigned int ou, og;                 // 入ったときの見かけの実効 uid・gid (外の id)
    int sg_deny;                         // setgroups に deny を書いた
    char umap[USERNS_MAP], gmap[USERNS_MAP];  // 書かれた対応 ("中 外 数\n"…。空 = まだ)
    int pend[3];                         // 書き込み待ちの memfd の写し (uid_map・gid_map・setgroups。0 = 無し)
} g_userns;
static int g_userns_pend;  // pend のどれかがある
static int userns_sg_denied(void) { userns_apply(); return g_userns.on && g_userns.sg_deny; }
static int g_userns_lock;

// 外の id を中の番号に。対応に無ければ 65534
static unsigned int userns_inner(const char *map, unsigned int out) {
    const char *s = map;
    while (*s) {
        unsigned long v[3];
        for (int i = 0; i < 3; i++) {
            while (*s == ' ' || *s == '\t') s++;
            unsigned long x = 0;
            while (*s >= '0' && *s <= '9') x = x * 10 + (unsigned long)(*s++ - '0');
            v[i] = x;
        }
        if (out >= v[1] && out - v[1] < v[2]) return (unsigned int)(v[0] + (out - v[1]));
        while (*s && *s != '\n') s++;
        if (*s) s++;
    }
    return 65534;
}
// 書かれた対応の中身を確かめて写す (数字 3 つずつの行。数は 1 以上)。0 か -EINVAL
static int userns_take_map(char *dst, const char *src, long n) {
    char out[USERNS_MAP];
    size_t o = 0;
    int lines = 0;
    long i = 0;
    while (i < n) {
        unsigned long v[3];
        for (int k = 0; k < 3; k++) {
            while (i < n && (src[i] == ' ' || src[i] == '\t')) i++;
            if (i >= n || src[i] < '0' || src[i] > '9') return -EINVAL;
            unsigned long x = 0;
            while (i < n && src[i] >= '0' && src[i] <= '9') x = x * 10 + (unsigned long)(src[i++] - '0');
            v[k] = x;
        }
        while (i < n && (src[i] == ' ' || src[i] == '\t')) i++;
        if (i < n && src[i] != '\n') return -EINVAL;
        if (i < n) i++;
        if (!v[2] || lines >= 5) return -EINVAL;
        char ln[72];
        size_t l = 0;
        for (int k = 0; k < 3; k++) { if (k) ln[l++] = ' '; l += put_dec(ln + l, v[k]); }
        ln[l++] = '\n';
        if (o + l + 1 > sizeof(out)) return -EINVAL;
        memcpy(out + o, ln, l); o += l;
        lines++;
    }
    if (!lines) return -EINVAL;
    out[o] = 0;
    memcpy(dst, out, o + 1);
    return 0;
}
// 書き込み待ちの memfd を読んで当てる (処理役の入口・exec の前)
static void userns_apply(void) {
    if (!__atomic_load_n(&g_userns_pend, __ATOMIC_ACQUIRE)) return;
    while (__atomic_exchange_n(&g_userns_lock, 1, __ATOMIC_ACQUIRE)) {}
    for (int k = 0; k < 3; k++) {
        int fd = g_userns.pend[k];
        if (!fd) continue;
        char b[USERNS_MAP + 32];
        long n = z2_raw_svc(SYS_pread64, fd, (long)b, sizeof(b) - 1, 0, 0, 0);
        if (n <= 0) continue;  // まだ書かれていない (書いた後で見に来る)
        b[n] = 0;
        z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
        g_userns.pend[k] = 0;
        if (k == 2) { g_userns.sg_deny = startswith(b, "deny"); continue; }
        char *dst = k == 0 ? g_userns.umap : g_userns.gmap;
        if (dst[0] || userns_take_map(dst, b, n) < 0) continue;  // 2 回目は本物も断る (EPERM)
        unsigned int in = userns_inner(dst, k == 0 ? g_userns.ou : g_userns.og);
        unsigned int *id = k == 0 ? g_cred.uid : g_cred.gid;
        for (int i = 0; i < 4; i++) id[i] = in;
        if (k == 1 && g_userns.sg_deny) g_cred.ngroups = 0;
    }
    g_userns_pend = g_userns.pend[0] || g_userns.pend[1] || g_userns.pend[2];
    __atomic_store_n(&g_userns_lock, 0, __ATOMIC_RELEASE);
}
// 新しい user 名前空間に入る (unshare と clone の子)
static long userns_new(void) {
    if (!g_fakeroot) return -EPERM;
    userns_apply();
    for (int k = 0; k < 3; k++) if (g_userns.pend[k]) { z2_raw_svc(SYS_close, g_userns.pend[k], 0, 0, 0, 0, 0); g_userns.pend[k] = 0; }
    g_userns_pend = 0;
    g_userns.on = 1;
    g_userns.ou = g_cred.uid[CR_EFF];
    g_userns.og = g_cred.gid[CR_EFF];
    g_userns.sg_deny = 0;
    g_userns.umap[0] = g_userns.gmap[0] = 0;
    for (int i = 0; i < 4; i++) g_cred.uid[i] = g_cred.gid[i] = 65534;
    g_cred.cap_eff = g_cred.cap_prm = g_cred.cap_bnd = CAP_FULL;  // 新しい名前空間の中では全部持つ
    g_cred.cap_inh = g_cred.cap_amb = 0;
    cap_bools();
    return 0;
}
// /proc/self/{uid_map,gid_map,setgroups} (自分の pid の /proc/<pid>/ も)。h はホストのパス。受け持ったら 1
static int userns_proc_open(const char *h, long flags, long *ret) {
    if (!g_userns.on || !startswith(h, "/proc/")) return 0;
    const char *q = h + 6;
    if (startswith(q, "self/")) q += 5;
    else if (startswith(q, "thread-self/")) q += 12;
    else {
        long v = 0;
        const char *s = q;
        while (*q >= '0' && *q <= '9') v = v * 10 + (*q++ - '0');
        if (q == s || *q++ != '/' || v != z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0)) return 0;
    }
    int k = streq(q, "uid_map") ? 0 : streq(q, "gid_map") ? 1 : streq(q, "setgroups") ? 2 : -1;
    if (k < 0) return 0;
    userns_apply();
    long mfd = z2_raw_svc(SYS_memfd_create, (long)"z2k-userns", (flags & O_CLOEXEC) ? 1 : 0, 0, 0, 0, 0);
    if (mfd < 0) { *ret = mfd; return 1; }
    if ((flags & O_ACCMODE) == O_RDONLY) {  // 読む: 覚えた対応 (本物と同じ幅の欄)
        char out[256];
        size_t o = 0;
        if (k == 2) o = put_str_raw(out, g_userns.sg_deny ? "deny\n" : "allow\n");
        else {
            const char *s = k == 0 ? g_userns.umap : g_userns.gmap;
            while (*s) {
                for (int i = 0; i < 3; i++) {
                    while (*s == ' ') s++;
                    const char *b = s;
                    while (*s >= '0' && *s <= '9') s++;
                    size_t l = (size_t)(s - b);
                    for (size_t p = l; p < 10; p++) out[o++] = ' ';  // 幅 10 に右寄せ (欄の間は空白 1 つ)
                    memcpy(out + o, b, l); o += l;
                    if (i < 2) out[o++] = ' ';
                }
                while (*s && *s != '\n') s++;
                if (*s) s++;
                out[o++] = '\n';
            }
        }
        z2_raw_svc(SYS_write, mfd, (long)out, (long)o, 0, 0, 0);
        z2_raw_svc(SYS_lseek, mfd, 0, 0, 0, 0, 0);
        *ret = mfd;
        return 1;
    }
    // 書く: 写しを見えない番号に置いて、書かれた後で読む
    if ((k == 0 && g_userns.umap[0]) || (k == 1 && g_userns.gmap[0])) { z2_raw_svc(SYS_close, mfd, 0, 0, 0, 0, 0); *ret = -EPERM; return 1; }
    if (k == 1 && !g_userns.sg_deny && g_userns.og != 0 && !g_userns.pend[2]) {
        // 本物は、setgroups を deny にする前の gid_map を、外が root でなければ断る (EPERM)。ここも同じ
        z2_raw_svc(SYS_close, mfd, 0, 0, 0, 0, 0); *ret = -EPERM; return 1;
    }
    long cp = z2_raw_svc(SYS_fcntl, mfd, 1030 /* F_DUPFD_CLOEXEC */, 980, 0, 0, 0);
    if (cp < 0) { z2_raw_svc(SYS_close, mfd, 0, 0, 0, 0, 0); *ret = cp; return 1; }
    while (__atomic_exchange_n(&g_userns_lock, 1, __ATOMIC_ACQUIRE)) {}
    if (g_userns.pend[k]) z2_raw_svc(SYS_close, g_userns.pend[k], 0, 0, 0, 0, 0);
    g_userns.pend[k] = (int)cp;
    __atomic_store_n(&g_userns_pend, 1, __ATOMIC_RELEASE);
    __atomic_store_n(&g_userns_lock, 0, __ATOMIC_RELEASE);
    *ret = mfd;
    return 1;
}
// 起動し直しの引数 (cred の後ろの ";W…"): on,ou,og,sg_deny,umap,gmap (対応の空白は '.'・改行は '/')
static size_t userns_to_arg(char *o) {
    if (!g_userns.on) return 0;
    userns_apply();
    size_t n = put_str_raw(o, ";W1,");
    n += put_dec(o + n, g_userns.ou); o[n++] = ',';
    n += put_dec(o + n, g_userns.og); o[n++] = ',';
    o[n++] = g_userns.sg_deny ? '1' : '0'; o[n++] = ',';
    for (int k = 0; k < 2; k++) {
        for (const char *s = k ? g_userns.gmap : g_userns.umap; *s; s++) o[n++] = *s == ' ' ? '.' : *s == '\n' ? '/' : *s;
        if (!k) o[n++] = ',';
    }
    o[n] = 0;
    return n;
}
static void userns_from_arg(const char *s) {
    if (*s++ != '1' || *s++ != ',') return;
    unsigned long v[2] = { 0, 0 };
    for (int i = 0; i < 2; i++) { while (*s >= '0' && *s <= '9') v[i] = v[i] * 10 + (unsigned long)(*s++ - '0'); if (*s++ != ',') return; }
    g_userns.on = 1;
    g_userns.ou = (unsigned int)v[0];
    g_userns.og = (unsigned int)v[1];
    g_userns.sg_deny = *s == '1';
    if (*s) s++;
    if (*s == ',') s++;
    for (int k = 0; k < 2; k++) {
        char *d = k ? g_userns.gmap : g_userns.umap;
        size_t n = 0;
        while (*s && *s != ',' && n < USERNS_MAP - 1) { d[n++] = *s == '.' ? ' ' : *s == '/' ? '\n' : *s; s++; }
        d[n] = 0;
        if (*s == ',') s++;
    }
}

// ---- /proc の見せかけ (root の見せかけのとき) ---------------------------------------------
// /proc/<pid>/status の Uid・Gid の行 (本物の uid・gid → 0) と Cap{Prm,Eff,Bnd} (全部あり)、
// /proc/<pid>/loginuid (→ 0) を書き換えた写しを memfd で返す。ps は uid を status から読み、
// PAM (su・sudo) は loginuid を読む。z2root と同じ。
static int proc_fake_kind(const char *g) {
    if (!startswith(g, "/proc/")) return 0;
    const char *q = g + 6;
    // /proc/<self|thread-self|数字>/[task/<数字>/]status|loginuid
    if (startswith(q, "self/")) q += 5;
    else if (startswith(q, "thread-self/")) q += 12;
    else { if (*q < '0' || *q > '9') return 0; while (*q >= '0' && *q <= '9') q++; if (*q++ != '/') return 0; }
    if (startswith(q, "task/")) { q += 5; if (*q < '0' || *q > '9') return 0; while (*q >= '0' && *q <= '9') q++; if (*q++ != '/') return 0; }
    if (streq(q, "status")) return 1;
    if (streq(q, "loginuid")) return 2;
    return 0;
}

static size_t put_dec(char *o, unsigned long v) {
    char d[24]; int k = 0;
    do { d[k++] = (char)('0' + v % 10); v /= 10; } while (v);
    size_t n = 0;
    while (k) o[n++] = d[--k];
    return n;
}

// memfd_create の fd は必ず O_RDWR。dup や F_SETFL ではアクセスモードを変えられず、
// 読み取り専用の fd だけを受け取るプロセス間通信で拒まれる。書き込み用の fd は
// 成否を問わずここで閉じる。内部のリンクをたどるので O_NOFOLLOW は引き継がない。
static long proc_readonly_fd(long mfd, long flags) {
    char path[48];
    size_t n = put_str_raw(path, "/proc/self/fd/");
    path[n + put_dec(path + n, (unsigned long)mfd)] = 0;
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)path,
                         O_RDONLY | (flags & (O_CLOEXEC | 04000 /* O_NONBLOCK */)), 0, 0, 0);
    // 開き直せない Android では、読み書きの fd でも中身を見せる方を選ぶ (返さないと本物の値が見えてしまう)
    if (fd == -EACCES) fd = memfd_reopen(path, flags & O_CLOEXEC);
    z2_raw_svc(SYS_close, mfd, 0, 0, 0, 0, 0);
    return fd;
}

// 成功ならその fd (>= 0)、作れなければ負の値 (呼んだ側は本物を開く)
static int g_proc_lock;
// ほかのプロセスの見かけの uid・gid・グループ・capability (§cred)。相手も z2k で root の見せかけなら、
// z2k はどのプロセスでも同じ番地に置かれるので、相手の g_cred を process_vm_readv で読む (gdb 向けの
// g_info と同じ)。読めた (同じアプリの uid・相手が z2k で読み込み済み・root の見せかけ) なら 1。
// ⚠ 相手が鍵を持って書き換えている途中なら、途中の値を読むことがある (表示だけなので鍵は取らない)
static int remote_cred(long pid, __typeof__(g_cred) *out) {
    struct { unsigned long magic; long loaded; } hd;
    int fr = 0;
    struct { void *b; unsigned long l; } lo[3] = { { &hd, sizeof(hd) }, { out, sizeof(*out) }, { &fr, sizeof(fr) } },
                                         re[3] = { { &g_info, sizeof(hd) }, { &g_cred, sizeof(*out) }, { &g_fakeroot, sizeof(fr) } };
    long n = z2_raw_svc(SYS_process_vm_readv, pid, (long)lo, 3, (long)re, 3, 0);
    return n == (long)(sizeof(hd) + sizeof(*out) + sizeof(fr)) && hd.magic == Z2K_INFO_MAGIC && hd.loaded == 1 && fr &&
           out->ngroups >= 0 && out->ngroups <= CRED_NGROUPS;
}
static long proc_fake_open_locked(const char *host, int kind, long flags);
static long proc_fake_open(const char *host, int kind, long flags) {
    // 作業領域は 1 つなので、スレッドどうしは鍵で順番に。同じスレッドの入れ子は起きない
    // (このあいだ捕まる syscall を呼ばないので、処理役に入り直さない)
    while (__atomic_exchange_n(&g_proc_lock, 1, __ATOMIC_ACQUIRE)) {}
    long r = proc_fake_open_locked(host, kind, flags);
    __atomic_store_n(&g_proc_lock, 0, __ATOMIC_RELEASE);
    return r;
}
static long proc_fake_open_locked(const char *host, int kind, long flags) {
    static char in[16384], out[16384];
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)host, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    if (fd < 0) return fd;
    long n = 0, k;
    while (n < (long)sizeof(in) - 1 && (k = z2_raw_svc(SYS_read, fd, (long)(in + n), (long)(sizeof(in) - 1 - n), 0, 0, 0)) > 0) n += k;
    z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    in[n] = 0;
    size_t o = 0;
    // 自分のプロセスなら見かけの uid・gid (§cred) をそのまま出す。ほかのプロセスも z2k なら、その
    // 見かけの値を読んで出す (remote_cred)。読めなければ本物の値を 0 に替えるだけ
    int self = 0;
    static __typeof__(g_cred) rcred;  // 鍵 (g_proc_lock) の中でだけ使う
    const __typeof__(g_cred) *cr = &g_cred;
    {
        const char *q = host + 6;
        if (startswith(q, "self/") || startswith(q, "thread-self/")) self = 1;
        else {
            long v = 0;
            while (*q >= '0' && *q <= '9') v = v * 10 + (*q++ - '0');
            self = v == z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
            if (!self && v > 0 && remote_cred(v, &rcred)) { cr = &rcred; self = 1; }
        }
    }
    if (kind == 2) {
        out[o++] = '0';
    } else {
        for (char *line = in; *line;) {
            char *eol = line;
            while (*eol && *eol != '\n') eol++;
            size_t ll = (size_t)(eol - line);
            int is_uid = startswith(line, "Uid:"), is_gid = startswith(line, "Gid:");
            if (self && (is_uid || is_gid) && o + 64 < sizeof(out)) {
                const unsigned int *id = is_uid ? cr->uid : cr->gid;
                memcpy(out + o, line, 4); o += 4;
                for (int i = 0; i < 4; i++) { out[o++] = '\t'; o += put_dec(out + o, id[i]); }
            } else if (self && startswith(line, "Groups:") && o + 16 + (size_t)cr->ngroups * 11 < sizeof(out)) {
                memcpy(out + o, "Groups:\t", 8); o += 8;
                for (int i = 0; i < cr->ngroups; i++) { o += put_dec(out + o, cr->groups[i]); out[o++] = ' '; }
            } else if (self && (startswith(line, "CapPrm:") || startswith(line, "CapEff:") || startswith(line, "CapInh:") ||
                                startswith(line, "CapBnd:") || startswith(line, "CapAmb:")) && o + 32 < sizeof(out)) {
                // 見かけの capability (§cap の組)
                unsigned long long v = line[3] == 'P' ? cr->cap_prm : line[3] == 'E' ? cr->cap_eff : line[3] == 'I' ? cr->cap_inh :
                                       line[3] == 'B' ? cr->cap_bnd : cr->cap_amb;
                memcpy(out + o, line, 7); o += 7;
                out[o++] = '\t';
                for (int sh = 60; sh >= 0; sh -= 4) out[o++] = "0123456789abcdef"[(v >> sh) & 15];
            } else if ((is_uid || is_gid) && o + 64 < sizeof(out)) {
                // "Uid:\t1000\t1000\t1000\t1000": 本物の値だけ 0 に
                unsigned long real = (unsigned long)(is_uid ? g_real_uid : g_real_gid);
                memcpy(out + o, line, 4); o += 4;
                const char *q = line + 4;
                while (q < eol) {
                    while (q < eol && (*q == '\t' || *q == ' ')) out[o++] = *q++;
                    unsigned long v = 0; int digits = 0;
                    while (q < eol && *q >= '0' && *q <= '9') { v = v * 10 + (unsigned long)(*q++ - '0'); digits = 1; }
                    if (digits) o += put_dec(out + o, v == real ? 0 : v);
                    else if (q < eol) out[o++] = *q++;
                }
            } else if ((startswith(line, "CapPrm:") || startswith(line, "CapEff:") || startswith(line, "CapBnd:")) && o + 32 < sizeof(out)) {
                memcpy(out + o, line, 7); o += 7;
                const char *full = "\t000001ffffffffff";
                size_t fl = strlen(full);
                memcpy(out + o, full, fl); o += fl;
            } else if (o + ll < sizeof(out)) {
                memcpy(out + o, line, ll); o += ll;
            }
            if (*eol && o + 1 < sizeof(out)) out[o++] = '\n';
            line = *eol ? eol + 1 : eol;
        }
    }
    if (kind == 2 && n > 0 && in[n - 1] == '\n') out[o++] = '\n';
    long mfd = z2_raw_svc(SYS_memfd_create, (long)"z2k-proc", 1 /* MFD_CLOEXEC */, 0, 0, 0, 0);
    if (mfd < 0) return mfd;
    for (size_t w = 0; w < o;) {
        long r = z2_raw_svc(SYS_write, mfd, (long)(out + w), (long)(o - w), 0, 0, 0);
        if (r <= 0) { z2_raw_svc(SYS_close, mfd, 0, 0, 0, 0, 0); return -EIO; }
        w += (size_t)r;
    }
    return proc_readonly_fd(mfd, flags);
}

// ---- ハードリンクの代用 (--link2symlink。z2root と同じ形) ------------------------------------
// Android はアプリの領域でハードリンクを拒否する。z2root (0.8.47 以降) と同じく、old を new へ
// コピーして成功にする。new は独立した実ファイルになるので、old を後で消しても残る
// (git はオブジェクトを一時ファイルに書き、リンクで正式な名前を付けてから一時ファイルを消す。
//  new を old へのシンボリックリンクにすると、そこで指す先が無くなり「is not a valid object」になる)。
// new が既にあれば EEXIST (本物と同じ)。old がシンボリックリンクで、たどらないときはリンクを写す。
static long dac_mk(long nr, long a0, long a1, long a2, long a3, const char *h);
static int dac_root(void);
static long link_copy(const char *hold, const char *hnew, int follow) {
    unsigned long st[Z2ST_WORDS];  // struct stat (並びは CPU で違う。z2arch.h)
    long e = z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)hold, (long)st, follow ? 0 : AT_SYMLINK_NOFOLLOW, 0, 0);
    if (e < 0) return e;
    unsigned int mode = z2st_mode(st);
    if ((mode & 0170000) == 0040000) return -EPERM;  // フォルダにはハードリンクを張れない
    if ((mode & 0170000) == 0120000) {
        char lk[Z2P_MAX];
        long n = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)hold, (long)lk, sizeof(lk) - 1, 0, 0);
        if (n < 0) return n;
        lk[n] = 0;
        return dac_root() ? dac_mk(SYS_symlinkat, (long)lk, AT_FDCWD, (long)hnew, 0, hnew) : z2_raw_svc(SYS_symlinkat, (long)lk, AT_FDCWD, (long)hnew, 0, 0, 0);
    }
    long in = z2_raw_svc(SYS_openat, AT_FDCWD, (long)hold, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    if (in < 0) return in;
    // 先の親フォルダが書けない権限でも、root の見せかけなら作る (プログラム自身の作成は §dac の再試行で通っていたが、この代わりには
    // 無く、openSUSE の層の展開が最初のハードリンク (pkill → pgrep) で「permission denied」になった・1.1.15)
    long out = dac_root() ? dac_mk(SYS_openat, AT_FDCWD, (long)hnew, O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, (long)(mode & 07777), hnew)
                          : z2_raw_svc(SYS_openat, AT_FDCWD, (long)hnew, O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, (long)(mode & 07777), 0, 0);
    if (out < 0) { z2_raw_svc(SYS_close, in, 0, 0, 0, 0, 0); return out; }
    z2_raw_svc(SYS_fchmod, out, (long)(mode & 07777), 0, 0, 0, 0);  // ハードリンクは元と同じ権限 (作るときは umask が効く・1.1.15)
    long r = 0;
    for (;;) {
        long k = z2_raw_svc(SYS_sendfile, out, in, 0, 1L << 30, 0, 0);
        if (k > 0) continue;
        if (k == 0) break;
        if (k == -EINTR) continue;
        if (k == -EINVAL || k == -ENOSYS) {  // sendfile が使えない相手: read / write で
            char buf[16384];  // スタックに置く (スレッドごとに別)。処理役のスタックは 128KB
            for (;;) {
                long m = z2_raw_svc(SYS_read, in, (long)buf, sizeof(buf), 0, 0, 0);
                if (m == -EINTR) continue;
                if (m <= 0) { r = m; break; }
                for (long w = 0; w < m;) {
                    long x = z2_raw_svc(SYS_write, out, (long)(buf + w), m - w, 0, 0, 0);
                    if (x == -EINTR) continue;
                    if (x <= 0) { r = x ? x : -EIO; break; }
                    w += x;
                }
                if (r < 0) break;
            }
            break;
        }
        r = k;
        break;
    }
    z2_raw_svc(SYS_close, in, 0, 0, 0, 0, 0);
    z2_raw_svc(SYS_close, out, 0, 0, 0, 0, 0);
    if (r < 0) { z2_raw_svc(SYS_unlinkat, AT_FDCWD, (long)hnew, 0, 0, 0, 0); return r; }
    return 0;
}

// ---- コピーで代用したハードリンクの inode の見せかけ ------------------------------------------
// git 2.46 以降のローカル clone は、link() の後で dest を stat し、src と inode が同じかを確かめる
// (違うと「hardlink different from source」で止まる)。コピーは別の inode なので、z2root (0.8.64・
// 0.9.22) と同じく、コピー先のパスを stat されたらリンク元の inode を見せる。
//   - 照合はホストのパスで行う (inode 番号で照合すると、無関係なファイルと衝突する)
//   - リンク元がまだその inode で在るときだけ見せる (git のオブジェクトは一時ファイルにリンクを
//     張ってから元を消す。消えた後に別の inode を見せると、clone 側の確認と食い違う)
//   - 記録はプロセスごと (link と確かめる stat は同じプロセスで行われる)。古いものから上書きする
#define LC_SLOTS 32
#define LC_PATH 1024
static struct { char dst[LC_PATH], src[LC_PATH]; unsigned long ino, dino; } g_lc[LC_SLOTS];  // dino: コピー先の inode (1.1.31)
static int g_lc_n, g_lc_next, g_lc_lock;

static void lc_record(const char *src, const char *dst) {
    size_t sl = strlen(src), dl = strlen(dst);
    if (sl >= LC_PATH || dl >= LC_PATH) return;
    unsigned long st[Z2ST_WORDS], dt[Z2ST_WORDS];
    if (z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)src, (long)st, AT_SYMLINK_NOFOLLOW, 0, 0) < 0) return;
    if (z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)dst, (long)dt, AT_SYMLINK_NOFOLLOW, 0, 0) < 0) return;
    while (__atomic_exchange_n(&g_lc_lock, 1, __ATOMIC_ACQUIRE)) {}
    // 同じコピー先の古い記録は上書きする (1.1.31。gpg は同じ名前の一時ファイルを作り直しては同じ錠へリンクし直すので、
    // 古い記録が残るとリンク数を多く数え、錠を取れないまま「古い錠」を消し続けた)
    int i = -1;
    for (int k = 0; k < g_lc_n; k++) if (streq(g_lc[k].dst, dst)) { i = k; break; }
    if (i < 0) {
        i = g_lc_next;
        g_lc_next = (g_lc_next + 1) % LC_SLOTS;
        if (g_lc_n < LC_SLOTS) g_lc_n++;
    }
    memcpy(g_lc[i].src, src, sl + 1);
    memcpy(g_lc[i].dst, dst, dl + 1);
    g_lc[i].ino = st[1];
    g_lc[i].dino = dt[1];
    __atomic_store_n(&g_lc_lock, 0, __ATOMIC_RELEASE);
}

// src (ino がまだ同じ) へのコピーのリンクで、今もある dst の数 (ロックを持って呼ぶ)
static int lc_links_of(const char *src, unsigned long ino) {
    int n = 0;
    for (int i = 0; i < g_lc_n; i++) {
        if (g_lc[i].ino != ino || !streq(g_lc[i].src, src)) continue;
        unsigned long st[Z2ST_WORDS];  // コピー先が今もその写し (inode が同じ) のときだけ (消して別のものを置いた後は数えない)
        if (z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)g_lc[i].dst, (long)st, AT_SYMLINK_NOFOLLOW, 0, 0) == 0 && st[1] == g_lc[i].dino) n++;
    }
    return n;
}
// struct stat の st_nlink (z2arch.h) / struct statx の stx_nlink (+16・STATX_NLINK のとき) を n にする
static void lc_set_nlink(long nr, unsigned long long buf, unsigned int n) {
    if (nr == SYS_newfstatat) z2st_set_nlink((void *)buf, n);
    else if (*(unsigned int *)buf & 0x4 /* STATX_NLINK */) *(unsigned int *)(buf + 16) = n;
}
// host を stat した結果 (newfstatat の struct stat / statx の struct statx) の inode を、
// 記録したリンク元のものに替える。リンク数 (nlink) も、リンク元とコピーの両方が残っている間は本物と同じに見せる
// (1.1.27。shadow の useradd・passwd などは /etc/passwd.<pid> を /etc/passwd.lock へリンクしてから、元のリンク数が 2 に
//  なったかで錠を取れたか確かめる。コピーは 1 のままなので「lock file already used (nlink: 1)」で止まった)
static void lc_fake(long nr, const char *host, unsigned long long buf) {
    if (!__atomic_load_n(&g_lc_n, __ATOMIC_ACQUIRE) || !buf) return;
    char src[LC_PATH];
    unsigned long ino = 0;
    int hit = 0;
    while (__atomic_exchange_n(&g_lc_lock, 1, __ATOMIC_ACQUIRE)) {}
    unsigned long self = nr == SYS_newfstatat ? *(unsigned long *)(buf + 8) :
                         (*(unsigned int *)buf & 0x100) ? (unsigned long)*(unsigned long long *)(buf + 32) : 0;  // stat した本物の inode
    for (int i = 0; i < g_lc_n; i++) {  // コピー先を stat した (今もその写しのときだけ)
        if (streq(g_lc[i].dst, host) && (!self || self == g_lc[i].dino)) { memcpy(src, g_lc[i].src, strlen(g_lc[i].src) + 1); ino = g_lc[i].ino; hit = 1; break; }
    }
    if (!hit) {  // リンク元を stat した: 今もあるコピーの数だけリンク数を足す
        int n = self ? lc_links_of(host, self) : 0;
        __atomic_store_n(&g_lc_lock, 0, __ATOMIC_RELEASE);
        if (n > 0) {
            unsigned int cur = nr == SYS_newfstatat ? (unsigned int)z2st_nlink((const void *)buf) : *(unsigned int *)(buf + 16);
            lc_set_nlink(nr, buf, cur + (unsigned int)n);
        }
        return;
    }
    unsigned long st[Z2ST_WORDS];
    int ok = z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)src, (long)st, AT_SYMLINK_NOFOLLOW, 0, 0) == 0 && st[1] == ino;
    int n = ok ? lc_links_of(src, ino) : 0;
    __atomic_store_n(&g_lc_lock, 0, __ATOMIC_RELEASE);
    if (!ok) return;
    if (nr == SYS_newfstatat) *(unsigned long *)(buf + 8) = ino;                       // st_ino
    else if (*(unsigned int *)buf & 0x100 /* STATX_INO */) *(unsigned long long *)(buf + 32) = ino;  // stx_ino
    lc_set_nlink(nr, buf, (unsigned int)z2st_nlink(st) + (unsigned int)n);  // リンク元の本物の数 + コピーの数
}

// ---- §dac: root は権限ビットに縛られない (z2root と同じ) ------------------------------------------
// 本物の root は、読み取り専用 (0444) のファイルにも書け、書き込み不可 (0555) のフォルダの中でも
// 作成・削除でき、権限 000 のファイルも読める。ここの root は見かけだけで、実体はアプリ uid なので、
// 自分が持ち主でも権限ビットが無ければ EACCES で断られる (dpkg が 0440 のファイルを書き込みで開き直す・
// 0555 のフォルダを含む木を rm -rf する・`echo x >> 読み取り専用のファイル`)。
// z2root は呼ぶ前に確かめるが、z2k は呼んでから: EACCES で断られたときだけ、持ち主のビットを一時的に
// 足して呼び直し、すぐ元の権限へ戻す (断られない大多数の呼び出しには何も足さない)。
// 触るのは自分 (本物の uid) が持ち主の通常ファイルとフォルダだけ。/proc・/sys・/dev は対象外。
static int dac_grant(const char *h, unsigned int bits, unsigned int *old) {
    if (startswith(h, "/proc/") || startswith(h, "/sys/") || startswith(h, "/dev/")) return 0;
    unsigned long st[Z2ST_WORDS];
    if (z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)h, (long)st, 0, 0, 0) < 0) return 0;
    unsigned int mode = z2st_mode(st), uid = z2st_uid(st);
    if (uid != (unsigned int)g_real_uid) return 0;
    if ((mode & 0170000) != 0100000 && (mode & 0170000) != 0040000) return 0;
    if ((mode & bits) == bits) return 0;  // ビットは足りている = 断られた理由は別 (SELinux など)
    *old = mode & 07777;
    return z2_raw_svc(SYS_fchmodat, AT_FDCWD, (long)h, (long)(*old | bits), 0, 0, 0) == 0;
}
static void dac_undo(const char *h, unsigned int old) { z2_raw_svc(SYS_fchmodat, AT_FDCWD, (long)h, (long)old, 0, 0, 0); }
// h (ホストのパス) を作る syscall を呼び、親フォルダが書けない権限で EACCES になったら、親にだけ書く権限を足して
// 作り直し、元に戻す (root は親の権限によらず作れる)。z2k が代わりに作るもの (ハードリンクの代わり・OverlayFS の写し上げ) に使う
static long dac_mk(long nr, long a0, long a1, long a2, long a3, const char *h) {
    long e = z2_raw_svc(nr, a0, a1, a2, a3, 0, 0);
    if (e != -EACCES) return e;
    char par[Z2P_MAX];
    size_t n = strlen(h);
    while (n > 1 && h[n - 1] != '/') n--;
    if (n <= 1 || n > sizeof(par)) return e;
    memcpy(par, h, n - 1); par[n - 1] = 0;
    unsigned int old;
    if (!dac_grant(par, 0300, &old)) return e;
    e = z2_raw_svc(nr, a0, a1, a2, a3, 0, 0);
    dac_undo(par, old);
    return e;
}
static int dac_root(void) { return g_fakeroot && g_cred.uid[CR_EFF] == 0; }  // 親の権限を見ない (root の見せかけで実効 uid 0)

// 自分の memfd を /proc/self/fd/<番号> から開き直す代わり (§memfd・1.2.207)。Android 15 までの SELinux は、アプリに
// memfd の「開く」を許さない (読み書き・mmap は許す。Android 16 は開くのも許す)。crun は自分を写した memfd を開き直して
// 起動し直すので、そのままではどのコンテナも起きない。断られたときだけ、番号の複製で代える。
// 複製は読む位置を元と共有する。開き直しは先頭から読むものなので、先頭へ戻す。memfd でない・モードが合わないなら -EACCES
static long memfd_reopen(const char *h, long flags) {
    const char *p = h;
    long other = 0;  // ほかのプロセスの番号 (z2k の名前空間の実体。コンテナの exec が開く)
    if (startswith(p, "/dev/fd/")) p += 8;
    else {
        if (!startswith(p, "/proc/")) return -EACCES;
        p += 6;
        if (startswith(p, "self/")) p += 5;
        else if (startswith(p, "thread-self/")) p += 12;
        else {
            long pid = 0;
            while (*p >= '0' && *p <= '9' && pid < 100000000) pid = pid * 10 + (*p++ - '0');
            if (*p++ != '/' || pid <= 0) return -EACCES;
            if (pid != sc(SYS_getpid, 0, 0, 0, 0, 0, 0)) other = pid;
        }
        if (!startswith(p, "fd/")) return -EACCES;
        p += 3;
    }
    long fd = 0;
    if (!*p) return -EACCES;
    for (; *p; p++) {
        if (*p < '0' || *p > '9' || fd > 1000000) return -EACCES;
        fd = fd * 10 + (*p - '0');
    }
    if (flags & (O_CREAT | O_TRUNC | O_DIRECTORY | O_NOFOLLOW | 010000000 /* O_PATH */)) return -EACCES;
    char l[16];
    long n = sc(SYS_readlinkat, AT_FDCWD, (long)h, (long)l, sizeof(l) - 1, 0, 0);
    if (n < 7) return -EACCES;
    l[n] = 0;
    if (!startswith(l, "/memfd:")) return -EACCES;
    if (other) {  // 相手の fd をそのまま受け取る (同じアプリどうしなので許される。CLOEXEC が付いて来る)
        long pfd = sc(434 /* pidfd_open */, other, 0, 0, 0, 0, 0);
        if (pfd < 0) return -EACCES;
        long got = sc(438 /* pidfd_getfd */, pfd, fd, 0, 0, 0, 0);
        sc(SYS_close, pfd, 0, 0, 0, 0, 0);
        if (got >= 0 && !(flags & O_CLOEXEC)) sc(SYS_fcntl, got, 2 /* F_SETFD */, 0, 0, 0, 0);
        return got >= 0 ? got : -EACCES;
    }
    long fl = sc(SYS_fcntl, fd, 3 /* F_GETFL */, 0, 0, 0, 0), have = fl & O_ACCMODE, want = flags & O_ACCMODE;
    if (fl < 0 || (have != O_RDWR && have != want)) return -EACCES;
    long nfd = sc(SYS_fcntl, fd, (flags & O_CLOEXEC) ? 1030 /* F_DUPFD_CLOEXEC */ : 0 /* F_DUPFD */, 0, 0, 0, 0);
    if (nfd >= 0) sc(SYS_lseek, nfd, 0, 0 /* SEEK_SET */, 0, 0, 0);
    return nfd;
}

// 起こすプログラムを z2k が読むために開く (h はホストのパス)。
// 本物の execve は読みの権限が無くても (0111) 実行できるが、z2k は自分で読んで並べるので、
// 断られたら持ち主のビットに読みを一時的に足して開き直し、すぐ戻す (§dac と同じ条件。root の
// 見せかけかどうかに関わらない: ELF は誰でも 0111 で動く。スクリプトはインタプリタが自分で開くので、
// そこで本物と同じく root でなければ断られる)
static long open_exec(const char *h) {
    long fd = sc(SYS_openat, AT_FDCWD, (long)h, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    unsigned int old;
    if (fd == -EACCES) {
        long m = memfd_reopen(h, O_RDONLY | O_CLOEXEC);
        if (m >= 0) return m;
    }
    if (fd != -EACCES || !dac_grant(h, 0400, &old)) return fd;
    fd = sc(SYS_openat, AT_FDCWD, (long)h, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    dac_undo(h, old);
    return fd;
}

// h の親フォルダのパスを par に。無ければ 0
static int dac_parent(const char *h, char *par) {
    size_t l = strlen(h);
    if (l + 1 > Z2P_MAX) return 0;
    memcpy(par, h, l + 1);
    while (l > 1 && par[l - 1] == '/') par[--l] = 0;
    while (l > 0 && par[l - 1] != '/') l--;
    if (l <= 1) return 0;
    par[l - 1] = 0;
    return 1;
}
// h (と h2。NULL 可) の親フォルダ (書き込み + 探索) に足して呼び直す。足せなければ元の戻り値
static long dac_retry_parent2(long nr, unsigned long long *a, const char *h, const char *h2, long ret) {
    char p1[Z2P_MAX], p2[Z2P_MAX];
    unsigned int o1 = 0, o2 = 0;
    int g1 = dac_parent(h, p1) && dac_grant(p1, 0300, &o1);
    int g2 = h2 && dac_parent(h2, p2) && !(g1 && streq(p1, p2)) && dac_grant(p2, 0300, &o2);
    if (!g1 && !g2) return ret;
    ret = z2trap_fwd6(nr, a);
    if (g2) dac_undo(p2, o2);
    if (g1) dac_undo(p1, o1);
    return ret;
}
static long dac_retry_parent(long nr, unsigned long long *a, const char *h, long ret) { return dac_retry_parent2(nr, a, h, 0, ret); }

// パスの syscall が EACCES で断られた後に呼ぶ。h は読み替えた後のホストのパス
static long dac_retry(long nr, unsigned long long *a, const char *h, long ret) {
    unsigned int old;
    switch (nr) {
    case SYS_openat: {
        long fl = (long)a[2];
        if (fl & 010000000 /* O_PATH */) return ret;
        int acc = (int)(fl & O_ACCMODE);
        unsigned int bits = (acc == O_RDONLY ? 0400 : acc == O_WRONLY ? 0200 : 0600) | ((fl & O_TRUNC) ? 0200 : 0);
        unsigned long st[Z2ST_WORDS];
        if (z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)h, (long)st, 0, 0, 0) < 0)
            return (fl & O_CREAT) ? dac_retry_parent(nr, a, h, ret) : ret;  // 無いものを作る: 親へ書く
        if (!dac_grant(h, bits, &old)) return ret;
        ret = z2trap_fwd6(nr, a);  // 開いた fd は権限を戻した後もそのまま使える
        dac_undo(h, old);
        return ret;
    }
    case SYS_truncate:
        if (!dac_grant(h, 0200, &old)) return ret;
        ret = z2trap_fwd6(nr, a);
        dac_undo(h, old);
        return ret;
    case SYS_unlinkat: case SYS_mkdirat: case SYS_mknodat: case SYS_symlinkat:
        return dac_retry_parent(nr, a, h, ret);
    case SYS_setxattr: case SYS_lsetxattr: case SYS_removexattr: case SYS_lremovexattr:
    case SYS_getxattr: case SYS_lgetxattr: {
        // user.* の xattr は、書くにも読むにもそのファイルの権限が要る (root は要らない)。user.security.capability (上の
        // 読み替え) は 0555 の実行ファイルにも付く (openSUSE の層の展開が「permission denied」で止まった・1.1.15)
        if (!a[1] || !startswith((const char *)a[1], "user.")) return ret;
        int rd = nr == SYS_getxattr || nr == SYS_lgetxattr;
        if (!dac_grant(h, rd ? 0400 : 0200, &old)) return ret;
        ret = z2trap_fwd6(nr, a);
        dac_undo(h, old);
        return ret;
    }
    }
    return ret;
}

// ---- Android が読ませない全体の情報 (/proc/stat・uptime・loadavg・version) ---------------------
// 別の手段で本当の値が取れるものだけを作って返す (z2root と同じ)。本物を開いて EACCES のときだけ。
//   /proc/stat    : btime だけ (ps がプロセスの開始時刻を出すのに使う。CPU の統計は取れないので 0)
//   /proc/uptime  : CLOCK_BOOTTIME (端末が眠っていた時間も含む)。idle は取れないので 0
//   /proc/loadavg : sysinfo の loads。最後の pid は呼んだプロセスのもの
//   /proc/version : uname
// 決まった値を返すもの (コンテナのランタイムが読む。crun は cap_last_cap で capability の数を決める)
static const char *const g_proc_const[][2] = {
    { "/proc/sys/kernel/cap_last_cap", "40\n" }, { "/proc/sys/kernel/ngroups_max", "65536\n" },
    { "/proc/sys/kernel/overflowuid", "65534\n" }, { "/proc/sys/kernel/overflowgid", "65534\n" },
    { "/proc/sys/kernel/pid_max", "4194304\n" },
};
static int proc_sys_kind(const char *h) {
    if (streq(h, "/proc/stat")) return 3;
    if (streq(h, "/proc/uptime")) return 4;
    if (streq(h, "/proc/loadavg")) return 5;
    if (streq(h, "/proc/version")) return 6;
    for (int i = 0; i < (int)(sizeof(g_proc_const) / sizeof(g_proc_const[0])); i++) if (streq(h, g_proc_const[i][0])) return 16 + i;
    return 0;
}
static size_t put_str(char *o, const char *s) { size_t n = strlen(s); memcpy(o, s, n); return n; }
static size_t put_load(char *o, unsigned long v) {  // 1<<16 を 1.0 とする固定小数 → "1.23"
    v += 65536UL / 200;                              // カーネルと同じく 0.005 を足して切り捨て
    size_t n = put_dec(o, v >> 16);
    o[n++] = '.';
    unsigned long f = ((v & 0xffff) * 100) >> 16;
    o[n++] = (char)('0' + f / 10); o[n++] = (char)('0' + f % 10);
    return n;
}
static long proc_sys_open(int kind, long flags) {
    char out[512];
    size_t o = 0;
    struct { long sec, nsec; } wall, boot;
    if (kind >= 16) {
        o = put_str(out, g_proc_const[kind - 16][1]);
    } else if (kind == 3 || kind == 4) {
        if (z2_raw_svc(SYS_clock_gettime, 7 /* CLOCK_BOOTTIME */, (long)&boot, 0, 0, 0, 0) < 0) return -EACCES;
    }
    if (kind >= 16) {
        // 上で作った (下の uname の分岐へ落ちないように)
    } else if (kind == 3) {
        if (z2_raw_svc(SYS_clock_gettime, 0 /* CLOCK_REALTIME */, (long)&wall, 0, 0, 0, 0) < 0) return -EACCES;
        long epoch = wall.sec - boot.sec - (wall.nsec < boot.nsec);
        o += put_str(out + o, "cpu  0 0 0 0 0 0 0 0 0 0\nbtime ");
        o += put_dec(out + o, (unsigned long)epoch);
        out[o++] = '\n';
    } else if (kind == 4) {
        o += put_dec(out + o, (unsigned long)boot.sec);
        out[o++] = '.';
        long cs = boot.nsec / 10000000L;
        out[o++] = (char)('0' + cs / 10); out[o++] = (char)('0' + cs % 10);
        o += put_str(out + o, " 0.00\n");
    } else if (kind == 5) {
        unsigned long si[16];  // struct sysinfo: uptime, loads[3], ram 6 個, procs (unsigned short) は 80 バイト目
        if (z2_raw_svc(SYS_sysinfo, (long)si, 0, 0, 0, 0, 0) < 0) return -EACCES;
        for (int i = 0; i < 3; i++) { o += put_load(out + o, si[1 + i]); out[o++] = ' '; }
        o += put_str(out + o, "1/");
        o += put_dec(out + o, *(unsigned short *)((char *)si + 80));
        out[o++] = ' ';
        o += put_dec(out + o, (unsigned long)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0));
        out[o++] = '\n';
    } else {
        char u[65 * 6];  // struct utsname: sysname / nodename / release / version / machine / domainname
        if (z2_raw_svc(SYS_uname, (long)u, 0, 0, 0, 0, 0) < 0) return -EACCES;
        u[64] = u[194] = u[259] = 0;
        o += put_str(out + o, u); o += put_str(out + o, " version ");
        o += put_str(out + o, u + 130); o += put_str(out + o, " (z2term) ");
        o += put_str(out + o, u + 195); out[o++] = '\n';
    }
    long mfd = z2_raw_svc(SYS_memfd_create, (long)"z2k-proc", (flags & O_CLOEXEC) ? 1 /* MFD_CLOEXEC */ : 0, 0, 0, 0, 0);
    if (mfd < 0) return mfd;
    if (z2_raw_svc(SYS_write, mfd, (long)out, (long)o, 0, 0, 0) != (long)o) { z2_raw_svc(SYS_close, mfd, 0, 0, 0, 0, 0); return -EIO; }
    z2_raw_svc(SYS_lseek, mfd, 0, 0 /* SEEK_SET */, 0, 0, 0);
    return mfd;
}

// ---- gdb の初期設定 -----------------------------------------------------------------------------
// z2k は捕まえた syscall のたびに SIGSYS をプログラムへ届けるので、gdb は既定ではそのたびに
// 「Bad system call」で止まる。rootfs の /etc/gdb/gdbinit (gdb が最初に読む全体の初期設定。
// パッケージの持ち物) を開いたときだけ、元の中身の後ろに 1 行足したものを見せる。ファイルには触らない
static const char kGdbinitAdd[] =
    "\n# z2term (z2k): z2k が syscall を処理するときの SIGSYS では止めない\n"
    "handle SIGSYS nostop noprint pass\n";
static int endswith_path(const char *s, const char *tail) {
    size_t a = strlen(s), b = strlen(tail);
    return a >= b && !memcmp(s + a - b, tail, b);
}
static long gdbinit_open(const char *h, long flags) {
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)h, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    if (fd < 0) return fd;  // 無ければ本物と同じ答え
    long mfd = z2_raw_svc(SYS_memfd_create, (long)"gdbinit", (flags & O_CLOEXEC) ? 1 : 0, 0, 0, 0, 0);
    if (mfd < 0) { z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); return mfd; }
    char buf[4096];
    long n;
    while ((n = z2_raw_svc(SYS_read, fd, (long)buf, sizeof(buf), 0, 0, 0)) > 0) z2_raw_svc(SYS_write, mfd, (long)buf, n, 0, 0, 0);
    z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    z2_raw_svc(SYS_write, mfd, (long)kGdbinitAdd, (long)(sizeof(kGdbinitAdd) - 1), 0, 0, 0);
    z2_raw_svc(SYS_lseek, mfd, 0, 0, 0, 0, 0);
    return mfd;
}

// ---- AF_UNIX のソケットの場所 (§sock) ----------------------------------------------------
// rootfs を足すと sun_path (108 バイト) に入らない場所は、親フォルダを O_PATH で開いて高い番号 (900 以上) へ移し、
// "/proc/<pid>/fd/<番号>/<名前>" で同じ場所を指す (z2root の short_socket_path と同じ考え)。self ではなく pid を
// 書くのは、getpeername で相手の名前を受け取ったときに、相手の fd からゲストのパスへ戻せるようにするため。
// fd は開いたまま持つ (getsockname で戻すのに要る。CLOEXEC なので exec で閉じ、表も z2k の起動し直しで空になる)。
// 同じフォルダは使い回す。⚠ 表の行は入れ替えない: カーネルは bind した名前 "/proc/<pid>/fd/<番号>/…" を
// ソケットが閉じるまで覚えているので、その番号を閉じて別のフォルダに使い回すと、古いソケットの getsockname が
// 新しいフォルダの名前に化ける (1.0.263 まで。16 行を使い回していた)。一杯なら ENAMETOOLONG で断る
// (本物の Linux でも sun_path に入らない場所は ENAMETOOLONG)
#define SOCKDIR_MAX 1024
static struct { unsigned long dev, ino; int fd; } g_sockdir[SOCKDIR_MAX];
static int g_sockdir_n;

static long sock_short(const char *host, char *out) {
    const char *slash = 0;
    for (const char *p = host; *p; p++) if (*p == '/') slash = p;
    if (!slash || !slash[1]) return -ENAMETOOLONG;
    char par[Z2P_MAX];
    size_t pl = (size_t)(slash - host);
    if (pl == 0) pl = 1;
    memcpy(par, host, pl);
    par[pl] = 0;
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)par, 010000000 /* O_PATH */ | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
    if (fd < 0) return fd;
    unsigned long st[Z2ST_WORDS], cst[Z2ST_WORDS];
    long e = z2_raw_svc(SYS_fstat, fd, (long)st, 0, 0, 0, 0);
    if (e < 0) { z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); return e; }
    long use = -1;
    int n = __atomic_load_n(&g_sockdir_n, __ATOMIC_ACQUIRE);
    if (n > SOCKDIR_MAX) n = SOCKDIR_MAX;
    for (int i = 0; i < n && use < 0; i++) {
        int cfd = __atomic_load_n(&g_sockdir[i].fd, __ATOMIC_ACQUIRE);
        // プログラムが fd を閉じて別のものに使っていることもあるので、開いているものを確かめる
        if (cfd > 0 && g_sockdir[i].dev == st[0] && g_sockdir[i].ino == st[1] &&
            z2_raw_svc(SYS_fstat, cfd, (long)cst, 0, 0, 0, 0) == 0 && cst[0] == st[0] && cst[1] == st[1])
            use = cfd;
    }
    if (use >= 0) {
        z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    } else {
        // 高い番号へ移す (プログラムが使う低い番号を空けておく)。⚠ 開ける fd の上限が 900 より低いと F_DUPFD は
        // EINVAL (PulseAudio は既定で上限を 256 に下げる。1.0.263 まで、長いパスのソケットを作れなかった)。
        // 上限の少し下から探し、それでも空きが無ければ開いた番号のまま使う (O_CLOEXEC 付きで開いてある)
        long floor = 900;
        unsigned long rl[2];
        if (z2_raw_svc(SYS_prlimit64, 0, 7 /* RLIMIT_NOFILE */, 0, (long)rl, 0, 0) == 0 && rl[0] < 900 + 16)
            floor = rl[0] > 64 ? (long)rl[0] - 16 : 0;
        long hi = floor > 0 ? z2_raw_svc(SYS_fcntl, fd, 1030 /* F_DUPFD_CLOEXEC */, floor, 0, 0, 0) : -1;
        if (hi < 0) hi = fd;
        else z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
        int i = __atomic_fetch_add(&g_sockdir_n, 1, __ATOMIC_ACQ_REL);
        if (i >= SOCKDIR_MAX) {
            __atomic_store_n(&g_sockdir_n, SOCKDIR_MAX, __ATOMIC_RELEASE);
            z2_raw_svc(SYS_close, hi, 0, 0, 0, 0, 0);
            return -ENAMETOOLONG;
        }
        g_sockdir[i].dev = st[0];
        g_sockdir[i].ino = st[1];
        __atomic_store_n(&g_sockdir[i].fd, (int)hi, __ATOMIC_RELEASE);
        use = hi;
    }
    size_t o = put_str_raw(out, "/proc/");
    o += put_dec(out + o, (unsigned long)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0));
    o += put_str_raw(out + o, "/fd/");
    o += put_dec(out + o, (unsigned long)use);
    size_t nl = strlen(slash);
    if (o + nl + 1 > 108) return -ENAMETOOLONG;
    memcpy(out + o, slash, nl + 1);
    return 0;
}

// カーネルが返した sun_path (ホストのパス) をゲストのパスへ戻す。戻せない・戻す必要が無いときは -1
//   "/proc/<pid>/fd/<番号>/<名前>" (上の sock_short で作ったもの) は、その fd の指すフォルダから戻す
static int sock_unmap(const char *kp, char *g) {
    char host[Z2P_MAX];
    size_t kl = strlen(kp);
    if (kp[0] != '/') return -1;  // 相対パスで名付けたもの (z2k は絶対パスにして渡すので普通は来ない)
    memcpy(host, kp, kl + 1);
    if (startswith(kp, "/proc/")) {
        const char *p = kp + 6, *q;
        while (*p >= '0' && *p <= '9') p++;
        if (p > kp + 6 && startswith(p, "/fd/")) {
            q = p + 4;
            while (*q >= '0' && *q <= '9') q++;
            if (q > p + 4 && *q == '/') {
                char lnk[64];
                size_t ll = (size_t)(q - kp);
                if (ll < sizeof(lnk)) {
                    memcpy(lnk, kp, ll);
                    lnk[ll] = 0;
                    long n = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)lnk, (long)host, Z2P_MAX - 1, 0, 0);
                    size_t rest = strlen(q);
                    if (n > 0 && host[0] == '/' && (size_t)n + rest + 1 <= Z2P_MAX) {
                        if (n == 1) n = 0;  // 親が "/"
                        memcpy(host + n, q, rest + 1);
                    } else {
                        memcpy(host, kp, kl + 1);  // 相手がもう居ない: そのまま返す
                    }
                }
            }
        }
    }
    z2p_unmap(host, g);
    if (g[0] == '/' && g[1] == 0) return -1;  // rootfs とバインドのどれの下でもない
    if (strlen(g) + 1 > 108) return -1;
    return 0;
}

// プログラムが渡した AF_UNIX のアドレス (sa, len) を、カーネルに渡すホストのアドレスへ読み替えて out
// (sockaddr_un の形・Z2P_MAX バイト) に書く。follow はパスの最後のリンクをたどるか (bind はたどらない)。
// 1: 読み替えた (*outlen に大きさ) / 0: 読み替えない (AF_UNIX のパスではない・抽象名前空間) / 負: エラー
// full (NULL 可・Z2P_MAX バイト) には、108 バイトに縮める前のホストのパスを書く (§dac で親の権限を足すのに使う)
static int sock_name_in(const unsigned char *sa, size_t len, int follow, unsigned char *out, size_t *outlen, char *full) {
    if (!sa || len < 3 || *(const unsigned short *)sa != 1 /* AF_UNIX */ || sa[2] == 0) return 0;
    char gp[110], h1[Z2P_MAX], h2[Z2P_MAX];
    size_t n = 0;
    while (n < len - 2 && n < sizeof(gp) - 1 && sa[2 + n]) { gp[n] = (char)sa[2 + n]; n++; }
    gp[n] = 0;
    char guest[Z2P_MAX];
    long e = z2p_resolve_at2(AT_FDCWD, gp, follow, h1, follow ? 0 : guest);
    if (e < 0) return (int)e;
    // bind はソケットのファイルを作る: OverlayFS (§ovl) の中なら、ほかの作る操作と同じく上の層に親フォルダを用意して
    // そこを指す (1.1.18 まではここを通さず、コンテナの中の bind が全部 ENOENT。Xvnc が /tmp/.X11-unix/X1 を作れない)。
    // 下の層に同じ名前があれば下の層の場所のまま (本物と同じく EADDRINUSE)
    if (!follow) {
        struct ovl_post post;
        if ((e = ovl_prepare(OV_CREATE, guest, h1, O_CREAT | O_EXCL, &post)) < 0) return (int)e;
    }
    size_t hl = strlen(h1);
    if (full) memcpy(full, h1, hl + 1);
    if (hl + 1 > 108) {  // sun_path は 108 バイト: 親フォルダの fd を通して指す (上の §sock)
        if ((e = sock_short(h1, h2)) < 0) return (int)e;
        hl = strlen(h2);
        memcpy(h1, h2, hl + 1);
    }
    *(unsigned short *)out = 1;
    memcpy(out + 2, h1, hl + 1);
    *outlen = 2 + hl + 1;
    return 1;
}

// カーネルが返した AF_UNIX のアドレス (ka, klen。ka は Z2P_MAX バイト) の場所をゲストのパスへ戻す。新しい大きさを返す
static unsigned int sock_name_out(unsigned char *ka, unsigned int klen) {
    if (klen <= 3 || *(const unsigned short *)ka != 1 /* AF_UNIX */ || ka[2] == 0) return klen;  // 抽象名前空間はそのまま
    char gp[112], g[Z2P_MAX];
    size_t n = 0;
    while (n < klen - 2 && n < 108 && ka[2 + n]) { gp[n] = (char)ka[2 + n]; n++; }
    gp[n] = 0;
    if (sock_unmap(gp, g) != 0) return klen;
    size_t gl = strlen(g);
    memmove(ka + 2, g, gl + 1);
    return (unsigned int)(2 + gl + 1);
}

// 自分のバッファ ka に受けたアドレスを戻してから、プログラムの入れ物 (ua, *ulen) へ、その大きさで切って写す
// (カーネルと同じく *ulen には切る前の大きさ)
static void sock_name_copyout(unsigned char *ka, unsigned int klen, unsigned char *ua, unsigned int *ulen, unsigned int cap) {
    unsigned int outlen = sock_name_out(ka, klen);
    memcpy(ua, ka, outlen < cap ? outlen : cap);
    *ulen = outlen;
}

// SCM_CREDENTIALS (SOL_SOCKET 1 / type 2) の ucred {pid, uid, gid} を書き換える (§sock)。
//   msghdr: msg_control が +32・msg_controllen が +40。cmsghdr: len(8)・level(4)・type(4)、データは +16
//   send: uid・gid を本物の値へ (見かけの 0 のままだとカーネルが EPERM。PulseAudio の「Connection died」)。
//         元の値を old に控え、送った後に scm_restore で戻す (プログラムのバッファを変えたままにしない)
//   recv: 本物の値なら 0 へ (z2k はほかのプロセスの見かけの値を知らないので、SO_PEERCRED と同じ扱い)
//   pid の名前空間 (§ns) の中では pid も直す (1.1.20)。send: 自分の見せる pid なら本物へ (カーネルは送り主の本物の pid で
//   なければ EPERM。glib の GDBus は自分の getpid() を入れて送るので、コンテナの中の xfconf などが「Error sending
//   credentials: Operation not permitted」で繋がらず、xfce4-session が止まった)。recv: 本物の pid を見せる pid へ
//   (本物と同じく、受け取る側の名前空間の外のプロセスは 0)
#define SCM_MAX 8
static int scm_real_pid(unsigned int v);  // 下 (z2ns.h の後)
static unsigned int scm_view_pid(unsigned int real);
static int scm_patch(const unsigned char *m, int send, unsigned int **slot, unsigned int (*old)[3]) {
    if (!m) return 0;
    unsigned char *c = *(unsigned char *const *)(m + 32);
    unsigned long cl = *(const unsigned long *)(m + 40);
    if (!c || cl < 16 || cl > 65536) return 0;
    int k = 0;
    for (unsigned long off = 0; off + 16 <= cl && k < SCM_MAX;) {
        unsigned long clen = *(const unsigned long *)(c + off);
        int level = *(const int *)(c + off + 8), type = *(const int *)(c + off + 12);
        if (clen < 16 || clen > cl - off) break;
        if (level == 1 && type == 2 && clen >= 16 + 12) {
            unsigned int *u = (unsigned int *)(c + off + 16);
            if (send) {
                slot[k] = u; old[k][0] = u[1]; old[k][1] = u[2]; old[k][2] = u[0]; k++;
                if (g_fakeroot) {
                    u[1] = (unsigned int)g_real_uid;
                    u[2] = (unsigned int)g_real_gid;
                }
                if (u[0]) u[0] = (unsigned int)scm_real_pid(u[0]);  // 0 は問い合わせの印なので渡さない
            } else {
                if (g_fakeroot && u[1] == (unsigned int)g_real_uid) u[1] = 0;
                if (g_fakeroot && u[2] == (unsigned int)g_real_gid) u[2] = 0;
                u[0] = scm_view_pid(u[0]);
            }
        }
        off += (clen + 7) & ~7UL;  // CMSG_ALIGN
    }
    return k;
}
static void scm_restore(unsigned int **slot, unsigned int (*old)[3], int k) {
    for (int i = 0; i < k; i++) { slot[i][1] = old[i][0]; slot[i][2] = old[i][1]; slot[i][0] = old[i][2]; }
}

// sendmsg・recvmsg (§sock): 宛先 (msg_name) の読み替えと、root の見せかけのときの SCM_CREDENTIALS。
//   msghdr: msg_name が +0・msg_namelen が +8 (4 バイト)。どちらもプログラムの msghdr を一時的に書き換え、呼んだ後に戻す
static long sock_msg(long nr, unsigned long long *r) {
    unsigned char *m = (unsigned char *)r[1];
    unsigned char kb[Z2P_MAX];
    void *uname = 0;
    unsigned int ucap = 0;
    int named = 0;
    if (m && g_z2p.root_len) {
        uname = *(void **)m;
        ucap = *(unsigned int *)(m + 8);
        if (uname) named = 1;
    }
    if (nr == SYS_sendmsg) {
        size_t kl = 0;
        int x = named ? sock_name_in((const unsigned char *)uname, ucap, 1, kb, &kl, 0) : 0;
        if (x < 0) return x;
        if (x) { *(void **)m = kb; *(unsigned int *)(m + 8) = (unsigned int)kl; }
        unsigned int *slot[SCM_MAX], old[SCM_MAX][3];
        int k = (g_fakeroot || scm_real_pid(0) < 0) ? scm_patch(m, 1, slot, old) : 0;
        long sr = z2trap_fwd6(nr, r);
        scm_restore(slot, old, k);
        if (x) { *(void **)m = uname; *(unsigned int *)(m + 8) = ucap; }
        return sr;
    }
    // recvmsg: 送り主は自分のバッファで受けてから戻す
    if (named) { *(void **)m = kb; *(unsigned int *)(m + 8) = 128; }
    long rr = z2trap_fwd6(nr, r);
    if (named) {
        unsigned int kl = *(unsigned int *)(m + 8);
        *(void **)m = uname;
        if (rr >= 0) sock_name_copyout(kb, kl, (unsigned char *)uname, (unsigned int *)(m + 8), ucap);
        else *(unsigned int *)(m + 8) = ucap;
    }
    if (rr >= 0 && (g_fakeroot || scm_real_pid(0) < 0)) scm_patch(m, 0, 0, 0);
    return rr;
}

// ---- cgroup (§cg・1.0.272・段階 4 の L1: 見える) ------------------------------------------------
// Android のアプリは /sys/fs/cgroup を読めない (EACCES)。rootfs のとき、置き場 <rootfs>/dev/shm/.z2k-cgroup を
// /sys/fs/cgroup に差し込み (最初の起動で mount の表に足す)、cgroup2 のように見せる。
//   - 置き場の中で mkdir したフォルダには制御ファイル (cgroup.procs・memory.max・pids.max・cpu.max など) を作る。
//     rmdir は制御ファイルごと消す (本物も中のファイルは消さずに外せる)
//   - mount -t cgroup2 は同じ置き場を差し込む (z2ns.h の mnt_mount_do)
//   - statfs は CGROUP2_SUPER_MAGIC を返す (コンテナのランタイムが cgroup v2 かを見る)
//   - /proc/<pid>/cgroup は cgroup.procs にその pid か先祖が書かれた cgroup (無ければ "0::/"。1.0.326)
// ⚠ 見えるだけ: 書いた値はファイルに残るだけで、メモリ・プロセス数・CPU の上限は効かない。cgroup.procs に
//   書いてもプロセスは動かない (読むと書いた内容)。cgroup.subtree_control は書いたまま残る ("+memory" の形)
#define CG_DIRNAME "/.z2k-cgroup"
#define CG_PROCS_MEMFD "z2k-cgroup.procs"
static int cg_is_in(const char *h) {  // ホストのパスが置き場 (かその中) か
    size_t n = strlen(h), dl = sizeof(CG_DIRNAME) - 1;
    for (size_t i = 0; i + dl <= n; i++)
        if (!memcmp(h + i, CG_DIRNAME, dl) && (h[i + dl] == 0 || h[i + dl] == '/')) return 1;
    return 0;
}
static int cg_is_root(const char *h) {
    size_t n = strlen(h), dl = sizeof(CG_DIRNAME) - 1;
    while (n > 1 && h[n - 1] == '/') n--;
    return n >= dl && !memcmp(h + n - dl, CG_DIRNAME, dl);
}
static void cg_file(long dfd, const char *name, const char *body) {
    long fd = z2_raw_svc(SYS_openat, dfd, (long)name, O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, 0644, 0, 0);
    if (fd < 0) return;
    size_t n = strlen(body);
    if (n) z2_raw_svc(SYS_write, fd, (long)body, (long)n, 0, 0, 0);
    z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
}
#define CG_CONTROLLERS "cpuset cpu io memory hugetlb pids rdma misc\n"
// cgroup.kill (1.0.316): その cgroup と下の cgroup の cgroup.procs に書かれた pid と、その子孫を SIGKILL。crun (cgroup v2) は
// コンテナを kill・delete するときに使う (効かないと Docker が後片付けで待ち続けた)。⚠ cgroup.procs は書いた pid だけ (本物はそこで
// 生まれた子も入る) なので子孫を /proc の親子で探す
// 調べるときだけ: 置き場の隣の .z2k-cgkill.log があれば、誰が誰を消したかを足す (1.0.326。無ければ何もしない)
static const char *cg_host(void);
static long g_cgk_log = -2;
// ---- cgroup.procs の仲間か (1.0.332) ----
// cgroup.procs は書かれた pid のまま残る (本物は終わったプロセスが消える)。番号が再利用されると cgroup.kill などが無関係なプロセスを
// 指すので、生きていて、かつ cgroup.procs が最後に書かれた時刻 (mtime) より前に生まれたものだけを仲間とする
// (本当の仲間は書かれたときに生きている。生まれた時刻は /proc/<pid>/stat の starttime = 起動からの経過 → 壁時計へ直す)
static long cg_file_mtime(const char *h) {
    unsigned long st[Z2ST_WORDS];
    if (z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)h, (long)st, 0, 0, 0) < 0) return 0;
    return (long)st[11];  // aarch64 の struct stat の st_mtime (88 バイト目)
}
static long pid_start_wall(long pid) {  // 生まれた時刻 (秒・壁時計)。分からなければ -1
    char p[40], b[512];
    size_t k = put_str_raw(p, "/proc/"); k += put_dec(p + k, (unsigned long)pid); put_str_raw(p + k, "/stat");
    long f = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    if (f < 0) return -1;
    long n = z2_raw_svc(SYS_read, f, (long)b, sizeof(b) - 1, 0, 0, 0);
    z2_raw_svc(SYS_close, f, 0, 0, 0, 0, 0);
    if (n <= 0) return -1;
    b[n] = 0;
    const char *q = 0;
    for (const char *c = b; *c; c++) if (*c == ')') q = c;
    if (!q) return -1;
    int field = 2;  // ")" の後は 3 番目 (state) から
    const char *c = q + 1;
    unsigned long long v = 0;
    while (*c) {
        while (*c == ' ') c++;
        field++;
        if (field == 22) { while (*c >= '0' && *c <= '9') v = v * 10 + (unsigned long long)(*c++ - '0'); break; }
        while (*c && *c != ' ') c++;
    }
    struct { long s, ns; } bt, wt;
    if (z2_raw_svc(SYS_clock_gettime, 7 /* CLOCK_BOOTTIME */, (long)&bt, 0, 0, 0, 0) < 0 ||
        z2_raw_svc(SYS_clock_gettime, 0 /* CLOCK_REALTIME */, (long)&wt, 0, 0, 0, 0) < 0) return -1;
    return (wt.s - bt.s) + (long)(v / 100 /* USER_HZ */);
}
static int cg_member(long pid, long mtime) {
    if (pid <= 1 || z2_raw_svc(SYS_kill, pid, 0, 0, 0, 0, 0) == -ESRCH) return 0;
    long st = pid_start_wall(pid);
    return st < 0 || !mtime || st <= mtime + 1;
}
// pidfd の相手の pid (/proc/self/fdinfo/<fd> の "Pid:"。pidfd でなければ 0)
static long pidfd_target(long fd) {
    char p[48], b[512];
    size_t k = put_str_raw(p, "/proc/self/fdinfo/");
    k += put_dec(p + k, (unsigned long)fd);
    p[k] = 0;
    long f = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    if (f < 0) return 0;
    long n = z2_raw_svc(SYS_read, f, (long)b, sizeof(b) - 1, 0, 0, 0);
    z2_raw_svc(SYS_close, f, 0, 0, 0, 0, 0);
    if (n <= 0) return 0;
    b[n] = 0;
    for (const char *c = b; *c; c++) {
        if ((c == b || c[-1] == '\n') && startswith(c, "Pid:")) {
            c += 4;
            while (*c == ' ' || *c == '\t') c++;
            long v = 0;
            while (*c >= '0' && *c <= '9') v = v * 10 + (*c++ - '0');
            return v;
        }
    }
    return 0;
}
static void cg_kill_note(long target, long why) {
    if (g_cgk_log == -2) {
        g_cgk_log = -1;
        const char *root = cg_host();
        if (root) {
            char p[Z2P_MAX];
            size_t rl = strlen(root);
            if (rl > 12 && rl + 20 < sizeof(p)) {
                memcpy(p, root, rl - 12); memcpy(p + rl - 12, "/.z2k-cgkill.log", 17);  // "/.z2k-cgroup" の代わり
                g_cgk_log = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_WRONLY | O_APPEND | O_CLOEXEC, 0, 0, 0);
                if (g_cgk_log < 0) g_cgk_log = -1;
                else { long d = z2_raw_svc(SYS_fcntl, g_cgk_log, 1030 /* F_DUPFD_CLOEXEC */, 900, 0, 0, 0); if (d >= 0) { z2_raw_svc(SYS_close, g_cgk_log, 0, 0, 0, 0, 0); g_cgk_log = d; } }
            }
        }
    }
    if (g_cgk_log < 0) return;
    char b[96], cm[48];
    size_t o = put_dec(b, (unsigned long)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0));
    o += put_str_raw(b + o, " kill ");
    o += put_dec(b + o, (unsigned long)target);
    o += put_str_raw(b + o, why ? " (子・親 " : " (cgroup.procs");
    if (why) o += put_dec(b + o, (unsigned long)why);
    b[o++] = ')'; b[o++] = ' ';
    char cp[40];
    size_t k = put_str_raw(cp, "/proc/"); k += put_dec(cp + k, (unsigned long)target); put_str_raw(cp + k, "/comm");
    long f = z2_raw_svc(SYS_openat, AT_FDCWD, (long)cp, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    long n = f >= 0 ? z2_raw_svc(SYS_read, f, (long)cm, sizeof(cm) - 1, 0, 0, 0) : 0;
    if (f >= 0) z2_raw_svc(SYS_close, f, 0, 0, 0, 0, 0);
    if (n > 0) { memcpy(b + o, cm, (size_t)n); o += (size_t)n; } else b[o++] = '\n';
    z2_raw_svc(SYS_write, g_cgk_log, (long)b, (long)o, 0, 0, 0);
}
// pid の子孫を下から SIGKILL してから pid (1.0.332。先に親を消すと子が引き取り役へ付け替わり、ppid で見つからなかった)
static long cg_ppid(long pid);
// sig: SIGKILL (cgroup.kill)・SIGSTOP・SIGCONT (cgroup.freeze・1.1.32)・0 (居るかを数えるだけ)。数えた数を返す
static int cg_sig_tree(long pid, int sig, int depth, long self, int *stop_self) {
    int cnt = 0;
    if (pid <= 1) return 0;
    if (depth < 4) {
        long pd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)"/proc", O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
        if (pd >= 0) {
            unsigned char de[2048];
            long n;
            while ((n = z2_raw_svc(SYS_getdents64, pd, (long)de, sizeof(de), 0, 0, 0)) > 0) {
                for (long o = 0; o < n;) {
                    unsigned short rl = *(unsigned short *)(de + o + 16);
                    const char *dn = (const char *)(de + o + 19);
                    o += rl;
                    if (dn[0] < '1' || dn[0] > '9') continue;
                    long c = 0;
                    for (const char *x = dn; *x >= '0' && *x <= '9'; x++) c = c * 10 + (*x - '0');
                    if (c != pid && cg_ppid(c) == pid) cnt += cg_sig_tree(c, sig, depth + 1, self, stop_self);
                }
            }
            z2_raw_svc(SYS_close, pd, 0, 0, 0, 0, 0);
        }
    }
    // 終わって親の wait を待つだけのもの (ゾンビ) は、本物の cgroup.events の populated と同じく数えない (1.2.215)。
    // crun は始めるのに失敗すると、止めた子を wait する前に populated 0 を待つので、数えると永久に終わらなかった
    if (z2_raw_svc(SYS_kill, pid, 0, 0, 0, 0, 0) == 0 && !rob_owner_gone((int)pid)) { cnt++; if (sig == 9) cg_kill_note(pid, depth); }
    if (pid == self) *stop_self = 1;
    else if (sig) z2_raw_svc(SYS_kill, pid, sig, 0, 0, 0, 0);
    return cnt;
}
static int cg_sig_dir(const char *dir, int sig, int depth, long self, int *stop_self) {  // その cgroup と下の cgroup のプロセスと子孫に sig。数を返す
    char p[Z2P_MAX], b[4096];
    int cnt = 0;
    size_t dl = strlen(dir);
    if (dl + 20 > sizeof(p) || depth > 8) return 0;
    memcpy(p, dir, dl); memcpy(p + dl, "/cgroup.procs", 14);
    long mt = cg_file_mtime(p);
    long f = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    if (f >= 0) {
        long r = z2_raw_svc(SYS_read, f, (long)b, sizeof(b) - 1, 0, 0, 0);
        z2_raw_svc(SYS_close, f, 0, 0, 0, 0, 0);
        if (r > 0) {
            b[r] = 0;
            for (const char *c = b; *c;) {
                while (*c && (*c < '0' || *c > '9')) c++;
                long pid = 0;
                while (*c >= '0' && *c <= '9') pid = pid * 10 + (*c++ - '0');
                if (pid && cg_member(pid, mt)) cnt += cg_sig_tree(pid, sig, 0, self, stop_self);  // 番号を再利用した別のプロセスは消さない (1.0.332)
            }
        }
    }
    long d = z2_raw_svc(SYS_openat, AT_FDCWD, (long)dir, O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
    if (d < 0) return cnt;
    unsigned char de[4096];
    long n;
    while ((n = z2_raw_svc(SYS_getdents64, d, (long)de, sizeof(de), 0, 0, 0)) > 0) {
        for (long o = 0; o < n;) {
            unsigned short rl = *(unsigned short *)(de + o + 16);
            unsigned char ty = de[o + 18];
            const char *dn = (const char *)(de + o + 19);
            o += rl;
            if (ty != 4 /* DT_DIR */ || dn[0] == '.') continue;
            size_t nl = strlen(dn);
            if (dl + nl + 2 > sizeof(p)) continue;
            memcpy(p, dir, dl); p[dl] = '/'; memcpy(p + dl + 1, dn, nl + 1);
            cnt += cg_sig_dir(p, sig, depth + 1, self, stop_self);
        }
    }
    z2_raw_svc(SYS_close, d, 0, 0, 0, 0, 0);
    return cnt;
}
static void cg_kill(const char *killpath) {
    char dir[Z2P_MAX];
    size_t n = strlen(killpath);
    if (n < 12 || n >= sizeof(dir)) return;
    memcpy(dir, killpath, n - 12); dir[n - 12] = 0;  // "/cgroup.kill" を外す
    cg_sig_dir(dir, 9, 0, 0, 0);
}
// cgroup.freeze の書き込みでその cgroup のプロセスと子孫に SIGSTOP・SIGCONT を送り、cgroup.events を更新する。
// crun は events を読まずに戻る。runc は events の frozen を待つ。
// ⚠ 本物の凍結と違い、止めたプロセスは親から見ると停止 (T) に見える。populated は居るプロセスの数から
static void cg_events_write(const char *evpath, int alive, int frozen) {
    char b[48];
    size_t o = put_str_raw(b, alive ? "populated 1\nfrozen " : "populated 0\nfrozen ");
    b[o++] = frozen ? '1' : '0'; b[o++] = '\n';
    long f = z2_raw_svc(SYS_openat, AT_FDCWD, (long)evpath, O_WRONLY | O_TRUNC | O_CLOEXEC, 0, 0, 0);
    if (f >= 0) { z2_raw_svc(SYS_write, f, (long)b, (long)o, 0, 0, 0); z2_raw_svc(SYS_close, f, 0, 0, 0, 0, 0); }
}
static int cg_events_frozen(const char *evpath) {
    char b[128];
    long f = z2_raw_svc(SYS_openat, AT_FDCWD, (long)evpath, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    if (f < 0) return 0;
    long r = z2_raw_svc(SYS_read, f, (long)b, sizeof(b) - 1, 0, 0, 0);
    z2_raw_svc(SYS_close, f, 0, 0, 0, 0, 0);
    if (r <= 0) return 0;
    b[r] = 0;
    for (const char *c = b; *c; c++) if (startswith(c, "frozen 1")) return 1;
    return 0;
}
static long cg_events_update(const char *dir, const char *evpath, int want) {
    int cur = cg_events_frozen(evpath);
    int sig = want != cur ? (want ? SIGSTOP : SIGCONT) : 0;
    long self = sig == SIGSTOP ? z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0) : 0;
    int stop_self = 0;
    int alive = cg_sig_dir(dir, sig, 0, self, &stop_self);
    cg_events_write(evpath, alive, want);
    return stop_self ? self : 0;  // 自分が対象なら、再開を妨げないようロックを放してから止まる
}
static void cg_freeze_unlock(long fd, long stop_self) {
    z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    if (stop_self) z2_raw_svc(SYS_kill, stop_self, SIGSTOP, 0, 0, 0, 0);
}
// 別々の open file description を使い、異なるプロセスの停止・再開と events の読み直しを順に行う。
static long cg_freeze_lock(const char *path, long flags) {
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)path, flags | O_CLOEXEC, 0, 0, 0);
    if (fd < 0) return fd;
    long e;
    do { e = z2_raw_svc(SYS_flock, fd, 2 /* LOCK_EX */, 0, 0, 0, 0); } while (e == -EINTR);
    if (e < 0) { z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); return e; }
    return fd;
}
static void cg_events_sync(const char *evpath) {
    char dir[Z2P_MAX], path[Z2P_MAX], value = 0;
    size_t n = strlen(evpath), suffix = sizeof("/cgroup.events") - 1;
    if (n <= suffix || n >= sizeof(path)) return;
    size_t len = n - suffix;
    memcpy(dir, evpath, len); dir[len] = 0;
    memcpy(path, dir, len); memcpy(path + len, "/cgroup.freeze", sizeof("/cgroup.freeze"));
    long fd = cg_freeze_lock(path, O_RDONLY);
    if (fd < 0) return;
    long stop_self = 0;
    if (z2_raw_svc(SYS_read, fd, (long)&value, 1, 0, 0, 0) == 1 && (value == '0' || value == '1'))
        stop_self = cg_events_update(dir, evpath, value == '1');
    cg_freeze_unlock(fd, stop_self);
}
static int cg_freeze_path(const char *path) {
    const char *root = cg_host();
    return root && startswith(path, root) && path[strlen(root)] == '/' &&
           strlen(path) > strlen(root) + sizeof("/cgroup.freeze") - 1 &&
           endswith_path(path, "/cgroup.freeze");
}
static int cg_freeze_enable(void) {
    if (__atomic_load_n(&g_cg_freeze_filter, __ATOMIC_ACQUIRE)) return 0;
    // このファイルを書こうとするプロセスだけで write を捕まえる。dup や別スレッドからの write も通る。
    static const int nrs[] = { SYS_write, SYS_pwrite64 };
    if (z2trap_install_filter_tsync(nrs, 2, Z2K_TAG) != 0) return -EOPNOTSUPP;
    if (!vm_shared_with_parent()) __atomic_store_n(&g_cg_freeze_filter, 1, __ATOMIC_RELEASE);
    return 0;
}
static int cg_freeze_fd(long fd, char *path) {
    char link[40];
    size_t n = put_str_raw(link, "/proc/self/fd/");
    n += put_dec(link + n, (unsigned long)fd);
    link[n] = 0;
    long len = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)link, (long)path, Z2P_MAX - 1, 0, 0);
    if (len <= 0 || len >= Z2P_MAX - 1) return 0;
    path[len] = 0;
    return cg_freeze_path(path);
}
static long cg_freeze_value(unsigned long addr, unsigned long count, char *value) {
    char buf[4096];
    if (count > sizeof(buf)) return -E2BIG;
    struct { void *base; unsigned long len; } local = { buf, count }, remote = { (void *)addr, count };
    long pid = z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
    if (z2_raw_svc(SYS_process_vm_readv, pid, (long)&local, 1, (long)&remote, 1, 0) != (long)count) return -EFAULT;
    size_t first = 0, end = count;
    while (first < end && (buf[first] == ' ' || (buf[first] >= '\t' && buf[first] <= '\r'))) first++;
    while (end > first && (buf[end - 1] == ' ' || (buf[end - 1] >= '\t' && buf[end - 1] <= '\r'))) end--;
    if (end - first != 1 || (buf[first] != '0' && buf[first] != '1')) return -EINVAL;
    *value = buf[first];
    return 0;
}
static int cg_freeze_write(long nr, unsigned long long *args) {
    if ((nr != SYS_write && nr != SYS_pwrite64) || (int)args[0] < 0 || !args[2]) return 0;
    char path[Z2P_MAX];
    if (!cg_freeze_fd((int)args[0], path)) return 0;
    long held = z2_raw_svc(SYS_fcntl, (int)args[0], F_DUPFD_CLOEXEC, 0, 0, 0, 0);
    if (held < 0) { args[0] = (unsigned long long)held; return 1; }
    if (!cg_freeze_fd(held, path)) {
        z2_raw_svc(SYS_close, held, 0, 0, 0, 0, 0);
        return 0;
    }
    long flags = z2_raw_svc(SYS_fcntl, held, F_GETFL, 0, 0, 0, 0);
    char value[2] = { 0, '\n' };
    long result = flags < 0 || (flags & O_ACCMODE) == O_RDONLY ? -EBADF :
                  nr == SYS_pwrite64 && (long)args[3] < 0 ? -EINVAL :
                  cg_freeze_value(args[1], args[2], value);
    if (result == 0) {
        long fd = cg_freeze_lock(path, O_WRONLY);
        result = fd;
        if (fd >= 0) {
            long stop_self = 0;
            result = z2_raw_svc(SYS_pwrite64, fd, (long)value, sizeof(value), 0, 0, 0);
            if (result == (long)sizeof(value)) {
                z2_raw_svc(SYS_ftruncate, fd, sizeof(value), 0, 0, 0, 0);
                char dir[Z2P_MAX];
                size_t len = strlen(path) - (sizeof("/cgroup.freeze") - 1);
                memcpy(dir, path, len); dir[len] = 0;
                memcpy(path + len, "/cgroup.events", sizeof("/cgroup.events"));
                stop_self = cg_events_update(dir, path, value[0] == '1');
                if (nr == SYS_write) z2_raw_svc(SYS_lseek, held, (long)args[2], 1 /* SEEK_CUR */, 0, 0, 0);
                result = (long)args[2];
            } else if (result >= 0) result = -EIO;
            cg_freeze_unlock(fd, stop_self);
        }
    }
    z2_raw_svc(SYS_close, held, 0, 0, 0, 0, 0);
    args[0] = (unsigned long long)result;
    return 1;
}
static const char *const g_cg_common[][2] = {
    { "cgroup.procs", "" }, { "cgroup.threads", "" }, { "cgroup.subtree_control", "" }, { "cgroup.controllers", CG_CONTROLLERS },
    { "cgroup.max.depth", "max\n" }, { "cgroup.max.descendants", "max\n" }, { "cgroup.stat", "nr_descendants 0\nnr_dying_descendants 0\n" },
    { "cpu.stat", "usage_usec 0\nuser_usec 0\nsystem_usec 0\n" }, { "memory.stat", "anon 0\nfile 0\nkernel 0\nshmem 0\n" },
    { "io.stat", "" }, { "cgroup.pressure", "1\n" },
};
static const char *const g_cg_child[][2] = {
    { "cgroup.type", "domain\n" }, { "cgroup.events", "populated 0\nfrozen 0\n" }, { "cgroup.freeze", "0\n" }, { "cgroup.kill", "" },
    { "memory.current", "0\n" }, { "memory.max", "max\n" }, { "memory.high", "max\n" }, { "memory.low", "0\n" }, { "memory.min", "0\n" },
    { "memory.swap.max", "max\n" }, { "memory.swap.current", "0\n" }, { "memory.oom.group", "0\n" }, { "memory.peak", "0\n" },
    { "memory.events", "low 0\nhigh 0\nmax 0\noom 0\noom_kill 0\n" }, { "pids.current", "0\n" }, { "pids.max", "max\n" },
    { "pids.events", "max 0\n" }, { "cpu.max", "max 100000\n" }, { "cpu.weight", "100\n" }, { "cpu.weight.nice", "0\n" },
    { "cpuset.cpus", "" }, { "cpuset.mems", "" }, { "io.max", "" }, { "io.weight", "default 100\n" },
};
static void cg_populate(const char *h, int root) {
    long d = z2_raw_svc(SYS_openat, AT_FDCWD, (long)h, O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
    if (d < 0) return;
    for (unsigned i = 0; i < sizeof(g_cg_common) / sizeof(g_cg_common[0]); i++) cg_file(d, g_cg_common[i][0], g_cg_common[i][1]);
    if (!root) for (unsigned i = 0; i < sizeof(g_cg_child) / sizeof(g_cg_child[0]); i++) cg_file(d, g_cg_child[i][0], g_cg_child[i][1]);
    z2_raw_svc(SYS_close, d, 0, 0, 0, 0, 0);
}
// 最初の起動: 置き場を作って /sys/fs/cgroup に差し込む (利用者が自分で差し込んでいれば何もしない)
static void cg_init(void) {
    if (!g_z2p.root_len) return;
    for (int i = 0; i < g_z2p.nbinds; i++) if (streq(g_z2p.binds[i].guest, "/sys/fs/cgroup")) return;
    char h[Z2P_MAX];
    if (to_host("/dev/shm", 1, h) < 0) return;
    size_t l = strlen(h);
    if (l + sizeof(CG_DIRNAME) > sizeof(h)) return;
    memcpy(h + l, CG_DIRNAME, sizeof(CG_DIRNAME));
    long e = z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)h, 0755, 0, 0, 0);
    if (e < 0 && e != -EEXIST) return;
    cg_populate(h, 1);
    z2p_add_bind(h, "/sys/fs/cgroup", 0);
}
static const char *cg_host(void) {  // 置き場のホストのパス (mount -t cgroup2 用。無ければ 0)
    for (int i = 0; i < g_z2p.nbinds; i++) if (cg_is_root(g_z2p.binds[i].host)) return g_z2p.binds[i].host;
    return 0;
}
// rmdir: 中が制御ファイルだけなら消してから外す
static long cg_rmdir(const char *h) {
    long d = z2_raw_svc(SYS_openat, AT_FDCWD, (long)h, O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
    if (d < 0) return d;
    unsigned char de[2048];
    long n, busy = 0;
    while ((n = z2_raw_svc(SYS_getdents64, d, (long)de, sizeof(de), 0, 0, 0)) > 0)
        for (long off = 0; off < n;) {
            unsigned short reclen = *(unsigned short *)(de + off + 16);
            unsigned char type = de[off + 18];
            const char *dn = (const char *)(de + off + 19);
            off += reclen;
            if (streq(dn, ".") || streq(dn, "..")) continue;
            if (type == 4 /* DT_DIR */) busy = 1;
        }
    if (busy) { z2_raw_svc(SYS_close, d, 0, 0, 0, 0, 0); return -EBUSY; }  // 本物も子の cgroup があれば EBUSY
    z2_raw_svc(SYS_lseek, d, 0, 0, 0, 0, 0);
    while ((n = z2_raw_svc(SYS_getdents64, d, (long)de, sizeof(de), 0, 0, 0)) > 0)
        for (long off = 0; off < n;) {
            unsigned short reclen = *(unsigned short *)(de + off + 16);
            const char *dn = (const char *)(de + off + 19);
            off += reclen;
            if (!streq(dn, ".") && !streq(dn, "..")) z2_raw_svc(SYS_unlinkat, d, (long)dn, 0, 0, 0, 0);
        }
    z2_raw_svc(SYS_close, d, 0, 0, 0, 0, 0);
    return z2_raw_svc(SYS_unlinkat, AT_FDCWD, (long)h, 0x200 /* AT_REMOVEDIR */, 0, 0, 0);
}
// /proc/<pid>/cmdline (ホストのパス): z2k は起動し直しの引数の場所をプログラムの引数で書き直し、残りを 0 で埋める。
// カーネルはその 0 も空の引数として返すので (crun は /proc/self/cmdline から引数を組み直す)、末尾の埋めた分を落とす。
// 自分なら引数の数 (g_cmd_argc) で正確に、ほかのプロセスは末尾の 0 の並びを 1 つにする (⚠ 最後の引数が空の文字列なら消える)
static long g_cmd_argc = -1;
static int g_cmd_lock;
static long cmdline_open(const char *h, long flags) {
    if (!startswith(h, "/proc/")) return -ENOENT;
    const char *q = h + 6;
    long pid = 0, self = z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
    if (startswith(q, "self/")) { pid = self; q += 5; }
    else if (startswith(q, "thread-self/")) { pid = self; q += 12; }
    else { if (*q < '0' || *q > '9') return -ENOENT; while (*q >= '0' && *q <= '9') pid = pid * 10 + (*q++ - '0'); if (*q++ != '/') return -ENOENT; }
    if (!streq(q, "cmdline")) return -ENOENT;
    static char buf[131072];
    while (__atomic_exchange_n(&g_cmd_lock, 1, __ATOMIC_ACQUIRE)) {}
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)h, O_RDONLY | O_CLOEXEC, 0, 0, 0), n = 0, k = 0;
    if (fd >= 0) {
        while (n < (long)sizeof(buf) && (k = z2_raw_svc(SYS_read, fd, (long)(buf + n), (long)sizeof(buf) - n, 0, 0, 0)) > 0) n += k;
        z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    }
    long ret = -ENOENT;  // 読めない・大きすぎる: 本物に任せる
    if (fd >= 0 && k >= 0 && n < (long)sizeof(buf)) {
        long len = n;
        if (pid == self && g_cmd_argc >= 0) {  // 引数の数だけ数える
            long c = 0, i = 0;
            for (; i < n && c < g_cmd_argc; i++) if (!buf[i]) c++;
            if (c == g_cmd_argc) len = i;
        } else {
            while (len > 1 && !buf[len - 1] && !buf[len - 2]) len--;
        }
        char nm[40];
        size_t no = put_str_raw(nm, "z2k-cmdline-");
        nm[no + put_dec(nm + no, (unsigned long)pid)] = 0;
        long mfd = z2_raw_svc(SYS_memfd_create, (long)nm, (flags & O_CLOEXEC) ? 1 : 0, 0, 0, 0, 0);
        if (mfd >= 0 && (z2_raw_svc(SYS_write, mfd, (long)buf, len, 0, 0, 0) != len || z2_raw_svc(SYS_lseek, mfd, 0, 0, 0, 0, 0) < 0)) {
            z2_raw_svc(SYS_close, mfd, 0, 0, 0, 0, 0);
            mfd = -EIO;
        }
        ret = mfd;
    }
    __atomic_store_n(&g_cmd_lock, 0, __ATOMIC_RELEASE);
    return ret;
}
// exec の前: exec で閉じない cmdline の写し (memfd "z2k-cmdline-<pid>") を、同じ番号のまま本物の /proc/<pid>/cmdline に
// 開き直す。本物は読んだ時点の中身を返す (`tr … < /proc/self/cmdline` はシェルが exec の前に開き、exec した後の tr が読む)。
// 写しのままだと exec の前の中身になる。開き直した後は末尾の埋めた 0 も見えるが、exec の後の中身ではある
static void cmdline_reopen_fds(void) {
    long d = z2_raw_svc(SYS_openat, AT_FDCWD, (long)"/proc/self/fd", O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
    if (d < 0) return;
    char db[2048];
    long n;
    while ((n = z2_raw_svc(SYS_getdents64, d, (long)db, sizeof(db), 0, 0, 0)) > 0) {
        for (long o = 0; o < n;) {
            unsigned short rl = *(unsigned short *)(db + o + 16);
            const char *nm = db + o + 19;
            o += rl;
            long fd = 0;
            const char *q = nm;
            if (*q < '0' || *q > '9') continue;
            while (*q >= '0' && *q <= '9') fd = fd * 10 + (*q++ - '0');
            if (fd == d) continue;
            char lnk[40], l[96];
            size_t lo = put_str_raw(lnk, "/proc/self/fd/");
            lo += put_dec(lnk + lo, (unsigned long)fd);
            lnk[lo] = 0;
            long k = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)lnk, (long)l, sizeof(l) - 1, 0, 0);
            if (k <= 0) continue;
            l[k] = 0;
            if (!startswith(l, "/memfd:z2k-cmdline-")) continue;
            long fl = z2_raw_svc(SYS_fcntl, fd, 1 /* F_GETFD */, 0, 0, 0, 0);
            if (fl < 0 || (fl & 1)) continue;  // exec で閉じるものはそのまま
            char p[48];
            size_t po = put_str_raw(p, "/proc/");
            const char *v = l + 19;
            while (*v >= '0' && *v <= '9' && po < 30) p[po++] = *v++;
            po += put_str_raw(p + po, "/cmdline");
            long f = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDONLY, 0, 0, 0);
            if (f < 0) continue;
            long pos = z2_raw_svc(SYS_lseek, fd, 0, 1 /* SEEK_CUR */, 0, 0, 0);
            if (pos > 0) z2_raw_svc(SYS_lseek, f, pos, 0, 0, 0, 0);
            z2_raw_svc(SYS_dup3, f, fd, 0, 0, 0, 0);
            z2_raw_svc(SYS_close, f, 0, 0, 0, 0, 0);
        }
    }
    z2_raw_svc(SYS_close, d, 0, 0, 0, 0, 0);
}
// dir (置き場の中のホストのパス) とその下で、cgroup.procs に pid が書かれた cgroup を探す。見つかれば dir の中の位置を rel に
// (置き場の根なら "")。スタックは処理役の専用スタック (128KB) なので 1 段 6KB ほどに抑える
static int cg_find_pid(char *dir, size_t dl, size_t root_len, long pid, int depth) {
    if (depth > 8 || dl + 16 > Z2P_MAX) return 0;
    char b[1536];
    memcpy(dir + dl, "/cgroup.procs", 14);
    long mt = cg_file_mtime(dir);
    long f = z2_raw_svc(SYS_openat, AT_FDCWD, (long)dir, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    dir[dl] = 0;
    if (f >= 0) {
        long r = z2_raw_svc(SYS_read, f, (long)b, sizeof(b) - 1, 0, 0, 0);
        z2_raw_svc(SYS_close, f, 0, 0, 0, 0, 0);
        if (r > 0) {
            b[r] = 0;
            for (const char *c = b; *c;) {
                while (*c && (*c < '0' || *c > '9')) c++;
                long v = 0;
                while (*c >= '0' && *c <= '9') v = v * 10 + (*c++ - '0');
                if (v == pid && dl > root_len && cg_member(pid, mt)) return 1;  // 根の cgroup.procs は見ない (誰も書かなければ全員が根)
            }
        }
    }
    long d = z2_raw_svc(SYS_openat, AT_FDCWD, (long)dir, O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
    if (d < 0) return 0;
    unsigned char de[1024];
    long n;
    int found = 0;
    while (!found && (n = z2_raw_svc(SYS_getdents64, d, (long)de, sizeof(de), 0, 0, 0)) > 0) {
        for (long o = 0; o < n && !found;) {
            unsigned short rl = *(unsigned short *)(de + o + 16);
            unsigned char ty = de[o + 18];
            const char *dn = (const char *)(de + o + 19);
            o += rl;
            if (ty != 4 /* DT_DIR */ || dn[0] == '.') continue;
            size_t nl = strlen(dn);
            if (dl + nl + 2 >= Z2P_MAX) continue;
            dir[dl] = '/'; memcpy(dir + dl + 1, dn, nl + 1);
            found = cg_find_pid(dir, dl + 1 + nl, root_len, pid, depth + 1);
            if (!found) dir[dl] = 0;
        }
    }
    z2_raw_svc(SYS_close, d, 0, 0, 0, 0, 0);
    return found;
}
static long cg_ppid(long pid) {  // /proc/<pid>/stat の ppid (無ければ 0)
    char p[40], b[512];
    size_t k = put_str_raw(p, "/proc/"); k += put_dec(p + k, (unsigned long)pid); put_str_raw(p + k, "/stat");
    long f = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    if (f < 0) return 0;
    long r = z2_raw_svc(SYS_read, f, (long)b, sizeof(b) - 1, 0, 0, 0);
    z2_raw_svc(SYS_close, f, 0, 0, 0, 0, 0);
    if (r <= 0) return 0;
    b[r] = 0;
    const char *q = 0;
    for (const char *c = b; *c; c++) if (*c == ')') q = c;
    if (!q || !q[1] || !q[2] || !q[3]) return 0;
    long v = 0;
    for (const char *c = q + 4; *c >= '0' && *c <= '9'; c++) v = v * 10 + (*c - '0');
    return v;
}
// cgroup.procs を読む: 書かれた pid のうち仲間 (cg_member) だけの memfd。作れなければ負 (本物のファイルを開く)
static long cg_procs_open(const char *h, long flags) {
    char b[4096], o[4096];
    long mt = cg_file_mtime(h);
    long f = z2_raw_svc(SYS_openat, AT_FDCWD, (long)h, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    if (f < 0) return f;
    long r = z2_raw_svc(SYS_read, f, (long)b, sizeof(b) - 1, 0, 0, 0);
    z2_raw_svc(SYS_close, f, 0, 0, 0, 0, 0);
    if (r < 0) return r;
    b[r] = 0;
    size_t ol = 0;
    for (const char *c = b; *c;) {
        while (*c && (*c < '0' || *c > '9')) c++;
        long pid = 0;
        while (*c >= '0' && *c <= '9') pid = pid * 10 + (*c++ - '0');
        if (pid && cg_member(pid, mt) && ol + 24 < sizeof(o)) { ol += put_dec(o + ol, (unsigned long)pid); o[ol++] = '\n'; }
    }
    long mfd = z2_raw_svc(SYS_memfd_create, (long)CG_PROCS_MEMFD, (flags & O_CLOEXEC) ? 1 : 0, 0, 0, 0, 0);
    if (mfd < 0) return mfd;
    if (ol) z2_raw_svc(SYS_write, mfd, (long)o, (long)ol, 0, 0, 0);
    z2_raw_svc(SYS_lseek, mfd, 0, 0, 0, 0, 0);
    return mfd;
}
// /proc/<pid>/cgroup (ホストのパス) なら "0::<cgroup>" の memfd。cgroup は cgroup.procs にその pid か先祖が書かれた所
// (本物は子が親の cgroup を受け継ぐ。1.0.326。それまではいつも "0::/" で、Docker の shim がコンテナの
// memory.events を根に探して見張れなかった)。z2k はコンテナの中にも木を丸ごと差し込むので、名前空間の中でも根からの位置で答える
// CLONE_PARENT で作った子を、自分 (か祖先) の cgroup の cgroup.procs に足す (1.1.32)。本物では子は作った側の cgroup に入るが、
// z2k の cgroup は「書いた pid とその子孫 (/proc の親子)」なので、CLONE_PARENT の子は親子をたどれず外れた。
// runc は cgroup.procs に init の最初の段の pid を書き、本当の init は最初の段から CLONE_PARENT で作られるので、
// コンテナが cgroup に居ないことになり、pause (cgroup.freeze) が誰も止めなかった
static void cg_adopt_child(long child) {
    const char *root = cg_host();
    if (!root || child <= 1) return;
    char dir[Z2P_MAX], b[24];
    size_t rl = strlen(root);
    if (rl >= Z2P_MAX - 16) return;
    long pid = z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
    for (int up = 0; up < 32 && pid > 1; up++, pid = cg_ppid(pid)) {
        memcpy(dir, root, rl + 1);
        if (!cg_find_pid(dir, rl, rl, pid, 0)) continue;
        size_t dl = strlen(dir);
        if (dl + 16 > sizeof(dir)) return;
        memcpy(dir + dl, "/cgroup.procs", 14);
        long f = z2_raw_svc(SYS_openat, AT_FDCWD, (long)dir, O_WRONLY | O_APPEND | O_CLOEXEC, 0, 0, 0);
        if (f < 0) return;
        b[0] = '\n';  // 前の行に改行が無いこともある (runc は pid だけを書く)
        size_t o = 1 + put_dec(b + 1, (unsigned long)child);
        b[o++] = '\n';
        z2_raw_svc(SYS_write, f, (long)b, (long)o, 0, 0, 0);
        z2_raw_svc(SYS_close, f, 0, 0, 0, 0, 0);
        return;
    }
}
static long cg_proc_open(const char *h, long flags) {
    if (!startswith(h, "/proc/")) return -ENOENT;
    const char *q = h + 6;
    long pid = 0;
    if (startswith(q, "self/")) q += 5;
    else if (startswith(q, "thread-self/")) q += 12;
    else { if (*q < '0' || *q > '9') return -ENOENT; while (*q >= '0' && *q <= '9') pid = pid * 10 + (*q++ - '0'); if (*q++ != '/') return -ENOENT; }
    if (startswith(q, "task/")) { q += 5; while (*q >= '0' && *q <= '9') q++; if (*q++ != '/') return -ENOENT; }
    if (!streq(q, "cgroup")) return -ENOENT;
    if (!pid) pid = z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
    char line[Z2P_MAX + 8];
    size_t ll = put_str_raw(line, "0::/");
    const char *root = cg_host();
    if (root) {
        char dir[Z2P_MAX];
        size_t rl = strlen(root);
        if (rl < Z2P_MAX - 16) {
            for (int up = 0; up < 32 && pid > 1; up++, pid = cg_ppid(pid)) {
                memcpy(dir, root, rl + 1);
                if (cg_find_pid(dir, rl, rl, pid, 0)) {
                    size_t sl = strlen(dir + rl + 1);
                    if (ll + sl + 2 < sizeof(line)) { memcpy(line + ll, dir + rl + 1, sl); ll += sl; }
                    break;
                }
            }
        }
    }
    line[ll++] = '\n';
    long mfd = z2_raw_svc(SYS_memfd_create, (long)"z2k-cgroup", (flags & O_CLOEXEC) ? 1 : 0, 0, 0, 0, 0);
    if (mfd < 0) return mfd;
    z2_raw_svc(SYS_write, mfd, (long)line, (long)ll, 0, 0, 0);
    z2_raw_svc(SYS_lseek, mfd, 0, 0, 0, 0, 0);
    return mfd;
}

// mknod の装置 (root の見せかけのとき): Android のアプリは作れないので、よく使う文字の装置はホストの同じものを
// その場所へ差し込む (mount の表に足す。z2ns.h の mnt_dev_node)。場所には空のファイルを置く (一覧に出るように)
static long mnt_dev_node(const char *guest, const char *hostdev);
static const struct { unsigned char ma, mi; const char *p; } g_devt[] = {
    { 1, 3, "/dev/null" }, { 1, 5, "/dev/zero" }, { 1, 7, "/dev/full" }, { 1, 8, "/dev/random" }, { 1, 9, "/dev/urandom" },
    { 5, 0, "/dev/tty" }, { 5, 2, "/dev/ptmx" }, { 10, 229, "/dev/fuse" },
};
static const char *dev_name_of(unsigned long dev) {
    unsigned long ma = (dev >> 8) & 0xfff, mi = (dev & 0xff) | ((dev >> 12) & 0xfff00);
    for (unsigned i = 0; i < sizeof(g_devt) / sizeof(g_devt[0]); i++) if (g_devt[i].ma == ma && g_devt[i].mi == mi) return g_devt[i].p;
    return 0;
}

// Android のアプリが stat を断られる装置 (/dev/full・/dev/fuse など。null・zero は通る) の stat を作る。
// 上の表の装置だけ。種類は文字の装置・0666・root の持ち物、番号は本物と同じ。ほかの欄は /dev/null のもの。
// crun は mknod した装置を開いて fstat し、種類と番号を確かめる (違えば止まる)。
// host は装置のホストのパス、nr は SYS_fstat・SYS_newfstatat (struct stat)・SYS_statx (struct statx)
// /proc の中で Android が stat を断るファイル (crun は maskedPaths・readonlyPaths で開いて fstat してから /dev/null を
// 重ねる)。本物と同じ普通のファイルの権限で、ほかの欄は stat できる /proc のファイルのもの
static const struct { const char *p; unsigned int mode; } g_procdeny[] = {
    { "/proc/keys", 0100444 }, { "/proc/timer_list", 0100444 }, { "/proc/sysrq-trigger", 0100200 }, { "/proc/kcore", 0100400 },
};
static long dev_fake_stat(long nr, const char *host, unsigned long long buf) {
    int k = -1;
    for (unsigned i = 0; i < sizeof(g_devt) / sizeof(g_devt[0]); i++) if (streq(host, g_devt[i].p)) k = (int)i;
    if (k < 0 && buf && ((startswith(host, "/proc/") && host[6] && (host[6] < '0' || host[6] > '9')) || startswith(host, "/sys/"))) {
        // 表に無い /proc の中のもの (podman の maskedPaths は /proc/interrupts なども並べる): 断られるのが在る印。
        // フォルダとして開ければフォルダ (0555)、でなければ読むだけの普通のファイル (0444)
        unsigned int mode = 0100444;
        for (unsigned i = 0; i < sizeof(g_procdeny) / sizeof(g_procdeny[0]); i++) if (streq(host, g_procdeny[i].p)) mode = g_procdeny[i].mode;
        long dfd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)host, 010000000 /* O_PATH */ | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
        if (dfd >= 0) { z2_raw_svc(SYS_close, dfd, 0, 0, 0, 0, 0); mode = 040555; }
        else if (dfd == -ENOENT) return -EACCES;
        {
            // ひな形は stat できる /proc のファイル (端末によって /proc/version なども断られる)。どれも駄目なら一から
            static const char *const tpl[] = { "/proc/cpuinfo", "/proc/meminfo", "/proc/self/stat" };
            long e = -1;
            for (unsigned t = 0; t < 3 && e < 0; t++)
                e = nr == SYS_statx
                    ? z2_raw_svc(SYS_statx, AT_FDCWD, (long)tpl[t], 0, 0x7ff, (long)buf, 0)
                    : z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)tpl[t], (long)buf, 0, 0, 0);
            if (e < 0) {
                unsigned char *z = (unsigned char *)buf;
                for (unsigned j = 0; j < (nr == SYS_statx ? 256u : Z2ST_WORDS * 8u); j++) z[j] = 0;
                if (nr == SYS_statx) { *(unsigned int *)buf = 0x7ff; *(unsigned int *)(buf + 4) = 1024; *(unsigned int *)(buf + 16) = 1; }
                else { z2st_set_nlink((void *)buf, 1); z2st_set_blksize((void *)buf, 1024); }  // st_nlink・st_blksize
            }
            if (nr == SYS_statx) *(unsigned short *)(buf + 28) = (unsigned short)mode;
            else z2st_set_mode((void *)buf, mode);
            return 0;
        }
    }
    if (k < 0 || !buf) return -EACCES;
    unsigned int ma = g_devt[k].ma, mi = g_devt[k].mi;
    if (nr == SYS_statx) {
        long e = z2_raw_svc(SYS_statx, AT_FDCWD, (long)"/dev/null", 0, 0x7ff /* STATX_BASIC_STATS */, (long)buf, 0);
        if (e < 0) return e;
        *(unsigned short *)(buf + 28) = 0020666;  // stx_mode
        *(unsigned int *)(buf + 20) = 0;           // stx_uid
        *(unsigned int *)(buf + 24) = 0;           // stx_gid
        *(unsigned int *)(buf + 128) = ma;         // stx_rdev_major
        *(unsigned int *)(buf + 132) = mi;         // stx_rdev_minor
        return 0;
    }
    long e = z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)"/dev/null", (long)buf, 0, 0, 0);
    if (e < 0) return e;
    z2st_set_mode((void *)buf, 0020666);
    z2st_set_uid((void *)buf, 0);
    z2st_set_gid((void *)buf, 0);
    z2st_set_rdev((void *)buf, ((unsigned long)ma << 8) | (mi & 0xff) | ((unsigned long)(mi & ~0xffu) << 12));
    return 0;
}
// fd の指す装置について dev_fake_stat (fstat・statx などの AT_EMPTY_PATH が EACCES で断られたとき)。nr は書く形
static long dev_fake_fstat_nr(long nr, long fd, unsigned long long buf) {
    char lnk[40], l[64];
    size_t lo = put_str_raw(lnk, "/proc/self/fd/");
    lo += put_dec(lnk + lo, (unsigned long)fd);
    lnk[lo] = 0;
    long n = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)lnk, (long)l, sizeof(l) - 1, 0, 0);
    if (n <= 0) return -EACCES;
    l[n] = 0;
    return dev_fake_stat(nr, l, buf);
}
static long dev_fake_fstat(long fd, unsigned long long buf) { return dev_fake_fstat_nr(SYS_fstat, fd, buf); }
// newfstatat・statx の AT_EMPTY_PATH (crun は O_PATH で開いた /proc/keys を statx(fd, "", AT_EMPTY_PATH) で確かめる)
static long empty_path_fake(long nr, const unsigned long long *r, long ret) {
    if (ret != -EACCES || (nr != SYS_newfstatat && nr != SYS_statx)) return ret;
    unsigned long fl = nr == SYS_statx ? r[2] : r[3];
    const char *p = (const char *)r[1];
    if (!(fl & 0x1000 /* AT_EMPTY_PATH */) || !p || p[0] || (long)(int)r[0] < 0) return ret;
    return dev_fake_fstat_nr(nr, (long)(int)r[0], nr == SYS_statx ? r[4] : r[2]);
}

// ---- SELinux の印を見せない (§selx・1.1.15) -------------------------------------------------------------
// Android はどのファイルにも security.selinux (u:object_r:app_data_file:…) を付けていて、そのまま見せると、ゲストは
// SELinux を使う Linux の上にいると見る。xattr を写すプログラムがその印まで写そうとして断られる (crun は tmpfs を
// 重ねる前の中身を写すとき (podman の tmpcopyup)、「fsetxattr `security.selinux` to `lock`: Permission denied」で止まった)。
// SELinux を使わない Linux と同じく、一覧から外し、読み出しは ENODATA にする (書き込みはそのまま)
#define SELX_NAME "security.selinux"
static long selx_strip(char *buf, long n) {  // 一覧 (名前\0 の並び) から外した後の長さ
    long o = 0;
    for (long i = 0; i < n;) {
        long l = 0;
        while (i + l < n && buf[i + l]) l++;
        l++;  // \0 まで
        if (!(l == (long)sizeof(SELX_NAME) && !memcmp(buf + i, SELX_NAME, sizeof(SELX_NAME)))) {
            if (o != i) memmove(buf + o, buf + i, (size_t)l);
            o += l;
        }
        i += l;
    }
    return o;
}
// listxattr 系の答えを直す。size = 0 (大きさだけ聞く) なら、印があるかを getxattr 系で確かめて引く
static long selx_list_fix(long ret, char *buf, long size, long gnr, long target) {
    if (ret <= 0) return ret;
    if (size > 0 && buf) return selx_strip(buf, ret);
    long g = z2_raw_svc(gnr, target, (long)SELX_NAME, 0, 0, 0, 0);
    return g >= 0 ? ret - (long)sizeof(SELX_NAME) : ret;
}

// ---- アプリが書けない xattr の名前を user.* へ読み替える (パス版・fd 版の共通) -------------------------------
// OverlayFS の印は trusted.overlay.* でなく user.overlay.* に置く (アプリは trusted.* を書けない・読めない)。
// ファイルの capability (security.capability) は、root の見せかけなら user.security.capability に置く (1.1.15)。
// 本物の root は書けるが、Android はアプリに security.* を書かせない (EPERM)。openSUSE などのイメージは newgidmap に
// 付いていて、Podman が層を展開できなかった。カーネルはどちらにしても効かせないので、書いた値を読めれば足りる。
// apk は展開した一時ファイルを開いて fsetxattr で付けるので、fd 版も同じに読み替える (Alpine の
// gstreamer-ptp-helper などで「Failed to set xattrs」が出て、apk の操作が毎回失敗で終わっていた・1.2.108)
// 読み替えたら buf (300 バイト) を、そのままなら name を返す
static const char *xattr_host_name(const char *name, char *buf) {
    if (!name) return name;
    if (startswith(name, "trusted.overlay.") && strlen(name) < 300 - 8) {
        size_t o = put_str_raw(buf, "user.");
        put_str_raw(buf + o, name + 8);
        return buf;
    }
    if (g_fakeroot && streq(name, "security.capability")) {
        put_str_raw(buf, "user.security.capability");
        return buf;
    }
    return name;
}
// selinuxfs を読み取り専用に見せる (§selx の続き・1.1.39)。go-selinux (runc・Podman)・libselinux は /sys/fs/selinux の statfs が
// selinuxfs (SELINUX_MAGIC) で、かつ読み取り専用でなければ SELinux が有効と見る。有効だとコンテナの init がラベルを
// /proc/thread-self/attr/exec に書く (go-selinux はラベルが空でも書く) が、Android はアプリにそれを許さない (EACCES)。
// Alpine の runc 1.2.2 が「can't set process label: write /proc/thread-self/attr/exec: permission denied」で止まった
// (--security-opt label=disable でも同じ)。コンテナの中の Linux と同じく selinuxfs を読み取り専用に見せて、無効と読ませる
// (Docker・Podman はコンテナの /sys/fs/selinux を ro で mount し、libselinux・go-selinux はそれを「無効」と読む)。
// buf は struct statfs (aarch64: f_type が 0 番目・f_flags が 10 番目の long)
static void selinuxfs_ro(void *buf) {
    long *st = buf;
    if ((unsigned long)st[0] == 0xf97cff8cul) st[10] |= 1;  // SELINUX_MAGIC なら f_flags に ST_RDONLY
}

// rootfs の読み替え。処理したら 1 を返して *ret に戻り値
static int fz_path(long nr, unsigned long long *r, long *ret, unsigned long long *a, char *buf);
static long fdev_open(long flags);
static int fz_mounts_kind(const char *p);
static long fz_mounts_open(int kind, long flags);
static int fuse_active(void);
static int g_fuse_mu;
static void fz_lock(int *m);
static void fz_unlock(int *m);
static int netns_is_alive(const char *h);  // z2ns.h (§vnet)
// mount(2) で足したバインドの先そのもの (本物ではマウント先は unlink・rmdir・rename できない = EBUSY)。
// Podman は名前空間を bind で取っておいた後、必ず os.RemoveAll(そのファイル) を呼ぶ (「使用中なら何も起きない」前提)。
// 消せてしまうと netavark がそのファイルを開けない。起動時の -b (~/.cache など) は今までどおり消せる
static int vnet_sysctl(char *h, int is_open, long flags, long *ret);  // /proc/sys/net (§vnet N4・z2net.h)
static int mnt_busy(long dirfd, const char *path) {
    if (!path) return 0;
    int any = 0;
    for (int i = 0; i < g_z2p.nbinds && !any; i++) any = g_z2p.binds[i].mnt;
    if (!any) return 0;
    char h[Z2P_MAX], g[Z2P_MAX];
    if (z2p_resolve_at2(dirfd, path, 0, h, g) < 0) return 0;
    size_t gl = strlen(g);
    for (int i = 0; i < g_z2p.nbinds; i++)
        if (g_z2p.binds[i].mnt && g_z2p.binds[i].glen == gl && !memcmp(g_z2p.binds[i].guest, g, gl)) return 1;
    return 0;
}
// faccessat2 (439) の代わり (1.1.32)。Android はアプリに faccessat2 を通さず ENOSYS を返す。glibc の faccessat は
// ENOSYS なら自分で代わりの手順に移るが、syscall を直接呼ぶもの (Rust の rustix など) は「無い」とだけ受け取る。
// runc 1.5 の libpathrs は /proc/thread-self があるかを faccessat2 (AT_SYMLINK_NOFOLLOW) で確かめていて、
// 全部 ENOSYS だと /proc を開き直す道を繰り返してスタックを使い切っていた。
// AT_SYMLINK_NOFOLLOW・AT_EMPTY_PATH が無ければ faccessat と同じ (Android のアプリは実の uid と実効の uid が同じなので
// AT_EACCESS も変わらない)。あれば stat で確かめ、シンボリックリンクそのものは 0777 なので可、それ以外は faccessat で答える
static long faccessat2_emul(const unsigned long long *a) {
    long dfd = (long)(int)a[0], mode = (long)(int)a[2], fl = (long)(int)a[3];
    const char *p = (const char *)a[1];
    if (fl & ~0x1300L /* AT_SYMLINK_NOFOLLOW・AT_EACCESS・AT_EMPTY_PATH */) return -EINVAL;
    if (mode & ~7L) return -EINVAL;
    if (!p) return -EFAULT;
    if (!(fl & 0x1100)) return sc(SYS_faccessat, dfd, (long)p, mode, 0, 0, 0);
    unsigned long st[Z2ST_WORDS];
    long e = sc(SYS_newfstatat, dfd, (long)p, (long)st, fl & 0x1100, 0, 0);
    // Android は /proc/stat などの stat を SELinux で断る (EACCES) が、faccessat (たどる形) なら答える。
    // libpathrs は faccessat2(/proc の fd, "stat", F_OK, AT_SYMLINK_NOFOLLOW) で subset=pid かを見分けていて、
    // EACCES だと subset と誤り、無いファイル (/proc/self/setgroups) で「subset でない /proc」を開き直し続けて fd を使い切った
    if (e == -EACCES && p[0]) return sc(SYS_faccessat, dfd, (long)p, mode, 0, 0, 0);
    if (e < 0 || !mode) return e;
    if ((z2st_mode(st) & 0170000) == 0120000) return 0;  // AT_SYMLINK_NOFOLLOW でリンクそのもの
    if (p[0]) return sc(SYS_faccessat, dfd, (long)p, mode, 0, 0, 0);
    char fp[40];  // AT_EMPTY_PATH: dirfd そのもの
    size_t fo = 0;
    if (dfd == AT_FDCWD) fp[fo++] = '.';
    else { fo = put_str_raw(fp, "/proc/self/fd/"); fo += put_dec(fp + fo, (unsigned long)dfd); }
    fp[fo] = 0;
    return sc(SYS_faccessat, AT_FDCWD, (long)fp, mode, 0, 0, 0);
}
// 相対パスが fd のリンクを指しうる形か: 数字だけ (fd のフォルダからの番号) か、…fd/<数字> で終わる
static int fd_tail(const char *p) {
    size_t l = strlen(p), k = l;
    while (k > 0 && p[k - 1] >= '0' && p[k - 1] <= '9') k--;
    if (k == l) return 0;
    return k == 0 || (k >= 3 && !memcmp(p + k - 3, "fd/", 3));
}
// /proc の中の自分の fd のリンク (self・thread-self・自分の pid とその task。"/proc/./" も) なら fd の番号。ほかは -1
static long proc_own_fd(const char *p) {
    if (!startswith(p, "/proc/")) return -1;
    const char *q = p + 6;
    while (startswith(q, "./")) q += 2;
    if (startswith(q, "self/")) q += 5;
    else if (startswith(q, "thread-self/")) q += 12;
    else {
        long v = 0;
        if (*q < '0' || *q > '9') return -1;
        while (*q >= '0' && *q <= '9') v = v * 10 + (*q++ - '0');
        if (*q++ != '/' || v != sc(SYS_getpid, 0, 0, 0, 0, 0, 0)) return -1;
        if (startswith(q, "task/")) {
            q += 5;
            while (*q >= '0' && *q <= '9') q++;
            if (*q++ != '/') return -1;
        }
    }
    if (!startswith(q, "fd/")) return -1;
    q += 3;
    if (*q < '0' || *q > '9') return -1;
    long fd = 0;
    while (*q >= '0' && *q <= '9') fd = fd * 10 + (*q++ - '0');
    return *q ? -1 : fd;
}
// readlinkat: /proc の中のリンク (fd・cwd など) はホストのパスを指すので、ゲストのパスに戻す。lnk はリンクのホストのパス
// ⚠ 呼んだ側のバッファで読むと途中で切れる (ホストのパスの方が長い。readlink は lstat の
//   st_size か小さな既定の大きさで読み始め、足りたと思って止まる)。自分の大きなバッファで
//   読み直してから戻し、相手のバッファの大きさで切る (z2root 0.8.57 と同じ)
static void proc_link_guest(const char *lnk, char *buf, size_t cap, long *ret) {
    char hb[Z2P_MAX], gb[Z2P_MAX];
    long n = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)lnk, (long)hb, sizeof(hb) - 1, 0, 0);
    if (n <= 0 || hb[0] != '/') return;
    hb[n] = 0;
    // 自分の cwd が FUSE のマウント先の中 (z2p_vcwd) なら、本物 (マウント先) ではなくそのフォルダ
    long ffd = g_fdg_n ? proc_own_fd(lnk) : -1;  // 自分の fd: 開いたときに覚えたゲストのパス (同じホストのバインドが複数あるとき)
    if (z2p_vcwd[0] && proc_pid_of(lnk, "cwd") == sc(SYS_getpid, 0, 0, 0, 0, 0, 0)) z2p_guest_cwd(gb);
    else if (!(ffd >= 0 && z2p_fdg_find(ffd, hb, gb))) z2p_unmap(hb, gb);
    size_t gl = strlen(gb);
    if (gl > cap) gl = cap;
    memcpy(buf, gb, gl);
    *ret = (long)gl;
}
// Opt-in guest ownership metadata. This changes stat results, never Android credentials
// or access checks. Restrict writes to the private rootfs, excluding external binds.
static int g_owner_meta;
#define OWNER_ATTR "user.z2k.owner.v1"
struct guest_owner { unsigned int uid, gid; };

static int owner_private(const char *path) {
    return g_z2p.root_len && startswith(path, g_z2p.root) && path[g_z2p.root_len] == '/';
}

static int owner_private_fd(long fd) {
    char link[48], path[Z2P_MAX];
    size_t n = put_str_raw(link, "/proc/self/fd/");
    link[n + put_dec(link + n, (unsigned long)fd)] = 0;
    long len = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)link, (long)path, sizeof(path) - 1, 0, 0);
    if (len <= 0) return 0;
    path[len] = 0;
    return owner_private(path);
}

static int owner_read(const char *path, long fd, struct guest_owner *v) {
    long n = z2_raw_svc(path ? SYS_lgetxattr : SYS_fgetxattr, path ? (long)path : fd,
                        (long)OWNER_ATTR, (long)v, sizeof(*v), 0, 0);
    return n == (long)sizeof(*v) && v->uid != CRED_KEEP && v->gid != CRED_KEEP;
}

static void owner_write(const char *path, long fd, unsigned int uid, unsigned int gid) {
    struct guest_owner old = {0, 0};
    if (uid == CRED_KEEP || gid == CRED_KEEP) {
        if (!owner_read(path, fd, &old)) old = (struct guest_owner){0, 0};
        if (uid == CRED_KEEP) uid = old.uid;
        if (gid == CRED_KEEP) gid = old.gid;
    }
    if (!uid && !gid) {
        z2_raw_svc(path ? SYS_lremovexattr : SYS_fremovexattr, path ? (long)path : fd,
                   (long)OWNER_ATTR, 0, 0, 0, 0);
        return;
    }
    struct guest_owner v = {uid, gid};
    z2_raw_svc(path ? SYS_lsetxattr : SYS_fsetxattr, path ? (long)path : fd,
               (long)OWNER_ATTR, (long)&v, sizeof(v), 0, 0);
}

// Carry the guest values separately until after normal Android uid/gid mapping.
// A guest UID may itself equal the numeric Android app UID.
static int handle_path(long nr, unsigned long long *r, long *ret, struct guest_owner *owner) {
    // FUSE (§fuse): /dev/fuse の代わりと、マウント先の中のパス
    if (g_fuse_on && nr == SYS_openat && r[1] && streq((const char *)r[1], "/dev/fuse")) { *ret = fdev_open((long)r[2]); return 1; }
    if (g_fuse_on && nr == SYS_openat && r[1] && (r[2] & O_ACCMODE) == O_RDONLY) {  // FUSE のマウントを /proc/mounts などに足す
        int mk = fz_mounts_kind((const char *)r[1]);
        if (mk && fuse_active()) { fz_lock(&g_fuse_mu); *ret = fz_mounts_open(mk, (long)r[2]); fz_unlock(&g_fuse_mu); return 1; }
    }
    unsigned long long a[6];
    char fzb[Z2P_MAX];  // FUSE の中のリンクが外を指していたときの、その先のパス (fz_path)
    if (fz_path(nr, r, ret, a, fzb)) return 1;

    char h1[Z2P_MAX], h2[Z2P_MAX];
    long e;
    switch (nr) {
    case SYS_readlinkat:  // (dirfd, "", buf, size): O_PATH|O_NOFOLLOW で開いたリンクそのものを読む (1.1.32)
        // runc 1.5 (libpathrs) は /proc/thread-self/fd/<N> を 1 段ずつ開いてからこの形で読み、mount 先の fd が
        // 思ったパスかを確かめる。パスで読んだときと同じくゲストのパスに戻さないと「fd doesn't match expected path」
        if (r[1] && !((const char *)r[1])[0] && (long)(int)r[0] >= 0) {
            *ret = z2trap_fwd6(nr, r);
            if (*ret > 0) {
                char lnk[40];
                size_t lo = put_str_raw(lnk, "/proc/self/fd/");
                lo += put_dec(lnk + lo, (unsigned long)(int)r[0]);
                lnk[lo] = 0;
                long n = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)lnk, (long)h1, sizeof(h1) - 1, 0, 0);
                if (n > 0) { h1[n] = 0; if (startswith(h1, "/proc/")) proc_link_guest(h1, (char *)r[2], (size_t)r[3], ret); }
            }
            return 1;
        }
        break;
    case SYS_dup: case SYS_dup3: case SYS_fcntl: {  // (oldfd, …): 覚えたゲストのパス (g_fdg) を新しい番号へ継ぐ (1.1.32)
        // libpathrs は開いた fd を写してから /proc/thread-self/fd/<N> で開き直す。写しが覚えていないと、同じホストの
        // バインドが複数あるとき (rootfs/proc に /proc を差し込んだ後) に別のゲストのパスを答え、runc が
        // 「mountpoint "/proc" was moved while re-opening」で止まっていた
        *ret = z2trap_fwd6(nr, r);
        if (*ret >= 0 && (nr != SYS_fcntl || (int)r[1] == 0 || (int)r[1] == 1030)) z2p_fdg_dup((long)(int)r[0], *ret);
        return 1;
    }
    case SYS_fchdir: {  // (fd): 作業フォルダの名前と、Android がアプリを入らせないフォルダ (1.2.124)
        // crun 1.32 は mount を重ねた後、重ねる前に開いた fd へ fchdir → chroot(".") → open("/..") で重ねたものを開き
        // 直す。読み専用にする /proc/asound などは本物の root なら入れるが、Android はアプリを入らせない (EACCES) ので
        // 「fchdir `proc/asound`: Permission denied」でコンテナが起きなかった。断られたら、fd のゲストのパスを今の表で
        // たどり直し、別の場所 (重ねたもの) で入れるならそこへ入って名前を覚える (z2p_cwdn)。入れなければ本物の作業フォルダは
        // 動かさずにゲストの作業フォルダだけ覚える (z2p_vcwd。FUSE の中と同じ)。続く chroot(".")・相対パスはゲストの作業
        // フォルダを使うので本物と同じになり、中を読む操作はカーネルが今までどおり断る
        long fd = (long)(int)r[0];
        *ret = z2trap_fwd6(nr, r);
        if (*ret == 0) {  // 本物が動いた: 覚えた名前は捨て、fd が名前を覚えていればそれ (同じホストのバインドが複数のとき)
            z2p_vcwd[0] = 0;
            z2p_cwdn[0] = 0;
            char g[Z2P_MAX];
            int fg = 0;
            if (g_fdg_n && z2p_guest_fd_path2(fd, g, h1, &fg) == 0 && fg && strlen(g) < sizeof(z2p_cwdn) &&
                z2_raw_svc(SYS_getcwd, (long)z2p_cwdn_host, sizeof(z2p_cwdn_host), 0, 0, 0, 0) > 0)
                memcpy(z2p_cwdn, g, strlen(g) + 1);
        } else if (*ret == -EACCES) {
            char g[Z2P_MAX];
            if (z2p_guest_fd_path2(fd, g, h1, 0) == 0 && strlen(g) < sizeof(z2p_vcwd)) {
                if (z2p_map(g, h2) == 0 && !streq(h1, h2) && z2_raw_svc(SYS_chdir, (long)h2, 0, 0, 0, 0, 0) == 0 &&
                    z2_raw_svc(SYS_getcwd, (long)z2p_cwdn_host, sizeof(z2p_cwdn_host), 0, 0, 0, 0) > 0) {
                    z2p_vcwd[0] = 0;
                    memcpy(z2p_cwdn, g, strlen(g) + 1);
                    *ret = 0;
                } else if (z2_raw_svc(SYS_getcwd, (long)z2p_vcwd_host, sizeof(z2p_vcwd_host), 0, 0, 0, 0) > 0) {
                    z2p_cwdn[0] = 0;
                    memcpy(z2p_vcwd, g, strlen(g) + 1);
                    *ret = 0;
                }
            }
        }
        return 1;
    }
    case SYS_fgetxattr: case SYS_fsetxattr: case SYS_fremovexattr: {  // (fd, name, …): §selx・xattr_host_name
        if (nr == SYS_fgetxattr && r[1] && streq((const char *)r[1], SELX_NAME)) { *ret = -ENODATA; return 1; }
        char xname[300];
        unsigned long long xa[6];
        memcpy(xa, r, sizeof(xa));
        xa[1] = (unsigned long long)(uintptr_t)xattr_host_name((const char *)r[1], xname);
        *ret = z2trap_fwd6(nr, xa);
        // user.* は fd で呼んでもファイルの権限が要る (パス版の dac_retry と同じく、root なら持ち主のビットを足して呼び直す)
        if (*ret == -EACCES && dac_root() && xa[1] && startswith((const char *)xa[1], "user.") && (long)(int)r[0] >= 0) {
            char lnk[40];
            size_t lo = put_str_raw(lnk, "/proc/self/fd/");
            lo += put_dec(lnk + lo, (unsigned long)(int)r[0]);
            lnk[lo] = 0;
            long n = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)lnk, (long)h1, sizeof(h1) - 1, 0, 0);
            unsigned int old;
            if (n > 0 && h1[0] == '/') {
                h1[n] = 0;
                if (dac_grant(h1, nr == SYS_fgetxattr ? 0400 : 0200, &old)) {
                    *ret = z2trap_fwd6(nr, xa);
                    dac_undo(h1, old);
                }
            }
        }
        return 1;
    }
    case SYS_flistxattr:  // (fd, list, size): §selx
        *ret = selx_list_fix(z2trap_fwd6(nr, r), (char *)r[1], (long)r[2], SYS_fgetxattr, (long)(int)r[0]);
        return 1;
    case SYS_fstatfs: {  // (fd, buf): §cg の置き場を指す fd も statfs と同じく cgroup2 に見せる
        // runc は cgroup のファイルを開いてから fstatfs で CGROUP2_SUPER_MAGIC かを確かめ、違うと
        // 「not a cgroup file」で止まる (crun は確かめない)
        *ret = z2trap_fwd6(nr, r);
        if (*ret == 0 && r[1] && (long)(int)r[0] >= 0) {
            char lnk[40];
            size_t lo = put_str_raw(lnk, "/proc/self/fd/");
            lo += put_dec(lnk + lo, (unsigned long)(int)r[0]);
            lnk[lo] = 0;
            long n = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)lnk, (long)h1, sizeof(h1) - 1, 0, 0);
            if (n > 0) {
                h1[n] = 0;
                if (cg_is_in(h1) || streq(h1, "/memfd:" CG_PROCS_MEMFD " (deleted)"))
                    *(long *)r[1] = 0x63677270;  // CGROUP2_SUPER_MAGIC (f_type)
            }
            selinuxfs_ro((void *)r[1]);
        }
        return 1;
    }
    case SYS_getcwd: {  // (buf, size): ホストの作業フォルダをゲストのパスに戻す
        char g[Z2P_MAX];
        e = z2p_guest_cwd(g);
        if (e < 0) { *ret = e; return 1; }
        size_t n = strlen(g) + 1;
        if (n > (size_t)a[1]) { *ret = -ERANGE; return 1; }
        memcpy((void *)a[0], g, n);
        *ret = (long)n;
        return 1;
    }
    case SYS_linkat: {  // (olddirfd, oldpath, newdirfd, newpath, flags)
        if (z2p_any_ro() && (e = ro_check((long)(int)a[2], (const char *)a[3], 0, 0)) < 0) { *ret = e; return 1; }  // §ro
        char gold[Z2P_MAX];
        gold[0] = 0;
        const char *op = (const char *)a[1];
        if (op && op[0] && (e = z2p_resolve_at2((long)(int)a[0], op, (a[4] & AT_SYMLINK_FOLLOW) != 0, h1, gold)) < 0) { *ret = e; return 1; }
        struct ovl_post lp;  // OverlayFS (§ovl): 元は写し上げてから・先は上の層へ
        lp.kind = 0;
        int ov = ovl_any();
        if (ov && op && op[0] && (e = ovl_prepare(OV_WRITE, gold, h1, 0, &lp)) < 0) { *ret = e; return 1; }
        if (op && op[0]) { a[1] = (unsigned long long)(uintptr_t)h1; a[0] = (unsigned long long)AT_FDCWD; }
        if ((e = xlat_arg_op(a, 2, 3, 0, h2, ov ? OV_CREATE : 0, O_EXCL, &lp)) < 0) { *ret = e; return 1; }
        *ret = z2trap_fwd6(nr, a);
        // Android はアプリの領域でハードリンクを拒否する (EACCES)。z2root の --link2symlink と同じく
        // 同じ場所を指すシンボリックリンクで代用する (dpkg のバックリンクなどが通るように)
        if (g_l2s && gold[0] && op && op[0] && (*ret == -EACCES || *ret == -EPERM)) {
            *ret = link_copy(h1, (const char *)a[3], (a[4] & AT_SYMLINK_FOLLOW) != 0);
            if (*ret == 0) lc_record(h1, (const char *)a[3]);  // 確かめる stat にリンク元の inode を見せる
        }
        return 1;
    }
    case SYS_bind: case SYS_connect: {  // (fd, addr, len): AF_UNIX のファイルの場所のソケットだけ読み替える
        size_t kl = 0;
        // bind はそこに作る (最後をたどらない)、connect は既にあるものへつなぐ (たどる)
        int x = sock_name_in((const unsigned char *)a[1], (size_t)a[2], nr == SYS_connect, (unsigned char *)h2, &kl, h1);
        if (x == 0) return 0;  // 抽象名前空間などはそのまま
        if (x < 0) { *ret = x; return 1; }
        a[1] = (unsigned long long)(uintptr_t)h2;
        a[2] = (unsigned long long)kl;
        *ret = z2trap_fwd6(nr, a);
        // §dac: root は入る・書く権限の無いフォルダの中にもソケットを作れ (bind)、つなげる (connect)。
        // Docker 27 の libnetwork は /run/docker/libnetwork を 0600 で作ってその中に bind するので、
        // Alpine の dockerd が「bind: permission denied」で起きなかった。親に wx を一時的に足して呼び直す
        if (*ret == -EACCES && dac_root()) *ret = dac_retry_parent(nr, a, h1, *ret);
        return 1;
    }
    case SYS_sendto: {  // (fd, buf, len, flags, dest, destlen): 宛先のあるときだけ捕まえている (DGRAM の AF_UNIX)
        size_t kl = 0;
        int x = sock_name_in((const unsigned char *)a[4], (size_t)a[5], 1, (unsigned char *)h2, &kl, 0);
        if (x == 0) return 0;
        if (x < 0) { *ret = x; return 1; }
        a[4] = (unsigned long long)(uintptr_t)h2;
        a[5] = (unsigned long long)kl;
        *ret = z2trap_fwd6(nr, a);
        return 1;
    }
    case SYS_recvfrom: {  // (fd, buf, len, flags, src, srclen): 送り主を受け取るときだけ捕まえている
        unsigned char *ua = (unsigned char *)a[4];
        unsigned int *ulen = (unsigned int *)a[5];
        if (!ua || !ulen) return 0;
        if ((int)*ulen < 0) { *ret = -EINVAL; return 1; }
        unsigned int cap = *ulen, klen = 128;
        a[4] = (unsigned long long)(uintptr_t)h2;
        a[5] = (unsigned long long)(uintptr_t)&klen;
        *ret = z2trap_fwd6(nr, a);  // 待つことがある
        if (*ret >= 0) sock_name_copyout((unsigned char *)h2, klen, ua, ulen, cap);
        return 1;
    }
    case SYS_getsockname: case SYS_getpeername: {  // (fd, addr, addrlen): AF_UNIX の場所をゲストのパスへ戻す
        unsigned char *ua = (unsigned char *)a[1];
        unsigned int *ulen = (unsigned int *)a[2];
        if (!ua || !ulen) return 0;  // 間違いの答え (EFAULT など) はカーネルに任せる
        if ((int)*ulen < 0) { *ret = -EINVAL; return 1; }
        unsigned int cap = *ulen, klen = 128;  // 自分のバッファで受けてから、相手の大きさで切る (カーネルと同じ)
        long rr = z2_raw_svc(nr, (long)a[0], (long)h2, (long)&klen, 0, 0, 0);
        if (rr < 0) { *ret = rr; return 1; }
        sock_name_copyout((unsigned char *)h2, klen, ua, ulen, cap);
        *ret = 0;
        return 1;
    }
    case SYS_renameat: case SYS_renameat2:  // (olddirfd, oldpath, newdirfd, newpath[, flags])
    {
        if (mnt_busy((long)(int)a[0], (const char *)a[1]) || mnt_busy((long)(int)a[2], (const char *)a[3])) { *ret = -EBUSY; return 1; }
        if (z2p_any_ro() && ((e = ro_check((long)(int)a[0], (const char *)a[1], 0, 0)) < 0 ||
                             (e = ro_check((long)(int)a[2], (const char *)a[3], 0, 0)) < 0)) { *ret = e; return 1; }  // §ro
        struct ovl_post p1, p2;  // OverlayFS (§ovl): 元は写し上げ (下の層にもあれば後で whiteout)・先は上の層へ
        int ov = ovl_any();
        p1.kind = p2.kind = 0;
        if ((e = xlat_arg_op(a, 0, 1, 0, h1, ov ? OV_RENSRC : 0, 0, &p1)) < 0 || (e = xlat_arg_op(a, 2, 3, 0, h2, ov ? OV_RENDST : 0, 0, &p2)) < 0) { *ret = e; return 1; }
        *ret = z2trap_fwd6(nr, a);
        if (p1.kind) ovl_post_done(&p1, *ret);
    }
        if (*ret == -EACCES && g_fakeroot && g_cred.uid[CR_EFF] == 0 && a[1] == (unsigned long long)(uintptr_t)h1 &&
            a[3] == (unsigned long long)(uintptr_t)h2) {
            // §dac: 元と先の親フォルダの両方に書く
            *ret = dac_retry_parent2(nr, a, h1, h2, *ret);
            // フォルダを別の親へ動かすときは、そのフォルダ自体にも書く (中の ".." を書き換える。podman は層を展開した
            // 一時フォルダを置き場へ rename する。alpine の層の / は 0555 のことがある)
            unsigned long st[Z2ST_WORDS];
            unsigned int o3 = 0;
            if (*ret == -EACCES && z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)h1, (long)st, 0x100 /* AT_SYMLINK_NOFOLLOW */, 0, 0) == 0 &&
                (z2st_mode(st) & 0170000) == 0040000 && dac_grant(h1, 0200, &o3)) {
                *ret = dac_retry_parent2(nr, a, h1, h2, *ret);
                if (*ret == -EACCES) *ret = z2trap_fwd6(nr, a);  // 親には足さなくてよかったとき
                if (*ret == 0) {  // 動いた先で権限を戻す
                    dac_undo(h2, o3);
                } else dac_undo(h1, o3);
            }
        }
        return 1;
    }
    for (int i = 0; i < NPATH; i++) {
        const struct pspec *ps = &kPath[i];
        if (ps->nr != nr) continue;

        // openat2 の RESOLVE_BENEATH (0x08)・RESOLVE_IN_ROOT (0x10): dirfd を根にしてたどる指定。ホストの絶対パスに
        // 読み替えるとその意味が変わる (dirfd の中の絶対パスになる) ので、無いことにして呼んだ側の代わりの手順に任せる
        // (crun は 1 段ずつ openat でたどる)。struct open_how: flags・mode・resolve (各 8 バイト)
        if (nr == 437 && a[2] && a[3] >= 24 && (((const unsigned long long *)a[2])[2] & 0x18)) { *ret = -ENOSYS; return 1; }
        if (nr == SYS_unlinkat && mnt_busy((long)(int)a[0], (const char *)a[1])) { *ret = -EBUSY; return 1; }  // マウント先
        // OverlayFS (§ovl): 書く操作の準備 (写し上げ・whiteout・上の層の親フォルダ)。一覧を読むフォルダは見せ用のものに
        struct ovl_post op_post;
        op_post.kind = 0;
        int oop = OV_READ;
        long ofl = 0;
        if (ovl_any()) {
            switch (nr) {
            case SYS_openat: case 437:
                ofl = nr == SYS_openat ? (long)a[2] : (a[2] ? (long)((const unsigned long long *)a[2])[0] : 0);
                // O_PATH も含めて、読むだけならフォルダは見せ用 (fd のパスが overlay の中に戻るように)
                oop = (ofl & O_CREAT) && !(ofl & 010000000 /* O_PATH */) ? OV_CREATE :
                      !(ofl & 010000000) && ((ofl & O_ACCMODE) != O_RDONLY || (ofl & O_TRUNC)) ? OV_WRITE : OV_VIEW;  // 読むだけ: フォルダなら見せ用 (tar は O_DIRECTORY なしで開いて fdopendir する)
                break;
            case SYS_unlinkat: oop = (a[2] & 0x200 /* AT_REMOVEDIR */) ? OV_RMDIR : OV_DELETE; break;
            case SYS_mkdirat: oop = OV_MKDIR; break;
            case SYS_chdir: oop = OV_VIEW; break;  // 作業フォルダも見せ用 (getcwd・exec の後も overlay の中のパス)
            case SYS_mknodat: case SYS_symlinkat: oop = OV_CREATE; ofl = O_EXCL; break;
            case SYS_fchmodat: case 452: case SYS_fchownat: case SYS_utimensat: case SYS_truncate:
            case SYS_setxattr: case SYS_lsetxattr: case SYS_removexattr: case SYS_lremovexattr: oop = OV_WRITE; break;
            }
        }
        if (z2p_any_ro()) {  // §ro: 読み専用の mount の中へ書く操作は EROFS
            long rdf = ps->dirfd >= 0 ? (long)(int)a[ps->dirfd] : AT_FDCWD, re = 0;
            const char *rp = (const char *)a[ps->path];
            int rfo = path_follow(ps, a);
            switch (nr) {
            case SYS_openat: case 437: {
                long f = nr == SYS_openat ? (long)a[2] : (a[2] ? (long)((const unsigned long long *)a[2])[0] : 0);
                if (f & 010000000 /* O_PATH */) break;
                if ((f & O_ACCMODE) != O_RDONLY || (f & O_TRUNC)) re = ro_check(rdf, rp, rfo, 0);
                else if (f & O_CREAT) re = ro_check(rdf, rp, rfo, 1);
                break;
            }
            case SYS_unlinkat: case SYS_fchmodat: case 452: case SYS_fchownat: case SYS_utimensat: case SYS_truncate:
            case SYS_setxattr: case SYS_lsetxattr: case SYS_removexattr: case SYS_lremovexattr:
                re = ro_check(rdf, rp, rfo, 0); break;
            case SYS_mkdirat: case SYS_mknodat: case SYS_symlinkat:
                re = ro_check(rdf, rp, 0, 1); break;
            }
            if (re < 0) { *ret = re; return 1; }
        }
        // chdir: 行き先のゲストの名前を、本物を呼ぶ前に (相対パスは今の作業フォルダが基準) 求めておく (z2path.h の z2p_cwdn)
        char cwd_g[Z2P_MAX];
        cwd_g[0] = 0;
        if (nr == SYS_chdir && r[0]) { char hh[Z2P_MAX]; if (z2p_resolve_at2(AT_FDCWD, (const char *)r[0], 1, hh, cwd_g) < 0) cwd_g[0] = 0; }
        if ((e = xlat_arg_op(a, ps->dirfd, ps->path, path_follow(ps, a), h1, oop, ofl, &op_post)) < 0) { *ret = e; return 1; }
        if (op_post.kind == 1) { *ret = op_post.ret; return 1; }  // overlay: 本物を呼ばずに答える (下の層だけのものを消した)
        // 自分の /proc/…/fd/<N> をたどった開き直しで、N が /proc/sys/net/… なら、そのパスで開いたのと同じに (1.1.32)。
        // runc 1.5 (libpathrs) は sysctl のファイルを 1 段ずつ開いてから fd のリンクで O_WRONLY に開き直す。
        // そのままだと名前空間ごとの値 (下の vnet_sysctl) を通らず、Android が書き込みを断る (EACCES)
        if (nr == SYS_openat && a[1] && path_follow(ps, a)) {  // O_NOFOLLOW (リンクそのもの) は本物のまま
            // リンクのホストのパス: 読み替えたならそれ、/proc の中で素通しの相対パスなら dirfd のリンク + パス
            char lp[Z2P_MAX], tg[Z2P_MAX];
            const char *pp = (const char *)a[1];
            lp[0] = 0;
            if (a[1] == (unsigned long long)(uintptr_t)h1) {
                memcpy(lp, h1, strlen(h1) + 1);
                // ゲストのパスに戻せない dirfd からの相対パスは /proc/self/fd/<D>/<パス> の形 (z2p_resolve)。D のリンクで展開する
                const char *q = startswith(h1, "/proc/self/fd/") ? h1 + 14 : 0;
                if (q && *q >= '0' && *q <= '9') {
                    long dfd = 0;
                    while (*q >= '0' && *q <= '9') dfd = dfd * 10 + (*q++ - '0');
                    if (*q == '/' && fd_tail(q + 1)) {
                        char lk[40];
                        size_t lo = put_str_raw(lk, "/proc/self/fd/");
                        lo += put_dec(lk + lo, (unsigned long)dfd);
                        lk[lo] = 0;
                        long n = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)lk, (long)lp, sizeof(lp) - 2, 0, 0);
                        size_t rl = strlen(q);
                        if (n > 0 && (size_t)n + rl < sizeof(lp)) memcpy(lp + n, q, rl + 1); else lp[0] = 0;
                    }
                }
            } else if (pp[0] != '/' && (long)(int)a[0] >= 0 && fd_tail(pp)) {
                char lk[40];
                size_t lo = put_str_raw(lk, "/proc/self/fd/");
                lo += put_dec(lk + lo, (unsigned long)(int)a[0]);
                lk[lo] = 0;
                long n = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)lk, (long)lp, sizeof(lp) - 2, 0, 0);
                size_t pl = strlen(pp);
                if (n > 0 && (size_t)n + 1 + pl < sizeof(lp)) { lp[n] = '/'; memcpy(lp + n + 1, pp, pl + 1); } else lp[0] = 0;
            }
            if (lp[0] && proc_own_fd(lp) >= 0) {
                long n = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)lp, (long)tg, sizeof(tg) - 1, 0, 0);
                if (n > 14 && n < (long)sizeof(tg)) {
                    tg[n] = 0;
                    if (startswith(tg, "/proc/sys/net/")) {
                        memcpy(h1, tg, (size_t)n + 1);
                        a[0] = (unsigned long long)AT_FDCWD;
                        a[1] = (unsigned long long)(uintptr_t)h1;
                    }
                }
            }
        }
        if ((nr == SYS_openat || nr == SYS_newfstatat || nr == SYS_faccessat || nr == 439 || nr == SYS_statx) &&
            a[ps->path] == (unsigned long long)(uintptr_t)h1 && startswith(h1, "/proc/sys/net/") &&
            vnet_sysctl(h1, nr == SYS_openat, nr == SYS_openat ? (long)a[2] : 0, ret)) return 1;  // 名前空間ごとの値 (§vnet N4)
        // trusted.overlay.*・security.capability を user.* へ (xattr_host_name)
        char xname[300];
        int xnr = nr == SYS_setxattr || nr == SYS_lsetxattr || nr == SYS_getxattr || nr == SYS_lgetxattr ||
                  nr == SYS_removexattr || nr == SYS_lremovexattr;
        if (xnr) a[1] = (unsigned long long)(uintptr_t)xattr_host_name((const char *)a[1], xname);
        if (g_fakeroot && nr == SYS_openat && (a[2] & O_ACCMODE) == O_RDONLY && a[1] == (unsigned long long)(uintptr_t)h1) {
            int kind = (a[2] & (O_DIRECTORY | 010000000 /* O_PATH */)) ? 0 : proc_fake_kind(h1);
            if (kind) { long f = proc_fake_open(h1, kind, (long)a[2]); if (f >= 0) { *ret = f; return 1; } }
        }
        if (nr == SYS_openat && g_userns.on && a[1] == (unsigned long long)(uintptr_t)h1 && userns_proc_open(h1, (long)a[2], ret))
            return 1;  // /proc/self/uid_map・gid_map・setgroups (§userns)
        if (nr == SYS_openat && (a[2] & O_ACCMODE) == O_RDONLY && a[1] == (unsigned long long)(uintptr_t)h1 && cg_is_in(h1) &&
            endswith_path(h1, "/cgroup.procs")) {  // §cg: 生きている仲間だけ (1.0.332)
            long f = cg_procs_open(h1, (long)a[2]);
            if (f >= 0) { *ret = f; return 1; }
        }
        if (nr == SYS_openat && (a[2] & O_ACCMODE) == O_RDONLY && a[1] == (unsigned long long)(uintptr_t)h1) {  // §cg
            long f = cg_proc_open(h1, (long)a[2]);
            if (f == -ENOENT) f = cmdline_open(h1, (long)a[2]);
            if (f != -ENOENT) { *ret = f; return 1; }
        }
        if (nr == SYS_openat && (a[2] & O_ACCMODE) == O_RDONLY && a[1] == (unsigned long long)(uintptr_t)h1 && cg_is_in(h1) &&
            endswith_path(h1, "/cgroup.events") && !cg_is_root(h1))
            cg_events_sync(h1);  // §cg: cgroup.freeze に合わせて止める・動かす (開くのは本物のファイルのまま)
        if (nr == SYS_openat && (a[2] & O_ACCMODE) != O_RDONLY && a[1] == (unsigned long long)(uintptr_t)h1 &&
            cg_freeze_path(h1)) {
            int e = cg_freeze_enable();
            if (e < 0) { *ret = e; return 1; }
            a[2] &= ~(unsigned long long)O_TRUNC;  // 開くだけでは状態を変えない
        }
        if (nr == SYS_openat && (a[2] & O_ACCMODE) != O_RDONLY && a[1] == (unsigned long long)(uintptr_t)h1 && cg_is_in(h1) &&
            endswith_path(h1, "/cgroup.kill"))
            cg_kill(h1);  // §cg: cgroup.kill に書く (書けるのは "1" だけ) = その cgroup のプロセスを全部 SIGKILL。開くのは本物のファイルのまま
        if (nr == SYS_unlinkat && (a[2] & 0x200) && a[1] == (unsigned long long)(uintptr_t)h1 && cg_is_in(h1) && !cg_is_root(h1)) {
            *ret = cg_rmdir(h1);  // §cg: cgroup を外す (制御ファイルごと)
            return 1;
        }
        if (nr == SYS_openat && (a[2] & O_ACCMODE) == O_RDONLY && a[1] == (unsigned long long)(uintptr_t)h1 &&
            g_z2p.root_len && endswith_path(h1, "/etc/gdb/gdbinit")) {
            long f = gdbinit_open(h1, (long)a[2]);
            if (f >= 0) { *ret = f; return 1; }
        }
        if (nr == SYS_openat && (a[2] & O_ACCMODE) == O_RDONLY && a[1] == (unsigned long long)(uintptr_t)h1) {
            long apid = proc_pid_of(h1, "auxv");  // z2k が組んだ auxv を返す (カーネルのものは z2k 本体の)
            struct z2k_info ri;
            if (apid > 0 && remote_info(apid, &ri)) {
                long mfd = z2_raw_svc(SYS_memfd_create, (long)"z2k-auxv", (a[2] & O_CLOEXEC) ? 1 : 0, 0, 0, 0, 0);
                if (mfd >= 0) {
                    z2_raw_svc(SYS_write, mfd, (long)ri.auxv, (long)(ri.nauxv * 8), 0, 0, 0);
                    z2_raw_svc(SYS_lseek, mfd, 0, 0, 0, 0, 0);
                    *ret = mfd;
                    return 1;
                }
            }
        }
        if ((nr == SYS_getxattr || nr == SYS_lgetxattr) && a[1] && streq((const char *)a[1], SELX_NAME)) { *ret = -ENODATA; return 1; }  // §selx
        int own_path = g_owner_meta && g_fakeroot && !g_userns.on &&
                       a[1] == (unsigned long long)(uintptr_t)h1 && owner_private(h1);
        int own_create = own_path && (g_cred.uid[CR_FS] || g_cred.gid[CR_FS]);
        // An O_CREAT open can reuse an existing file. Only label an atomic new creation.
        if (own_create && nr == SYS_openat && (a[2] & O_CREAT) && !(a[2] & 010000000 /* O_PATH */)) {
            long flags = (long)a[2];
            a[2] |= O_EXCL;
            *ret = z2trap_fwd6(nr, a);
            a[2] = (unsigned long long)flags;
            if (*ret >= 0) owner_write(0, *ret, g_cred.uid[CR_FS], g_cred.gid[CR_FS]);
            else if (*ret == -EEXIST && !(flags & O_EXCL)) *ret = z2trap_fwd6(nr, a);
        } else if (nr == 439) {
            // Android が拒む環境では、毎回試すと SIGSYS の処理中に再び SIGSYS が届く。
            *ret = g_no_faccessat2 ? -ENOSYS : z2trap_fwd6(nr, a);
            if (*ret == -ENOSYS) *ret = faccessat2_emul(a);
        } else {
            *ret = z2trap_fwd6(nr, a);
        }
        if (nr == SYS_chdir && *ret == 0) {  // 名前が 1 つに決まらないホストなら、chdir したゲストの名前を覚える (z2p_cwdn)
            z2p_vcwd[0] = 0;  // 入れないフォルダへの fchdir で覚えた作業フォルダ (上の SYS_fchdir) も捨てる
            char ch[Z2P_MAX];
            z2p_cwdn[0] = 0;
            long cl = sc(SYS_getcwd, (long)ch, sizeof(ch), 0, 0, 0, 0);
            size_t gl = strlen(cwd_g);
            if (cl > 0 && gl && gl < sizeof(z2p_cwdn) && z2p_host_ambiguous(ch)) {
                memcpy(z2p_cwdn_host, ch, strlen(ch) + 1);
                memcpy(z2p_cwdn, cwd_g, gl + 1);
            }
        }
        if (nr == SYS_listxattr || nr == SYS_llistxattr)  // §selx
            *ret = selx_list_fix(*ret, (char *)a[1], (long)a[2], nr == SYS_listxattr ? SYS_getxattr : SYS_lgetxattr, (long)a[0]);
        if (*ret == -EACCES && g_fakeroot && g_cred.uid[CR_EFF] == 0 && a[ps->path] == (unsigned long long)(uintptr_t)h1) {
            if (nr == SYS_faccessat || nr == 439 /* faccessat2 */) {
                // 読み書きの可否だけを聞かれたら、root は常に可 (実行の可否は本当のビットで答える)
                int m = (int)a[2];
                unsigned long st[Z2ST_WORDS];
                if (m && !(m & 1 /* X_OK */) && !startswith(h1, "/proc/") && !startswith(h1, "/sys/") && !startswith(h1, "/dev/") &&
                    z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)h1, (long)st, 0, 0, 0) == 0 &&
                    z2st_uid(st) == (unsigned int)g_real_uid &&
                    ((z2st_mode(st) & 0170000) == 0100000 || (z2st_mode(st) & 0170000) == 0040000))
                    *ret = 0;
            } else {
                *ret = dac_retry(nr, a, h1, *ret);
            }
        }
        if (nr == SYS_openat && *ret == -EACCES && a[1] == (unsigned long long)(uintptr_t)h1) *ret = memfd_reopen(h1, (long)a[2]);
        if (nr == SYS_openat && *ret == -EACCES && (a[2] & O_ACCMODE) == O_RDONLY && a[1] == (unsigned long long)(uintptr_t)h1) {
            int sk = proc_sys_kind(h1);
            if (sk) { long f = proc_sys_open(sk, (long)a[2]); if (f >= 0) *ret = f; }
            // PCI 一覧を読めない端末では、検出ライブラリが描画プロセスごと終了する。
            // 読み取りが EACCES の場合だけ、見えるデバイスが 0 件の一覧を返す。
            else if (g_z2p.root_len && streq(h1, "/proc/bus/pci/devices") &&
                     !(a[2] & (O_DIRECTORY | O_CREAT | O_TRUNC | 010000000 /* O_PATH */))) {
                long mfd = z2_raw_svc(SYS_memfd_create, (long)"z2k-pci", 1 /* MFD_CLOEXEC */, 0, 0, 0, 0);
                if (mfd >= 0) {
                    long f = proc_readonly_fd(mfd, (long)a[2]);
                    if (f >= 0) *ret = f;
                }
            }
            // 負荷の情報 (PSI) は Android が読ませない。PSI の無いカーネルと同じく「無い」と答える (1.1.110)。
            // Docker の BuildKit は無ければ使わずに進むが、EACCES だと「failed to solve」で build ごと止まっていた
            else if (startswith(h1, "/proc/pressure/")) *ret = -ENOENT;
        }
        if (own_create && nr == SYS_mkdirat && *ret == 0)
            owner_write(h1, -1, g_cred.uid[CR_FS], g_cred.gid[CR_FS]);
        if (g_owner_meta && g_fakeroot && !g_userns.on && nr == SYS_fchownat && g_cred.uid[CR_EFF] == 0 &&
            (*ret == 0 || *ret == -EPERM || *ret == -EACCES)) {
            if (own_path) owner_write(h1, -1, (unsigned int)a[2], (unsigned int)a[3]);
            else if ((a[4] & 0x1000) && a[1] && !*(const char *)a[1] && owner_private_fd((long)(int)a[0]))
                owner_write(0, (long)(int)a[0], (unsigned int)a[2], (unsigned int)a[3]);
        }
        if (g_owner_meta && g_fakeroot && !g_userns.on && *ret == 0 &&
            (nr == SYS_newfstatat || nr == SYS_statx)) {
            int sx = nr == SYS_statx;
            struct guest_owner v;
            if (own_path && owner_read(h1, -1, &v)) *owner = v;
            else if (!own_path && (a[sx ? 2 : 3] & 0x1000 /* AT_EMPTY_PATH */) &&
                     (!a[1] || !*(const char *)a[1]) && owner_private_fd((long)(int)a[0]) &&
                     owner_read(0, (long)(int)a[0], &v)) *owner = v;
        }
        if (*ret == 0 && (nr == SYS_newfstatat || nr == SYS_statx) && a[ps->path] == (unsigned long long)(uintptr_t)h1)
            lc_fake(nr, h1, nr == SYS_newfstatat ? a[2] : a[4]);
        if (*ret == -EACCES && (nr == SYS_newfstatat || nr == SYS_statx) && a[ps->path] == (unsigned long long)(uintptr_t)h1 &&
            (startswith(h1, "/dev/") || startswith(h1, "/proc/") || startswith(h1, "/sys/")))  // stat を断られる装置・/proc・/sys のもの (上の dev_fake_stat)
            *ret = dev_fake_stat(nr, h1, nr == SYS_newfstatat ? a[2] : a[4]);
        if (nr == SYS_openat && *ret == -EACCES && a[1] == (unsigned long long)(uintptr_t)h1 && streq(h1, "/dev/pts/ptmx"))
            // アプリは /dev/pts/ptmx を開けない (コンテナの /dev/ptmx は pts/ptmx へのリンク)。同じ働きの /dev/ptmx で
            *ret = z2_raw_svc(SYS_openat, AT_FDCWD, (long)"/dev/ptmx", (long)a[2], (long)a[3], 0, 0);
        if ((nr == SYS_openat || nr == 437) && *ret == -EACCES) {
            // 同じ /dev/pts/ptmx を、O_PATH で開いた fd から /proc/…/fd/<N> 経由で開き直す形 (runc 1.6 の端末。O_PATH なら
            // pts/ptmx も開けるので上の読み替えを通らず、読み書きの開き直しで断られていた・1.2.122)。これも /dev/ptmx で
            long fdn = proc_fd_reopen_num((long)(int)a[0], (const char *)a[1]);
            if (fdn >= 0) {
                char lk[40], t[24];
                size_t o = put_str_raw(lk, "/proc/self/fd/");
                o += put_dec(lk + o, (unsigned long)fdn);
                lk[o] = 0;
                long l = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)lk, (long)t, sizeof(t) - 1, 0, 0);
                if (l > 0) {
                    t[l] = 0;
                    long fl = nr == SYS_openat ? (long)a[2] : (a[2] ? (long)((const unsigned long long *)a[2])[0] : 0);
                    if (streq(t, "/dev/pts/ptmx") && !(fl & 010000000 /* O_PATH */))
                        *ret = z2_raw_svc(SYS_openat, AT_FDCWD, (long)"/dev/ptmx", fl, 0, 0, 0);
                }
            }
        }
        if (nr == SYS_openat && *ret == -EACCES && a[1] == (unsigned long long)(uintptr_t)h1 && streq(h1, "/dev/full"))
            // アプリは /dev/full を開けない。/dev/zero で代わりにする (読むと 0 が続くのは同じ。書き込みは ENOSPC にならず成功する)
            *ret = z2_raw_svc(SYS_openat, AT_FDCWD, (long)"/dev/zero", (long)a[2], (long)a[3], 0, 0);
        if (nr == SYS_openat && *ret >= 0 && a[1] == (unsigned long long)(uintptr_t)h1) {  // 同じホストのバインドが複数 (上の g_fdg)
            if (g_fdg_n) z2p_fdg_forget(*ret);
            if (z2p_host_ambiguous(h1)) {
                char gg[Z2P_MAX], hh[Z2P_MAX];
                if (z2p_resolve_at2((long)(int)r[0], (const char *)r[1], path_follow(ps, r), hh, gg) == 0) z2p_fdg_note(*ret, h1, gg);
            } else if (ovl_any()) {
                // overlay の層のファイル: 層のパスからは overlay の中へ戻らないことがある (上の層が別のバインドの中など)。
                // crun は bind 先を開いて /proc/self/fd/N が rootfs の中か確かめる
                char gg[Z2P_MAX], hh[Z2P_MAX], ug[Z2P_MAX];
                if (z2p_resolve_at2((long)(int)r[0], (const char *)r[1], path_follow(ps, r), hh, gg) == 0) {
                    z2p_unmap(h1, ug);
                    if (!streq(ug, gg)) z2p_fdg_note(*ret, h1, gg);
                }
            }
            // 自分の /proc/…/fd/<N> をたどって開き直した (1.1.32): 新しい fd は N と同じものなので、N の覚えたゲストのパスを継ぐ。
            // runc 1.5 (libpathrs) は mount 先を 1 段ずつ開いてから thread-self/fd/<N> で開き直し、両方の
            // /proc/self/fd の答えが同じかを確かめる (「mountpoint "/proc" was moved while re-opening」)
            long sfd = g_fdg_n && path_follow(ps, r) ? proc_own_fd(h1) : -1;
            if (sfd >= 0) {
                char lk[40], hb[Z2P_MAX], gg[Z2P_MAX];
                size_t lo = put_str_raw(lk, "/proc/self/fd/");
                lo += put_dec(lk + lo, (unsigned long)*ret);
                lk[lo] = 0;
                long n = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)lk, (long)hb, sizeof(hb) - 1, 0, 0);
                if (n > 0) { hb[n] = 0; if (z2p_fdg_find(sfd, hb, gg)) z2p_fdg_note(*ret, hb, gg); }
            }
        }
        if (nr == SYS_mknodat && (*ret == -EPERM || *ret == -EACCES) && g_fakeroot && ((unsigned int)a[2] & 0170000) == 0020000 &&  // 場所によって SELinux が EACCES
            a[1] == (unsigned long long)(uintptr_t)h1) {  // 文字の装置 (上の dev_name_of)
            const char *dn = dev_name_of((unsigned long)a[3]);
            if (!dn && a[3] == 0) *ret = ovl_put_whiteout(h1);  // 0:0 は OverlayFS の whiteout (層を展開するツール。§ovl の形で置く)
            char gg[Z2P_MAX], hh[Z2P_MAX];
            if (dn && z2p_resolve_at2((long)(int)r[0], (const char *)r[1], 0, hh, gg) == 0) {
                long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)h1, O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, (long)((unsigned int)a[2] & 0777), 0, 0);
                if (fd < 0) *ret = fd;
                else { z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); *ret = mnt_dev_node(gg, dn); }
            }
        }
        // bind で取っておいた net の名前空間 (§vnet・z2ns.h の netns_bind_src) は nsfs に見せる (Podman は NSFS_MAGIC かを確かめる)
        if (nr == SYS_statfs && *ret == 0 && a[1] && a[0] == (unsigned long long)(uintptr_t)h1 && netns_is_alive(h1)) *(long *)a[1] = 0x6e736673;
        if (nr == SYS_statfs && *ret == 0 && a[1]) selinuxfs_ro((void *)a[1]);  // §selx: SELinux を無効と読ませる
        if (*ret == 0 && a[ps->path] == (unsigned long long)(uintptr_t)h1 && cg_is_in(h1)) {  // §cg
            if (nr == SYS_mkdirat) cg_populate(h1, 0);
            if (nr == SYS_statfs && a[1]) *(long *)a[1] = 0x63677270;  // CGROUP2_SUPER_MAGIC (f_type)
        }
        // readlinkat: /proc の中のリンク (fd・cwd など) はホストのパスを指すので、ゲストのパスに戻す
        // ⚠ 呼んだ側のバッファで読むと途中で切れる (ホストのパスの方が長い。readlink は lstat の
        //   st_size か小さな既定の大きさで読み始め、足りたと思って止まる)。自分の大きなバッファで
        //   読み直してから戻し、相手のバッファの大きさで切る (z2root 0.8.57 と同じ)
        if (nr == SYS_readlinkat && *ret > 0 && a[1] == (unsigned long long)(uintptr_t)h1 && startswith(h1, "/proc/"))
            proc_link_guest(h1, (char *)a[2], (size_t)a[3], ret);
        if (op_post.kind >= 2) ovl_post_done(&op_post, *ret);  // overlay: 後で opaque・whiteout (§ovl)
        return 1;
    }
    return 0;
}

static void put_num(long v) {
    char b[24]; int i = 23; b[i] = 0; unsigned long u = (unsigned long)(v < 0 ? -v : v);
    do { b[--i] = (char)('0' + u % 10); u /= 10; } while (u && i > 1);
    if (v < 0) b[--i] = '-';
    put(&b[i]);
}
#include "z2ipc.h"  // SysV IPC (§ipc・段階 3)

// ---- netlink の代わり (§nl。段階 2) -------------------------------------------------------
// Android はアプリに NETLINK_ROUTE の bind を許さず (EACCES)、RTM_GETLINK・RTM_GETNEIGH も断る。
// RTM_GETADDR・RTM_GETROUTE・RTM_GETRULE は bind しなければ答える。そのため `ip addr` などが
// 「Cannot bind netlink socket」で止まり、getifaddrs も一覧を作れない。
// z2k は socket(AF_NETLINK, *, NETLINK_ROUTE) に、本物の代わりに AF_UNIX の対 (SOCK_DGRAM) の片方を
// 決まった番号 (NL_FD_LO..NL_FD_HI) で渡し、その fd の送受信だけを捕まえる (z2trap_install_fdrange)。
// 送られた要求は z2k が読み、RTM_GETLINK は ioctl で集めた値から答えを作り、RTM_GETNEIGH には空の
// 一覧を返し、ほかは裏の本物の netlink (bind しない) へ回して、返ってきた答えをそのまま対のもう片方へ
// 書く。答えは送った時点でそろえて置くので、プログラムは普段どおり recv・poll で読める。
// 変更の要求 (ip addr add など) も本物へ回すので、今までどおり Android が断る。
// ⚠ 送り主の欄 (recvmsg の msg_name) は AF_UNIX のものになるので、受け取りも捕まえてカーネル
//   (nl_pid 0) に書き換える。マルチキャスト (ip monitor) は受けられないので、その bind は断る。
// ⚠ 表はプロセスで 1 つ (fork では写り、exec では z2k の起動し直しで空になる。裏の fd は CLOEXEC)
#define NL_FD_LO 960
#define NL_FD_HI 976
#define NL_PRIV_FD 980  // 裏の fd (本物の netlink・対のもう片方) を置く番号の下限
#define NL_MAX 16
// ns: 作ったときの net の名前空間 (§vnet。"" = 最初の名前空間)。本物と同じく、後で setns で戻っても作った名前空間の表を見る
// (netavark は名前空間の中でソケットを作り、外のスレッドから使う)
static struct { int fd, peer, real, proto; unsigned int portid, groups; char ns[48]; } g_nl[NL_MAX];  // groups: bind で購読したマルチキャスト (z2k の名前空間の route だけ)  // proto: 0 = NETLINK_ROUTE・12 = NETLINK_NETFILTER (§nft)
static int g_nl_lock;
static int g_nl_on;  // fd の範囲のフィルタが入っている (起動し直しの設定の "n")
static unsigned char g_nl_buf[65536], g_nl_out[65536];

struct z2_nlmsghdr { uint32_t len; uint16_t type, flags; uint32_t seq, pid; };
struct z2_iovec { void *base; unsigned long len; };
struct z2_msghdr { void *name; uint32_t namelen; uint32_t pad0; struct z2_iovec *iov; unsigned long iovlen;
                   void *control; unsigned long controllen; int flags; };
#define NLM_ALIGN(n) (((n) + 3u) & ~3u)

static int nl_find(long fd) {
    if (fd < NL_FD_LO || fd >= NL_FD_HI) return -1;
    for (int i = 0; i < NL_MAX; i++) if (g_nl[i].fd == fd && g_nl[i].peer > 0) return i;
    return -1;
}
static void nl_lock(void) { while (__atomic_exchange_n(&g_nl_lock, 1, __ATOMIC_ACQUIRE)) {} }
static void nl_unlock(void) { __atomic_store_n(&g_nl_lock, 0, __ATOMIC_RELEASE); }

static void vnet_ns_name(char *out);  // 今の net の名前空間の名前 (z2net.h)
static void *vnet_ns_swap(const char *name);  // 名前の名前空間の表を今の表にして、元を返す (z2net.h)
static void vnet_ns_restore(void *old);
// socket(AF_NETLINK, type, NETLINK_ROUTE・NETLINK_NETFILTER) の代わり。作れなければ 0 を返し、呼んだ側が本物を呼ぶ
static long nl_socket(long type, int proto) {
    int slot = -1;
    for (int i = 0; i < NL_MAX; i++) if (g_nl[i].peer <= 0) { slot = i; break; }
    if (slot < 0) return 0;
    long real = z2_raw_svc(SYS_socket, 16 /* AF_NETLINK */, 3 /* SOCK_RAW */ | 02000000 /* SOCK_CLOEXEC */, 0, 0, 0, 0);
    if (real < 0) return real;
    // 自分の番号 (portid) を決めさせる: bind は断られるので、何もしない NLMSG_NOOP を ACK 付きで送る
    // (カーネルは送った時点で自動で番号を付ける)。答えの ACK は読み捨てる
    struct { struct z2_nlmsghdr h; } noop = { { sizeof(noop), 1 /* NLMSG_NOOP */, 1 /* REQUEST */ | 4 /* ACK */, 0, 0 } };
    z2_raw_svc(SYS_sendto, real, (long)&noop, sizeof(noop), 0, 0, 0);
    while (z2_raw_svc(SYS_recvfrom, real, (long)g_nl_out, sizeof(g_nl_out), 0x40 /* MSG_DONTWAIT */, 0, 0) > 0) {}
    struct { uint16_t family, pad; uint32_t pid, groups; } sa = { 0, 0, 0, 0 };
    uint32_t sl = sizeof(sa);
    z2_raw_svc(SYS_getsockname, real, (long)&sa, (long)&sl, 0, 0, 0);
    int sv[2];
    long e = z2_raw_svc(SYS_socketpair, 1 /* AF_UNIX */, 2 /* SOCK_DGRAM */ | 02000000, 0, (long)sv, 0, 0);
    if (e < 0) { z2_raw_svc(SYS_close, real, 0, 0, 0, 0, 0); return e; }
    long fd = z2_raw_svc(SYS_fcntl, sv[0], (type & 02000000) ? 1030 /* F_DUPFD_CLOEXEC */ : 0 /* F_DUPFD */, NL_FD_LO, 0, 0, 0);
    long peer = z2_raw_svc(SYS_fcntl, sv[1], 1030, NL_PRIV_FD, 0, 0, 0);
    long rfd = z2_raw_svc(SYS_fcntl, real, 1030, NL_PRIV_FD, 0, 0, 0);
    z2_raw_svc(SYS_close, sv[0], 0, 0, 0, 0, 0);
    z2_raw_svc(SYS_close, sv[1], 0, 0, 0, 0, 0);
    z2_raw_svc(SYS_close, real, 0, 0, 0, 0, 0);
    if (fd < NL_FD_LO || fd >= NL_FD_HI || peer < 0 || rfd < 0) {  // 番号の範囲が埋まっている: 本物に任せる
        if (fd >= 0) z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
        if (peer >= 0) z2_raw_svc(SYS_close, peer, 0, 0, 0, 0, 0);
        if (rfd >= 0) z2_raw_svc(SYS_close, rfd, 0, 0, 0, 0, 0);
        return 0;
    }
    if (type & 04000 /* SOCK_NONBLOCK */) z2_raw_svc(SYS_fcntl, fd, 4 /* F_SETFL */, 04000 /* O_NONBLOCK */, 0, 0, 0);
    int big = 1 << 20;  // 答えを先に全部書くので、送る側の入れ物を大きく (wmem_max で頭打ち)
    z2_raw_svc(SYS_setsockopt, peer, 1 /* SOL_SOCKET */, 7 /* SO_SNDBUF */, (long)&big, sizeof(big), 0);
    g_nl[slot].fd = (int)fd; g_nl[slot].peer = (int)peer; g_nl[slot].real = (int)rfd; g_nl[slot].portid = sa.pid; g_nl[slot].proto = proto; g_nl[slot].groups = 0;
    vnet_ns_name(g_nl[slot].ns);
    return fd;
}

// 答えを 1 つの datagram としてプログラムの側へ置く
static void nl_put(int i, const void *p, unsigned long n) {
    if (n) z2_raw_svc(SYS_sendto, g_nl[i].peer, (long)p, (long)n, 0x40 /* MSG_DONTWAIT */, 0, 0);
}
static unsigned long nl_hdr(unsigned char *o, uint16_t type, uint16_t flags, uint32_t seq, uint32_t pid) {
    struct z2_nlmsghdr *h = (struct z2_nlmsghdr *)o;
    h->len = 16; h->type = type; h->flags = flags; h->seq = seq; h->pid = pid;
    return 16;
}
static unsigned long nl_attr(unsigned char *o, uint16_t type, const void *v, unsigned long vl) {
    uint16_t *a = (uint16_t *)o;
    a[0] = (uint16_t)(4 + vl); a[1] = type;
    memcpy(o + 4, v, vl);
    unsigned long n = NLM_ALIGN(4 + vl);
    for (unsigned long k = 4 + vl; k < n; k++) o[k] = 0;
    return n;
}
static void nl_done(int i, const struct z2_nlmsghdr *q) {
    unsigned char o[20];
    nl_hdr(o, 3 /* NLMSG_DONE */, 2 /* NLM_F_MULTI */, q->seq, g_nl[i].portid);
    ((struct z2_nlmsghdr *)o)->len = 20;
    *(int *)(o + 16) = 0;
    nl_put(i, o, 20);
}
// 拡張 ACK 付き (NLM_F_ACK_TLVS・NLMSGERR_ATTR_OFFS = 悪かった属性の、要求の nlmsghdr の頭からの位置。本物の NL_SET_BAD_ATTR・1.0.334)。
// nft はこの位置からコマンドのどこが悪いかを ^^^ で示す
static void nl_error_ext(int i, const struct z2_nlmsghdr *q, int err, uint32_t off) {
    unsigned char o[44];
    nl_hdr(o, 2 /* NLMSG_ERROR */, 0x100 /* NLM_F_CAPPED */ | 0x200 /* NLM_F_ACK_TLVS */, q->seq, g_nl[i].portid);
    ((struct z2_nlmsghdr *)o)->len = 44;
    *(int *)(o + 16) = err;
    memcpy(o + 20, q, 16);
    ((struct z2_nlmsghdr *)(o + 20))->len = 16;
    *(uint16_t *)(o + 36) = 8; *(uint16_t *)(o + 38) = 2 /* NLMSGERR_ATTR_OFFS */; *(uint32_t *)(o + 40) = off;
    nl_put(i, o, 44);
}
static void nl_error(int i, const struct z2_nlmsghdr *q, int err) {
    unsigned char o[36];
    nl_hdr(o, 2 /* NLMSG_ERROR */, 0x100 /* NLM_F_CAPPED */, q->seq, g_nl[i].portid);
    ((struct z2_nlmsghdr *)o)->len = 36;
    *(int *)(o + 16) = err;
    memcpy(o + 20, q, 16);
    ((struct z2_nlmsghdr *)(o + 20))->len = 16;
    nl_put(i, o, 36);
}

// インターフェース 1 つ分の RTM_NEWLINK を o に作る。無ければ 0
static unsigned long nl_link(unsigned char *o, int idx, const char *want, uint16_t flags, uint32_t seq, uint32_t pid) {
    static long ifsock = -1;
    if (ifsock < 0) {
        ifsock = z2_raw_svc(SYS_socket, 2 /* AF_INET */, 2 /* SOCK_DGRAM */ | 02000000, 0, 0, 0, 0);
        if (ifsock >= 0) { long m = z2_raw_svc(SYS_fcntl, ifsock, 1030, NL_PRIV_FD, 0, 0, 0); if (m >= 0) { z2_raw_svc(SYS_close, ifsock, 0, 0, 0, 0, 0); ifsock = m; } }
        if (ifsock < 0) return 0;
    }
    struct { char name[16]; union { int ival; short flags; char pad[24]; } u; } ifr;
    memset(&ifr, 0, sizeof(ifr));
    if (want) {
        size_t wl = strlen(want);
        if (wl >= 16) return 0;
        memcpy(ifr.name, want, wl);
        if (z2_raw_svc(SYS_ioctl, ifsock, 0x8933 /* SIOCGIFINDEX */, (long)&ifr, 0, 0, 0) < 0) return 0;
        idx = ifr.u.ival;
    } else {
        ifr.u.ival = idx;
        if (z2_raw_svc(SYS_ioctl, ifsock, 0x8910 /* SIOCGIFNAME */, (long)&ifr, 0, 0, 0) < 0) return 0;
    }
    char name[16];
    memcpy(name, ifr.name, 16); name[15] = 0;
    unsigned int fl = 0, mtu = 0, qlen = 0;
    if (z2_raw_svc(SYS_ioctl, ifsock, 0x8913 /* SIOCGIFFLAGS */, (long)&ifr, 0, 0, 0) == 0) fl = (unsigned short)ifr.u.flags;
    if (z2_raw_svc(SYS_ioctl, ifsock, 0x8921 /* SIOCGIFMTU */, (long)&ifr, 0, 0, 0) == 0) mtu = (unsigned int)ifr.u.ival;
    if (z2_raw_svc(SYS_ioctl, ifsock, 0x8942 /* SIOCGIFTXQLEN */, (long)&ifr, 0, 0, 0) == 0) qlen = (unsigned int)ifr.u.ival;
    // 種類はフラグから: LOOPBACK → loopback、BROADCAST → ether、ほか (携帯回線など NOARP の点対点) → none。
    // MAC アドレスは Android が読ませない (SIOCGIFHWADDR が EACCES) ので 0 を見せる
    uint16_t arphrd = (fl & 0x8) ? 772 : (fl & 0x2) ? 1 : 65534;
    if (fl & 0x40 /* IFF_RUNNING */) fl |= 0x10000 /* IFF_LOWER_UP */;
    unsigned long n = nl_hdr(o, 16 /* RTM_NEWLINK */, flags, seq, pid);
    o[n] = 0; o[n + 1] = 0; *(uint16_t *)(o + n + 2) = arphrd;  // ifinfomsg: family, pad, type
    *(int32_t *)(o + n + 4) = idx; *(uint32_t *)(o + n + 8) = fl; *(uint32_t *)(o + n + 12) = 0;
    n += 16;
    n += nl_attr(o + n, 3 /* IFLA_IFNAME */, name, strlen(name) + 1);
    if (mtu) n += nl_attr(o + n, 4 /* IFLA_MTU */, &mtu, 4);
    n += nl_attr(o + n, 13 /* IFLA_TXQLEN */, &qlen, 4);
    unsigned char op = (fl & 0x8) ? 0 /* UNKNOWN */ : (fl & 0x40) ? 6 /* UP */ : 2 /* DOWN */, lm = 0;
    n += nl_attr(o + n, 16 /* IFLA_OPERSTATE */, &op, 1);
    n += nl_attr(o + n, 17 /* IFLA_LINKMODE */, &lm, 1);
    uint32_t grp = 0;
    n += nl_attr(o + n, 27 /* IFLA_GROUP */, &grp, 4);
    if (arphrd != 65534) {
        unsigned char mac[6] = { 0 }, bc[6] = { 0xff, 0xff, 0xff, 0xff, 0xff, 0xff };
        n += nl_attr(o + n, 1 /* IFLA_ADDRESS */, mac, 6);
        n += nl_attr(o + n, 2 /* IFLA_BROADCAST */, arphrd == 772 ? mac : bc, 6);
    }
    ((struct z2_nlmsghdr *)o)->len = (uint32_t)n;
    return n;
}

static int vnet_cur_init(void);                                   // §vnet N4 (z2net.h)
static void vnet_host_dump(int i, const struct z2_nlmsghdr *q);
static int vnet_host_nl(int i, const struct z2_nlmsghdr *q);
static int vnet_host_has(void);
// RTM_GETLINK の一覧の絞り込み IFLA_MASTER (本物のカーネルは繋いだ bridge で絞る。netavark は片付けのとき、bridge に
// 繋がるものが残っていなければ bridge を消す)。無ければ 0
static int nl_req_master(const struct z2_nlmsghdr *q) {
    for (unsigned long a = 32; a + 8 <= q->len;) {
        const uint16_t *at = (const uint16_t *)((const unsigned char *)q + a);
        if (at[0] < 4) break;
        if (at[1] == 10 /* IFLA_MASTER */ && at[0] == 8) return *(const int32_t *)((const unsigned char *)q + a + 4);
        a += NLM_ALIGN(at[0]);
    }
    return 0;
}
// RTM_GETLINK に答える (一覧なら全部・1 つなら番号か名前で)
static void nl_getlink(int i, const struct z2_nlmsghdr *q) {
    uint32_t pid = g_nl[i].portid;
    if (q->flags & 0x300 /* NLM_F_DUMP */) {
        unsigned long o = 0;
        // bridge で絞るときは本物の分は無い (Android の本物のインターフェースは z2k の bridge に繋がらない)
        for (int idx = 1; idx <= 256 && !nl_req_master(q); idx++) {
            if (o + 512 > sizeof(g_nl_out)) { nl_put(i, g_nl_out, o); o = 0; }
            o += nl_link(g_nl_out + o, idx, 0, 2 /* NLM_F_MULTI */, q->seq, pid);
        }
        nl_put(i, g_nl_out, o);
        if (vnet_cur_init()) vnet_host_dump(i, q);  // 最初の名前空間に重ねた表の分 (§vnet N4)
        nl_done(i, q);
        return;
    }
    int idx = q->len >= 32 ? *(const int32_t *)((const unsigned char *)q + 20) : 0;
    char want[16]; int have = 0;
    for (unsigned long a = 32; idx == 0 && a + 4 <= q->len;) {  // IFLA_IFNAME で名指し
        const uint16_t *at = (const uint16_t *)((const unsigned char *)q + a);
        if (at[0] < 4) break;
        if (at[1] == 3 && at[0] > 4 && at[0] - 4 < 16) {
            memcpy(want, (const unsigned char *)q + a + 4, at[0] - 4u); want[at[0] - 4] = 0; have = 1;
        }
        a += NLM_ALIGN(at[0]);
    }
    unsigned long n = (idx || have) ? nl_link(g_nl_out, idx, have ? want : 0, 0, q->seq, pid) : 0;
    if (!n) { nl_error(i, q, -19 /* ENODEV */); return; }
    nl_put(i, g_nl_out, n);
    if (q->flags & 4 /* NLM_F_ACK */) nl_error(i, q, 0);
}

// 要求 1 つを裏の本物へ回し、返ってきた答えをすべてプログラムの側へ置く。カーネルは送った時点で答えを
// 用意し、一覧の続きは読むたびに作るので、読めなくなる (EAGAIN) まで読む
// no_done: 一覧の終わり (NLMSG_DONE) は置かない (後ろに足してから置く。§vnet N4)
static void nl_forward2(int i, const struct z2_nlmsghdr *q, int no_done) {
    struct { uint16_t family, pad; uint32_t pid, groups; } k = { 16, 0, 0, 0 };
    long s = z2_raw_svc(SYS_sendto, g_nl[i].real, (long)q, q->len, 0, (long)&k, sizeof(k));
    if (s < 0) { nl_error(i, q, (int)s); return; }
    for (;;) {
        long n = z2_raw_svc(SYS_recvfrom, g_nl[i].real, (long)g_nl_out, sizeof(g_nl_out), 0x40 /* MSG_DONTWAIT */, 0, 0);
        if (n <= 0) break;
        int end = 0;
        if (no_done)
            for (long off = 0; off + 16 <= n;) {
                const struct z2_nlmsghdr *h = (const struct z2_nlmsghdr *)(g_nl_out + off);
                if (h->len < 16) break;
                if (h->type == 3 /* NLMSG_DONE */) { n = off; end = 1; break; }
                off += NLM_ALIGN(h->len);
            }
        if (n > 0) nl_put(i, g_nl_out, (unsigned long)n);
        if (end) break;
    }
}
static void nl_forward(int i, const struct z2_nlmsghdr *q) { nl_forward2(i, q, 0); }

// 本物のインターフェース (番号 < 10000) の flags を変えない SETLINK か (ifinfomsg の後に属性が無く、ifi_change のビットが今と同じ)
static int nl_setlink_noop(const struct z2_nlmsghdr *q) {
    const unsigned char *m = (const unsigned char *)q + 16;
    int idx = *(const int32_t *)(m + 4);
    uint32_t fl = *(const uint32_t *)(m + 8), ch = *(const uint32_t *)(m + 12);
    if (idx <= 0 || idx >= 10000 || q->len > 32) return 0;
    if (!ch) ch = 0xffffffffu;
    long s = z2_raw_svc(SYS_socket, 2, 2 | 02000000, 0, 0, 0, 0);
    if (s < 0) return 0;
    struct { char name[16]; int v; char pad[20]; } ifr;
    memset(&ifr, 0, sizeof(ifr));
    ifr.v = idx;
    int ok = 0;
    if (z2_raw_svc(SYS_ioctl, s, 0x8910 /* SIOCGIFNAME */, (long)&ifr, 0, 0, 0) == 0 &&
        z2_raw_svc(SYS_ioctl, s, 0x8913 /* SIOCGIFFLAGS */, (long)&ifr, 0, 0, 0) == 0) {
        uint32_t cur = (uint32_t)(uint16_t)ifr.v;
        ok = ((cur ^ fl) & ch & 0xffff) == 0;
    }
    z2_raw_svc(SYS_close, s, 0, 0, 0, 0, 0);
    return ok;
}
// プログラムが送った要求 (いくつかの nlmsghdr) を順に処理する
static int vnet_nl(int i, const struct z2_nlmsghdr *q);  // net の名前空間の中 (§vnet・z2net.h)
static void nl_process1(int i, unsigned long len);
static void nft_process(int i, unsigned long len);  // NETLINK_NETFILTER (§nft・z2nft.h)
static void nl_process(int i, unsigned long len) {
    // ⚠ 答えを作る間だけ、ソケットを作った名前空間の表に差し替える (表はプロセスで 1 つ。その間にほかのスレッドが
    //   名前空間の中のソケットを使うと差し替えた方を見る)
    void *old = vnet_ns_swap(g_nl[i].ns);
    if (g_nl[i].proto == 12) nft_process(i, len); else nl_process1(i, len);
    vnet_ns_restore(old);
}
static void nl_process1(int i, unsigned long len) {
    for (unsigned long off = 0; off + 16 <= len;) {
        const struct z2_nlmsghdr *q = (const struct z2_nlmsghdr *)(g_nl_buf + off);
        if (q->len < 16 || off + q->len > len) break;
        if (vnet_nl(i, q)) { off += NLM_ALIGN(q->len); continue; }
        if (vnet_cur_init() && vnet_host_nl(i, q)) { off += NLM_ALIGN(q->len); continue; }  // 最初の名前空間に重ねた表 (§vnet N4)
        // 本物のインターフェースへの RTM_SETLINK・CREATE なしの RTM_NEWLINK で、変えるビット (ifi_change) が今の状態と同じで属性も無いもの
        // (Docker のホストのネットワークは lo を上げる): 本物では何も変わらない。Android は断る (EACCES) ので、root の見せかけでは成功で答える
        if ((q->type == 19 || (q->type == 16 && !(q->flags & 0x400))) && vnet_cur_init() && g_fakeroot && q->len >= 32 && nl_setlink_noop(q)) {
            if (q->flags & 4) nl_error(i, q, 0);
            off += NLM_ALIGN(q->len);
            continue;
        }
        switch (q->type) {
        case 18: /* RTM_GETLINK */ nl_getlink(i, q); break;
        case 22: case 26:  // RTM_GETADDR・GETROUTE の一覧: 本物の後に重ねた表の分を足す (§vnet N4)
            if ((q->flags & 0x300) == 0x300 && vnet_cur_init() && vnet_host_has()) { nl_forward2(i, q, 1); vnet_host_dump(i, q); nl_done(i, q); }
            else nl_forward(i, q);
            break;
        case 30: /* RTM_GETNEIGH */ case 66: /* RTM_GETNEIGHTBL */
            if (q->flags & 0x300) nl_done(i, q); else nl_error(i, q, -19);
            break;
        default: nl_forward(i, q); break;
        }
        off += NLM_ALIGN(q->len);
    }
}

static void nl_close(int i) {
    z2_raw_svc(SYS_close, g_nl[i].peer, 0, 0, 0, 0, 0);
    z2_raw_svc(SYS_close, g_nl[i].real, 0, 0, 0, 0, 0);
    g_nl[i].fd = g_nl[i].peer = g_nl[i].real = -1;
}

// 送り主の欄をカーネル (nl_pid 0) にする
static void nl_fill_name(void *name, uint32_t *namelen) {
    if (!name || !namelen) return;
    struct { uint16_t family, pad; uint32_t pid, groups; } k = { 16, 0, 0, 0 };
    uint32_t cap = *namelen;
    memcpy(name, &k, cap < sizeof(k) ? cap : sizeof(k));
    *namelen = sizeof(k);
}

// netlink の代わりの fd への syscall を受け持つ。受け持ったら 1
static int nl_handle(long nr, unsigned long long *r) {
    int i = nl_find((long)r[0]);
    if (i < 0) return 0;
    long ret = 0;
    nl_lock();
    switch (nr) {
    case SYS_sendto: case SYS_sendmsg: case SYS_write: case SYS_writev: {  // busybox の ip は要求を write で送る
        unsigned long n = 0;
        if (nr == SYS_writev) {
            const struct z2_iovec *iv = (const struct z2_iovec *)r[1];
            if (!iv && r[2]) { ret = -EFAULT; break; }
            for (unsigned long k = 0; k < (unsigned long)r[2]; k++) {
                unsigned long l = iv[k].len;
                if (n + l > sizeof(g_nl_buf)) l = sizeof(g_nl_buf) - n;
                memcpy(g_nl_buf + n, iv[k].base, l);
                n += l;
                ret += (long)iv[k].len;
            }
        } else if (nr == SYS_sendto || nr == SYS_write) {
            n = (unsigned long)r[2] < sizeof(g_nl_buf) ? (unsigned long)r[2] : sizeof(g_nl_buf);
            if (n && !r[1]) { ret = -EFAULT; break; }
            memcpy(g_nl_buf, (const void *)r[1], n);
            ret = (long)r[2];
        } else {
            const struct z2_msghdr *m = (const struct z2_msghdr *)r[1];
            if (!m) { ret = -EFAULT; break; }
            for (unsigned long k = 0; k < m->iovlen; k++) {
                unsigned long l = m->iov[k].len;
                if (n + l > sizeof(g_nl_buf)) l = sizeof(g_nl_buf) - n;
                memcpy(g_nl_buf + n, m->iov[k].base, l);
                n += l;
                ret += (long)m->iov[k].len;
            }
        }
        nl_process(i, n);
        break;
    }
    case SYS_recvfrom: {  // (fd, buf, len, flags, src, srclen)
        unsigned long long a[6] = { r[0], r[1], r[2], r[3], 0, 0 };
        nl_unlock();
        ret = z2trap_fwd6(SYS_recvfrom, a);  // 待つことがあるので鍵を外して読む
        if (ret >= 0) nl_fill_name((void *)r[4], (uint32_t *)r[5]);
        r[0] = (unsigned long long)ret;
        return 1;
    }
    case SYS_recvmsg: {
        nl_unlock();
        struct z2_msghdr *m = (struct z2_msghdr *)r[1];
        uint32_t cap = m ? m->namelen : 0;  // 本物の受け取りは長さを AF_UNIX の名前 (0) に書き換える
        ret = z2trap_fwd6(SYS_recvmsg, r);
        if (ret >= 0 && m) { m->namelen = cap; nl_fill_name(m->name, &m->namelen); }
        r[0] = (unsigned long long)ret;
        return 1;
    }
    case SYS_getsockname: {
        struct { uint16_t family, pad; uint32_t pid, groups; } sa = { 16, 0, g_nl[i].portid, g_nl[i].groups };
        uint32_t *len = (uint32_t *)r[2];
        if (!r[1] || !len) { ret = -EFAULT; break; }
        memcpy((void *)r[1], &sa, *len < sizeof(sa) ? *len : sizeof(sa));
        *len = sizeof(sa);
        break;
    }
    case SYS_getpeername:
        nl_fill_name((void *)r[1], (uint32_t *)r[2]);
        break;
    case SYS_bind: {  // マルチキャストの購読 (nl_groups): z2k の名前空間の route は受ける (リンクの知らせは vnet_nl が流す)。本物の分は Android が断る
        const uint32_t *sa = (const uint32_t *)r[1];
        uint32_t gr = (sa && r[2] >= 12) ? sa[2] : 0;
        if (gr && (g_nl[i].proto != 0 || !g_nl[i].ns[0])) { ret = -EACCES; break; }
        g_nl[i].groups = gr;
        ret = 0;
        break;
    }
    case SYS_connect:
        break;
    case SYS_setsockopt:  // SOL_NETLINK の設定 (拡張の ACK など) は受けたことに。SO_*BUFFORCE の EPERM も
        if ((int)r[1] == 270 /* SOL_NETLINK */) break;
        ret = z2trap_fwd6(nr, r);
        if (ret == -EPERM && (int)r[1] == 1 && ((int)r[2] == 32 || (int)r[2] == 33)) ret = 0;
        break;
    case SYS_getsockopt: {  // SO_TYPE・SO_DOMAIN・SO_PROTOCOL は netlink として答える
        int *v = (int *)r[3];
        uint32_t *vl = (uint32_t *)r[4];
        int lvl = (int)r[1], opt = (int)r[2], val = -1;
        if (lvl == 1 && opt == 3 /* SO_TYPE */) val = 3 /* SOCK_RAW */;
        else if (lvl == 1 && opt == 39 /* SO_DOMAIN */) val = 16;
        else if (lvl == 1 && opt == 38 /* SO_PROTOCOL */) val = g_nl[i].proto;
        else if (lvl == 270) val = 0;
        if (val >= 0) {
            if (!v || !vl || *vl < 4) { ret = -EINVAL; break; }
            *v = val; *vl = 4;
            break;
        }
        ret = z2trap_fwd6(nr, r);
        break;
    }
    case SYS_close:
        nl_close(i);
        ret = z2trap_fwd6(nr, r);
        break;
    default:
        nl_unlock();
        return 0;
    }
    nl_unlock();
    r[0] = (unsigned long long)ret;
    return 1;
}

#include "z2fuse.h"  // FUSE (§fuse・段階 3)

// ---- close_range: z2k が持つ fd を残す ---------------------------------------------------------------
// close_range(3, ~0U, flags) で 3 番以上を全部閉じる (CLOSE_RANGE_CLOEXEC なら exec で閉じる印を付ける)
// プログラムがある (crun・python の subprocess・sshd)。そのまま通すと、z2k が exec の後へ渡す fd
// (名前空間 958・959・977〜979、FUSE の表 899、裏の fd 980〜 など) まで消え、exec した先が名前空間から外れる。
// 780〜1023 の中は 1 つずつ: z2k の fd (899〜959・976〜1023) は残し、プログラムに見せている偽の fd
// (FUSE 780〜898・netlink 960〜975) は close と同じ後始末をしてから閉じる。外は本物の close_range に任せる
#define CR_LO 780
#define CR_HI 1023
static int cr_is_z2k_fd(long fd) { return (fd >= 899 && fd <= 959) || (fd >= 976 && fd <= CR_HI); }
static long close_range_do(unsigned int lo, unsigned int hi, unsigned int flags) {
    if (lo > hi || (flags & ~6u /* UNSHARE 2・CLOEXEC 4 */)) return -EINVAL;
    if (hi < CR_LO || lo > CR_HI) return z2_raw_svc(436, lo, hi, flags, 0, 0, 0);
    long e;
    if (flags & 2) {  // CLOSE_RANGE_UNSHARE: 先に fd の表を分ける (何も閉じない範囲で)
        if ((e = z2_raw_svc(436, ~0u, ~0u, 2, 0, 0, 0)) < 0) return e;
        flags &= ~2u;
    }
    if (lo < CR_LO && (e = z2_raw_svc(436, lo, CR_LO - 1, flags, 0, 0, 0)) < 0) return e;
    if (hi > CR_HI && (e = z2_raw_svc(436, CR_HI + 1, hi, flags, 0, 0, 0)) < 0) return e;
    for (long fd = lo < CR_LO ? CR_LO : lo; fd <= (long)(hi > CR_HI ? CR_HI : hi); fd++) {
        if (cr_is_z2k_fd(fd)) continue;
        if (flags & 4) {  // CLOSE_RANGE_CLOEXEC
            long fl = z2_raw_svc(SYS_fcntl, fd, 1 /* F_GETFD */, 0, 0, 0, 0);
            if (fl >= 0 && !(fl & 1)) z2_raw_svc(SYS_fcntl, fd, 2 /* F_SETFD */, fl | 1, 0, 0, 0);
            continue;
        }
        unsigned long long rr[6] = { (unsigned long long)fd, 0, 0, 0, 0, 0 };
        if (g_nl_on && nl_handle(SYS_close, rr)) continue;
        if (g_fuse_on && (fdev_handle(SYS_close, rr) || fz_fd_handle(SYS_close, rr))) continue;
        z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    }
    return 0;
}
static void crash_wrap(int sig, siginfo_t *si, void *ucv);  // §crash (下の Z2K_CRASHLOG)。z2ns.h の pid_sigwrap_all が包み直さないよう
static void crash_dfl(int sig, siginfo_t *si, void *ucv);
#include "z2ns.h"  // 名前空間 (§ns・段階 4)。§ipc (z2ipc.h) の後で
// SCM_CREDENTIALS の pid (上の scm_patch)。scm_real_pid(0) は pid の名前空間の中なら -1 (書き換えが要るかの問い合わせ)
static int scm_real_pid(unsigned int v) {
    if (!g_pid.t) return (int)v;
    if (v == 0) return -1;
    return (int)v == pid_self_v() ? (int)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0) : (int)v;
}
static unsigned int scm_view_pid(unsigned int real) { return g_pid.t ? (unsigned int)pid_v_of((int)real) : real; }
#include "z2ovl.h"  // OverlayFS (§ovl・段階 4)。§ns (z2ns.h) の mount の表を使う
#include "z2nft.h"  // nftables の代わり (§nft)。§vnet (z2net.h) の置き場と §nl の答えの道具を使う

static void on_sigsys_inner(int sig, siginfo_t *si, void *ucv, unsigned long long *r, long nr);
static void on_sigsys_body(int sig, siginfo_t *si, void *ucv);

// ---- 名前空間ごとの sysctl の fd を procfs に見せる (1.1.32) ----------------------------------------
// /proc/sys/net の値 (§vnet N4) は z2k の置き場のファイル (.z2k-net/ns-<名前>/sysctl/…) か、既定の値の memfd で答えている。
// runc 1.5 (libpathrs) は /proc の中を 1 段ずつ開き、開いたものの fstatfs が PROC_SUPER_MAGIC か・statx の mount id が
// /proc と同じかを確かめる (「mount id mismatch in restricted procfs resolver」で止まった)。本物の /proc の中のファイルと
// 同じ答えにする (cgroup の置き場の fstatfs を cgroup2 に見せているのと同じ)
static int sysctl_fake_fd(long fd) {
    char lk[40], h[Z2P_MAX];
    size_t lo = put_str_raw(lk, "/proc/self/fd/");
    lo += put_dec(lk + lo, (unsigned long)fd);
    lk[lo] = 0;
    long n = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)lk, (long)h, sizeof(h) - 1, 0, 0);
    if (n <= 0) return 0;
    h[n] = 0;
    if (startswith(h, "/memfd:z2k-sysctl")) return 1;
    for (const char *q = h; *q; q++)
        if (!memcmp(q, "/.z2k-net/ns-", 13)) {
            for (const char *t = q + 13; *t; t++) if (!memcmp(t, "/sysctl/", 8)) return 1;
            return 0;
        }
    return 0;
}
// statx の STATX_MNT_ID_UNIQUE (1.1.32): このカーネルは /proc/sys の中のファイルにだけ、頼んでも古い形の mount id
// (STATX_MNT_ID) しか返さない (/proc そのものや /proc/self/status は新しい形)。libpathrs は /proc の新しい形の id と
// 1 段ずつ比べるので、/proc/sys/net/ipv4/ping_group_range で必ず食い違っていた。古い形の id が /proc と同じなら、
// /proc の新しい形の id で答える (同じ mount なので本物のカーネルが返すはずの値)
static long statx_unique_fix(const unsigned long long *r, long ret) {
    if (ret != 0 || !r[4] || !((unsigned int)r[3] & 0x4000u)) return ret;
    unsigned char *o = (unsigned char *)r[4];
    unsigned int m = *(unsigned int *)o;
    if ((m & 0x4000u) || !(m & 0x1000u)) return ret;
    unsigned char px[256];
    if (z2_raw_svc(SYS_statx, AT_FDCWD, (long)"/proc", 0, 0x1000, (long)px, 0) != 0 || !(*(unsigned int *)px & 0x1000u) ||
        memcmp(px + 0x90, o + 0x90, 8)) return ret;
    if (z2_raw_svc(SYS_statx, AT_FDCWD, (long)"/proc", 0, 0x4000, (long)px, 0) != 0 || !(*(unsigned int *)px & 0x4000u)) return ret;
    memcpy(o + 0x90, px + 0x90, 8);
    *(unsigned int *)o = (m & ~0x1000u) | 0x4000u;
    return ret;
}
static long sysctl_fake_fs(long nr, const unsigned long long *r, long ret) {
    if (ret != 0 || (long)(int)r[0] < 0) return ret;
    if (nr == SYS_fstatfs) {
        if (r[1] && sysctl_fake_fd((long)(int)r[0])) *(long *)r[1] = 0x9fa0;  // PROC_SUPER_MAGIC (f_type)
        return ret;
    }
    // statx(fd, "", AT_EMPTY_PATH, mask, buf)
    if (nr != SYS_statx || !r[4] || !(r[2] & 0x1000) || !r[1] || ((const char *)r[1])[0]) return ret;
    if (!sysctl_fake_fd((long)(int)r[0])) return ret;
    unsigned char px[256];
    if (z2_raw_svc(SYS_statx, AT_FDCWD, (long)"/proc", 0, (long)(unsigned int)r[3], (long)px, 0) != 0) return ret;
    unsigned char *o = (unsigned char *)r[4];
    unsigned int want = (unsigned int)r[3] & (0x1000u /* STATX_MNT_ID */ | 0x4000u /* STATX_MNT_ID_UNIQUE */);
    memcpy(o + 0x88, px + 0x88, 8);  // stx_dev_major・stx_dev_minor
    memcpy(o + 0x90, px + 0x90, 8);  // stx_mnt_id
    *(unsigned int *)o = (*(unsigned int *)o & ~(0x1000u | 0x4000u)) | (*(unsigned int *)px & want);
    return ret;
}

// ---- 処理役専用のスタック ------------------------------------------------------------------
// ⚠ 処理役 (パスの読み替え) は 40KB ほどスタックを使う。SA_ONSTACK なので、プログラムが
//   小さなシグナル専用スタックを用意していると (bionic は全スレッドに、Rust・Go も自分で
//   用意する) そこで動いて溢れる。入口で、スレッドごとの専用スタックに乗り換える。
//   すでに専用スタックの上にいる (処理役の途中で入れ子になった) ときは乗り換えない。
// ⚠ 1.2.125 までは 128KB で、一番下に番兵が無かった。呼び出しの一番深い道は 1.2.102 で既に 150KB ほどあり、
//   1.2.124 で処理役の入口 (on_sigsys_inner) が 8KB 深くなると、podman の mount の処理などで溢れて、すぐ下の
//   領域 (Go のヒープ・ほかのスレッドの専用スタック) へパスの文字列を黙って書き込み、Go のプログラムが
//   SIGSEGV・SIGBUS・「taggedPointerPack」で落ちた。256KB にし、一番下の HSTACK_GUARD を PROT_NONE の
//   番兵にする (溢れたらその場で落ち、ほかを壊さない)。使わないページは触らないので実メモリは増えない
#define HSTACK_SIZE (256ul << 10)
#define HSTACK_GUARD (16ul << 10)  // 番兵 (16KB ページの端末でもページ 1 枚)
#define HSTACK_SLOTS 1024
// ⚠ 1.1.16 までは組を外さなかった。vfork の子 (CLONE_VM) は親のメモリのこの表に自分の組を足すので、子を起動する
//   たびに 1 組と 128KB が増え、1023 回で一杯になった。その後の SIGSYS はプログラムのシグナル専用スタックの上で
//   処理され、Go (32KB) では溢れて隣のメモリを壊した (podman build の長い RUN: buildah が `crun state` を繰り返し
//   起動し、goroutine の g.stack が書き換わって「entersyscall inconsistent sp」)。
//   → 組に持ち主のプロセス (tgid) を覚え、新しい tid が組を作るときは、居なくなった tid (tgkill(tgid, tid, 0) が
//   ESRCH) の組のスタックを表のどこからでも引き取る。引き取った組は「抜け殻」(HS_GONE) にして、次の組を作るときに使う。
//   探し方は最初の空き (0) で止まるので、抜け殻を空きに戻すと先の組を見失う。そのため 0 に戻さない
//   ⚠ 錠は使わない (fork した子が錠を持ったまま写すと、子が組を作れずに止まる)。組の状態は tid の CAS だけで動かす
#define HS_GONE (-1)  // 抜け殻: 探すときは通り過ぎ、組を作るときは使う
#define HS_BUSY (-2)  // スタックを引き取っている途中
static struct { int tid; int tgid; unsigned long base; } g_hstack[HSTACK_SLOTS];

// 居なくなった組のスタックを 1 つ引き取る (無ければ 0)。生きている組は tgkill を 1 回ずつ確かめる
static unsigned long hstack_take_dead(void) {
    for (int k = 0; k < HSTACK_SLOTS; k++) {
        int t = __atomic_load_n(&g_hstack[k].tid, __ATOMIC_ACQUIRE);
        if (t <= 0) continue;
        unsigned long b = __atomic_load_n(&g_hstack[k].base, __ATOMIC_ACQUIRE);  // 0 = 作っている途中
        int g = g_hstack[k].tgid;
        if (!b || g <= 0 || sc(SYS_tgkill, g, t, 0, 0, 0, 0) != -ESRCH) continue;
        if (!__atomic_compare_exchange_n(&g_hstack[k].tid, &t, HS_BUSY, 0, __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE)) continue;
        __atomic_store_n(&g_hstack[k].base, 0, __ATOMIC_RELEASE);
        __atomic_store_n(&g_hstack[k].tid, HS_GONE, __ATOMIC_RELEASE);
        return b;
    }
    return 0;
}

static unsigned long hstack_top(void) {
    int tid = (int)sc(SYS_gettid, 0, 0, 0, 0, 0, 0);
    unsigned h = (unsigned)tid * 2654435761u;
    for (int i = 0; i < HSTACK_SLOTS; i++) {  // 自分の組を探す (最初の空きまで)
        unsigned k = (h + (unsigned)i) % HSTACK_SLOTS;
        int cur = __atomic_load_n(&g_hstack[k].tid, __ATOMIC_ACQUIRE);
        if (cur == tid) {
            unsigned long b = __atomic_load_n(&g_hstack[k].base, __ATOMIC_ACQUIRE);
            if (b) return b + HSTACK_SIZE;
        }
        if (cur == 0) break;
    }
    // 無い: スタックを用意してから (居なくなった組のもの、無ければ新しく)、探し道の最初の空きか抜け殻に組を作る
    unsigned long base = hstack_take_dead();
    if (!base) {
        long m = sc(SYS_mmap, 0, HSTACK_SIZE, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS | 0x20000, -1, 0);
        if (m < 0 && m > -4096) return 0;
        base = (unsigned long)m;
        sc(SYS_mprotect, (long)base, HSTACK_GUARD, PROT_NONE, 0, 0, 0);  // 番兵 (上の ⚠)。引き取ったスタックは付いたまま
    }
    int tgid = (int)sc(SYS_getpid, 0, 0, 0, 0, 0, 0);
    for (int i = 0; i < HSTACK_SLOTS; i++) {
        unsigned k = (h + (unsigned)i) % HSTACK_SLOTS;
        int cur = __atomic_load_n(&g_hstack[k].tid, __ATOMIC_ACQUIRE);
        if (cur != 0 && cur != HS_GONE) continue;
        if (!__atomic_compare_exchange_n(&g_hstack[k].tid, &cur, tid, 0, __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE)) { i--; continue; }  // 取られた: 同じ組を見直す
        g_hstack[k].tgid = tgid;  // base より先に (base が 0 の組は引き取りの対象にしない)
        __atomic_store_n(&g_hstack[k].base, base, __ATOMIC_RELEASE);
        return base + HSTACK_SIZE;
    }
    sc(SYS_munmap, (long)base, HSTACK_SIZE, 0, 0, 0, 0);  // 表が生きている組で一杯: 今のスタックのまま
    return 0;
}

// fn(a0, a1, a2) を、top を頂上とするスタックの上で呼ぶ
extern void z2k_call_on_stack(unsigned long top, void *fn, long a0, long a1, long a2);
#if defined(__x86_64__)
// rdi = top, rsi = fn, rdx = a0, rcx = a1, r8 = a2。元の rsp を新しいスタックに置き、戻ったら戻す。
// 呼ぶ直前の rsp は 16 の倍数 (rbp を積んだ後に揃え、元の rsp を 16 バイトで置く)
__asm__(".text\n.globl z2k_call_on_stack\n.hidden z2k_call_on_stack\nz2k_call_on_stack:\n"
        "  push %rbp\n"
        "  mov %rsp, %rbp\n"
        "  and $-16, %rdi\n"
        "  mov %rsp, %rax\n"
        "  mov %rdi, %rsp\n"
        "  sub $16, %rsp\n"
        "  mov %rax, (%rsp)\n"
        "  mov %rsi, %rax\n"
        "  mov %rdx, %rdi\n"
        "  mov %rcx, %rsi\n"
        "  mov %r8, %rdx\n"
        "  call *%rax\n"
        "  mov (%rsp), %rsp\n"
        "  pop %rbp\n"
        "  ret\n");
#else
__asm__(".text\n.globl z2k_call_on_stack\n.hidden z2k_call_on_stack\nz2k_call_on_stack:\n"
        "  stp x29, x30, [sp, #-16]!\n"
        "  mov x29, sp\n"
        "  mov x9, sp\n"
        "  and x0, x0, #~15\n"
        "  mov sp, x0\n"
        "  sub sp, sp, #16\n"
        "  str x9, [sp]\n"
        "  mov x16, x1\n"
        "  mov x0, x2\n"
        "  mov x1, x3\n"
        "  mov x2, x4\n"
        "  blr x16\n"
        "  ldr x9, [sp]\n"
        "  mov sp, x9\n"
        "  ldp x29, x30, [sp], #16\n"
        "  ret\n");
#endif

// プログラムのシグナル専用スタックの上で届いたときは、乗り換えた先 (z2k の専用スタック) を
// 処理の間だけシグナル専用スタックとして登録する。
// ⚠ 処理役の中で 2 回目の SIGSYS が出ると (z2k が代わりに呼んだ syscall を Android のフィルタが
//   止める: この端末では faccessat2)、カーネルは「今はシグナル専用スタックの上にいない」と見て、
//   2 回目をプログラムのシグナル専用スタックの**先頭**に積む。そこには 1 回目の記録 (戻り先の
//   レジスタ) があるので上書きされ、戻ったところで落ちる (gdb の file で再現)。専用スタックを
//   登録しておけば、2 回目は今の位置の下に積まれる。ptrace の z2root には無い問題
// ⚠ 乗り換えてから登録し直すまでの間 (on_sigsys_alt の sigaltstack まで) に別のシグナルが来ると、カーネルは
//   「専用スタックの上にいない」と見て、プログラムの専用スタックの**先頭**に積む。そこにはこの SIGSYS の記録が
//   あるので上書きされ、戻ったところで壊れた番地へ飛ぶ (Go が SIGURG で割り込むと PC が g の番地になって落ちた)。
//   乗り換える前に SIGSYS 以外を止め、登録し直してから届いたときのマスクに戻す
struct z2k_stack { void *sp; int flags; unsigned long size; };
static void on_sigsys_alt(int sig, siginfo_t *si, void *ucv) {
    unsigned long top = hstack_top();
    struct z2k_stack hs = { (void *)(top - HSTACK_SIZE), 0, HSTACK_SIZE };
    sc(SYS_sigaltstack, (long)&hs, 0, 0, 0, 0, 0);  // 今は元の専用スタックの上にいないので変えられる
    uint64_t m;
    memcpy(&m, &((ucontext_t *)ucv)->uc_sigmask, 8);  // 届いたときのマスク (SA_NODEFER・sa_mask は 0)
    m &= ~(1ull << (SIGSYS - 1));
    sc(SYS_rt_sigprocmask, 2 /* SIG_SETMASK */, (long)&m, 0, 8, 0, 0);
    on_sigsys_body(sig, si, ucv);
}
static int on_sigsys_quick(const siginfo_t *si, ucontext_t *uc);  // fork の前後の近道 (下)
static void on_sigsys(int sig, siginfo_t *si, void *ucv) {
    if (on_sigsys_quick(si, (ucontext_t *)ucv)) return;
    unsigned long top = hstack_top();
    unsigned long sp = (unsigned long)__builtin_frame_address(0);
    if (!top || (sp < top && sp >= top - HSTACK_SIZE)) { on_sigsys_body(sig, si, ucv); return; }
    // 届いたときのシグナル専用スタックの設定 (カーネルが ucontext に写す)。登録があり、自動で外す
    // 指定 (SS_AUTODISARM) でもなく、いまその上にいるときだけ入れ替える
    const struct z2k_stack *us = (const struct z2k_stack *)&((ucontext_t *)ucv)->uc_stack;
    unsigned long lo = (unsigned long)us->sp;
    int on_alt = !(us->flags & 2 /* SS_DISABLE */) && !(us->flags & (int)(1u << 31) /* SS_AUTODISARM */) &&
                 sp >= lo && sp < lo + us->size;
    if (!on_alt) { z2k_call_on_stack(top, (void *)on_sigsys_body, sig, (long)si, (long)ucv); return; }
    struct z2k_stack prog = { us->sp, 0, us->size };
    uint64_t all = ~((1ull << (SIGSYS - 1)) | (1ull << (SIGKILL - 1)) | (1ull << (SIGSTOP - 1)));
    sc(SYS_rt_sigprocmask, 0 /* SIG_BLOCK */, (long)&all, 0, 8, 0, 0);  // 乗り換えの間 (上の ⚠)
    z2k_call_on_stack(top, (void *)on_sigsys_alt, sig, (long)si, (long)ucv);
    sc(SYS_sigaltstack, (long)&prog, 0, 0, 0, 0, 0);  // 専用スタックから降りたので元へ戻せる
}

// ---- §nest: プログラム自身の seccomp の守りを本当に入れる (入れ子のエンジン・z2bench・file など) -----------
// そのまま入れると、z2k の処理役が呼ぶ syscall まで止められて落ちる (守りは番地を見ない)。そこで先頭に
// 「z2_raw_svc の番地から出た syscall は ALLOW」を足してから入れる。z2k の syscall はすべてそこから出る。
// 入れ子のエンジンが代わりに呼ぶ syscall はその処理役の番地から出るので、外側の z2k がもう一度受けて
// 読み替える (外側と内側が重なる)。
// ⚠ 守りが ERRNO を返す syscall でも z2k が受けるもの (openat など) は、seccomp の優先順位で TRAP が勝ち、
//   z2k が処理する (守りの判定を完全には再現しない。KILL は効く)
#define NEST_MAX_INSNS 4096
static int g_nest_lock;
extern void z2k_restorer(void);  // 下の install_handler の rt_sigreturn の踏み台
static long install_guest_filter(long nr, const unsigned long long *r) {
    struct sf { unsigned short code; unsigned char jt, jf; unsigned int k; };
    const struct { unsigned short len; const struct sf *filter; } *in = (const void *)r[2];
    unsigned len = in->len;
    if (!len || len > NEST_MAX_INSNS - 16) return -EINVAL;
    static struct sf prog[NEST_MAX_INSNS];
    while (__atomic_exchange_n(&g_nest_lock, 1, __ATOMIC_ACQUIRE)) {}
    const unsigned ip_lo = 8 /* offsetof(seccomp_data, instruction_pointer) */, ip_hi = ip_lo + 4;
    int p = 0;
    // 番地が [start, end) の syscall は ALLOW。違えば 6 命令先 (次の組) へ
#define NEST_ALLOW_RANGE(start, end) do {                                                          \
        prog[p++] = (struct sf){ 0x20 /* LD|W|ABS */, 0, 0, ip_hi };                                \
        prog[p++] = (struct sf){ 0x15 /* JMP|JEQ|K */, 0, 4, (unsigned)((start) >> 32) };          \
        prog[p++] = (struct sf){ 0x20, 0, 0, ip_lo };                                               \
        prog[p++] = (struct sf){ 0x35 /* JMP|JGE|K */, 0, 2, (unsigned)(start) };  /* 下なら次へ */ \
        prog[p++] = (struct sf){ 0x35, 1, 0, (unsigned)(end) };                    /* 上なら次へ */ \
        prog[p++] = (struct sf){ 0x06 /* RET|K */, 0, 0, 0x7fff0000u /* SECCOMP_RET_ALLOW */ };   \
    } while (0)
    NEST_ALLOW_RANGE((uintptr_t)(void *)z2_raw_svc, (uintptr_t)(void *)z2_raw_svc_end + Z2_SVC_TAIL);
    // 処理役から戻る rt_sigreturn は z2k_restorer から出る (z2_raw_svc の外)。これも通さないと、
    // rt_sigreturn を許さない守り (openssh の権限分離の子・sshd-auth など) では、z2k が受け持った
    // syscall から戻るたびに守りに殺される — 守りを付ける prctl 自身も z2k が受けるので、付けた瞬間に死ぬ。
    // 踏み台は rt_sigreturn しか呼ばないので、番地だけで見分けてよい
    NEST_ALLOW_RANGE((uintptr_t)(void *)z2k_restorer, (uintptr_t)(void *)z2k_restorer + 12);
#undef NEST_ALLOW_RANGE
    prog[p++] = (struct sf){ 0x00 /* LD|IMM */, 0, 0, 0 };                                // A を 0 に戻してから元の守りへ
    memcpy(prog + p, in->filter, len * sizeof(struct sf));
    // 目印 0 の TRAP (RET|K の SECCOMP_RET_TRAP) は Android のアプリ用フィルタの SIGSYS と区別が付かないので、
    // 目印を Z2K_GUEST0_TAG にして入れる。プログラムへ渡す前に 0 に戻す (on_sigsys_inner)。
    // 書き換えた守りはカーネルが持つので exec を越えても見分けられる。
    // ⚠ RET|A (返す値を計算する守り) は書き換えられない。プログラムが Z2K_GUEST0_TAG を自分で使うと 0 に見える
    for (unsigned i = 0; i < len; i++) {
        struct sf *f = &prog[p + i];
        if (f->code == 0x06 /* RET|K */ && f->k == 0x00030000u /* SECCOMP_RET_TRAP | 0 */) f->k |= Z2K_GUEST0_TAG;
    }
    struct { unsigned short len; const struct sf *filter; } out = { (unsigned short)(len + p), prog };
    long ret = nr == SYS_prctl
        ? z2_raw_svc(SYS_prctl, 22 /* PR_SET_SECCOMP */, 2 /* SECCOMP_MODE_FILTER */, (long)&out, 0, 0, 0)
        : z2_raw_svc(SYS_seccomp, 1 /* SECCOMP_SET_MODE_FILTER */, (long)r[1], (long)&out, 0, 0, 0);
    __atomic_store_n(&g_nest_lock, 0, __ATOMIC_RELEASE);
    return ret;
}

// ---- z2k 自身の記録 (Z2K_TRACE=<ファイル>) -----------------------------------------------------
// z2k が処理した syscall は、中で済ませたものはカーネルに届かないので本物の strace には見えない。
// 環境変数 Z2K_TRACE にゲストのパスを書いて起こすと、そのプロセスと子孫 (環境変数を引き継ぐもの) が、
// z2k の扱った syscall を strace に近い書式で追記する: "<pid> <名前>(<引数>) = <戻り値>"。
// パスの引数はプログラムが渡したまま (rootfs の中のパス) で書く。z2root の Z2ROOT_TRACE に当たる
static int g_trace_fd = -1;
static char g_trace_host[Z2P_MAX];  // 記録のホストのパス (プログラムが fd を全部閉じたら開き直す。crun のコンテナの中)
static const struct { short nr; const char *name; } kScName[] = {
    { SYS_openat, "openat" }, { 437, "openat2" }, { SYS_newfstatat, "newfstatat" }, { SYS_statx, "statx" },
    { SYS_faccessat, "faccessat" }, { 439, "faccessat2" }, { SYS_unlinkat, "unlinkat" }, { SYS_mkdirat, "mkdirat" },
    { SYS_mknodat, "mknodat" }, { SYS_fchmodat, "fchmodat" }, { 452, "fchmodat2" }, { SYS_fchownat, "fchownat" },
    { SYS_utimensat, "utimensat" }, { SYS_truncate, "truncate" }, { SYS_chdir, "chdir" }, { SYS_statfs, "statfs" },
    { SYS_inotify_add_watch, "inotify_add_watch" }, { SYS_setxattr, "setxattr" }, { SYS_lsetxattr, "lsetxattr" },
    { SYS_getxattr, "getxattr" }, { SYS_lgetxattr, "lgetxattr" }, { SYS_listxattr, "listxattr" },
    { SYS_llistxattr, "llistxattr" }, { SYS_removexattr, "removexattr" }, { SYS_lremovexattr, "lremovexattr" },
    { SYS_symlinkat, "symlinkat" }, { SYS_readlinkat, "readlinkat" }, { SYS_linkat, "linkat" },
    { SYS_renameat, "renameat" }, { SYS_renameat2, "renameat2" }, { SYS_getcwd, "getcwd" }, { SYS_bind, "bind" },
    { SYS_connect, "connect" }, { SYS_execve, "execve" }, { SYS_execveat, "execveat" }, { SYS_getuid, "getuid" },
    { SYS_geteuid, "geteuid" }, { SYS_getgid, "getgid" }, { SYS_getegid, "getegid" }, { SYS_getresuid, "getresuid" },
    { SYS_getresgid, "getresgid" }, { SYS_getgroups, "getgroups" }, { SYS_setuid, "setuid" }, { SYS_setgid, "setgid" },
    { SYS_setreuid, "setreuid" }, { SYS_setregid, "setregid" }, { SYS_setresuid, "setresuid" },
    { SYS_setresgid, "setresgid" }, { SYS_setfsuid, "setfsuid" }, { SYS_setfsgid, "setfsgid" },
    { SYS_setgroups, "setgroups" }, { SYS_fstat, "fstat" }, { SYS_kill, "kill" }, { SYS_fchown, "fchown" },
    { SYS_fchmod, "fchmod" }, { SYS_getsockopt, "getsockopt" }, { SYS_ioctl, "ioctl" }, { SYS_socket, "socket" },
    { SYS_prctl, "prctl" }, { SYS_seccomp, "seccomp" }, { SYS_wait4, "wait4" }, { SYS_ptrace, "ptrace" },
    { SYS_rt_sigprocmask, "rt_sigprocmask" }, { SYS_rt_sigaction, "rt_sigaction" }, { SYS_rt_sigsuspend, "rt_sigsuspend" },
    { SYS_ppoll, "ppoll" }, { SYS_pselect6, "pselect6" }, { SYS_epoll_pwait, "epoll_pwait" }, { 441, "epoll_pwait2" },
    { SYS_accept, "accept" }, { SYS_chroot, "chroot" }, { SYS_getppid, "getppid" },
    { SYS_umount2, "umount2" }, { SYS_mount, "mount" }, { SYS_pivot_root, "pivot_root" }, { SYS_setns, "setns" }, { 436, "close_range" },
    { SYS_sendmsg, "sendmsg" }, { SYS_recvmsg, "recvmsg" }, { SYS_getsockname, "getsockname" },
    { SYS_getpeername, "getpeername" },
};
static const struct { short e; const char *name; } kErrName[] = {
    { EPERM, "EPERM" }, { ENOENT, "ENOENT" }, { ESRCH, "ESRCH" }, { EINTR, "EINTR" }, { EBADF, "EBADF" },
    { ECHILD, "ECHILD" }, { EAGAIN, "EAGAIN" }, { ENOMEM, "ENOMEM" }, { EACCES, "EACCES" }, { EFAULT, "EFAULT" },
    { EEXIST, "EEXIST" }, { EXDEV, "EXDEV" }, { ENOTDIR, "ENOTDIR" }, { EISDIR, "EISDIR" }, { EINVAL, "EINVAL" },
    { ENOTTY, "ENOTTY" }, { ENOSPC, "ENOSPC" }, { ERANGE, "ERANGE" }, { ENAMETOOLONG, "ENAMETOOLONG" },
    { ENOSYS, "ENOSYS" }, { ENOTEMPTY, "ENOTEMPTY" }, { ELOOP, "ELOOP" }, { ENODATA, "ENODATA" },
    { EOPNOTSUPP, "EOPNOTSUPP" }, { EPROTONOSUPPORT, "EPROTONOSUPPORT" }, { ECONNREFUSED, "ECONNREFUSED" },
    { ENOEXEC, "ENOEXEC" }, { E2BIG, "E2BIG" }, { EROFS, "EROFS" }, { ETXTBSY, "ETXTBSY" },
};
// 何番目の引数がパスか (無ければ -1)。kPath の表と execve
static int trace_path_arg(long nr) {
    if (nr == SYS_execve) return 0;
    if (nr == SYS_execveat || nr == SYS_linkat || nr == SYS_renameat || nr == SYS_renameat2) return 1;
    for (int i = 0; i < NPATH; i++) if (kPath[i].nr == nr) return kPath[i].path;
    return -1;
}
static size_t trace_hex(char *o, unsigned long v) {
    const char *d = "0123456789abcdef";
    char t[16]; int k = 0;
    do { t[k++] = d[v & 15]; v >>= 4; } while (v);
    size_t n = 0;
    o[n++] = '0'; o[n++] = 'x';
    while (k) o[n++] = t[--k];
    return n;
}
static void trace_line(long nr, const unsigned long long *a, long ret) {
    char b[1024];
    size_t o = put_dec(b, (unsigned long)sc(SYS_gettid, 0, 0, 0, 0, 0, 0));
    b[o++] = ' ';
    const char *nm = 0;
    for (unsigned i = 0; i < sizeof(kScName) / sizeof(kScName[0]); i++) if (kScName[i].nr == nr) { nm = kScName[i].name; break; }
    if (nm) o += put_str(b + o, nm); else { o += put_str(b + o, "syscall_"); o += put_dec(b + o, (unsigned long)nr); }
    b[o++] = '(';
    int pi = trace_path_arg(nr), na = pi >= 3 ? pi + 1 : 3;
    for (int i = 0; i < na; i++) {
        if (i) { b[o++] = ','; b[o++] = ' '; }
        if (i == pi && a[i]) {
            b[o++] = '"';
            const char *s = (const char *)a[i];
            for (size_t k = 0; s[k] && k < 600 && o < sizeof(b) - 80; k++) b[o++] = s[k];
            b[o++] = '"';
        } else if ((long long)a[i] == AT_FDCWD && (i == 0 || i == 2)) {
            o += put_str(b + o, "AT_FDCWD");
        } else {
            o += trace_hex(b + o, a[i]);
        }
    }
    o += put_str(b + o, ")");
    if (nr == SYS_mount) {  // 行き先と指定 (読み専用の付け直しなどを追えるように。1.1.27)
        o += put_str(b + o, " [tgt=\"");
        const char *s = (const char *)a[1];
        for (size_t k = 0; s && s[k] && k < 300 && o < sizeof(b) - 120; k++) b[o++] = s[k];
        o += put_str(b + o, "\" fl=");
        o += trace_hex(b + o, a[3]);
        b[o++] = ']';
    }
    o += put_str(b + o, " = ");
    if (ret < 0 && ret > -4096) {
        o += put_str(b + o, "-1 ");
        const char *en = 0;
        for (unsigned i = 0; i < sizeof(kErrName) / sizeof(kErrName[0]); i++) if (kErrName[i].e == -ret) { en = kErrName[i].name; break; }
        if (en) o += put_str(b + o, en); else { o += put_str(b + o, "errno="); o += put_dec(b + o, (unsigned long)-ret); }
    } else if (ret < 0) {
        o += trace_hex(b + o, (unsigned long)ret);
    } else {
        o += put_dec(b + o, (unsigned long)ret);
    }
    b[o++] = '\n';
    if (z2_raw_svc(SYS_write, g_trace_fd, (long)b, (long)o, 0, 0, 0) == -EBADF && g_trace_host[0]) {  // O_APPEND なので 1 行ずつ混ざらない
        long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)g_trace_host, O_WRONLY | O_APPEND | O_CLOEXEC, 0, 0, 0);
        if (fd >= 0) { z2_raw_svc(SYS_dup3, fd, g_trace_fd, 02000000 /* O_CLOEXEC */, 0, 0, 0); z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); }
        z2_raw_svc(SYS_write, g_trace_fd, (long)b, (long)o, 0, 0, 0);
    }
}
// 入口の印 "<pid>:<tid> > <番号>" (1.0.323)。処理の途中で落ちたとき、どの syscall の中だったかを残す (終わった行は上の trace_line)
static void trace_enter(long nr) {
    char b[64];
    size_t o = put_dec(b, (unsigned long)sc(SYS_getpid, 0, 0, 0, 0, 0, 0));
    b[o++] = ':';
    o += put_dec(b + o, (unsigned long)sc(SYS_gettid, 0, 0, 0, 0, 0, 0));
    b[o++] = ' '; b[o++] = '>'; b[o++] = ' ';
    o += put_dec(b + o, (unsigned long)nr);
    b[o++] = '\n';
    z2_raw_svc(SYS_write, g_trace_fd, (long)b, (long)o, 0, 0, 0);
}
// 記録のファイルのホストのパス (v はゲストのパス)。コンテナの中 (OverlayFS) なら上の層のパスにする
static long log_host(const char *v, char *h) {
    if (!g_z2p.root_len) return to_host(v, 1, h);
    char g[Z2P_MAX];
    long e = z2p_resolve_at2(AT_FDCWD, v, 1, h, g);
    return e < 0 ? e : ovl_log_path(g, h);
}
// 記録のファイルを開く。無ければ作る。落ちたプログラムの小さい代わりのスタックでも呼ぶので、大きい入れ物を使う
// dac_mk (親フォルダが書けない権限のとき) は別の関数のまま、断られたときだけ呼ぶ
static __attribute__((noinline)) long log_open_dac(const char *h, long fl) { return dac_mk(SYS_openat, AT_FDCWD, (long)h, fl, 0600, h); }
static long log_open(const char *h) {
    long fl = O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC;
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)h, fl, 0600, 0, 0);
    if (fd == -EACCES) fd = log_open_dac(h, fl);
    // 前に消したファイルなら、上の層にあるのは消した印 (whiteout)。印を外して普通のファイルに戻す
    if (fd >= 0) z2_raw_svc(SYS_fremovexattr, fd, (long)"user.overlay.whiteout", 0, 0, 0, 0);
    return fd;
}
// 起動のたびに環境変数を見て、記録の書き込み先を開く (rootfs とバインドが決まった後に呼ぶ)
static void trace_open(char **envp) {
    for (long i = 0; envp[i]; i++) {
        if (!startswith(envp[i], "Z2K_TRACE=")) continue;
        const char *v = envp[i] + 10;
        char h[Z2P_MAX];
        if (!v[0] || log_host(v, h) < 0) return;
        long fd = log_open(h);
        if (fd < 0) return;
        // プログラムの fd と重ならない高い番号へ移す (シェルは小さい番号を使い回す)
        long hi = sc(SYS_fcntl, fd, 1030 /* F_DUPFD_CLOEXEC */, 900, 0, 0, 0);
        if (hi >= 0) { sc(SYS_close, fd, 0, 0, 0, 0, 0); fd = hi; }
        g_trace_fd = (int)fd;
        memcpy(g_trace_host, h, strlen(h) + 1);
        return;
    }
}

// ---- 落ちたときの記録 (Z2K_CRASHLOG=<ファイル>・§crash・1.2.34) --------------------------------------
// z2root の Z2ROOT_CRASHLOG に当たる。z2k の中のプログラムが SIGSEGV・SIGBUS・SIGILL・SIGFPE で終わるとき、
// (と SIGABRT で) 終わるとき、落ちた番地・pc・lr・sp と、それぞれがどの領域 (/proc/self/maps の行) か、
// フレームポインタでたどれた呼び出し元を 1 件ずつ追記する。z2k の中では gdb が使えず (ptrace)、プログラム自身の処理役は「落ちた番地」しか出さないため。
// 環境変数にゲストのパスを書いて起こす (Z2K_TRACE と同じ)。ふだんは何も書かない:
// - プログラムが処理役を入れていない (既定のまま) シグナル: z2k の処理役 (crash_dfl) を代わりに入れ、記録してから
//   既定に戻して本物と同じ終わり方をさせる。問い合わせには既定 (SIG_DFL) と答える
// - プログラムが処理役を入れたシグナル: 包み (crash_wrap) で記録を組んでおき (書き出し待ち)、処理役を呼ぶ。
//   処理役が戻ってきたら「処理できた」ので書かない (仮想マシンなどはこのシグナルを日常的に使う)。戻らずに
//   abort した (SIGABRT が crash_dfl へ来た)・exit_group した・既定に戻して送り直した、のどれかなら書く。
//   siglongjmp で抜けた (そのシグナルを止めていないマスクに戻した) なら処理できたとみて捨てる
//   ⚠ 捕まる syscall を何でも「落ちる途中」とみると、siglongjmp のマスクの戻しで誤って書き、glibc の abort は
//   捕まる syscall を出さずに終わって書けなかった (1.2.34 の試し)
// 1MB を超えたら空にしてから書く
static char g_crash_host[Z2P_MAX];
static void (*g_crash_plain[65])(int);  // SA_SIGINFO なしで登録された処理役 (SA_SIGINFO 付きは z2ns.h の g_sigh)
static unsigned char g_crash_nosi[65];  // その処理役は SA_SIGINFO なしだった (問い合わせに付けたフラグを返さない)
static char g_crash_buf[8192];
static size_t g_crash_len;              // 0 以外: 書き出し待ち (g_crash_tid のスレッドの処理役が戻らなかったら書く)
static long g_crash_tid;
static int g_crash_signo;              // 書き出し待ちのシグナル
static volatile int g_crash_busy;
static char g_crash_maps[4096];

static int crash_sig(int s) { return s == SIGSEGV || s == SIGBUS || s == SIGILL || s == SIGFPE || s == SIGABRT; }

static size_t crash_put(const char *s) {
    size_t n = strlen(s);
    if (g_crash_len + n >= sizeof(g_crash_buf)) n = sizeof(g_crash_buf) - 1 - g_crash_len;
    memcpy(g_crash_buf + g_crash_len, s, n); g_crash_len += n;
    return n;
}
static void crash_hex(unsigned long v) { char t[24]; t[trace_hex(t, v)] = 0; crash_put(t); }
static void crash_dec(unsigned long v) { char t[24]; t[put_dec(t, v)] = 0; crash_put(t); }
static unsigned long crash_parse_hex(const char *s, const char **end) {
    unsigned long v = 0;
    for (;; s++) {
        int d = *s >= '0' && *s <= '9' ? *s - '0' : *s >= 'a' && *s <= 'f' ? *s - 'a' + 10 : -1;
        if (d < 0) break;
        v = v * 16 + (unsigned long)d;
    }
    if (end) *end = s;
    return v;
}
// /proc/self/maps から番地を含む行を探す。見つかれば 1 で、行 (300 文字まで) を line に、範囲を lo・hi に
static int crash_find_map(unsigned long a, char *line, size_t cap, unsigned long *lo, unsigned long *hi) {
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)"/proc/self/maps", O_RDONLY | O_CLOEXEC, 0, 0, 0);
    if (fd < 0) return 0;
    size_t have = 0; int found = 0;
    for (;;) {
        long n = z2_raw_svc(SYS_read, fd, (long)(g_crash_maps + have), (long)(sizeof(g_crash_maps) - 1 - have), 0, 0, 0);
        if (n <= 0) break;
        have += (size_t)n; g_crash_maps[have] = 0;
        char *p = g_crash_maps;
        for (;;) {
            char *nl = p;
            while (*nl && *nl != '\n') nl++;
            if (!*nl) break;
            *nl = 0;
            const char *e;
            unsigned long l = crash_parse_hex(p, &e), h = *e == '-' ? crash_parse_hex(e + 1, 0) : 0;
            if (a >= l && a < h) {
                size_t k = strlen(p); if (k > cap - 1) k = cap - 1;
                memcpy(line, p, k); line[k] = 0;
                if (lo) *lo = l;
                if (hi) *hi = h;
                found = 1; break;
            }
            p = nl + 1;
        }
        if (found) break;
        have = strlen(p);
        if (have >= sizeof(g_crash_maps) - 1) have = 0;  // 1 行が長すぎる: 捨てる
        memmove(g_crash_maps, p, have);
    }
    z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    return found;
}
static void crash_map_line(const char *label, unsigned long a) {
    char line[320];
    crash_put("[z2k-crash] "); crash_put(label); crash_put("="); crash_hex(a); crash_put(" map=");
    crash_put(crash_find_map(a, line, sizeof(line), 0, 0) ? line : "<not found>");
    crash_put("\n");
}
static void crash_flush(void);
// 記録を組み立てて書き出し待ちにする。ほかのスレッドの待ちがあれば何もしない。同じスレッドの待ちは、同じシグナル
// なら (そこから抜けて動き続けていたので) 置き換え、違うシグナルなら (SIGSEGV の処理役が abort したなど、
// 落ちる途中の続き) 先に書く
static void crash_note(int sig, siginfo_t *si, void *ucv) {
    if (!g_crash_host[0]) return;
    long self = z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0);
    if (g_crash_len && g_crash_tid != self) return;
    if (g_crash_len && g_crash_signo != sig) crash_flush();
    if (__atomic_exchange_n(&g_crash_busy, 1, __ATOMIC_ACQUIRE)) return;
    unsigned long pc, sp, lr = 0, fp = 0, x[4] = { 0, 0, 0, 0 };
#if defined(__x86_64__)
    // gregs の並び: RBP 10・RDI 8・RSI 9・RDX 12・RAX 13・RSP 15・RIP 16 (下の XG_* と同じ)
    const greg_t *g = ((ucontext_t *)ucv)->uc_mcontext.gregs;
    pc = (unsigned long)g[16]; sp = (unsigned long)g[15]; fp = (unsigned long)g[10];
    x[0] = (unsigned long)g[8]; x[1] = (unsigned long)g[9]; x[2] = (unsigned long)g[12]; x[3] = (unsigned long)g[13];
#else
    const unsigned long long *rg = ((ucontext_t *)ucv)->uc_mcontext.regs;
    pc = (unsigned long)((ucontext_t *)ucv)->uc_mcontext.pc; sp = (unsigned long)((ucontext_t *)ucv)->uc_mcontext.sp;
    lr = (unsigned long)rg[30]; fp = (unsigned long)rg[29];
    for (int i = 0; i < 4; i++) x[i] = (unsigned long)rg[i];
#endif
    struct { long s, ns; } ts = { 0, 0 };
    z2_raw_svc(SYS_clock_gettime, 0 /* CLOCK_REALTIME */, (long)&ts, 0, 0, 0, 0);
    g_crash_len = 0;
    crash_put("[z2k-crash] time="); crash_dec((unsigned long)ts.s);
    crash_put(" pid="); crash_dec((unsigned long)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0));
    crash_put(" tid="); crash_dec((unsigned long)z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0));
    crash_put(" sig="); crash_dec((unsigned long)sig);
    crash_put(" code="); { int c = si ? si->si_code : 0; if (c < 0) { crash_put("-"); c = -c; } crash_dec((unsigned long)c); }
    int fault = si && si->si_code > 0;  // 命令の間違いから (送られたシグナルでは si_addr は番地ではない)
    if (fault) { crash_put(" addr="); crash_hex((unsigned long)si->si_addr); }
    crash_put(" prog="); crash_put(g_prog[0] ? g_prog : "?");
    crash_put("\n[z2k-crash] pc="); crash_hex(pc); crash_put(" lr="); crash_hex(lr); crash_put(" sp="); crash_hex(sp);
    crash_put(" x0="); crash_hex(x[0]); crash_put(" x1="); crash_hex(x[1]); crash_put(" x2="); crash_hex(x[2]); crash_put(" x3="); crash_hex(x[3]);
    crash_put("\n");
    crash_map_line("pc", pc);
    if (lr) crash_map_line("lr", lr);
    if (fault) crash_map_line("addr", (unsigned long)si->si_addr);
    // フレームポインタで呼び出し元を 12 段までたどる。sp と同じ領域 (スタック) の中を指しているときだけ読む
    char line[320]; unsigned long lo = 0, hi = 0;
    if (crash_find_map(sp, line, sizeof(line), &lo, &hi)) {
        for (int i = 0; i < 12 && fp >= lo && fp + 16 <= hi && (fp & 7) == 0; i++) {
            unsigned long next = ((unsigned long *)fp)[0], ret = ((unsigned long *)fp)[1];
            if (!ret) break;
            char lb[16] = "f"; lb[1 + put_dec(lb + 1, (unsigned long)i)] = 0;
            crash_map_line(lb, ret);
            if (next <= fp) break;
            fp = next;
        }
    }
    g_crash_tid = self; g_crash_signo = sig;
    __atomic_store_n(&g_crash_busy, 0, __ATOMIC_RELEASE);
}
static void crash_flush(void) {
    if (!g_crash_len) return;
    long fd = log_open(g_crash_host);
    if (fd >= 0) {
        if (z2_raw_svc(SYS_lseek, fd, 0, 2 /* SEEK_END */, 0, 0, 0) > 1024 * 1024) z2_raw_svc(SYS_ftruncate, fd, 0, 0, 0, 0, 0);
        z2_raw_svc(SYS_write, fd, (long)g_crash_buf, (long)g_crash_len, 0, 0, 0);
        z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    }
    g_crash_len = 0;
}
// 捕まった syscall の入口で (待ちがあるときだけ): 待ちのスレッドが exit_group したら書き、そのシグナルを止めて
// いないマスクへ戻したら (siglongjmp で処理役から抜けた) 捨てる
static void crash_check(long nr, const unsigned long long *r, const ucontext_t *uc) {
    if (!g_crash_len || (nr != SYS_exit_group && nr != SYS_rt_sigprocmask)) return;
    if (z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0) != g_crash_tid) return;
    if (nr == SYS_exit_group) { crash_flush(); return; }
    if (!r[1] || r[3] != 8) return;
    uint64_t cur, set;
    memcpy(&cur, &uc->uc_sigmask, 8); memcpy(&set, (const void *)r[1], 8);
    uint64_t next = (int)r[0] == SIG_SETMASK ? set : (int)r[0] == SIG_UNBLOCK ? cur & ~set : cur | set;
    if (g_crash_signo > 0 && !(next & (1ull << (g_crash_signo - 1)))) g_crash_len = 0;
}
static void crash_wrap(int sig, siginfo_t *si, void *ucv) {
    if (sig <= 0 || sig >= 65) return;
    crash_note(sig, si, ucv);
    long tid = g_crash_len && g_crash_signo == sig ? g_crash_tid : 0;
    if (g_crash_nosi[sig]) { void (*h)(int) = g_crash_plain[sig]; if (h) h(sig); }
    else pid_sigwrap(sig, si, ucv);  // 名前空間の中なら si_pid を直してから g_sigh[sig] を呼ぶ (z2ns.h)
    if (tid && g_crash_len && z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0) == tid) g_crash_len = 0;  // 戻った = 処理できた
}
static void crash_dfl(int sig, siginfo_t *si, void *ucv) {
    crash_note(sig, si, ucv);
    crash_flush();
    // 既定に戻して本物と同じ終わり方に。間違いの命令からなら、戻るともう一度起きて既定で終わる。送られたものは送り直す
    struct { void *h; unsigned long flags; void *restorer; uint64_t mask; } dfl = { 0, 0, 0, 0 };
    z2_raw_svc(SYS_rt_sigaction, sig, (long)&dfl, 0, 8, 0, 0);
    if (!si || si->si_code <= 0)
        z2_raw_svc(SYS_tgkill, z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0), z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0), sig, 0, 0, 0);
}
static void crash_install_dfl(int sig) {
    struct { void *h; unsigned long flags; void *restorer; uint64_t mask; } ka;
    ka.h = (void *)crash_dfl;
    ka.flags = SA_SIGINFO | SA_ONSTACK | 0x04000000 /* SA_RESTORER */;
    ka.restorer = (void *)z2k_restorer;
    ka.mask = 0;
    z2_raw_svc(SYS_rt_sigaction, sig, (long)&ka, 0, 8, 0, 0);
}
// 起動のたびに (exec で処理役は既定に戻る)。trace_open と同じく rootfs とバインドが決まった後に呼ぶ
static void crash_open(char **envp) {
    for (long i = 0; envp[i]; i++) {
        if (!startswith(envp[i], "Z2K_CRASHLOG=")) continue;
        const char *v = envp[i] + 13;
        if (!v[0] || log_host(v, g_crash_host) < 0) { g_crash_host[0] = 0; return; }
        static const int sigs[] = { SIGSEGV, SIGBUS, SIGILL, SIGFPE, SIGABRT };
        for (unsigned k = 0; k < sizeof(sigs) / sizeof(sigs[0]); k++) {
            unsigned long long cur[4];
            if (z2_raw_svc(SYS_rt_sigaction, sigs[k], 0, (long)cur, 8, 0, 0) == 0 && cur[0] == 0 /* SIG_DFL */) crash_install_dfl(sigs[k]);
        }
        return;
    }
}
// プログラムの rt_sigaction (落ちるシグナルだけ)。処理役は包みへ、既定は crash_dfl へ付け替え、問い合わせには
// プログラムが入れたつもりの内容を返す。1: 済んだ (r[0] に戻り値)
static int crash_sigaction(long nr, unsigned long long *r, ucontext_t *uc) {
    int sg = (int)r[0];
    if (!g_crash_host[0] || !crash_sig(sg) || r[3] != 8) return 0;
    unsigned long long act[4], *ua = (unsigned long long *)r[1], *uo = (unsigned long long *)r[2], keep = r[1];
    void (*prev_si)(int, void *, void *) = g_sigh[sg];
    void (*prev_plain)(int) = g_crash_plain[sg];
    unsigned char prev_nosi = g_crash_nosi[sg];
    if (ua) {
        memcpy(act, ua, sizeof(act));
        if (act[0] == 0 /* SIG_DFL */) {
            act[0] = (unsigned long long)(uintptr_t)crash_dfl;
            act[1] = SA_SIGINFO | SA_ONSTACK | 0x04000000 /* SA_RESTORER */;
            act[2] = (unsigned long long)(uintptr_t)z2k_restorer;
        } else if (act[0] != 1 /* SIG_IGN */ && act[0] != (unsigned long long)(uintptr_t)crash_wrap &&
                   act[0] != (unsigned long long)(uintptr_t)crash_dfl) {
            if (act[1] & SA_SIGINFO) { g_sigh[sg] = (void (*)(int, void *, void *))(uintptr_t)act[0]; g_crash_nosi[sg] = 0; }
            else { g_crash_plain[sg] = (void (*)(int))(uintptr_t)act[0]; g_crash_nosi[sg] = 1; act[1] |= SA_SIGINFO; }
            act[0] = (unsigned long long)(uintptr_t)crash_wrap;
        }
        r[1] = (unsigned long long)(uintptr_t)act;
    }
    long ret;
    if (!z2trap_guard_r(nr, r, uc, &ret)) ret = z2trap_fwd6(nr, r);
    r[1] = keep;
    if (ret == 0 && uo) {
        if (uo[0] == (unsigned long long)(uintptr_t)crash_dfl) { uo[0] = 0; uo[1] = 0; uo[2] = 0; }
        else if (uo[0] == (unsigned long long)(uintptr_t)crash_wrap) {
            if (prev_nosi) { uo[0] = (unsigned long long)(uintptr_t)prev_plain; uo[1] &= ~(unsigned long long)SA_SIGINFO; }
            else uo[0] = (unsigned long long)(uintptr_t)prev_si;
        }
    }
    r[0] = (unsigned long long)ret;
    return 1;
}

#if defined(__x86_64__)
// ---- x86_64: レジスタの詰め替えと古い形の syscall の読み替え (z2arch.h の「共通の形」) ----------------
// ucontext の gregs の並び (REG_R8 = 0 … REG_RIP = 16)
enum { XG_R8 = 0, XG_R9 = 1, XG_R10 = 2, XG_RDI = 8, XG_RSI = 9, XG_RDX = 12, XG_RAX = 13, XG_RSP = 15, XG_RIP = 16 };
struct x86_vregs {
    unsigned long long r[34];  // aarch64 の並び: r[0]〜r[5] 引数・r[0] 戻り値・r[31] sp・r[32] pc
    long nr;                   // 読み替えた後の番号
    int legacy;                // 古い形を読み替えた (引数のレジスタは書き戻さない)
    int done;                  // 読み替えの時点で答えが決まった (dup2 の同じ番号)
    struct { long s, ns; } ts[2];  // utime・utimes・futimesat・poll・select の時刻を timespec にした写し
    long post;                 // 呼んだ後に結果を古い形へ直すもの (SYS_select・SYS_getdents)
    unsigned long long parg;   // そのときに書き戻す先
};
// timeval[2] (秒・マイクロ秒) を timespec[2] へ。NULL はそのまま (今の時刻)
static unsigned long long x86_tv_to_ts(struct x86_vregs *v, unsigned long long tv) {
    if (!tv) return 0;
    const long *t = (const long *)tv;
    for (int i = 0; i < 2; i++) { v->ts[i].s = t[2 * i]; v->ts[i].ns = t[2 * i + 1] * 1000; }
    return (unsigned long long)(uintptr_t)v->ts;
}
// x86_64 にだけある古い形を、z2k が受け持つ *at の形 (aarch64 と同じ) に読み替える。
// 読み替えた引数で本物を呼んでも同じ意味になる (rename → renameat (AT_FDCWD, …) など)
static void x86_legacy_to_at(struct x86_vregs *v) {
    unsigned long long *r = v->r, a0 = r[0], a1 = r[1], a2 = r[2], a3 = r[3];
    const unsigned long long cwd = (unsigned long long)(long)AT_FDCWD;
    long nr = v->nr;
    v->legacy = 1;
    if (nr == SYS_open) { v->nr = SYS_openat; r[0] = cwd; r[1] = a0; r[2] = a1; r[3] = a2; }
    else if (nr == SYS_creat) { v->nr = SYS_openat; r[0] = cwd; r[1] = a0; r[2] = O_CREAT | O_WRONLY | O_TRUNC; r[3] = a1; }
    else if (nr == SYS_stat || nr == SYS_lstat) {
        v->nr = SYS_newfstatat; r[0] = cwd; r[1] = a0; r[2] = a1; r[3] = nr == SYS_lstat ? AT_SYMLINK_NOFOLLOW : 0;
    }
    else if (nr == SYS_access) { v->nr = SYS_faccessat; r[0] = cwd; r[1] = a0; r[2] = a1; r[3] = 0; }
    else if (nr == SYS_readlink) { v->nr = SYS_readlinkat; r[0] = cwd; r[1] = a0; r[2] = a1; r[3] = a2; }
    else if (nr == SYS_mkdir) { v->nr = SYS_mkdirat; r[0] = cwd; r[1] = a0; r[2] = a1; }
    else if (nr == SYS_mknod) { v->nr = SYS_mknodat; r[0] = cwd; r[1] = a0; r[2] = a1; r[3] = a2; }
    else if (nr == SYS_rmdir || nr == SYS_unlink) {
        v->nr = SYS_unlinkat; r[0] = cwd; r[1] = a0; r[2] = nr == SYS_rmdir ? AT_REMOVEDIR : 0;
    }
    else if (nr == SYS_rename) { v->nr = SYS_renameat; r[0] = cwd; r[1] = a0; r[2] = cwd; r[3] = a1; }
    else if (nr == SYS_link) { v->nr = SYS_linkat; r[0] = cwd; r[1] = a0; r[2] = cwd; r[3] = a1; r[4] = 0; }
    else if (nr == SYS_symlink) { v->nr = SYS_symlinkat; r[0] = a0; r[1] = cwd; r[2] = a1; }
    else if (nr == SYS_chmod) { v->nr = SYS_fchmodat; r[0] = cwd; r[1] = a0; r[2] = a1; }
    else if (nr == SYS_chown || nr == SYS_lchown) {
        v->nr = SYS_fchownat; r[0] = cwd; r[1] = a0; r[2] = a1; r[3] = a2; r[4] = nr == SYS_lchown ? AT_SYMLINK_NOFOLLOW : 0;
    }
    else if (nr == SYS_utime) {  // (path, struct utimbuf { actime, modtime } *)
        unsigned long long ts = 0;
        if (a1) {
            const long *u = (const long *)a1;
            v->ts[0].s = u[0]; v->ts[0].ns = 0; v->ts[1].s = u[1]; v->ts[1].ns = 0;
            ts = (unsigned long long)(uintptr_t)v->ts;
        }
        v->nr = SYS_utimensat; r[0] = cwd; r[1] = a0; r[2] = ts; r[3] = 0;
    }
    else if (nr == SYS_utimes) { v->nr = SYS_utimensat; r[0] = cwd; r[1] = a0; r[2] = x86_tv_to_ts(v, a1); r[3] = 0; }
    else if (nr == SYS_futimesat) { v->nr = SYS_utimensat; r[0] = a0; r[1] = a1; r[2] = x86_tv_to_ts(v, a2); r[3] = 0; }
    else if (nr == SYS_dup2) {
        // dup3 は同じ番号を EINVAL で断るが、dup2 は「開いていればその番号」を返す
        if (a0 == a1) {
            long fl = z2_raw_svc(SYS_fcntl, (long)(int)a0, 1 /* F_GETFD */, 0, 0, 0, 0);
            r[0] = (unsigned long long)(fl < 0 ? fl : (long)(int)a0);
            v->done = 1;
            return;
        }
        v->nr = SYS_dup3; r[2] = 0;
    }
    else if (nr == SYS_getpgrp) { v->nr = SYS_getpgid; r[0] = 0; }
    // musl は x86_64 では fork・vfork を専用の番号で呼ぶ (aarch64 には無く、clone を使う)。pid の名前空間の中では
    // 捕まえて clone の形 (aarch64 の順) にし、ns_handle の pid_clone に通す (vfork の形も fork にして受ける)
    else if (nr == SYS_fork || nr == SYS_vfork) {
        v->nr = SYS_clone;
        r[0] = 17 /* SIGCHLD */ | (nr == SYS_vfork ? 0x100 /* CLONE_VM */ | 0x4000 /* CLONE_VFORK */ : 0);
        r[1] = r[2] = r[3] = r[4] = 0;
    }
    else v->legacy = 0;
    (void)a3;
}
// Android のアプリ用フィルタが止める古い形 (1.2.206)。bionic は新しい形しか使わないので、Android は poll・select・pipe などを
// 許さない。musl・glibc はそのまま呼ぶ (busybox の ash は poll が使えないと行の入力を待てない) ので、同じ意味の新しい形で呼ぶ。
// z2k は自分では捕まえない (Android 以外では本物がそのまま動く) ので、止められたとき (目印 0) だけここを通す
static void x86_android_legacy(struct x86_vregs *v) {
    unsigned long long *r = v->r, a0 = r[0], a3 = r[3], a4 = r[4];
    long nr = v->nr;
    if (v->legacy) {  // 上で *at などに読み替えた
        // vfork のままでは子が処理役のスタックを親と共有して壊すので、メモリは分ける (親が待つのは同じ)
        if (nr == SYS_clone) r[0] &= ~0x100ull /* CLONE_VM */;
        return;
    }
    v->legacy = 1;
    if (nr == SYS_poll) {
        long ms = (long)(int)r[2];
        v->ts[0].s = ms / 1000; v->ts[0].ns = ms % 1000 * 1000000;
        v->nr = SYS_ppoll; r[2] = ms < 0 ? 0 : (unsigned long long)(uintptr_t)&v->ts[0]; r[3] = 0; r[4] = 8;
    }
    else if (nr == SYS_select) {
        if (a4) {  // timeval → timespec。残り時間は呼んだ後に書き戻す
            const long *t = (const long *)a4;
            v->ts[0].s = t[0] + t[1] / 1000000; v->ts[0].ns = t[1] % 1000000 * 1000;
            v->post = nr; v->parg = a4;
        }
        v->nr = SYS_pselect6; r[4] = a4 ? (unsigned long long)(uintptr_t)&v->ts[0] : 0; r[5] = 0;
    }
    else if (nr == SYS_epoll_wait) { v->nr = SYS_epoll_pwait; r[3] = a3; r[4] = 0; r[5] = 8; }
    else if (nr == SYS_epoll_create) { v->nr = SYS_epoll_create1; r[0] = (int)a0 > 0 ? 0 : ~0ull /* EINVAL になる値 */; }
    else if (nr == SYS_pipe) { v->nr = SYS_pipe2; r[1] = 0; }
    else if (nr == SYS_inotify_init) { v->nr = SYS_inotify_init1; r[0] = 0; }
    else if (nr == SYS_eventfd) { v->nr = SYS_eventfd2; r[1] = 0; }
    else if (nr == SYS_signalfd) { v->nr = SYS_signalfd4; r[3] = 0; }
    else if (nr == SYS_pause) { v->nr = SYS_ppoll; r[0] = r[1] = r[2] = r[3] = 0; r[4] = 8; }
    else if (nr == SYS_getdents) { v->nr = SYS_getdents64; v->post = nr; v->parg = r[1]; }
    else if (nr == SYS_time) {
        long ts[2] = { 0, 0 }, e = z2_raw_svc(SYS_clock_gettime, 5 /* CLOCK_REALTIME_COARSE */, (long)ts, 0, 0, 0, 0);
        if (e == 0 && a0) *(long *)a0 = ts[0];
        r[0] = (unsigned long long)(e < 0 ? e : ts[0]);
        v->done = 1;
    }
    else if (nr == SYS_alarm) {
        long it[4] = { 0, 0, (long)(unsigned int)a0, 0 }, old[4] = { 0, 0, 0, 0 };
        long e = z2_raw_svc(SYS_setitimer, 0 /* ITIMER_REAL */, (long)it, (long)old, 0, 0, 0);
        // カーネルの alarm と同じ丸め (残りがあれば 0 にしない)
        r[0] = (unsigned long long)(e < 0 ? e : old[2] + ((!old[2] && old[3]) || old[3] >= 500000));
        v->done = 1;
    }
    else v->legacy = 0;
}
// 呼んだ後に、結果を古い形へ直す
static void x86_legacy_post(struct x86_vregs *v) {
    if (v->post == SYS_select) {
        long *t = (long *)v->parg;
        t[0] = v->ts[0].s; t[1] = v->ts[0].ns / 1000;
    } else if (v->post == SYS_getdents) {
        // linux_dirent64 (ino 8・off 8・reclen 2・type 1・名前) → linux_dirent (ino 8・off 8・reclen 2・名前…・最後の 1 バイトが type)。
        // どちらも 1 件の長さは同じ (名前の長さ + 20 を 8 の倍数に切り上げ) なので、その場で詰める
        long n = (long)v->r[0];
        for (long o = 0; o < n;) {
            unsigned char *p = (unsigned char *)v->parg + o, type = p[18];
            unsigned short len; memcpy(&len, p + 16, 2);
            if (len < 20 || o + len > n) break;
            for (int i = 18; i < len - 1; i++) p[i] = p[i + 1];
            p[len - 1] = type;
            o += len;
        }
    }
}
// 捕まえる古い形 (install_filter の x86_64 の分)。読み替え先を捕まえるときだけ入れる
static const int g_x86_path_legacy[] = {
    SYS_open, SYS_creat, SYS_stat, SYS_lstat, SYS_access, SYS_mkdir, SYS_mknod, SYS_rmdir, SYS_unlink,
    SYS_rename, SYS_link, SYS_symlink, SYS_chmod, SYS_chown, SYS_lchown, SYS_utime, SYS_utimes, SYS_futimesat,
};
static void x86_regs_load(void *ucv, const siginfo_t *si, struct x86_vregs *v) {
    const greg_t *g = ((ucontext_t *)ucv)->uc_mcontext.gregs;
    memset(v, 0, sizeof(*v));
    v->r[0] = (unsigned long long)g[XG_RDI]; v->r[1] = (unsigned long long)g[XG_RSI]; v->r[2] = (unsigned long long)g[XG_RDX];
    v->r[3] = (unsigned long long)g[XG_R10]; v->r[4] = (unsigned long long)g[XG_R8]; v->r[5] = (unsigned long long)g[XG_R9];
    v->r[31] = (unsigned long long)g[XG_RSP]; v->r[32] = (unsigned long long)g[XG_RIP];
    v->nr = si->si_syscall;
    if (v->nr == SYS_clone) {  // x86_64 の clone は (flags, stack, ptid, ctid, tls)。aarch64 の順 (…, tls, ctid) へ
        unsigned long long t = v->r[3]; v->r[3] = v->r[4]; v->r[4] = t;
    }
    x86_legacy_to_at(v);
}
// 戻り値 (rax) と sp だけ書き戻す。引数のレジスタは本物の syscall と同じく変えない (rcx・r11 以外は保たれる)
static void x86_regs_store(void *ucv, const struct x86_vregs *v) {
    greg_t *g = ((ucontext_t *)ucv)->uc_mcontext.gregs;
    g[XG_RAX] = (greg_t)v->r[0];
    g[XG_RSP] = (greg_t)v->r[31];
}
#endif

// fork の前後に C ライブラリが必ず呼ぶ 3 つ (rt_sigprocmask・set_robust_list・exit_group) の近道 (1.2.208)。1: 済んだ
// どれもスタックをほとんど使わないので、専用スタックに乗り換えず、届いた場所のまま答える。1.2.207 までは fork した子の
// 最初の SIGSYS で専用スタックを mmap し、写しになった表やスタックのページを触って作り直させるので、すぐ終わる子でも
// 本物の fork の倍ほどかかっていた。⚠ 記録中 (§crash・trace・debug) と、終わるときに片付けがある (pid・net の
// 名前空間・FUSE の fd) ときは、今までの道を通す
static int on_sigsys_quick(const siginfo_t *si, ucontext_t *uc) {
    if (si->si_code != 1 /* SYS_SECCOMP */ || g_crash_len || g_trace_fd >= 0 || g_debug) return 0;
    const long nr = si->si_syscall;
#if defined(__x86_64__)
    greg_t *g = uc->uc_mcontext.gregs;
    unsigned long long r[6] = { (unsigned long long)g[REG_RDI], (unsigned long long)g[REG_RSI], (unsigned long long)g[REG_RDX],
                                (unsigned long long)g[REG_R10], 0, 0 };
#else
    unsigned long long *r = uc->uc_mcontext.regs;
#endif
    long ret;
    if (nr == SYS_rt_sigprocmask && si->si_errno == (int)Z2K_TAG) {
        if (!z2trap_guard_r(nr, r, uc, &ret)) return 0;
    } else if (nr == SYS_set_robust_list && si->si_errno == 0) {  // Android のアプリ用フィルタが止めたもの (§robust)
        ret = rob_set((unsigned long)r[0], (unsigned long)r[1]);
    } else if (nr == SYS_exit_group && si->si_errno == (int)Z2K_TAG && !g_pid.t && !g_net && !g_fz_nfds) {
        rob_exit_all();
        z2_raw_svc(SYS_exit_group, (long)r[0], 0, 0, 0, 0, 0);
        return 0;  // 戻らない
    } else return 0;
#if defined(__x86_64__)
    g[REG_RAX] = (greg_t)ret;
#else
    r[0] = (unsigned long long)ret;
#endif
    return 1;
}
static void on_sigsys_body(int sig, siginfo_t *si, void *ucv) {
#if defined(__x86_64__)
    // z2k の目印 (と Android のアプリ用フィルタの 0) のときだけ詰め替える。よその目印はプログラムの処理役へ
    // 文脈ごと渡すので、レジスタに触らない (on_sigsys_inner の §nest)
    struct x86_vregs v;
    int conv = si->si_code == 1 /* SYS_SECCOMP */ && (si->si_errno == (int)Z2K_TAG || si->si_errno == 0);
    if (conv) {
        x86_regs_load(ucv, si, &v);
        if (si->si_errno == 0) {
            x86_android_legacy(&v);
            // 読み替えたものは、z2k が捕まえたときと同じ道へ (パスの読み替え・FUSE・pid の名前空間も効く)
            if (v.legacy && !v.done) si->si_errno = (int)Z2K_TAG;
        }
        if (v.done) { x86_regs_store(ucv, &v); return; }
    } else memset(&v, 0, sizeof(v));
    unsigned long long *r = v.r;
    long nr = conv ? v.nr : si->si_syscall;
#else
    unsigned long long *r = ((ucontext_t *)ucv)->uc_mcontext.regs;
    long nr = si->si_syscall;
#endif
    if (g_crash_len && si->si_code == 1 /* SYS_SECCOMP */) crash_check(nr, r, (const ucontext_t *)ucv);  // 落ちる途中の記録 (§crash)
    if (g_trace_fd >= 0 && si->si_code == 1 /* SYS_SECCOMP */) {
        unsigned long long a[6];
        memcpy(a, r, sizeof(a));
        // 成功した execve は戻ってこないので、呼ぶ前に成功として書く (失敗して戻ったらもう 1 行書く)
        if (nr == SYS_execve || nr == SYS_execveat) trace_line(nr, a, 0);
        trace_enter(nr);
        on_sigsys_inner(sig, si, ucv, r, nr);
        if ((nr != SYS_execve && nr != SYS_execveat) || (long)r[0] != 0) trace_line(nr, a, (long)r[0]);
    } else if (g_debug) {
        put("z2k: nr="); put_num(nr);
        if (nr == SYS_openat || nr == SYS_newfstatat || nr == SYS_readlinkat ||
            nr == SYS_faccessat || nr == SYS_statx) { put(" "); put((const char *)r[1]); }
        if (nr == SYS_execve) { put(" "); put((const char *)r[0]); }
        on_sigsys_inner(sig, si, ucv, r, nr);
        put(" -> "); put_num((long)r[0]); put("\n");
    } else {
        on_sigsys_inner(sig, si, ucv, r, nr);
    }
#if defined(__x86_64__)
    if (conv) {
        // メモリを分けた vfork の子 (pid の名前空間の中では親が待たない普通の fork になるので除く)
        if (si->si_syscall == SYS_vfork && v.r[0] == 0 && !g_pid.t && !g_pidc.t)
            g_vfork_pid = (int)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
        if (v.post) x86_legacy_post(&v);
        x86_regs_store(ucv, &v);
    }
#endif
}
// chroot の代わり (on_sigsys_inner の SYS_chroot)。成功 0
// ⚠ noinline: パスを 4 つ (16KB) 持つので、on_sigsys_inner に入れるとどの syscall の処理でもその分スタックが深くなる。
//   1.2.124〜1.2.125 はここで処理役のスタック (HSTACK_SIZE) が溢れ、下の領域 (Go のヒープなど) を書き換えて、
//   podman などが SIGSEGV・SIGBUS・「taggedPointerPack」で落ちていた (1.2.126)
static __attribute__((noinline)) long chroot_trap(const char *path) {
    if (!g_fakeroot || !g_z2p.root_len) return -EPERM;
    int thr = fs_thread_private();  // unshare(CLONE_FS) したスレッド: そのスレッドの写しを付け替える (z2path.h の g_z2pov)
    if (!thr && vm_shared_with_parent()) thr = fs_child_private();  // vfork の子 (上の vm_shared_with_parent)
    char host[Z2P_MAX], guest[Z2P_MAX];
    long e = path ? z2p_resolve_at2(AT_FDCWD, path, 1, host, guest) : -EFAULT;
    if (e == 0) {
        // 中をカーネルに任せる場所 (/proc など) では "." がそのまま残る ("/proc/asound/.")。末尾の "/." は中に入る
        // 権限を問うので、Android がアプリを入らせないフォルダで断られる (1.2.124)。行き先そのものにする
        for (char *pp = host; pp; pp = pp == host ? guest : 0) {
            size_t l = strlen(pp);
            while (l >= 2 && pp[l - 1] == '.' && pp[l - 2] == '/') { l -= 2; pp[l] = 0; }
            if (!l) { pp[0] = '/'; pp[1] = 0; }
        }
    }
    if (e == 0) {
        // 行き先がフォルダかだけを確かめる。本物の chroot は中へ入れればよく、中身を読める必要は無いので O_PATH
        // (1.2.122)。O_RDONLY だと Android がアプリに中身を読ませない /dev/pts で EACCES になり、runc 1.6.1 が
        // devpts をつないだ後に「上に載った mount を開き直す」代わりの手順 (unshare(CLONE_FS) → fchdir →
        // chroot(".") → open("/..")) が「chroot: permission denied」で止まって、どのコンテナも起きなかった
        long dfd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)host, 010000000 /* O_PATH */ | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
        if (dfd < 0) e = dfd; else z2_raw_svc(SYS_close, dfd, 0, 0, 0, 0, 0);
    }
    if (e == 0) {
        z2p_canon(host, sizeof(host));
        if (thr) z2p_chroot2(guest, host, 0);  // スレッド別の写し: バインドも新しい / に合わせる (/proc なども本物と同じく外す)
        else {
            // 相対パスは、本物の作業フォルダと、カーネルがそこからたどった先も渡す (作業フォルダが今の / の外なら、
            // そこから戻る chroot)
            char kh[Z2P_MAX], cwh[Z2P_MAX], lnk[32];
            const char *khp = 0, *cwp = 0;
            // 作業フォルダの名前を覚えている (入れないフォルダへの fchdir・同じホストのバインドが複数) ときは、そのゲストの
            // 名前が正しいので g のとおり
            if (path[0] != '/' && z2_raw_svc(SYS_getcwd, (long)cwh, sizeof(cwh), 0, 0, 0, 0) > 0 && cwh[0] == '/' &&
                !(z2p_vcwd[0] && streq(cwh, z2p_vcwd_host)) && !(z2p_cwdn[0] && streq(cwh, z2p_cwdn_host))) {
                cwp = cwh;
                long kfd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)path, 010000000 /* O_PATH */ | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
                if (kfd >= 0) {
                    memcpy(lnk, "/proc/self/fd/", 14);
                    lnk[14 + put_dec(lnk + 14, (unsigned long)kfd)] = 0;
                    long kn = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)lnk, (long)kh, sizeof(kh) - 1, 0, 0);
                    z2_raw_svc(SYS_close, kfd, 0, 0, 0, 0, 0);
                    if (kn > 0 && kh[0] == '/') { kh[kn] = 0; khp = kh; }
                }
            }
            e = z2p_chroot_proc(guest, host, cwp, khp);  // 外のバインドは隠して残す (exec し直しには今の表を引き継ぐ)
            if (e == 0) mnt_detach();               // この表は自分 (と子孫) だけのもの (§ns の mount)
        }
    }
    return e;
}
static void on_sigsys_inner(int sig, siginfo_t *si, void *ucv, unsigned long long *r, long nr) {
    (void)sig;
    ucontext_t *uc = (ucontext_t *)ucv;
    if (si->si_code != 1 /* SYS_SECCOMP */) return;      // アプリ自身が出した SIGSYS は無視
    mnt_sync();  // 同じ mount の名前空間のほかのプロセスが表を書き換えていたら写し直す (§ns)
    userns_apply();  // uid_map などへ書かれた中身を当てる (§userns。書き込み待ちが無ければ何もしない)
    if (si->si_errno == (int)Z2K_GUEST0_TAG) si->si_errno = 0;  // プログラムの守りの目印 0 (下の「よそ」へ)
    else if (si->si_errno == 0) {  // Android のアプリ用フィルタが止めた syscall (z2root と同じ答え)
        long anr = nr;
        if (sysv_handle(anr, r) || mq_handle(anr, r)) return;
        if ((anr == SYS_mount && (fz_mount(r) || mnt_mount(r))) || (anr == SYS_umount2 && (fz_umount(r) || mnt_umount(r)))) return;  // FUSE (§fuse)  // SysV IPC・POSIX のキュー (§ipc): Android はアプリに許さない
        if (anr == SYS_set_robust_list) { r[0] = (unsigned long long)rob_set((unsigned long)r[0], (unsigned long)r[1]); return; }  // set_robust_list (§robust)
        if (anr == SYS_get_robust_list) { r[0] = (unsigned long long)rob_get((long)(int)r[0], (unsigned long *)r[1], (unsigned long *)r[2]); return; }  // get_robust_list
        if (anr == SYS_accept) {  // accept: bionic は accept4 しか使わないので Android は accept を止める。同じ意味の accept4 で
            r[0] = (unsigned long long)z2_raw_svc(SYS_accept4, (long)r[0], (long)r[1], (long)r[2], 0, 0, 0);
            return;
        }
        if (anr == SYS_chroot) { r[0] = (unsigned long long)chroot_trap((const char *)r[0]); return; }  // chroot: Android はアプリに許さない。rootfs の付け替えで代用する (sshd の権限分離など)
        int priv = anr == SYS_setregid || anr == SYS_setgid || anr == SYS_setreuid || anr == SYS_setuid ||
                   anr == SYS_setresuid || anr == SYS_setresgid || anr == SYS_setfsuid || anr == SYS_setfsgid ||
                   anr == SYS_setgroups ||  // set*id・setgroups
                   anr == SYS_fchownat || anr == SYS_fchown || anr == SYS_fchmod || anr == SYS_fchmodat;                        // chown・chmod 系
        if (priv && g_fakeroot && cred_is_setter(anr)) { r[0] = (unsigned long long)cred_set(anr, r); return; }
        r[0] = priv && g_fakeroot ? 0 : (unsigned long long)-ENOSYS;
        return;
    }
    if (si->si_errno != (int)Z2K_TAG) {                   // 入れ子のエンジンなど、よそのフィルタ由来 (目印 0 も)
        // §nest: プログラムが SIGSYS に登録した処理があれば、そちらへ渡す (入れ子のエンジンの処理役)。
        // 無ければ (既定のまま) 本物と同じくプロセスを SIGSYS で終わらせる
        unsigned long long h = z2trap_prog_sigsys[0], fl = z2trap_prog_sigsys[1];
        if (h > 1 /* SIG_DFL=0・SIG_IGN=1 以外 */) {
            if (fl & SA_SIGINFO) ((void (*)(int, siginfo_t *, void *))h)(sig, si, ucv);
            else ((void (*)(int))h)(sig);
            return;
        }
        if (h == 1) return;  // SIG_IGN: 何もせず戻る (x0 はそのまま)
        // 既定のまま: 本物と同じく SIGSYS でプロセスを終わらせる (exec を越えて守りだけが残った場合など)。
        // z2k の処理役を外して既定に戻し、自分に SIGSYS を送る (処理役から戻った瞬間に届く)
        struct { void *h; unsigned long flags; void *restorer; uint64_t mask; } dfl = { 0, 0, 0, 0 };
        z2_raw_svc(SYS_rt_sigaction, SIGSYS, (long)&dfl, 0, 8, 0, 0);
        uint64_t m; memcpy(&m, &((ucontext_t *)ucv)->uc_sigmask, 8);
        m &= ~(1ull << (SIGSYS - 1)); memcpy(&((ucontext_t *)ucv)->uc_sigmask, &m, 8);
        z2_raw_svc(SYS_tgkill, z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0), z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0), SIGSYS, 0, 0, 0);
        return;
    }
    long ret;
    if (nr == SYS_rt_sigaction && crash_sigaction(nr, r, uc)) return;  // 落ちるシグナルの処理役 (§crash)
    if (nr == SYS_rt_sigaction && g_pid.t && (int)r[0] > 0 && (int)r[0] < 65 && (int)r[0] != SIGSYS && r[3] == 8) {
        // pid の名前空間の中: SA_SIGINFO の受け手は si_pid を直す包みに (z2ns.h の pid_sigwrap)。問い合わせには本来の受け手を返す
        int sg = (int)r[0];
        unsigned long long act[4], *ua = (unsigned long long *)r[1], *uo = (unsigned long long *)r[2], keep = r[1];
        void (*prev)(int, void *, void *) = g_sigh[sg];
        if (ua) {
            memcpy(act, ua, sizeof(act));
            if ((act[1] & 4 /* SA_SIGINFO */) && act[0] > 1 && act[0] != (unsigned long long)(uintptr_t)pid_sigwrap) {
                g_sigh[sg] = (void (*)(int, void *, void *))(uintptr_t)act[0];
                act[0] = (unsigned long long)(uintptr_t)pid_sigwrap;
                r[1] = (unsigned long long)(uintptr_t)act;
            }
        }
        int done = z2trap_guard_r(nr, r, uc, &ret);
        if (!done) ret = z2trap_fwd6(nr, r);
        r[1] = keep;
        if (ret == 0 && uo && uo[0] == (unsigned long long)(uintptr_t)pid_sigwrap && prev) uo[0] = (unsigned long long)(uintptr_t)prev;
        r[0] = (unsigned long long)ret;
        return;
    }
    if (z2trap_guard_r(nr, r, uc, &ret)) { r[0] = (unsigned long long)ret; return; }
    // getdents64 は pid の名前空間 (/proc の一覧) と FUSE の両方が捕まえる。FUSE の fd ならそちらが先 (§fuse)
    if (nr == SYS_getdents64 && g_fuse_on && fz_fd_handle(nr, r)) return;
    if (nr == SYS_futex && rob_futex_wait(r)) return;  // 共有の futex の待ち: 居なくなった持ち主の robust mutex (§robust)
    if (nr == SYS_exit_group) rob_exit_all();  // exit_group: robust list の片付け (§robust)。exit_group は本物へ
    if (nr == SYS_exit) { netns_thread_exit(); fs_thread_exit(); }  // スレッドの exit: net の名前空間をスレッドが変える前へ (§vnet・z2net.h の g_nsthr)。exit は本物へ
    if (pid_handle(nr, r)) return;  // pid の名前空間の中 (§ns)。引数だけ読み替えて続けるものもある
    if (g_net && vs_handle(nr, r)) return;  // net の名前空間の中の TCP・UDP (§vnet N2・z2net.h)
    if (vnet_loop_dns(nr, r)) return;  // 名前空間から戻った内蔵 DNS の UDP
    if (!g_net && nr == SYS_bind && vnet_host_bind(r)) return;  // 最初の名前空間から重ねた表の IP への bind (§vnet N5)
    if (!g_net && nr == SYS_connect && vnet_host_connect(r)) return;  // 最初の名前空間から bridge の向こうの IP への connect (§vnet・1.0.321)
    if (vnet_host_vs(nr, r)) return;  // その差し替えたソケット
    if (nr == SYS_readlinkat && r[1] && pid_readlink((const char *)r[1], (char *)r[2], (size_t)r[3], &ret)) { r[0] = (unsigned long long)ret; return; }
    if (nr == SYS_openat && r[1] && pid_proc_open((long)(int)r[0], (const char *)r[1], (long)r[2], &ret)) { r[0] = (unsigned long long)ret; return; }
    // /proc/<pid>/oom_score_adj への書き込み: Android はアプリに下げさせない (EACCES)。root の見せかけでは受けたことにする
    // (crun は Docker の spec の oomScoreAdj を書いて、失敗するとコンテナを作れない・1.0.314)
    if (nr == SYS_openat && g_fakeroot && r[1] && ((long)r[2] & O_ACCMODE) != O_RDONLY && oom_adj_path((long)(int)r[0], (const char *)r[1])) {
        // (開くのは許すが、今より低い値を書くと EACCES。書く前には分からないので、書き込みの open は受け取るだけの memfd にする)
        r[0] = (unsigned long long)z2_raw_svc(SYS_memfd_create, (long)"z2k-oom", ((long)r[2] & O_CLOEXEC) ? 1 : 0, 0, 0, 0, 0);
        return;
    }
    if (nr == SYS_readlinkat && r[1] && ns_readlink((const char *)r[1], (char *)r[2], (size_t)r[3], &ret)) { r[0] = (unsigned long long)ret; return; }
    if (nr == SYS_openat && r[1] && ns_open((long)(int)r[0], (const char *)r[1], (long)r[2], &ret)) { r[0] = (unsigned long long)ret; return; }
    if ((nr == SYS_newfstatat || nr == SYS_statx || nr == SYS_faccessat || nr == 439) && r[1] && ns_stat(nr, r, &ret)) { r[0] = (unsigned long long)ret; return; }
    if (nr == SYS_openat && r[1] && ns_proc_open((const char *)r[1], (long)r[2], &ret)) { r[0] = (unsigned long long)ret; return; }
    if (nr == SYS_openat && r[1] && is_self_exe((const char *)r[1]) && g_prog[0]) {
        // /proc/self/exe を開くと本当のプログラム (z2k 本体ではなく)。crun は自分を memfd に写すために開く
        char h[Z2P_MAX];
        long e = startswith(g_prog, "/proc/self/fd/") ? 0 : to_host(g_prog, 1, h);
        if (e == 0) {
            const char *hp = startswith(g_prog, "/proc/self/fd/") ? g_prog : h;
            r[0] = (unsigned long long)z2_raw_svc(SYS_openat, AT_FDCWD, (long)hp, (long)(r[2] & ~(unsigned long long)(O_WRONLY | O_RDWR | O_CREAT | O_TRUNC)), 0, 0, 0);
            if ((long)r[0] == -EACCES) r[0] = (unsigned long long)memfd_reopen(hp, (long)r[2] & O_CLOEXEC);
            return;
        }
    }
    if (nr == SYS_readlinkat && r[1] && is_self_exe((const char *)r[1])) {
        size_t n = strlen(g_prog), cap = (size_t)r[3];
        if (n > cap) n = cap;
        memcpy((void *)r[2], g_prog, n);
        r[0] = (unsigned long long)n;
        return;
    }
    if (nr == SYS_readlinkat && r[1]) {  // ほかの z2k のプロセスの /proc/<pid>/exe も本当のプログラムに (gdb)
        long pid = proc_pid_of((const char *)r[1], "exe");
        struct z2k_info ri;
        if (pid > 0 && remote_info(pid, &ri)) {
            size_t n = strlen(ri.prog), cap = (size_t)r[3];
            if (n > cap) n = cap;
            memcpy((void *)r[2], ri.prog, n);
            r[0] = (unsigned long long)n;
            return;
        }
    }
    if (nr == SYS_ptrace && r[0] == 0 /* PTRACE_TRACEME */) {  // 上の g_traceme
        if (parent_in_vfork()) { g_traceme = 1; r[0] = 0; return; }
        r[0] = (unsigned long long)z2trap_fwd6(nr, r);
        return;
    }
    if (nr == SYS_wait4) {  // デバッガ側: z2k の子の exec の知らせは、読み込みが済むまで預かる (exec_hold)
        long wp = pid_wait_arg((long)(int)r[0]);  // pid の名前空間の中の番号 (§ns)
        if (wp == -ECHILD) { r[0] = (unsigned long long)-ECHILD; return; }
        int lst = 0;
        unsigned long long ust = r[1];
        r[0] = (unsigned long long)wp;
        if (!ust) r[1] = (unsigned long long)&lst;  // 終わったかを見るために status を受ける
        long w = z2trap_fwd6(nr, r);
        int stv = *(int *)r[1];
        r[1] = ust;
        if (w > 0 && r[1]) {
            int *st = (int *)r[1];
            if ((*st & 0xff) == 0x7f && ((*st >> 8) & 0xff) == 5 &&
                ((*st >> 16) == 4 /* PTRACE_EVENT_EXEC */ || ((*st >> 16) == 0 && stopped_at_z2k_entry(w))))
                { exec_hold(w, st); stv = *st; }
        }
        r[0] = (unsigned long long)pid_wait_ret(w, stv);
        return;
    }
    if (nr == 436) { r[0] = (unsigned long long)close_range_do((unsigned int)r[0], (unsigned int)r[1], (unsigned int)r[2]); return; }  // z2k の fd を残す
    if (g_nl_on && nl_handle(nr, r)) return;  // netlink の代わりの fd (§nl)
    if (g_fuse_on && (fdev_handle(nr, r) || fz_fd_handle(nr, r))) return;  // FUSE の fd (§fuse)
    if (cg_freeze_write(nr, r)) return;  // §cg: cgroup.freeze へ書いた時点で停止・再開する
    if ((nr == SYS_mount && (fz_mount(r) || mnt_mount(r))) || (nr == SYS_umount2 && (fz_umount(r) || mnt_umount(r)))) return;  // FUSE の mount・umount2
    if (sysv_handle(nr, r) || mq_handle(nr, r)) return;  // SysV IPC・POSIX のキュー (§ipc)
    if (nofile_handle(nr, r)) return;  // RLIMIT_NOFILE (§nofile)
    if (nr == SYS_bpf && g_fakeroot) {
        // cgroup の装置の制限 (BPF_PROG_TYPE_CGROUP_DEVICE。crun は cgroup を使うとき作る)。cgroup は §cg の見せかけで
        // 制限は効かないので、読み込み・取り付けは受けたことにする (下のフィルタで捕まえる番号だけ来る)
        long cmd = (long)r[0];
        if (cmd == 0 /* BPF_MAP_CREATE */) {
            // cgroup ごとの表 (BPF_MAP_TYPE_CGROUP_STORAGE) は、取り付けが見せかけなので使えない。作れないと答える (1.2.215)。
            // crun 1.32 は表を作れると、取り付けた後に規則を書き込む。スマホのカーネルは作らせないので古い方法へ回るが、
            // 作らせるカーネル (PC の Android) では、本物の表に「取り付けた cgroup」が無く、書き込みが失敗していた
            uint32_t type = 0;
            struct { void *b; unsigned long l; } li = { &type, 4 }, ri = { (void *)r[1], 4 };
            z2_raw_svc(SYS_process_vm_readv, z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0), (long)&li, 1, (long)&ri, 1, 0);
            r[0] = type == 19 ? (unsigned long long)-EPERM : (unsigned long long)z2trap_fwd6(nr, r);
        }
        else if (cmd == 5 /* BPF_PROG_LOAD */) r[0] = (unsigned long long)z2_raw_svc(SYS_memfd_create, (long)"z2k-bpf", 1 /* MFD_CLOEXEC */, 0, 0, 0, 0);
        else if (cmd == 16 /* BPF_PROG_QUERY */) {
            if (r[1] && r[2] >= 28) *(uint32_t *)((char *)r[1] + 24) = 0;  // query.prog_cnt (u32 が 4 つ・u64 の prog_ids の後)
            r[0] = r[1] ? 0 : (unsigned long long)-EFAULT;
        } else r[0] = 0;  // BPF_OBJ_PIN・BPF_PROG_ATTACH・BPF_PROG_DETACH
        return;
    }
    if (ns_handle(nr, r)) return;  // 名前空間 (§ns)
    switch (nr) {
    case SYS_socket:  // 監査のソケット: Android は EACCES で断るが、PAM・sudo は「監査がカーネルに無い」
        // (EPROTONOSUPPORT など) 以外を致命的とみなし、su が「System error」で終わる。z2root と同じ答えに
        if ((int)r[0] == 16 /* AF_NETLINK */ && (int)r[2] == 9 /* NETLINK_AUDIT */) { r[0] = (unsigned long long)-EPROTONOSUPPORT; return; }
        // NETLINK_ROUTE: 本物は bind も RTM_GETLINK も断られるので、z2k が受け持つ代わりを渡す (§nl)
        // NETLINK_NETFILTER (12): Android は開かせない。nftables の要求を z2k が答える (§nft・z2nft.h)
        if (g_nl_on && (int)r[0] == 16 && ((int)r[2] == 0 || (int)r[2] == 12) && ((r[1] & 0xf) == 3 /* SOCK_RAW */ || (r[1] & 0xf) == 2 /* SOCK_DGRAM */)) {
            nl_lock();
            long f = nl_socket((long)r[1], (int)r[2]);
            nl_unlock();
            if (f != 0) { r[0] = (unsigned long long)f; return; }
        }
        r[0] = (unsigned long long)z2trap_fwd6(nr, r);
        return;
    case SYS_prctl:     // PR_SET_SECCOMP と capability の操作 (§cap)・dumpable だけ捕まえている
        if (g_fakeroot && cap_prctl(r, &ret)) { r[0] = (unsigned long long)ret; return; }
        // fallthrough
    case SYS_seccomp: { // プログラム自身が入れる seccomp の守り (file・ブラウザの子など)
        // その守りは z2k の処理役が呼ぶ syscall まで止めるので、プロセスが落ちる (file は SIGSYS で終わる)。
        // 入れたことにして成功を返す。守りから fd を受け取る指定 (NEW_LISTENER) は作れないので EINVAL
        long op = (long)r[nr == SYS_prctl ? 1 : 0];
        int set = nr == SYS_prctl ? (op == 1 || op == 2) : (op == 0 || op == 1);  // 厳格モード / フィルタ
        if (!set) { r[0] = (unsigned long long)z2trap_fwd6(nr, r); return; }
        if (nr == SYS_seccomp && op == 1 && (r[1] & 8 /* SECCOMP_FILTER_FLAG_NEW_LISTENER */)) { r[0] = (unsigned long long)-EINVAL; return; }
        int filter = nr == SYS_prctl ? op == 2 : op == 1;
        const void *fp = (const void *)r[nr == SYS_prctl ? 2 : 2];
        if (!filter || !fp) { r[0] = 0; return; }  // 厳格モードは z2k ごと止まるので、入れたことにするだけ
        // フィルタは本当に入れる。先頭に「z2k 自身 (z2_raw_svc) が呼んだ syscall は通す」を足す (下の §nest)
        r[0] = (unsigned long long)install_guest_filter(nr, r);
        return;
    }
    }
    if (g_fakeroot) {
        switch (nr) {
        case SYS_getuid:  r[0] = g_cred.uid[CR_REAL]; return;
        case SYS_geteuid: r[0] = g_cred.uid[CR_EFF]; return;
        case SYS_getgid:  r[0] = g_cred.gid[CR_REAL]; return;
        case SYS_getegid: r[0] = g_cred.gid[CR_EFF]; return;
        case SYS_getresuid: case SYS_getresgid: {
            const unsigned int *id = nr == SYS_getresuid ? g_cred.uid : g_cred.gid;
            for (int i = 0; i < 3; i++) if (r[i]) *(unsigned int *)r[i] = id[i];
            r[0] = 0; return;
        }
        case SYS_getgroups: {  // (size, list)
            int size = (int)r[0];
            if (size < 0 || (size > 0 && size < g_cred.ngroups)) { r[0] = (unsigned long long)-EINVAL; return; }
            if (size > 0) for (int i = 0; i < g_cred.ngroups; i++) ((unsigned int *)r[1])[i] = g_cred.groups[i];
            r[0] = (unsigned long long)g_cred.ngroups; return;
        }
        // set*id・setgroups: 見かけの値に当てる (上の §cred。カーネルと同じ規則)。Android のフィルタは
        // 引数によって止めずにカーネルへ通し、本物の uid では EPERM になる (dropbear の setresuid(-1, 0, -1))
        case SYS_setuid: case SYS_setgid: case SYS_setreuid: case SYS_setregid:
        case SYS_setresuid: case SYS_setresgid: case SYS_setfsuid: case SYS_setfsgid: case SYS_setgroups:
            r[0] = (unsigned long long)cred_set(nr, r); return;
        case SYS_capget: r[0] = (unsigned long long)cap_get(r); return;  // capget (§cap)
        case SYS_capset: r[0] = (unsigned long long)cap_set(r); return;  // capset
        case SYS_rt_sigqueueinfo: {  // rt_sigqueueinfo(tgid, sig, info): 名前空間の init の守り (1.0.331)
            if ((long)(int)r[0] > 1 && pid_init_sig_drop((long)(int)r[0], (int)r[1])) { r[0] = 0; return; }
            r[0] = (unsigned long long)z2trap_fwd6(nr, r);
            return;
        }
        case SYS_tkill: case SYS_tgkill: case SYS_rt_tgsigqueueinfo: {  // tkill(tid, sig)・tgkill(tgid, tid, sig)・rt_tgsigqueueinfo(tgid, tid, sig, info): 名前空間の init の守り
            // (1.1.1。外から送るときはここだけ・中から送るときは pid_handle が番号を本物に直してからここへ来る)
            long tp = (long)(int)r[0];
            int sg = (int)(nr == SYS_tkill ? r[1] : r[2]);
            if (tp > 1 && pid_init_sig_drop(tp, sg)) { r[0] = 0; return; }
            r[0] = (unsigned long long)z2trap_fwd6(nr, r);
            return;
        }
        case 424: {  // pidfd_send_signal(pidfd, sig, info, flags): 名前空間の init の守り (crun の kill はこちら・1.0.329)
            long tp = pidfd_target((long)(int)r[0]);
            if (tp > 1 && !r[2] && pid_init_sig_drop(tp, (int)r[1])) { r[0] = 0; return; }
            r[0] = (unsigned long long)z2trap_fwd6(nr, r);
            return;
        }
        case SYS_kill: {  // ほかのアプリのプロセス (別の uid) は「存在しない」と答える (root には EPERM が無い)
            if ((long)(int)r[0] > 1 && pid_init_sig_drop((long)(int)r[0], (int)r[1])) { r[0] = 0; return; }  // 名前空間の init の守り (z2ns.h)
            long kr = z2trap_fwd6(nr, r);
            r[0] = (unsigned long long)(kr == -EPERM ? -ESRCH : kr);
            return;
        }
        case SYS_getsockopt: {  // SO_PEERCRED: 相手の uid・gid も root に見せる (dbus などの本人確認)
            long gr = z2trap_fwd6(nr, r);
            if (gr == 0 && (int)r[1] == 1 /* SOL_SOCKET */ && (int)r[2] == 17 /* SO_PEERCRED */ && r[3]) {
                unsigned int *cred = (unsigned int *)r[3];  // {pid, uid, gid}
                if (cred[1] == (unsigned int)g_real_uid) cred[1] = 0;
                if (cred[2] == (unsigned int)g_real_gid) cred[2] = 0;
            }
            r[0] = (unsigned long long)gr;
            return;
        }
        }
    }
    // sendmsg・recvmsg: 宛先の読み替え (rootfs のとき) と SCM_CREDENTIALS (root の見せかけのとき) (§sock)
    if (nr == SYS_sendmsg || nr == SYS_recvmsg) { r[0] = (unsigned long long)sock_msg(nr, r); return; }
    struct guest_owner owner = {CRED_KEEP, CRED_KEEP};
    if (g_z2p.root_len && handle_path(nr, r, &ret, &owner)) {
        ret = empty_path_fake(nr, r, ret);  // stat を断られる装置・/proc のファイルを fd で (dev_fake_fstat_nr)
        if (nr == SYS_fstatfs || nr == SYS_statx) ret = sysctl_fake_fs(nr, r, ret);  // 名前空間ごとの sysctl の fd
        if (nr == SYS_statx) ret = statx_unique_fix(r, ret);
        // root は誰の持ち物にもできる: 本物の uid では断られる chown を成功に (z2root と同じ。cp -a・tar・pacman)
        // (/dev/pts の端末は SELinux が EACCES で断る。screen の「chown tty: Permission denied」)
        if (g_fakeroot && g_cred.uid[CR_EFF] == 0 && nr == SYS_fchownat && (ret == -EPERM || ret == -EACCES)) ret = 0;
        // chmod も同じ (root は持ち主でなくても変えられる。screen の「chmod tty: Permission denied」。z2root と同じ)
        if (g_fakeroot && g_cred.uid[CR_EFF] == 0 && (nr == SYS_fchmodat || nr == 452 /* fchmodat2 */) && (ret == -EPERM || ret == -EACCES)) ret = 0;
        // 時刻も同じ (podman は層を展開した先へ chroot して時刻を付ける。chroot の中にも残す /proc などは断られる)
        if (g_fakeroot && g_cred.uid[CR_EFF] == 0 && nr == SYS_utimensat && (ret == -EPERM || ret == -EACCES)) ret = 0;
        r[0] = (unsigned long long)ret;
        if (g_fakeroot && ret == 0) {  // stat の持ち主: 本物の uid・gid を 0 に見せる
            unsigned int *u = 0, *gid = 0;
            if (nr == SYS_newfstatat) { u = (unsigned int *)(r[2] + Z2ST_OFF_UID); gid = (unsigned int *)(r[2] + Z2ST_OFF_GID); }
            // struct statx: mask(4) blksize(4) attributes(8) nlink(4) uid(4) gid(4)
            else if (nr == SYS_statx) { u = (unsigned int *)(r[4] + 20); gid = (unsigned int *)(r[4] + 24); }
            if (u && *u == (unsigned int)g_real_uid) *u = owner.uid == CRED_KEEP ? 0 : owner.uid;
            if (gid && *gid == (unsigned int)g_real_gid) *gid = owner.gid == CRED_KEEP ? 0 : owner.gid;
        }
        return;
    }
    if (g_fakeroot && nr == SYS_fstat) {
        ret = z2trap_fwd6(nr, r);
        if (ret == -EACCES) ret = dev_fake_fstat((long)(int)r[0], r[1]);  // stat を断られる装置 (dev_fake_stat)
        if (ret == 0) {
            unsigned int *u = (unsigned int *)(r[1] + Z2ST_OFF_UID), *gid = (unsigned int *)(r[1] + Z2ST_OFF_GID);
            struct guest_owner v;
            if (g_owner_meta && !g_userns.on && *u == (unsigned int)g_real_uid &&
                owner_private_fd((long)(int)r[0]) && owner_read(0, (long)(int)r[0], &v)) owner = v;
            if (*u == (unsigned int)g_real_uid) *u = owner.uid == CRED_KEEP ? 0 : owner.uid;
            if (*gid == (unsigned int)g_real_gid) *gid = owner.gid == CRED_KEEP ? 0 : owner.gid;
        }
        r[0] = (unsigned long long)ret;
        return;
    }
    if (g_fakeroot && (nr == SYS_fchown || nr == SYS_fchmod)) {  // fchownat・fchmodat と同じ (fd で指すもの)
        ret = z2trap_fwd6(nr, r);
        if (g_owner_meta && !g_userns.on && nr == SYS_fchown && g_cred.uid[CR_EFF] == 0 &&
            (ret == 0 || ret == -EPERM || ret == -EACCES) && owner_private_fd((long)(int)r[0]))
            owner_write(0, (long)(int)r[0], (unsigned int)r[1], (unsigned int)r[2]);
        r[0] = (unsigned long long)((ret == -EPERM || ret == -EACCES) && g_cred.uid[CR_EFF] == 0 ? 0 : ret);
        return;
    }
#if defined(__x86_64__)
    // 名前空間で受け持たなかった clone (r[] は aarch64 の順)。新しいスタックを渡す形は、処理役の中で呼ぶと子が
    // 新しいスタックから戻り先を読んで落ちる (aarch64 は戻り先がレジスタにある) ので、受けずに EPERM
    // (Android の上ではカーネルも EPERM で断る名前空間のビット付きの clone だけがここへ来る)
    if (nr == SYS_clone) { r[0] = (unsigned long long)(r[1] ? -EPERM : z2_clone5(r[0], 0, r[2], r[3], r[4])); return; }
#endif
    switch (nr) {
    case SYS_execve:
        ret = exec_via_self((const char *)r[0], (char *const *)r[1], (char *const *)r[2]);
        break;
    case SYS_execveat: {
        // 絶対パス、または dirfd からの相対パスで flags 0 のときだけ肩代わりする
        const char *pth = (const char *)r[1];
        if ((r[4] & 0x1000 /* AT_EMPTY_PATH */) && pth && !pth[0]) {
            // fd で指すファイルを exec する (fexecve。crun は自分を memfd に写してから、それで起動し直す)。
            // 場所のあるファイルならそのゲストのパスで。memfd などは、exec で閉じない決まった番号 (EXEC_FD) に
            // 写して /proc/self/fd/<番号> を渡す (起動し直した z2k がそこから読み込む)
            long fd = (long)(int)r[0];
            char lnk[40], l[Z2P_MAX], gpath[Z2P_MAX];
            size_t lo = put_str_raw(lnk, "/proc/self/fd/");
            lo += put_dec(lnk + lo, (unsigned long)fd);
            lnk[lo] = 0;
            long n = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)lnk, (long)l, sizeof(l) - 1, 0, 0);
            if (n < 0) { ret = -EBADF; break; }
            l[n] = 0;
            (void)gpath;
            if (!startswith(l, "/memfd:")) {
                // 場所のあるファイル: 中身を封をした memfd に写してから (本物の fexecve の後の /proc/self/exe は、
                // 渡したファイルそのもの。crun は「封をした memfd か・読み専用か・リンクが 0 か」で写しかを見る。
                // z2k の bind は読み専用を強制しないので、memfd にしないと写し直しを繰り返す)
                long src = z2_raw_svc(SYS_openat, AT_FDCWD, (long)lnk, O_RDONLY | O_CLOEXEC, 0, 0, 0);  // O_PATH の fd でも読めるように開き直す
                if (src < 0) { ret = src; break; }
                long mfd = z2_raw_svc(SYS_memfd_create, (long)"z2k-exec", 1 /* MFD_CLOEXEC */ | 2 /* MFD_ALLOW_SEALING */, 0, 0, 0, 0);
                if (mfd < 0) { z2_raw_svc(SYS_close, src, 0, 0, 0, 0, 0); ret = mfd; break; }
                const size_t copy_size = 65536;
                long cbuf = sc(SYS_mmap, 0, copy_size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
                if (cbuf < 0) {
                    sc(SYS_close, src, 0, 0, 0, 0, 0);
                    sc(SYS_close, mfd, 0, 0, 0, 0, 0);
                    ret = cbuf;
                    break;
                }
                long k;
                while ((k = z2_raw_svc(SYS_read, src, cbuf, copy_size, 0, 0, 0)) > 0)
                    if (z2_raw_svc(SYS_write, mfd, cbuf, k, 0, 0, 0) != k) { k = -EIO; break; }
                sc(SYS_munmap, cbuf, copy_size, 0, 0, 0, 0);
                z2_raw_svc(SYS_close, src, 0, 0, 0, 0, 0);
                if (k < 0) { z2_raw_svc(SYS_close, mfd, 0, 0, 0, 0, 0); ret = k; break; }
                z2_raw_svc(SYS_fcntl, mfd, 1033 /* F_ADD_SEALS */, 1 | 2 | 4 | 8 /* SEAL・SHRINK・GROW・WRITE */, 0, 0, 0);
                ret = z2_raw_svc(SYS_dup3, mfd, EXEC_FD, 0, 0, 0, 0);
                z2_raw_svc(SYS_close, mfd, 0, 0, 0, 0, 0);
                if (ret < 0) break;
                ret = exec_via_self("/proc/self/fd/" EXEC_FD_STR, (char *const *)r[2], (char *const *)r[3]);
                z2_raw_svc(SYS_close, EXEC_FD, 0, 0, 0, 0, 0);  // exec が失敗したとき
            } else {
                if (fd != EXEC_FD && (ret = z2_raw_svc(SYS_dup3, fd, EXEC_FD, 0, 0, 0, 0)) < 0) break;
                ret = exec_via_self("/proc/self/fd/" EXEC_FD_STR, (char *const *)r[2], (char *const *)r[3]);
                if (fd != EXEC_FD) z2_raw_svc(SYS_close, EXEC_FD, 0, 0, 0, 0, 0);  // exec が失敗したとき
            }
        } else if (r[4] == 0 && pth && pth[0]) {
            char gpath[Z2P_MAX];
            if (pth[0] == '/' || (int)r[0] == AT_FDCWD) {
                ret = exec_via_self(pth, (char *const *)r[2], (char *const *)r[3]);
            } else if (g_z2p.root_len && z2p_guest_fd_path((long)(int)r[0], gpath) == 0) {
                size_t gl = strlen(gpath), pl = strlen(pth);
                if (gl + 1 + pl + 1 > sizeof(gpath)) { ret = -ENAMETOOLONG; break; }
                gpath[gl] = '/'; memcpy(gpath + gl + 1, pth, pl + 1);
                ret = exec_via_self(gpath, (char *const *)r[2], (char *const *)r[3]);
            } else {
                ret = z2trap_fwd6(nr, r);
            }
        } else {
            ret = z2trap_fwd6(nr, r);
        }
        break;
    }
    case SYS_getppid:
        ret = g_emu_ppid ? 4242 : z2trap_fwd6(nr, r);
        break;
    case SYS_ioctl: {  // termios2 → 昔の termios (先頭は同じ並び。普通の速さなら c_ispeed/c_ospeed は使わない)
        unsigned long req = (unsigned long)(unsigned int)r[1], legacy = req;
        if (req == 0x802c542aUL) legacy = 0x5401;       // TCGETS2  → TCGETS
        else if (req == 0x402c542bUL) legacy = 0x5402;  // TCSETS2  → TCSETS
        else if (req == 0x402c542cUL) legacy = 0x5403;  // TCSETSW2 → TCSETSW
        else if (req == 0x402c542dUL) legacy = 0x5404;  // TCSETSF2 → TCSETSF
        ret = z2_raw_svc(SYS_ioctl, (long)r[0], (long)legacy, (long)r[2], 0, 0, 0);
        break;
    }
    default:
        ret = z2trap_fwd6(nr, r);
    }
    r[0] = (unsigned long long)ret;
}

// rt_sigreturn の踏み台 (SA_RESTORER)。libc が無いので自前で持つ。§nest の守りの前置きはこの番地を通す
#if defined(__x86_64__)
// x86_64 は SA_RESTORER が必須 (カーネルは踏み台を用意しない)。rt_sigreturn は 15
__asm__(".text\n.globl z2k_restorer\n.hidden z2k_restorer\nz2k_restorer:\n  mov $15, %eax\n  syscall\n");
#else
__asm__(".text\n.globl z2k_restorer\n.hidden z2k_restorer\nz2k_restorer:\n  mov x8, #139\n  svc #0\n");
#endif

static void install_handler(void) {
    struct { void *h; unsigned long flags; void *restorer; uint64_t mask; } ka;
    ka.h = (void *)on_sigsys;
    ka.flags = SA_SIGINFO | SA_ONSTACK | SA_NODEFER | 0x04000000 /* SA_RESTORER */;
    ka.restorer = (void *)z2k_restorer;
    ka.mask = 0;
    long r = sc(SYS_rt_sigaction, SIGSYS, (long)&ka, 0, 8, 0, 0);
    if (r < 0) die("処理役を入れられない", 0, r);
    z2trap_unblock_sigsys();
}

static int name_to_nr(const char *s, size_t len) {
    static const struct { const char *n; int nr; } t[] = {
        { "getcwd", SYS_getcwd }, { "getppid", SYS_getppid }, { "getpid", SYS_getpid },
        { "openat", SYS_openat }, { "newfstatat", SYS_newfstatat }, { "statx", SYS_statx },
        { "faccessat", SYS_faccessat }, { "readlinkat", SYS_readlinkat }, { "close", SYS_close },
    };
    for (size_t i = 0; i < sizeof(t) / sizeof(t[0]); i++)
        if (strlen(t[i].n) == len && !memcmp(t[i].n, s, len)) return t[i].nr;
    return -1;
}

// z2root の上で試すときだけ: exec のたびに z2root が挟むローダー (libz2root.so) の実行範囲を探す。
// 見つからなければ 0 (本番の新エンジンは z2root の上では動かないので、ここは空振りする)。
static void find_z2root_loader(uintptr_t *lo, uintptr_t *hi) {
    *lo = *hi = 0;
    long fd = sc(SYS_openat, AT_FDCWD, (long)"/proc/self/maps", O_RDONLY | O_CLOEXEC, 0, 0, 0);
    if (fd < 0) return;
    static char buf[65536];
    long n = 0, k;
    while (n < (long)sizeof(buf) - 1 && (k = sc(SYS_read, fd, (long)(buf + n), (long)(sizeof(buf) - 1 - n), 0, 0, 0)) > 0) n += k;
    sc(SYS_close, fd, 0, 0, 0, 0, 0);
    buf[n] = 0;
    for (char *line = buf; *line;) {
        char *eol = line;
        while (*eol && *eol != '\n') eol++;
        int hit = 0;
        for (char *q = line; q + 12 <= eol; q++) if (!memcmp(q, "libz2root.so", 12)) { hit = 1; break; }
        if (hit) {
            uintptr_t a = 0, b = 0;
            char *q = line;
            for (; *q && *q != '-'; q++) a = a * 16 + (uintptr_t)(*q <= '9' ? *q - '0' : (*q | 32) - 'a' + 10);
            for (q++; *q && *q != ' '; q++) b = b * 16 + (uintptr_t)(*q <= '9' ? *q - '0' : (*q | 32) - 'a' + 10);
            if (q[1] == 'r' && q[3] == 'x') {  // " r-xp"
                if (!*lo || a < *lo) *lo = a;
                if (b > *hi) *hi = b;
            }
        }
        line = *eol ? eol + 1 : eol;
    }
}

static void install_filter(const char *trap_spec) {
    int base[Z2TRAP_MAX_NRS], n = 0;
    base[n++] = SYS_execve;
    base[n++] = SYS_execveat;
    base[n++] = SYS_readlinkat;  // /proc/self/exe を、z2k ではなく動いているプログラムにする
    base[n++] = SYS_seccomp;     // プログラム自身が入れる seccomp の守り (処理役ごと止められるため)
    base[n++] = SYS_wait4;       // デバッガ側で z2k の子の exec の知らせを預かる (exec_hold)
    // POSIX のキュー (mq_*)・SysV IPC (msg*・sem*・shm*) (§ipc。Android のフィルタが止めるものも自分の目印で受ける)
    for (int k = 0; k < IPC_NNRS; k++) base[n++] = g_ipc_nrs[k];
    base[n++] = SYS_umount2; base[n++] = SYS_mount;  // umount2・mount (FUSE §fuse・mount の名前空間 §ns)
    base[n++] = SYS_pivot_root;      // pivot_root (§ns)
    base[n++] = SYS_setns;           // setns (§ns)
    base[n++] = SYS_exit_group;      // exit_group (§robust: robust list の片付け)
    base[n++] = SYS_sendfile;        // FUSE のファイルから読む sendfile (in_fd は 2 番目の引数なので範囲で捕まえられない)
    base[n++] = SYS_exit_group;      // 終わるときに FUSE の開いたままのファイルを閉じたことに
    base[n++] = 436;                 // close_range: z2k が exec の後へ渡す fd を残す (close_range_do)
    if (g_emu_ppid) base[n++] = SYS_getppid;
    if (g_fakeroot) {
        static const int fr[] = { SYS_getuid, SYS_geteuid, SYS_getgid, SYS_getegid, SYS_getresuid, SYS_getresgid, SYS_getgroups, SYS_fstat, SYS_kill, SYS_fchown, SYS_fchmod,
                                  SYS_setuid, SYS_setgid, SYS_setreuid, SYS_setregid, SYS_setresuid, SYS_setresgid,
                                  SYS_setfsuid, SYS_setfsgid, SYS_setgroups, SYS_sendmsg, SYS_recvmsg, 424 /* pidfd_send_signal */, SYS_rt_sigqueueinfo };
        for (unsigned i = 0; i < sizeof(fr) / sizeof(fr[0]); i++) base[n++] = fr[i];
    }
    if (g_z2p.root_len) {
        for (int i = 0; i < NPATH; i++) if (kPath[i].nr != SYS_readlinkat) base[n++] = kPath[i].nr;
        base[n++] = SYS_getcwd;
        base[n++] = SYS_linkat;
        base[n++] = SYS_renameat;
        base[n++] = SYS_renameat2;
        base[n++] = SYS_bind;
        base[n++] = SYS_connect;
        base[n++] = SYS_getsockname;
        base[n++] = SYS_getpeername;
        // sendmsg・recvmsg の宛先・送り主 (§sock)。root の見せかけのときは上の fr に入っている
        if (!g_fakeroot) { base[n++] = SYS_sendmsg; base[n++] = SYS_recvmsg; }
    }
    for (const char *p = trap_spec; p && *p;) {
        const char *q = p;
        while (*q && *q != ',') q++;
        int nr = name_to_nr(p, (size_t)(q - p));
        if (nr < 0) die("知らない syscall の名前", p, 0);
        if (n < Z2TRAP_MAX_NRS - Z2TRAP_GUARD_COUNT) base[n++] = nr;
        p = *q ? q + 1 : q;
    }
    int all[Z2TRAP_MAX_NRS];
    int m = z2trap_with_guard(base, n, all);
    uintptr_t xlo, xhi;
    find_z2root_loader(&xlo, &xhi);
    if (m < 0 || z2trap_install_filter2(all, m, Z2K_TAG, xlo, xhi) != 0) die("フィルタを入れられない", 0, 0);
#if defined(__x86_64__)
    // x86_64 にだけある古い形 (open・stat・rename など)。上の表は 96 個の上限があるので別のフィルタで。
    // 入口で *at の形に読み替える (x86_legacy_to_at)。読み替え先を捕まえるときだけ入れる
    {
        int leg[Z2TRAP_MAX_NRS], nl = 0;
        leg[nl++] = SYS_readlink;  // readlinkat は上で必ず捕まえる (/proc/self/exe)
        if (g_z2p.root_len) {
            for (unsigned i = 0; i < sizeof(g_x86_path_legacy) / sizeof(g_x86_path_legacy[0]); i++) leg[nl++] = g_x86_path_legacy[i];
            leg[nl++] = SYS_dup2;  // dup3 と同じくゲストのパスを継ぐ (下の fsn)
        }
        if (z2trap_install_filter(leg, nl, Z2K_TAG) != 0) die("古い形の syscall のフィルタを入れられない", 0, 0);
    }
#endif
    // 待つ syscall はマスクを渡したときだけ (z2trap.h の守り)
    if (z2trap_install_mask_guard(Z2K_TAG) != 0) die("待つ syscall のフィルタを入れられない", 0, 0);
    // clone3: CLONE_CLEAR_SIGHAND が子の処理役を外すため (C ライブラリは clone に切り替える)
    // io_uring: 送った操作をカーネルが裏で実行し、処理役を素通りする (パスの読み替えも効かない)。
    //   z2root と同じく ENOSYS を返して、epoll・普通の read/write へ戻らせる
    int deny[] = { 435 /* clone3 */, 425, 426, 427 /* io_uring_setup / enter / register */ };
    if (z2trap_install_deny(deny, 4) != 0) die("clone3 と io_uring を止められない", 0, 0);
    // 監査のソケット (AF_NETLINK のときだけ) と、プログラム自身が入れる seccomp の守り (PR_SET_SECCOMP)
    static const uint32_t netlink[] = { 16 /* AF_NETLINK */ }, traceme[] = { 0 };
    // PR_SET_SECCOMP と、capability の PR_CAPBSET_READ・PR_CAPBSET_DROP・PR_SET_SECUREBITS・PR_CAP_AMBIENT・KEEPCAPS (§cap)・
    // PR_GET_DUMPABLE・PR_SET_DUMPABLE (g_dumpable)
    static const uint32_t setsec[] = { 22, 23, 24, 28, 47, 3, 4, 7, 8 };
    if (z2trap_install_argtrap(SYS_ptrace, 0, traceme, 1, Z2K_TAG) != 0) die("ptrace のフィルタを入れられない", 0, 0);
    if (z2trap_install_argtrap(SYS_socket, 0, netlink, 1, Z2K_TAG) != 0) die("socket のフィルタを入れられない", 0, 0);
    if (z2trap_install_argtrap(SYS_prctl, 0, setsec, g_fakeroot ? (int)(sizeof(setsec) / sizeof(setsec[0])) : 1, Z2K_TAG) != 0) die("prctl のフィルタを入れられない", 0, 0);
    if (g_fakeroot) {  // bpf の cgroup の装置の制限の操作だけ (crun が cgroup を使うとき。上の処理役の bpf)
        static const uint32_t bpfc[] = { 0 /* MAP_CREATE */, 5 /* PROG_LOAD */, 6 /* OBJ_PIN */, 8 /* PROG_ATTACH */, 9 /* PROG_DETACH */, 16 /* PROG_QUERY */ };
        if (z2trap_install_argtrap(SYS_bpf, 0, bpfc, 6, Z2K_TAG) != 0) die("bpf のフィルタを入れられない", 0, 0);
    }
    // netlink の代わりの fd (NL_FD_LO..NL_FD_HI) への送受信だけ (§nl)。入れたことを起動し直しへ "n" で伝える
    // (古い版のフィルタのまま起動し直した z2k は、代わりを渡しても送受信を受け取れないため)
    static const int nlnrs[] = { SYS_sendto, SYS_sendmsg, SYS_recvfrom, SYS_recvmsg, SYS_getsockname, SYS_getpeername,
                                 SYS_bind, SYS_connect, SYS_setsockopt, SYS_getsockopt, SYS_close, SYS_write, SYS_writev };
    if (z2trap_install_fdrange(nlnrs, (int)(sizeof(nlnrs) / sizeof(nlnrs[0])), NL_FD_LO, NL_FD_HI, Z2K_TAG) == 0) {
        g_nl_on = 1;
        size_t k = strlen(g_flags);
        if (k + 1 < sizeof(g_flags)) { g_flags[k] = 'n'; g_flags[k + 1] = 0; }
    }
    // FUSE (§fuse): /dev/fuse の代わり (FUSE_DEV_LO..) と見せかけの fd (FUSE_FD_LO..FUSE_FD_HI)
    if (z2trap_install_fdrange(g_fz_fdnrs, FZ_NFDNRS, FUSE_DEV_LO, FUSE_FD_HI, Z2K_TAG) == 0 &&
        fz_add_argfd_filter(FUSE_FD_LO, FUSE_FD_HI, 0) == 0) {  // 範囲の中の番号へ重ねる dup3・範囲の中の番号の mmap も
        g_fuse_on = 1;
        size_t k = strlen(g_flags);
        if (k + 1 < sizeof(g_flags)) { g_flags[k] = 'F'; g_flags[k + 1] = 0; }
    }
    if (g_fakeroot) {
        static const uint32_t peercred[] = { 17 /* SO_PEERCRED */ };
        if (z2trap_install_argtrap(SYS_getsockopt, 2, peercred, 1, Z2K_TAG) != 0) die("getsockopt のフィルタを入れられない", 0, 0);
        static const int capn[] = { SYS_capget, SYS_capset };  // §cap
        if (z2trap_install_filter(capn, 2, Z2K_TAG) != 0) die("capget のフィルタを入れられない", 0, 0);
    }
    if (g_z2p.root_len) {  // §cg の置き場を指す fd の fstatfs を cgroup2 に見せる・§selx (handle_path)。⚠ 上の表は 96 個の上限ちょうどなので別のフィルタで
        // dup・dup3: 覚えたゲストのパス (g_fdg) を新しい番号へ継ぐ (1.1.32。fcntl の F_DUPFD は下の rlimit のフィルタ)
        // fsetxattr・fremovexattr: xattr_host_name の fd 版 (1.2.108)
        static const int fsn[] = { SYS_fstatfs, SYS_fgetxattr, SYS_flistxattr, SYS_fsetxattr, SYS_fremovexattr, SYS_dup, SYS_dup3, SYS_fchdir };  // §cg・§selx・g_fdg・入れないフォルダへの fchdir
        if (z2trap_install_filter(fsn, (int)(sizeof(fsn) / sizeof(fsn[0])), Z2K_TAG) != 0) die("fstatfs のフィルタを入れられない", 0, 0);
    }
    // 名前空間 (§ns): CLONE_NEWUTS・CLONE_NEWIPC・CLONE_NEWNS・CLONE_NEWPID・CLONE_NEWUSER・CLONE_NEWCGROUP を付けた clone・unshare だけ
    // (0x02000000 = CLONE_NEWCGROUP は受けるが何もしない・1.0.279。0x40000000 = CLONE_NEWNET は §vnet・1.0.282)
    // + CLONE_PARENT (0x8000・1.1.32): 子を親の cgroup に足す (z2ns.h の ns_handle・z2k.c の cg_adopt_child)
    static const struct z2trap_argeq nsf[] = { { SYS_clone, 0, 0x7e028000u, 1 }, { SYS_unshare, 0, 0x7e020280u /* + CLONE_FS (fs_thread_mark)・CLONE_NEWTIME */, 1 } };
    if (z2trap_install_argeq(nsf, 2, Z2K_TAG) != 0) die("clone のフィルタを入れられない", 0, 0);
    // RLIMIT_NOFILE (7) の読み書きだけ (§nofile)・プロセスをまたぐ futex の待ち (§robust の rob_futex_wait。フィルタを増やさないよう同じものに)
    static const struct z2trap_argeq nofile[] = { { SYS_prlimit64, 1, 7, 0 }, { SYS_getrlimit, 0, 7, 0 }, { SYS_setrlimit, 0, 7, 0 },
                                                  { SYS_futex, 1, 0, 0 }, { SYS_futex, 1, 9, 0 }, { SYS_futex, 1, 265, 0 },
                                                  { SYS_futex, 1, 6, 0 }, { SYS_futex, 1, 8, 0 }, { SYS_futex, 1, 13, 0 }, { SYS_futex, 1, 269, 0 },  // 共有の PI の lock (§robust・1.0.333)
                                                  // 名前空間の外からの tkill・tgkill・rt_tgsigqueueinfo の init の守り (1.1.1。SIGHUP・SIGINT・SIGQUIT・SIGTERM だけ:
                                                  // 全部捕まえると Go の SIGURG の横取り (tgkill) が毎回処理役を通る)。root の見せかけのときだけ (kill と同じ)
                                                  { SYS_tkill, 1, 1, 0 }, { SYS_tkill, 1, 2, 0 }, { SYS_tkill, 1, 3, 0 }, { SYS_tkill, 1, 15, 0 },
                                                  { SYS_tgkill, 2, 1, 0 }, { SYS_tgkill, 2, 2, 0 }, { SYS_tgkill, 2, 3, 0 }, { SYS_tgkill, 2, 15, 0 }, { SYS_rt_tgsigqueueinfo, 2, 15, 0 } };
    // fcntl の F_DUPFD (0)・F_DUPFD_CLOEXEC (1030) も rootfs のときだけ (g_fdg を継ぐ・1.1.32。フィルタを増やさないよう同じものに)
    struct z2trap_argeq nfz[24];
    int nn = 0;
    for (int i = 0; i < 10; i++) nfz[nn++] = nofile[i];
    if (g_z2p.root_len) { nfz[nn++] = (struct z2trap_argeq){ SYS_fcntl, 1, 0, 0 }; nfz[nn++] = (struct z2trap_argeq){ SYS_fcntl, 1, 1030, 0 }; }
    if (g_fakeroot) for (int i = 10; i < 19; i++) nfz[nn++] = nofile[i];
    if (z2trap_install_argeq(nfz, nn, Z2K_TAG) != 0) die("rlimit のフィルタを入れられない", 0, 0);
    if (g_fakeroot) {  // ほかの上限を上げる prlimit64 (新しい値を渡したとき。rlimit_raise)。glibc の setrlimit も prlimit64
        static const int setlim[] = { SYS_prlimit64 };
        if (z2trap_install_nonnull(setlim, 1, 2, Z2K_TAG) != 0) die("prlimit のフィルタを入れられない", 0, 0);
    }
    // AF_UNIX の DGRAM の宛先・送り主 (§sock): sendto の宛先・recvfrom の送り主を渡したときだけ捕まえる
    if (g_z2p.root_len) {
        static const int named[] = { SYS_sendto, SYS_recvfrom };
        if (z2trap_install_nonnull(named, 2, 4, Z2K_TAG) != 0) die("sendto のフィルタを入れられない", 0, 0);
        // 名前空間から戻った後に別スレッドで行う内蔵 DNS の IPv4 IP_PKTINFO の設定。
        static const uint32_t pktinfo[] = { VN_IP_PKTINFO };
        if (z2trap_install_argtrap_when(SYS_setsockopt, 2, pktinfo, 1, 1, 0 /* IPPROTO_IP */, Z2K_TAG) != 0)
            die("IP_PKTINFO のフィルタを入れられない", 0, 0);
    }
    // glibc 2.42 以降の tcgetattr / tcsetattr は termios2 の ioctl (TCGETS2 など) を使うが、Android は
    // pty へのそれを拒否する (EACCES)。isatty が失敗して bash や zsh が対話にならない (プロンプトが出ない)。
    // z2root と同じく古い番号 (TCGETS など) に替えて呼ぶ。この 4 つの要求だけ捕まえる
    static const uint32_t tc2[] = { 0x802c542a, 0x402c542b, 0x402c542c, 0x402c542d };
    if (z2trap_install_argtrap(SYS_ioctl, 1, tc2, 4, Z2K_TAG) != 0) die("ioctl のフィルタを入れられない", 0, 0);
}

// ---- ELF の読み込み ----------------------------------------------------------------------

struct img { unsigned long base, entry, phdr, phent, phnum; char interp[512]; };

static long xpread(int fd, void *buf, size_t n, long off) { return sc(SYS_pread64, fd, (long)buf, (long)n, off, 0, 0); }

// PT_PHDR が無いプログラムの、プログラムヘッダーの番地 (base を足す前)。e_phoff を含む LOAD の区切りから出す。
// ページの境目からの推測 (lo + e_phoff) は、最初の区切りがページの境目から始まらないとずれる (16KB の機種で起きやすい)
static unsigned long phdr_from_load(const Elf64_Ehdr *eh, const Elf64_Phdr *ph) {
    for (int i = 0; i < eh->e_phnum; i++)
        if (ph[i].p_type == PT_LOAD && eh->e_phoff >= ph[i].p_offset && eh->e_phoff < ph[i].p_offset + ph[i].p_filesz)
            return ph[i].p_vaddr + (eh->e_phoff - ph[i].p_offset);
    return 0;  // どの区切りにも入っていない: 番地を知らせられない (ld.so は AT_PHDR 0 を読めない)
}

static int seg_prot(const Elf64_Phdr *p) {
    return ((p->p_flags & PF_R) ? PROT_READ : 0) | ((p->p_flags & PF_W) ? PROT_WRITE : 0) |
           ((p->p_flags & PF_X) ? PROT_EXEC : 0);
}

// load_img の予備の道: ファイルを写さず、匿名のメモリに読み込んで並べる。ページの権限は、そのページに
// かかる区切りの権限を合わせたもの (同じページに 2 つの区切りが入るため)。ファイルと共有しないので
// その分メモリを使うが、こうなるのは 16KB の機種で 4KB 区切りのプログラムを起こすときだけ
static int load_img_copy(long fd, const Elf64_Ehdr *eh, const Elf64_Phdr *ph, unsigned long lo, unsigned long hi,
                         unsigned long pmask, struct img *out) {
    lo &= ~pmask;
    unsigned long span = ((hi + pmask) & ~pmask) - lo, base = 0;
    long m;
    if (eh->e_type == ET_DYN) m = sc(SYS_mmap, 0, (long)span, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    else m = sc(SYS_mmap, (long)lo, (long)span, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_FIXED | MAP_ANONYMOUS, -1, 0);
    if (m < 0 && m > -4096) return (int)m;
    if (eh->e_type == ET_DYN) base = (unsigned long)m - lo;
    for (int i = 0; i < eh->e_phnum; i++) {
        if (ph[i].p_type != PT_LOAD || !ph[i].p_filesz) continue;
        char *dst = (char *)(base + ph[i].p_vaddr);
        for (unsigned long done = 0; done < ph[i].p_filesz;) {
            long n = xpread((int)fd, dst + done, ph[i].p_filesz - done, (long)(ph[i].p_offset + done));
            if (n <= 0) return n < 0 ? (int)n : -ENOEXEC;
            done += (unsigned long)n;
        }
    }
    // 区切りごとに権限を付ける。前の区切りと同じページに入るのは先頭の 1 ページだけなので (番地の順に並ぶ)、
    // そのページにかかる前の区切り **全部** の権限を足す。⚠ 直前の 1 つだけを見ると、1 ページに 4 つ以上入る
    // 小さなプログラムで実行の権限が消え、起動した直後に SIGSEGV になっていた (1.2.45)
    for (int i = 0; i < eh->e_phnum; i++) {
        if (ph[i].p_type != PT_LOAD) continue;
        int prot = seg_prot(&ph[i]), first = prot;
        unsigned long start = (base + ph[i].p_vaddr) & ~pmask;
        unsigned long end = (base + ph[i].p_vaddr + ph[i].p_memsz + pmask) & ~pmask;
        for (int j = 0; j < i; j++)
            if (ph[j].p_type == PT_LOAD && base + ph[j].p_vaddr + ph[j].p_memsz > start) first |= seg_prot(&ph[j]);
        sc(SYS_mprotect, (long)start, (long)(end - start), prot, 0, 0, 0);
        if (first != prot) sc(SYS_mprotect, (long)start, (long)(pmask + 1), first, 0, 0, 0);
    }
    unsigned long phdr_va = 0;
    for (int i = 0; i < eh->e_phnum; i++) if (ph[i].p_type == PT_PHDR) phdr_va = ph[i].p_vaddr;
    out->base = base;
    out->entry = base + eh->e_entry;
    if (!phdr_va) phdr_va = phdr_from_load(eh, ph);
    out->phdr = phdr_va ? base + phdr_va : 0;
    out->phent = eh->e_phentsize;
    out->phnum = eh->e_phnum;
    return 0;
}

static int load_img(const char *path, struct img *out, unsigned long pagesz) {
    long fd = open_exec(path);
    if (fd < 0) return (int)fd;
    Elf64_Ehdr eh;
    if (xpread((int)fd, &eh, sizeof(eh), 0) != (long)sizeof(eh) || memcmp(eh.e_ident, ELFMAG, SELFMAG) != 0 ||
        eh.e_machine != Z2_EM_MACHINE || eh.e_phnum > 64) {
        sc(SYS_close, fd, 0, 0, 0, 0, 0);
        return -ENOEXEC;
    }
    Elf64_Phdr ph[64];
    if (xpread((int)fd, ph, sizeof(Elf64_Phdr) * eh.e_phnum, (long)eh.e_phoff) != (long)(sizeof(Elf64_Phdr) * eh.e_phnum)) {
        sc(SYS_close, fd, 0, 0, 0, 0, 0);
        return -ENOEXEC;
    }
    unsigned long pmask = pagesz - 1, lo = ~0ul, hi = 0, phdr_va = 0;
    out->interp[0] = 0;
    for (int i = 0; i < eh.e_phnum; i++) {
        if (ph[i].p_type == PT_LOAD) {
            if (ph[i].p_vaddr < lo) lo = ph[i].p_vaddr;
            if (ph[i].p_vaddr + ph[i].p_memsz > hi) hi = ph[i].p_vaddr + ph[i].p_memsz;
        } else if (ph[i].p_type == PT_PHDR) {
            phdr_va = ph[i].p_vaddr;
        } else if (ph[i].p_type == PT_INTERP && ph[i].p_filesz < sizeof(out->interp)) {
            xpread((int)fd, out->interp, ph[i].p_filesz, (long)ph[i].p_offset);
            out->interp[ph[i].p_filesz] = 0;
        }
    }
    if (lo == ~0ul) { sc(SYS_close, fd, 0, 0, 0, 0, 0); return -ENOEXEC; }
    // 16KB ページの機種で、4KB ずつにしか区切られていないプログラム: ファイルの位置と番地のずれが
    // ページの大きさの倍数でない、または隣の区切りと同じページに入ると、ファイルをそのまま写せない
    // (中身がずれる・後から写した方が前のページを上書きする)。そのときは load_img_copy で読み込んで並べる
    {
        unsigned long prev_end = 0;
        for (int i = 0; i < eh.e_phnum; i++) {
            if (ph[i].p_type != PT_LOAD) continue;
            if (((ph[i].p_vaddr - ph[i].p_offset) & pmask) || (prev_end && (ph[i].p_vaddr & ~pmask) < prev_end)) {
                int r = load_img_copy(fd, &eh, ph, lo, hi, pmask, out);
                sc(SYS_close, fd, 0, 0, 0, 0, 0);
                return r;
            }
            prev_end = (ph[i].p_vaddr + ph[i].p_memsz + pmask) & ~pmask;
        }
    }
    lo &= ~pmask;
    unsigned long span = ((hi + pmask) & ~pmask) - lo, base = 0;
    if (eh.e_type == ET_DYN) {
        long resv = sc(SYS_mmap, 0, (long)span, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
        if (resv < 0 && resv > -4096) { sc(SYS_close, fd, 0, 0, 0, 0, 0); return (int)resv; }
        base = (unsigned long)resv - lo;
    }
    for (int i = 0; i < eh.e_phnum; i++) {
        if (ph[i].p_type != PT_LOAD) continue;
        int prot = ((ph[i].p_flags & PF_R) ? PROT_READ : 0) | ((ph[i].p_flags & PF_W) ? PROT_WRITE : 0) |
                   ((ph[i].p_flags & PF_X) ? PROT_EXEC : 0);
        unsigned long va = base + ph[i].p_vaddr;
        unsigned long start = va & ~pmask;
        unsigned long file_end = va + ph[i].p_filesz;
        unsigned long mem_end = (va + ph[i].p_memsz + pmask) & ~pmask;
        unsigned long off = ph[i].p_offset & ~pmask;
        if (ph[i].p_filesz) {
            // ファイルをそのまま写す (アプリのデータ領域のファイルも PROT_EXEC で写せることを確認済み)
            unsigned long map_len = ((file_end + pmask) & ~pmask) - start;
            long m = sc(SYS_mmap, (long)start, (long)map_len, prot | PROT_WRITE, MAP_PRIVATE | MAP_FIXED, fd, (long)off);
            if (m < 0 && m > -4096) { sc(SYS_close, fd, 0, 0, 0, 0, 0); return (int)m; }
        }
        // bss: ファイルの終わりからページの終わりまでを 0 に、残りのページは匿名で
        unsigned long file_page_end = (file_end + pmask) & ~pmask;
        if (ph[i].p_memsz > ph[i].p_filesz) {
            if (ph[i].p_filesz) memset((void *)file_end, 0, file_page_end - file_end);
            unsigned long anon_start = ph[i].p_filesz ? file_page_end : start;
            if (mem_end > anon_start) {
                long m = sc(SYS_mmap, (long)anon_start, (long)(mem_end - anon_start), prot | PROT_WRITE,
                            MAP_PRIVATE | MAP_FIXED | MAP_ANONYMOUS, -1, 0);
                if (m < 0 && m > -4096) { sc(SYS_close, fd, 0, 0, 0, 0, 0); return (int)m; }
            }
        }
        sc(SYS_mprotect, (long)start, (long)(mem_end - start), prot, 0, 0, 0);
    }
    sc(SYS_close, fd, 0, 0, 0, 0, 0);
    out->base = base;
    out->entry = base + eh.e_entry;
    if (!phdr_va) phdr_va = phdr_from_load(&eh, ph);  // PT_PHDR が無ければ e_phoff を含む LOAD の区切りから
    out->phdr = phdr_va ? base + phdr_va : 0;
    out->phent = eh.e_phentsize;
    out->phnum = eh.e_phnum;
    return 0;
}

// PATH から探す (最初の起動だけ。exec の肩代わりでは呼んだ側が解決済みのパスを渡す)
static const char *find_in_path(const char *name, char *const *envp, char *buf, size_t cap) {
    for (const char *p = name; *p; p++) if (*p == '/') return name;
    const char *path = "/usr/local/bin:/usr/bin:/bin";
    for (long i = 0; envp[i]; i++) if (startswith(envp[i], "PATH=")) path = envp[i] + 5;
    size_t nl = strlen(name);
    for (const char *p = path; *p;) {
        const char *q = p;
        while (*q && *q != ':') q++;
        size_t dl = (size_t)(q - p);
        if (dl + 1 + nl + 1 < cap) {
            memcpy(buf, p, dl); buf[dl] = '/'; memcpy(buf + dl + 1, name, nl + 1);
            char host[Z2P_MAX];
            if (to_host(buf, 1, host) == 0 && sc(SYS_faccessat, AT_FDCWD, (long)host, 1 /* X_OK */, 0, 0, 0) == 0) return buf;
        }
        p = *q ? q + 1 : q;
    }
    return name;
}

// ---- 起動 --------------------------------------------------------------------------------

__attribute__((noreturn, used)) void z2k_main(long *sp) {
    long argc = sp[0];
    char **argv = (char **)(sp + 1);
    char **envp = argv + argc + 1;
    long envc = 0;
    while (envp[envc]) envc++;
    Elf64_auxv_t *auxv = (Elf64_auxv_t *)(envp + envc + 1);

    install_handler();  // ⚠ これより前に、捕まる syscall を呼ばない
    g_real_uid = sc(SYS_getuid, 0, 0, 0, 0, 0, 0);
    g_real_gid = sc(SYS_getgid, 0, 0, 0, 0, 0, 0);

    unsigned long pagesz = 4096;
    for (Elf64_auxv_t *a = auxv; a->a_type != AT_NULL; a++) if (a->a_type == AT_PAGESZ) pagesz = a->a_un.a_val;
    g_ipc_pagesz = pagesz;

    long sl = sc(SYS_readlinkat, AT_FDCWD, (long)"/proc/self/exe", (long)g_self, sizeof(g_self) - 1, 0, 0);
    if (sl <= 0) die("自分のパスが分からない", 0, sl);
    g_self[sl] = 0;

    int ai = 1;
    const char *prog;
    if (argc >= 7 && startswith(argv[1], "--reexec=")) {
        // 起動し直し: フィルタは exec を越えて残っているので入れ直さない
        const char *fl = argv[1] + 9;
        for (const char *p = fl; *p && *p != ':'; p++) { if (*p == 'e') g_emu_ppid = 1; if (*p == 'd') g_debug = 1; if (*p == 'f') g_fakeroot = 1; if (*p == 'l') g_l2s = 1; if (*p == 'n') g_nl_on = 1; if (*p == 'F') g_fuse_on = 1; if (*p == 'u') g_fuse_carry = 1; if (*p == 'U') g_uts_carry = 1; if (*p == 'N') g_net_carry = 1; if (*p == 'I') g_ipcns_carry = 1; if (*p == 'M') g_mnt_carry = 1; if (*p == 'P') g_mnt_private = 1; if (*p == 'X') g_pid_carry = 1; if (*p == 'Y') g_pidc_carry = 1; }
        size_t n = 0;
        for (const char *p = fl; *p && *p != ':' && n + 1 < sizeof(g_flags); p++) {
            if (*p == 'C') { g_cg_freeze_filter = 1; continue; }
            if (*p == 'A') g_no_faccessat2 = 1;
            if (*p != 'u' && *p != 'U' && *p != 'N' && *p != 'I' && *p != 'M' && *p != 'P' && *p != 'X' && *p != 'Y')
                g_flags[n++] = *p;  // 名前空間や FUSE の引き継ぎは起動ごとに組み直す
        }
        g_flags[n] = 0;
        for (const char *p = fl; *p; p++) if (*p == ':') { nofile_from_arg(p + 1); break; }  // §nofile
        uts_carry_in();  // UTS・IPC・pid・net の名前空間 (§ns・§vnet)
        netns_carry_in();
        ipcns_carry_in();
        pid_carry_in();
        if (g_fuse_carry) fz_carry_in();  // exec をまたいだ FUSE の fd の表
        if (!streq(argv[2], "-")) {
            size_t rl = strlen(argv[2]);
            if (rl >= Z2P_MAX) die("rootfs のパスが長すぎる", 0, 0);
            memcpy(g_z2p.root, argv[2], rl + 1); g_z2p.root_len = rl;
        }
        if (!streq(argv[3], "-")) {  // 最初の rootfs (Z2ROOT_ROOTFS= の空の値で戻る先)
            size_t dl = strlen(argv[3]);
            if (dl >= Z2P_MAX) die("rootfs のパスが長すぎる", 0, 0);
            memcpy(g_default_root, argv[3], dl + 1);
        }
        if (!streq(argv[4], "-")) cred_from_arg(argv[4]);  // 見かけの uid・gid
        long nb = 0;
        for (const char *q = argv[5]; *q >= '0' && *q <= '9'; q++) nb = nb * 10 + (*q - '0');
        if (argc < 7 + nb * 3) die("起動し直しの引数が足りない", 0, 0);
        for (long i = 0; i < nb; i++) {
            int fl = argv[8 + i * 3][0] - '0';
            if (fl < 0 || fl > 7) fl = 0;
            if (z2p_add_bind_m(argv[6 + i * 3], argv[7 + i * 3], fl & 1, 1, (fl & 4) != 0) == 0)
                g_z2p.binds[g_z2p.nbinds - 1].ro = (fl & 2) != 0;
        }
        mnt_carry_in();  // mount の名前空間 (§ns): 共有の表があれば、起動引数の表よりそちらが正しい
        prog = argv[6 + nb * 3];
        ai = (int)(7 + nb * 3);  // ここからが対象の argv (先頭 = 対象の argv[0])
    } else {
        const char *trap = 0;
        static char bindspec[Z2P_MAX + 16];
        while (ai < argc && argv[ai][0] == '-') {
            // z2root と同じ起動引数 (-0 / -r / -b / -w / --link2symlink / --kill-on-exit / --wait-tracees)
            // も受け付ける。アプリは起動するファイルを替えるだけで z2k を使える
            if (streq(argv[ai], "-0")) { g_fakeroot = 1; ai++; continue; }
            if (streq(argv[ai], "--link2symlink")) { g_l2s = 1; ai++; continue; }
            if (streq(argv[ai], "--kill-on-exit") || streq(argv[ai], "--wait-tracees")) { ai++; continue; }
            if ((streq(argv[ai], "-r") || streq(argv[ai], "-b") || streq(argv[ai], "-w")) && ai + 1 < argc) {
                char opt = argv[ai][1];
                const char *v = argv[ai + 1];
                size_t vl = strlen(v);
                if (vl >= Z2P_MAX) die("引数が長すぎる", v, 0);
                if (opt == 'r') { memcpy(bindspec, "--root=", 7); memcpy(bindspec + 7, v, vl + 1); argv[ai + 1] = bindspec; }
                else if (opt == 'b') { memcpy(bindspec, "--bind=", 7); memcpy(bindspec + 7, v, vl + 1); argv[ai + 1] = bindspec; }
                else { static char wd[Z2P_MAX]; memcpy(wd, v, vl + 1); g_initial_cwd = wd; ai += 2; continue; }
                ai++;  // 下で --root= / --bind= として読む
            }
            if (argv[ai][1] != '-') die("知らない指定", argv[ai], 0);
            if (streq(argv[ai], "--emu-ppid")) g_emu_ppid = 1;
            else if (streq(argv[ai], "--debug")) g_debug = 1;
            else if (streq(argv[ai], "--fakeroot")) g_fakeroot = 1;
            else if (streq(argv[ai], "--link2symlink")) g_l2s = 1;
            else if (startswith(argv[ai], "--bind=")) {
                // --bind=<ホスト>:<ゲスト> (ゲストを省くとホストと同じ場所)
                static char hb[Z2P_MAX];
                const char *v = argv[ai] + 7, *colon = v;
                while (*colon && *colon != ':') colon++;
                size_t hl = (size_t)(colon - v);
                if (hl >= sizeof(hb)) die("--bind が長すぎる", v, 0);
                memcpy(hb, v, hl); hb[hl] = 0;
                if (z2p_add_bind(hb, *colon ? colon + 1 : hb, 0) != 0) die("--bind=<ホスト>:<ゲスト> は絶対パスで", v, 0);
            }
            else if (startswith(argv[ai], "--trap=")) trap = argv[ai] + 7;
            else if (startswith(argv[ai], "--root=")) {
                const char *rt = argv[ai] + 7;
                size_t rl = strlen(rt);
                while (rl > 1 && rt[rl - 1] == '/') rl--;
                if (rt[0] != '/' || rl >= Z2P_MAX) die("--root= には絶対パスを", rt, 0);
                memcpy(g_z2p.root, rt, rl); g_z2p.root[rl] = 0; g_z2p.root_len = rl;
            }
            else die("知らない指定", argv[ai], 0);
            ai++;
        }
        if (ai >= argc) die("使い方: z2k [--root=<rootfs>] [--bind=<ホスト>:<ゲスト>]... [--fakeroot] [--emu-ppid] [--trap=名前,...] [--debug] <プログラム> [引数...]", 0, 0);
        if (g_z2p.root_len) {
            // rootfs をカーネルが返す形に直してから、作業フォルダと比べる (z2p_canon)
            z2p_canon(g_z2p.root, sizeof(g_z2p.root));
            g_z2p.root_len = strlen(g_z2p.root);
            memcpy(g_default_root, g_z2p.root, g_z2p.root_len + 1);
            // 作業フォルダが rootfs の外なら、rootfs の / へ移る (chroot と同じ)
            char cw[Z2P_MAX];
            long cl = sc(SYS_getcwd, (long)cw, sizeof(cw), 0, 0, 0, 0);
            size_t rl = g_z2p.root_len;
            if (cl < 0 || !(strlen(cw) >= rl && !memcmp(cw, g_z2p.root, rl) && (cw[rl] == 0 || cw[rl] == '/')))
                if (sc(SYS_chdir, (long)g_z2p.root, 0, 0, 0, 0, 0) < 0) die("rootfs に入れない", g_z2p.root, 0);
        }
        if (g_initial_cwd) {
            char wh[Z2P_MAX];
            if (to_host(g_initial_cwd, 1, wh) == 0) sc(SYS_chdir, (long)wh, 0, 0, 0, 0, 0);  // 無ければ今の場所のまま (z2root と同じ)
        }
        { int k = 0; if (g_emu_ppid) g_flags[k++] = 'e'; if (g_debug) g_flags[k++] = 'd'; if (g_fakeroot) g_flags[k++] = 'f'; if (g_l2s) g_flags[k++] = 'l'; g_flags[k] = 0; }
        if (g_z2p.root_len) {
            // 既定のバインドは、利用者の --bind より後に足す (同じゲストのパスなら利用者の指定が勝つ)
            struct z2p_bind user[Z2P_MAX_BINDS];
            int nu = g_z2p.nbinds;
            memcpy(user, g_z2p.binds, sizeof(user[0]) * (size_t)nu);
            g_z2p.nbinds = 0;
            z2p_default_binds();
            for (int i = 0; i < nu; i++) z2p_add_bind(user[i].host, user[i].guest, user[i].raw);
            z2p_canon_all();
            cg_init();     // /sys/fs/cgroup の見せかけ (§cg)。mount の表に入るよう、最初の名前空間を作る前に
            mntns_init();  // 最初の mount の名前空間 (§ns。シェルからの mount --bind などを仲間で共有する)
        }
        static char found[4096];
        prog = find_in_path(argv[ai], envp, found, sizeof(found));
        if (sc(439 /* faccessat2 */, AT_FDCWD, (long)"/", 0 /* F_OK */, 0, 0, 0) == -ENOSYS) {
            g_no_faccessat2 = 1;
            size_t k = strlen(g_flags);
            g_flags[k] = 'A'; g_flags[k + 1] = 0;  // 同じ実行環境の子へ引き継ぐ
        }
        install_filter(trap);
    }

    trace_open(envp);  // Z2K_TRACE= (z2k 自身の記録)
    for (long i = 0; envp[i]; i++)
        if (streq(envp[i], "Z2K_OWNERS=1")) g_owner_meta = 1;
    crash_open(envp);  // Z2K_CRASHLOG= (落ちたときの記録・§crash)

    // 対象の argv。最初の起動では argv[ai] がそのまま argv[0]
    char **cargv = argv + ai;
    long cargc = argc - ai;

    // #! のスクリプト: [インタプリタ, (引数), スクリプト, 元の argv[1..]] に組み直す
    static char line[256];
    static char *sargv[4096];
    const char *load_path = prog;
    static char prog_host[Z2P_MAX];
    long prog_xfd = -1, load_xfd = -1;  // FUSE の中のプログラム・インタプリタを写した memfd (読み込んだら閉じる)
    {
        long te = fz_exec_file(prog, prog_host, &prog_xfd);
        if (te == 0) te = to_host(prog, 1, prog_host);
        if (te < 0) die("パスを読み替えられない", prog, te);
        long fd = open_exec(prog_host);
        if (fd < 0) die("開けない", prog, fd);
        long n = xpread((int)fd, line, sizeof(line) - 1, 0);
        sc(SYS_close, fd, 0, 0, 0, 0, 0);
        if (n >= 2 && line[0] == '#' && line[1] == '!') {
            line[n] = 0;
            char *p = line + 2;
            while (*p == ' ' || *p == '\t') p++;
            char *interp = p;
            while (*p && *p != ' ' && *p != '\t' && *p != '\n') p++;
            char *iarg = 0;
            if (*p == ' ' || *p == '\t') {
                *p++ = 0;
                while (*p == ' ' || *p == '\t') p++;
                if (*p && *p != '\n') { iarg = p; while (*p && *p != '\n') p++; while (p > iarg && (p[-1] == ' ' || p[-1] == '\t')) p--; }
            }
            *p = 0;
            long k = 0;
            sargv[k++] = interp;
            if (iarg && *iarg) sargv[k++] = iarg;
            sargv[k++] = (char *)prog;
            for (long i = 1; i < cargc && k < 4095; i++) sargv[k++] = cargv[i];
            sargv[k] = 0;
            cargv = sargv;
            cargc = k;
            load_path = interp;
        }
    }

    static char load_host[Z2P_MAX];
    if (load_path == prog) {  // スクリプトでない: 同じもの
        memcpy(load_host, prog_host, strlen(prog_host) + 1);
    } else {
        long te = fz_exec_file(load_path, load_host, &load_xfd);
        if (te == 0) te = to_host(load_path, 1, load_host);
        if (te < 0) die("パスを読み替えられない", load_path, te);
    }

    // プロセスの名前の元 (QEMU を挟んでも、動かすプログラムの名前にする。binfmt_misc と同じ)。fexecve の memfd は argv[0] から
    static char quiet_log[] = "BOX64_LOG=0", quiet_banner[] = "BOX64_NOBANNER=1";
    char *defaults[2];
    long ndefaults = 0;
    const char *comm_path = load_path, *comm_fd = 0;
    // §foreign 別の CPU の ELF: [box64, プログラム, argv[1..]] または [qemu-<CPU>, -0, argv[0], プログラム, argv[1..]] に組み直す
    // (スクリプトのインタプリタが別の CPU のときもここ。最初の起動・execve・fexecve の memfd も同じ道)
    {
        static char emu_g[Z2P_MAX], emu_h[Z2P_MAX];
        static char *eargv[4096];
        long fe = foreign_emu(load_host, emu_g, emu_h, load_path, cargc ? cargv[0] : 0, envp);
        if (fe < 0) die("この CPU の ELF ではなく、対応する変換プログラムも無い", load_path, fe);
        if (fe > 0) {
            long k = 0;
            eargv[k++] = emu_g;
            comm_fd = cargc > 0 ? cargv[0] : load_path;
            if (fe == EMU_QEMU) {
                eargv[k++] = (char *)"-0";
                eargv[k++] = (char *)comm_fd;
            } else if (fe == EMU_BOX64) {
                // tty でも起動ログを抑える。明示された設定は個別に尊重する。
                int log_set = 0, banner_set = 0;
                for (long i = 0; i < envc; i++) {
                    if (startswith(envp[i], "BOX64_LOG=")) log_set = 1;
                    if (startswith(envp[i], "BOX64_NOBANNER=")) banner_set = 1;
                }
                if (!log_set) defaults[ndefaults++] = quiet_log;
                if (!banner_set) defaults[ndefaults++] = quiet_banner;
            }
            eargv[k++] = (char *)load_path;
            for (long i = 1; i < cargc && k < 4095; i++) eargv[k++] = cargv[i];
            eargv[k] = 0;
            cargv = eargv;
            cargc = k;
            if (load_xfd >= 0) { sc(SYS_close, load_xfd, 0, 0, 0, 0, 0); load_xfd = -1; }  // QEMU が自分で開く
            load_path = emu_g;
            memcpy(load_host, emu_h, strlen(emu_h) + 1);
        }
    }

    // /proc/self/exe の答え: 実際に読み込むファイル (スクリプトならインタプリタ) の絶対パス
    if (g_z2p.root_len) {
        // rootfs のときは、リンクをたどって正規化したゲストのパス
        char hb[Z2P_MAX], base[Z2P_MAX];
        if (load_path[0] == '/' || z2p_guest_cwd(base) < 0) { base[0] = '/'; base[1] = 0; }
        if (z2p_resolve(base, load_path, 1, hb, g_prog) < 0) { size_t n = strlen(load_path); memcpy(g_prog, load_path, n + 1); }
    } else if (load_path[0] == '/') {
        size_t n = strlen(load_path);
        if (n >= sizeof(g_prog)) n = sizeof(g_prog) - 1;
        memcpy(g_prog, load_path, n); g_prog[n] = 0;
    } else {
        long cl = sc(SYS_getcwd, (long)g_prog, sizeof(g_prog), 0, 0, 0, 0);
        size_t c = cl > 0 ? strlen(g_prog) : 0, n = strlen(load_path);
        if (c + 1 + n < sizeof(g_prog)) { g_prog[c] = '/'; memcpy(g_prog + c + 1, load_path, n + 1); }
    }

    // fexecve で来た memfd (EXEC_FD): /proc/self/exe を開けるよう開いたまま残し、次の exec では閉じる
    if (streq(g_prog, "/proc/self/fd/" EXEC_FD_STR)) sc(SYS_fcntl, EXEC_FD, 2 /* F_SETFD */, 1 /* FD_CLOEXEC */, 0, 0, 0);
    // カーネルの /proc/self/exe はシンボリックリンクをたどった実体を指す。同じにする
    // (Java などは自分の場所から同梱のライブラリを探す。リンクの場所のままだと見つからない)
    if (!g_z2p.root_len) {
        long pfd = sc(SYS_openat, AT_FDCWD, (long)g_prog, O_PATH | O_CLOEXEC, 0, 0, 0);
        if (pfd >= 0) {
            static char lnk[32], real[4096];
            memcpy(lnk, "/proc/self/fd/", 14);
            int i = 14; char d[12]; int k = 0; long v = pfd;
            do { d[k++] = (char)('0' + v % 10); v /= 10; } while (v);
            while (k) lnk[i++] = d[--k];
            lnk[i] = 0;
            long rl = sc(SYS_readlinkat, AT_FDCWD, (long)lnk, (long)real, sizeof(real) - 1, 0, 0);
            sc(SYS_close, pfd, 0, 0, 0, 0, 0);
            if (rl > 0 && real[0] == '/') { real[rl] = 0; memcpy(g_prog, real, (size_t)rl + 1); }
        }
    }

    struct img prog_img, interp_img;
    int e = load_img(load_host, &prog_img, pagesz);
    if (e < 0) die("読み込めない", load_path, e);
    if (prog_xfd >= 0) sc(SYS_close, prog_xfd, 0, 0, 0, 0, 0);
    if (load_xfd >= 0) sc(SYS_close, load_xfd, 0, 0, 0, 0, 0);
    unsigned long entry = prog_img.entry, interp_base = 0;
    if (prog_img.interp[0]) {
        static char interp_host[Z2P_MAX];
        long te = to_host(prog_img.interp, 1, interp_host);
        if (te < 0) die("ld.so のパスを読み替えられない", prog_img.interp, te);
        e = load_img(interp_host, &interp_img, pagesz);
        if (e < 0) die("ld.so を読み込めない", prog_img.interp, e);
        entry = interp_img.entry;
        interp_base = interp_img.base;
    }

    // ps・pkill・/proc に、z2k ではなく動いているプログラムを見せる。
    //  - 名前 (comm): プログラムのファイル名に (exec し直すので、何もしないと全部 libz2k.so になる)
    //  - コマンドライン: 引数の文字列が置かれている場所を、プログラムの引数で書き直す
    //    (--reexec=… やバインドの一覧が /proc/<pid>/cmdline に見えないように)
    {
        static char execfn[Z2P_MAX];
        size_t el = strlen(load_path);
        if (el >= sizeof(execfn)) el = sizeof(execfn) - 1;
        memcpy(execfn, load_path, el); execfn[el] = 0;
        load_path = execfn;  // AT_EXECFN が書き直す場所を指さないように
        // ⚠ 名前は exec に渡されたパスの最後の部分 (本物と同じ。1.1.11)。g_prog (リンクをたどり終えたもの・/proc/self/exe の答え) で
        //   作ると、Alpine の busybox のリンク (sleep・cat など) が全部 busybox になった (z2root は 0.8.113 で argv0 の名前に)。
        //   fexecve (/proc/self/fd/<番号>) のときは名前が分からないので g_prog から
        const char *nm = !startswith(comm_path, "/proc/self/fd/") ? comm_path : comm_fd ? comm_fd : g_prog;
        const char *base = nm;
        for (const char *q = nm; *q; q++) if (*q == '/') base = q + 1;
        char comm[16];
        size_t cl = strlen(base);
        if (cl > 15) cl = 15;
        memcpy(comm, base, cl); comm[cl] = 0;
        sc(SYS_prctl, 15 /* PR_SET_NAME */, (long)comm, 0, 0, 0, 0);

        char *area = argv[0], *area_end = argv[argc - 1] + strlen(argv[argc - 1]) + 1;
        size_t need = 0;
        for (long i = 0; i < cargc; i++) need += strlen(cargv[i]) + 1;
        static char tmp[65536];
        static char *moved[4096];
        if (need <= (size_t)(area_end - area) && need <= sizeof(tmp) && cargc < 4096) {
            size_t off = 0;
            for (long i = 0; i < cargc; i++) { size_t n = strlen(cargv[i]) + 1; memcpy(tmp + off, cargv[i], n); off += n; }
            memcpy(area, tmp, need);
            memset(area + need, 0, (size_t)(area_end - area) - need);
            off = 0;
            for (long i = 0; i < cargc; i++) { moved[i] = area + off; off += strlen(area + off) + 1; }
            moved[cargc] = 0;
            cargv = moved;
            g_cmd_argc = cargc;  // /proc/self/cmdline の末尾の埋めた分を落とすため
        }
    }

    // 初期スタックを今のスタックの下に組む: argc, argv..., 0, envp..., 0, auxv..., AT_NULL
    long nauxv = 0;
    while (auxv[nauxv].a_type != AT_NULL) nauxv++;
    long words = 1 + (cargc + 1) + (envc + ndefaults + 1) + (nauxv + 1) * 2;
    // ⚠ スタックは最初から全部確保した匿名メモリに置く ([stack] の自動伸長に頼らない)。
    //   処理役は 30KB ほど使うので、起動直後の浅いスタックからいきなり遠く下を触る。この端末の
    //   カーネルは sp から遠い下方の書き込みで [stack] を伸ばさずメモリ違反にする (z2root も同じ対策)。
    unsigned long stack_size = 8ul << 20;
    long stk = sc(SYS_mmap, 0, (long)stack_size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS | 0x20000 /* MAP_STACK */, -1, 0);
    if (stk < 0 && stk > -4096) die("スタックを確保できない", 0, stk);
    unsigned long top = (unsigned long)stk + stack_size - 256;
    unsigned long *nsp = (unsigned long *)((top - (unsigned long)words * 8) & ~15ul);
    unsigned long *w = nsp;
    *w++ = (unsigned long)cargc;
    for (long i = 0; i < cargc; i++) *w++ = (unsigned long)cargv[i];
    *w++ = 0;
    for (long i = 0; i < envc; i++) *w++ = (unsigned long)envp[i];
    for (long i = 0; i < ndefaults; i++) *w++ = (unsigned long)defaults[i];
    *w++ = 0;
    unsigned long *av = w;
    for (long i = 0; i < nauxv; i++) {
        unsigned long t = auxv[i].a_type, v = auxv[i].a_un.a_val;
        switch (t) {
        case AT_PHDR: v = prog_img.phdr; break;
        case AT_PHENT: v = prog_img.phent; break;
        case AT_PHNUM: v = prog_img.phnum; break;
        case AT_ENTRY: v = prog_img.entry; break;
        case AT_BASE: v = interp_base; break;
        case AT_EXECFN: v = (unsigned long)load_path; break;
        case AT_SECURE: v = 0; break;
        default: break;
        }
        *w++ = t;
        *w++ = v;
    }
    *w++ = AT_NULL;
    *w++ = 0;

    // デバッガ向けに本当の姿を残す (上の g_info)。読み込みが済んだことを z2k_loaded_hook で知らせる
    {
        unsigned long nw = (unsigned long)(nauxv + 1) * 2;
        if (nw > Z2K_INFO_AUXV) nw = Z2K_INFO_AUXV;
        memcpy(g_info.auxv, av, nw * 8);
        g_info.nauxv = nw;
        size_t pl = strlen(g_prog);
        if (pl >= sizeof(g_info.prog)) pl = sizeof(g_info.prog) - 1;
        memcpy(g_info.prog, g_prog, pl); g_info.prog[pl] = 0;
        g_info.loaded = 1;
        z2k_loaded_hook();
    }

#if defined(__x86_64__)
    // x86_64 の入口の約束: rsp は argc を指し、rdx は終わりに呼ぶ関数 (無ければ 0)
    __asm__ volatile("mov %0, %%rsp\n  xor %%edx, %%edx\n  xor %%ebp, %%ebp\n  jmp *%1\n" : : "r"(nsp), "r"(entry) : "memory", "rdx");
#else
    __asm__ volatile("mov sp, %0\n  mov x0, #0\n  br %1\n" : : "r"(nsp), "r"(entry) : "memory", "x0");
#endif
    __builtin_unreachable();
}

#if defined(__x86_64__)
// カーネルから来たときの rsp は argc を指し、16 の倍数。call で戻り先を積み、ふつうの関数の入口と同じ揃えにする
__asm__(".text\n.globl _start\n_start:\n  xor %ebp, %ebp\n  mov %rsp, %rdi\n  and $-16, %rsp\n  call z2k_main\n  hlt\n");
#else
__asm__(".text\n.globl _start\n_start:\n  mov x0, sp\n  b z2k_main\n");
#endif
