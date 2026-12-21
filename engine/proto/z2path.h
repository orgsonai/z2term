// z2path.h — 新エンジンの試作: rootfs の中のパス (ゲスト) と本物のパス (ホスト) の読み替え
//
// ゲストの絶対パスを 1 段ずつたどり、ホストのパスにする。
//   - ".." は rootfs の外へ出さない
//   - rootfs の中のシンボリックリンクは、rootfs の中で解決する (絶対パスのリンクも rootfs 基準)
//   - 最後の部分をたどるかは呼ぶ側が決める (stat はたどる、lstat・unlink・rename・readlink はたどらない)
//   - /proc・/dev・/sys は素通し (ホストのものをそのまま見せる)。その中ではカーネルに任せる
//
// z2k.c から include する (C ライブラリなし。sc / memcpy / strlen / startswith は z2k.c のもの)。
// 処理役の中から呼ぶので、作業用の領域は呼ぶ側のスタックに置く (スレッドごとに別になる)。

#ifndef Z2PATH_H
#define Z2PATH_H

#define Z2P_MAX 4096

struct z2p_bind {
    char guest[512];      // ゲストの絶対パス (末尾の / なし)
    char host[1024];      // ホストの絶対パス (末尾の / なし)
    size_t glen, hlen;
    int raw;              // 1 = 中はカーネルに任せる (/proc など。中のリンクがホストのパスを指すため)
    int mnt;              // 1 = mount(2) で足したもの: そのパスの unlink・rmdir・rename は EBUSY (本物と同じ。起動時の -b は今までどおり)
    int ro;               // 1 = 読み専用 (mount の MS_REMOUNT|MS_RDONLY。中へ書く操作は EROFS。1.1.26)
};
#define Z2P_MAX_BINDS 128  // コンテナのランタイムは proc・dev・pts・shm・mqueue・sys・cgroup と装置・隠す /proc の場所をいくつも差し込む
                           // (⚠ 1.1.27 までは 64。podman build の多段の 7 段目で、親の podman が段ごとに持ち越す組と crun の 36 組で溢れ、
                           //   「mount `/proc/self/fd/11` to `proc/sysrq-trigger`: Cannot allocate memory」で止まった)
struct z2p_ctx {
    char root[Z2P_MAX];   // rootfs のホストのパス (末尾の / なし)。空なら読み替えない
    size_t root_len;
    struct z2p_bind binds[Z2P_MAX_BINDS];
    int nbinds;
};
// 読み替えの表 (rootfs・バインド)。本物の chroot は fs の情報 (CLONE_FS) を分けたスレッドだけに効くので、unshare(CLONE_FS) した
// 主スレッドでないスレッドが chroot したら、そのスレッドだけの写し (g_z2pov) を作って付け替える (1.0.314)。g_z2p はマクロで、
// そのスレッドの写しかプロセスの表を返す (写しがあるときだけ gettid で探す)。Docker の BuildKit は qemu の確かめで、
// スレッドで unshare(CLONE_FS)・chroot する (プロセスごと付け替わって /proc が見えなくなり dockerd が起動できなかった)
// プロセスの表は指し替え式 (1.0.324): 今の表は g_z2p_pub が指す。同じ mount の名前空間のほかのプロセスが書き換えた表を写し直す
// とき (mnt_pull) と、自分で mount するとき (mnt_begin〜mnt_end) は、使っていない置き場 (8 個の輪番) に作ってから指し替える。
// mount するスレッドは、その間だけ自分の置き場を見る (g_z2p_wtid)。1.0.323 までは今の表へそのまま memcpy・書き換えをしていて、
// 同じプロセスの別のスレッドが半端な表 (長さとパスの合わないバインド) を読んで落ちた (Docker の shim が SIGSEGV)
static struct z2p_ctx g_z2p_p;
#define Z2P_SNAP 8
static struct z2p_ctx *g_z2p_snap[Z2P_SNAP];  // [0] は g_z2p_p。ほかは要るときに mmap (返さない)
static struct z2p_ctx *g_z2p_pub = &g_z2p_p;
static unsigned g_z2p_snap_i;
static int g_z2p_wtid;                        // mount の途中のスレッド (0 = 無し)。mount の表のロックを持っている
static struct z2p_ctx *g_z2p_wbuf;
static struct z2p_ctx *z2p_pub(void) { return __atomic_load_n(&g_z2p_pub, __ATOMIC_ACQUIRE); }
// 今の表でない置き場を 1 つ (mount の表のロックを持って呼ぶ)。作れなければ 0
static struct z2p_ctx *z2p_spare(void) {
    if (!g_z2p_snap[0]) g_z2p_snap[0] = &g_z2p_p;
    struct z2p_ctx *cur = z2p_pub();
    for (int t = 0; t < Z2P_SNAP; t++) {
        unsigned k = (++g_z2p_snap_i) % Z2P_SNAP;
        if (!g_z2p_snap[k]) {
            long a = z2_raw_svc(SYS_mmap, 0, sizeof(struct z2p_ctx), PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
            if (a < 0 && a > -4096) continue;
            g_z2p_snap[k] = (struct z2p_ctx *)a;
        }
        if (g_z2p_snap[k] != cur) return g_z2p_snap[k];
    }
    return 0;
}
#define Z2P_OV_MAX 8
// tp: 組を作ったスレッドの TLS の番地 (tpidr_el0)。スレッドの終わり (exit) は捕まえない (1.1.15。musl はスタックを munmap してから
// スタック無しで exit を呼ぶので、捕まえると SIGSYS の記録を積めずにプロセスごと SIGSEGV で落ちた: Alpine の Podman)。
// 終わったスレッドの組は残るので、同じ番号の別のスレッドとは tp で見分け、居なくなった番号は組を作るときに片付ける
static struct { int tid, pid, fsp; struct z2p_ctx *c; unsigned long tp; } g_z2pov[Z2P_OV_MAX];  // fsp: unshare(CLONE_FS) した・c: chroot した写し
static inline unsigned long z2p_tp(void) { return z2arch_tp(); }  // aarch64: tpidr_el0・x86_64: fs のベース (z2arch.h)
static int g_z2pov_n;  // c を持つ組の数
// fork/vfork の子の主スレッドは、作成元のスレッドと同じ TLS を持つ。
// ⚠ 終わったスレッドの組は残る (上) ので、TLS の番地を使い回した別のスレッド (Go は終わった M の領域を再利用する) から起動した
// 子が、古い組 (docker cp が chroot した写し) を引き継いで「/usr/sbin/iptables が無い」になった (1.1.53・たまに)。
// 子を起動したスレッドは子が exec するまで生きているので、持ち主が親の中でまだ生きているときだけ引き継ぐ (1.1.54)。
// 組は書き換えない (vfork の子は親とメモリを共有する)
static int z2p_view_slot(int tid) {
    if (!__atomic_load_n(&g_z2pov_n, __ATOMIC_ACQUIRE)) return -1;
    unsigned long tp = z2p_tp();
    int inherited = -1, inh_owner = 0;
    for (int i = 0; i < Z2P_OV_MAX; i++) {
        int owner = __atomic_load_n(&g_z2pov[i].tid, __ATOMIC_ACQUIRE);
        if (!owner || !g_z2pov[i].c || g_z2pov[i].tp != tp) continue;
        if (owner == tid) return i;
        if (tp) { inherited = inherited == -1 ? i : -2; inh_owner = owner; }
    }
    if (inherited >= 0 && g_z2pov[inherited].pid != tid &&
        (int)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0) == tid &&
        z2_raw_svc(SYS_tgkill, g_z2pov[inherited].pid, inh_owner, 0, 0, 0, 0) == 0) return inherited;
    return -1;
}
// このスレッドのものかもしれない写しがあるか。TLS の番地だけで見る (syscall を呼ばない。z2p_view_slot と同じ条件なので、
// ここで 0 なら z2p_view_slot も必ず -1)
static int z2p_view_maybe(void) {
    unsigned long tp = z2p_tp();
    for (int i = 0; i < Z2P_OV_MAX; i++)
        if (__atomic_load_n(&g_z2pov[i].tid, __ATOMIC_ACQUIRE) && g_z2pov[i].c && g_z2pov[i].tp == tp) return 1;
    return 0;
}
// ⚠ g_z2p と書くたびに呼ばれる。1.2.126 までは、スレッドの 1 本でも chroot した写しを持つと (そのスレッドが終わった後も)、
//   関係の無いスレッドまで参照のたびに gettid を呼んだ。表を順に見る処理は 1 件に 2 回参照するので、openat 1 回で数百回以上になり、
//   スレッドだけ chroot する runc 1.6.1 の init が約 8 秒 (ほぼ全部 sys) かかっていた (1.2.127)。
//   表を何度も見る処理は、最初に 1 回だけ呼んで使い回す
static struct z2p_ctx *z2p_cur(void) {
    int w = __atomic_load_n(&g_z2p_wtid, __ATOMIC_ACQUIRE);
    if (!w && (!__atomic_load_n(&g_z2pov_n, __ATOMIC_ACQUIRE) || !z2p_view_maybe())) return z2p_pub();
    int tid = (int)z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0);
    if (w == tid) return g_z2p_wbuf;
    int i = z2p_view_slot(tid);
    return i >= 0 ? g_z2pov[i].c : z2p_pub();
}
#define g_z2p (*z2p_cur())

