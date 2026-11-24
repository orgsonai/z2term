// z2k — 新エンジンの試作: exec した先でも処理役 (SIGSYS) を続けさせるローダー (aarch64 / Linux)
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

// ---- 状態 ------------------------------------------------------------------------------

static char g_self[4096];          // z2k 自身のパス (起動し直しに使う)
static char g_prog[4096];          // いま動いているプログラムの絶対パス (/proc/self/exe の答え)
static int g_emu_ppid;             // --emu-ppid: getppid に 4242 を返す (exec を越えて続くかの確認用)
static char g_flags[8];            // 起動し直しへ引き継ぐ設定 ("e" = emu-ppid)
static long g_args_buf[8192];      // 起動し直しの argv を組む場所 (exec の瞬間だけ使う)

// ---- 処理役 ------------------------------------------------------------------------------

static int is_self_exe(const char *p) {
    if (streq(p, "/proc/self/exe") || streq(p, "/proc/thread-self/exe")) return 1;
    if (!startswith(p, "/proc/")) return 0;
    long pid = sc(SYS_getpid, 0, 0, 0, 0, 0, 0), v = 0;
    const char *q = p + 6;
    if (*q < '0' || *q > '9') return 0;
    while (*q >= '0' && *q <= '9') v = v * 10 + (*q++ - '0');
    return v == pid && streq(q, "/exe");
}

// 本物の execve が失敗するはずの場合は、起動し直す前に同じ理由を返す。
// (PATH の候補を順に試すプログラムは「無い」と返されて次へ進む。起動し直してから
//  失敗すると、呼んだ側は exec が成功したと思ってそこで終わってしまう)
static long precheck_exec(const char *path) {
    long r = sc(SYS_faccessat, AT_FDCWD, (long)path, 1 /* X_OK */, 0, 0, 0);
    if (r < 0) return r;
    long fd = sc(SYS_openat, AT_FDCWD, (long)path, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    if (fd < 0) return fd;
    unsigned char h[4] = { 0 };
    long n = sc(SYS_pread64, fd, (long)h, 4, 0, 0, 0);
    sc(SYS_close, fd, 0, 0, 0, 0, 0);
    if (n >= 4 && !memcmp(h, ELFMAG, SELFMAG)) return 0;
    if (n >= 2 && h[0] == '#' && h[1] == '!') return 0;
    return -ENOEXEC;  // シェルはこれを見て「スクリプトとして読む」へ進む
}

static long exec_via_self(const char *path, char *const *argv, char *const *envp) {
    if (is_self_exe(path)) path = g_prog;  // 自分自身を exec し直すプログラム向け
    long pre = precheck_exec(path);
    if (pre < 0) return pre;
    // [z2k, --reexec=<flags>, path, argv[0], argv[1], ...]
    static char reexec[24];
    memcpy(reexec, "--reexec=", 9);
    size_t fl = strlen(g_flags);
    memcpy(reexec + 9, g_flags, fl + 1);
    long n = 0, cap = (long)(sizeof(g_args_buf) / sizeof(g_args_buf[0]));
    g_args_buf[n++] = (long)g_self;
    g_args_buf[n++] = (long)reexec;
    g_args_buf[n++] = (long)path;
    for (long i = 0; argv && argv[i]; i++) {
        if (n >= cap - 1) return -E2BIG;
        g_args_buf[n++] = (long)argv[i];
    }
    if (!argv || !argv[0]) g_args_buf[n++] = (long)path;  // argv が空なら argv[0] を補う
    g_args_buf[n] = 0;
    return sc(SYS_execve, (long)g_self, (long)g_args_buf, (long)envp, 0, 0, 0);
}

static void on_sigsys(int sig, siginfo_t *si, void *ucv) {
    (void)sig;
    ucontext_t *uc = (ucontext_t *)ucv;
    unsigned long long *r = uc->uc_mcontext.regs;
    if (si->si_code != 1 /* SYS_SECCOMP */) return;      // アプリ自身が出した SIGSYS は無視
    if (si->si_errno != (int)Z2K_TAG) {                   // Android のフィルタ由来 (印 0) など
        r[0] = (unsigned long long)-ENOSYS;
        return;
    }
    long nr = si->si_syscall, ret;
    if (z2trap_guard(nr, uc, &ret)) { r[0] = (unsigned long long)ret; return; }
    switch (nr) {
    case SYS_execve:
        ret = exec_via_self((const char *)r[0], (char *const *)r[1], (char *const *)r[2]);
        break;
    case SYS_execveat:
        // 絶対パス、または AT_FDCWD からの相対パスで flags 0 のときだけ肩代わりする
        if (((int)r[0] == AT_FDCWD || ((const char *)r[1])[0] == '/') && r[4] == 0)
            ret = exec_via_self((const char *)r[1], (char *const *)r[2], (char *const *)r[3]);
        else
            ret = z2trap_fwd6(nr, r);
        break;
    case SYS_getppid:
        ret = g_emu_ppid ? 4242 : z2trap_fwd6(nr, r);
        break;
    case SYS_readlinkat:  // (dirfd, path, buf, bufsiz)
        if (r[1] && is_self_exe((const char *)r[1])) {
            size_t n = strlen(g_prog), cap = (size_t)r[3];
            if (n > cap) n = cap;
            memcpy((void *)r[2], g_prog, n);
            ret = (long)n;
        } else {
            ret = z2trap_fwd6(nr, r);
        }
        break;
    default:
        ret = z2trap_fwd6(nr, r);
    }
    r[0] = (unsigned long long)ret;
}

// rt_sigreturn の踏み台 (SA_RESTORER)。libc が無いので自前で持つ。
extern void z2k_restorer(void);
__asm__(".text\n.globl z2k_restorer\n.hidden z2k_restorer\nz2k_restorer:\n  mov x8, #139\n  svc #0\n");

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
    if (g_emu_ppid) base[n++] = SYS_getppid;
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
    int deny[] = { 435 /* clone3 */ };
    if (z2trap_install_deny(deny, 1) != 0) die("clone3 を止められない", 0, 0);
}

