// z2ns.h — z2k の名前空間 (§ns・段階 4)。z2k.c から 1 回だけ取り込む
//
// Android のアプリは名前空間を作れない (unshare・clone の CLONE_NEW* は EPERM、user は EINVAL)。z2k がプロセスの
// 中で名前空間の役をする。計画書の L2 (ふつうのプログラムから見て本当に分かれている。悪意のあるものは破れる)。
//
// 名前空間の中身は、名前空間ごとの memfd 1 枚 (MAP_SHARED で写す) に置き、同じ名前空間のプロセスで共有する。
//   - fork の子はメモリと fd をそのまま受け継ぐ。exec では閉じない決まった番号の fd (NS_UTS_FD) で引き継ぎ、
//     起動し直した z2k が "U" を見て写し直す
//   - 最後のプロセスが閉じると memfd ごと消えるので、片付けは要らない
//   - 名前空間の番号 (/proc/self/ns/uts の "uts:[…]") は memfd の inode 番号
//
// いまあるもの: UTS (ホスト名・ドメイン名)。CLONE_NEWUTS を付けた unshare と、fork の形の clone (メモリを共有しない・
// 新しいスタックを渡さない) だけ受け持つ。ほかの名前空間の指定と、スレッド・vfork の形の clone は、今までどおり
// カーネルに任せる (EPERM)。uname・sethostname・setdomainname は、新しい UTS 名前空間に入ったプロセスにだけ
// フィルタを足して捕まえる (入らないプロセスの負担は増えない。フィルタは fork・exec を越えて残る)
// ⚠ まだ無いもの: setns (/proc/<pid>/ns/uts の fd)・/proc/self/ns/uts の stat の inode・スレッドごとの名前空間

#define NS_UTS_FD 977                 // exec で引き継ぐ UTS の memfd (netlink の代わり 960〜975 と IPC の台帳 980〜の間)
#define NS_UTS_MAGIC 0x5a32757473ul   // "Z2uts"
#define CLONE_NEWUTS_ 0x04000000ul
#define NS_ALL_ 0x7e020080ul          // CLONE_NEWNS・NEWCGROUP・NEWUTS・NEWIPC・NEWUSER・NEWPID・NEWNET・NEWTIME (unshare)
#define NS_CLONE_ 0x7e020000ul        // clone で使える名前空間のビット (0x80 は clone では終わりのシグナルの一部)

struct uts_ns { unsigned long magic; int lock; int pad; char host[65]; char dom[65]; };
static struct uts_ns *g_uts;          // 0 = 最初の (Android の) 名前空間
static unsigned long g_uts_ino;       // その memfd の inode 番号
static int g_uts_filter;              // uname などのフィルタを入れた (フィルタは fork・exec を越えて残る)
// g_uts_carry (z2k.c): 起動し直し: "U" で NS_UTS_FD を受け取った

static void uts_lock(void) { while (__atomic_exchange_n(&g_uts->lock, 1, __ATOMIC_ACQUIRE)) {} }
static void uts_unlock(void) { __atomic_store_n(&g_uts->lock, 0, __ATOMIC_RELEASE); }
static int ns_priv(void) { return g_fakeroot && (g_cred.capeff || g_cred.uid[CR_EFF] == 0); }  // CAP_SYS_ADMIN の代わり

