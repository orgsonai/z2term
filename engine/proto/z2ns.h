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
// いまあるもの: UTS (ホスト名・ドメイン名)・IPC (SysV IPC と POSIX のキュー)・mount (バインドの表を名前空間で共有)・pid (下の節)。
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
#define CLONE_NEWNET_ 0x40000000ul    // net 名前空間 (§vnet・z2net.h)
#define CLONE_NEWUTS_ 0x04000000ul
#define CLONE_NEWIPC_ 0x08000000ul
#define NS_SUP_ (CLONE_NEWNS_ | CLONE_NEWUTS_ | CLONE_NEWIPC_ | CLONE_NEWNET_)  // 受け持つ名前空間 (ns_enter で入る)
#define NS_SUP2_ (NS_SUP_ | 0x20000000ul /* CLONE_NEWPID */)    // pid も含めた、受け持つ名前空間
#define CLONE_NEWUSER_ 0x10000000ul   // user 名前空間 (§userns・z2k.c。root の見せかけのときだけ受け持つ)
#define NS_SUP3_ (NS_SUP2_ | CLONE_NEWUSER_)                       // user も含めた、受け持つ名前空間
#define CLONE_NEWCGROUP_ 0x02000000ul // cgroup 名前空間: 受けるが何もしない (cgroup は §cg の見せかけを全員で共有。podman は既定で作る)
#define NS_SUP4_ (NS_SUP3_ | CLONE_NEWCGROUP_)                     // cgroup も含めた、受け取るビット
#define NS_ALL_ 0x7e020080ul          // CLONE_NEWNS・NEWCGROUP・NEWUTS・NEWIPC・NEWUSER・NEWPID・NEWNET・NEWTIME (unshare)
#define NS_CLONE_ 0x7e020000ul        // clone で使える名前空間のビット (0x80 は clone では終わりのシグナルの一部)

// 名前空間の表 (memfd を MAP_SHARED で写したもの) の鍵。中身は持ち主のスレッドの番号 (0 = 空き)。
// 処理役の中で鍵を持ったまま SIGKILL で終わる (crun は exit_group に入った子へ SIGKILL を送る) と誰も外せず、
// 同じ名前空間の全員が入り口 (mnt_sync) で止まっていた。しばらく空かなければ持ち主を /proc で確かめ、
// 居ない・ゾンビなら引き取る (⚠ 書き換えの途中で終わった表はそのまま使う)
static int ns_owner_dead(int tid) {
    char p[32] = "/proc/", d[12];
    int n = 0, k = 6;
    unsigned v = (unsigned)tid;
    do { d[n++] = (char)('0' + v % 10); v /= 10; } while (v);
    while (n) p[k++] = d[--n];
    memcpy(p + k, "/stat", 6);
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    if (fd == -ENOENT || fd == -ESRCH) return 1;
    if (fd < 0) return 0;
    char b[256];
    long r = z2_raw_svc(SYS_read, fd, (long)b, sizeof(b) - 1, 0, 0, 0);
    z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    if (r <= 0) return r == -ESRCH;
    b[r] = 0;
    char *q = 0;
    for (char *s = b; *s; s++) if (*s == ')') q = s;  // 名前に ) が入っても最後の ) の後
    return q && q[1] == ' ' && (q[2] == 'Z' || q[2] == 'X');
}
// ⚠ 鍵を持っている間はシグナルを止める (1.0.304)。処理役の中で鍵を持っている間にシグナル (SIGCHLD など) が割り込み、
// プログラムのシグナルの処理が出した syscall が捕まると、入れ子の処理役が同じ鍵を取りに行き、自分を待ち続けていた
// (bash・conmon が sched_yield を回り続け、鍵の値は自分の tid)。処理役の中全体では止めない (代わりに呼んだ read などが
// Ctrl-C で抜けなくなる)。入れ子は一番外の分のマスクを覚えて、最後に外すときに戻す (スレッドごと)
#define NS_LKM_MAX 64
static struct { int tid, depth; unsigned long mask; } g_lkm[NS_LKM_MAX];
static int ns_lkm_slot(int tid, int add) {  // シグナルを止めてから呼ぶ (割り込まれない)
    int fr = -1;
    for (int i = 0; i < NS_LKM_MAX; i++) {
        if (g_lkm[i].tid == tid) return i;
        if (!g_lkm[i].tid && fr < 0) fr = i;
    }
    if (add && fr >= 0) { g_lkm[fr].tid = tid; g_lkm[fr].depth = 0; return fr; }
    return -1;
}
static void ns_lock(int *l) {
    int me = (int)z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0);
    unsigned long all = ~0ul, old = 0;
    z2_raw_svc(SYS_rt_sigprocmask, 0 /* SIG_BLOCK */, (long)&all, (long)&old, 8, 0, 0);
    int si = ns_lkm_slot(me, 1);
    if (si >= 0) { if (g_lkm[si].depth++ == 0) g_lkm[si].mask = old; }
    for (unsigned k = 1;; k++) {
        int c = 0;
        if (__atomic_compare_exchange_n(l, &c, me, 0, __ATOMIC_ACQUIRE, __ATOMIC_RELAXED)) return;
        if (!(k & 255) && c > 1 && ns_owner_dead(c) &&
            __atomic_compare_exchange_n(l, &c, me, 0, __ATOMIC_ACQUIRE, __ATOMIC_RELAXED)) return;
        z2_raw_svc(SYS_sched_yield, 0, 0, 0, 0, 0, 0);
    }
}
static void ns_unlock(int *l) {
    __atomic_store_n(l, 0, __ATOMIC_RELEASE);
    int me = (int)z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0);
    int si = ns_lkm_slot(me, 0);
    if (si < 0 || g_lkm[si].depth <= 0) return;  // (表が溢れていたら止めたまま: 処理役から戻るときに元のマスクに戻る)
    if (--g_lkm[si].depth == 0) {
        unsigned long m = g_lkm[si].mask;
        g_lkm[si].tid = 0;
        z2_raw_svc(SYS_rt_sigprocmask, 2 /* SIG_SETMASK */, (long)&m, 0, 8, 0, 0);
    }
}

struct uts_ns { unsigned long magic; int lock; int pad; char host[65]; char dom[65]; };
static struct uts_ns *g_uts;          // 0 = 最初の (Android の) 名前空間
static unsigned long g_uts_ino;       // その memfd の inode 番号
static int g_uts_filter;              // uname などのフィルタを入れた (フィルタは fork・exec を越えて残る)
// g_uts_carry (z2k.c): 起動し直し: "U" で NS_UTS_FD を受け取った

static void uts_lock(void) { ns_lock(&g_uts->lock); }
static void uts_unlock(void) { ns_unlock(&g_uts->lock); }
static int ns_priv(void) { return g_fakeroot && (g_cred.capeff || g_cred.uid[CR_EFF] == 0); }  // CAP_SYS_ADMIN の代わり

