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
// IPC は形が違う: §ipc の置き場 (<rootfs>/dev/shm/.z2k-ipc) を、名前空間ごとのフォルダ .z2k-ipc/ns-<名前>/ に分ける。
//   その中の alive を仲間全員が開いたまま flock の共有ロックで持ち (exec で閉じない fd NS_IPC_FD・flags の "I")、
//   誰も持たなくなったフォルダは、次に IPC 名前空間を作るときに片付ける (本物も名前空間が消えると中身が消える)
//
// いまあるもの: UTS (ホスト名・ドメイン名)・IPC (SysV IPC と POSIX のキュー)。CLONE_NEWUTS・CLONE_NEWIPC を付けた unshare と、fork の形の clone (メモリを共有しない・
// 新しいスタックを渡さない) だけ受け持つ。ほかの名前空間の指定と、スレッド・vfork の形の clone は、今までどおり
// カーネルに任せる (EPERM)。uname・sethostname・setdomainname は、新しい UTS 名前空間に入ったプロセスにだけ
// フィルタを足して捕まえる (入らないプロセスの負担は増えない。フィルタは fork・exec を越えて残る)
// ⚠ まだ無いもの: setns (/proc/<pid>/ns/uts の fd)・/proc/self/ns/uts の stat の inode・スレッドごとの名前空間

#define NS_UTS_FD 977                 // exec で引き継ぐ UTS の memfd (netlink の代わり 960〜975 と IPC の台帳 980〜の間)
#define NS_UTS_MAGIC 0x5a32757473ul   // "Z2uts"
#define NS_IPC_FD 978                 // exec で引き継ぐ IPC の名前空間の alive (flock の共有ロック付き)
#define CLONE_NEWUTS_ 0x04000000ul
#define CLONE_NEWIPC_ 0x08000000ul
#define NS_SUP_ (CLONE_NEWUTS_ | CLONE_NEWIPC_)  // 受け持つ名前空間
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

// ---- IPC の名前空間 ----
static unsigned long g_ipcns_ino;     // alive の inode 番号 (/proc/self/ns/ipc の番号)
// g_ipcns_carry (z2k.c): 起動し直し: "I" で NS_IPC_FD を受け取った

static long ns_rmtree(long dfd, int depth) {  // dfd の中身を消す (mq/ の 1 段まで)
    unsigned char de[4096];  // 入れ子で呼ぶので static にしない (外側の一覧を上書きする)
    long n;
    while ((n = z2_raw_svc(SYS_getdents64, dfd, (long)de, sizeof(de), 0, 0, 0)) > 0) {
        for (long off = 0; off < n;) {
            unsigned short reclen = *(unsigned short *)(de + off + 16);
            unsigned char type = de[off + 18];
            const char *dn = (const char *)(de + off + 19);
            off += reclen;
            if (streq(dn, ".") || streq(dn, "..")) continue;
            if (type == 4 /* DT_DIR */ && depth < 1) {
                long sub = z2_raw_svc(SYS_openat, dfd, (long)dn, O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
                if (sub >= 0) { ns_rmtree(sub, depth + 1); z2_raw_svc(SYS_close, sub, 0, 0, 0, 0, 0); }
                z2_raw_svc(SYS_unlinkat, dfd, (long)dn, 0x200 /* AT_REMOVEDIR */, 0, 0, 0);
            } else {
                z2_raw_svc(SYS_unlinkat, dfd, (long)dn, 0, 0, 0, 0);
            }
        }
    }
    return 0;
}
// 誰も alive を持っていない名前空間のフォルダを片付ける (base は .z2k-ipc のホストのパス)
static void ipcns_gc(const char *base) {
    long bfd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)base, O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
    if (bfd < 0) return;
    unsigned char de[4096];
    char dead[16][64];
    int nd = 0;
    long n;
    while (nd < 16 && (n = z2_raw_svc(SYS_getdents64, bfd, (long)de, sizeof(de), 0, 0, 0)) > 0) {
        for (long off = 0; off < n && nd < 16;) {
            unsigned short reclen = *(unsigned short *)(de + off + 16);
            const char *dn = (const char *)(de + off + 19);
            off += reclen;
            if (!startswith(dn, "ns-") || strlen(dn) >= 48) continue;
            char al[64];
            size_t l = strlen(dn);
            memcpy(al, dn, l); memcpy(al + l, "/alive", 7);
            long fd = z2_raw_svc(SYS_openat, bfd, (long)al, O_RDONLY | O_CLOEXEC, 0, 0, 0);
            if (fd < 0) continue;
            if (z2_raw_svc(SYS_flock, fd, 2 /* LOCK_EX */ | 4 /* LOCK_NB */, 0, 0, 0, 0) == 0) { memcpy(dead[nd], dn, l + 1); nd++; }
            z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
        }
    }
    for (int i = 0; i < nd; i++) {
        long d = z2_raw_svc(SYS_openat, bfd, (long)dead[i], O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
        if (d >= 0) { ns_rmtree(d, 0); z2_raw_svc(SYS_close, d, 0, 0, 0, 0, 0); }
        z2_raw_svc(SYS_unlinkat, bfd, (long)dead[i], 0x200 /* AT_REMOVEDIR */, 0, 0, 0);
    }
    z2_raw_svc(SYS_close, bfd, 0, 0, 0, 0, 0);
}

// fd (alive) の場所から名前空間の置き場を決める
static int ipcns_adopt(long fd) {
    char lnk[40], path[Z2P_MAX];
    memcpy(lnk, "/proc/self/fd/", 14);
    size_t o = 14 + put_dec(lnk + 14, (unsigned long)fd);
    lnk[o] = 0;
    long n = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)lnk, (long)path, sizeof(path) - 1, 0, 0);
    if (n <= 6) return -1;
    path[n] = 0;
    if (!streq(path + n - 6, "/alive")) return -1;
    path[n - 6] = 0;
    unsigned long st[16];
    if (z2_raw_svc(SYS_fstat, fd, (long)st, 0, 0, 0, 0) < 0) return -1;
    ipc_reset();
    memcpy(g_ipcns_dir, path, (size_t)(n - 6) + 1);
    g_ipcns_ino = st[1];
    return 0;
}