// バインドを足す (同じゲストのパスがあれば置き換える。stack なら上に積む = 本物の mount と同じく後のものが見える)。成功 0
static int z2p_add_bind_m(const char *host, const char *guest, int raw, int stack, int mnt) {
    size_t hl = strlen(host), gl = strlen(guest);
    while (hl > 1 && host[hl - 1] == '/') hl--;
    while (gl > 1 && guest[gl - 1] == '/') gl--;
    if (host[0] != '/' || guest[0] != '/' || hl >= sizeof(g_z2p.binds[0].host) || gl >= sizeof(g_z2p.binds[0].guest)) return -1;
    int i;
    for (i = 0; i < g_z2p.nbinds && !stack; i++)
        if (g_z2p.binds[i].glen == gl && !memcmp(g_z2p.binds[i].guest, guest, gl)) break;
    if (stack) i = g_z2p.nbinds;
    if (i == g_z2p.nbinds) { if (g_z2p.nbinds >= Z2P_MAX_BINDS) return -1; g_z2p.nbinds++; }
    struct z2p_bind *b = &g_z2p.binds[i];
    memcpy(b->host, host, hl); b->host[hl] = 0; b->hlen = hl;
    memcpy(b->guest, guest, gl); b->guest[gl] = 0; b->glen = gl;
    // /proc・/dev・/sys をそのまま差し込むときは、指定のされ方によらず中をカーネルに任せる
    // (中のリンクがホストのパスを指すため。z2root の起動引数は -b /proc のように明示してくる)
    if (hl == gl && !memcmp(host, guest, gl) &&
        ((gl == 5 && !memcmp(guest, "/proc", 5)) || (gl == 4 && !memcmp(guest, "/dev", 4)) || (gl == 4 && !memcmp(guest, "/sys", 4))))
        raw = 1;
    b->raw = raw;
    b->mnt = mnt;
    b->ro = 0;
    return 0;
}
static int z2p_add_bind2(const char *host, const char *guest, int raw, int stack) { return z2p_add_bind_m(host, guest, raw, stack, 0); }
static int z2p_add_bind(const char *host, const char *guest, int raw) { return z2p_add_bind2(host, guest, raw, 0); }

// ホストのパスを、カーネルが getcwd や /proc/self/fd で返す形に直す (cap はバッファの大きさ)。
// Android の /data/user/0/<pkg> は /data/data/<pkg> と同じ場所だが、カーネルは後者で答える。
// 書き方が違うままだと、作業フォルダや fd のパスをゲストに戻すとき (z2p_unmap) にどれにも当たらず、
// 相対パスが rootfs の / 基準に読み替えられてしまう。開けない場所はそのまま残す。
static void z2p_canon(char *p, size_t cap) {
    long fd = sc(SYS_openat, AT_FDCWD, (long)p, 010000000 /* O_PATH */ | O_CLOEXEC, 0, 0, 0);
    if (fd < 0) return;
    char lnk[32], out[Z2P_MAX];
    memcpy(lnk, "/proc/self/fd/", 14);
    int i = 14; char d[20]; int k = 0; unsigned long v = (unsigned long)fd;
    do { d[k++] = (char)('0' + v % 10); v /= 10; } while (v);
    while (k) lnk[i++] = d[--k];
    lnk[i] = 0;
    long n = sc(SYS_readlinkat, AT_FDCWD, (long)lnk, (long)out, sizeof(out) - 1, 0, 0);
    sc(SYS_close, fd, 0, 0, 0, 0, 0);
    if (n <= 0 || out[0] != '/' || (size_t)n + 1 > cap) return;
    out[n] = 0;
    memcpy(p, out, (size_t)n + 1);
}

// 最初の起動で一度だけ: rootfs とバインドのホスト側を z2p_canon で直す
// (起動し直しには直した後のものを渡すので、exec のたびには呼ばない)
static void z2p_canon_all(void) {
    if (g_z2p.root_len) { z2p_canon(g_z2p.root, sizeof(g_z2p.root)); g_z2p.root_len = strlen(g_z2p.root); }
    for (int i = 0; i < g_z2p.nbinds; i++) {
        struct z2p_bind *b = &g_z2p.binds[i];
        if (b->raw) continue;  // /proc・/dev・/sys はホストと同じ場所
        z2p_canon(b->host, sizeof(b->host));
        b->hlen = strlen(b->host);
    }
}