static int uts_map(long fd) {  // fd の memfd を写す。中身が UTS の名前空間でなければ -1
    unsigned long st[Z2ST_WORDS];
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
    static const int nrs[] = { SYS_uname, SYS_sethostname, SYS_setdomainname };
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
    long fd = z2_raw_svc(SYS_memfd_create, (long)"z2k-uts", 0, 0, 0, 0, 0);  // CLOEXEC なし (exec で引き継ぐ)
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
    unsigned long st[Z2ST_WORDS];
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
    unsigned long st[Z2ST_WORDS];
    if (z2_raw_svc(SYS_fstat, NS_UTS_FD, (long)st, 0, 0, 0, 0) == 0 && st[1] == g_uts_ino) return carry_keep(NS_UTS_FD);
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
                // 書き込み禁止のフォルダ (コンテナのイメージを展開した dr-xr-xr-x など) は中身を消せない。消すので先に開ける
                // (1.1.37。それまでは消せずに残り、名前空間のフォルダが片付かないまま溜まっていた)
                z2_raw_svc(SYS_fchmodat, dfd, (long)dn, 0700, 0, 0, 0);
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
// 名前空間のフォルダ dn に、まだ生きている mount の名前空間からの bind の印 (pin-<mount の名前空間のフォルダ>) があるか
// (§vnet: mount --bind /proc/<pid>/ns/net <ファイル>。本物も bind が残っている間は名前空間が残る)。死んだ印は消す
static int ns_pinned(const char *base, long bfd, const char *dn) {
    long d = z2_raw_svc(SYS_openat, bfd, (long)dn, O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
    if (d < 0) return 0;
    unsigned char de[2048];
    long n;
    int pinned = 0;
    size_t bl = strlen(base);
    while (bl && base[bl - 1] != '/') bl--;  // 親 (/dev/shm/) まで
    while (!pinned && (n = z2_raw_svc(SYS_getdents64, d, (long)de, sizeof(de), 0, 0, 0)) > 0) {
        for (long off = 0; off < n && !pinned;) {
            unsigned short reclen = *(unsigned short *)(de + off + 16);
            const char *pn = (const char *)(de + off + 19);
            off += reclen;
            if (!startswith(pn, "pin-") || strlen(pn) > 64 || bl + 90 > Z2P_MAX) continue;
            char mp[Z2P_MAX];
            size_t o = bl;
            memcpy(mp, base, bl);
            o += put_str_raw(mp + o, ".z2k-mnt/");
            o += put_str_raw(mp + o, pn + 4);
            put_str_raw(mp + o, "/alive");
            long m = z2_raw_svc(SYS_openat, AT_FDCWD, (long)mp, O_RDONLY | O_CLOEXEC, 0, 0, 0);
            if (m < 0) { z2_raw_svc(SYS_unlinkat, d, (long)pn, 0, 0, 0, 0); continue; }  // mount の名前空間はもう無い
            if (z2_raw_svc(SYS_flock, m, 2 /* LOCK_EX */ | 4 /* LOCK_NB */, 0, 0, 0, 0) != 0) pinned = 1;  // 誰かが持っている = 生きている
            else z2_raw_svc(SYS_unlinkat, d, (long)pn, 0, 0, 0, 0);
            z2_raw_svc(SYS_close, m, 0, 0, 0, 0, 0);
        }
    }
    z2_raw_svc(SYS_close, d, 0, 0, 0, 0, 0);
    return pinned;
}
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
            if (!startswith(dn, "ns-") || strlen(dn) >= 48 || streq(dn, "ns-host")) continue;  // ns-host: 最初の名前空間に重ねた表 (片付けない・§vnet N4)
            char al[64];
            size_t l = strlen(dn);
            memcpy(al, dn, l); memcpy(al + l, "/alive", 7);
            long fd = z2_raw_svc(SYS_openat, bfd, (long)al, O_RDONLY | O_CLOEXEC, 0, 0, 0);
            if (fd < 0) continue;
            if (z2_raw_svc(SYS_flock, fd, 2 /* LOCK_EX */ | 4 /* LOCK_NB */, 0, 0, 0, 0) == 0 && !ns_pinned(base, bfd, dn)) { memcpy(dead[nd], dn, l + 1); nd++; }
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
    unsigned long st[Z2ST_WORDS];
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
    unsigned long st[Z2ST_WORDS];
    if (z2_raw_svc(SYS_fstat, NS_IPC_FD, (long)st, 0, 0, 0, 0) == 0 && st[1] == g_ipcns_ino) return carry_keep(NS_IPC_FD);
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
#define NS_MNT_MAGIC 0x025a326d6e74ul // "Z2mnt" + 版 2 (1.1.28 で表の大きさが変わった。古い大きさの表を写さない)
#define NS_MNT_MAP 262144ul           // 共有の表の大きさ (16KB ページでも割り切れる。1.1.28 で 128 組にしたので 256KB)
// procpid: この名前空間の /proc を mount した pid の名前空間の alive のパス (空 = 最初の名前空間の /proc)。setns(mnt) で入った
// 外のプロセスの /proc の見え方に使う (1.1.47・podman top)。表の後ろに足したので、前の版が作った表では 0 (= 空) のまま
struct mnt_shared { unsigned long magic; int lock; unsigned int gen; struct z2p_ctx t; char procpid[512]; };
_Static_assert(sizeof(struct mnt_shared) <= NS_MNT_MAP, "mount の表が大きすぎる");
static struct mnt_shared *g_mnt_sh;   // 0 = 共有の表が無い (rootfs を使わない・作れなかった)
static unsigned int g_mnt_gen;        // 写した表の世代
static int g_mnt_private;             // 1 = 共有から外れた (chroot・Z2ROOT_ROOTFS=)。"P"
static char g_mnt_dir[Z2P_MAX];       // 置き場 (空 = まだ無い)。mount の名前空間の番号は alive の inode
static unsigned long g_mnt_ino;
static unsigned int g_mnt_seq;
// g_mnt_carry (z2k.c): 起動し直し: "M" で NS_MNT_FD を受け取った

static int mnt_shared_on(void) { return g_mnt_sh && !g_mnt_private && !fs_thread_has_root(); }  // 自分の写しを持つスレッド (z2k.c の fs_thread_*) は共有しない
static int mnt_is_private(void) { return g_mnt_private; }
static void mnt_lock(void) { ns_lock(&g_mnt_sh->lock); }
static void mnt_unlock(void) { ns_unlock(&g_mnt_sh->lock); }
static void mnt_pull(void) {  // ロックを持って呼ぶ。使っていない置き場へ写してから指し替える (z2path.h の g_z2p_pub)
    struct z2p_ctx *s = z2p_spare();
    if (s) { memcpy(s, &g_mnt_sh->t, sizeof(*s)); __atomic_store_n(&g_z2p_pub, s, __ATOMIC_RELEASE); }
    else memcpy(z2p_pub(), &g_mnt_sh->t, sizeof(struct z2p_ctx));  // 置き場を作れない: 今までどおり
    g_mnt_gen = g_mnt_sh->gen;
}
// 処理役の入り口: 同じ名前空間のほかのプロセスが表を書き換えていたら写し直す
static void mnt_sync(void) {
    if (!mnt_shared_on() || __atomic_load_n(&g_mnt_sh->gen, __ATOMIC_ACQUIRE) == g_mnt_gen) return;
    mnt_lock(); mnt_pull(); mnt_unlock();
}
// exec の引数を組む間に表が指し替わっても、件数・パス・属性は同じ写しから渡す。
static void mnt_exec_snapshot(struct z2p_ctx *snapshot) {
    int shared = mnt_shared_on();
    if (shared) mnt_lock();
    const struct z2p_ctx *current = z2p_cur();
    snapshot->root_len = current->root_len;
    memcpy(snapshot->root, current->root, snapshot->root_len + 1);
    snapshot->nbinds = current->nbinds;
    memcpy(snapshot->binds, current->binds, (size_t)snapshot->nbinds * sizeof(snapshot->binds[0]));
    if (shared) mnt_unlock();
}
// mount の間: 共有の表を使っていない置き場へ写し、このスレッドだけがそこを見て書き換える。終わったら共有の表へ出してから指し替える
static int g_mnt_began;  // mnt_begin で共有の表のロックを取ったスレッド (mnt_end が対で外す。ロックの中でだけ変わる)
static void mnt_begin(void) {
    if (!mnt_shared_on()) return;
    int tid = (int)z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0);
    mnt_lock();
    struct z2p_ctx *s = z2p_spare();
    if (s) {
        memcpy(s, &g_mnt_sh->t, sizeof(*s));
        g_z2p_wbuf = s;
        __atomic_store_n(&g_z2p_wtid, tid, __ATOMIC_RELEASE);
    } else mnt_pull();
    g_mnt_gen = g_mnt_sh->gen;
    __atomic_store_n(&g_mnt_began, tid, __ATOMIC_RELEASE);
}
static void mnt_end(int changed) {
    int tid = (int)z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0);
    if (!g_mnt_sh || __atomic_load_n(&g_mnt_began, __ATOMIC_ACQUIRE) != tid) return;
    __atomic_store_n(&g_mnt_began, 0, __ATOMIC_RELEASE);
    struct z2p_ctx *s = __atomic_load_n(&g_z2p_wtid, __ATOMIC_ACQUIRE) ? g_z2p_wbuf : 0;
    if (changed) {
        memcpy(&g_mnt_sh->t, s ? s : z2p_pub(), sizeof(struct z2p_ctx));
        g_mnt_gen = g_mnt_sh->gen + 1;
        __atomic_store_n(&g_mnt_sh->gen, g_mnt_gen, __ATOMIC_RELEASE);
    }
    if (s) {  // 書き換えなくても共有の表の新しい写し
        __atomic_store_n(&g_z2p_pub, s, __ATOMIC_RELEASE);
        __atomic_store_n(&g_z2p_wtid, 0, __ATOMIC_RELEASE);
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
    unsigned long st[Z2ST_WORDS];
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

static long pid_thread_view_join(int i, const char *path);  // §pid
// CLONE_FS を分けたスレッドの setns(mnt) (1.1.32): 相手のマウントと /proc の見え方をそのスレッドに写す。
// 本物でも CLONE_FS を分けたスレッドの setns(CLONE_NEWNS) はそのスレッドだけを動かす。runc 1.5 は mount の元を作るスレッドで
// unshare(CLONE_FS) → setns(コンテナの mnt) をするので、プロセスの表まで替えると、主スレッドが状態のフォルダ
// (/run/runc/<id>) をコンテナの中で探して「unable to store init state: … no such file or directory」で止まっていた
static long mnt_thread_join(long fd) {
    int i = fs_thread_slot();
    if (i < 0 || !g_z2pov[i].c) return -EINVAL;
    unsigned long st[Z2ST_WORDS];
    if (z2_raw_svc(SYS_fstat, fd, (long)st, 0, 0, 0, 0) < 0 || (unsigned long)((long *)st)[6] < sizeof(struct mnt_shared)) return -EINVAL;
    long a = z2_raw_svc(SYS_mmap, 0, (long)NS_MNT_MAP, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (a < 0 && a > -4096) return -EINVAL;
    struct mnt_shared *m = (struct mnt_shared *)a;
    long e = 0;
    if (m->magic != NS_MNT_MAGIC) e = -EINVAL;
    else {
        ns_lock(&m->lock);
        char path[sizeof(m->procpid)];
        memcpy(path, m->procpid, sizeof(path));
        path[sizeof(path) - 1] = 0;
        e = pid_thread_view_join(i, path);
        if (e == 0) memcpy(g_z2pov[i].c, &m->t, sizeof(struct z2p_ctx));
        ns_unlock(&m->lock);
        if (e == 0) z2_raw_svc(SYS_chdir, (long)g_z2pov[i].c->root, 0, 0, 0, 0, 0);
    }
    z2_raw_svc(SYS_munmap, a, (long)NS_MNT_MAP, 0, 0, 0, 0);
    return e;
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
// fixed: 決まった名前 (ns-<fixed>) で作る (最初の名前空間・mntns_join_host)。もうあれば -EEXIST
static long mntns_new_named(const char *fixed);
static long mntns_new(void) { return mntns_new_named(0); }
static long mntns_new_named(const char *fixed) {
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
    if (fixed) { size_t fl = strlen(fixed); memcpy(fin, base, bl); memcpy(fin + bl, "/ns-", 4); memcpy(fin + bl + 4, fixed, fl + 1); }
    else { memcpy(fin, base, bl); memcpy(fin + bl, "/ns-", 4); memcpy(fin + bl + 4, nm, k + 1); }
    if ((e = z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)tmp, 0755, 0, 0, 0)) < 0) return e;
    size_t tl = strlen(tmp);
    memcpy(tmp + tl, "/alive", 7);
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)tmp, O_RDWR | O_CREAT, 0600, 0, 0);  // CLOEXEC なし
    if (fd >= 0) {  // 表を書いてから名前を付ける (片付けは ns- だけを見る)
        struct { unsigned long magic; int lock; unsigned int gen; } h = { NS_MNT_MAGIC, 0, 1 };
        z2_raw_svc(SYS_flock, fd, 1 /* LOCK_SH */, 0, 0, 0, 0);
        if ((e = z2_raw_svc(SYS_ftruncate, fd, (long)NS_MNT_MAP, 0, 0, 0, 0)) == 0 &&
            z2_raw_svc(SYS_pwrite64, fd, (long)&g_z2p, sizeof(g_z2p), (long)offsetof(struct mnt_shared, t), 0, 0) != (long)sizeof(g_z2p)) e = -EIO;
        // /proc は写した mount と同じ pid の名前空間のまま (本物も新しい名前空間は元の mount を写す)
        if (e == 0 && g_mnt_sh && g_mnt_sh->procpid[0] &&
            z2_raw_svc(SYS_pwrite64, fd, (long)g_mnt_sh->procpid, sizeof(g_mnt_sh->procpid), (long)offsetof(struct mnt_shared, procpid), 0, 0) !=
                (long)sizeof(g_mnt_sh->procpid)) e = -EIO;
        if (e == 0 && z2_raw_svc(SYS_pwrite64, fd, (long)&h, sizeof(h), 0, 0, 0) != (long)sizeof(h)) e = -EIO;
        if (e < 0) { z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); fd = e; z2_raw_svc(SYS_unlinkat, AT_FDCWD, (long)tmp, 0, 0, 0, 0); }
    }
    tmp[tl] = 0;
    if (fd < 0) { z2_raw_svc(SYS_unlinkat, AT_FDCWD, (long)tmp, 0x200, 0, 0, 0); return fd; }
    if ((e = z2_raw_svc(SYS_renameat, AT_FDCWD, (long)tmp, AT_FDCWD, (long)fin, 0, 0)) < 0) {
        z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
        memcpy(tmp + tl, "/alive", 7); z2_raw_svc(SYS_unlinkat, AT_FDCWD, (long)tmp, 0, 0, 0, 0); tmp[tl] = 0;
        z2_raw_svc(SYS_unlinkat, AT_FDCWD, (long)tmp, 0x200, 0, 0, 0);
        return (fixed && (e == -ENOTEMPTY || e == -EEXIST)) ? -EEXIST : e;  // 先にほかのプロセスが作った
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
// 最初の名前空間に、自分の起動引数の bind を反映する (mntns_join_host)。同じ場所の起動のもの (mnt = 0) は今の設定で上書き・
// 無ければ足す。mount(2) で足した同じ場所のもの (人の mount) は上書きしない
static void mnt_merge_launch(void) {
    mnt_lock();
    struct z2p_ctx *t = &g_mnt_sh->t;
    const struct z2p_ctx *l = z2p_pub();  // まだ写していないので起動引数の表
    int changed = 0;
    for (int i = 0; i < l->nbinds; i++) {
        const struct z2p_bind *b = &l->binds[i];
        int j = -1, user = 0;
        for (int k = 0; k < t->nbinds; k++)
            if (t->binds[k].glen == b->glen && !memcmp(t->binds[k].guest, b->guest, b->glen)) { if (t->binds[k].mnt) user = 1; else j = k; }
        if (j >= 0) {
            if (t->binds[j].hlen != b->hlen || memcmp(t->binds[j].host, b->host, b->hlen) || t->binds[j].raw != b->raw) { t->binds[j] = *b; changed = 1; }
        } else if (!user && t->nbinds < Z2P_MAX_BINDS) { t->binds[t->nbinds++] = *b; changed = 1; }
    }
    if (changed) __atomic_store_n(&g_mnt_sh->gen, g_mnt_sh->gen + 1, __ATOMIC_RELEASE);
    mnt_pull();
    mnt_unlock();
}
// 同じ OS (rootfs) の最初の名前空間 (ns-host0) に入る。無ければ作る。0 か負の値
// ⚠ 1.1.28 までは z2k を起こすたびに (タブ・ssh のログインごとに) 新しい名前空間を作っていたので、あるタブで足した mount が
//   ほかのタブから見えなかった (ssh で起こしたコンテナをタブで podman stop すると、/run/netns/netns-… が中身の無いファイルに
//   見えて「netavark: setns: IO error: Invalid argument」)。本物のホストの mount はどのシェルからも同じ。
//   誰も持たなくなった表は mntns_gc が片付ける (アプリが起動し直したときも。本物の再起動と同じく mount は全部消える)
static long mntns_join_host(void) {
    char base[Z2P_MAX], p[Z2P_MAX];
    long e = mnt_base(base);
    if (e < 0) return e;
    size_t bl = strlen(base);
    if (bl + 32 > sizeof(p)) return -ENAMETOOLONG;
    z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)base, 0700, 0, 0, 0);
    mntns_gc(base);
    memcpy(p, base, bl); memcpy(p + bl, "/ns-host0/alive", 16);
    for (int tries = 0; tries < 4; tries++) {
        long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDWR, 0, 0, 0);  // CLOEXEC なし (exec の後も持つ。mntns_new と同じ)
        if (fd >= 0) {
            z2_raw_svc(SYS_flock, fd, 1 /* LOCK_SH */, 0, 0, 0, 0);
            unsigned long st[Z2ST_WORDS];
            if (z2_raw_svc(SYS_fstat, fd, (long)st, 0, 0, 0, 0) < 0 || z2st_nlink(st) == 0) {  // 片付けられた後に開いた
                z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
                continue;
            }
            if (fd != NS_MNT_FD) {
                e = z2_raw_svc(SYS_dup3, fd, NS_MNT_FD, 0, 0, 0, 0);
                z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
                if (e < 0) return e;
            }
            if (mnt_adopt(NS_MNT_FD) < 0) { z2_raw_svc(SYS_close, NS_MNT_FD, 0, 0, 0, 0, 0); g_mnt_dir[0] = 0; g_mnt_sh = 0; return -EIO; }
            g_mnt_private = 0;
            mnt_merge_launch();
            return 0;
        }
        e = mntns_new_named("host0");
        if (e != -EEXIST) return e;  // 作れた (0) か、作れない
    }
    return -EAGAIN;
}
// 最初の起動: rootfs を使うなら、その OS の最初の名前空間に入る (作れなければ自分だけの表・それも無理なら mount は今までどおり
// Android に断られる)
static void mntns_init(void) {
    if (!g_z2p.root_len) return;
    if (mntns_join_host() == 0) return;
    mntns_new();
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
    unsigned long st[Z2ST_WORDS];
    if (z2_raw_svc(SYS_fstat, NS_MNT_FD, (long)st, 0, 0, 0, 0) == 0 && st[1] == g_mnt_ino) return carry_keep(NS_MNT_FD);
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
    return z2p_add_bind_m(host, guest, raw, 0, 1) == 0 ? 0 : -ENOMEM;  // mount(2) の印 (z2k.c の mnt_busy)
}
static int mnt_exists(const char *host) {
    unsigned long st[Z2ST_WORDS];
    long e = z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)host, (long)st, 0, 0, 0);
    return e == 0 || e == -EACCES;  // Android が stat だけ断るもの (/proc/keys など) もある
}
#define MS_RDONLY_ 1ul
#define MS_REMOUNT_ 32ul
#define MS_BIND_ 4096ul
#define MS_MOVE_ 8192ul
#define MS_REC_ 16384ul
#define MS_PROPAGATION_ ((1ul << 17) | (1ul << 18) | (1ul << 19) | (1ul << 20))  // UNBINDABLE・PRIVATE・SLAVE・SHARED

// /proc/self/fd/<N>[/…] (自分の fd を指す特別なリンク) を、その fd の指すゲストのパスに直す。crun は mount 先を
// この形で渡す (先に O_PATH で開いて確かめたフォルダ)。当たらなければ p をそのまま返す
static const char *mnt_magic_abs(const char *p, char *out) {
    if (!p || !startswith(p, "/proc/")) return p;
    const char *q = p + 6;
    if (startswith(q, "self/fd/")) q += 8;
    else if (startswith(q, "thread-self/fd/")) q += 15;
    else {
        long v = 0;
        const char *s = q;
        while (*q >= '0' && *q <= '9') v = v * 10 + (*q++ - '0');
        if (q == s || !startswith(q, "/fd/") || v != z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0)) return p;
        q += 4;
    }
    long fd = 0;
    const char *s = q;
    while (*q >= '0' && *q <= '9') fd = fd * 10 + (*q++ - '0');
    if (q == s || (*q && *q != '/')) return p;
    if (z2p_guest_fd_path(fd, out) < 0) return p;
    size_t ol = strlen(out), rl = strlen(q);
    if (ol + rl + 1 > Z2P_MAX) return p;
    memcpy(out + ol, q, rl + 1);
    return out;
}
// 相対パスの "self/fd/<N>"・"thread-self/fd/<N>" は、作業フォルダが /proc のときだけ /proc/ を付けて見る (crun は /proc へ
// 移ってから相対パスで渡す。1.1.26 までは見ておらず、--read-only の付け直しがどの組にも当たらなかった)。当たらなければ元のまま
static const char *mnt_magic(const char *p, char *out) {
    if (p && (startswith(p, "self/fd/") || startswith(p, "thread-self/fd/"))) {
        char ab[Z2P_MAX];
        size_t pl = strlen(p);
        if (6 + pl + 1 <= sizeof(ab) && z2p_guest_cwd(ab) == 0 && streq(ab, "/proc")) {
            memcpy(ab, "/proc/", 6); memcpy(ab + 6, p, pl + 1);
            if (mnt_magic_abs(ab, out) == out) return out;
        }
    }
    return mnt_magic_abs(p, out);
}
static long ovl_mount(const char *tg, const char *data);  // mount -t overlay (z2ovl.h)
static int netns_bind_src(const char *src, char *host, long *e);  // z2net.h
static void netns_unbind(const char *host);
static const char *g_mnt_data;  // mount の data (mnt_mount が mnt_mount_do の間だけ置く)
static void mnt_note_proc(void);  // mount -t proc の pid の名前空間を表に書く (pid の節)
#define OVL_STASH "/\001ovl"   // pivot_root . . で古い / に隠れた、/ の overlay の控え (どのパスにも当たらない名前)
// mount の中身 (表をロックした中で呼ぶ)。答えの errno (0 = 成功。表を書き換えた)
static long mnt_mount_do(const char *src, const char *tgt, const char *type, unsigned long fl) {
    char th[Z2P_MAX], tg[Z2P_MAX], sh[Z2P_MAX], sg[Z2P_MAX], mt[Z2P_MAX], ms[Z2P_MAX];
    tgt = mnt_magic(tgt, mt);
    if (src) src = mnt_magic(src, ms);
    long e = z2p_resolve_at2(AT_FDCWD, tgt, 1, th, tg);
    if (fl & MS_REMOUNT_) {  // 読み専用などの付け直し: そこにある組の ro の印だけ (§ro・z2k.c。ほかの指定は見ない)
        // ⚠ 行き先が読み替えられない・無いときも今までどおり 0 (crun は /sys なども付け直す。素通しの組の fd は
        //   ゲストの名前に戻らないことがある)
        int ri = e == 0 ? mnt_find(tg) : -1;
        if (ri >= 0) g_z2p.binds[ri].ro = (fl & MS_RDONLY_) != 0;
        return 0;
    }
    if (e < 0) return e;
    if (!mnt_exists(th)) return -ENOENT;
    if ((fl & MS_PROPAGATION_) && !(fl & (MS_BIND_ | MS_MOVE_ | MS_REMOUNT_))) return 0;  // 伝わり方の指定
    if (fl & (MS_BIND_ | MS_MOVE_)) {
        if (!src) return -EFAULT;
        if (is_self_exe(src) && g_prog[0]) src = g_prog;  // /proc/self/exe は本当のプログラム (crun は自分を bind してから exec する)
        if (!(fl & MS_MOVE_) && netns_bind_src(src, sh, &e)) return e < 0 ? e : mnt_add(sh, tg, 0);  // /proc/<pid>/ns/net (§vnet)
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
        {  // overlay の根そのものを bind するとき (crun は rootfs を自分自身へ bind する) は、overlay の印を写す
            int oi = mnt_find(sg);
            if (oi >= 0 && !g_z2p.binds[oi].raw && ovl_is_host(g_z2p.binds[oi].host)) {
                char oh[sizeof(g_z2p.binds[0].host)];
                memcpy(oh, g_z2p.binds[oi].host, g_z2p.binds[oi].hlen + 1);
                memcpy(sh, oh, strlen(oh) + 1);
            }
        }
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
    if (streq(type, "overlay")) return ovl_mount(tg, g_mnt_data);  // §ovl (z2ovl.h)
    if (streq(type, "proc")) { mnt_note_proc(); return mnt_add("/proc", tg, 1); }
    if (streq(type, "sysfs")) {
        if ((e = mnt_add("/sys", tg, 1)) < 0) return e;
        // ⚠ /sys は Android の本物へ素通しなので、その下の fs/cgroup も本物になり、Android は開かせない (EACCES)。
        //   runc 1.2 は cgroup を mount する前に mount 先を O_PATH で開き、/proc/self/fd/N から O_RDONLY で開き直して確かめるので
        //   「re-opening handle to …/sys/fs/cgroup: permission denied」で止まっていた (1.1.35)。
        //   ゲストの /sys/fs/cgroup と同じく §cg の置き場を差し込む (後から cgroup2 を mount すれば同じ置き場で上書きされる)
        const char *cg = cg_host();
        if (cg) {
            char ch[sizeof(g_z2p.binds[0].host)], cgg[Z2P_MAX];
            size_t gl2 = strlen(tg), cl2 = strlen(cg);
            if (gl2 == 1) gl2 = 0;  // target が "/" のとき
            if (gl2 + sizeof("/fs/cgroup") <= sizeof(cgg) && cl2 < sizeof(ch)) {
                memcpy(ch, cg, cl2 + 1);  // 表の中を指すので写してから
                memcpy(cgg, tg, gl2); memcpy(cgg + gl2, "/fs/cgroup", sizeof("/fs/cgroup"));
                int have = 0;
                for (int i = 0; i < g_z2p.nbinds; i++) if (streq(g_z2p.binds[i].guest, cgg)) have = 1;
                if (!have) mnt_add(ch, cgg, 0);
            }
        }
        return 0;
    }
    if (streq(type, "devpts")) return mnt_add("/dev/pts", tg, 1);
    if (streq(type, "devtmpfs")) return mnt_add("/dev", tg, 1);
    if (streq(type, "cgroup2") && cg_host()) {  // §cg の置き場 (z2k.c)。表の中を指すので写してから
        char ch[sizeof(g_z2p.binds[0].host)];
        memcpy(ch, cg_host(), strlen(cg_host()) + 1);
        return mnt_add(ch, tg, 0);
    }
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
    g_mnt_data = (const char *)r[4];
    long e = mnt_mount_do((const char *)r[0], (const char *)r[1], (const char *)r[2], r[3]);
    g_mnt_data = 0;
    mnt_end(e == 0);
    r[0] = (unsigned long long)e;
    return 1;
}
static long mnt_umount_do(const char *tgt, unsigned long fl) {
    char th[Z2P_MAX], tg[Z2P_MAX], mt[Z2P_MAX];
    tgt = mnt_magic(tgt, mt);
    long e = z2p_resolve_at2(AT_FDCWD, tgt, !(fl & 8 /* UMOUNT_NOFOLLOW */), th, tg);
    if (e < 0) return e;
    int i = mnt_find(tg);
    if (i < 0) return -EINVAL;
    if (tg[0] == '/' && !tg[1]) {
        // / のバインドが 1 つだけ = 名前空間の根 (pivot_root . . の後の新しい / ・控えから戻した overlay)。本物も外せず EINVAL
        // (crun は umount2(".", MNT_DETACH) を EINVAL まで繰り返す)
        // 前の / (pivot の put_old) は外せる: 根そのものは新しい / と同じ場所か overlay のもの
        const struct z2p_bind *rb = &g_z2p.binds[i];
        int n = 0;
        for (int j = 0; j < g_z2p.nbinds; j++) if (g_z2p.binds[j].glen == 1 && g_z2p.binds[j].guest[0] == '/') n++;
        if (n == 1 && !rb->raw && (ovl_is_host(rb->host) || (rb->hlen == g_z2p.root_len && !memcmp(rb->host, g_z2p.root, rb->hlen))))
            return -EINVAL;
    }
    char host[sizeof(g_z2p.binds[0].host)];
    memcpy(host, g_z2p.binds[i].host, g_z2p.binds[i].hlen + 1);
    mnt_remove_under(tg, 1, i);  // (i より前は動かないので、i はそのまま)
    mnt_remove(i);
    netns_unbind(host);  // net の名前空間の bind なら印を外す (§vnet)
    if (tg[0] == '/' && !tg[1]) {  // 古い / を外した: pivot_root . . の前の / の overlay を戻す
        int si = mnt_find(OVL_STASH);
        if (si >= 0) { g_z2p.binds[si].guest[1] = 0; g_z2p.binds[si].glen = 1; }
    }
    if (mnt_find(tg) < 0) {  // 同じ場所に重ねたものが残っていなければ
        size_t hl = strlen(host), tl = sizeof(OVL_TAG) - 1;
        if (ovl_is_host(host) && hl > tl) host[hl - tl] = 0;  // overlay は説明の入った置き場ごと
        mnt_drop_backing(host);
    }
    return 0;
}
// mknod の代わり (z2k.c の dev_name_of): ゲストの guest にホストの装置 hostdev を差し込む
static long mnt_dev_node(const char *guest, const char *hostdev) {
    if (!g_z2p.root_len || !g_mnt_dir[0]) return -EPERM;
    mnt_begin();
    long e = mnt_add(hostdev, guest, 1);
    mnt_end(e == 0);
    return e;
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
    char nh[Z2P_MAX], ng[Z2P_MAX], oh[Z2P_MAX], og[Z2P_MAX], m1[Z2P_MAX], m2[Z2P_MAX];
    newp = mnt_magic(newp, m1);
    oldp = mnt_magic(oldp, m2);
    long e = z2p_resolve_at2(AT_FDCWD, newp, 1, nh, ng);
    if (e == 0) e = z2p_resolve_at2(AT_FDCWD, oldp, 1, oh, og);
    if (e < 0) return e;
    size_t nl = strlen(ng), ol = strlen(og);
    if (!(nl == 1 || prefix_of(og, ng, nl))) return -EINVAL;  // put_old は new_root の下
    unsigned long st[Z2ST_WORDS];
    if (z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)nh, (long)st, 0, 0, 0) < 0 || (z2st_mode(st) & 0170000) != 0040000) return -ENOTDIR;
    char old_root[Z2P_MAX], rel[Z2P_MAX];
    memcpy(old_root, g_z2p.root, g_z2p.root_len + 1);
    if (nl == 1) memcpy(rel, og, ol + 1);
    else if (ol == nl) { rel[0] = '/'; rel[1] = 0; }
    else memcpy(rel, og + nl, ol - nl + 1);
    // new_root の下のバインドは位置をずらして残し、外のものは外す (z2p_chroot)。前の / を put_old へ
    z2p_canon(nh, sizeof(nh));
    z2p_chroot(ng, nh);
    if (old_root[0] && rel[0] == '/' && !rel[1]) {  // put_old も / : 新しい / が overlay なら、古い / に隠れる間だけ控えへ
        int oi = mnt_find("/");
        if (oi >= 0 && !g_z2p.binds[oi].raw && ovl_is_host(g_z2p.binds[oi].host)) {
            memcpy(g_z2p.binds[oi].guest, OVL_STASH, sizeof(OVL_STASH));
            g_z2p.binds[oi].glen = sizeof(OVL_STASH) - 1;
        }
    }
    // 前の / は上に積む (置き換えると、umount で「前の / より後に足したもの」としてコンテナの /dev などまで外れた。
    // crun は rootfs を自分へ bind してから pivot するので、新しい / にもバインドがある)
    if (old_root[0] && z2p_add_bind2(old_root, rel, 0, 1) != 0) return -ENOMEM;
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

