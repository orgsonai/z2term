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
// いまあるもの: UTS (ホスト名・ドメイン名)・IPC (SysV IPC と POSIX のキュー)・mount (バインドの表を名前空間で共有。下の節)。
// CLONE_NEWUTS・CLONE_NEWIPC・CLONE_NEWNS を付けた unshare と、fork の形の clone (メモリを共有しない・
// 新しいスタックを渡さない) だけ受け持つ。ほかの名前空間の指定と、スレッド・vfork の形の clone は、今までどおり
// カーネルに任せる (EPERM)。uname・sethostname・setdomainname は、新しい UTS 名前空間に入ったプロセスにだけ
// フィルタを足して捕まえる (入らないプロセスの負担は増えない。フィルタは fork・exec を越えて残る)
// ⚠ まだ無いもの: setns (/proc/<pid>/ns/uts の fd)・/proc/self/ns/uts の stat の inode・スレッドごとの名前空間

#define NS_UTS_FD 977                 // exec で引き継ぐ UTS の memfd (netlink の代わり 960〜975 と IPC の台帳 980〜の間)
#define NS_UTS_MAGIC 0x5a32757473ul   // "Z2uts"
#define NS_IPC_FD 978                 // exec で引き継ぐ IPC の名前空間の alive (flock の共有ロック付き)
#define NS_MNT_FD 979                 // exec で引き継ぐ mount の名前空間の alive (tmpfs の置き場を生かしておく)
#define CLONE_NEWNS_ 0x00020000ul
#define CLONE_NEWUTS_ 0x04000000ul
#define CLONE_NEWIPC_ 0x08000000ul
#define NS_SUP_ (CLONE_NEWNS_ | CLONE_NEWUTS_ | CLONE_NEWIPC_)  // 受け持つ名前空間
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