// 新しい IPC 名前空間を作って入る (中身は空。本物と同じ)
static long ipcns_new(void) {
    char base[Z2P_MAX], tmp[Z2P_MAX], fin[Z2P_MAX];
    long e = to_host("/dev/shm", 1, base);
    if (e < 0) return e;
    size_t bl = strlen(base);
    if (bl + 80 > sizeof(base)) return -ENAMETOOLONG;
    memcpy(base + bl, "/.z2k-ipc", 10); bl += 9;
    z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)base, 0700, 0, 0, 0);
    ipcns_gc(base);
    // 名前: ns-<pid>-<時刻の ns>。作る途中は tmp- にしておく (片付けが ns- だけを見るので、ロックを持つ前に消されない)
    struct { long s, ns; } ts = { 0, 0 };
    z2_raw_svc(SYS_clock_gettime, 1 /* CLOCK_MONOTONIC */, (long)&ts, 0, 0, 0, 0);
    char nm[48];
    size_t k = 0;
    k += put_dec(nm + k, (unsigned long)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0));
    nm[k++] = '-';
    k += put_dec(nm + k, (unsigned long)ts.s * 1000000000ul + (unsigned long)ts.ns);
    nm[k] = 0;
    memcpy(tmp, base, bl); memcpy(tmp + bl, "/tmp-", 5); memcpy(tmp + bl + 5, nm, k + 1);
    memcpy(fin, base, bl); memcpy(fin + bl, "/ns-", 4); memcpy(fin + bl + 4, nm, k + 1);
    if ((e = z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)tmp, 0700, 0, 0, 0)) < 0) return e;
    size_t tl = strlen(tmp);
    memcpy(tmp + tl, "/alive", 7);
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)tmp, O_RDWR | O_CREAT, 0600, 0, 0);  // CLOEXEC なし (exec で引き継ぐ)
    tmp[tl] = 0;
    if (fd < 0) { z2_raw_svc(SYS_unlinkat, AT_FDCWD, (long)tmp, 0x200, 0, 0, 0); return fd; }
    z2_raw_svc(SYS_flock, fd, 1 /* LOCK_SH */, 0, 0, 0, 0);
    if ((e = z2_raw_svc(SYS_renameat, AT_FDCWD, (long)tmp, AT_FDCWD, (long)fin, 0, 0)) < 0) {
        z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
        memcpy(tmp + tl, "/alive", 7); z2_raw_svc(SYS_unlinkat, AT_FDCWD, (long)tmp, 0, 0, 0, 0); tmp[tl] = 0;
        z2_raw_svc(SYS_unlinkat, AT_FDCWD, (long)tmp, 0x200, 0, 0, 0);
        return e;
    }
    if (fd != NS_IPC_FD) {
        e = z2_raw_svc(SYS_dup3, fd, NS_IPC_FD, 0, 0, 0, 0);
        z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
        if (e < 0) return e;
    }
    return ipcns_adopt(NS_IPC_FD) < 0 ? -EIO : 0;
}