// ---- pid の名前空間 (§ns の pid) ----
// 名前空間ごとに「本物の pid ↔ 見せる pid」の表を 1 枚、置き場 <rootfs>/dev/shm/.z2k-pid/ns-<名前>/alive に置いて
// MAP_SHARED で共有する (仲間全員が flock の共有ロックを持つのは mount と同じ。誰も持たなくなったら次に作るときに片付ける)。
//   - 名前空間の中のプロセス (と、unshare -p で子をそこへ入れるプロセス) にだけ、getpid・kill・wait4 などを捕まえる
//     フィルタを足す (pid_filter。入らないプロセスの負担は増えない。フィルタは fork・exec を越えて残る)
//   - fork の形の clone は処理役の中で本物を呼び、子を表に足して、見せる pid を返す。vfork の形 (CLONE_VM・CLONE_VFORK)
//     も fork にして受ける (子はメモリの写しの上で動く。⚠ posix_spawn の exec の失敗が親に伝わらない)。新しいスタックを
//     渡されたら、子の sp をそこにする。スレッド (CLONE_THREAD) はカーネルに任せる
//   - スレッドの番号は本物のまま見せる (主スレッドの gettid だけ見せる pid。pthread の中の番号は本物なので、tgkill の
//     スレッドの番号は、見せる pid に当たらなければ本物として通す)
//   - 最初に足されたプロセスが 1 (init)。init には PR_SET_CHILD_SUBREAPER を付け、親の居なくなった子を受け取らせる。
//     init が exit_group で終わると、仲間に SIGKILL を送る (本物と同じ)
//   - /proc: /proc/<見せる pid>/… を本物の番号へ、/proc の一覧は仲間だけを見せる番号で、/proc/self の readlink、
//     /proc/<pid>/stat・status の中の pid の欄を読み替える
//   - 開ける上限: 表は PIDNS_MAX 個 (いっぱいなら、居なくなったものを kill(pid, 0) で探して片付ける)
//   init が SIGKILL などで (exit_group を通らずに) 終わったときは、見張り (pid_watch_start) が仲間に SIGKILL を送る
// ⚠ まだ無いもの: 入れ子の pid 名前空間 (中からの unshare -p は EPERM)・SO_PEERCRED の pid
//   (シグナルの si_pid は 1.1.32 から pid_sigwrap・SCM_CREDENTIALS の pid は 1.1.20 から §sock)
#define NS_PID_FD 958                 // exec で引き継ぐ、自分の pid 名前空間の alive ("X")
#define NS_PIDC_FD 959                // exec で引き継ぐ、子が入る pid 名前空間の alive ("Y"。unshare -p の後)
#define NS_PID_MAGIC 0x5a32706964ul   // "Z2pid"
#define CLONE_NEWPID_ 0x20000000ul
#define PIDNS_MAX 4000
#define PIDNS_MAP 65536ul
struct pidns_ent { int real, v; };
struct pidns { unsigned long magic; int lock; int next; int n; int init_gone; int pad[2]; struct pidns_ent e[PIDNS_MAX]; };
_Static_assert(sizeof(struct pidns) <= PIDNS_MAP, "pid の表が大きすぎる");
struct pidns_ref { struct pidns *t; unsigned long ino; char dir[Z2P_MAX]; };
static struct pidns_ref g_pid;        // 自分の名前空間 (t == 0 = 最初の名前空間)
static struct pidns_ref g_pidc;       // 子が入る名前空間 (t == 0 = 自分と同じ)
// /proc の見え方だけの名前空間 (1.1.47)。本物の /proc の中身は mount した側の pid の名前空間で決まるので、外のプロセスが
// setns(mnt) でコンテナの mount の名前空間に入ると、/proc にはコンテナの中のプロセスだけが中の番号で見える。podman top
// (psgo) はそうして /proc を読むが、z2k は名前空間の外のプロセスの /proc を読み替えていなかったので、端末の全プロセスが出ていた。
// 自分が pid の名前空間の中なら g_pid が優先 (入れ子はまだ)。exec では引き継がない (setns した本人だけ)
static struct pidns_ref g_pidp;
// スレッド別の mount の写しに対応する /proc。joined は、入った先が最初の /proc (ref.t == 0) の場合にも立つ。
static struct { struct pidns_ref ref; int joined, filter; } g_thread_proc[Z2P_OV_MAX];
static int g_pid_filter;              // pid_filter を入れた
// g_pid_carry・g_pidc_carry (z2k.c): 起動し直し: "X"・"Y" で NS_PID_FD・NS_PIDC_FD を受け取った

static void pid_lock(struct pidns *p) { ns_lock(&p->lock); }
static void pid_unlock(struct pidns *p) { ns_unlock(&p->lock); }
static int pid_find_real(struct pidns *p, int real) {  // ロックを持って呼ぶ。見せる pid (無ければ 0)
    for (int i = 0; i < p->n; i++) if (p->e[i].real == real) return p->e[i].v;
    return 0;
}
static int pid_find_v(struct pidns *p, int v) {  // ロックを持って呼ぶ。本物の pid (無ければ 0)
    for (int i = 0; i < p->n; i++) if (p->e[i].v == v) return p->e[i].real;
    return 0;
}
// 表に足す (すでにあればその番号)。見せる pid (いっぱいなら 0)
static int pid_add(struct pidns *p, int real) {
    pid_lock(p);
    int v = pid_find_real(p, real);
    if (!v && p->n >= PIDNS_MAX) {  // 居なくなったものを片付ける
        int o = 0;
        for (int i = 0; i < p->n; i++)
            if (z2_raw_svc(SYS_kill, p->e[i].real, 0, 0, 0, 0, 0) != -ESRCH) p->e[o++] = p->e[i];
        p->n = o;
    }
    if (!v && p->n < PIDNS_MAX) {
        for (int tries = 0; tries < 65536; tries++) {  // 番号は 1 から増やす。使っているものは飛ばす
            int c = p->next++;
            if (p->next >= 4194304) p->next = 2;
            if (c > 0 && !pid_find_v(p, c)) { v = c; break; }
        }
        if (v) { p->e[p->n].real = real; p->e[p->n].v = v; p->n++; }
    }
    pid_unlock(p);
    return v;
}
static void pid_del(struct pidns *p, int real) {
    pid_lock(p);
    for (int i = 0; i < p->n; i++)
        if (p->e[i].real == real) { p->e[i] = p->e[p->n - 1]; p->n--; break; }
    pid_unlock(p);
}
static int pid_v_of(int real) {  // 自分の名前空間での番号 (外のプロセスなら 0)
    if (!g_pid.t || real <= 0) return real;
    pid_lock(g_pid.t);
    int v = pid_find_real(g_pid.t, real);
    pid_unlock(g_pid.t);
    return v;
}
// ---- 名前空間の中で受けるシグナルの si_pid (1.1.32) ----
// カーネルが siginfo に入れる送り主の pid は本物の番号なので、pid の名前空間の中では見せる番号と食い違う。
// glibc は setuid・setgroups などを全スレッドに配るとき (SIGSETXID = 33)、受けたスレッドが si_pid == getpid() かを確かめ、
// 違えば無視する。runc 1.5 の init (名前空間の 1 番) は setgroups で全スレッドが待ち合わせたまま止まっていた。
// 名前空間の中では SA_SIGINFO の受け手を z2k の包み (pid_sigwrap) に付け替え、si_pid を見せる番号 (外のプロセスは 0。
// 本物と同じ) に直してから本来の受け手を呼ぶ。付け替えるのは rt_sigaction のとき (z2k.c) と、名前空間に入った子になったとき
// (glibc は起動時に登録するので)。⚠ 包みの中では表をロックせずに読む (シグナルは表を書いている最中にも来る)
static void (*g_sigh[65])(int, void *, void *);
static void pid_sigwrap(int sig, void *si, void *uc) {
    int *s = (int *)si;  // siginfo: si_signo(0)・si_errno(4)・si_code(8)・si_pid(16)・si_uid(20)
    struct pidns *t = g_pid.t;
    if (s && t && sig > 0 && sig < 65) {
        int code = s[2];
        if (code == 0 /* SI_USER */ || code == -6 /* SI_TKILL */ || code == -1 /* SI_QUEUE */ || (sig == SIGCHLD && code > 0)) {
            int real = s[4], v = 0, n = t->n;
            if (n > (int)(sizeof(t->e) / sizeof(t->e[0]))) n = (int)(sizeof(t->e) / sizeof(t->e[0]));
            for (int i = 0; real > 0 && i < n; i++) if (t->e[i].real == real) { v = t->e[i].v; break; }
            if (real > 0) s[4] = v;
        }
    }
    void (*h)(int, void *, void *) = sig > 0 && sig < 65 ? g_sigh[sig] : 0;
    if (h) h(sig, si, uc);
}
// 登録済みの SA_SIGINFO の受け手を包みに付け替える (名前空間に入った子で)
static void pid_sigwrap_all(void) {
    for (int sg = 1; sg < 65; sg++) {
        if (sg == SIGSYS || sg == SIGKILL || sg == SIGSTOP) continue;
        unsigned long long act[4];
        if (z2_raw_svc(SYS_rt_sigaction, sg, 0, (long)act, 8, 0, 0) != 0) continue;
        if (!(act[1] & 4 /* SA_SIGINFO */) || act[0] <= 1 || act[0] == (unsigned long long)(uintptr_t)pid_sigwrap) continue;
        // 落ちたときの記録 (§crash) の包みと既定の代わりは包まない (包みは中で pid_sigwrap を呼ぶ)
        if (act[0] == (unsigned long long)(uintptr_t)crash_wrap || act[0] == (unsigned long long)(uintptr_t)crash_dfl) continue;
        g_sigh[sg] = (void (*)(int, void *, void *))(uintptr_t)act[0];
        act[0] = (unsigned long long)(uintptr_t)pid_sigwrap;
        z2_raw_svc(SYS_rt_sigaction, sg, (long)act, 0, 8, 0, 0);
    }
}
static int pid_is_own_thread(long tid) {
    char p[48];
    size_t o = put_str_raw(p, "/proc/self/task/");
    o += put_dec(p + o, (unsigned long)tid);
    p[o] = 0;
    unsigned long st[Z2ST_WORDS];
    return z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)p, (long)st, 0, 0, 0) == 0;
}
// 引数の pid (> 0) を本物へ。名前空間の中に無ければ -ESRCH。見せる pid に当たらない本物の番号は、
// 仲間の本物の番号か自分のスレッドならそのまま通す (pthread の中の番号・vfork の子は本物で持たれている)
static long pid_r_of(long v) {
    if (!g_pid.t || v <= 0) return v;
    pid_lock(g_pid.t);
    long r = pid_find_v(g_pid.t, (int)v);
    if (!r && pid_find_real(g_pid.t, (int)v)) r = v;
    pid_unlock(g_pid.t);
    if (!r && pid_is_own_thread(v)) r = v;
    return r ? r : -ESRCH;
}
// /proc の読み替えに使う名前空間 (自分の名前空間か、setns(mnt) で入った先の /proc の名前空間。どちらも無ければ 0)
static struct pidns *pid_proc_t(void) {
    if (g_pid.t) return g_pid.t;
    if (__atomic_load_n(&g_z2pov_n, __ATOMIC_ACQUIRE)) {
        int i = fs_thread_slot();
        if (i >= 0 && g_thread_proc[i].joined) return g_thread_proc[i].ref.t;
    }
    return g_pidp.t;
}
static int pidp_v_of(int real) {  // /proc で見せる番号 (外のプロセスなら 0)
    if (g_pid.t || real <= 0) return pid_v_of(real);
    struct pidns *t = pid_proc_t();
    if (!t) return real;
    pid_lock(t);
    int v = pid_find_real(t, real);
    pid_unlock(t);
    return v;
}
static long pidp_r_of(long v) {  // /proc の番号を本物へ (無ければ -ESRCH)
    if (g_pid.t || v <= 0) return pid_r_of(v);
    struct pidns *t = pid_proc_t();
    if (!t) return v;
    pid_lock(t);
    long r = pid_find_v(t, (int)v);
    pid_unlock(t);
    return r ? r : -ESRCH;
}
// ---- 名前空間の init のシグナルの守り (1.0.327・本物の SIGNAL_UNKILLABLE) ----
// 本物では pid の名前空間の init は、処理役が既定 (SIG_DFL) のシグナルを受けない。外 (祖先の名前空間) から送った SIGKILL・SIGSTOP
// だけは届く。z2k は送る側の kill で確かめて、届けずに 0 を返す (z2k は名前空間の init の終わりを今まで止めなかったので、
// docker stop の pid 1 の sleep が SIGTERM ですぐ終わった。本物は待ってから SIGKILL)
// real がどこかの pid の名前空間で 1 番か。*ino にその名前空間 (alive) の inode
static int pid_is_ns_init(long real, unsigned long *ino) {
    char p[48];
    size_t o = put_str_raw(p, "/proc/");
    o += put_dec(p + o, (unsigned long)real);
    o += put_str_raw(p + o, "/fd/");
    o += put_dec(p + o, NS_PID_FD);
    p[o] = 0;  // put_dec は NUL を書かない
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    if (fd < 0) return 0;
    unsigned long st[Z2ST_WORDS];
    int r = 0;
    struct pidns h;
    if (z2_raw_svc(SYS_fstat, fd, (long)st, 0, 0, 0, 0) == 0 &&
        z2_raw_svc(SYS_pread64, fd, (long)&h, (long)__builtin_offsetof(struct pidns, e), 0, 0, 0) == (long)__builtin_offsetof(struct pidns, e) &&
        h.magic == NS_PID_MAGIC && h.n > 0 && h.n <= PIDNS_MAX) {
        *ino = st[1];
        struct pidns_ent b[256];
        for (int i = 0; i < h.n && !r; i += 256) {
            int k = h.n - i < 256 ? h.n - i : 256;
            long n = z2_raw_svc(SYS_pread64, fd, (long)b, (long)(k * sizeof(b[0])), (long)(__builtin_offsetof(struct pidns, e) + (size_t)i * sizeof(b[0])), 0, 0);
            if (n != (long)(k * sizeof(b[0]))) break;
            for (int j = 0; j < k; j++) if (b[j].real == (int)real) { r = b[j].v == 1; break; }
        }
    }
    z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    return r;
}
static int pid_sig_caught(long real, int sig) {  // /proc/<real>/status の SigCgt に sig があるか
    char p[40], b[2048];
    size_t o = put_str_raw(p, "/proc/");
    o += put_dec(p + o, (unsigned long)real);
    put_str_raw(p + o, "/status");
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    if (fd < 0) return 1;  // 分からなければ届ける
    long n = z2_raw_svc(SYS_read, fd, (long)b, sizeof(b) - 1, 0, 0, 0);
    z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    if (n <= 0) return 1;
    b[n] = 0;
    for (const char *c = b; *c; c++) {
        if (!startswith(c, "SigCgt:")) { while (*c && *c != '\n') c++; if (!*c) break; continue; }
        c += 7;
        while (*c == ' ' || *c == '\t') c++;
        unsigned long long m = 0;
        for (; (*c >= '0' && *c <= '9') || (*c >= 'a' && *c <= 'f'); c++) m = (m << 4) | (unsigned long long)(*c <= '9' ? *c - '0' : *c - 'a' + 10);
        return (int)((m >> (sig - 1)) & 1);
    }
    return 1;
}
// kill(real, sig) を届けないなら 1
static int pid_init_sig_drop(long real, int sig) {
    if (sig <= 0 || sig > 64 || real <= 1) return 0;
    if (real == z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0) && (!g_pid.t || pid_v_of((int)real) != 1)) return 0;  // 自分宛て (Go の SIGURG など) で自分が init でない: /proc を読まずに通す
    unsigned long ino = 0;
    if (!pid_is_ns_init(real, &ino)) return 0;
    int inside = g_pid.t && g_pid.ino == ino;
    if (!inside && (sig == SIGKILL || sig == SIGSTOP)) return 0;
    return !pid_sig_caught(real, sig);
}
static int pid_self_v(void) {  // 自分の見せる pid (表に無ければ足す)
    int real = (int)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
    int v = pid_add(g_pid.t, real);
    return v ? v : real;
}