static long ns_rmtree(long dfd, int depth) {  // dfd の中身を消す (32 段まで。tmpfs の置き場は深いことがある)
    unsigned char de[1024];  // 入れ子で呼ぶので static にしない (外側の一覧を上書きする)。処理役のスタックに乗るので小さく
    long n;
    while ((n = z2_raw_svc(SYS_getdents64, dfd, (long)de, sizeof(de), 0, 0, 0)) > 0) {
        for (long off = 0; off < n;) {
            unsigned short reclen = *(unsigned short *)(de + off + 16);
            unsigned char type = de[off + 18];
            const char *dn = (const char *)(de + off + 19);
            off += reclen;
            if (streq(dn, ".") || streq(dn, "..")) continue;
            if (type == 4 /* DT_DIR */ && depth < 32) {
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
// 誰も alive を持っていない名前空間のフォルダを片付ける (base は .z2k-ipc・.z2k-mnt のホストのパス)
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

// ---- mount の名前空間 (バインドの表を名前空間で共有する。プロセスごとの表では、別のプロセスの mount コマンドがシェルに効かない) ----
// z2k のバインドの表 (g_z2p) を、mount の名前空間ごとのファイル 1 枚 (MAP_SHARED で写す) に置き、同じ名前空間の
// プロセスで共有する。ファイルは置き場 <rootfs>/dev/shm/.z2k-mnt/ns-<名前>/alive で、IPC と同じく仲間全員が
// flock の共有ロックを持ち (exec で閉じない fd NS_MNT_FD・flags の "M")、誰も持たなくなったら次に作るときに片付ける。
//   - 各プロセスは表の写しを g_z2p に持ち、処理役の入り口で世代の番号 (gen) だけ見る。変わっていたら写し直す
//     (普段は 1 回の読み出しで済む)
//   - mount・umount2・pivot_root は、共有の表をロックして写し直し、書き換えて書き戻し、gen を進める。
//     `mount --bind` などのコマンドは別のプロセスだが、同じ名前空間のシェルにもすぐ効く (本物と同じ)
//   - 最初の名前空間も同じ形 (最初の起動で作る。タブごとに 1 つ)
//   - chroot と Z2ROOT_ROOTFS= の切り替えは、そのプロセス (と子孫) だけの話なので、表を共有から外して自分だけの写しに
//     する ("P")。外れたプロセスの mount は自分と子孫にだけ効く (前の「プロセスごと」と同じ)。unshare -m すると、
//     いまの写しから新しい名前空間を作って、また共有に戻る
//   - tmpfs などの中身は置き場の t<pid>.<番号>/ に作る。umount で消す。ほかの名前空間の表がまだ指していれば
//     (unshare -m で写した表)、消さずに残す (片付けも同じ)
// ⚠ スレッドどうし: 写し直しの最中に同じプロセスの別のスレッドがパスを読み替えると、半端な表を見ることがある (chroot と同じ)
#define NS_MNT_MAGIC 0x5a326d6e74ul   // "Z2mnt"
#define NS_MNT_MAP 65536ul            // 共有の表の大きさ (16KB ページでも割り切れる)
struct mnt_shared { unsigned long magic; int lock; unsigned int gen; struct z2p_ctx t; };
_Static_assert(sizeof(struct mnt_shared) <= NS_MNT_MAP, "mount の表が大きすぎる");
static struct mnt_shared *g_mnt_sh;   // 0 = 共有の表が無い (rootfs を使わない・作れなかった)
static unsigned int g_mnt_gen;        // 写した表の世代
static int g_mnt_private;             // 1 = 共有から外れた (chroot・Z2ROOT_ROOTFS=)。"P"
static char g_mnt_dir[Z2P_MAX];       // 置き場 (空 = まだ無い)。mount の名前空間の番号は alive の inode
static unsigned long g_mnt_ino;
static unsigned int g_mnt_seq;
// g_mnt_carry (z2k.c): 起動し直し: "M" で NS_MNT_FD を受け取った

static int mnt_shared_on(void) { return g_mnt_sh && !g_mnt_private; }
static int mnt_is_private(void) { return g_mnt_private; }
static void mnt_lock(void) { while (__atomic_exchange_n(&g_mnt_sh->lock, 1, __ATOMIC_ACQUIRE)) z2_raw_svc(124 /* sched_yield */, 0, 0, 0, 0, 0, 0); }
static void mnt_unlock(void) { __atomic_store_n(&g_mnt_sh->lock, 0, __ATOMIC_RELEASE); }
static void mnt_pull(void) {  // ロックを持って呼ぶ
    memcpy(&g_z2p, &g_mnt_sh->t, sizeof(g_z2p));
    g_mnt_gen = g_mnt_sh->gen;
}
// 処理役の入り口: 同じ名前空間のほかのプロセスが表を書き換えていたら写し直す
static void mnt_sync(void) {
    if (!mnt_shared_on() || __atomic_load_n(&g_mnt_sh->gen, __ATOMIC_ACQUIRE) == g_mnt_gen) return;
    mnt_lock(); mnt_pull(); mnt_unlock();
}
static void mnt_begin(void) { if (mnt_shared_on()) { mnt_lock(); mnt_pull(); } }
static void mnt_end(int changed) {
    if (!mnt_shared_on()) return;
    if (changed) {
        memcpy(&g_mnt_sh->t, &g_z2p, sizeof(g_z2p));
        g_mnt_gen = g_mnt_sh->gen + 1;
        __atomic_store_n(&g_mnt_sh->gen, g_mnt_gen, __ATOMIC_RELEASE);
    }
    mnt_unlock();
}
// chroot・Z2ROOT_ROOTFS=: このプロセスの表を共有から外す (z2k.c)
static void mnt_detach(void) { g_mnt_private = 1; }

// fd (alive) の場所から置き場を決め、表を写す (中身の写し直しは呼ぶ側)
static int mnt_adopt(long fd) {
    char lnk[40], path[Z2P_MAX];
    memcpy(lnk, "/proc/self/fd/", 14);
    size_t o = 14 + put_dec(lnk + 14, (unsigned long)fd);
    lnk[o] = 0;
    long n = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)lnk, (long)path, sizeof(path) - 1, 0, 0);
    if (n <= 6) return -1;
    path[n] = 0;
    if (!streq(path + n - 6, "/alive")) return -1;
    unsigned long st[16];
    if (z2_raw_svc(SYS_fstat, fd, (long)st, 0, 0, 0, 0) < 0 || (unsigned long)((long *)st)[6] < sizeof(struct mnt_shared)) return -1;
    long a = z2_raw_svc(SYS_mmap, 0, (long)NS_MNT_MAP, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (a < 0 && a > -4096) return -1;
    struct mnt_shared *m = (struct mnt_shared *)a;
    if (m->magic != NS_MNT_MAGIC) { z2_raw_svc(SYS_munmap, a, (long)NS_MNT_MAP, 0, 0, 0, 0); return -1; }
    if (g_mnt_sh) z2_raw_svc(SYS_munmap, (long)g_mnt_sh, (long)NS_MNT_MAP, 0, 0, 0, 0);  // 前の名前空間 (仲間はそのまま使う)
    g_mnt_sh = m;
    path[n - 6] = 0;
    memcpy(g_mnt_dir, path, (size_t)(n - 6) + 1);
    g_mnt_ino = st[1];
    return 0;
}

// 置き場 dir (ホストのパス) の下を、いま生きているほかの名前空間の表が指しているか (unshare -m で写した tmpfs)。
// base は .z2k-mnt、self は数えない名前空間のフォルダ名 (0 可)
static int mnt_used_by_live(const char *base, const char *dir, const char *self) {
    long bfd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)base, O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
    if (bfd < 0) return 0;
    size_t dl = strlen(dir);
    unsigned char de[2048];
    int used = 0;
    long n;
    while (!used && (n = z2_raw_svc(SYS_getdents64, bfd, (long)de, sizeof(de), 0, 0, 0)) > 0) {
        for (long off = 0; off < n && !used;) {
            unsigned short reclen = *(unsigned short *)(de + off + 16);
            const char *dn = (const char *)(de + off + 19);
            off += reclen;
            if (!startswith(dn, "ns-") || strlen(dn) >= 48 || (self && streq(dn, self))) continue;
            char al[64];
            size_t l = strlen(dn);
            memcpy(al, dn, l); memcpy(al + l, "/alive", 7);
            long fd = z2_raw_svc(SYS_openat, bfd, (long)al, O_RDONLY | O_CLOEXEC, 0, 0, 0);
            if (fd < 0) continue;
            if (z2_raw_svc(SYS_flock, fd, 2 /* LOCK_EX */ | 4 /* LOCK_NB */, 0, 0, 0, 0) == 0) { z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); continue; }  // 終わった名前空間
            int nb = 0;
            if (z2_raw_svc(SYS_pread64, fd, (long)&nb, sizeof(nb), (long)offsetof(struct mnt_shared, t.nbinds), 0, 0) == (long)sizeof(nb) &&
                nb > 0 && nb <= Z2P_MAX_BINDS) {
                char h[sizeof(g_z2p.binds[0].host)];
                for (int i = 0; i < nb && !used; i++) {
                    long off2 = (long)offsetof(struct mnt_shared, t.binds) + (long)i * (long)sizeof(struct z2p_bind) + (long)offsetof(struct z2p_bind, host);
                    if (z2_raw_svc(SYS_pread64, fd, (long)h, sizeof(h), off2, 0, 0) != (long)sizeof(h)) break;
                    h[sizeof(h) - 1] = 0;
                    if (prefix_of(h, dir, dl)) used = 1;
                }
            }
            z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
        }
    }
    z2_raw_svc(SYS_close, bfd, 0, 0, 0, 0, 0);
    return used;
}
// 誰も alive を持っていない mount の名前空間の置き場を片付ける (生きている名前空間の表が指すものは残す)
static void mntns_gc(const char *base) {
    long bfd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)base, O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
    if (bfd < 0) return;
    unsigned char de[2048];
    char dead[16][48];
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
    z2_raw_svc(SYS_close, bfd, 0, 0, 0, 0, 0);
    size_t bl = strlen(base);
    for (int i = 0; i < nd; i++) {
        char dir[Z2P_MAX];
        size_t l = strlen(dead[i]);
        if (bl + 1 + l + 1 > sizeof(dir)) continue;
        memcpy(dir, base, bl); dir[bl] = '/'; memcpy(dir + bl + 1, dead[i], l + 1);
        if (mnt_used_by_live(base, dir, 0)) continue;
        long d = z2_raw_svc(SYS_openat, AT_FDCWD, (long)dir, O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
        if (d >= 0) { ns_rmtree(d, 0); z2_raw_svc(SYS_close, d, 0, 0, 0, 0, 0); }
        z2_raw_svc(SYS_unlinkat, AT_FDCWD, (long)dir, 0x200 /* AT_REMOVEDIR */, 0, 0, 0);
    }
}
static long mnt_base(char *base) {  // .z2k-mnt のホストのパス
    char g[Z2P_MAX];
    long e = to_host("/dev/shm", 1, g);
    if (e < 0) return e;
    size_t bl = strlen(g);
    if (bl + 80 > Z2P_MAX) return -ENAMETOOLONG;
    memcpy(base, g, bl); memcpy(base + bl, "/.z2k-mnt", 10);
    return 0;
}
// 新しい mount の名前空間を作って入る。表は今の写し (本物の unshare と同じ)。共有に戻る
static long mntns_new(void) {
    char base[Z2P_MAX], tmp[Z2P_MAX], fin[Z2P_MAX];
    long e = mnt_base(base);
    if (e < 0) return e;
    size_t bl = strlen(base);
    z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)base, 0700, 0, 0, 0);
    mntns_gc(base);
    struct { long s, ns; } ts = { 0, 0 };
    z2_raw_svc(SYS_clock_gettime, 1 /* CLOCK_MONOTONIC */, (long)&ts, 0, 0, 0, 0);
    char nm[48];
    size_t k = put_dec(nm, (unsigned long)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0));
    nm[k++] = '-';
    k += put_dec(nm + k, (unsigned long)ts.s * 1000000000ul + (unsigned long)ts.ns);
    nm[k] = 0;
    memcpy(tmp, base, bl); memcpy(tmp + bl, "/tmp-", 5); memcpy(tmp + bl + 5, nm, k + 1);
    memcpy(fin, base, bl); memcpy(fin + bl, "/ns-", 4); memcpy(fin + bl + 4, nm, k + 1);
    if ((e = z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)tmp, 0755, 0, 0, 0)) < 0) return e;
    size_t tl = strlen(tmp);
    memcpy(tmp + tl, "/alive", 7);
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)tmp, O_RDWR | O_CREAT, 0600, 0, 0);  // CLOEXEC なし
    if (fd >= 0) {  // 表を書いてから名前を付ける (片付けは ns- だけを見る)
        struct { unsigned long magic; int lock; unsigned int gen; } h = { NS_MNT_MAGIC, 0, 1 };
        z2_raw_svc(SYS_flock, fd, 1 /* LOCK_SH */, 0, 0, 0, 0);
        if ((e = z2_raw_svc(SYS_ftruncate, fd, (long)NS_MNT_MAP, 0, 0, 0, 0)) == 0 &&
            z2_raw_svc(SYS_pwrite64, fd, (long)&g_z2p, sizeof(g_z2p), (long)offsetof(struct mnt_shared, t), 0, 0) != (long)sizeof(g_z2p)) e = -EIO;
        if (e == 0 && z2_raw_svc(SYS_pwrite64, fd, (long)&h, sizeof(h), 0, 0, 0) != (long)sizeof(h)) e = -EIO;
        if (e < 0) { z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); fd = e; z2_raw_svc(SYS_unlinkat, AT_FDCWD, (long)tmp, 0, 0, 0, 0); }
    }
    tmp[tl] = 0;
    if (fd < 0) { z2_raw_svc(SYS_unlinkat, AT_FDCWD, (long)tmp, 0x200, 0, 0, 0); return fd; }
    if ((e = z2_raw_svc(SYS_renameat, AT_FDCWD, (long)tmp, AT_FDCWD, (long)fin, 0, 0)) < 0) {
        z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
        memcpy(tmp + tl, "/alive", 7); z2_raw_svc(SYS_unlinkat, AT_FDCWD, (long)tmp, 0, 0, 0, 0); tmp[tl] = 0;
        z2_raw_svc(SYS_unlinkat, AT_FDCWD, (long)tmp, 0x200, 0, 0, 0);
        return e;
    }
    if (fd != NS_MNT_FD) {
        e = z2_raw_svc(SYS_dup3, fd, NS_MNT_FD, 0, 0, 0, 0);
        z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
        if (e < 0) return e;
    }
    if (mnt_adopt(NS_MNT_FD) < 0) return -EIO;
    g_mnt_private = 0;
    g_mnt_gen = g_mnt_sh->gen;
    return 0;
}
// 最初の起動: rootfs を使うなら、最初の名前空間を作る (作れなければ mount は今までどおり Android に断られる)
static void mntns_init(void) {
    if (g_z2p.root_len) mntns_new();
}
// 起動し直し (起動引数の表を読んだ後): "M" があれば NS_MNT_FD を写し、"P" でなければ共有の表を写す
static void mnt_carry_in(void) {
    if (!g_mnt_carry) return;
    if (mnt_adopt(NS_MNT_FD) < 0) { g_mnt_dir[0] = 0; g_mnt_sh = 0; g_mnt_private = 0; return; }
    if (!g_mnt_private) { mnt_lock(); mnt_pull(); mnt_unlock(); }
}
// exec の前: NS_MNT_FD が閉じられていたら alive を開き直す (共有ロックも持ち直す)。"M" を付けるか
static int mnt_carry_out(void) {
    if (!g_mnt_dir[0]) return 0;
    unsigned long st[16];
    if (z2_raw_svc(SYS_fstat, NS_MNT_FD, (long)st, 0, 0, 0, 0) == 0 && st[1] == g_mnt_ino) return 1;
    char p[Z2P_MAX];
    size_t l = strlen(g_mnt_dir);
    memcpy(p, g_mnt_dir, l); memcpy(p + l, "/alive", 7);
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDWR, 0, 0, 0);
    if (fd < 0) return 0;
    z2_raw_svc(SYS_flock, fd, 1 /* LOCK_SH */, 0, 0, 0, 0);
    if (fd != NS_MNT_FD) { z2_raw_svc(SYS_dup3, fd, NS_MNT_FD, 0, 0, 0, 0); z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); }
    return 1;
}
// tmpfs などの中身の置き場を作る (out にホストのパス)
static long mnt_backing(char *out) {
    long e;
    size_t l = strlen(g_mnt_dir);
    if (!l) return -ENOSYS;
    if (l + 32 > Z2P_MAX) return -ENAMETOOLONG;
    for (int tries = 0; tries < 1000; tries++) {
        memcpy(out, g_mnt_dir, l); memcpy(out + l, "/t", 2);
        size_t k = l + 2 + put_dec(out + l + 2, (unsigned long)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0));
        out[k++] = '.';
        k += put_dec(out + k, (unsigned long)__atomic_add_fetch(&g_mnt_seq, 1, __ATOMIC_RELAXED));
        out[k] = 0;
        e = z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)out, 01777, 0, 0, 0);
        if (e != -EEXIST) return e;
    }
    return -EEXIST;
}
static const char *strchr_(const char *s, char c) { for (; *s; s++) if (*s == c) return s; return 0; }
static const char *strrchr_(const char *s, char c) { const char *r = 0; for (; *s; s++) if (*s == c) r = s; return r; }
static int mnt_is_backing(const char *host) {  // 置き場の中の t<番号> そのものか
    size_t l = strlen(g_mnt_dir);
    return l && !memcmp(host, g_mnt_dir, l) && host[l] == '/' && host[l + 1] == 't' && !strchr_(host + l + 1, '/');
}
static void mnt_drop_backing(const char *host) {  // umount した tmpfs の中身を消す (ほかの名前空間が写していれば残す)
    if (!mnt_is_backing(host)) return;
    char base[Z2P_MAX];
    size_t l = strlen(g_mnt_dir);
    const char *self = strrchr_(g_mnt_dir, '/');
    if (!self || (size_t)(self - g_mnt_dir) >= sizeof(base)) return;
    memcpy(base, g_mnt_dir, (size_t)(self - g_mnt_dir)); base[self - g_mnt_dir] = 0;
    (void)l;
    if (mnt_used_by_live(base, host, self + 1)) return;
    long d = z2_raw_svc(SYS_openat, AT_FDCWD, (long)host, O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
    if (d >= 0) { ns_rmtree(d, 0); z2_raw_svc(SYS_close, d, 0, 0, 0, 0, 0); }
    z2_raw_svc(SYS_unlinkat, AT_FDCWD, (long)host, 0x200, 0, 0, 0);
}
static int mnt_find(const char *g) {  // ゲストのパスがちょうどそこにあるバインドの番号 (無ければ -1)
    size_t gl = strlen(g);
    for (int i = g_z2p.nbinds - 1; i >= 0; i--)
        if (g_z2p.binds[i].glen == gl && !memcmp(g_z2p.binds[i].guest, g, gl)) return i;
    return -1;
}
static void mnt_remove(int i) {
    for (int j = i; j + 1 < g_z2p.nbinds; j++) g_z2p.binds[j] = g_z2p.binds[j + 1];
    g_z2p.nbinds--;
}
// g の下 (g 自身は含めない) のバインドのうち、表の after 番より後のものを外す。表は重ねた順なので、
// umount では「外す mount より後に、その中へ重ねたもの」だけが一緒に外れる (pivot_root . . の後の umount -l . で、
// 新しい / の下の /usr などが残る)
static void mnt_remove_under(const char *g, int drop, int after) {
    size_t gl = strlen(g);
    for (int i = g_z2p.nbinds - 1; i > after; i--) {
        struct z2p_bind *b = &g_z2p.binds[i];
        if (b->glen > gl && prefix_of(b->guest, g, gl)) {
            char host[sizeof(b->host)];
            memcpy(host, b->host, b->hlen + 1);
            mnt_remove(i);
            if (drop) mnt_drop_backing(host);
        }
    }
}
static long mnt_add(const char *host, const char *guest, int raw) {
    // /proc・/sys などから写したものは中もカーネルに任せる (中のリンクがホストのパスを指す)
    return z2p_add_bind(host, guest, raw) == 0 ? 0 : -ENOMEM;
}
static int mnt_exists(const char *host) {
    unsigned long st[16];
    return z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)host, (long)st, 0, 0, 0) == 0;
}
#define MS_RDONLY_ 1ul
#define MS_REMOUNT_ 32ul
#define MS_BIND_ 4096ul
#define MS_MOVE_ 8192ul
#define MS_REC_ 16384ul
#define MS_PROPAGATION_ ((1ul << 17) | (1ul << 18) | (1ul << 19) | (1ul << 20))  // UNBINDABLE・PRIVATE・SLAVE・SHARED