static void z2p_default_binds(void) {
    z2p_add_bind("/proc", "/proc", 1);
    z2p_add_bind("/dev", "/dev", 1);
    z2p_add_bind("/sys", "/sys", 1);
}

static int prefix_of(const char *s, const char *pre, size_t n) {
    return !memcmp(s, pre, n) && (s[n] == 0 || s[n] == '/' || (n == 1 && pre[0] == '/'));
}
// OverlayFS (z2ovl.h): 名前が "/.z2k-ovl" で終わるバインドは overlay の印
#define OVL_TAG "/.z2k-ovl"
static int ovl_is_host(const char *h);
static long ovl_map(const struct z2p_bind *b, const char *tail, char *host);
static int ovl_unmap(const char *host, char *g, int layers);
static int ovl_any(void) {
    const struct z2p_ctx *z = z2p_cur();  // 1 回だけ調べる (z2p_cur の ⚠)
    for (int i = 0; i < z->nbinds; i++) if (!z->binds[i].raw && ovl_is_host(z->binds[i].host)) return 1;
    return 0;
}

// ゲストの絶対パス g に一番長く一致するバインド (無ければ NULL)
static const struct z2p_bind *z2p_find_bind(const char *g) {
    const struct z2p_ctx *z = z2p_cur();  // 1 回だけ調べる (z2p_cur の ⚠)
    const struct z2p_bind *best = 0;
    for (int i = 0; i < z->nbinds; i++) {
        const struct z2p_bind *b = &z->binds[i];
        if (prefix_of(g, b->guest, b->glen) && (!best || b->glen >= best->glen)) best = b;  // 同じ場所に積んだら後のもの
    }
    return best;
}

// ゲストの絶対パス g (正規化済み) が「中はカーネルに任せる」場所の中なら 1
static int z2p_in_bind(const char *g) {
    const struct z2p_bind *b = z2p_find_bind(g);
    return b && b->raw;
}

// ゲストの絶対パス (正規化済み) → ホストのパス。成功 0 / 長すぎる -ENAMETOOLONG
static long z2p_map(const char *g, char *host) {
    const struct z2p_ctx *z = z2p_cur();  // 1 回だけ調べる (z2p_cur の ⚠)
    size_t gl = strlen(g);
    const struct z2p_bind *b = z2p_find_bind(g);
    const char *pre = z->root;
    size_t pl = z->root_len, skip = 0;
    if (b) { pre = b->host; pl = b->hlen; skip = b->glen == 1 ? 0 : b->glen; }  // "/" に重ねたバインド (pivot_root . .) は区切りを残す
    if (b && !b->raw && ovl_is_host(b->host)) return ovl_map(b, gl == 1 ? "" : g + skip, host);  // overlay の層から探す
    const char *tail = g + skip;          // バインドの下の残り ("" か "/..." )
    size_t tl = gl - skip;
    if (gl == 1) tl = 0;                  // "/" は rootfs (か "/" に重ねたバインド) そのもの
    if (pl + tl + 1 > Z2P_MAX) return -ENAMETOOLONG;
    memcpy(host, pre, pl);
    memcpy(host + pl, tail, tl);
    host[pl + tl] = 0;
    if (pl + tl == 0) { host[0] = '/'; host[1] = 0; }
    return 0;
}

// ホストのパス → ゲストのパス。バインドと rootfs のうち、ホスト側が一番長く一致するもので戻す。
// どれにも当たらない場所は "/" とみなす。
static void z2p_unmap(const char *host, char *g) {
    const struct z2p_ctx *z = z2p_cur();  // 1 回だけ調べる (z2p_cur の ⚠)
    int ov = ovl_any();
    if (ov && ovl_unmap(host, g, 0)) return;  // overlay の見せ用フォルダの中 (z2ovl.h)
    size_t hl = strlen(host), best = 0;
    const char *gpre = 0;
    size_t gpl = 0;
    int found = 0;
    for (int i = 0; i < z->nbinds; i++) {
        const struct z2p_bind *b = &z->binds[i];
        if (hl >= b->hlen && prefix_of(host, b->host, b->hlen) && (!found || b->hlen > best)) {
            best = b->hlen; gpre = b->guest; gpl = b->glen; found = 1;
        }
    }
    size_t rl = z->root_len;
    if (rl && hl >= rl && prefix_of(host, z->root, rl) && (!found || rl > best)) {
        best = rl; gpre = ""; gpl = 0; found = 1;
    }
    // ほかに当たらない層のパス (pivot_root で / を overlay にした後の下の層) だけ overlay の中に戻す。
    // 当たる場所があればそちら (層のフォルダを直に開いた・cd した。overlay 越しのフォルダは見せ用になっている)
    if (!found && ov && ovl_unmap(host, g, 1)) return;
    if (!found) { g[0] = '/'; g[1] = 0; return; }
    if (gpl == 1) gpl = 0;  // ゲストの "/" に差し込んだバインド
    memcpy(g, gpre, gpl);
    memcpy(g + gpl, host + best, hl - best + 1);
    if (g[0] == 0) { g[0] = '/'; g[1] = 0; }
}

// 同じホストの場所を指すバインドが複数あるとき (コンテナの rootfs/proc に /proc を差し込んだときなど)、
// ホストのパスからはどちらのゲストのパスか決まらない。そのときだけ、開いた fd ごとにゲストのパスを覚えておき、
// /proc/self/fd/<fd> の答えと fd を基準にしたパスに使う (本物の fd は通ってきた mount を覚えている)
#define Z2P_FDG_N 64
static struct { int fd; char host[1024]; char guest[512]; } g_fdg[Z2P_FDG_N];
static int g_fdg_n;
static int z2p_host_ambiguous(const char *host) {  // host に一番長く一致するバインドが 2 つ以上 (ゲストが違う)
    const struct z2p_ctx *z = z2p_cur();  // 1 回だけ調べる (z2p_cur の ⚠)
    size_t hl = strlen(host), best = 0;
    int n = 0;
    const char *g0 = 0;
    for (int i = 0; i < z->nbinds; i++) {
        const struct z2p_bind *b = &z->binds[i];
        if (hl < b->hlen || !prefix_of(host, b->host, b->hlen)) continue;
        if (b->hlen > best) { best = b->hlen; n = 1; g0 = b->guest; }
        else if (b->hlen == best && g0 && !streq(g0, b->guest)) n++;
    }
    return n > 1;
}
static void z2p_fdg_forget(long fd) {
    for (int i = 0; i < g_fdg_n; i++) if (g_fdg[i].fd == fd) { g_fdg[i] = g_fdg[--g_fdg_n]; return; }
}
static void z2p_fdg_note(long fd, const char *host, const char *guest) {
    z2p_fdg_forget(fd);
    size_t hl = strlen(host), gl = strlen(guest);
    if (hl >= sizeof(g_fdg[0].host) || gl >= sizeof(g_fdg[0].guest)) return;
    int i = g_fdg_n < Z2P_FDG_N ? g_fdg_n++ : (int)(fd % Z2P_FDG_N);  // いっぱいなら上書き
    g_fdg[i].fd = (int)fd;
    memcpy(g_fdg[i].host, host, hl + 1);
    memcpy(g_fdg[i].guest, guest, gl + 1);
}
// fd の覚えたゲストのパス (ホストのパスが今も同じとき)。無ければ 0
static int z2p_fdg_find(long fd, const char *host, char *g) {
    for (int i = 0; i < g_fdg_n; i++)
        if (g_fdg[i].fd == fd && streq(g_fdg[i].host, host)) { memcpy(g, g_fdg[i].guest, strlen(g_fdg[i].guest) + 1); return 1; }
    return 0;
}
// dup・dup3・fcntl(F_DUPFD) の後: 新しい番号は古い番号と同じものを指すので、覚えたゲストのパスも写す (1.1.32)。
// 重ねられた番号 (dup3 の newfd) の前の記録は捨てる
static void z2p_fdg_dup(long oldfd, long newfd) {
    if (!g_fdg_n || oldfd == newfd) return;
    z2p_fdg_forget(newfd);
    for (int i = 0; i < g_fdg_n; i++)
        if (g_fdg[i].fd == oldfd) {
            char h[sizeof(g_fdg[0].host)], g[sizeof(g_fdg[0].guest)];
            memcpy(h, g_fdg[i].host, sizeof(h));
            memcpy(g, g_fdg[i].guest, sizeof(g));
            z2p_fdg_note(newfd, h, g);
            return;
        }
}