// ---- 置き場 (mount の名前空間と同じ作り) ----
static int pid_adopt(long fd, struct pidns_ref *ref) {  // fd (alive) を写す
    char lnk[40], path[Z2P_MAX];
    memcpy(lnk, "/proc/self/fd/", 14);
    size_t o = 14 + put_dec(lnk + 14, (unsigned long)fd);
    lnk[o] = 0;
    long n = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)lnk, (long)path, sizeof(path) - 1, 0, 0);
    if (n <= 6) return -1;
    path[n] = 0;
    if (!streq(path + n - 6, "/alive")) return -1;
    unsigned long st[Z2ST_WORDS];
    if (z2_raw_svc(SYS_fstat, fd, (long)st, 0, 0, 0, 0) < 0 || (unsigned long)((long *)st)[6] < sizeof(struct pidns)) return -1;
    long a = z2_raw_svc(SYS_mmap, 0, (long)PIDNS_MAP, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (a < 0 && a > -4096) return -1;
    struct pidns *t = (struct pidns *)a;
    if (t->magic != NS_PID_MAGIC) { z2_raw_svc(SYS_munmap, a, (long)PIDNS_MAP, 0, 0, 0, 0); return -1; }
    if (ref->t) z2_raw_svc(SYS_munmap, (long)ref->t, (long)PIDNS_MAP, 0, 0, 0, 0);
    ref->t = t;
    ref->ino = st[1];
    memcpy(ref->dir, path, (size_t)n + 1);  // alive のパスごと覚える (開き直し用)
    return 0;
}
static void pid_drop(struct pidns_ref *ref, long fd) {  // 写しと fd を手放す
    if (ref->t) z2_raw_svc(SYS_munmap, (long)ref->t, (long)PIDNS_MAP, 0, 0, 0, 0);
    ref->t = 0; ref->ino = 0; ref->dir[0] = 0;
    if (fd >= 0) z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
}
// 新しい pid 名前空間の置き場を作り、alive を fd へ置いて ref に写す
static long pidns_new(struct pidns_ref *ref, long fd_at) {
    char base[Z2P_MAX], tmp[Z2P_MAX], fin[Z2P_MAX];
    long e = to_host("/dev/shm", 1, base);
    if (e < 0) return e;
    size_t bl = strlen(base);
    if (bl + 80 > sizeof(base)) return -ENAMETOOLONG;
    memcpy(base + bl, "/.z2k-pid", 10); bl += 9;
    z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)base, 0700, 0, 0, 0);
    ipcns_gc(base);
    struct { long s, ns; } ts = { 0, 0 };
    z2_raw_svc(SYS_clock_gettime, 1 /* CLOCK_MONOTONIC */, (long)&ts, 0, 0, 0, 0);
    char nm[48];
    size_t k = put_dec(nm, (unsigned long)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0));
    nm[k++] = '-';
    k += put_dec(nm + k, (unsigned long)ts.s * 1000000000ul + (unsigned long)ts.ns);
    nm[k] = 0;
    memcpy(tmp, base, bl); memcpy(tmp + bl, "/tmp-", 5); memcpy(tmp + bl + 5, nm, k + 1);
    memcpy(fin, base, bl); memcpy(fin + bl, "/ns-", 4); memcpy(fin + bl + 4, nm, k + 1);
    if ((e = z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)tmp, 0700, 0, 0, 0)) < 0) return e;
    size_t tl = strlen(tmp);
    memcpy(tmp + tl, "/alive", 7);
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)tmp, O_RDWR | O_CREAT, 0600, 0, 0);  // CLOEXEC なし
    if (fd >= 0) {
        struct { unsigned long magic; int lock; int next; int n; int init_gone; } h = { NS_PID_MAGIC, 0, 1, 0, 0 };
        z2_raw_svc(SYS_flock, fd, 1 /* LOCK_SH */, 0, 0, 0, 0);
        if ((e = z2_raw_svc(SYS_ftruncate, fd, (long)PIDNS_MAP, 0, 0, 0, 0)) == 0 &&
            z2_raw_svc(SYS_pwrite64, fd, (long)&h, sizeof(h), 0, 0, 0) != (long)sizeof(h)) e = -EIO;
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
    if (fd != fd_at) {
        e = z2_raw_svc(SYS_dup3, fd, fd_at, 0, 0, 0, 0);
        z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
        if (e < 0) return e;
    }
    return pid_adopt(fd_at, ref) < 0 ? -EIO : 0;
}
// exec の前: fd が閉じられていたら alive を開き直す (共有ロックも持ち直す)
static int pid_carry_ref(struct pidns_ref *ref, long fd_at) {
    if (!ref->t) return 0;
    unsigned long st[Z2ST_WORDS];
    if (z2_raw_svc(SYS_fstat, fd_at, (long)st, 0, 0, 0, 0) == 0 && st[1] == ref->ino) return carry_keep(fd_at);
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)ref->dir, O_RDWR, 0, 0, 0);
    if (fd < 0) return 0;
    z2_raw_svc(SYS_flock, fd, 1 /* LOCK_SH */, 0, 0, 0, 0);
    if (fd != fd_at) { z2_raw_svc(SYS_dup3, fd, fd_at, 0, 0, 0, 0); z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); }
    return 1;
}
static void pid_carry_flags(char *fl, size_t *n) {  // 起動し直しの flags へ "X"・"Y"
    if (pid_carry_ref(&g_pid, NS_PID_FD)) fl[(*n)++] = 'X';
    if (pid_carry_ref(&g_pidc, NS_PIDC_FD)) fl[(*n)++] = 'Y';
    fl[*n] = 0;
}
static void pid_carry_in(void) {
    if (g_pid_carry && pid_adopt(NS_PID_FD, &g_pid) < 0) g_pid.t = 0;
    if (g_pidc_carry && pid_adopt(NS_PIDC_FD, &g_pidc) < 0) g_pidc.t = 0;
    if (g_pid.t || g_pidc.t) g_pid_filter = 1;  // 前のプロセスが入れたフィルタは残っている
}

// 名前空間の中のプロセスにだけ足すフィルタ。clone はスレッドの形でないときだけ、ioctl は端末のプロセスグループだけ
static long pid_filter(void) {
    if (g_pid_filter) return 0;
    static const int nrs[] = { SYS_getpid, SYS_getppid, SYS_kill, SYS_tkill,
        SYS_tgkill, SYS_wait4, SYS_waitid, SYS_setpgid, SYS_getpgid, SYS_getsid,
        SYS_setsid, SYS_rt_sigqueueinfo, SYS_rt_tgsigqueueinfo, 434 /* pidfd_open */, SYS_getdents64,
        SYS_sched_setparam, SYS_sched_setscheduler, SYS_sched_getscheduler, SYS_sched_getparam,
        SYS_sched_setaffinity, SYS_sched_getaffinity, SYS_setpriority, SYS_getpriority, SYS_exit_group,
#if defined(__x86_64__)
        // x86_64 だけの古い形。入口で getpgid(0)・clone の形に読み替える (z2k.c の x86_legacy_to_at)
        SYS_getpgrp, SYS_fork, SYS_vfork,
#endif
    };
    enum { N = (int)(sizeof(nrs) / sizeof(nrs[0])) };
    uintptr_t start = (uintptr_t)(void *)z2_raw_svc, end = (uintptr_t)(void *)z2_raw_svc_end + Z2_SVC_TAIL;
    if ((start >> 32) != (end >> 32)) return -EINVAL;
    const uint32_t ip_lo = offsetof(struct seccomp_data, instruction_pointer), ip_hi = ip_lo + 4;
    const uint32_t a0 = offsetof(struct seccomp_data, args), a1 = a0 + 8;
    // [0] LD arch [1] != → ALLOW [2] LD nr [3] == clone → CL [4] == ioctl → IO [5] == gettid → GT [6..6+N-1] == → TRAPIP [6+N] JA ALLOW
    // CL=7+N: LD a0 / JSET THREAD → ALLOW : TRAPIP
    // IO=CL+2: LD a1 / == TIOCGPGRP → TRAPIP / == TIOCSPGRP → TRAPIP / == TIOCGSID → TRAPIP / JA ALLOW
    // GT=IO+5: x0 が 1234 の gettid は通す (1.1.15)。cgo なしの Go の clone の子は、関数・g・m を sp より下に置いたまま
    //   x0 = 1234 (自分の子かの印) で gettid を呼び、戻ってからそこを読む。捕まえるとカーネルが SIGSYS の記録をそこへ積んで
    //   上書きし、戻った子が壊れた g で落ちた (Go のコンテナで go version も SIGSEGV)。新しいスレッドは主スレッドではないので
    //   本物の番号のままが正しい答え (上の決まり)
    // ALLOW=GT+4 / TRAPIP=ALLOW+1: ip の確かめ (z2k 自身の呼び出しは通す)
    struct sock_filter prog[28 + N];
    const int CL = 7 + N, IO = CL + 2, GT = IO + 5, ALLOW = GT + 4, TRAPIP = ALLOW + 1;
    int p = 0;
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, arch));
    prog[p] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, Z2_AUDIT_ARCH, 0, (uint8_t)(ALLOW - p - 1)); p++;
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr));
    prog[p] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, SYS_clone, (uint8_t)(CL - p - 1), 0); p++;
    prog[p] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, SYS_ioctl, (uint8_t)(IO - p - 1), 0); p++;
    prog[p] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, SYS_gettid, (uint8_t)(GT - p - 1), 0); p++;
    for (int i = 0; i < N; i++) { prog[p] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)nrs[i], (uint8_t)(TRAPIP - p - 1), 0); p++; }
    prog[p] = (struct sock_filter)BPF_STMT(BPF_JMP | BPF_JA, (uint32_t)(ALLOW - p - 1)); p++;
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, a0);                                       // [CL]
    prog[p] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JSET | BPF_K, 0x10000 /* CLONE_THREAD */, (uint8_t)(ALLOW - p - 1), (uint8_t)(TRAPIP - p - 1)); p++;
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, a1);                                       // [IO]
    prog[p] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 0x540f, (uint8_t)(TRAPIP - p - 1), 0); p++;
    prog[p] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 0x5410, (uint8_t)(TRAPIP - p - 1), 0); p++;
    prog[p] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 0x5429, (uint8_t)(TRAPIP - p - 1), 0); p++;
    prog[p] = (struct sock_filter)BPF_STMT(BPF_JMP | BPF_JA, (uint32_t)(ALLOW - p - 1)); p++;
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, a0);                                       // [GT]
    prog[p] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 1234, 0, (uint8_t)(TRAPIP - p - 1)); p++;
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, a0 + 4);
    prog[p] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 0, (uint8_t)(ALLOW - p - 1), (uint8_t)(TRAPIP - p - 1)); p++;
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);                                 // [ALLOW]
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, ip_hi);                                    // [TRAPIP]
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)(start >> 32), 0, 4);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, ip_lo);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, (uint32_t)start, 0, 2);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, (uint32_t)end, 1, 0);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_TRAP | (Z2K_TAG & SECCOMP_RET_DATA));
    struct sock_fprog fprog = { .len = (unsigned short)p, .filter = prog };
    if (z2_raw_svc(SYS_prctl, PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0, 0) != 0) return -EPERM;
    long e = z2_raw_svc(SYS_prctl, PR_SET_SECCOMP, SECCOMP_MODE_FILTER, (long)&fprog, 0, 0, 0);
    if (e < 0) return e;
    g_pid_filter = 1;
    return 0;
}