// mount の中身 (表をロックした中で呼ぶ)。答えの errno (0 = 成功。表を書き換えた)
static long mnt_mount_do(const char *src, const char *tgt, const char *type, unsigned long fl) {
    char th[Z2P_MAX], tg[Z2P_MAX], sh[Z2P_MAX], sg[Z2P_MAX];
    long e = z2p_resolve_at2(AT_FDCWD, tgt, 1, th, tg);
    if (e < 0) return e;
    if (!mnt_exists(th)) return -ENOENT;
    if ((fl & MS_PROPAGATION_) && !(fl & (MS_BIND_ | MS_MOVE_ | MS_REMOUNT_))) return 0;  // 伝わり方の指定
    if (fl & MS_REMOUNT_) return 0;  // 読み専用などの付け直し (⚠ 読み専用は強制しない)
    if (fl & (MS_BIND_ | MS_MOVE_)) {
        if (!src) return -EFAULT;
        if ((e = z2p_resolve_at2(AT_FDCWD, src, 1, sh, sg)) < 0) return e;
        if (!mnt_exists(sh)) return -ENOENT;
        size_t sl = strlen(sg), tl = strlen(tg);
        if (fl & MS_MOVE_) {  // src にあるバインドと、その下のものを target へ動かす
            if (mnt_find(sg) < 0) return -EINVAL;
            for (int j = 0; j < g_z2p.nbinds; j++) {
                struct z2p_bind *b = &g_z2p.binds[j];
                if (!prefix_of(b->guest, sg, sl)) continue;
                char ng[Z2P_MAX];
                size_t rest = b->glen - sl;
                if (tl + rest + 1 > sizeof(b->guest)) return -ENAMETOOLONG;
                memcpy(ng, tg, tl); memcpy(ng + tl, b->guest + sl, rest + 1);
                memcpy(b->guest, ng, tl + rest + 1); b->glen = tl + rest;
            }
            return 0;
        }
        // bind: 写し元の中 (/proc など、中をカーネルに任せる場所) なら写し先もそうする
        struct z2p_bind snap[16];  // --rbind で写す下のバインド (処理役のスタックに乗るので 16 まで)
        int ns = 0;
        if (fl & MS_REC_)  // 表に足す前に控える
            for (int j = 0; j < g_z2p.nbinds && ns < 16; j++)
                if (g_z2p.binds[j].glen > sl && prefix_of(g_z2p.binds[j].guest, sg, sl)) snap[ns++] = g_z2p.binds[j];
        if ((e = mnt_add(sh, tg, z2p_in_bind(sg))) < 0) return e;
        for (int j = 0; j < ns; j++) {
            char ng[Z2P_MAX];
            size_t rest = snap[j].glen - sl;
            if (tl + rest + 1 > sizeof(ng)) continue;
            memcpy(ng, tg, tl); memcpy(ng + tl, snap[j].guest + sl, rest + 1);
            if (tl == 1) memmove(ng, ng + 1, rest + 1);  // target が "/" のとき
            mnt_add(snap[j].host, ng, snap[j].raw);
        }
        return 0;
    }
    if (!type) return -EFAULT;
    if (streq(type, "proc")) return mnt_add("/proc", tg, 1);
    if (streq(type, "sysfs")) return mnt_add("/sys", tg, 1);
    if (streq(type, "devpts")) return mnt_add("/dev/pts", tg, 1);
    if (streq(type, "devtmpfs")) return mnt_add("/dev", tg, 1);
    if (streq(type, "tmpfs") || streq(type, "ramfs") || streq(type, "mqueue") || streq(type, "cgroup") ||
        streq(type, "cgroup2") || streq(type, "binfmt_misc") || streq(type, "configfs") || streq(type, "debugfs") ||
        streq(type, "securityfs") || streq(type, "pstore") || streq(type, "bpf") || streq(type, "tracefs") ||
        streq(type, "hugetlbfs") || streq(type, "fusectl")) {
        // 空のフォルダから始まるもの (⚠ mqueue・cgroup などは中身を持たない空のフォルダ。L1)
        char bk[Z2P_MAX];
        if ((e = mnt_backing(bk)) < 0) return e;
        mnt_remove_under(tg, 0, -1);  // 下にあったものは隠れる (本物は残るが見えない。表からは外す)
        e = mnt_add(bk, tg, 0);
        if (e < 0) mnt_drop_backing(bk);
        return e;
    }
    return -ENODEV;  // overlay などはまだ (段階 4 の OverlayFS の小計画)
}
// mount(src, target, type, flags, data)。FUSE (z2fuse.h の fz_mount) の後に呼ぶ。受け持ったら 1
// rootfs を使わない・置き場が無いときは受け持たない (今までどおり Android が断る)
static int mnt_mount(unsigned long long *r) {
    if (!g_z2p.root_len || !g_mnt_dir[0]) return 0;
    if (!r[1]) { r[0] = (unsigned long long)-EFAULT; return 1; }
    if (!ns_priv()) { r[0] = (unsigned long long)-EPERM; return 1; }
    mnt_begin();
    long e = mnt_mount_do((const char *)r[0], (const char *)r[1], (const char *)r[2], r[3]);
    mnt_end(e == 0);
    r[0] = (unsigned long long)e;
    return 1;
}
static long mnt_umount_do(const char *tgt, unsigned long fl) {
    char th[Z2P_MAX], tg[Z2P_MAX];
    long e = z2p_resolve_at2(AT_FDCWD, tgt, !(fl & 8 /* UMOUNT_NOFOLLOW */), th, tg);
    if (e < 0) return e;
    int i = mnt_find(tg);
    if (i < 0) return -EINVAL;
    char host[sizeof(g_z2p.binds[0].host)];
    memcpy(host, g_z2p.binds[i].host, g_z2p.binds[i].hlen + 1);
    mnt_remove_under(tg, 1, i);  // (i より前は動かないので、i はそのまま)
    mnt_remove(i);
    if (mnt_find(tg) < 0) mnt_drop_backing(host);  // 同じ場所に重ねたものが残っていなければ
    return 0;
}
// umount2(target, flags)。FUSE の後に呼ぶ
static int mnt_umount(unsigned long long *r) {
    if (!g_z2p.root_len || !g_mnt_dir[0]) return 0;
    if (!r[0]) { r[0] = (unsigned long long)-EFAULT; return 1; }
    if (!ns_priv()) { r[0] = (unsigned long long)-EPERM; return 1; }
    mnt_begin();
    long e = mnt_umount_do((const char *)r[0], r[1]);
    mnt_end(e == 0);
    r[0] = (unsigned long long)e;
    return 1;
}
static long mnt_pivot_do(const char *newp, const char *oldp) {
    char nh[Z2P_MAX], ng[Z2P_MAX], oh[Z2P_MAX], og[Z2P_MAX];
    long e = z2p_resolve_at2(AT_FDCWD, newp, 1, nh, ng);
    if (e == 0) e = z2p_resolve_at2(AT_FDCWD, oldp, 1, oh, og);
    if (e < 0) return e;
    size_t nl = strlen(ng), ol = strlen(og);
    if (!(nl == 1 || prefix_of(og, ng, nl))) return -EINVAL;  // put_old は new_root の下
    unsigned long st[16];
    if (z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)nh, (long)st, 0, 0, 0) < 0 || (((unsigned int *)st)[4] & 0170000) != 0040000) return -ENOTDIR;
    char old_root[Z2P_MAX], rel[Z2P_MAX];
    memcpy(old_root, g_z2p.root, g_z2p.root_len + 1);
    if (nl == 1) memcpy(rel, og, ol + 1);
    else if (ol == nl) { rel[0] = '/'; rel[1] = 0; }
    else memcpy(rel, og + nl, ol - nl + 1);
    // new_root の下のバインドは位置をずらして残し、外のものは外す (z2p_chroot)。前の / を put_old へ
    z2p_canon(nh, sizeof(nh));
    z2p_chroot(ng, nh);
    if (old_root[0]) mnt_add(old_root, rel, 0);
    memcpy(g_root_arg, g_z2p.root, g_z2p.root_len + 1);  // exec し直しへ
    return 0;
}
// pivot_root(new_root, put_old): new_root を / にし、前の / を put_old に差し込む (同じ名前空間の仲間にも効く)
static int mnt_pivot(unsigned long long *r) {
    if (!r[0] || !r[1]) { r[0] = (unsigned long long)-EFAULT; return 1; }
    if (!ns_priv()) { r[0] = (unsigned long long)-EPERM; return 1; }
    if (!g_z2p.root_len) { r[0] = (unsigned long long)-EINVAL; return 1; }
    mnt_begin();
    long e = mnt_pivot_do((const char *)r[0], (const char *)r[1]);
    mnt_end(e == 0);
    r[0] = (unsigned long long)e;
    return 1;
}

// 頼まれた名前空間に入る (unshare と clone の子)
static long mntns_new(void);
static long ns_enter(unsigned long fl) {
    long e = 0;
    if ((fl & CLONE_NEWNS_) && (e = mntns_new()) < 0) return e;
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
    case 41: return mnt_pivot(r);  // pivot_root (§ns の mount)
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
    if ((!g_uts && !g_ipcns_dir[0] && !g_mnt_dir[0]) || !p) return 0;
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
    else if (streq(tail, "mnt") && g_mnt_dir[0]) ino = g_mnt_ino;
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