// FUSE のマウント先の中の作業フォルダ (z2fuse.h の fz_enter)。中のフォルダはホストに無いので、本物の作業フォルダは
// マウント先 (ホストの空のフォルダ z2p_vcwd_host) に置き、ゲストの作業フォルダ (正規化した絶対パス) をここに覚える。
// 本物の作業フォルダがそこから動いたら (捕まえない fchdir など) 捨てる。fork では写り、exec では FUSE の表と一緒に渡す
static char z2p_vcwd[Z2P_MAX], z2p_vcwd_host[Z2P_MAX];
// 同じホストを別々のゲストの名前から指せるとき (overlay を別の場所へ bind したもの。buildah の mnt/rootfs) の作業フォルダ。
// ホストのパスからは名前を 1 つに決められない (z2p_unmap は先に見つけた方に戻す) ので、chdir したゲストの名前を覚える。
// fchdir は捕まえないので、fd の覚えた名前 (g_fdg) で同じホストのものを探す (新しいものから)。
// ⚠ 1.1.24 までは無く、buildah の build で crun が mnt/rootfs を開いて fchdir → pivot_root(".", ".") すると、新しい / を
//   元の overlay の場所と取り違え、mnt/rootfs の下に差し込んだ /etc/resolv.conf・hosts を捨てた (build の中で名前が引けない)
static char z2p_cwdn[Z2P_MAX], z2p_cwdn_host[Z2P_MAX];

// いまのゲストの作業フォルダ
static long z2p_guest_cwd(char *g) {
    char host[Z2P_MAX];
    long r = sc(SYS_getcwd, (long)host, sizeof(host), 0, 0, 0, 0);
    if (r < 0) return r;
    if (z2p_vcwd[0]) {
        if (streq(host, z2p_vcwd_host)) { size_t l = strlen(z2p_vcwd); memcpy(g, z2p_vcwd, l + 1); return 0; }
        z2p_vcwd[0] = 0;
    }
    if (z2p_cwdn[0]) {
        if (streq(host, z2p_cwdn_host)) { size_t l = strlen(z2p_cwdn); memcpy(g, z2p_cwdn, l + 1); return 0; }
        z2p_cwdn[0] = 0;
    }
    if (g_fdg_n && z2p_host_ambiguous(host))
        for (int i = g_fdg_n - 1; i >= 0; i--)
            if (streq(g_fdg[i].host, host)) { memcpy(g, g_fdg[i].guest, strlen(g_fdg[i].guest) + 1); return 0; }
    z2p_unmap(host, g);
    return 0;
}

// fd が指すもののゲストのパス (/proc/self/fd/N を読んで逆向きに読み替える)。hostout (NULL 可) には fd のホストのパス、
// *fdg には覚えたゲストのパス (z2p_fdg_find) で答えたら 1
static long z2p_guest_fd_path2(long fd, char *g, char *hostout, int *fdg) {
    char lnk[32], hbuf[Z2P_MAX], *host = hostout ? hostout : hbuf;
    if (fdg) *fdg = 0;
    memcpy(lnk, "/proc/self/fd/", 14);
    int i = 14; char d[20]; int k = 0; unsigned long v = (unsigned long)fd;
    do { d[k++] = (char)('0' + v % 10); v /= 10; } while (v);
    while (k) lnk[i++] = d[--k];
    lnk[i] = 0;
    long n = sc(SYS_readlinkat, AT_FDCWD, (long)lnk, (long)host, Z2P_MAX - 1, 0, 0);
    if (n < 0) return n;
    host[n] = 0;
    if (host[0] != '/') return -ENOTDIR;  // パイプ・ソケットなど
    if (g_fdg_n && z2p_fdg_find(fd, host, g)) { if (fdg) *fdg = 1; return 0; }
    z2p_unmap(host, g);
    return 0;
}
static long z2p_guest_fd_path(long fd, char *g) { return z2p_guest_fd_path2(fd, g, 0, 0); }

// fd が、開いた後に重なったマウントに隠されているか。本物の fd は開いたときのもの (重なる前のフォルダ) を指し続けるが、
// ゲストのパスに戻して読み替え直すと、上に重なったマウントの中を探してしまう (crun は tmpfs を重ねる前に開いたフォルダの
// 中身を、重ねた tmpfs へ写す。podman の tmpcopyup。1.1.15 までは写す元を tmpfs の中に探して「stat `run/lock`: No such
// file or directory」で止まった)。host は fd のホストのパス、g はそれを戻したゲストのパス。
// *ub には fd の属するバインド (0 = rootfs)。overlay の見せ用フォルダ・層なら、g を含む一番長い overlay のバインド
static int z2p_fd_shadowed(const char *host, const char *g, const struct z2p_bind **ub) {
    const struct z2p_ctx *z = z2p_cur();  // 1 回だけ調べる (z2p_cur の ⚠)
    const struct z2p_bind *B = z2p_find_bind(g), *U = 0;
    if (!B) return 0;  // 今の読み替えも rootfs のまま
    size_t hl = strlen(host), best = 0;
    for (int i = 0; i < z->nbinds; i++) {
        const struct z2p_bind *b = &z->binds[i];
        if (hl >= b->hlen && prefix_of(host, b->host, b->hlen) && (!U || b->hlen > best)) { U = b; best = b->hlen; }
    }
    size_t rl = z->root_len;
    if (rl && hl >= rl && prefix_of(host, z->root, rl) && (!U || rl > best)) U = 0;  // rootfs の中 (z2p_unmap と同じ選び方)
    if (ovl_any()) {
        char t[Z2P_MAX];
        if (ovl_unmap(host, t, 0) || (!U && ovl_unmap(host, t, 1))) {  // overlay の中 (z2p_unmap と同じ順)
            const struct z2p_bind *o = 0;
            for (int i = 0; i < z->nbinds; i++) {
                const struct z2p_bind *b = &z->binds[i];
                if (!b->raw && ovl_is_host(b->host) && prefix_of(g, b->guest, b->glen) && (!o || b->glen >= o->glen)) o = b;
            }
            if (o) U = o;
        }
    }
    *ub = U;
    return B != U;
}
static int z2p_has_dotdot(const char *p) {  // ".." の段がある
    for (const char *q = p; *q;) {
        if (q[0] == '.' && q[1] == '.' && (q[2] == '/' || q[2] == 0)) return 1;
        while (*q && *q != '/') q++;
        while (*q == '/') q++;
    }
    return 0;
}