// mount -t proc (mnt_mount_do・共有の表のロックの中): 自分の pid の名前空間 (外なら空) を表に書く (1.1.47)
static void mnt_note_proc(void) {
    if (!mnt_shared_on()) return;  // 共有しない表 (chroot・スレッドの写し) は書かない
    char *d = g_mnt_sh->procpid;
    size_t l = g_pid.t ? strlen(g_pid.dir) : 0;
    if (l >= sizeof(g_mnt_sh->procpid)) l = 0;  // 長すぎるパス: 外の /proc と同じ扱い
    memcpy(d, g_pid.dir, l);
    d[l] = 0;
}
// /proc の見え方を読むだけなので、fd は閉じ、名前空間を生かす共有ロックは取らない。
static long pid_view_load(struct pidns_ref *ref, const char *path) {
    if (!path[0]) { pid_drop(ref, -1); return 0; }
    if (ref->t && streq(ref->dir, path)) return 0;
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)path, O_RDWR | O_CLOEXEC, 0, 0, 0);
    if (fd < 0) return fd;
    int e = pid_adopt(fd, ref);
    z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    return e < 0 ? -EINVAL : 0;
}
static void pid_thread_view_reset(int i) {
    pid_drop(&g_thread_proc[i].ref, -1);
    g_thread_proc[i].joined = g_thread_proc[i].filter = 0;
}
static long pid_thread_view_join(int i, const char *path) {
    if (g_pid.t) return 0;  // 自分が pid の名前空間の中なら従来どおりそちらを使う
    if (path[0] && !g_thread_proc[i].filter) {
        static const int nrs[] = { SYS_getdents64 };
        if (z2trap_install_filter(nrs, 1, Z2K_TAG) != 0) return -ENOMEM;
        g_thread_proc[i].filter = 1;
    }
    long e = pid_view_load(&g_thread_proc[i].ref, path);
    if (e == 0) g_thread_proc[i].joined = 1;
    return e;
}
// setns(mnt) の後 (プロセスごと入ったとき): 入った名前空間の /proc が別の pid の名前空間のものなら、/proc をそれで見せる。
// 一覧 (getdents64) を捕まえるフィルタも足す (ほかの捕まえた syscall は pid_handle が本物へ通す)
static void pid_view_join(void) {
    if (g_pid.t || !g_mnt_sh) return;  // 自分が名前空間の中: 自分の名前空間のまま
    char p[sizeof(g_mnt_sh->procpid)];
    mnt_lock();
    memcpy(p, g_mnt_sh->procpid, sizeof(p));
    mnt_unlock();
    p[sizeof(p) - 1] = 0;
    if (pid_view_load(&g_pidp, p) < 0 || (g_pidp.t && pid_filter() < 0)) pid_drop(&g_pidp, -1);
}

// unshare(CLONE_NEWPID): 自分はそのまま、次に作る子から新しい名前空間に入れる
static long pidns_unshare(void) {
    if (g_pid.t) return -EPERM;  // ⚠ 入れ子はまだ
    if (!g_z2p.root_len) return -EINVAL;
    struct pidns_ref nr;
    nr.t = 0;
    long e = pidns_new(&nr, NS_PIDC_FD);  // NS_PIDC_FD にあった前の分は dup3 で閉じる
    if (e < 0) return e;
    if (g_pidc.t) z2_raw_svc(SYS_munmap, (long)g_pidc.t, (long)PIDNS_MAP, 0, 0, 0, 0);
    g_pidc = nr;
    return pid_filter();
}

// init の見張り: init が SIGKILL などで (exit_group を通らずに) 終わっても、本物と同じく仲間に SIGKILL を送る。
// init になったプロセスが 2 回 fork して、表に入らない見張りを 1 つ作る (間の子はすぐ終わらせて回収するので、
// 見張りの親は init ではなくなり、init の wait にも出ない)。見張りは fd を全部閉じ (パイプの書き口を持ったままだと、
// 読む側が終わりを受け取れない)、setsid で端末から外れ (Ctrl-C で消えない)、pidfd で init の終わりを待つ。
// pidfd が使えない古いカーネルでは 1 秒ごとに kill(init, 0) で確かめる
static void pid_watch_start(struct pidns *t) {
    long init = z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
    long pfd = z2_raw_svc(434 /* pidfd_open */, init, 0, 0, 0, 0, 0);
    long a = z2_raw_svc(SYS_clone, 17 /* SIGCHLD */, 0, 0, 0, 0, 0);
    if (a == 0) {
        if (z2_raw_svc(SYS_clone, 17, 0, 0, 0, 0, 0) != 0) z2_raw_svc(SYS_exit_group, 0, 0, 0, 0, 0, 0);  // 間の子
        z2_raw_svc(SYS_setsid, 0, 0, 0, 0, 0, 0);
        uint64_t all = ~0ull;
        z2_raw_svc(SYS_rt_sigprocmask, 0 /* SIG_BLOCK */, (long)&all, 0, 8, 0, 0);
        if (pfd >= 0) {
            if (pfd > 0) z2_raw_svc(436 /* close_range */, 0, pfd - 1, 0, 0, 0, 0);
            z2_raw_svc(436, pfd + 1, ~0u, 0, 0, 0, 0);
            struct { int fd; short ev, rev; } pf = { (int)pfd, 1 /* POLLIN */, 0 };
            while (z2_raw_svc(SYS_ppoll, (long)&pf, 1, 0, 0, 8, 0) <= 0 || !pf.rev) {}
        } else {
            z2_raw_svc(436, 0, ~0u, 0, 0, 0, 0);
            struct { long s, ns; } one = { 1, 0 };
            while (z2_raw_svc(SYS_kill, init, 0, 0, 0, 0, 0) != -ESRCH) z2_raw_svc(SYS_nanosleep, (long)&one, 0, 0, 0, 0, 0);
        }
        pid_lock(t);
        if (!t->init_gone) {  // exit_group を通って終わったなら、もう送ってある (pid_handle)
            t->init_gone = 1;
            for (int i = 0; i < t->n; i++) if (t->e[i].real != (int)init) z2_raw_svc(SYS_kill, t->e[i].real, 9, 0, 0, 0, 0);
        }
        pid_unlock(t);
        z2_raw_svc(SYS_exit_group, 0, 0, 0, 0, 0, 0);
    }
    if (a > 0) z2_raw_svc(SYS_wait4, a, 0, 0x40000000 /* __WALL */, 0, 0, 0);
    if (pfd >= 0) z2_raw_svc(SYS_close, pfd, 0, 0, 0, 0, 0);
}

// 呼び出し側が渡した新しいスタックで子が動き出すとき (fork の形にして受けた clone の子・1.1.33)、プログラムに
// シグナル専用スタックが無ければ z2k のものを登録する。
// ⚠ z2k は SIGSYS を受けてから自分のスタックへ乗り換えるが、カーネルが最初に積む記録 (arm64 の rt_sigframe は
//   4.6KB ほど) の置き場は選べず、シグナル専用スタックが無ければ今のスタックに積まれる。runc 1.2 の nsexec は
//   4KB の配列をスタックにして clone(CLONE_PARENT) するので、子の最初の SIGSYS がその下にはみ出し、musl 1.2.5 の
//   clone() が配列の下 (自分のフレーム) に置いた「子が呼ぶ関数と引数」を壊して子が SIGSEGV で消えた
//   (Alpine の runc の「can't get final child's PID from pipe: EOF」。glibc は関数と引数をレジスタに持つので通る)。
//   再現: z2k-tests/z2clonep.c の c (4KB のスタックの下に目印を敷く。z2k では 652 バイト壊れる・本物は 0)
// ⚠ 見える違い: その子で sigaltstack を問い合わせると z2k のスタックが返る (Go はそれをシグナル用に使う)。
//   カーネルが直接作る子 (z2k が受けない clone) は今までどおり
#define CHILD_ALTSTACK_SIZE (64ul << 10)
static void child_altstack(void) {
    struct { void *sp; int flags; unsigned long size; } cur = { 0, 0, 0 };
    if (z2_raw_svc(SYS_sigaltstack, 0, (long)&cur, 0, 0, 0, 0) != 0) return;
    if (!(cur.flags & 2 /* SS_DISABLE */)) return;  // プログラムのものがある (乗っていたなら on_sigsys が戻す)
    long m = z2_raw_svc(SYS_mmap, 0, (long)CHILD_ALTSTACK_SIZE, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS | 0x20000 /* MAP_STACK */, -1, 0);
    if (m < 0 && m > -4096) return;
    struct { void *sp; int flags; unsigned long size; } ns = { (void *)m, 0, CHILD_ALTSTACK_SIZE };
    z2_raw_svc(SYS_sigaltstack, (long)&ns, 0, 0, 0, 0, 0);
}

// fork の形の clone を、pid の名前空間に合わせて受ける (ns_handle の clone から)。r[0] に答え。
// 子は処理役の写しの上で目を覚まし、名前空間に入ってから子として戻る。fl は受け持つ名前空間のビットを含む
static void pid_clone(unsigned long fl, unsigned long long *r, long (*enter)(unsigned long)) {
    struct pidns_ref nn;  // CLONE_NEWPID: 子が init になる新しい名前空間
    nn.t = 0;
    long nfd = -1;
    if (fl & CLONE_NEWPID_) {
        if (g_pid.t) { r[0] = (unsigned long long)-EPERM; return; }  // ⚠ 入れ子はまだ
        long tmpfd = z2_raw_svc(SYS_memfd_create, (long)"z2k-tmp", 1 /* MFD_CLOEXEC */, 0, 0, 0, 0);  // 空いた番号を 1 つ取る (本物の / は Android が開かせない)
        if (tmpfd < 0) { r[0] = (unsigned long long)tmpfd; return; }
        nfd = z2_raw_svc(SYS_fcntl, tmpfd, 1030 /* F_DUPFD_CLOEXEC */, 900, 0, 0, 0);
        z2_raw_svc(SYS_close, tmpfd, 0, 0, 0, 0, 0);
        if (nfd < 0) { r[0] = (unsigned long long)nfd; return; }
        long e = pidns_new(&nn, nfd);
        if (e < 0) { z2_raw_svc(SYS_close, nfd, 0, 0, 0, 0, 0); r[0] = (unsigned long long)e; return; }
        z2_raw_svc(SYS_fcntl, nfd, 2 /* F_SETFD */, 1 /* FD_CLOEXEC */, 0, 0, 0);  // 親では exec で閉じる
    }
    struct pidns *tgt = nn.t ? nn.t : g_pidc.t ? g_pidc.t : g_pid.t;  // 子が入る名前空間
    if (tgt && !nn.t && __atomic_load_n(&tgt->init_gone, __ATOMIC_ACQUIRE)) { r[0] = (unsigned long long)-ENOMEM; return; }  // init が終わった名前空間 (本物と同じ)
    unsigned long kfl = fl & ~(NS_SUP_ | CLONE_NEWPID_ | CLONE_NEWUSER_ | CLONE_NEWCGROUP_ | 0x100ul /* CLONE_VM */ | 0x4000ul /* CLONE_VFORK */);
    long c = z2_clone5(kfl, 0, r[2], r[3], r[4]);
    if (c == 0) {  // 子
        if (r[1]) { r[31] = r[1]; child_altstack(); }  // 新しいスタック (r[31] が sp。aarch64 の struct sigcontext の regs[31] の次・x86_64 は入口で詰め替えた写し)
        if (nn.t) {
            z2_raw_svc(SYS_dup3, nfd, NS_PID_FD, 0, 0, 0, 0);
            z2_raw_svc(SYS_close, nfd, 0, 0, 0, 0, 0);
            g_pid = nn;
        } else if (g_pidc.t) {
            z2_raw_svc(SYS_dup3, NS_PIDC_FD, NS_PID_FD, 0, 0, 0, 0);
            z2_raw_svc(SYS_close, NS_PIDC_FD, 0, 0, 0, 0, 0);
            if (g_pid.t) z2_raw_svc(SYS_munmap, (long)g_pid.t, (long)PIDNS_MAP, 0, 0, 0, 0);
            g_pid = g_pidc;
            g_pidc.t = 0; g_pidc.ino = 0; g_pidc.dir[0] = 0;
        }
        if (g_pid.t) {
            if (pid_filter() < 0) z2_raw_svc(SYS_exit_group, 127, 0, 0, 0, 0, 0);
            pid_sigwrap_all();  // 起動時に登録された受け手も si_pid を直す包みに
            if (pid_self_v() == 1) {
                pid_watch_start(g_pid.t);  // SUBREAPER の前に (見張りが init の子として戻ってこないように)
                z2_raw_svc(SYS_prctl, 36 /* PR_SET_CHILD_SUBREAPER */, 1, 0, 0, 0, 0);
            }
        }
        if (enter(fl & ~CLONE_NEWPID_) < 0) z2_raw_svc(SYS_exit_group, 127, 0, 0, 0, 0, 0);
        r[0] = 0;
        return;
    }
    long ret = c;
    if (c > 0 && (fl & 0x8000ul /* CLONE_PARENT */)) cg_adopt_child(c);  // 子を自分の cgroup に (z2k.c)
    if (c > 0 && tgt) {
        int v = pid_add(tgt, (int)c);
        if (tgt == g_pid.t && v) ret = v;  // 同じ名前空間の子は見せる pid で (外から見る親には本物)
    }
    if (nn.t) pid_drop(&nn, nfd);
    r[0] = (unsigned long long)ret;
}

// 終わった子を表から外す (wait4 の status)
static int pid_status_reaped(int st) { return (st & 0x7f) != 0x7f && st != 0xffff; }  // 止まった・再開した、でなければ