static int uts_map(long fd) {  // fd の memfd を写す。中身が UTS の名前空間でなければ -1
    unsigned long st[16];
    if (z2_raw_svc(SYS_fstat, fd, (long)st, 0, 0, 0, 0) < 0 || (unsigned long)((long *)st)[6] < sizeof(struct uts_ns)) return -1;
    long a = z2_raw_svc(SYS_mmap, 0, 4096, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (a < 0 && a > -4096) return -1;
    struct uts_ns *u = (struct uts_ns *)a;
    if (u->magic != NS_UTS_MAGIC) { z2_raw_svc(SYS_munmap, a, 4096, 0, 0, 0, 0); return -1; }
    g_uts = u;
    g_uts_ino = st[1];
    return 0;
}

static long uts_filter(void) {  // このプロセス (と子孫) の uname などを捕まえる
    if (g_uts_filter) return 0;
    static const int nrs[] = { 160 /* uname */, 161 /* sethostname */, 162 /* setdomainname */ };
    if (z2trap_install_filter(nrs, 3, Z2K_TAG) != 0) return -ENOMEM;
    g_uts_filter = 1;
    return 0;
}

// 新しい UTS 名前空間を作って入る。中身は今の名前空間の写し
static long uts_new(void) {
    char host[65], dom[65];
    if (g_uts) {
        uts_lock(); memcpy(host, g_uts->host, 65); memcpy(dom, g_uts->dom, 65); uts_unlock();
    } else {
        char u[65 * 6];
        long e = z2_raw_svc(SYS_uname, (long)u, 0, 0, 0, 0, 0);
        if (e < 0) return e;
        memcpy(host, u + 65, 65); memcpy(dom, u + 325, 65);
        host[64] = dom[64] = 0;
    }
    long fd = z2_raw_svc(279 /* memfd_create */, (long)"z2k-uts", 0, 0, 0, 0, 0);  // CLOEXEC なし (exec で引き継ぐ)
    if (fd < 0) return fd;
    long e = z2_raw_svc(SYS_ftruncate, fd, 4096, 0, 0, 0, 0);
    long a = e < 0 ? e : z2_raw_svc(SYS_mmap, 0, 4096, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (a < 0 && a > -4096) { z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); return a; }
    struct uts_ns *u = (struct uts_ns *)a;
    memcpy(u->host, host, 65); memcpy(u->dom, dom, 65);
    u->magic = NS_UTS_MAGIC;
    if (fd != NS_UTS_FD) {
        e = z2_raw_svc(SYS_dup3, fd, NS_UTS_FD, 0, 0, 0, 0);
        z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
        if (e < 0) { z2_raw_svc(SYS_munmap, a, 4096, 0, 0, 0, 0); return e; }
    }
    if ((e = uts_filter()) < 0) { z2_raw_svc(SYS_munmap, a, 4096, 0, 0, 0, 0); return e; }
    if (g_uts) z2_raw_svc(SYS_munmap, (long)g_uts, 4096, 0, 0, 0, 0);  // 前の名前空間 (ほかのプロセスはそのまま使う)
    unsigned long st[16];
    g_uts_ino = z2_raw_svc(SYS_fstat, NS_UTS_FD, (long)st, 0, 0, 0, 0) == 0 ? st[1] : 0;
    g_uts = u;
    return 0;
}

// 起動し直したとき: "U" があれば NS_UTS_FD を写す。fd が閉じられていたら最初の名前空間に戻る
static void uts_carry_in(void) {
    if (!g_uts_carry) return;
    g_uts_filter = 1;  // 前のプロセスが入れたフィルタは残っている
    if (uts_map(NS_UTS_FD) < 0) g_uts = 0;
}
// exec の前: プログラムが NS_UTS_FD を閉じたり別のものにしたりしていたら、今の中身で作り直す
// (同じ名前空間の仲間とは分かれるが、ホスト名は続く)。起動し直しへ "U" を付けるか
static int uts_carry_out(void) {
    if (!g_uts) return 0;
    unsigned long st[16];
    if (z2_raw_svc(SYS_fstat, NS_UTS_FD, (long)st, 0, 0, 0, 0) == 0 && st[1] == g_uts_ino) return 1;
    return uts_new() == 0;
}

// 名前空間の syscall。受け持ったら 1 (r[0] に答え)
static int ns_handle(long nr, unsigned long long *r) {
    switch (nr) {
    case 97: {  // unshare(flags): CLONE_NEWUTS を付けたときだけ捕まえている
        unsigned long fl = r[0];
        if (!(fl & CLONE_NEWUTS_) || (fl & NS_ALL_ & ~CLONE_NEWUTS_)) return 0;  // ほかの名前空間もあるならカーネルに (EPERM)
        if (!ns_priv()) { r[0] = (unsigned long long)-EPERM; return 1; }
        if (fl & ~CLONE_NEWUTS_) {  // CLONE_FS・CLONE_FILES・CLONE_SYSVSEM などは本物で
            long e = z2_raw_svc(97, (long)(fl & ~CLONE_NEWUTS_), 0, 0, 0, 0, 0);
            if (e < 0) { r[0] = (unsigned long long)e; return 1; }
        }
        r[0] = (unsigned long long)uts_new();
        return 1;
    }
    case 220: {  // clone(flags, stack, ptid, tls, ctid): CLONE_NEWUTS を付けたときだけ捕まえている
        unsigned long fl = r[0];
        if (!(fl & CLONE_NEWUTS_) || (fl & NS_CLONE_ & ~CLONE_NEWUTS_)) return 0;  // ほかの名前空間もある
        // 処理役の中で clone を呼ぶので、子は処理役の写しの上で目を覚ます。メモリを共有する形 (スレッド・vfork)
        // や新しいスタックでは、処理役のフレームを親と取り合うので受けない (カーネルに任せて EPERM)
        if ((fl & (0x100ul /* CLONE_VM */ | 0x4000ul /* CLONE_VFORK */ | 0x10000ul /* CLONE_THREAD */)) || r[1]) return 0;
        if (!ns_priv()) { r[0] = (unsigned long long)-EPERM; return 1; }
        long c = z2_raw_svc(220, (long)(fl & ~CLONE_NEWUTS_), 0, (long)r[2], (long)r[3], (long)r[4], 0);
        if (c == 0) {  // 子: 新しい名前空間に入ってから、子として戻る
            long e = uts_new();
            if (e < 0) z2_raw_svc(SYS_exit_group, 127, 0, 0, 0, 0, 0);  // 名前空間に入れなかった子は続けられない
        }
        r[0] = (unsigned long long)c;
        return 1;
    }
    case 160: {  // uname(buf): 新しい UTS 名前空間のときだけ捕まえている
        long e = z2_raw_svc(160, (long)r[0], 0, 0, 0, 0, 0);
        if (e == 0 && g_uts) {
            char *u = (char *)r[0];
            uts_lock(); memcpy(u + 65, g_uts->host, 65); memcpy(u + 325, g_uts->dom, 65); uts_unlock();
        }
        r[0] = (unsigned long long)e;
        return 1;
    }
    case 161: case 162: {  // sethostname / setdomainname (name, len)
        if (!g_uts) return 0;  // 最初の名前空間は本物 (Android は断る)
        if (!ns_priv()) { r[0] = (unsigned long long)-EPERM; return 1; }
        long len = (long)r[1];
        if (len < 0 || len > 64) { r[0] = (unsigned long long)-EINVAL; return 1; }
        if (len && !r[0]) { r[0] = (unsigned long long)-EFAULT; return 1; }
        uts_lock();
        char *d = nr == 161 ? g_uts->host : g_uts->dom;
        memcpy(d, (const void *)r[0], (size_t)len);
        memset(d + len, 0, (size_t)(65 - len));
        uts_unlock();
        r[0] = 0;
        return 1;
    }
    }
    return 0;
}

// /proc/sys/kernel/hostname・domainname を読み専用で開くとき (新しい UTS 名前空間のとき)。受け持ったら fd か負の値
static int ns_proc_open(const char *h, long flags, long *ret) {
    if (!g_uts || (flags & O_ACCMODE) != O_RDONLY) return 0;
    int k = streq(h, "/proc/sys/kernel/hostname") ? 1 : streq(h, "/proc/sys/kernel/domainname") ? 2 : 0;
    if (!k) return 0;
    char out[80];
    uts_lock();
    size_t n = strlen(k == 1 ? g_uts->host : g_uts->dom);
    memcpy(out, k == 1 ? g_uts->host : g_uts->dom, n);
    uts_unlock();
    if (k == 2 && n == 0) { memcpy(out, "(none)", 6); n = 6; }
    out[n++] = '\n';
    long mfd = z2_raw_svc(279 /* memfd_create */, (long)"z2k-proc", (flags & O_CLOEXEC) ? 1 : 0, 0, 0, 0, 0);
    if (mfd >= 0 && (z2_raw_svc(SYS_write, mfd, (long)out, (long)n, 0, 0, 0) != (long)n ||
                     z2_raw_svc(SYS_lseek, mfd, 0, 0, 0, 0, 0) < 0)) {
        z2_raw_svc(SYS_close, mfd, 0, 0, 0, 0, 0);
        mfd = -EIO;
    }
    *ret = mfd;
    return 1;
}

// readlink("/proc/self/ns/uts") などの答え (新しい UTS 名前空間のとき)。受け持ったら長さ
static int ns_readlink(const char *p, char *buf, size_t cap, long *ret) {
    if (!g_uts || !p) return 0;
    const char *tail = 0;
    if (startswith(p, "/proc/self/ns/")) tail = p + 14;
    else if (startswith(p, "/proc/thread-self/ns/")) tail = p + 21;
    else if (startswith(p, "/proc/")) {  // /proc/<自分の pid>/ns/
        const char *q = p + 6;
        unsigned long v = 0;
        while (*q >= '0' && *q <= '9') v = v * 10 + (unsigned long)(*q++ - '0');
        if (q > p + 6 && startswith(q, "/ns/") && (long)v == z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0)) tail = q + 4;
    }
    if (!tail || !streq(tail, "uts")) return 0;
    char out[40];
    size_t o = 0;
    memcpy(out, "uts:[", 5); o = 5;
    o += put_dec(out + o, g_uts_ino);
    out[o++] = ']';
    size_t n = o < cap ? o : cap;
    memcpy(buf, out, n);
    *ret = (long)n;
    return 1;
}