// FUSE のマウント先 (z2fuse.h)。z2p_fuse_stop の間だけ、たどり終えた部分がマウント先と同じなら止まって 1 を返す
static int z2p_fuse_stop;
static int z2p_mount_check(const char *g);
static void pidns_fix_host(char *host);  // pid の名前空間の /proc/<番号> (z2ns.h)

// ---- /proc の中身がカーネルで決まるリンクの先をゲストのパスに (1.1.5) ----
// /proc は素通し (バインドの raw) なので、/proc/self/fd/3/abs・/proc/self/root/etc/os-release・/proc/self/exe へのリンクの
// ような「リンクの先にさらに続く」パスは、カーネルがホストの側でたどる: fd のフォルダの中の絶対パスのリンクがホストの
// /tmp を指す・/proc/self/root がホストの / になる・exe が libz2k.so になる (z2root では通る。z2root-proc-links-test.py)。
// たどる途中でこれらに当たり、後ろに続きがある (か最後でたどる) ときだけ、readlink の答えと同じ規則でゲストのパスに
// 直してたどり直す。パイプ・ソケット・削除済みなどゲストのパスに直せない先は 0 を返し、今までどおりカーネルに任せる
static int z2k_proc_exe(const char *host, char *out);  // /proc/<pid>/exe の本当のプログラム (z2k.c)
// p が /proc/<X>/(fd/N|cwd|root|exe)・/proc/<X>/task/<T>/(…)・/dev/fd/N で始まるなら、その部分の長さ (後ろは '/' か終わり)
static size_t z2p_magic_len(const char *p) {
    const char *q;
    if (startswith(p, "/dev/fd/")) { q = p + 8; if (*q < '0' || *q > '9') return 0; while (*q >= '0' && *q <= '9') q++; return (*q == '/' || !*q) ? (size_t)(q - p) : 0; }
    if (!startswith(p, "/proc/")) return 0;
    q = p + 6;
    if (startswith(q, "self/")) q += 5;
    else if (startswith(q, "thread-self/")) q += 12;
    else { if (*q < '1' || *q > '9') return 0; while (*q >= '0' && *q <= '9') q++; if (*q != '/') return 0; q++; }
    if (startswith(q, "task/")) { q += 5; if (*q < '1' || *q > '9') return 0; while (*q >= '0' && *q <= '9') q++; if (*q != '/') return 0; q++; }
    if (startswith(q, "fd/")) { q += 3; if (*q < '0' || *q > '9') return 0; while (*q >= '0' && *q <= '9') q++; }
    else if (startswith(q, "cwd")) q += 3;
    else if (startswith(q, "root")) q += 4;
    else if (startswith(q, "exe")) q += 3;
    else return 0;
    return (*q == '/' || !*q) ? (size_t)(q - p) : 0;
}
static void pidns_fix_host(char *host);
// ゲストのリンク g (z2p_magic_len の部分だけ) の先のゲストのパス。直せなければ 0
static int z2p_magic_target(const char *g, char *out) {
    char hp[Z2P_MAX], hb[Z2P_MAX];
    if (startswith(g, "/dev/fd/")) { memcpy(hp, "/proc/self/fd/", 14); size_t l = strlen(g + 8); if (14 + l + 1 > sizeof(hp)) return 0; memcpy(hp + 14, g + 8, l + 1); }
    else { size_t l = strlen(g); if (l + 1 > sizeof(hp)) return 0; memcpy(hp, g, l + 1); pidns_fix_host(hp); }
    size_t hl = strlen(hp);
    if (hl >= 4 && streq(hp + hl - 4, "/exe")) return z2k_proc_exe(g, out);  // ゲストのパスで (pid の名前空間の番号)
    if (hl >= 5 && streq(hp + hl - 5, "/root")) { out[0] = '/'; out[1] = 0; return 1; }  // ゲストの / (readlink の答えと同じ)
    long n = sc(SYS_readlinkat, AT_FDCWD, (long)hp, (long)hb, sizeof(hb) - 1, 0, 0);
    if (n <= 0 || hb[0] != '/') return 0;  // パイプ・ソケット・anon_inode など
    hb[n] = 0;
    if (n > 10 && streq(hb + n - 10, " (deleted)")) return 0;  // 消されたもの: カーネルの方が正しく開ける
    if (hl >= 4 && streq(hp + hl - 4, "/cwd") && z2p_vcwd[0] && streq(hb, z2p_vcwd_host)) { size_t l = strlen(z2p_vcwd); memcpy(out, z2p_vcwd, l + 1); return 1; }
    long ffd = -1;
    if (g_fdg_n && startswith(hp, "/proc/self/fd/")) { ffd = 0; for (const char *q = hp + 14; *q >= '0' && *q <= '9'; q++) ffd = ffd * 10 + (*q - '0'); }
    if (ffd >= 0 && z2p_fdg_find(ffd, hb, out)) return 1;
    z2p_unmap(hb, out);
    // ⚠ ゲストから見えない場所 (z2k 自身の fd・アプリの中など) は z2p_unmap が "/" にする。写し直して同じ場所のときだけ使う
    char back[Z2P_MAX];
    if (out[0] != '/' || z2p_map(out, back) < 0 || !streq(back, hb)) return 0;
    return 1;
}