// /proc/<pid>/stat・status の中の pid の欄を読み替えた memfd を作る (h はホストのパス・real はそのプロセスの本物の pid)
static long pid_proc_rewrite(const char *h, int status, long flags) {
    // status は root の見せかけの Uid・Gid・Cap (z2k.c の proc_fake_open。ps はこれで自分のプロセスを選ぶ) を重ねてから
    long fd = status && g_fakeroot ? proc_fake_open(h, 1, O_CLOEXEC) : z2_raw_svc(SYS_openat, AT_FDCWD, (long)h, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    if (fd < 0) return fd;
    char in[4096], out[4400];
    long n = 0, k;
    while (n < (long)sizeof(in) - 1 && (k = z2_raw_svc(SYS_read, fd, (long)(in + n), (long)sizeof(in) - 1 - n, 0, 0, 0)) > 0) n += k;
    z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    if (n < 0) return n;
    in[n] = 0;
    size_t o = 0;
    if (!status) {  // "pid (comm) S ppid pgrp session tty tpgid ..."
        const char *rp = 0;
        for (const char *q = in; *q; q++) if (*q == ')') rp = q;
        if (!rp) return -EIO;
        long v = 0; const char *q = in;
        while (*q >= '0' && *q <= '9') v = v * 10 + (*q++ - '0');
        o += put_dec(out, (unsigned long)pidp_v_of((int)v));
        size_t ml = (size_t)(rp + 1 - q);
        memcpy(out + o, q, ml); o += ml;
        q = rp + 1;
        for (int field = 0; *q && o < sizeof(out) - 32; field++) {  // field 0 = state
            if (*q == ' ') q++;
            const char *s = q;
            while (*q && *q != ' ') q++;
            out[o++] = ' ';
            if (field == 1 || field == 2 || field == 3 || field == 5) {  // ppid pgrp session tpgid
                long x = 0; int neg = 0; const char *t = s;
                if (*t == '-') { neg = 1; t++; }
                while (t < q && *t >= '0' && *t <= '9') x = x * 10 + (*t++ - '0');
                if (neg) { memcpy(out + o, s, (size_t)(q - s)); o += (size_t)(q - s); }
                else o += put_dec(out + o, (unsigned long)pidp_v_of((int)x));
            } else { memcpy(out + o, s, (size_t)(q - s)); o += (size_t)(q - s); }
        }
    } else {  // "Tgid:\t…" "Pid:\t…" "PPid:\t…" "NStgid:\t…" "NSpid:\t…" "NSpgid:\t…" "NSsid:\t…"
        const char *q = in;
        while (*q && o < sizeof(out) - 64) {
            const char *e = q;
            while (*e && *e != '\n') e++;
            static const char *const keys[] = { "Tgid:", "Pid:", "PPid:", "NStgid:", "NSpid:", "NSpgid:", "NSsid:" };
            int hit = -1;
            for (int i = 0; i < 7; i++) if (startswith(q, keys[i])) { hit = i; break; }
            if (hit >= 0) {
                size_t kl = strlen(keys[hit]);
                memcpy(out + o, q, kl); o += kl;
                out[o++] = '\t';
                const char *t = q + kl;
                while (t < e && (*t == '\t' || *t == ' ')) t++;
                const char *last = t;  // NS* は外から順に並ぶので、最後 (いちばん内側) の値を読む
                for (const char *u = t; u < e; u++) if (*u == '\t' || *u == ' ') last = u + 1;
                long x = 0;
                for (const char *u = hit >= 3 ? last : t; u < e && *u >= '0' && *u <= '9'; u++) x = x * 10 + (*u - '0');
                o += put_dec(out + o, (unsigned long)pidp_v_of((int)x));
            } else { memcpy(out + o, q, (size_t)(e - q)); o += (size_t)(e - q); }
            if (*e == '\n') { out[o++] = '\n'; e++; }
            q = e;
        }
    }
    long mfd = z2_raw_svc(SYS_memfd_create, (long)"z2k-proc", (flags & O_CLOEXEC) ? 1 : 0, 0, 0, 0, 0);
    if (mfd >= 0 && (z2_raw_svc(SYS_write, mfd, (long)out, (long)o, 0, 0, 0) != (long)o ||
                     z2_raw_svc(SYS_lseek, mfd, 0, 0, 0, 0, 0) < 0)) {
        z2_raw_svc(SYS_close, mfd, 0, 0, 0, 0, 0);
        mfd = -EIO;
    }
    return mfd;
}
// /proc/<pid>/… の pid の部分を読む (p は "/proc/" の後)。self・thread-self は自分。数でなければ 0
static long pid_proc_num(const char **p) {
    const char *q = *p;
    long v = 0;
    if (startswith(q, "self") && (q[4] == '/' || !q[4])) { *p = q + 4; return z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0); }
    if (*q < '0' || *q > '9') return 0;
    while (*q >= '0' && *q <= '9') v = v * 10 + (*q++ - '0');
    if (*q && *q != '/') return 0;
    *p = q;
    v = pidp_r_of(v);
    return v > 0 ? v : -1;  // -1 = 名前空間の外
}
// 開く /proc/<pid>/stat・status (dirfd からの相対パスも。ps は /proc/<pid> を開いてから "stat" を読む)。受け持ったら 1
static int pid_proc_open(long dirfd, const char *path, long flags, long *ret) {
    if (!pid_proc_t() || (flags & O_ACCMODE) != O_RDONLY) return 0;
    char h[Z2P_MAX], g[Z2P_MAX];
    if (path[0] == '/' && !startswith(path, "/proc/")) return 0;
    if (z2p_resolve_at2(dirfd, path, 1, h, g) < 0 || !startswith(g, "/proc/") || !startswith(h, "/proc/")) return 0;
    const char *q = g + 6;
    long real = pid_proc_num(&q);
    if (real == 0) return 0;
    if (real < 0) { *ret = -ENOENT; return 1; }
    if (startswith(q, "/task/")) {  // /proc/<pid>/task/<tid>/…
        const char *t = q + 6;
        while (*t >= '0' && *t <= '9') t++;
        q = t;
    }
    int status = streq(q, "/status");
    if (!status && !streq(q, "/stat")) return 0;
    *ret = pid_proc_rewrite(h, status, flags);
    return 1;
}
// 読み替えた後のホストのパスの /proc/<見せる pid>/… を本物の番号へ (z2path.h の z2p_resolve の最後)
static void pidns_fix_host(char *host) {
    if (!pid_proc_t() || !startswith(host, "/proc/")) return;
    const char *q = host + 6;
    if (*q < '0' || *q > '9') return;
    const char *s = q;
    long real = pid_proc_num(&q);
    if (real == 0) return;
    char tmp[Z2P_MAX];
    size_t o = put_str_raw(tmp, "/proc/");
    o += put_dec(tmp + o, (unsigned long)(real > 0 ? real : 0));  // 外のプロセスは無いことに (/proc/0)
    size_t rl = strlen(q);
    if (o + rl + 1 > sizeof(tmp)) return;
    memcpy(tmp + o, q, rl + 1);
    (void)s;
    memcpy(host, tmp, o + rl + 1);
}
// readlink /proc/self・/proc/thread-self。受け持ったら 1
static int pid_readlink(const char *p, char *buf, size_t cap, long *ret) {
    if (!g_pid.t || !p) return 0;
    int th = streq(p, "/proc/thread-self");
    if (!th && !streq(p, "/proc/self")) return 0;
    char out[48];
    size_t o = put_dec(out, (unsigned long)pid_self_v());
    if (th) {
        long tid = z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0), pid = z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
        o += put_str_raw(out + o, "/task/");
        o += put_dec(out + o, (unsigned long)(tid == pid ? pid_self_v() : tid));
    }
    size_t n = o < cap ? o : cap;
    memcpy(buf, out, n);
    *ret = (long)n;
    return 1;
}
// /proc の一覧: 仲間だけを見せる番号で (書き換えた後の長さ)
static long pid_dents(long fd, unsigned char *buf, long n) {
    char lnk[40], path[16];
    memcpy(lnk, "/proc/self/fd/", 14);
    size_t lo = 14 + put_dec(lnk + 14, (unsigned long)fd);
    lnk[lo] = 0;
    long pl = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)lnk, (long)path, sizeof(path) - 1, 0, 0);
    if (pl != 5 || memcmp(path, "/proc", 5)) return n;
    long out = 0;
    for (long off = 0; off < n;) {
        unsigned short reclen = *(unsigned short *)(buf + off + 16);
        char *dn = (char *)(buf + off + 19);
        long keep = 1;
        if (*dn >= '1' && *dn <= '9') {
            long v = 0; const char *q = dn;
            while (*q >= '0' && *q <= '9') v = v * 10 + (*q++ - '0');
            if (!*q) {
                int pv = pidp_v_of((int)v);
                char d[24];
                size_t dl = pv ? put_dec(d, (unsigned long)pv) : 0;
                if (!pv || dl > strlen(dn)) keep = 0;
                else { memcpy(dn, d, dl); dn[dl] = 0; }
            }
        }
        if (keep) { if (out != off) memmove(buf + out, buf + off, reclen); out += reclen; }
        off += reclen;
    }
    if (out == 0 && n > 0) return -EAGAIN;  // 全部隠れた: 呼んだ側が続きを読み直す
    return out;
}

// pid の名前空間に関わる syscall。受け持ったら 1 (r[0] に答え)。引数だけ読み替えて、続きを呼んだ側に任せるときは 0
static int pid_handle(long nr, unsigned long long *r) {
    if (!g_pid.t && !(nr == SYS_getdents64 && pid_proc_t())) return 0;  // /proc の一覧だけ見え方に従う
    switch (nr) {
    case SYS_getpid: r[0] = (unsigned long long)pid_self_v(); return 1;  // getpid
    case SYS_gettid: {  // gettid: 主スレッドだけ見せる pid
        long tid = z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0);
        r[0] = (unsigned long long)(tid == z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0) ? pid_self_v() : tid);
        return 1;
    }
    case SYS_getppid: {  // getppid: 外の親なら 0 (本物の init の親と同じ)
        long pp = z2_raw_svc(SYS_getppid, 0, 0, 0, 0, 0, 0);
        r[0] = (unsigned long long)pid_v_of((int)pp);
        return 1;
    }
    case SYS_exit_group:  // exit_group: init が終わると仲間も終わる
        if (pid_v_of((int)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0)) == 1) {
            struct pidns *t = g_pid.t;
            int self = (int)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
            pid_lock(t);
            t->init_gone = 1;
            for (int i = 0; i < t->n; i++) if (t->e[i].real != self) z2_raw_svc(SYS_kill, t->e[i].real, 9, 0, 0, 0, 0);
            pid_unlock(t);
        }
        return 0;
    case SYS_kill: {  // kill(pid, sig)
        long p = (long)(int)r[0];
        if (p == -1) {  // 仲間全員 (init と自分は除く)
            struct pidns *t = g_pid.t;
            int self = (int)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0), sent = 0;
            long last = -ESRCH;
            pid_lock(t);
            for (int i = 0; i < t->n; i++) {
                if (t->e[i].v == 1 || t->e[i].real == self) continue;
                long e = z2_raw_svc(SYS_kill, t->e[i].real, (long)r[1], 0, 0, 0, 0);
                if (e == 0) sent = 1; else if (e != -ESRCH) last = e;
            }
            pid_unlock(t);
            r[0] = (unsigned long long)(sent ? 0 : last);
            return 1;
        }
        long q = pid_r_of(p < -1 ? -p : p);
        if (q < 0) { r[0] = (unsigned long long)q; return 1; }
        if (p > 0 && pid_init_sig_drop(q, (int)r[1])) { r[0] = 0; return 1; }  // 名前空間の init の守り
        r[0] = (unsigned long long)(p < -1 ? -q : q);
        return 0;  // 本物を呼ぶ (root の見せかけの EPERM → ESRCH も)
    }
    case SYS_tkill: case SYS_rt_sigqueueinfo: case 434: case SYS_sched_setparam: case SYS_sched_setscheduler: case SYS_sched_getscheduler: case SYS_sched_getparam: case SYS_sched_setaffinity: case SYS_sched_getaffinity: {
        // tkill(tid)・rt_sigqueueinfo(tgid)・pidfd_open(pid)・sched_*(pid): 1 番目の引数 (0 = 自分)
        long p = (long)(int)r[0];
        if (p <= 0) return 0;
        long q = pid_r_of(p);
        if (q < 0) { r[0] = (unsigned long long)q; return 1; }
        // tkill・rt_sigqueueinfo: 名前空間の init の守り (1.0.331。表にはプロセスの番号だけなので、主スレッドでないスレッド宛ての tkill は守らない = 本物と同じくそのスレッドにも効くのはプロセスの守りなので ⚠)
        if ((nr == SYS_tkill || nr == SYS_rt_sigqueueinfo) && pid_init_sig_drop(q, (int)r[1])) { r[0] = 0; return 1; }
        r[0] = (unsigned long long)q;
        return 0;
    }
    case SYS_tgkill: case SYS_rt_tgsigqueueinfo: {  // tgkill(tgid, tid)・rt_tgsigqueueinfo
        long tg = (long)(int)r[0], tid = (long)(int)r[1];
        long q = tg > 0 ? pid_r_of(tg) : tg;
        if (q < 0) { r[0] = (unsigned long long)q; return 1; }
        if (tid > 0) {
            if (tid == tg) tid = q;  // 主スレッド
            else { long t2 = pid_r_of(tid); if (t2 > 0) tid = t2; }  // 見せる pid でなければ本物のスレッドの番号のまま
        }
        if (q > 0 && pid_init_sig_drop(q, (int)r[2])) { r[0] = 0; return 1; }  // 名前空間の init の守り (どのスレッド宛てでもプロセスに効く・1.0.331)
        r[0] = (unsigned long long)q; r[1] = (unsigned long long)tid;
        return 0;
    }
    case SYS_setpriority: case SYS_getpriority: {  // set/getpriority(which, who): PRIO_PROCESS (0)・PRIO_PGRP (1)
        long w = (long)(int)r[1];
        if ((r[0] == 0 || r[0] == 1) && w > 0) {
            long q = pid_r_of(w);
            if (q < 0) { r[0] = (unsigned long long)q; return 1; }
            r[1] = (unsigned long long)q;
        }
        return 0;
    }
    case SYS_setpgid: {  // setpgid(pid, pgid)
        long p = (long)(int)r[0], g = (long)(int)r[1];
        if (p > 0 && (p = pid_r_of(p)) < 0) { r[0] = (unsigned long long)p; return 1; }
        if (g > 0 && (g = pid_r_of(g)) < 0) { r[0] = (unsigned long long)-EPERM; return 1; }
        r[0] = (unsigned long long)z2_raw_svc(SYS_setpgid, p, g, 0, 0, 0, 0);
        return 1;
    }
    case SYS_getpgid: case SYS_getsid: {  // getpgid(pid)・getsid(pid): 答えも見せる番号 (外のグループなら 0)
        long p = (long)(int)r[0];
        if (p > 0 && (p = pid_r_of(p)) < 0) { r[0] = (unsigned long long)p; return 1; }
        long e = z2_raw_svc(nr, p, 0, 0, 0, 0, 0);
        r[0] = (unsigned long long)(e > 0 ? pid_v_of((int)e) : e);
        return 1;
    }
    case SYS_setsid: {  // setsid: 新しいセッションの番号は自分の pid
        long e = z2_raw_svc(SYS_setsid, 0, 0, 0, 0, 0, 0);
        r[0] = (unsigned long long)(e > 0 ? pid_v_of((int)e) : e);
        return 1;
    }
    case SYS_ioctl: {  // ioctl: TIOCGPGRP・TIOCSPGRP・TIOCGSID (pid_filter が捕まえるもの)
        // ほかのフィルタも ioctl を捕まえる (§vnet の SIOC*IF*・termios2)。それは後ろの処理へ渡す
        uint32_t req = (uint32_t)r[1];
        if (req != 0x540f && req != 0x5410 && req != 0x5429) return 0;
        int x = 0;
        if (!r[2]) { r[0] = (unsigned long long)-EFAULT; return 1; }
        if (r[1] == 0x5410) {
            long q = pid_r_of(*(int *)r[2]);
            if (q < 0) { r[0] = (unsigned long long)-EPERM; return 1; }
            x = (int)q;
            r[0] = (unsigned long long)z2_raw_svc(SYS_ioctl, (long)r[0], 0x5410, (long)&x, 0, 0, 0);
            return 1;
        }
        long e = z2_raw_svc(SYS_ioctl, (long)r[0], (long)r[1], (long)&x, 0, 0, 0);
        if (e == 0) *(int *)r[2] = pid_v_of(x);
        r[0] = (unsigned long long)e;
        return 1;
    }
    case SYS_waitid: {  // waitid(idtype, id, infop, options, rusage)
        long id = (long)(int)r[1];
        if ((r[0] == 1 /* P_PID */ || r[0] == 2 /* P_PGID */) && id > 0) {
            long q = pid_r_of(id);
            if (q < 0) { r[0] = (unsigned long long)-ECHILD; return 1; }
            id = q;
        }
        unsigned char si[128];
        unsigned char *ip = r[2] ? (unsigned char *)r[2] : si;
        long e = z2_raw_svc(SYS_waitid, (long)r[0], id, (long)ip, (long)r[3], (long)r[4], 0);
        if (e == 0) {
            int *spid = (int *)(ip + 16), code = *(int *)(ip + 8);
            int real = *spid;
            if (real > 0) {
                int v = pid_v_of(real);
                if (v) *spid = v;
                if ((r[3] & 4 /* WEXITED */) && !(r[3] & 0x01000000 /* WNOWAIT */) && code >= 1 && code <= 3) pid_del(g_pid.t, real);
            }
        }
        r[0] = (unsigned long long)e;
        return 1;
    }
    case SYS_getdents64: {  // getdents64(fd, buf, n): /proc の一覧だけ書き換える
        for (;;) {
            long e = z2_raw_svc(SYS_getdents64, (long)r[0], (long)r[1], (long)r[2], 0, 0, 0);
            if (e <= 0) { r[0] = (unsigned long long)e; return 1; }
            long m = pid_dents((long)(int)r[0], (unsigned char *)r[1], e);
            if (m != -EAGAIN) { r[0] = (unsigned long long)m; return 1; }
        }
    }
    }
    return 0;
}
// wait4 の引数の pid (z2k.c の wait4 の処理から)。名前空間の外の子なら -ECHILD
static long pid_wait_arg(long p) {
    if (!g_pid.t || p == -1 || p == 0) return p;
    long q = pid_r_of(p < -1 ? -p : p);
    if (q < 0) return -ECHILD;
    return p < -1 ? -q : q;
}
// wait4 の答え (本物の pid) を見せる番号に。終わった子は表から外す
static long pid_wait_ret(long w, int st) {
    if (!g_pid.t || w <= 0) return w;
    int v = pid_v_of((int)w);
    if (pid_status_reaped(st)) pid_del(g_pid.t, (int)w);
    return v ? v : w;
}

#include "z2net.h"  // net の名前空間 (§vnet)。ns_lock・ipcns_gc の後、ns_enter の前

// 頼まれた名前空間に入る (unshare と clone の子)
static long mntns_new(void);
static long ns_enter(unsigned long fl) {
    long e = 0;
    if ((fl & CLONE_NEWUSER_) && (e = userns_new()) < 0) return e;  // user が先 (中の capability でほかを作る。本物と同じ)
    if ((fl & CLONE_NEWNS_) && (e = mntns_new()) < 0) return e;
    if ((fl & CLONE_NEWUTS_) && (e = uts_new()) < 0) return e;
    if ((fl & CLONE_NEWNET_) && (e = netns_new()) < 0) return e;
    if ((fl & CLONE_NEWIPC_) && (e = ipcns_new()) < 0) return e;
    return 0;
}