static void ipcns_carry_in(void) {
    if (g_ipcns_carry && ipcns_adopt(NS_IPC_FD) < 0) g_ipcns_dir[0] = 0;
}
// exec の前: NS_IPC_FD が閉じられていたら置き場の alive を開き直す (共有ロックも持ち直す)。"I" を付けるか
static int ipcns_carry_out(void) {
    if (!g_ipcns_dir[0]) return 0;
    unsigned long st[16];
    if (z2_raw_svc(SYS_fstat, NS_IPC_FD, (long)st, 0, 0, 0, 0) == 0 && st[1] == g_ipcns_ino) return 1;
    char p[Z2P_MAX];
    size_t l = strlen(g_ipcns_dir);
    memcpy(p, g_ipcns_dir, l); memcpy(p + l, "/alive", 7);
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDWR, 0, 0, 0);
    if (fd < 0) return 0;
    z2_raw_svc(SYS_flock, fd, 1 /* LOCK_SH */, 0, 0, 0, 0);
    if (fd != NS_IPC_FD) { z2_raw_svc(SYS_dup3, fd, NS_IPC_FD, 0, 0, 0, 0); z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); }
    return 1;
}

// 頼まれた名前空間に入る (unshare と clone の子)
static long ns_enter(unsigned long fl) {
    long e = 0;
    if ((fl & CLONE_NEWUTS_) && (e = uts_new()) < 0) return e;
    if ((fl & CLONE_NEWIPC_) && (e = ipcns_new()) < 0) return e;
    return 0;
}

// 名前空間の syscall。受け持ったら 1 (r[0] に答え)
static int ns_handle(long nr, unsigned long long *r) {
    switch (nr) {
    case 97: {  // unshare(flags): CLONE_NEWUTS・CLONE_NEWIPC を付けたときだけ捕まえている
        unsigned long fl = r[0];
        if (!(fl & NS_SUP_) || (fl & NS_ALL_ & ~NS_SUP_)) return 0;  // まだ無い名前空間もあるならカーネルに (EPERM)
        if (!ns_priv()) { r[0] = (unsigned long long)-EPERM; return 1; }
        if (fl & ~NS_SUP_) {  // CLONE_FS・CLONE_FILES・CLONE_SYSVSEM などは本物で
            long e = z2_raw_svc(97, (long)(fl & ~NS_SUP_), 0, 0, 0, 0, 0);
            if (e < 0) { r[0] = (unsigned long long)e; return 1; }
        }
        r[0] = (unsigned long long)ns_enter(fl);
        return 1;
    }
    case 220: {  // clone(flags, stack, ptid, tls, ctid): CLONE_NEWUTS・CLONE_NEWIPC を付けたときだけ捕まえている
        unsigned long fl = r[0];
        if (!(fl & NS_SUP_) || (fl & NS_CLONE_ & ~NS_SUP_)) return 0;  // まだ無い名前空間もある
        // 処理役の中で clone を呼ぶので、子は処理役の写しの上で目を覚ます。メモリを共有する形 (スレッド・vfork)
        // や新しいスタックでは、処理役のフレームを親と取り合うので受けない (カーネルに任せて EPERM)
        if ((fl & (0x100ul /* CLONE_VM */ | 0x4000ul /* CLONE_VFORK */ | 0x10000ul /* CLONE_THREAD */)) || r[1]) return 0;
        if (!ns_priv()) { r[0] = (unsigned long long)-EPERM; return 1; }
        long c = z2_raw_svc(220, (long)(fl & ~NS_SUP_), 0, (long)r[2], (long)r[3], (long)r[4], 0);
        if (c == 0 && ns_enter(fl) < 0) z2_raw_svc(SYS_exit_group, 127, 0, 0, 0, 0, 0);  // 子: 名前空間に入れなければ続けられない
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

// readlink("/proc/self/ns/uts")・ipc の答え (新しい名前空間のとき)。受け持ったら長さ
static int ns_readlink(const char *p, char *buf, size_t cap, long *ret) {
    if ((!g_uts && !g_ipcns_dir[0]) || !p) return 0;
    const char *tail = 0;
    if (startswith(p, "/proc/self/ns/")) tail = p + 14;
    else if (startswith(p, "/proc/thread-self/ns/")) tail = p + 21;
    else if (startswith(p, "/proc/")) {  // /proc/<自分の pid>/ns/
        const char *q = p + 6;
        unsigned long v = 0;
        while (*q >= '0' && *q <= '9') v = v * 10 + (unsigned long)(*q++ - '0');
        if (q > p + 6 && startswith(q, "/ns/") && (long)v == z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0)) tail = q + 4;
    }
    if (!tail) return 0;
    unsigned long ino;
    if (streq(tail, "uts") && g_uts) ino = g_uts_ino;
    else if (streq(tail, "ipc") && g_ipcns_dir[0]) ino = g_ipcns_ino;
    else return 0;
    char out[40];
    size_t o = 0;
    memcpy(out, tail, 3); out[3] = ':'; out[4] = '['; o = 5;
    o += put_dec(out + o, ino);
    out[o++] = ']';
    size_t n = o < cap ? o : cap;
    memcpy(buf, out, n);
    *ret = (long)n;
    return 1;
}