// ---- ELF の読み込み ----------------------------------------------------------------------

struct img { unsigned long base, entry, phdr, phent, phnum; char interp[512]; };

static long xpread(int fd, void *buf, size_t n, long off) { return sc(SYS_pread64, fd, (long)buf, (long)n, off, 0, 0); }

static int load_img(const char *path, struct img *out, unsigned long pagesz) {
    long fd = sc(SYS_openat, AT_FDCWD, (long)path, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    if (fd < 0) return (int)fd;
    Elf64_Ehdr eh;
    if (xpread((int)fd, &eh, sizeof(eh), 0) != (long)sizeof(eh) || memcmp(eh.e_ident, ELFMAG, SELFMAG) != 0 ||
        eh.e_machine != EM_AARCH64 || eh.e_phnum > 64) {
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
    out->phdr = phdr_va ? base + phdr_va : base + lo + eh.e_phoff;  // PT_PHDR が無ければ先頭の LOAD に含まれる前提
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
            if (sc(SYS_faccessat, AT_FDCWD, (long)buf, 1 /* X_OK */, 0, 0, 0) == 0) return buf;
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

    unsigned long pagesz = 4096;
    for (Elf64_auxv_t *a = auxv; a->a_type != AT_NULL; a++) if (a->a_type == AT_PAGESZ) pagesz = a->a_un.a_val;

    long sl = sc(SYS_readlinkat, AT_FDCWD, (long)"/proc/self/exe", (long)g_self, sizeof(g_self) - 1, 0, 0);
    if (sl <= 0) die("自分のパスが分からない", 0, sl);
    g_self[sl] = 0;

    int ai = 1;
    const char *prog;
    if (argc >= 3 && startswith(argv[1], "--reexec=")) {
        // 起動し直し: フィルタは exec を越えて残っているので入れ直さない
        const char *fl = argv[1] + 9;
        for (const char *p = fl; *p; p++) if (*p == 'e') g_emu_ppid = 1;
        size_t n = strlen(fl);
        if (n >= sizeof(g_flags)) n = sizeof(g_flags) - 1;
        memcpy(g_flags, fl, n); g_flags[n] = 0;
        prog = argv[2];
        ai = 3;  // argv[3..] が対象の argv (argv[3] = 対象の argv[0])
    } else {
        const char *trap = 0;
        while (ai < argc && argv[ai][0] == '-' && argv[ai][1] == '-') {
            if (streq(argv[ai], "--emu-ppid")) g_emu_ppid = 1;
            else if (startswith(argv[ai], "--trap=")) trap = argv[ai] + 7;
            else die("知らない指定", argv[ai], 0);
            ai++;
        }
        if (ai >= argc) die("使い方: z2k [--emu-ppid] [--trap=名前,...] <プログラム> [引数...]", 0, 0);
        if (g_emu_ppid) { g_flags[0] = 'e'; g_flags[1] = 0; }
        static char found[4096];
        prog = find_in_path(argv[ai], envp, found, sizeof(found));
        install_filter(trap);
    }

    // 対象の argv。最初の起動では argv[ai] がそのまま argv[0]
    char **cargv = argv + ai;
    long cargc = argc - ai;

    // #! のスクリプト: [インタプリタ, (引数), スクリプト, 元の argv[1..]] に組み直す
    static char line[256];
    static char *sargv[4096];
    const char *load_path = prog;
    {
        long fd = sc(SYS_openat, AT_FDCWD, (long)prog, O_RDONLY | O_CLOEXEC, 0, 0, 0);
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

    // /proc/self/exe の答え: 実際に読み込むファイル (スクリプトならインタプリタ) の絶対パス
    if (load_path[0] == '/') {
        size_t n = strlen(load_path);
        if (n >= sizeof(g_prog)) n = sizeof(g_prog) - 1;
        memcpy(g_prog, load_path, n); g_prog[n] = 0;
    } else {
        long cl = sc(SYS_getcwd, (long)g_prog, sizeof(g_prog), 0, 0, 0, 0);
        size_t c = cl > 0 ? strlen(g_prog) : 0, n = strlen(load_path);
        if (c + 1 + n < sizeof(g_prog)) { g_prog[c] = '/'; memcpy(g_prog + c + 1, load_path, n + 1); }
    }

    // カーネルの /proc/self/exe はシンボリックリンクをたどった実体を指す。同じにする
    // (Java などは自分の場所から同梱のライブラリを探す。リンクの場所のままだと見つからない)
    {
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
    int e = load_img(load_path, &prog_img, pagesz);
    if (e < 0) die("読み込めない", load_path, e);
    unsigned long entry = prog_img.entry, interp_base = 0;
    if (prog_img.interp[0]) {
        e = load_img(prog_img.interp, &interp_img, pagesz);
        if (e < 0) die("ld.so を読み込めない", prog_img.interp, e);
        entry = interp_img.entry;
        interp_base = interp_img.base;
    }

    // 初期スタックを今のスタックの下に組む: argc, argv..., 0, envp..., 0, auxv..., AT_NULL
    long nauxv = 0;
    while (auxv[nauxv].a_type != AT_NULL) nauxv++;
    long words = 1 + (cargc + 1) + (envc + 1) + (nauxv + 1) * 2;
    unsigned long *nsp = (unsigned long *)(((unsigned long)__builtin_frame_address(0) - 8192 - (unsigned long)words * 8) & ~15ul);
    unsigned long *w = nsp;
    *w++ = (unsigned long)cargc;
    for (long i = 0; i < cargc; i++) *w++ = (unsigned long)cargv[i];
    *w++ = 0;
    for (long i = 0; i < envc; i++) *w++ = (unsigned long)envp[i];
    *w++ = 0;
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

    __asm__ volatile("mov sp, %0\n  mov x0, #0\n  br %1\n" : : "r"(nsp), "r"(entry) : "memory", "x0");
    __builtin_unreachable();
}

__asm__(".text\n.globl _start\n_start:\n  mov x0, sp\n  b z2k_main\n");