// 名前空間の syscall。受け持ったら 1 (r[0] に答え)
static int ns_setns(unsigned long long *r);
static int ns_handle(long nr, unsigned long long *r) {
    switch (nr) {
    case SYS_setns: return ns_setns(r);  // setns (下の節)
    case SYS_unshare: {  // unshare(flags): 受け持つ名前空間のビット・CLONE_FS を付けたときだけ捕まえている
        unsigned long fl = r[0];
        if (fl & 0x80 /* CLONE_NEWTIME */) {  // time 名前空間: 受けるが何もしない (ずらし (timens_offsets) が無ければ外と同じ。Docker 29 は既定で作る・1.0.314)
            fl &= ~0x80ul;
            if (!fl) { r[0] = 0; return 1; }
            r[0] = fl;  // 残りを本物へ回すときも外した形で
        }
        if (fl & NS_ALL_ & ~NS_SUP4_) return 0;  // まだ無い名前空間はカーネルに
        if ((fl & CLONE_NEWUSER_) && !g_fakeroot) return 0;  // user 名前空間は root の見せかけのときだけ (§userns)
        if ((fl & NS_SUP4_) && !(fl & CLONE_NEWUSER_) && !ns_priv()) { r[0] = (unsigned long long)-EPERM; return 1; }
        if ((fl & CLONE_NEWPID_) && g_pid.t) { r[0] = (unsigned long long)-EPERM; return 1; }  // ⚠ pid の入れ子はまだ
        if (fl & CLONE_NEWNS_) fl |= 0x200 /* CLONE_FS */;  // Linux は unshare(CLONE_NEWNS) に CLONE_FS を足す
        if (fl & ~NS_SUP4_) {  // CLONE_FS・CLONE_FILES・CLONE_SYSVSEM などは本物で
            long e = z2_raw_svc(SYS_unshare, (long)(fl & ~NS_SUP4_), 0, 0, 0, 0, 0);
            if (e < 0) { r[0] = (unsigned long long)e; return 1; }
            if (fl & 0x200 /* CLONE_FS */) fs_thread_mark();
        }
        // 他のスレッドからは元のルートを引き続き使えるよう、mount と pivot_root はこのスレッドの表に当てる。
        if ((fl & CLONE_NEWNS_) && z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0) != z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0)) {
            if (!fs_thread_private()) { r[0] = (unsigned long long)-ENOMEM; return 1; }
            fl &= ~CLONE_NEWNS_;
        }
        long e = ns_enter(fl);
        if (e == 0 && (fl & CLONE_NEWPID_)) e = pidns_unshare();  // 自分はそのまま、次の子から
        r[0] = (unsigned long long)e;
        return 1;
    }
    case SYS_clone: {  // clone(flags, stack, ptid, tls, ctid): 名前空間のビットを付けたとき・pid の名前空間の中のスレッドでない形
        unsigned long fl = r[0];
        int pidwork = g_pid.t || g_pidc.t || (fl & CLONE_NEWPID_);
        if (fl & NS_CLONE_ & ~NS_SUP4_) return 0;  // まだ無い名前空間もある
        if ((fl & CLONE_NEWUSER_) && !g_fakeroot) return 0;  // §userns は root の見せかけのときだけ
        if (pidwork && !(fl & 0x10000ul /* CLONE_THREAD */)) {  // pid の名前空間: vfork の形も fork にして受ける
            if ((fl & (NS_SUP2_ | CLONE_NEWCGROUP_)) && !(fl & CLONE_NEWUSER_) && !ns_priv()) { r[0] = (unsigned long long)-EPERM; return 1; }
            pid_clone(fl, r, ns_enter);
            return 1;
        }
        if ((fl & 0x8000ul /* CLONE_PARENT */) && !(fl & (NS_SUP_ | CLONE_NEWUSER_ | CLONE_NEWCGROUP_)) && !(fl & 0x10000ul /* CLONE_THREAD */)) {
            // CLONE_PARENT (1.1.32): 子を自分の cgroup に足す (z2k.c の cg_adopt_child)。runc の init は最初の段から
            // CLONE_PARENT で次の段を作るので、親子をたどれずコンテナが cgroup から外れていた。形は pid_clone と同じ
            // (処理役の中で呼ぶので、メモリを共有する vfork の形も fork にして受ける)
            long c = z2_clone5(fl & ~(0x100ul /* CLONE_VM */ | 0x4000ul /* CLONE_VFORK */), 0, r[2], r[3], r[4]);
            if (c == 0) { if (r[1]) { r[31] = r[1]; child_altstack(); } r[0] = 0; return 1; }  // 子: 新しいスタック (r[31] が sp。z2arch.h)
            if (c > 0) cg_adopt_child(c);
            r[0] = (unsigned long long)c;
            return 1;
        }
        if (!(fl & (NS_SUP_ | CLONE_NEWUSER_ | CLONE_NEWCGROUP_))) return 0;
        // 処理役の中で clone を呼ぶので、子は処理役の写しの上で目を覚ます。メモリを共有する形 (スレッド・vfork)
        // や新しいスタックでは、処理役のフレームを親と取り合うので受けない (カーネルに任せて EPERM)
        if ((fl & (0x100ul /* CLONE_VM */ | 0x4000ul /* CLONE_VFORK */ | 0x10000ul /* CLONE_THREAD */)) || r[1]) return 0;
        if (!(fl & CLONE_NEWUSER_) && !ns_priv()) { r[0] = (unsigned long long)-EPERM; return 1; }
        long c = z2_clone5(fl & ~(NS_SUP_ | CLONE_NEWUSER_ | CLONE_NEWCGROUP_), 0, r[2], r[3], r[4]);
        if (c == 0 && ns_enter(fl) < 0) z2_raw_svc(SYS_exit_group, 127, 0, 0, 0, 0, 0);  // 子: 名前空間に入れなければ続けられない
        r[0] = (unsigned long long)c;
        return 1;
    }
    case SYS_pivot_root: return mnt_pivot(r);  // pivot_root (§ns の mount)
    case SYS_uname: {  // uname(buf): 新しい UTS 名前空間のときだけ捕まえている
        long e = z2_raw_svc(SYS_uname, (long)r[0], 0, 0, 0, 0, 0);
        if (e == 0 && g_uts) {
            char *u = (char *)r[0];
            uts_lock(); memcpy(u + 65, g_uts->host, 65); memcpy(u + 325, g_uts->dom, 65); uts_unlock();
        }
        r[0] = (unsigned long long)e;
        return 1;
    }
    case SYS_sethostname: case SYS_setdomainname: {  // sethostname / setdomainname (name, len)
        if (!g_uts) return 0;  // 最初の名前空間は本物 (Android は断る)
        if (!ns_priv()) { r[0] = (unsigned long long)-EPERM; return 1; }
        long len = (long)r[1];
        if (len < 0 || len > 64) { r[0] = (unsigned long long)-EINVAL; return 1; }
        if (len && !r[0]) { r[0] = (unsigned long long)-EFAULT; return 1; }
        uts_lock();
        char *d = nr == SYS_sethostname ? g_uts->host : g_uts->dom;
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
    long mfd = z2_raw_svc(SYS_memfd_create, (long)"z2k-proc", (flags & O_CLOEXEC) ? 1 : 0, 0, 0, 0, 0);
    if (mfd >= 0 && (z2_raw_svc(SYS_write, mfd, (long)out, (long)n, 0, 0, 0) != (long)n ||
                     z2_raw_svc(SYS_lseek, mfd, 0, 0, 0, 0, 0) < 0)) {
        z2_raw_svc(SYS_close, mfd, 0, 0, 0, 0, 0);
        mfd = -EIO;
    }
    *ret = mfd;
    return 1;
}

// ---- /proc/<pid>/ns/* と setns (§ns・1.0.271) ----
// Android のアプリは /proc/<pid>/ns/* を開けない (EACCES)。z2k の名前空間の実体 (UTS の memfd・IPC・mount・pid の
// alive) を指す fd を返し、setns はその fd の指す先の名前空間に入る (nsenter・コンテナの exec が使う)。
//   - 自分の名前空間なら自分の決まった番号の fd を dup、ほかのプロセスなら /proc/<pid>/fd/<決まった番号> を開き直す
//   - 最初の (Android の) 名前空間は、印の memfd ("z2k-nsinit-<種類>") で表す。そこへ setns すると最初の名前空間に戻る
//   - readlink /proc/<pid>/ns/<種類> も同じ実体の inode で答える (最初の名前空間は本物の決まった番号)
// ⚠ まだ無いもの: stat の inode (net・user・cgroup・time は下のとおり、いつも最初の名前空間)
// user・cgroup・time は z2k が作らない (全員が最初の名前空間。net は 1.0.282 から §vnet)。いつも最初の名前空間の印を返し、そこへの setns は
// 何もしないで成功 (crun exec は全部の種類を開いて入る。⚠ user 名前空間 (§userns) の中でも最初のものに見える)
enum { NSK_UTS, NSK_IPC, NSK_MNT, NSK_PID, NSK_PIDC, NSK_NET, NSK_USER, NSK_CGROUP, NSK_TIME, NSK_TIMEC, NSK_N };
static const char *const g_nsk_name[NSK_N] = { "uts", "ipc", "mnt", "pid", "pid_for_children", "net", "user", "cgroup", "time", "time_for_children" };
static const unsigned long g_nsk_init_ino[NSK_N] = { 4026531838ul, 4026531839ul, 4026531840ul, 4026531836ul, 4026531836ul,
                                                     4026531992ul, 4026531837ul, 4026531835ul, 4026531834ul, 4026531834ul };
static int nsk_base(int k) { return k == NSK_PIDC ? NSK_PID : k == NSK_TIMEC ? NSK_TIME : k; }  // 印・答えの名前の種類
static int nsk_fixed(int k) { return k >= NSK_USER; }  // いつも最初の名前空間 (net は §vnet)
static int strhas_(const char *s, const char *sub) {
    size_t n = strlen(sub);
    for (; *s; s++) if (!memcmp(s, sub, n)) return 1;
    return 0;
}
// fd の指す先 (readlink の答え) が z2k の名前空間のどれか。印なら 0x10 を足す。どれでもなければ -1
static int ns_kind_of_link(const char *l) {
    if (startswith(l, "/memfd:z2k-uts")) return NSK_UTS;
    if (strhas_(l, "/.z2k-net/ns-") && strlen(l) > 6 && streq(l + strlen(l) - 6, "/alive")) return NSK_NET;
    if (strlen(l) > 15 && streq(l + strlen(l) - 15, "/.z2k-net/init0")) return 0x10 | NSK_NET;  // 最初の名前空間を bind で取っておいたもの (netns_bind_src)
    if (startswith(l, "/memfd:z2k-nsinit-")) {
        const char *t = l + 18;
        for (int k = 0; k < NSK_N; k++) {
            if (nsk_base(k) != k) continue;
            size_t n = strlen(g_nsk_name[k]);
            if (!memcmp(t, g_nsk_name[k], n) && (t[n] == ' ' || !t[n])) return 0x10 | k;
        }
        return -1;
    }
    size_t n = strlen(l);
    if (n < 6 || !streq(l + n - 6, "/alive")) return -1;
    if (strhas_(l, "/.z2k-ipc/ns-")) return NSK_IPC;
    if (strhas_(l, "/.z2k-mnt/ns-")) return NSK_MNT;
    if (strhas_(l, "/.z2k-pid/ns-")) return NSK_PID;
    return -1;
}
static long ns_link_of(const char *path, char *out, size_t cap) {
    long n = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)path, (long)out, (long)cap - 1, 0, 0);
    if (n < 0) return n;
    out[n] = 0;
    return n;
}
// "/proc/<self|thread-self|番号>/ns/<種類>" を読む。real に本物の pid (自分なら 0)、種類を返す (当たらなければ -1)
static int ns_parse_path(const char *p, long *real) {
    if (!p || !startswith(p, "/proc/")) return -1;
    const char *q = p + 6;
    long self = z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0), v;
    if (startswith(q, "self/ns/")) { v = 0; q += 8; }
    else if (startswith(q, "thread-self/ns/")) { v = 0; q += 15; }
    else {
        int me = startswith(q, "self/task/");
        if (me) q += 4;  // "/task/" の前まで
        else if (*q < '0' || *q > '9') return -1;
        v = 0;
        while (!me && *q >= '0' && *q <= '9') v = v * 10 + (*q++ - '0');
        // /proc/<pid>/task/<tid>/ns/<種類> (Go はスレッドの名前空間をこの形で開く)。⚠ 名前空間はプロセスごとなので tid は見ない
        if (startswith(q, "/task/")) {
            q += 6;
            const char *t = q;
            while (*q >= '0' && *q <= '9') q++;
            if (q == t) return -1;
        } else if (me) return -1;
        if (!startswith(q, "/ns/")) return -1;
        q += 4;
        if (!me && g_pid.t && (v = pid_r_of(v)) < 0) return -1;  // pid の名前空間の中の番号
        if (v == self) v = 0;
    }
    for (int k = 0; k < NSK_N; k++) if (streq(q, g_nsk_name[k])) { *real = v; return k; }
    return -1;
}
static long ns_own_fd(int k) {  // 自分の名前空間の fd (最初の名前空間なら -1)
    switch (k) {
    case NSK_UTS: return g_uts ? NS_UTS_FD : -1;
    case NSK_IPC: return g_ipcns_dir[0] ? NS_IPC_FD : -1;
    case NSK_MNT: return g_mnt_dir[0] ? NS_MNT_FD : -1;
    case NSK_PID: return g_pid.t ? NS_PID_FD : -1;
    case NSK_PIDC: return g_pidc.t ? NS_PIDC_FD : g_pid.t ? NS_PID_FD : -1;
    case NSK_NET: return g_net ? NS_NET_FD : -1;
    }
    return -1;
}
// ほかのプロセスの名前空間の fd のパス (/proc/<pid>/fd/<決まった番号>)。最初の名前空間なら 0
static int ns_other_path(long real, int k, char *path) {
    static const long fds[NSK_PIDC + 1] = { NS_UTS_FD, NS_IPC_FD, NS_MNT_FD, NS_PID_FD, NS_PIDC_FD };
    if (nsk_fixed(k)) return 0;
    for (int pass = 0; pass < 2; pass++) {
        long fd = k == NSK_NET ? NS_NET_FD_P : fds[k];  // 相手のプロセスの分 (957)。NS_NET_FD は呼んだスレッドの組の番号になり、Go のスレッドから引くと見つからなかった (1.0.320)
        if (k == NSK_PIDC && pass == 1) fd = NS_PID_FD;  // 子の行き先が無ければ自分の名前空間
        else if (pass == 1) break;
        size_t o = put_str_raw(path, "/proc/");
        o += put_dec(path + o, (unsigned long)real);
        o += put_str_raw(path + o, "/fd/");
        o += put_dec(path + o, (unsigned long)fd);
        path[o] = 0;
        char l[Z2P_MAX];
        if (ns_link_of(path, l, sizeof(l)) < 0) continue;
        int kk = ns_kind_of_link(l);
        if (kk == (k == NSK_PIDC ? NSK_PID : k)) return 1;
    }
    return 0;
}
// 名前空間を bind で取っておく (§vnet。ip netns add・Podman の /run/netns/netns-…)
// mount --bind /proc/<pid>/[task/<tid>/]ns/net <ファイル> の写し元を、その名前空間の表 (alive) のホストのパスに読み替える。
// 写し先を開くと表のファイルが開くので、setns・IFLA_NET_NS_FD はそのまま通る。bind の間は表を片付けない
// (表のフォルダに pin-<mount の名前空間のフォルダ> を置く。ns_pinned)。受け持ったら 1 (*e に 0 か errno)
static int netns_bind_src(const char *src, char *host, long *e) {
    long real;
    if (ns_parse_path(src, &real) != NSK_NET) return 0;
    char p[64], l[Z2P_MAX];
    *e = -EINVAL;
    if (real == 0) {
        if (!g_net) {  // 最初の (Android の) 名前空間: 印のファイル <置き場>/init0 を写し元にする (開いて setns すると最初の名前空間へ・1.0.314)
            if (net_base(host) < 0) return 1;
            z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)host, 0700, 0, 0, 0);
            size_t hl = strlen(host);
            if (hl + 8 > Z2P_MAX) return 1;
            memcpy(host + hl, "/init0", 7);
            long f = z2_raw_svc(SYS_openat, AT_FDCWD, (long)host, O_WRONLY | O_CREAT | O_CLOEXEC, 0600, 0, 0);
            if (f < 0) return 1;
            z2_raw_svc(SYS_close, f, 0, 0, 0, 0, 0);
            *e = 0;
            return 1;
        }
        size_t o = put_str_raw(p, "/proc/self/fd/");
        o += put_dec(p + o, NS_NET_FD);
        p[o] = 0;
    } else if (!ns_other_path(real, NSK_NET, p)) return 1;
    if (ns_link_of(p, l, sizeof(l)) < 0 || ns_kind_of_link(l) != NSK_NET) return 1;
    size_t ll = strlen(l);
    const char *mn = strrchr_(g_mnt_dir, '/');
    if (!mn || ll + strlen(mn) + 8 > Z2P_MAX) return 1;
    memcpy(host, l, ll + 1);
    char pin[Z2P_MAX];
    memcpy(pin, l, ll - 5);  // ".../ns-<名前>/alive" の alive の前まで (/ は残す。1.0.312 までは / ごと削ってフォルダの外に置いていた = 印が効かなかった)
    size_t o = ll - 5;
    o += put_str_raw(pin + o, "pin-");
    put_str_raw(pin + o, mn + 1);
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)pin, O_WRONLY | O_CREAT | O_CLOEXEC, 0600, 0, 0);
    if (fd >= 0) z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    *e = 0;
    return 1;
}
static int netns_is_alive(const char *h) {  // ホストのパスが net の表 (alive) か
    size_t n = strlen(h);
    return n > 6 && streq(h + n - 6, "/alive") && strhas_(h, "/.z2k-net/ns-");
}
// umount の後: 同じ表を指す bind がこの mount の名前空間に残っていなければ印を外す
static void netns_unbind(const char *host) {
    if (!netns_is_alive(host)) return;
    for (int j = 0; j < g_z2p.nbinds; j++) if (streq(g_z2p.binds[j].host, host)) return;
    const char *mn = strrchr_(g_mnt_dir, '/');
    size_t ll = strlen(host);
    if (!mn || ll + strlen(mn) + 8 > Z2P_MAX) return;
    char pin[Z2P_MAX];
    memcpy(pin, host, ll - 5);  // netns_bind_src と同じ所 (フォルダの中)
    size_t o = ll - 5;
    o += put_str_raw(pin + o, "pin-");
    put_str_raw(pin + o, mn + 1);
    z2_raw_svc(SYS_unlinkat, AT_FDCWD, (long)pin, 0, 0, 0, 0);
}