// ゲストのパス (絶対、または base からの相対) を正規化してホストのパスにする。
//   base: 相対パスの基準のゲストのパス (絶対)。follow_last: 最後の部分がリンクならたどる
//   guest_out: 正規化したゲストのパス (NULL 可)
// 成功 0 / 失敗は負の errno
static long z2p_resolve(const char *base, const char *path, int follow_last, char *host, char *guest_out) {
    char work[Z2P_MAX];   // まだたどっていない残り (先頭から読む)
    char g[Z2P_MAX];      // たどり終えたゲストのパス (絶対・正規化済み)
    char tmp[Z2P_MAX];
    size_t pl = strlen(path);
    if (path[0] == '/') {
        if (pl + 1 > Z2P_MAX) return -ENAMETOOLONG;
        memcpy(work, path, pl + 1);
    } else {
        size_t bl = strlen(base);
        if (bl + 1 + pl + 1 > Z2P_MAX) return -ENAMETOOLONG;
        memcpy(work, base, bl); work[bl] = '/'; memcpy(work + bl + 1, path, pl + 1);
    }
    int trailing_slash = pl > 0 && path[pl - 1] == '/';
    g[0] = '/'; g[1] = 0;
    size_t gl = 1;
    int links = 0;
    const char *p = work;
    for (;;) {
        while (*p == '/') p++;
        if (!*p) break;
        const char *c = p;
        while (*p && *p != '/') p++;
        size_t cl = (size_t)(p - c);
        const char *rest = p;
        while (*rest == '/') rest++;
        int last = (*rest == 0);
        if (cl == 1 && c[0] == '.') continue;
        if (cl == 2 && c[0] == '.' && c[1] == '.') {
            if (gl > 1) { while (gl > 1 && g[gl - 1] != '/') gl--; if (gl > 1) gl--; g[gl] = 0; }
            continue;
        }
        // g に c を足す
        if (gl + (gl > 1) + cl + 1 > Z2P_MAX) return -ENAMETOOLONG;
        size_t prev = gl;
        if (gl > 1) g[gl++] = '/';
        memcpy(g + gl, c, cl); gl += cl; g[gl] = 0;
        if (z2p_fuse_stop && z2p_mount_check(g)) {  // FUSE のマウント先に入った: 残りを付けて返す (読み替えない)
            size_t rl = strlen(rest);
            if (gl + 1 + rl + 1 > Z2P_MAX) return -ENAMETOOLONG;
            if (rl) { g[gl++] = '/'; memcpy(g + gl, rest, rl + 1); gl += rl; }
            if (guest_out) memcpy(guest_out, g, gl + 1);
            return 1;
        }
        if (z2p_in_bind(g) && (startswith(g, "/proc") || startswith(g, "/dev"))) {
            // /proc の中身がカーネルで決まるリンクの先に続きがあれば (か最後でたどるなら)、ゲストのパスに直してたどり直す (1.1.5・上)
            size_t rl = strlen(rest);
            if (gl + 1 + rl + 1 <= Z2P_MAX) {
                memcpy(tmp, g, gl); tmp[gl] = rl ? '/' : 0; if (rl) memcpy(tmp + gl + 1, rest, rl + 1);
                size_t ml = z2p_magic_len(tmp);
                // ⚠ 置き換えるのは「リンクの後ろに続きがある」ときと、最後の exe をたどるときだけ (1.1.6)。
                //   リンクで終わる fd・cwd・root (crun の mount("/proc/self/fd/N", MS_REMOUNT) など) はカーネルに任せる:
                //   1.1.5 で置き換えたら z2k の mount の見せかけが対象を見失い、crun が「remount `sys`: ENOENT」で全部落ちた
                int ends_exe = ml >= 4 && !memcmp(tmp + ml - 4, "/exe", 4);
                if (ml && (tmp[ml] == '/' ? tmp[ml + 1] != 0 : (follow_last && ends_exe))) {
                    char tg[Z2P_MAX], mg[Z2P_MAX];
                    memcpy(mg, tmp, ml); mg[ml] = 0;
                    if (z2p_magic_target(mg, tg)) {
                        if (++links > 40) return -ELOOP;
                        size_t tl = strlen(tg), after = strlen(tmp + ml);
                        if (tl + after + 1 > Z2P_MAX) return -ENAMETOOLONG;
                        memcpy(work, tg, tl); memcpy(work + tl, tmp + ml, after + 1);
                        g[0] = '/'; g[1] = 0; gl = 1;
                        p = work;
                        continue;
                    }
                }
            }
        }
        if (z2p_in_bind(g)) {
            // 素通しの場所に入った: 残りはそのまま付けてカーネルに任せる。
            // ただし、その下にさらに別のバインドがあり (/dev の下の /dev/shm など)、
            // 残りまで含めたパスがそちらに当たるなら、任せずにそのままたどり続ける
            size_t rl = strlen(rest);
            if (rl && gl + 1 + rl + 1 <= Z2P_MAX) {
                memcpy(tmp, g, gl); tmp[gl] = '/'; memcpy(tmp + gl + 1, rest, rl + 1);
                const struct z2p_bind *deeper = z2p_find_bind(tmp);
                if (deeper && !deeper->raw) continue;
            }
            if (rl) {
                if (gl + 1 + rl + 1 > Z2P_MAX) return -ENAMETOOLONG;
                g[gl++] = '/'; memcpy(g + gl, rest, rl + 1); gl += rl;
            }
            break;
        }
        if (last && !follow_last && !trailing_slash) break;
        long e = z2p_map(g, tmp);
        if (e < 0) return e;
        char lk[Z2P_MAX];
        long n = sc(SYS_readlinkat, AT_FDCWD, (long)tmp, (long)lk, sizeof(lk) - 1, 0, 0);
        if (n < 0) continue;  // リンクではない (無い・普通のファイル・フォルダ)。そのまま進む
        if (++links > 40) return -ELOOP;
        lk[n] = 0;
        // 残り = リンク先 + "/" + rest。リンク先が相対なら、いまの g の 1 つ上が基準
        size_t restl = strlen(rest);
        if ((size_t)n + 1 + restl + 1 > Z2P_MAX) return -ENAMETOOLONG;
        memcpy(tmp, lk, (size_t)n);
        size_t tl = (size_t)n;
        if (restl) { tmp[tl++] = '/'; memcpy(tmp + tl, rest, restl); tl += restl; }
        tmp[tl] = 0;
        if (lk[0] == '/') { g[0] = '/'; g[1] = 0; gl = 1; }
        else { gl = prev; g[gl] = 0; if (gl == 0) { g[0] = '/'; g[1] = 0; gl = 1; } }
        memcpy(work, tmp, tl + 1);
        p = work;
    }
    if (guest_out) memcpy(guest_out, g, gl + 1);
    long e = z2p_map(g, host);
    if (e < 0) return e;
    pidns_fix_host(host);
    if (trailing_slash) { size_t hl = strlen(host); if (hl + 2 <= Z2P_MAX && host[hl - 1] != '/') { host[hl] = '/'; host[hl + 1] = 0; } }
    return 0;
}