// readlink /proc/<pid>/ns/<種類>。受け持ったら 1
static int ns_readlink(const char *p, char *buf, size_t cap, long *ret) {
    long real;
    int k = ns_parse_path(p, &real);
    if (k < 0) return 0;
    unsigned long ino = g_nsk_init_ino[k];
    if (real == 0) {
        if (k == NSK_UTS && g_uts) ino = g_uts_ino;
        else if (k == NSK_NET && g_net) ino = g_net_ino;
        else if (k == NSK_IPC && g_ipcns_dir[0]) ino = g_ipcns_ino;
        else if (k == NSK_MNT && g_mnt_dir[0]) ino = g_mnt_ino;
        else if (k == NSK_PID && g_pid.t) ino = g_pid.ino;
        else if (k == NSK_PIDC && (g_pidc.t || g_pid.t)) ino = g_pidc.t ? g_pidc.ino : g_pid.ino;
    } else {
        char path[64];
        unsigned long st[Z2ST_WORDS];
        if (z2_raw_svc(SYS_kill, real, 0, 0, 0, 0, 0) == -ESRCH) { *ret = -ENOENT; return 1; }
        if (ns_other_path(real, k, path) && z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)path, (long)st, 0, 0, 0) == 0) ino = st[1];
    }
    char out[48];
    size_t o = put_str_raw(out, g_nsk_name[nsk_base(k)]);
    out[o++] = ':'; out[o++] = '[';
    o += put_dec(out + o, ino);
    out[o++] = ']';
    size_t n = o < cap ? o : cap;
    memcpy(buf, out, n);
    *ret = (long)n;
    return 1;
}
// open /proc/<pid>/ns/<種類>。受け持ったら 1 (*ret に fd か負の値)
static int ns_open(long dirfd, const char *path, long flags, long *ret) {
    if (!path || !path[0]) return 0;
    char h[Z2P_MAX], g[Z2P_MAX];
    if (path[0] != '/') {  // /proc を開いた fd からの "<pid>/ns/mnt" (crun の libcrun_open_proc_file)
        if (dirfd == AT_FDCWD || !strhas_(path, "ns/")) return 0;
        if (z2p_resolve_at2(dirfd, path, 0, h, g) < 0 || !startswith(g, "/proc/")) return 0;
        path = g;
    }
    long real;
    int k = ns_parse_path(path, &real);
    if (k < 0) return 0;
    int cloexec = (flags & O_CLOEXEC) != 0, initial = 0;
    long fd = 0;
    if (real == 0) {
        long own = ns_own_fd(k);
        if (own >= 0) fd = z2_raw_svc(SYS_fcntl, own, cloexec ? 1030 /* F_DUPFD_CLOEXEC */ : 0 /* F_DUPFD */, 0, 0, 0, 0);
        else initial = 1;
    } else {
        char p[64];
        if (z2_raw_svc(SYS_kill, real, 0, 0, 0, 0, 0) == -ESRCH) { *ret = -ENOENT; return 1; }
        // 読み書きで開く (setns で表を MAP_SHARED の書き込みで写すため)
        if (ns_other_path(real, k, p)) fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDWR | (cloexec ? O_CLOEXEC : 0), 0, 0, 0);
        else initial = 1;
        if (fd == -EACCES) fd = memfd_reopen(p, O_RDWR | (cloexec ? O_CLOEXEC : 0));  // UTS の memfd (§memfd)
    }
    if (initial) {  // 最初の名前空間の印
        char nm[40];
        size_t o = put_str_raw(nm, "z2k-nsinit-");
        put_str_raw(nm + o, g_nsk_name[nsk_base(k)]);
        fd = z2_raw_svc(SYS_memfd_create, (long)nm, cloexec ? 1 : 0, 0, 0, 0, 0);
    }
    *ret = fd;
    return 1;
}
// /proc/<pid>/ns/<種類> の stat・faccessat (1.1.32): Android のカーネルには ipc・pid・pid_for_children・user のファイルが無い
// (ENOENT)。開くのは ns_open が受け持つので、stat も同じものを開いて答える。runc は path で入る名前空間の有無を
// os.Stat で確かめ、無いと「namespace NEWIPC is not supported」で止まった (podman の pod が IPC を共有するとき)。受け持ったら 1
static int ns_stat(long nr, unsigned long long *r, long *ret) {
    const char *path = (const char *)r[1];
    if (!path || !path[0] || (path[0] == '/' ? !startswith(path, "/proc/") : !strhas_(path, "ns/"))) return 0;
    char h[Z2P_MAX], g[Z2P_MAX];
    const char *gp = path;
    if (path[0] != '/') {
        if ((int)r[0] == AT_FDCWD || z2p_resolve_at2((long)(int)r[0], path, 0, h, g) < 0 || !startswith(g, "/proc/")) return 0;
        gp = g;
    }
    long real;
    int k = ns_parse_path(gp, &real);
    if (k < 0) return 0;
    // user は z2k の user 名前空間 (§userns) の中だけ。最初の名前空間で「ある」と答えると、Podman (containers/storage) が
    // user 名前空間を使えると見て /proc/self/uid_map を読みに行き、無くて build の RUN が止まった (本物でも ns/user と uid_map は対)
    if (k == NSK_USER && !g_userns.on) return 0;
    char own[40];
    size_t o = put_str_raw(own, "/proc/self/ns/");
    put_str_raw(own + o, g_nsk_name[k]);
    if (z2_raw_svc(SYS_faccessat, AT_FDCWD, (long)own, 0, 0, 0, 0) != -ENOENT) return 0;  // 本物にある種類は本物のまま
    long fd = -1;
    if (!ns_open(AT_FDCWD, gp, O_RDONLY | O_CLOEXEC, &fd)) return 0;
    if (fd < 0) { *ret = fd; return 1; }
    if (nr == SYS_newfstatat) *ret = z2_raw_svc(SYS_newfstatat, fd, (long)"", (long)r[2], 0x1000 /* AT_EMPTY_PATH */, 0, 0);
    else if (nr == SYS_statx) *ret = z2_raw_svc(SYS_statx, fd, (long)"", 0x1000, (long)(unsigned int)r[3], (long)r[4], 0);
    else *ret = 0;  // faccessat・faccessat2: ある
    z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    return 1;
}
// 種類 k の名前空間に入る (fd はその実体。init なら最初の名前空間へ)。0 か負の errno
static long ns_join(int k, long fd, int init) {
    long e = 0;
    if (nsk_fixed(k)) return init ? 0 : -EINVAL;  // user・cgroup・time: 最初の名前空間のまま
    if (k == NSK_NET) {  // §vnet
        netns_thread_note();  // 主スレッドでなければ変える前を取っておく (z2net.h の g_nsthr)
        if (init) { netns_leave(); return 0; }
        if (fd != NS_NET_FD) {
            // 表は書き込みで写す (MAP_SHARED) ので、読むだけで開いた fd (netavark は /run/netns/<名前> を O_RDONLY) は開き直す
            char pp[40];
            size_t o = put_str_raw(pp, "/proc/self/fd/");
            o += put_dec(pp + o, (unsigned long)fd);
            pp[o] = 0;
            long rw = z2_raw_svc(SYS_openat, AT_FDCWD, (long)pp, O_RDWR | O_CLOEXEC, 0, 0, 0);
            e = z2_raw_svc(SYS_dup3, rw >= 0 ? rw : fd, NS_NET_FD, 0, 0, 0, 0);
            if (rw >= 0) z2_raw_svc(SYS_close, rw, 0, 0, 0, 0, 0);
            if (e < 0) return e;
        }
        z2_raw_svc(SYS_flock, NS_NET_FD, 1 /* LOCK_SH */, 0, 0, 0, 0);
        if (netns_map(NS_NET_FD) < 0) return -EINVAL;
        return vs_filter();
    }
    switch (k) {
    case NSK_UTS:
        if (init) {
            if (g_uts) { z2_raw_svc(SYS_munmap, (long)g_uts, 4096, 0, 0, 0, 0); g_uts = 0; z2_raw_svc(SYS_close, NS_UTS_FD, 0, 0, 0, 0, 0); }
        } else {
            // ⚠ 途中で g_uts を 0 にしない・古い写しを外さない (1.1.2): ほかのスレッドが uname の途中で読んでいることがある
            // (0 ならホストの名前を返し、外した写しなら落ちる)。uts_map が新しい写しを付け替える。古い写しは 4KB 残る
            if (fd != NS_UTS_FD) e = z2_raw_svc(SYS_dup3, fd, NS_UTS_FD, 0, 0, 0, 0);
            if (e >= 0 && uts_map(NS_UTS_FD) < 0) e = -EINVAL;
            if (e >= 0) e = uts_filter();
        }
        break;
    case NSK_IPC:
        if (init) { ipc_reset(); g_ipcns_dir[0] = 0; g_ipcns_ino = 0; z2_raw_svc(SYS_close, NS_IPC_FD, 0, 0, 0, 0, 0); break; }
        if (fd != NS_IPC_FD && (e = z2_raw_svc(SYS_dup3, fd, NS_IPC_FD, 0, 0, 0, 0)) < 0) break;
        z2_raw_svc(SYS_flock, NS_IPC_FD, 1 /* LOCK_SH */, 0, 0, 0, 0);
        if (ipcns_adopt(NS_IPC_FD) < 0) e = -EINVAL;
        break;
    case NSK_MNT:
        if (init) { e = -EINVAL; break; }  // rootfs を使わない最初の名前空間には戻れない
        if (fs_thread_private()) { e = mnt_thread_join(fd); break; }  // CLONE_FS を分けたスレッド: そのスレッドだけ (mnt_thread_join)
        if (fd != NS_MNT_FD && (e = z2_raw_svc(SYS_dup3, fd, NS_MNT_FD, 0, 0, 0, 0)) < 0) break;
        z2_raw_svc(SYS_flock, NS_MNT_FD, 1 /* LOCK_SH */, 0, 0, 0, 0);
        if (mnt_adopt(NS_MNT_FD) < 0) { e = -EINVAL; break; }
        g_mnt_private = 0;
        mnt_lock(); mnt_pull(); mnt_unlock();
        z2_raw_svc(SYS_chdir, (long)g_z2p.root, 0, 0, 0, 0, 0);  // 本物も setns(mnt) で / と作業フォルダが名前空間の / になる
        pid_view_join();  // /proc はその名前空間の /proc の pid の名前空間で見せる
        break;
    case NSK_PID:  // 子の行き先だけ変わる (本物と同じ)
        if (init) {
            if (g_pid.t) { e = -EINVAL; break; }  // 外 (先祖) の名前空間へは入れない
            if (g_pidc.t) pid_drop(&g_pidc, NS_PIDC_FD);
            break;
        } else {
            unsigned long st[Z2ST_WORDS];
            if (z2_raw_svc(SYS_fstat, fd, (long)st, 0, 0, 0, 0) < 0) { e = -EBADF; break; }
            if (g_pid.t && st[1] == g_pid.ino) { if (g_pidc.t) pid_drop(&g_pidc, NS_PIDC_FD); break; }
            if (g_pid.t) { e = -EINVAL; break; }  // ⚠ 入れ子はまだ
            if (fd != NS_PIDC_FD && (e = z2_raw_svc(SYS_dup3, fd, NS_PIDC_FD, 0, 0, 0, 0)) < 0) break;
            z2_raw_svc(SYS_flock, NS_PIDC_FD, 1 /* LOCK_SH */, 0, 0, 0, 0);
            if (pid_adopt(NS_PIDC_FD, &g_pidc) < 0) { e = -EINVAL; break; }
            e = pid_filter();
        }
        break;
    }
    return e < 0 ? e : 0;
}
static const unsigned long g_nsk_bit[NSK_N] = { CLONE_NEWUTS_, CLONE_NEWIPC_, CLONE_NEWNS_, 0x20000000ul, 0x20000000ul,
                                               0x40000000ul /* NET */, CLONE_NEWUSER_, 0x02000000ul /* CGROUP */, 0x80ul /* TIME */, 0x80ul };
// pidfd を渡す setns (util-linux 2.38 以降の nsenter): 相手の名前空間の実体を開いて、頼まれた種類に順に入る
static long ns_setns_pidfd(long fd, unsigned long flags) {
    if (!flags || (flags & ~NS_ALL_)) return -EINVAL;  // net・user・cgroup・time は全員が最初の名前空間なので、入っても同じ
    char p[48], buf[1024];
    size_t o = put_str_raw(p, "/proc/self/fdinfo/");
    o += put_dec(p + o, (unsigned long)fd);
    p[o] = 0;
    long f = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    if (f < 0) return -EBADF;
    long n = z2_raw_svc(SYS_read, f, (long)buf, sizeof(buf) - 1, 0, 0, 0);
    z2_raw_svc(SYS_close, f, 0, 0, 0, 0, 0);
    if (n <= 0) return -EBADF;
    buf[n] = 0;
    long real = -1;
    for (const char *q = buf; *q; q++) {
        if ((q == buf || q[-1] == '\n') && startswith(q, "Pid:")) {
            q += 4;
            while (*q == '\t' || *q == ' ') q++;
            real = 0;
            if (*q == '-') { real = -1; break; }  // 終わったプロセス
            while (*q >= '0' && *q <= '9') real = real * 10 + (*q++ - '0');
            break;
        }
    }
    if (real <= 0) return -ESRCH;
    if (!ns_priv()) return -EPERM;
    if (real == z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0)) return 0;  // 自分の名前空間 = 今のまま
    static const int order[5] = { NSK_IPC, NSK_UTS, NSK_NET, NSK_PID, NSK_MNT };  // mount は最後 (作業フォルダが変わる)
    for (int i = 0; i < 5; i++) {
        int k = order[i];
        if (!(flags & g_nsk_bit[k])) continue;
        char path[64];
        long e;
        if (ns_other_path(real, k, path)) {
            long nf = z2_raw_svc(SYS_openat, AT_FDCWD, (long)path, O_RDWR | O_CLOEXEC, 0, 0, 0);
            if (nf < 0) return nf;
            e = ns_join(k, nf, 0);
            if (nf != NS_UTS_FD && nf != NS_IPC_FD && nf != NS_MNT_FD && nf != NS_PIDC_FD && nf != NS_NET_FD) z2_raw_svc(SYS_close, nf, 0, 0, 0, 0, 0);
        } else e = ns_join(k, -1, 1);
        if (e < 0) return e;
    }
    return 0;
}
// setns(fd, nstype)。z2k の名前空間の fd か pidfd なら受け持って 1
static int ns_setns(unsigned long long *r) {
    long fd = (long)(int)r[0];
    unsigned long nstype = r[1];
    char lnk[40], l[Z2P_MAX];
    memcpy(lnk, "/proc/self/fd/", 14);
    size_t lo = 14 + put_dec(lnk + 14, (unsigned long)fd);
    lnk[lo] = 0;
    if (ns_link_of(lnk, l, sizeof(l)) < 0) return 0;
    if (streq(l, "anon_inode:[pidfd]")) { r[0] = (unsigned long long)ns_setns_pidfd(fd, nstype); return 1; }
    int kind = ns_kind_of_link(l);
    if (kind < 0) return 0;  // 本物の名前空間の fd などはカーネルに
    int k = kind & 0xf, init = (kind & 0x10) != 0;
    if (nstype && nstype != g_nsk_bit[k]) { r[0] = (unsigned long long)-EINVAL; return 1; }
    if (!ns_priv()) { r[0] = (unsigned long long)-EPERM; return 1; }
    r[0] = (unsigned long long)ns_join(k, fd, init);
    return 1;
}