// dirfd とパスからホストのパスを作る (相対パスは dirfd か作業フォルダを基準に)。
// path が空で AT_EMPTY_PATH のときなど、読み替えない場合は呼ばない。
// guest_out (NULL 可) には正規化したゲストのパスを返す。
// 基準のフォルダが消されている (rmdir された作業フォルダ・fd のフォルダ) とき (1.1.5): ゲストのパスが作れない
// (getcwd が ENOENT・/proc/self/fd/N が "… (deleted)")。本物と同じく消されたフォルダを基準に相対パスを開けるよう、
// ホストの /proc/self/cwd/<path> か /proc/self/fd/<N>/<path> をそのままカーネルに渡す (1.1.4 までは ENOENT。
// z2root-proc-links-test.py の deleted cwd)
static long z2p_deleted_base(long dirfd, const char *path, char *host, char *guest_out) {
    size_t o;
    if ((int)dirfd == AT_FDCWD) { memcpy(host, "/proc/self/cwd", 14); o = 14; }
    else {
        memcpy(host, "/proc/self/fd/", 14); o = 14;
        char d[20]; int k = 0; unsigned long v = (unsigned long)dirfd;
        do { d[k++] = (char)('0' + v % 10); v /= 10; } while (v);
        while (k) host[o++] = d[--k];
    }
    size_t pl = strlen(path);
    if (o + 1 + pl + 1 > Z2P_MAX) return -ENAMETOOLONG;
    if (pl) { host[o++] = '/'; memcpy(host + o, path, pl + 1); } else host[o] = 0;
    if (guest_out) { size_t l = pl < Z2P_MAX - 1 ? pl : Z2P_MAX - 1; memcpy(guest_out, path, l); guest_out[l] = 0; }
    return 0;
}
static long z2p_resolve_at2(long dirfd, const char *path, int follow_last, char *host, char *guest_out) {
    char base[Z2P_MAX];
    if (path[0] == '/') { base[0] = '/'; base[1] = 0; }
    else if ((int)dirfd == AT_FDCWD) {
        long e = z2p_guest_cwd(base);
        if (e == -ENOENT) return z2p_deleted_base(dirfd, path, host, guest_out);
        if (e < 0) return e;
    }
    else {
        char fh[Z2P_MAX];
        int fdg;
        long e = z2p_guest_fd_path2(dirfd, base, fh, &fdg); if (e < 0) return e;
        size_t bl = strlen(base);  // 消されたフォルダ: 戻したパスの末尾に " (deleted)" が残る (readlink を増やさずに見分ける)
        if (bl > 10 && !memcmp(base + bl - 10, " (deleted)", 10)) return z2p_deleted_base(dirfd, path, host, guest_out);
        const struct z2p_bind *u;
        if (!fdg && !z2p_has_dotdot(path) && z2p_fd_shadowed(fh, base, &u)) {  // 重なる前に開いた fd: その fd の属する場所でたどる
            if (u && !u->raw && ovl_is_host(u->host)) {  // overlay の中: その overlay の層から探す (見せ用フォルダは中身を持たない)
                char tl[Z2P_MAX];
                size_t sk = u->glen == 1 ? 0 : u->glen, pl = strlen(path), t = bl - sk;
                if (t + 1 + pl + 1 > sizeof(tl)) return -ENAMETOOLONG;
                memcpy(tl, base + sk, t);
                if (pl) { tl[t++] = '/'; memcpy(tl + t, path, pl + 1); } else tl[t] = 0;
                if (guest_out) { size_t gl = bl + 1 + pl < Z2P_MAX ? bl : 0; memcpy(guest_out, base, gl); guest_out[gl] = 0; if (pl && gl) { guest_out[gl] = '/'; memcpy(guest_out + gl + 1, path, pl + 1); } }
                return ovl_map(u, tl, host);
            }
            // /proc の fd (1.1.32): どの mount から開いても中身は同じ procfs なので、fd のホストのパスからたどり、
            // pid の名前空間の番号を読み替える。/proc/self/fd/<N>/1 のままカーネルに渡すと、コンテナの init (pid 1) から見ても
            // Android の init (見えない) を指し、libpathrs が /proc を subset=pid と誤って開き直し続けた
            if (!z2p_has_dotdot(path) && startswith(fh, "/proc") && (fh[5] == '/' || !fh[5])) {
                size_t hl = strlen(fh), pl = strlen(path);
                if (hl + 1 + pl + 1 > Z2P_MAX) return -ENAMETOOLONG;
                memcpy(host, fh, hl);
                if (pl) { host[hl] = '/'; memcpy(host + hl + 1, path, pl + 1); } else host[hl] = 0;
                pidns_fix_host(host);
                if (guest_out) { size_t gl = bl + 1 + pl < Z2P_MAX ? bl : 0; memcpy(guest_out, base, gl); guest_out[gl] = 0; if (pl && gl) { guest_out[gl] = '/'; memcpy(guest_out + gl + 1, path, pl + 1); } }
                return 0;
            }
            return z2p_deleted_base(dirfd, path, host, guest_out);  // 本物の fd を基準にカーネルがたどる
        }
    }
    return z2p_resolve(base, path, follow_last, host, guest_out);
}
static long z2p_resolve_at(long dirfd, const char *path, int follow_last, char *host) {
    return z2p_resolve_at2(dirfd, path, follow_last, host, 0);
}

// chroot の代用: ゲストの g (正規化済み) を新しい / にする。host は g のホストのパス。
// 本物の chroot と同じく、バインドは新しい / の下にあるものだけ位置をずらして残し、外のものは外す
// (共有の HOME を差し込んだ /root などが、chroot の中から見えないように)。
// ただし /proc・/dev・/sys とその下 (/dev/shm) は残す (中で mount できないため)。
// keep_sys: /proc・/dev・/sys とその下を残す (pivot_root。コンテナが中で張ったものは同じ場所に後から積むので、そちらが見える)。
// chroot は本物と同じく残さない (1.0.279。podman・buildah は層を展開した先へ chroot して /dev/mqueue などを作り、時刻を付ける)
static void z2p_chroot2(const char *g, const char *host, int keep_sys) {
    size_t gl = strlen(g), hl = strlen(host);
    while (hl > 1 && host[hl - 1] == '/') hl--;
    int out = 0;
    for (int i = 0; i < g_z2p.nbinds; i++) {
        struct z2p_bind b = g_z2p.binds[i];
        int sys = keep_sys && (prefix_of(b.guest, "/proc", 5) || prefix_of(b.guest, "/dev", 4) || prefix_of(b.guest, "/sys", 4));
        if (!sys && !(gl == 1 || prefix_of(b.guest, g, gl))) continue;   // 新しい / の外
        if (!sys && gl > 1) {                                           // 新しい / の下: 先頭の g を外す
            size_t rest = b.glen - gl;
            if (rest == 0) { b.guest[0] = '/'; b.guest[1] = 0; b.glen = 1; }
            else { memmove(b.guest, b.guest + gl, rest + 1); b.glen = rest; }
        }
        g_z2p.binds[out++] = b;
    }
    g_z2p.nbinds = out;
    memcpy(g_z2p.root, host, hl); g_z2p.root[hl] = 0; g_z2p.root_len = hl;
}

// プロセスの chroot (1.2.124)。本物の chroot は mount の表を変えず、/ の外が見えなくなるだけなので、作業フォルダや fd を
// / の外に残しておけば chroot(".") で元の / へ戻れる。z2p_chroot2 は外のバインドを捨てるので戻れなかった。
// crun 1.32 は「上に重ねた mount を開き直す」のに、重ねた場所へ fchdir → chroot(".") → open("/..") → 元の / の fd へ
// fchdir → chroot(".") とする。戻す chroot の作業フォルダ (元の /) がゲストのパスに戻せず "/" 扱いになり、/ が
// proc を重ねた場所のまま残って、rootfs の /dev を作れずにどのコンテナも起きなかった (「mkdir `/dev`: No such file
// or directory」)。そこで、新しい / の外のバインドはここに隠して残し、/ の外への chroot で戻す。
// ゲストのパスは最初の chroot の前の / から見たもの。プロセスの表 (スレッド別の写しでないもの) にだけ使う。
// fork では写り、exec では渡さない (exec の後に / の外へ戻るものは無い)
static struct {
    char nsroot[Z2P_MAX];  // 最初の chroot の前の rootfs のホストのパス
    size_t nslen;
    char croot[512];       // 今の / のゲストのパス。crlen 0 = chroot していない
    size_t crlen;
    struct z2p_bind hid[Z2P_MAX_BINDS];  // 今の / の外のバインド
    int nhid;
} g_chr;
static struct z2p_bind g_chr_all[2 * Z2P_MAX_BINDS];

// 隠したものと今の表 (ゲストを最初の / から見たパスにする) を g_chr_all へ。数か -ENAMETOOLONG
static int z2p_chr_collect(void) {
    int n = 0;
    for (int i = 0; i < g_chr.nhid; i++) g_chr_all[n++] = g_chr.hid[i];
    for (int i = 0; i < g_z2p.nbinds; i++) {
        struct z2p_bind b = g_z2p.binds[i];
        size_t cl = g_chr.crlen;
        if (cl) {
            if (b.glen == 1) { memcpy(b.guest, g_chr.croot, cl + 1); b.glen = cl; }
            else {
                if (cl + b.glen >= sizeof(b.guest)) return -ENAMETOOLONG;
                memmove(b.guest + cl, b.guest, b.glen + 1);
                memcpy(b.guest, g_chr.croot, cl);
                b.glen += cl;
            }
        }
        g_chr_all[n++] = b;
    }
    return n;
}
// ホストのパス → 最初の / から見たゲストのパス (g_chr_all の n 個と nsroot のうち、ホスト側が一番長く一致するもの)。当たれば 1
static int z2p_chr_unmap(int n, const char *host, char *ag, size_t cap) {
    size_t hl = strlen(host), best = 0;
    const char *gp = 0;
    size_t gpl = 0;
    int found = 0;
    for (int i = 0; i < n; i++) {
        const struct z2p_bind *b = &g_chr_all[i];
        if (hl >= b->hlen && prefix_of(host, b->host, b->hlen) && (!found || b->hlen >= best)) {
            best = b->hlen; gp = b->guest; gpl = b->glen; found = 1;
        }
    }
    size_t rl = g_chr.nslen;
    if (rl && hl >= rl && prefix_of(host, g_chr.nsroot, rl) && (!found || rl > best)) { best = rl; gp = ""; gpl = 0; found = 1; }
    if (!found) return 0;
    if (gpl == 1) gpl = 0;
    if (gpl + (hl - best) + 2 > cap) return 0;
    memcpy(ag, gp, gpl);
    memcpy(ag + gpl, host + best, hl - best + 1);
    if (!ag[0]) { ag[0] = '/'; ag[1] = 0; }
    return 1;
}
// chroot。g・host は今の / から見た行き先とそのホストのパス。相対パスのときは、本物の作業フォルダ cwdh と、行き先を
// カーネルがそこからたどったホストのパス kh も (絶対パスなら 0)。作業フォルダが今の / の外にあれば、行き先は外
// (元の / へ戻る)。中にあれば ".." は / で止まるので、g のとおり。成功 0
static long z2p_chroot_proc(const char *g, const char *host, const char *cwdh, const char *kh) {
    if (!g_chr.crlen) { memcpy(g_chr.nsroot, g_z2p.root, g_z2p.root_len + 1); g_chr.nslen = g_z2p.root_len; g_chr.nhid = 0; }
    int n = z2p_chr_collect();
    if (n < 0) return n;
    char ag[512];
    const char *nh = host;
    if (cwdh && kh && g_chr.crlen && z2p_chr_unmap(n, cwdh, ag, sizeof(ag)) && !prefix_of(ag, g_chr.croot, g_chr.crlen) &&
        z2p_chr_unmap(n, kh, ag, sizeof(ag))) {
        nh = kh;  // 今の / の外
    } else {
        size_t cl = g_chr.crlen, gl = strlen(g);
        if (gl == 1) gl = 0;
        if (cl + gl + 1 > sizeof(ag)) return -ENAMETOOLONG;
        memcpy(ag, g_chr.croot, cl);
        memcpy(ag + cl, g, gl);
        ag[cl + gl] = 0;
        if (!ag[0]) { ag[0] = '/'; ag[1] = 0; }
    }
    size_t al = strlen(ag);
    if (al == 1) nh = g_chr.nsroot;  // 元の /
    int nb = 0, nd = 0;
    for (int i = 0; i < n; i++) {
        struct z2p_bind b = g_chr_all[i];
        if (al == 1 || prefix_of(b.guest, ag, al)) {  // 新しい / の下: 先頭を外して表へ
            if (al > 1) {
                size_t rest = b.glen - al;
                if (rest == 0) { b.guest[0] = '/'; b.guest[1] = 0; b.glen = 1; }
                else { memmove(b.guest, b.guest + al, rest + 1); b.glen = rest; }
            }
            if (nb < Z2P_MAX_BINDS) g_z2p.binds[nb++] = b;
        } else if (nd < Z2P_MAX_BINDS) g_chr.hid[nd++] = b;  // 外: 隠す
    }
    g_z2p.nbinds = nb;
    g_chr.nhid = nd;
    size_t hl = strlen(nh);
    while (hl > 1 && nh[hl - 1] == '/') hl--;
    if (nh != g_z2p.root) { memmove(g_z2p.root, nh, hl); g_z2p.root[hl] = 0; g_z2p.root_len = hl; }
    if (al == 1) { g_chr.crlen = 0; g_chr.croot[0] = 0; g_chr.nhid = 0; }
    else { memcpy(g_chr.croot, ag, al + 1); g_chr.crlen = al; }
    return 0;
}
// pivot_root: / の付け替え。隠したものは前の / のものなので捨てる
static void z2p_chroot(const char *g, const char *host) {
    z2p_chroot2(g, host, 1);
    g_chr.crlen = 0; g_chr.croot[0] = 0; g_chr.nhid = 0;
}

#endif
