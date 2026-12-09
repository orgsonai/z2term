// z2fuse.h — z2k が FUSE のカーネルの役をする (§fuse・段階 3・道 B・案 A)。z2k.c の中で z2ipc.h の後に 1 回だけ読む
//
// Android はアプリに /dev/fuse を開かせない (EACCES) ので、sshfs などはマウントできない。z2k が両側を受け持つ。
//
// デーモンの側 (sshfs が動くプロセス。libfuse は root なら /dev/fuse を開いて mount(2) を呼ぶ):
//   - openat("/dev/fuse") には、抽象名前空間に名前を付けた AF_UNIX の SOCK_DGRAM を FUSE_DEV_LO..HI の番号で渡す
//   - mount(src, 先, "fuse.*", flags, "fd=N,…") でマウント先を台帳 (/dev/shm/.z2k-fuse/registry) に書き、FUSE_INIT を送る
//   - デーモンの read (readv・splice) は recvfrom にして、要求の unique ごとに送り主を覚える。答えの write (writev) は
//     unique の送り主へ sendto。FUSE_INIT の答えは台帳に書く。umount2 で特別な datagram を送り、read を ENODEV にする
// 使う側 (全部の z2k のプロセス):
//   - パスを解決する途中でマウント先に入ったら (z2path.h の z2p_fuse_stop)、その syscall を FUSE の要求にして、
//     自分の dgram ソケットから送って答えを待つ (プロセスの中では 1 つずつ)
//   - 開いたファイルの fd は、ファイルごとの空の memfd を FUSE_FD_LO..HI に置いて見せかけにする。その番号の read・write・
//     lseek・fstat・getdents64・close・dup3 などは fd の範囲のフィルタで受ける。dup3 などで範囲の外 (1 番など) へ移されたら、
//     その番号だけを捕まえるフィルタをその場で足す (TSYNC で全スレッドへ)。毎回 fstat で見せかけの memfd かを確かめる
//     (番号が使い回されても取り違えない)。exec では、残る fd の表を memfd に書いて新しい z2k へ渡す (FUSE_CARRY_FD)
// 作業フォルダ: マウント先の中のフォルダへの chdir・fchdir は fz_enter (本物はマウント先に置き、ゲストのパスを z2p_vcwd に)
// mmap: fz_mmap (memfd に読み込んで本物を写す。書き込みのできる MAP_SHARED は ENODEV)
// 実行: fz_exec_file (中身を memfd に読み込み、/proc/self/fd/N を z2k が読み込む)
// 読み書きの位置: memfd 自身の位置 (fz_getoff・fz_setoff。fork・dup・exec で本物と同じく共有)
// RELEASE: fork・dup・exec で分けた全部の fd が閉じたときに 1 回 (証人のパイプ。fz_wit_last)
// inode 番号: nodeid そのもの・FUSE_UNKNOWN_INO はパスで決める (fz_pino)。外を指すリンク・上への .. は振り分け直す (fz_out・fz_path)
// xattr: FUSE_SETXATTR などへ (fz_xattr。1.0.259)
// ロック: この機械の中だけ (fz_lk_fd。デーモンには頼まない。1.0.260)

#define FUSE_DEV_LO 780
#define FUSE_DEV_HI 800
#define FUSE_FD_LO 800
#define FUSE_FD_HI 899
// FUSE_CARRY_FD (exec のときに表を渡す番号 899) は z2k.c の先頭で定義
#define FUSE_MAXMNT 16
#define FUSE_MAXOF 128
#define FUSE_REG_MAGIC 0x31455355u  // "USE1"
#define FUSE_BUF ((1u << 20) + 8192)
// 読み書き 1 回の上限 (1.1.91)。要求と答えは AF_UNIX の datagram 1 つで運ぶ。カーネル (unix_dgram_sendmsg) は
// 頁に分けて持てる 68KB を超えた分を頭として一続きに確保するので、128KB の datagram は頭が約 60KB (order 4) になり、
// メモリが細切れのとき (コンテナを動かしている間など) ENOBUFS (No buffer space available) で送れなかった。
// 64KB なら頭は 16KB 以下で、いつも確保できる
#define FZ_IO_MAX 65536u
#define FUSE_INIT_UNIQUE 1ull
#define FUSE_UMOUNT_MAGIC "Z2KUMNT"

struct fuse_mnt {
    int used, unmounted, init, daemon_pid;
    unsigned int minor, max_write, max_read, flags;
    int devlen, pad;
    char dev[48];         // 抽象名前空間の名前 (先頭は 0)
    char mnt[512];        // マウント先 (ゲストの正規化したパス)
    char fsname[128], fstype[64];
};
struct fuse_reg { unsigned int magic, gen, nmounts, pad; struct fuse_mnt m[FUSE_MAXMNT]; };

static struct fuse_reg *g_fuse_reg;
static long g_fuse_regfd = -1;
static int g_fuse_tried;
// g_fuse_on (fd の範囲のフィルタが入っている・起動し直しの設定の "F") は z2k.c の handle_path の前で宣言

// プロセスの中の鍵 (futex。待つ間は CPU を使わない)
static int g_fdev_mu;  // g_fuse_mu は z2k.c の handle_path の前で宣言
static void fz_lock(int *m) {
    int c = 0;
    if (__atomic_compare_exchange_n(m, &c, 1, 0, __ATOMIC_ACQUIRE, __ATOMIC_RELAXED)) return;
    if (c != 2) c = __atomic_exchange_n(m, 2, __ATOMIC_ACQUIRE);
    while (c != 0) {
        z2_raw_svc(SYS_futex, (long)m, 128 /* FUTEX_WAIT_PRIVATE */, 2, 0, 0, 0);
        c = __atomic_exchange_n(m, 2, __ATOMIC_ACQUIRE);
    }
}
static void fz_unlock(int *m) {
    if (__atomic_exchange_n(m, 0, __ATOMIC_RELEASE) == 2) z2_raw_svc(SYS_futex, (long)m, 129 /* FUTEX_WAKE_PRIVATE */, 1, 0, 0, 0);
}

// ---- 台帳 ----
static long fuse_open_reg(void) {
    if (g_fuse_reg) return 0;
    if (g_fuse_tried) return -ENOENT;
    g_fuse_tried = 1;
    char d[Z2P_MAX];
    long e = to_host("/dev/shm", 1, d);
    if (e < 0) return e;
    size_t dl = strlen(d);
    if (dl + 40 > Z2P_MAX) return -ENAMETOOLONG;
    memcpy(d + dl, "/.z2k-fuse", 11);
    z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)d, 0700, 0, 0, 0);
    memcpy(d + dl + 10, "/registry", 10);
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)d, O_RDWR | O_CREAT | O_CLOEXEC, 0600, 0, 0);
    if (fd < 0) return fd;
    long m = z2_raw_svc(SYS_fcntl, fd, 1030 /* F_DUPFD_CLOEXEC */, 980, 0, 0, 0);
    if (m >= 0) { z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); fd = m; }
    unsigned long sz = (sizeof(struct fuse_reg) + 4095) & ~4095ul;
    unsigned long st[Z2ST_WORDS];
    if (z2_raw_svc(SYS_fstat, fd, (long)st, 0, 0, 0, 0) == 0 && (unsigned long)((long *)st)[6] < sz)
        z2_raw_svc(SYS_ftruncate, fd, (long)sz, 0, 0, 0, 0);
    long a = z2_raw_svc(SYS_mmap, 0, (long)sz, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (a < 0 && a > -4096) { z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); return a; }
    g_fuse_regfd = fd;
    g_fuse_reg = (struct fuse_reg *)a;
    return 0;
}
static void fuse_reg_lock(int type) {  // 1 = 書き込みのロック・2 = 外す (プロセスどうし)
    struct { short type, whence; int pad; long start, len; int pid, pad2; } fl = { (short)type, 0, 0, 0, 1, 0, 0 };
    while (z2_raw_svc(SYS_fcntl, g_fuse_regfd, 7 /* F_SETLKW */, (long)&fl, 0, 0, 0) == -EINTR) {}
    if (type == 1 && g_fuse_reg->magic != FUSE_REG_MAGIC) { memset(g_fuse_reg, 0, sizeof(*g_fuse_reg)); g_fuse_reg->magic = FUSE_REG_MAGIC; }
}
// マウントが 1 つでもあるか (パスの syscall のたびに呼ぶので軽く)
static int fuse_active(void) {
    if (!g_fuse_reg && fuse_open_reg() < 0) return 0;
    return g_fuse_reg->magic == FUSE_REG_MAGIC && __atomic_load_n(&g_fuse_reg->nmounts, __ATOMIC_ACQUIRE) != 0;
}
// z2path.h の z2p_resolve が、たどり終えたゲストのパス g ごとに聞く。マウント先と同じなら 1
static int z2p_mount_check(const char *g) {
    if (!g_fuse_reg) return 0;
    for (int i = 0; i < FUSE_MAXMNT; i++) {
        const struct fuse_mnt *m = &g_fuse_reg->m[i];
        if (m->used && !m->unmounted && streq(m->mnt, g)) return 1;
    }
    return 0;
}
// ゲストのパスが入っているマウントの番号 (無ければ -1)。rel にはマウント先からの残り ("" か "/…")
static int fuse_mount_of(const char *g, const char **rel) {
    int best = -1; size_t bl = 0;
    for (int i = 0; i < FUSE_MAXMNT; i++) {
        const struct fuse_mnt *m = &g_fuse_reg->m[i];
        if (!m->used || m->unmounted) continue;
        size_t l = strlen(m->mnt), gl = strlen(g);
        if (gl >= l && !memcmp(g, m->mnt, l) && (g[l] == 0 || g[l] == '/') && l >= bl) { best = i; bl = l; }
    }
    if (best >= 0 && rel) *rel = g + bl;
    return best;
}

// ---- FUSE の約束 (include/uapi/linux/fuse.h。7.31 の形) ----
enum {
    FUSE_LOOKUP = 1, FUSE_FORGET = 2, FUSE_GETATTR = 3, FUSE_SETATTR = 4, FUSE_READLINK = 5, FUSE_SYMLINK = 6,
    FUSE_MKNOD = 8, FUSE_MKDIR = 9, FUSE_UNLINK = 10, FUSE_RMDIR = 11, FUSE_RENAME = 12, FUSE_LINK = 13, FUSE_OPEN = 14,
    FUSE_READ = 15, FUSE_WRITE = 16, FUSE_STATFS = 17, FUSE_RELEASE = 18, FUSE_FSYNC = 20, FUSE_SETXATTR = 21,
    FUSE_GETXATTR = 22, FUSE_LISTXATTR = 23, FUSE_REMOVEXATTR = 24, FUSE_FLUSH = 25, FUSE_INIT = 26,
    FUSE_OPENDIR = 27, FUSE_READDIR = 28, FUSE_RELEASEDIR = 29, FUSE_FSYNCDIR = 30, FUSE_CREATE = 35, FUSE_DESTROY = 38,
    FUSE_RENAME2 = 45,
};
struct fz_in { uint32_t len, opcode; uint64_t unique, nodeid; uint32_t uid, gid, pid; uint16_t extlen, pad; };
struct fz_out { uint32_t len; int32_t error; uint64_t unique; };
// fuse_attr (88 バイト) の位置
#define FA_INO 0
#define FA_SIZE 8
#define FA_BLOCKS 16
#define FA_ATIME 24
#define FA_MTIME 32
#define FA_CTIME 40
#define FA_ATIMENS 48
#define FA_MTIMENS 52
#define FA_CTIMENS 56
#define FA_MODE 60
#define FA_NLINK 64
#define FA_UID 68
#define FA_GID 72
#define FA_RDEV 76
#define FA_BLKSIZE 80
#define FA_U64(a, o) (*(const uint64_t *)((const unsigned char *)(a) + (o)))
#define FA_U32(a, o) (*(const uint32_t *)((const unsigned char *)(a) + (o)))

// ---- デーモンの側: /dev/fuse の代わり ----
static struct { int fd, mid; int namelen; char name[48]; int dead; } g_fdev[8];  // dead = umount の印を受けた
#define FUSE_UQ 512
static struct { uint64_t unique; uint32_t alen; char addr[112]; } g_fuq[FUSE_UQ];
static int g_fuq_next;
static long g_fdev_pid;
static unsigned char g_fdbuf[FUSE_BUF];

static int fdev_find(long fd) {
    if (fd < FUSE_DEV_LO || fd >= FUSE_DEV_HI) return -1;
    for (int i = 0; i < 8; i++) if (g_fdev[i].namelen && g_fdev[i].fd == fd) return i;
    return -1;
}
// openat("/dev/fuse") の代わり
static long fdev_open(long flags) {
    int k = -1;
    for (int i = 0; i < 8; i++) if (!g_fdev[i].namelen) { k = i; break; }
    if (k < 0) return -EMFILE;
    long s = z2_raw_svc(SYS_socket, 1 /* AF_UNIX */, 2 /* SOCK_DGRAM */ | 02000000, 0, 0, 0, 0);
    if (s < 0) return s;
    unsigned char rnd[8] = { 0 };
    z2_raw_svc(SYS_getrandom, (long)rnd, 8, 1 /* GRND_NONBLOCK */, 0, 0, 0);
    struct { uint16_t fam; char path[108]; } sa;
    memset(&sa, 0, sizeof(sa));
    sa.fam = 1;
    char *p = sa.path + 1;  // 先頭の 0 = 抽象名前空間
    memcpy(p, "z2k-fuse-", 9); p += 9;
    p += put_dec(p, (unsigned long)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0));
    *p++ = '-';
    for (int i = 0; i < 8; i++) { *p++ = "0123456789abcdef"[rnd[i] >> 4]; *p++ = "0123456789abcdef"[rnd[i] & 15]; }
    int nl = (int)(p - sa.path);
    long e = z2_raw_svc(SYS_bind, s, (long)&sa, 2 + nl, 0, 0, 0);
    if (e < 0) { z2_raw_svc(SYS_close, s, 0, 0, 0, 0, 0); return e; }
    int big = 4 << 20;
    z2_raw_svc(SYS_setsockopt, s, 1, 8 /* SO_RCVBUF */, (long)&big, 4, 0);
    z2_raw_svc(SYS_setsockopt, s, 1, 7 /* SO_SNDBUF */, (long)&big, 4, 0);
    long fd = z2_raw_svc(SYS_fcntl, s, (flags & O_CLOEXEC) ? 1030 : 0, FUSE_DEV_LO, 0, 0, 0);
    z2_raw_svc(SYS_close, s, 0, 0, 0, 0, 0);
    if (fd < 0) return fd;
    if (fd >= FUSE_DEV_HI) { z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); return -EMFILE; }
    g_fdev[k].fd = (int)fd; g_fdev[k].mid = -1; g_fdev[k].namelen = nl; g_fdev[k].dead = 0;
    memcpy(g_fdev[k].name, sa.path, (size_t)nl);
    return fd;
}
// fuq_put・fuq_take は g_fdev_mu を持って呼ぶ
static void fuq_put(uint64_t unique, const char *addr, uint32_t alen) {
    int k = g_fuq_next; g_fuq_next = (g_fuq_next + 1) % FUSE_UQ;
    g_fuq[k].unique = unique; g_fuq[k].alen = alen > sizeof(g_fuq[k].addr) ? (uint32_t)sizeof(g_fuq[k].addr) : alen;
    memcpy(g_fuq[k].addr, addr, g_fuq[k].alen);
}
static int fuq_take(uint64_t unique, char *addr, uint32_t *alen) {
    int ok = 0;
    for (int i = 0; i < FUSE_UQ; i++)
        if (g_fuq[i].unique == unique && g_fuq[i].alen) {
            memcpy(addr, g_fuq[i].addr, g_fuq[i].alen); *alen = g_fuq[i].alen;
            g_fuq[i].alen = 0; g_fuq[i].unique = 0; ok = 1;
            break;
        }
    return ok;
}
// umount の印を受けた: 本物のカーネルと同じく、これより後の read は全部 ENODEV。libfuse の mt ループは
// 作業のスレッドが何本も read で待つので、印を自分の受け口へ送り直して次に待つスレッドも起こす
// (印 1 通では 1 本しか終わらず、デーモンが外した後も残っていた)。最後に 1 通残るのは捨てられる
static void fdev_dead(int k) {
    g_fdev[k].dead = 1;
    struct { uint16_t fam; char path[108]; } da;
    da.fam = 1; memcpy(da.path, g_fdev[k].name, (size_t)g_fdev[k].namelen);
    z2_raw_svc(SYS_sendto, g_fdev[k].fd, (long)FUSE_UMOUNT_MAGIC, 8, 0x40 /* MSG_DONTWAIT */, (long)&da, 2 + g_fdev[k].namelen);
}
// デーモンが要求を 1 つ受け取ったあと: 送り主を覚える。umount の印なら ENODEV
static long fdev_got(int k, const unsigned char *buf, long n, const char *addr, uint32_t alen) {
    if (n == 8 && !memcmp(buf, FUSE_UMOUNT_MAGIC, 8)) { fdev_dead(k); return -ENODEV; }
    long pid = z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
    if (pid != g_fdev_pid) {  // fork してデーモンになった (libfuse の fuse_daemonize): 台帳のデーモンの pid を直す
        g_fdev_pid = pid;
        int mid = g_fdev[k].mid;
        if (mid >= 0 && fuse_open_reg() == 0) g_fuse_reg->m[mid].daemon_pid = (int)pid;
    }
    // 答えの無い要求 (FORGET・BATCH_FORGET) の送り主は覚えない。覚えると取り出されずに残り、同じ unique の後の要求の答えが
    // そちらへ送られて失われる (exec で連番が戻ったプロセス: シェルの cd の後の ls・書いた後の実行が止まっていた)
    uint32_t op = n >= (long)sizeof(struct fz_in) ? ((const struct fz_in *)buf)->opcode : 0;
    if (n >= (long)sizeof(struct fz_in) && op != FUSE_FORGET && op != 42 /* FUSE_BATCH_FORGET */) {
        fz_lock(&g_fdev_mu); fuq_put(((const struct fz_in *)buf)->unique, addr, alen); fz_unlock(&g_fdev_mu);
    }
    return n;
}
// デーモンの側の fd への syscall。受け持ったら 1
static int fdev_handle(long nr, unsigned long long *r) {
    int k = fdev_find((long)r[0]);
    if (k < 0) return 0;
    long fd = (long)r[0], ret;
    char addr[112];
    uint32_t alen = sizeof(addr);
    if (g_fdev[k].dead && (nr == SYS_read || nr == SYS_readv || nr == SYS_splice)) { r[0] = (unsigned long long)-ENODEV; return 1; }
    switch (nr) {
    case SYS_read: {
        ret = z2_raw_svc(SYS_recvfrom, fd, (long)r[1], (long)r[2], 0, (long)addr, (long)&alen);
        if (ret >= 0) ret = fdev_got(k, (const unsigned char *)r[1], ret, addr, alen);
        break;
    }
    case SYS_readv: {
        struct z2_msghdr m;
        memset(&m, 0, sizeof(m));
        m.name = addr; m.namelen = alen; m.iov = (struct z2_iovec *)r[1]; m.iovlen = (unsigned long)r[2];
        ret = z2_raw_svc(SYS_recvmsg, fd, (long)&m, 0, 0, 0, 0);
        if (ret >= 0) {
            unsigned char hd[sizeof(struct fz_in)];
            unsigned long got = 0;
            for (unsigned long i = 0; i < m.iovlen && got < sizeof(hd); i++) {
                unsigned long l = m.iov[i].len; if (l > sizeof(hd) - got) l = sizeof(hd) - got;
                memcpy(hd + got, m.iov[i].base, l); got += l;
            }
            if (ret == 8 && got >= 8 && !memcmp(hd, FUSE_UMOUNT_MAGIC, 8)) { fdev_dead(k); ret = -ENODEV; }
            else if (got >= sizeof(hd)) ret = fdev_got(k, hd, ret < (long)got ? ret : (long)got, addr, m.namelen) < 0 ? -ENODEV : ret;
        }
        break;
    }
    case SYS_splice: {  // splice(fd_in = この fd, off_in, fd_out, off_out, len, flags): 受け取ってパイプへ書く
        // 待つ間は鍵を持たない (ほかのスレッドが答えを書けるように)。入れ物は呼ぶたびに確保する
        unsigned long len = (unsigned long)r[4] < FUSE_BUF ? (unsigned long)r[4] : FUSE_BUF;
        long mb = z2_raw_svc(SYS_mmap, 0, (long)len, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
        if (mb < 0 && mb > -4096) { ret = mb; break; }
        unsigned char *b = (unsigned char *)mb;
        ret = z2_raw_svc(SYS_recvfrom, fd, mb, (long)len, 0, (long)addr, (long)&alen);
        if (ret >= 0 && fdev_got(k, b, ret, addr, alen) < 0) ret = -ENODEV;
        for (long w = 0; ret > 0 && w < ret;) {
            long x = z2_raw_svc(SYS_write, (long)(int)r[2], (long)(b + w), ret - w, 0, 0, 0);
            if (x <= 0) { ret = x < 0 ? x : -EIO; break; }
            w += x;
        }
        z2_raw_svc(SYS_munmap, mb, (long)len, 0, 0, 0, 0);
        break;
    }
    case SYS_write: case SYS_writev: {  // 答え: unique の送り主へ
        fz_lock(&g_fdev_mu);
        unsigned long n = 0;
        if (nr == SYS_write) {
            n = (unsigned long)r[2] < FUSE_BUF ? (unsigned long)r[2] : FUSE_BUF;
            memcpy(g_fdbuf, (const void *)r[1], n);
        } else {
            const struct z2_iovec *iv = (const struct z2_iovec *)r[1];
            for (unsigned long i = 0; i < (unsigned long)r[2]; i++) {
                unsigned long l = iv[i].len; if (n + l > FUSE_BUF) l = FUSE_BUF - n;
                memcpy(g_fdbuf + n, iv[i].base, l); n += l;
            }
        }
        ret = (long)n;
        if (n >= sizeof(struct fz_out)) {
            const struct fz_out *o = (const struct fz_out *)g_fdbuf;
            if (o->unique == FUSE_INIT_UNIQUE) {  // FUSE_INIT の答え: 台帳へ
                int mid = g_fdev[k].mid;
                if (mid >= 0 && fuse_open_reg() == 0) {
                    struct fuse_mnt *m = &g_fuse_reg->m[mid];
                    const unsigned char *p = g_fdbuf + sizeof(struct fz_out);
                    if (o->error == 0 && n >= sizeof(struct fz_out) + 24) {
                        m->minor = *(const uint32_t *)(p + 4);
                        m->flags = *(const uint32_t *)(p + 12);
                        m->max_write = *(const uint32_t *)(p + 20);
                        if (m->max_write < 4096) m->max_write = 4096;
                        if (m->max_write > FZ_IO_MAX) m->max_write = FZ_IO_MAX;
                        __atomic_store_n(&m->init, 1, __ATOMIC_RELEASE);
                    } else {
                        __atomic_store_n(&m->init, o->error ? o->error : -EPROTO, __ATOMIC_RELEASE);
                    }
                    __atomic_add_fetch(&g_fuse_reg->gen, 1, __ATOMIC_SEQ_CST);
                    z2_raw_svc(SYS_futex, (long)&g_fuse_reg->gen, 1 /* FUTEX_WAKE (共有) */, 0x7fffffff, 0, 0, 0);
                }
            } else if (o->unique) {
                char to[112]; uint32_t tl = 0;
                if (fuq_take(o->unique, to, &tl)) z2_raw_svc(SYS_sendto, fd, (long)g_fdbuf, (long)n, 0, (long)to, tl);
            }  // unique 0 = 知らせ (NOTIFY_*): 受けたことにする
        }
        fz_unlock(&g_fdev_mu);
        break;
    }
    case SYS_ioctl: ret = -ENOTTY; break;  // FUSE_DEV_IOC_CLONE: 断ると libfuse は元の fd で続ける
    case SYS_close:
        g_fdev[k].namelen = 0; g_fdev[k].fd = -1;
        ret = z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
        break;
    default:
        return 0;
    }
    r[0] = (unsigned long long)ret;
    return 1;
}

// ---- 使う側: 要求を送って答えを待つ ----
static long g_fcl_fd = -1, g_fcl_pid;
static uint32_t g_fcl_ctr;
static unsigned char g_fq[FUSE_BUF], g_fa[FUSE_BUF];  // 要求・答え (g_fuse_mu の中で使う)

static long fcl_sock(void) {
    long pid = z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
    if (g_fcl_fd >= 0 && g_fcl_pid == pid) return g_fcl_fd;
    if (g_fcl_fd >= 0) z2_raw_svc(SYS_close, g_fcl_fd, 0, 0, 0, 0, 0);  // fork の前の親のもの (親は自分の分を持つ)
    g_fcl_fd = -1;
    long s = z2_raw_svc(SYS_socket, 1, 2 | 02000000, 0, 0, 0, 0);
    if (s < 0) return s;
    uint16_t fam = 1;
    long e = z2_raw_svc(SYS_bind, s, (long)&fam, 2, 0, 0, 0);  // 名前はカーネルに付けさせる (抽象名前空間)
    if (e < 0) { z2_raw_svc(SYS_close, s, 0, 0, 0, 0, 0); return e; }
    int big = 4 << 20;
    z2_raw_svc(SYS_setsockopt, s, 1, 8 /* SO_RCVBUF */, (long)&big, 4, 0);
    z2_raw_svc(SYS_setsockopt, s, 1, 7 /* SO_SNDBUF */, (long)&big, 4, 0);
    struct { long s, us; } tv = { 5, 0 };  // 5 秒ごとに起きて、デーモンが生きているか見る
    z2_raw_svc(SYS_setsockopt, s, 1, 20 /* SO_RCVTIMEO */, (long)&tv, sizeof(tv), 0);
    long m = z2_raw_svc(SYS_fcntl, s, 1030, 980, 0, 0, 0);
    if (m >= 0) { z2_raw_svc(SYS_close, s, 0, 0, 0, 0, 0); s = m; }
    g_fcl_fd = s; g_fcl_pid = pid;
    return s;
}
// 要求を 1 つ送り、答えの中身を out へ (cap まで)。答えが無いもの (FORGET) は送るだけ。戻り値は 0 か -errno
static long fz_call(int mi, uint32_t op, uint64_t node, const void *a1, size_t l1, const void *a2, size_t l2,
                    const void *a3, size_t l3, void *out, size_t cap, size_t *outlen) {
    struct fuse_mnt *m = &g_fuse_reg->m[mi];
    for (int t = 0; __atomic_load_n(&m->init, __ATOMIC_ACQUIRE) == 0; t++) {  // デーモンが FUSE_INIT に答えるまで
        if (!m->used || m->unmounted) return -ENOTCONN;
        if (t > 60) return -EIO;
        unsigned int g = __atomic_load_n(&g_fuse_reg->gen, __ATOMIC_ACQUIRE);
        if (__atomic_load_n(&m->init, __ATOMIC_ACQUIRE)) break;
        struct { long s, ns; } half = { 0, 500000000 };
        z2_raw_svc(SYS_futex, (long)&g_fuse_reg->gen, 0 /* FUTEX_WAIT (共有) */, (long)g, (long)&half, 0, 0);
    }
    if (m->init < 0) return m->init;
    long s = fcl_sock();
    if (s < 0) return s;
    size_t len = sizeof(struct fz_in) + l1 + l2 + l3;
    if (len > FUSE_BUF) return -E2BIG;
    struct fz_in *h = (struct fz_in *)g_fq;
    long pid = z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
    // unique = pid と連番。exec すると pid はそのままで連番 (静的な変数) が戻るので、起動ごとに始まりを時刻でずらす
    // (exec の前に送って答えを諦めた要求と取り違えない)
    if (!g_fcl_ctr) {
        struct { long s, ns; } ts = { 0, 0 };
        z2_raw_svc(SYS_clock_gettime, 1 /* CLOCK_MONOTONIC */, (long)&ts, 0, 0, 0, 0);
        g_fcl_ctr = (uint32_t)((uint64_t)ts.s * 1000003u + (uint64_t)ts.ns) & 0x7fffffffu;
    }
    uint64_t unique = ((uint64_t)(uint32_t)pid << 32) | (uint64_t)(++g_fcl_ctr ? g_fcl_ctr : ++g_fcl_ctr);
    h->len = (uint32_t)len; h->opcode = op; h->unique = unique; h->nodeid = node;
    h->uid = ipc_euid(); h->gid = ipc_egid(); h->pid = (uint32_t)pid; h->extlen = 0; h->pad = 0;
    unsigned char *p = g_fq + sizeof(*h);
    if (l1) { memcpy(p, a1, l1); p += l1; }
    if (l2) { memcpy(p, a2, l2); p += l2; }
    if (l3) { memcpy(p, a3, l3); p += l3; }
    struct { uint16_t fam; char path[108]; } da;
    da.fam = 1; memcpy(da.path, m->dev, (size_t)m->devlen);
    long e = z2_raw_svc(SYS_sendto, s, (long)g_fq, (long)len, 0, (long)&da, 2 + m->devlen);
    if (e < 0) return (e == -ECONNREFUSED || e == -ENOENT) ? -ENOTCONN : e;
    if (op == FUSE_FORGET) return 0;
    for (;;) {
        long n = z2_raw_svc(SYS_recvfrom, s, (long)g_fa, sizeof(g_fa), 0, 0, 0);
        if (n == -EAGAIN || n == -EWOULDBLOCK) {
            if (!m->used || m->unmounted) return -ENOTCONN;
            if (z2_raw_svc(SYS_kill, m->daemon_pid, 0, 0, 0, 0, 0) == -ESRCH) return -ENOTCONN;
            continue;
        }
        if (n == -EINTR) continue;  // ⚠ FUSE_INTERRUPT はまだ送らない (待ち続ける)
        if (n < 0) return n;
        if (n < (long)sizeof(struct fz_out)) continue;
        const struct fz_out *o = (const struct fz_out *)g_fa;
        if (o->unique != unique) continue;  // 前に諦めた要求の答え
        if (o->error) return o->error;
        size_t got = (size_t)n - sizeof(*o);
        if (out) memcpy(out, g_fa + sizeof(*o), got < cap ? got : cap);
        if (outlen) *outlen = got;
        return 0;
    }
}

// ---- 使う側: パスをたどる ----
#define FZ_FORGETS 64
struct fz_ctx { int mi, nf; uint64_t forget[FZ_FORGETS]; };
static void fz_forget(int mi, uint64_t node) {
    if (node <= 1) return;
    uint64_t n = 1;
    fz_call(mi, FUSE_FORGET, node, &n, 8, 0, 0, 0, 0, 0, 0, 0);
}
static void fz_done(struct fz_ctx *c) { for (int i = 0; i < c->nf; i++) fz_forget(c->mi, c->forget[i]); c->nf = 0; }
static void fz_keep(struct fz_ctx *c, uint64_t node) {  // 開いたファイルの分は閉じるまで FORGET しない
    for (int i = c->nf - 1; i >= 0; i--) if (c->forget[i] == node) { c->forget[i] = c->forget[--c->nf]; return; }
}
static long fz_lookup(struct fz_ctx *c, uint64_t dir, const char *name, size_t nl, uint64_t *node, unsigned char *attr) {
    char nm[256];
    if (nl > 255) return -ENAMETOOLONG;
    memcpy(nm, name, nl); nm[nl] = 0;
    unsigned char eo[128];
    size_t ol = 0;
    long e = fz_call(c->mi, FUSE_LOOKUP, dir, nm, nl + 1, 0, 0, 0, 0, eo, sizeof(eo), &ol);
    if (e) return e;
    if (ol < 40 + 88 || !*(uint64_t *)eo) return -ENOENT;
    *node = *(uint64_t *)eo;
    if (c->nf == FZ_FORGETS) { fz_forget(c->mi, c->forget[0]); c->forget[0] = c->forget[--c->nf]; }
    c->forget[c->nf++] = *node;
    memcpy(attr, eo + 40, 88);
    return 0;
}
static long fz_getattr(int mi, uint64_t node, uint64_t fh, int usefh, unsigned char *attr) {
    struct { uint32_t flags, dummy; uint64_t fh; } gi = { usefh ? 1u : 0u, 0, fh };
    unsigned char ao[104];
    size_t ol = 0;
    long e = fz_call(mi, FUSE_GETATTR, node, &gi, sizeof(gi), 0, 0, 0, 0, ao, sizeof(ao), &ol);
    if (e) return e;
    if (ol < 104) return -EIO;
    memcpy(attr, ao + 16, 88);
    return 0;
}
static long fz_readlink(int mi, uint64_t node, char *out, size_t cap) {
    size_t ol = 0;
    long e = fz_call(mi, FUSE_READLINK, node, 0, 0, 0, 0, 0, 0, out, cap - 1, &ol);
    if (e) return e;
    if (ol > cap - 1) ol = cap - 1;
    out[ol] = 0;
    return (long)ol;
}
// xattr: kind 0 = set・1 = get・2 = list・3 = remove。get・list は size 0 なら要る大きさを返す (カーネルと同じ)
// デーモンが持たない (ENOSYS) ときは EOPNOTSUPP
static long fz_xattr(int mi, uint64_t node, int kind, const char *name, void *val, size_t size, uint32_t flags) {
    size_t nl = 0;
    if (kind != 2) {
        nl = strlen(name);
        if (nl == 0 || nl > 255) return -ERANGE;
    }
    long e;
    if (kind == 0) {
        if (size > 65536) return -E2BIG;
        if (flags & ~3u) return -EINVAL;  // XATTR_CREATE・XATTR_REPLACE だけ
        uint32_t si[2] = { (uint32_t)size, flags };
        e = fz_call(mi, FUSE_SETXATTR, node, si, sizeof(si), name, nl + 1, val, size, 0, 0, 0);
    } else if (kind == 3) {
        e = fz_call(mi, FUSE_REMOVEXATTR, node, name, nl + 1, 0, 0, 0, 0, 0, 0, 0);
    } else {
        if (size > 65536) size = 65536;
        uint32_t gi[2] = { (uint32_t)size, 0 };
        uint32_t op = kind == 1 ? FUSE_GETXATTR : FUSE_LISTXATTR;
        size_t ol = 0;
        if (size == 0) {  // 大きさだけ: fuse_getxattr_out
            uint32_t go[2] = { 0, 0 };
            e = fz_call(mi, op, node, gi, sizeof(gi), name, kind == 1 ? nl + 1 : 0, 0, 0, go, sizeof(go), &ol);
            if (e == 0) e = ol >= 4 ? (long)go[0] : -EIO;
        } else {
            e = fz_call(mi, op, node, gi, sizeof(gi), name, kind == 1 ? nl + 1 : 0, 0, 0, val, size, &ol);
            if (e == 0) e = ol > size ? -ERANGE : (long)ol;
        }
    }
    return e == -ENOSYS ? -EOPNOTSUPP : e;
}
// マウント先からの残り rel をたどる。want_parent なら最後の部分の手前で止めて、親と最後の名前を返す
// たどる途中でマウント先の外へ出た (外を指す絶対パスのリンク・マウント先の上への ..): fz_walk は -EXDEV を返し、その先の
// ゲストのパスを g_fz_out に置く。fz_path はそれで syscall を振り分け直す (外なら普通の読み替え、別の FUSE ならそちら)
static char g_fz_out[Z2P_MAX];
static int g_fz_out_on;
static long fz_out(const char *a, size_t al, const char *rest) {
    size_t rl = strlen(rest);
    if (al + 1 + rl + 1 > sizeof(g_fz_out)) return -ENAMETOOLONG;
    memcpy(g_fz_out, a, al);
    size_t o = al;
    if (rl) { if (!o || g_fz_out[o - 1] != '/') g_fz_out[o++] = '/'; memcpy(g_fz_out + o, rest, rl); o += rl; }
    if (!o) g_fz_out[o++] = '/';
    g_fz_out[o] = 0;
    g_fz_out_on = 1;
    return -EXDEV;
}
static long fz_walk(struct fz_ctx *c, const char *rel, int follow, int want_parent, uint64_t *node, unsigned char *attr,
                    uint64_t *parent, char *last) {
    static char work[Z2P_MAX], tmp[Z2P_MAX], done[Z2P_MAX];
    size_t rl = strlen(rel);
    if (rl + 1 > sizeof(work)) return -ENAMETOOLONG;
    memcpy(work, rel, rl + 1);
    uint64_t stack[128];
    int depth = 0, links = 0, have = 0;
    stack[0] = 1;
    size_t dl = 0; done[0] = 0;
    const char *mnt = g_fuse_reg->m[c->mi].mnt;
    const char *p = work;
    for (;;) {
        while (*p == '/') p++;
        if (!*p) break;
        const char *cp = p;
        while (*p && *p != '/') p++;
        size_t cl = (size_t)(p - cp);
        const char *rest = p;
        while (*rest == '/') rest++;
        int lastc = (*rest == 0);
        if (cl == 1 && cp[0] == '.') { have = 0; continue; }
        if (cl == 2 && cp[0] == '.' && cp[1] == '.') {
            if (depth == 0) {  // マウント先の上へ: マウント先の親フォルダから続ける
                size_t ml = strlen(mnt);
                while (ml > 0 && mnt[ml - 1] != '/') ml--;
                if (ml > 1) ml--;
                return fz_out(mnt, ml, rest);
            }
            depth--; have = 0;
            while (dl > 0 && done[dl - 1] != '/') dl--;
            if (dl > 0) dl--;
            done[dl] = 0;
            continue;
        }
        if (lastc && want_parent) {
            if (cl > 255) return -ENAMETOOLONG;
            memcpy(last, cp, cl); last[cl] = 0;
            *parent = stack[depth];
            return 0;
        }
        uint64_t n;
        long e = fz_lookup(c, stack[depth], cp, cl, &n, attr);
        if (e) return e;
        if ((FA_U32(attr, FA_MODE) & 0170000) == 0120000 && (!lastc || follow)) {  // シンボリックリンクをたどる
            if (++links > 40) return -ELOOP;
            char tg[Z2P_MAX];
            long tl = fz_readlink(c->mi, n, tg, sizeof(tg));
            if (tl < 0) return tl;
            size_t restl = strlen(rest), ml = strlen(mnt);
            size_t o = 0;
            if (tg[0] == '/') {  // 絶対: 同じマウント先の中はここでたどり、外はそこから振り分け直す
                if ((size_t)tl < ml || memcmp(tg, mnt, ml) || (tg[ml] != 0 && tg[ml] != '/')) return fz_out(tg, (size_t)tl, rest);
                if ((size_t)tl - ml + 1 + restl + 1 > sizeof(tmp)) return -ENAMETOOLONG;
                memcpy(tmp, tg + ml, (size_t)tl - ml); o = (size_t)tl - ml;
            } else {             // 相対: いまのフォルダから
                if (dl + 1 + (size_t)tl + 1 + restl + 1 > sizeof(tmp)) return -ENAMETOOLONG;
                memcpy(tmp, done, dl); o = dl;
                tmp[o++] = '/'; memcpy(tmp + o, tg, (size_t)tl); o += (size_t)tl;
            }
            if (restl) { tmp[o++] = '/'; memcpy(tmp + o, rest, restl); o += restl; }
            tmp[o] = 0;
            memcpy(work, tmp, o + 1);
            p = work; depth = 0; dl = 0; done[0] = 0; have = 0;
            continue;
        }
        if (depth >= 127) return -ENAMETOOLONG;
        stack[++depth] = n;
        if (dl + 1 + cl + 1 > sizeof(done)) return -ENAMETOOLONG;
        done[dl++] = '/'; memcpy(done + dl, cp, cl); dl += cl; done[dl] = 0;
        have = 1;
    }
    if (want_parent) return -EEXIST;  // 名前の無いもの (マウント先そのもの・"." など)
    *node = stack[depth];
    if (!have) { long e = fz_getattr(c->mi, *node, 0, 0, attr); if (e) return e; }
    return 0;
}

static const char *fz_rel(int mi, const char *guest) { return guest + strlen(g_fuse_reg->m[mi].mnt); }
// ---- 使う側: 見かけの値 ----
// inode 番号: sshfs など libfuse の高水準の API は (use_ino が無いと) 内部の番号 (nodeid) を inode 番号として返し、readdir では
// FUSE_UNKNOWN_INO を返す。本物のカーネルは調べたものをキャッシュに持ち続けるので番号は変わらないが、z2k は使い終わると
// すぐ FORGET するので、次に調べると別の番号になる (tar が「Directory renamed before its status could be extracted」で止まる)。
// そのときは、マウント先からのパスで決まる番号にする (プロセスをまたいでも同じ。名前を変えると変わる)。rel はマウント先からの
// パス、name は readdir の名前 (無ければ 0)
static uint64_t fz_pino(const char *rel, const char *name, size_t nl) {
    static char b[Z2P_MAX + 256];
    size_t n = 0;
    for (const char *q = rel; *q;) {  // 字面で整える ("//"・"." を除く)
        while (*q == '/') q++;
        const char *c = q;
        while (*q && *q != '/') q++;
        size_t cl = (size_t)(q - c);
        if (!cl || (cl == 1 && c[0] == '.')) continue;
        if (n + cl + 1 >= Z2P_MAX) break;
        b[n++] = '/'; memcpy(b + n, c, cl); n += cl;
    }
    if (name && nl == 2 && name[0] == '.' && name[1] == '.') { while (n && b[n - 1] != '/') n--; if (n) n--; }
    else if (name && !(nl == 1 && name[0] == '.') && nl < 256) { b[n++] = '/'; memcpy(b + n, name, nl); n += nl; }
    if (!n) return 1;  // マウント先そのもの (nodeid 1)
    uint64_t h = 1469598103934665603ull;  // FNV-1a
    for (size_t i = 0; i < n; i++) h = (h ^ (unsigned char)b[i]) * 1099511628211ull;
    h &= 0x7fffffffffffffffull;
    return h < 2 ? h + 2 : h;
}
static uint64_t fz_ino(const unsigned char *a, uint64_t node, int mi, const char *guest) {
    uint64_t ino = FA_U64(a, FA_INO);
    return ino == node && guest ? fz_pino(fz_rel(mi, guest), 0, 0) : ino;
}
static void fz_fill_stat(unsigned char *st, const unsigned char *a, int mi, uint64_t node, const char *guest) {
    memset(st, 0, Z2ST_WORDS * 8);  // struct stat (z2arch.h。並びは CPU で違う)
    *(uint64_t *)(st + 0) = 0x2b00u + (unsigned int)mi;
    *(uint64_t *)(st + 8) = fz_ino(a, node, mi, guest);
    z2st_set_mode(st, FA_U32(a, FA_MODE));
    z2st_set_nlink(st, FA_U32(a, FA_NLINK));
    z2st_set_uid(st, FA_U32(a, FA_UID));
    z2st_set_gid(st, FA_U32(a, FA_GID));
    z2st_set_rdev(st, FA_U32(a, FA_RDEV));
    *(int64_t *)(st + 48) = (int64_t)FA_U64(a, FA_SIZE);
    z2st_set_blksize(st, FA_U32(a, FA_BLKSIZE) ? (int32_t)FA_U32(a, FA_BLKSIZE) : 4096);
    *(int64_t *)(st + 64) = (int64_t)FA_U64(a, FA_BLOCKS);
    *(int64_t *)(st + 72) = (int64_t)FA_U64(a, FA_ATIME); *(int64_t *)(st + 80) = FA_U32(a, FA_ATIMENS);
    *(int64_t *)(st + 88) = (int64_t)FA_U64(a, FA_MTIME); *(int64_t *)(st + 96) = FA_U32(a, FA_MTIMENS);
    *(int64_t *)(st + 104) = (int64_t)FA_U64(a, FA_CTIME); *(int64_t *)(st + 112) = FA_U32(a, FA_CTIMENS);
}
static void fz_fill_statx(unsigned char *sx, const unsigned char *a, int mi, uint64_t node, const char *guest) {
    memset(sx, 0, 256);
    *(uint32_t *)(sx + 0) = 0x7ff;  // STATX_BASIC_STATS
    *(uint32_t *)(sx + 4) = FA_U32(a, FA_BLKSIZE) ? FA_U32(a, FA_BLKSIZE) : 4096;
    *(uint32_t *)(sx + 16) = FA_U32(a, FA_NLINK);
    *(uint32_t *)(sx + 20) = FA_U32(a, FA_UID);
    *(uint32_t *)(sx + 24) = FA_U32(a, FA_GID);
    *(uint16_t *)(sx + 28) = (uint16_t)FA_U32(a, FA_MODE);
    *(uint64_t *)(sx + 32) = fz_ino(a, node, mi, guest);
    *(uint64_t *)(sx + 40) = FA_U64(a, FA_SIZE);
    *(uint64_t *)(sx + 48) = FA_U64(a, FA_BLOCKS);
    *(int64_t *)(sx + 64) = (int64_t)FA_U64(a, FA_ATIME); *(uint32_t *)(sx + 72) = FA_U32(a, FA_ATIMENS);
    *(int64_t *)(sx + 96) = (int64_t)FA_U64(a, FA_CTIME); *(uint32_t *)(sx + 104) = FA_U32(a, FA_CTIMENS);
    *(int64_t *)(sx + 112) = (int64_t)FA_U64(a, FA_MTIME); *(uint32_t *)(sx + 120) = FA_U32(a, FA_MTIMENS);
    *(uint32_t *)(sx + 128) = (FA_U32(a, FA_RDEV) >> 8) & 0xfff; *(uint32_t *)(sx + 132) = FA_U32(a, FA_RDEV) & 0xff;
    *(uint32_t *)(sx + 136) = 0x2b; *(uint32_t *)(sx + 140) = (uint32_t)mi;
}
static long fz_statfs(int mi, uint64_t node, unsigned char *buf) {
    unsigned char so[80];
    size_t ol = 0;
    long e = fz_call(mi, FUSE_STATFS, node, 0, 0, 0, 0, 0, 0, so, sizeof(so), &ol);
    if (e) return e;
    memset(buf, 0, 120);
    *(int64_t *)(buf + 0) = 0x65735546;  // FUSE_SUPER_MAGIC
    *(int64_t *)(buf + 8) = *(uint32_t *)(so + 40);
    memcpy(buf + 16, so, 40);             // blocks・bfree・bavail・files・ffree
    *(int64_t *)(buf + 64) = *(uint32_t *)(so + 44);
    *(int64_t *)(buf + 72) = *(uint32_t *)(so + 48) ? *(uint32_t *)(so + 48) : *(uint32_t *)(so + 40);
    return 0;
}
// SETATTR。valid は FATTR_* (MODE 1・UID 2・GID 4・SIZE 8・ATIME 16・MTIME 32・FH 64・ATIME_NOW 128・MTIME_NOW 256)
static long fz_setattr(int mi, uint64_t node, uint64_t fh, uint32_t valid, uint32_t mode, uint32_t uid, uint32_t gid,
                       uint64_t size, int64_t at, uint32_t atn, int64_t mt, uint32_t mtn) {
    unsigned char si[88];
    memset(si, 0, sizeof(si));
    *(uint32_t *)(si + 0) = valid; *(uint64_t *)(si + 8) = fh; *(uint64_t *)(si + 16) = size;
    *(int64_t *)(si + 32) = at; *(int64_t *)(si + 40) = mt; *(uint32_t *)(si + 56) = atn; *(uint32_t *)(si + 60) = mtn;
    *(uint32_t *)(si + 68) = mode; *(uint32_t *)(si + 76) = uid; *(uint32_t *)(si + 80) = gid;
    unsigned char ao[104];
    return fz_call(mi, FUSE_SETATTR, node, si, sizeof(si), 0, 0, 0, 0, ao, sizeof(ao), 0);
}
// utimensat の times (NULL = 今) を SETATTR の値に
static uint32_t fz_times(const long *ts, int64_t *at, uint32_t *atn, int64_t *mt, uint32_t *mtn) {
    if (!ts) return 128 | 256;
    uint32_t v = 0;
    if (ts[1] == 0x3fffffff) v |= 128; else if (ts[1] != 0x3ffffffe) { v |= 16; *at = ts[0]; *atn = (uint32_t)ts[1]; }
    if (ts[3] == 0x3fffffff) v |= 256; else if (ts[3] != 0x3ffffffe) { v |= 32; *mt = ts[2]; *mtn = (uint32_t)ts[3]; }
    return v;
}
static long fz_umask(void) {
    long u = z2_raw_svc(SYS_umask, 0, 0, 0, 0, 0, 0);
    z2_raw_svc(SYS_umask, u, 0, 0, 0, 0, 0);
    return u;
}

// ---- 使う側: 開いたファイル ----
struct fz_of { int used, refs, mi, isdir, owner, lkfd; long flags; uint64_t node, fh, off, ino, lkino; char path[512]; };  // lkfd はロック用ファイルの番号 +1 (fz_lk_fd)  // off は証人のパイプの番号 (fz_wit_new。1.0.253 までは位置。exec で渡す表の形を変えないため名前はそのまま)
static struct fz_of g_fof[FUSE_MAXOF];
static short g_fdmap[FUSE_FD_HI - FUSE_FD_LO];       // 範囲の中の fd → 開いたファイル +1 (0 = 無し)
static struct { int fd; short of; } g_fdyn[32];       // 範囲の外へ移された fd
static int g_fdynf[64], g_nfdynf;                     // フィルタを足した範囲の外の番号
static int g_fz_nfds;                                 // 見せかけの fd の数 (0 なら何もしない)
static int g_fuse_carry;                              // exec で表を受け取った ("u")

static const int g_fz_fdnrs[] = {
    SYS_read, SYS_write, SYS_readv, SYS_writev, SYS_pread64, SYS_pwrite64, SYS_preadv, SYS_pwritev, SYS_lseek, SYS_fstat,
    SYS_getdents64, SYS_close, SYS_fsync, SYS_fdatasync, SYS_ftruncate, SYS_fchmod, SYS_fchown, SYS_fchdir, SYS_fstatfs,
    SYS_fcntl, SYS_dup, SYS_dup3, SYS_ioctl, SYS_flock, SYS_fallocate, SYS_copy_file_range, SYS_splice,
    SYS_fsetxattr, SYS_fgetxattr, SYS_flistxattr, SYS_fremovexattr,
};
#define FZ_NFDNRS ((int)(sizeof(g_fz_fdnrs) / sizeof(g_fz_fdnrs[0])))

// fd が 1 番目でない syscall のフィルタ: dup3 の移す先 (args[1]) と mmap の fd (args[4]) が [lo, hi) のときだけ捕まえる
// (tsync なら全スレッドへ)。dup3 は見せかけの fd にほかの fd が重ねられた (シェルが 1 番を元へ戻すなど) ことに気付くため、
// mmap は見せかけの fd を写すため (fz_mmap)。フィルタは syscall のたびに全部通るので、1 つにまとめている
static long fz_add_argfd_filter(uint32_t lo, uint32_t hi, int tsync) {
    uintptr_t start = (uintptr_t)(void *)z2_raw_svc, end = (uintptr_t)(void *)z2_raw_svc_end + Z2_SVC_TAIL;
    const uint32_t ip_lo = offsetof(struct seccomp_data, instruction_pointer);
    const uint32_t a1_lo = offsetof(struct seccomp_data, args) + 8, a4_lo = offsetof(struct seccomp_data, args) + 32;
    struct sock_filter prog[24];  // 22 個。飛び先は [番号] で数える (jt・jf は次の命令からの数)
    int p = 0;
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, arch));   // [0]
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, Z2_AUDIT_ARCH, 0, 3);            // [1] 違えば [5]
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr));     // [2]
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)SYS_dup3, 2, 0);            // [3] dup3 → [6]
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)SYS_mmap, 5, 0);            // [4] mmap → [10]
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);                            // [5]
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, a1_lo + 4);                           // [6] dup3: args[1]
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 0, 0, 12);                           // [7] 上位が 0 でなければ [20]
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, a1_lo);                               // [8]
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JA, 3, 0, 0);                                     // [9] → [13]
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, a4_lo + 4);                           // [10] mmap: args[4]
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 0, 0, 8);                            // [11] 上位が 0 でなければ [20]
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, a4_lo);                               // [12]
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, lo, 0, 6);                           // [13] < lo → [20]
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, hi, 5, 0);                           // [14] >= hi → [20]
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, ip_lo + 4);                           // [15]
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)(start >> 32), 0, 4);       // [16] 違えば [21] TRAP
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, ip_lo);                               // [17]
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, (uint32_t)start, 0, 2);               // [18] < start → [21]
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, (uint32_t)end, 1, 0);                 // [19] >= end → [21]
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);                            // [20] z2k 自身の呼び出しなど
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_TRAP | (Z2K_TAG & SECCOMP_RET_DATA)); // [21]
    struct sock_fprog fprog = { .len = (unsigned short)p, .filter = prog };
    long r = tsync ? z2_raw_svc(SYS_seccomp, 1, 1 /* TSYNC */, (long)&fprog, 0, 0, 0)
                   : z2_raw_svc(SYS_seccomp, 1, 0, (long)&fprog, 0, 0, 0);
    return r != 0 ? (r < 0 ? r : -EAGAIN) : 0;
}

// 範囲の外の 1 つの fd 番号だけを捕まえるフィルタを、全スレッドへ足す (seccomp の TSYNC)
static long fz_add_fd_filter(int fd) {
    for (int i = 0; i < g_nfdynf; i++) if (g_fdynf[i] == fd) return 0;
    if (g_nfdynf >= 64) return -EMFILE;
    uintptr_t start = (uintptr_t)(void *)z2_raw_svc, end = (uintptr_t)(void *)z2_raw_svc_end + Z2_SVC_TAIL;
    const uint32_t ip_lo = offsetof(struct seccomp_data, instruction_pointer), a0_lo = offsetof(struct seccomp_data, args);
    struct sock_filter prog[16 + 32];
    int p = 0, n = FZ_NFDNRS;
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, arch));
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, Z2_AUDIT_ARCH, 0, (uint8_t)(n + 1));
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr));
    for (int i = 0; i < n; i++) prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)g_fz_fdnrs[i], (uint8_t)(n - i), 0);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, a0_lo + 4);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 0, 0, 8);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, a0_lo);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, (uint32_t)fd, 0, 6);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, (uint32_t)fd + 1, 5, 0);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, ip_lo + 4);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)(start >> 32), 0, 4);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, ip_lo);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, (uint32_t)start, 0, 2);
    prog[p++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, (uint32_t)end, 1, 0);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);
    prog[p++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_TRAP | (Z2K_TAG & SECCOMP_RET_DATA));
    struct sock_fprog fprog = { .len = (unsigned short)p, .filter = prog };
    long r = z2_raw_svc(SYS_seccomp, 1 /* SECCOMP_SET_MODE_FILTER */, 1 /* SECCOMP_FILTER_FLAG_TSYNC */, (long)&fprog, 0, 0, 0);
    if (r != 0) return r < 0 ? r : -EAGAIN;  // 正の値 = 揃えられなかったスレッドの番号
    g_fdynf[g_nfdynf++] = fd;
    fz_add_argfd_filter((uint32_t)fd, (uint32_t)fd + 1, 1);  // その番号へ重ねる dup3・その番号の mmap も
    return 0;
}
static void fz_release(int of);
static int fz_of_of_fd(long fd) {
    if (!g_fz_nfds || fd < 0) return -1;
    int of = -1, dyn = -1;
    if (fd >= FUSE_FD_LO && fd < FUSE_FD_HI) of = g_fdmap[fd - FUSE_FD_LO] - 1;
    else for (int i = 0; i < 32; i++) if (g_fdyn[i].of && g_fdyn[i].fd == fd) { of = g_fdyn[i].of - 1; dyn = i; break; }
    if (of < 0 || !g_fof[of].used) return -1;
    unsigned long st[Z2ST_WORDS];  // その番号がまだ見せかけの memfd か (dup3 などで差し替えられていないか)
    if (z2_raw_svc(SYS_fstat, fd, (long)st, 0, 0, 0, 0) < 0 || st[1] != g_fof[of].ino) {
        if (dyn >= 0) g_fdyn[dyn].of = 0; else g_fdmap[fd - FUSE_FD_LO] = 0;
        g_fz_nfds--;
        fz_release(of);
        return -1;
    }
    return of;
}
static long fz_map_fd(long fd, int of) {
    if (fd >= FUSE_FD_LO && fd < FUSE_FD_HI) g_fdmap[fd - FUSE_FD_LO] = (short)(of + 1);
    else {
        int k = -1;
        for (int i = 0; i < 32; i++) if (!g_fdyn[i].of) { k = i; break; }
        if (k < 0) return -EMFILE;
        long e = fz_add_fd_filter((int)fd);
        if (e < 0) return e;
        g_fdyn[k].fd = (int)fd; g_fdyn[k].of = (short)(of + 1);
    }
    g_fof[of].refs++;
    g_fz_nfds++;
    return 0;
}
static void fz_unmap_fd(long fd) {
    if (fd >= FUSE_FD_LO && fd < FUSE_FD_HI) { if (g_fdmap[fd - FUSE_FD_LO]) { g_fdmap[fd - FUSE_FD_LO] = 0; g_fz_nfds--; } }
    else for (int i = 0; i < 32; i++) if (g_fdyn[i].of && g_fdyn[i].fd == fd) { g_fdyn[i].of = 0; g_fz_nfds--; }
}
// ---- 最後まで持つプロセスを見分ける「証人」のパイプ ----
// 本物のカーネルは、fork・dup・exec で分けた全部の fd が閉じたときに 1 回だけ RELEASE を送る。z2k はプロセスごとに
// 表を持つので、開いたファイルごとにパイプを 1 本作り、読み口と書き口を見えない番号 (980 以上) に置いて一緒に渡す。
// 手放すプロセスは書き口を閉じてから読み口を調べ、書き口がどこにも残っていなければ (POLLHUP) 最後。同時に最後に
// なっても、中に入れた 1 バイトを読めた 1 つだけが送る。番号は fz_of の off に入れる (下 32 bit = 読み口 + 1、
// 上 = 書き口 + 1。0 なら証人が無く、前と同じく開いたプロセスが送る)。exec をまたぐのは渡す表に載るものだけ
static void fz_wit_new(struct fz_of *o) {
    int p[2];
    o->off = 0;
    if (z2_raw_svc(SYS_pipe2, (long)p, O_NONBLOCK | O_CLOEXEC, 0, 0, 0, 0) < 0) return;
    long r = z2_raw_svc(SYS_fcntl, p[0], 1030 /* F_DUPFD_CLOEXEC */, 980, 0, 0, 0);
    long w = z2_raw_svc(SYS_fcntl, p[1], 1030, 980, 0, 0, 0);
    z2_raw_svc(SYS_close, p[0], 0, 0, 0, 0, 0);
    z2_raw_svc(SYS_close, p[1], 0, 0, 0, 0, 0);
    if (r < 0 || w < 0) {
        if (r >= 0) z2_raw_svc(SYS_close, r, 0, 0, 0, 0, 0);
        if (w >= 0) z2_raw_svc(SYS_close, w, 0, 0, 0, 0, 0);
        return;
    }
    char t = 1;
    z2_raw_svc(SYS_write, w, (long)&t, 1, 0, 0, 0);
    o->off = (uint64_t)(r + 1) | ((uint64_t)(w + 1) << 32);
}
// 証人の 2 つの番号がまだ同じパイプか (プログラムが閉じて別のものに使っていないか)
static int fz_wit_ok(const struct fz_of *o, long *r, long *w) {
    if (!o->off) return 0;
    *r = (long)(uint32_t)o->off - 1; *w = (long)(o->off >> 32) - 1;
    unsigned long a[Z2ST_WORDS], b[Z2ST_WORDS];
    if (z2_raw_svc(SYS_fstat, *r, (long)a, 0, 0, 0, 0) < 0 || z2_raw_svc(SYS_fstat, *w, (long)b, 0, 0, 0, 0) < 0) return 0;
    return (z2st_mode(a) & 0170000) == 0010000 && a[1] == b[1] && a[0] == b[0];
}
// exec の前後で証人を渡す (cloexec = 0) か閉じさせる (1)
static int fz_lk_ok(const struct fz_of *o);
static void fz_wit_cloexec(const struct fz_of *o, int cloexec) {
    long r, w;
    if (fz_lk_ok(o)) z2_raw_svc(SYS_fcntl, o->lkfd - 1, 2 /* F_SETFD */, cloexec, 0, 0, 0);  // ロック用ファイルも
    if (!fz_wit_ok(o, &r, &w)) return;
    z2_raw_svc(SYS_fcntl, r, 2 /* F_SETFD */, cloexec, 0, 0, 0);
    z2_raw_svc(SYS_fcntl, w, 2, cloexec, 0, 0, 0);
}
// このプロセスの分を手放す。ほかのプロセスに 1 つも残っていなければ 1
static int fz_wit_last(struct fz_of *o) {
    long r, w;
    if (!o->off) return o->owner == (int)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);  // 証人が作れなかった
    if (!fz_wit_ok(o, &r, &w)) { o->off = 0; return 0; }  // プログラムが閉じた (close_range など): 残りの持ち主が最後を見分ける
    z2_raw_svc(SYS_close, w, 0, 0, 0, 0, 0);
    struct { int fd; short ev, rev; } pf = { (int)r, 1 /* POLLIN */, 0 };
    struct { long s, ns; } ts = { 0, 0 };
    int last = 0;
    if (z2_raw_svc(SYS_ppoll, (long)&pf, 1, (long)&ts, 0, 0, 0) > 0 && (pf.rev & 16 /* POLLHUP */)) {
        char c;
        last = z2_raw_svc(SYS_read, r, (long)&c, 1, 0, 0, 0) == 1;
    }
    z2_raw_svc(SYS_close, r, 0, 0, 0, 0, 0);
    o->off = 0;
    return last;
}
// 開いたファイルを手放す (このプロセスの最後の fd を閉じたとき)。どのプロセスにも残っていなければ RELEASE を送る
static void fz_release(int of) {
    struct fz_of *o = &g_fof[of];
    if (--o->refs > 0) return;
    if (fz_lk_ok(o)) z2_raw_svc(SYS_close, o->lkfd - 1, 0, 0, 0, 0, 0);  // このプロセスの POSIX ロックと、最後なら flock も外れる
    o->lkfd = 0;
    if (fz_wit_last(o)) {
        if (!(o->flags & 010000000 /* O_PATH */)) {
            struct { uint64_t fh; uint32_t a, b; uint64_t lock; } fi = { o->fh, 0, 0, 0 };
            if (!o->isdir) fz_call(o->mi, FUSE_FLUSH, o->node, &fi, sizeof(fi), 0, 0, 0, 0, 0, 0, 0);
            struct { uint64_t fh; uint32_t flags, rflags; uint64_t lock; } ri = { o->fh, (uint32_t)o->flags, 0, 0 };
            fz_call(o->mi, o->isdir ? FUSE_RELEASEDIR : FUSE_RELEASE, o->node, &ri, sizeof(ri), 0, 0, 0, 0, 0, 0, 0);
        }
        fz_forget(o->mi, o->node);
    }
    o->used = 0;
}
// 見せかけの fd を作る (空の memfd を範囲の中へ)
static long fz_new_fd(int mi, uint64_t node, uint64_t fh, int isdir, long flags, const char *gpath) {
    int of = -1;
    for (int i = 0; i < FUSE_MAXOF; i++) if (!g_fof[i].used) { of = i; break; }
    if (of < 0) return -ENFILE;
    long mfd = z2_raw_svc(SYS_memfd_create, (long)"z2k-fuse", 1 /* MFD_CLOEXEC */, 0, 0, 0, 0);
    if (mfd < 0) return mfd;
    long fd = z2_raw_svc(SYS_fcntl, mfd, (flags & O_CLOEXEC) ? 1030 : 0, FUSE_FD_LO, 0, 0, 0);
    z2_raw_svc(SYS_close, mfd, 0, 0, 0, 0, 0);
    if (fd < 0) return fd;
    if (fd >= FUSE_FD_HI) { z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); return -EMFILE; }
    unsigned long st[Z2ST_WORDS];
    z2_raw_svc(SYS_fstat, fd, (long)st, 0, 0, 0, 0);
    struct fz_of *o = &g_fof[of];
    memset(o, 0, sizeof(*o));
    o->used = 1; o->mi = mi; o->node = node; o->fh = fh; o->isdir = isdir; o->flags = flags; o->ino = st[1];
    o->owner = (int)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
    fz_wit_new(o);
    size_t gl = strlen(gpath);
    if (gl >= sizeof(o->path)) gl = sizeof(o->path) - 1;
    memcpy(o->path, gpath, gl); o->path[gl] = 0;
    fz_map_fd(fd, of);
    return fd;
}

// ---- ロック ----
// デーモンにはロックを頼まない (FUSE_INIT で POSIX_LOCKS・FLOCK_LOCKS を頼まない。カーネルもそのときはこの機械の中だけでロックする)。
// ファイルごとのロック用ファイル /dev/shm/.z2k-fuse/lk-<デーモンの pid>-<inode> を開き、本物の fcntl・flock をそれにかける。
// POSIX ロックはプロセスと inode ごと、flock は開いたもの (fz_of) ごと: どちらもカーネルがそのまま正しく扱う
static int fz_lk_ok(const struct fz_of *o) {
    if (!o->lkfd) return 0;
    unsigned long st[Z2ST_WORDS];
    return z2_raw_svc(SYS_fstat, o->lkfd - 1, (long)st, 0, 0, 0, 0) == 0 && st[1] == o->lkino && (z2st_mode(st) & 0170000) == 0100000;
}
static long fz_lk_fd(struct fz_of *o, uint64_t *size) {
    unsigned char at[88];
    long e = fz_getattr(o->mi, o->node, 0, 0, at);
    if (e) return e;
    if (size) *size = FA_U64(at, FA_SIZE);
    if (fz_lk_ok(o)) return o->lkfd - 1;
    o->lkfd = 0;
    char d[Z2P_MAX];
    if ((e = to_host("/dev/shm", 1, d)) < 0) return e;
    size_t dl = strlen(d);
    if (dl + 64 > Z2P_MAX) return -ENAMETOOLONG;
    memcpy(d + dl, "/.z2k-fuse/lk-", 14); dl += 14;
    dl += put_dec(d + dl, (unsigned long)(unsigned int)g_fuse_reg->m[o->mi].daemon_pid);
    d[dl++] = '-';
    uint64_t ino = fz_ino(at, o->node, o->mi, o->path);
    for (int sh = 60; sh >= 0; sh -= 4) d[dl++] = "0123456789abcdef"[(ino >> sh) & 15];
    d[dl] = 0;
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)d, O_RDWR | O_CREAT | O_CLOEXEC, 0600, 0, 0);
    if (fd < 0) return fd;
    long m = z2_raw_svc(SYS_fcntl, fd, 1030 /* F_DUPFD_CLOEXEC */, 980, 0, 0, 0);
    z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    if (m < 0) return m;
    unsigned long st[Z2ST_WORDS];
    z2_raw_svc(SYS_fstat, m, (long)st, 0, 0, 0, 0);
    o->lkfd = (int)m + 1; o->lkino = st[1];
    return m;
}

// ---- 使う側: 読み書き ----
static long fz_read(struct fz_of *o, unsigned char *dst, unsigned long n, uint64_t off) {
    unsigned long done = 0;
    while (done < n) {
        unsigned long chunk = n - done > FZ_IO_MAX ? FZ_IO_MAX : n - done;
        struct { uint64_t fh, off; uint32_t size, rflags; uint64_t lock; uint32_t flags, pad; } ri = { o->fh, off + done, (uint32_t)chunk, 0, 0, (uint32_t)o->flags, 0 };
        size_t ol = 0;
        long e = fz_call(o->mi, FUSE_READ, o->node, &ri, sizeof(ri), 0, 0, 0, 0, dst + done, chunk, &ol);
        if (e) return done ? (long)done : e;
        if (ol > chunk) ol = chunk;
        done += ol;
        if (ol < chunk) break;  // ファイルの終わり
    }
    return (long)done;
}
static long fz_write(struct fz_of *o, const unsigned char *src, unsigned long n, uint64_t off) {
    unsigned long done = 0, mw = g_fuse_reg->m[o->mi].max_write ? g_fuse_reg->m[o->mi].max_write : 4096;
    while (done < n) {
        unsigned long chunk = n - done > mw ? mw : n - done;
        struct { uint64_t fh, off; uint32_t size, wflags; uint64_t lock; uint32_t flags, pad; } wi = { o->fh, off + done, (uint32_t)chunk, 0, 0, (uint32_t)o->flags, 0 };
        uint32_t wo[2] = { 0, 0 };
        long e = fz_call(o->mi, FUSE_WRITE, o->node, &wi, sizeof(wi), src + done, chunk, 0, 0, wo, sizeof(wo), 0);
        if (e) return done ? (long)done : e;
        if (!wo[0]) break;
        done += wo[0];
    }
    return (long)done;
}
static unsigned char g_fzio[1u << 20];  // readv・writev・sendfile のまとめ (g_fuse_mu の中で使う)

// マウント先 mi の中のフォルダ guest (正規化したゲストの絶対パス) へ作業フォルダを移す (chdir・fchdir)。
// 中のフォルダはホストに無いので、本物はマウント先 (ホストの空のフォルダ) へ chdir し、ゲストのパスを z2p_vcwd に覚える
// (相対パスはどれも z2p_guest_cwd を基準に読み替えるので、そのまま FUSE の要求になる)。マウント先そのものなら覚えない
static long fz_enter(int mi, const char *guest) {
    static char host[Z2P_MAX];
    const char *mnt = g_fuse_reg->m[mi].mnt;
    long e = z2p_resolve("/", mnt, 1, host, 0);  // z2p_fuse_stop は 0: マウント先そのものは普通に読み替える
    if (e < 0) return e;
    if ((e = z2_raw_svc(SYS_chdir, (long)host, 0, 0, 0, 0, 0)) < 0) return e;
    z2p_vcwd[0] = 0;
    // guest は "/mnt/sub/.." のように . や .. を含むことがある: 字面で整える (FUSE の中のリンクはたどった先ではなく名前のまま)
    static char nm[Z2P_MAX];
    size_t nl = 0;
    for (const char *q = guest; *q;) {
        while (*q == '/') q++;
        if (!*q) break;
        const char *c = q;
        while (*q && *q != '/') q++;
        size_t cl = (size_t)(q - c);
        if (cl == 1 && c[0] == '.') continue;
        if (cl == 2 && c[0] == '.' && c[1] == '.') { while (nl > 0 && nm[nl - 1] != '/') nl--; if (nl > 0) nl--; continue; }
        if (nl + 1 + cl + 1 > sizeof(nm)) return -ENAMETOOLONG;
        nm[nl++] = '/'; memcpy(nm + nl, c, cl); nl += cl;
    }
    nm[nl] = 0;
    if (nl <= strlen(mnt)) return 0;  // マウント先そのもの
    // z2p_guest_cwd が比べるので、getcwd が返す形で覚える
    if (z2_raw_svc(SYS_getcwd, (long)z2p_vcwd_host, sizeof(z2p_vcwd_host), 0, 0, 0, 0) < 0) return 0;
    memcpy(z2p_vcwd, nm, nl + 1);
    return 0;
}
// 見せかけの fd の mmap (addr, len, prot, flags, fd, off)。見せかけの fd は空の memfd なので、写す範囲の中身を FUSE から
// 読んで memfd に書き (大きさはファイルと同じにする)、その memfd を本物の mmap で写す。読むための写しと MAP_PRIVATE は
// これで本物と同じに動く。書き込みのできる MAP_SHARED は、書いたものを FUSE へ戻す時機が分からない (fd を閉じてから
// 書くことが多い) ので、カーネルの FUSE の direct_io と同じく ENODEV で断る。⚠ 読むための共有の写しを後から mprotect で
// 書けるようにすると、書いたものは FUSE へ戻らない (memfd は読み書きで開いているため)
static long fz_mmap(struct fz_of *o, long fd, const unsigned long long *r) {
    unsigned long len = (unsigned long)r[1];
    long prot = (long)r[2], fl = (long)r[3];
    uint64_t off = (uint64_t)r[5];
    int acc = (int)(o->flags & O_ACCMODE), type = (int)(fl & 0x0f);
    if (o->flags & 010000000 /* O_PATH */) return -EBADF;
    if (o->isdir) return -ENODEV;
    if (acc == O_WRONLY) return -EACCES;
    if (!len || (off & (g_ipc_pagesz - 1))) return -EINVAL;  // 本物のページの大きさ (16KB の機種で 4096 は不可)
    int shared = type == 1 /* MAP_SHARED */ || type == 3 /* MAP_SHARED_VALIDATE */;
    if (shared && (prot & PROT_WRITE)) return acc == O_RDWR ? -ENODEV : -EACCES;
    unsigned char at[88];
    long e = fz_getattr(o->mi, o->node, o->fh, 1, at);
    if (e < 0) return e;
    uint64_t size = FA_U64(at, FA_SIZE);
    if ((e = z2_raw_svc(SYS_ftruncate, fd, (long)size, 0, 0, 0, 0)) < 0) return e;  // 終わりより先は本物と同じく SIGBUS
    uint64_t endp = off + len < off ? size : off + len;
    if (endp > size) endp = size;
    for (uint64_t pos = off; pos < endp;) {
        unsigned long n = endp - pos > sizeof(g_fzio) ? (unsigned long)sizeof(g_fzio) : (unsigned long)(endp - pos);
        long k = fz_read(o, g_fzio, n, pos);
        if (k < 0) return k;
        if (k == 0) break;
        for (long w = 0; w < k;) {
            long x = z2_raw_svc(SYS_pwrite64, fd, (long)(g_fzio + w), k - w, (long)(pos + (uint64_t)w), 0, 0);
            if (x <= 0) return x < 0 ? x : -EIO;
            w += x;
        }
        pos += (uint64_t)k;
    }
    return z2_raw_svc(SYS_mmap, (long)r[0], (long)len, prot, fl, fd, (long)off);
}
// 読み書きの位置は、見せかけの fd の memfd 自身の位置に置く (fz_of の off は使わない)。本物のカーネルと同じく、fork した子・
// dup した fd・exec の後とも同じ位置を共有する (シェルの { echo a; /bin/echo b; } > ファイル が上書きにならない)
static uint64_t fz_getoff(long fd) { long v = z2_raw_svc(SYS_lseek, fd, 0, 1 /* SEEK_CUR */, 0, 0, 0); return v < 0 ? 0 : (uint64_t)v; }
static void fz_setoff(long fd, uint64_t v) { z2_raw_svc(SYS_lseek, fd, (long)v, 0 /* SEEK_SET */, 0, 0, 0); }
// 見せかけの fd への syscall を受け持つ。受け持ったら 1 (FUSE の fd でなければ 0 で、呼んだ側が本物を呼ぶ)
static int fz_fd_handle(long nr, unsigned long long *r) {
    if (!g_fz_nfds) return 0;
    long fd = (long)(int)r[nr == SYS_sendfile ? 1 : 0];
    fz_lock(&g_fuse_mu);
    if (nr == SYS_exit_group) {  // プロセスの終わり: 開いたままのファイルを閉じたことに (本物のカーネルと同じ)
        for (long f = 0; f < 4096 && g_fz_nfds; f++) {
            int of = fz_of_of_fd(f);
            if (of >= 0) { fz_unmap_fd(f); fz_release(of); }
        }
        fz_unlock(&g_fuse_mu);
        return 0;  // exit_group そのものは本物を呼ぶ
    }
    if (nr == SYS_mmap) {  // fd は 5 番目の引数 (範囲と、範囲の外へ足した番号のフィルタ)
        long mfd = (long)(int)r[4];
        int mo = fz_of_of_fd(mfd);
        if (mo < 0) { fz_unlock(&g_fuse_mu); return 0; }
        long ret = fz_mmap(&g_fof[mo], mfd, r);
        fz_unlock(&g_fuse_mu);
        r[0] = (unsigned long long)ret;
        return 1;
    }
    int oi = fz_of_of_fd(fd);
    if (oi < 0 && nr == SYS_dup3) {  // ほかの fd を見せかけの fd へ重ねた: 重ねられた側を閉じたことに
        long nf = (long)(int)r[1];
        int prev = fz_of_of_fd(nf);
        if (prev < 0) { fz_unlock(&g_fuse_mu); return 0; }
        long ret = z2_raw_svc(SYS_dup3, fd, nf, (long)r[2], 0, 0, 0);
        if (ret >= 0) { fz_unmap_fd(nf); fz_release(prev); }
        fz_unlock(&g_fuse_mu);
        r[0] = (unsigned long long)ret;
        return 1;
    }
    if (oi < 0) { fz_unlock(&g_fuse_mu); return 0; }
    struct fz_of *o = &g_fof[oi];
    int opath = (o->flags & 010000000) != 0, acc = (int)(o->flags & O_ACCMODE);
    long ret = 0;
    unsigned char at[88];
    switch (nr) {
    case SYS_read: case SYS_pread64: case SYS_readv: case SYS_preadv: {
        if (opath || acc == O_WRONLY) { ret = -EBADF; break; }
        if (o->isdir) { ret = -EISDIR; break; }
        int vec = nr == SYS_readv || nr == SYS_preadv, pos = nr == SYS_pread64 || nr == SYS_preadv;
        uint64_t off = pos ? (uint64_t)r[3] : fz_getoff(fd);
        if (!vec) ret = fz_read(o, (unsigned char *)r[1], (unsigned long)r[2], off);
        else {
            const struct z2_iovec *iv = (const struct z2_iovec *)r[1];
            unsigned long tot = 0;
            for (unsigned long i = 0; i < (unsigned long)r[2]; i++) tot += iv[i].len;
            if (tot > sizeof(g_fzio)) tot = sizeof(g_fzio);
            ret = fz_read(o, g_fzio, tot, off);
            for (unsigned long i = 0, c = 0; ret > 0 && i < (unsigned long)r[2] && c < (unsigned long)ret; i++) {
                unsigned long l = iv[i].len < (unsigned long)ret - c ? iv[i].len : (unsigned long)ret - c;
                memcpy(iv[i].base, g_fzio + c, l); c += l;
            }
        }
        if (ret > 0 && !pos) fz_setoff(fd, off + (uint64_t)ret);
        break;
    }
    case SYS_write: case SYS_pwrite64: case SYS_writev: case SYS_pwritev: {
        if (opath || acc == O_RDONLY) { ret = -EBADF; break; }
        int vec = nr == SYS_writev || nr == SYS_pwritev, pos = nr == SYS_pwrite64 || nr == SYS_pwritev;
        uint64_t off = pos ? (uint64_t)r[3] : fz_getoff(fd);
        if (!pos && (o->flags & O_APPEND)) {  // 追記: いまの大きさの後ろへ
            if ((ret = fz_getattr(o->mi, o->node, o->fh, 1, at)) < 0) break;
            off = FA_U64(at, FA_SIZE);
        }
        if (!vec) ret = fz_write(o, (const unsigned char *)r[1], (unsigned long)r[2], off);
        else {
            const struct z2_iovec *iv = (const struct z2_iovec *)r[1];
            unsigned long tot = 0;
            for (unsigned long i = 0; i < (unsigned long)r[2]; i++) {
                unsigned long l = iv[i].len; if (tot + l > sizeof(g_fzio)) l = sizeof(g_fzio) - tot;
                memcpy(g_fzio + tot, iv[i].base, l); tot += l;
            }
            ret = fz_write(o, g_fzio, tot, off);
        }
        if (ret > 0 && !pos) fz_setoff(fd, off + (uint64_t)ret);
        break;
    }
    case SYS_sendfile: {  // (out_fd, in_fd = この fd, offset, count): 読んで本物の out_fd へ書く
        if (opath || acc == O_WRONLY || o->isdir) { ret = -EINVAL; break; }
        long *offp = (long *)r[2];
        uint64_t off = offp ? (uint64_t)*offp : fz_getoff(fd);
        unsigned long n = (unsigned long)r[3] > sizeof(g_fzio) ? sizeof(g_fzio) : (unsigned long)r[3];
        ret = fz_read(o, g_fzio, n, off);
        if (ret > 0) {
            long w = 0;
            while (w < ret) { long x = z2_raw_svc(SYS_write, (long)(int)r[0], (long)(g_fzio + w), ret - w, 0, 0, 0); if (x <= 0) { if (!w) w = x; break; } w += x; }
            ret = w;
        }
        if (ret > 0) { if (offp) *offp = (long)(off + (uint64_t)ret); else fz_setoff(fd, off + (uint64_t)ret); }
        break;
    }
    case SYS_lseek: {
        long whence = (long)r[2], off = (long)r[1], base = 0;
        if (whence == 0 || whence == 3 /* SEEK_DATA */) base = 0;
        else if (whence == 1) base = (long)fz_getoff(fd);
        else if (whence == 2 || whence == 4 /* SEEK_HOLE */) {
            if ((ret = fz_getattr(o->mi, o->node, o->fh, !opath, at)) < 0) break;
            base = (long)FA_U64(at, FA_SIZE);
            if (whence == 4) off = 0;
        } else { ret = -EINVAL; break; }
        if (whence == 3) base = off, off = 0;
        if (base + off < 0) { ret = -EINVAL; break; }
        fz_setoff(fd, (uint64_t)(base + off));
        ret = base + off;
        break;
    }
    case SYS_fstat:
        if ((ret = fz_getattr(o->mi, o->node, o->fh, !opath && !o->isdir, at)) == 0) fz_fill_stat((unsigned char *)r[1], at, o->mi, o->node, o->path);
        break;
    case SYS_fstatfs: ret = fz_statfs(o->mi, o->node, (unsigned char *)r[1]); break;
    case SYS_getdents64: {  // fuse_dirent → linux_dirent64
        if (!o->isdir) { ret = -ENOTDIR; break; }
        unsigned long cap = (unsigned long)r[2] > 65536 ? 65536 : (unsigned long)r[2];
        struct { uint64_t fh, off; uint32_t size, rflags; uint64_t lock; uint32_t flags, pad; } ri = { o->fh, fz_getoff(fd), (uint32_t)cap, 0, 0, 0, 0 };
        size_t ol = 0;
        if ((ret = fz_call(o->mi, FUSE_READDIR, o->node, &ri, sizeof(ri), 0, 0, 0, 0, g_fzio, cap, &ol)) < 0) break;
        unsigned char *dst = (unsigned char *)r[1];
        unsigned long w = 0;
        for (size_t p = 0; p + 24 <= ol;) {
            uint64_t ino = *(uint64_t *)(g_fzio + p), noff = *(uint64_t *)(g_fzio + p + 8);
            uint32_t nl = *(uint32_t *)(g_fzio + p + 16), ty = *(uint32_t *)(g_fzio + p + 20);
            unsigned long rec = (19 + nl + 1 + 7) & ~7ul;
            if (w + rec > (unsigned long)r[2]) { if (!w) ret = -EINVAL; break; }
            if (ino == 0xffffffffu) ino = fz_pino(fz_rel(o->mi, o->path), (const char *)(g_fzio + p + 24), nl);  // FUSE_UNKNOWN_INO (fz_pino)
            *(uint64_t *)(dst + w) = ino; *(int64_t *)(dst + w + 8) = (int64_t)noff;
            *(uint16_t *)(dst + w + 16) = (uint16_t)rec; dst[w + 18] = (unsigned char)ty;
            memcpy(dst + w + 19, g_fzio + p + 24, nl); memset(dst + w + 19 + nl, 0, rec - 19 - nl);
            w += rec;
            fz_setoff(fd, noff);
            p += (24 + nl + 7) & ~7ul;
        }
        if (ret >= 0) ret = (long)w;
        break;
    }
    case SYS_close:
        fz_unmap_fd(fd);
        ret = z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
        if (fz_lk_ok(o)) {  // カーネルと同じく、どの fd を閉じてもこのプロセスのそのファイルの POSIX ロックは外れる
            struct { short type, whence; int pad; long start, len; int pid, pad2; } ul = { 2 /* F_UNLCK */, 0, 0, 0, 0, 0, 0 };
            z2_raw_svc(SYS_fcntl, o->lkfd - 1, 6 /* F_SETLK */, (long)&ul, 0, 0, 0);
        }
        fz_release(oi);
        break;
    case SYS_fsync: case SYS_fdatasync: {
        if (opath) { ret = -EBADF; break; }
        struct { uint64_t fh; uint32_t flags, pad; } fi = { o->fh, nr == SYS_fdatasync ? 1u : 0u, 0 };
        ret = fz_call(o->mi, o->isdir ? FUSE_FSYNCDIR : FUSE_FSYNC, o->node, &fi, sizeof(fi), 0, 0, 0, 0, 0, 0, 0);
        if (ret == -ENOSYS) ret = 0;
        break;
    }
    case SYS_ftruncate:
        if (opath || acc == O_RDONLY) { ret = -EBADF; break; }
        ret = fz_setattr(o->mi, o->node, o->fh, 8 | 64, 0, 0, 0, (uint64_t)r[1], 0, 0, 0, 0);
        break;
    case SYS_fchmod: ret = fz_setattr(o->mi, o->node, 0, 1, (uint32_t)r[1] & 07777, 0, 0, 0, 0, 0, 0, 0); break;
    case SYS_fchown: {
        uint32_t v = 0, u = (uint32_t)r[1], g = (uint32_t)r[2];
        if (u != 0xffffffffu) v |= 2;
        if (g != 0xffffffffu) v |= 4;
        ret = v ? fz_setattr(o->mi, o->node, 0, v, 0, u, g, 0, 0, 0, 0, 0) : 0;
        break;
    }
    case SYS_fcntl: {
        long cmd = (long)(int)r[1];
        if (cmd == 0 /* F_DUPFD */ || cmd == 1030 /* F_DUPFD_CLOEXEC */) {
            ret = z2_raw_svc(SYS_fcntl, fd, cmd, (long)r[2], 0, 0, 0);
            if (ret >= 0) { long e = fz_map_fd(ret, oi); if (e < 0) { z2_raw_svc(SYS_close, ret, 0, 0, 0, 0, 0); ret = e; } }
        } else if (cmd == 3 /* F_GETFL */) ret = o->flags & ~(long)O_CLOEXEC;
        else if (cmd == 4 /* F_SETFL */) o->flags = (o->flags & ~(long)(O_APPEND | O_NONBLOCK)) | ((long)r[2] & (O_APPEND | O_NONBLOCK));
        else if (cmd == 5 || cmd == 6 || cmd == 7 || cmd == 36 || cmd == 37 || cmd == 38) {  // F_GETLK・F_SETLK(W)・F_OFD_*
            struct { short type, whence; int pad; long start, len; int pid, pad2; } fl;
            if (opath) { ret = -EBADF; break; }
            if (!r[2]) { ret = -EFAULT; break; }
            memcpy(&fl, (const void *)r[2], sizeof(fl));
            int set = cmd != 5 && cmd != 36;
            if (set && ((fl.type == 0 /* F_RDLCK */ && acc == O_WRONLY) || (fl.type == 1 /* F_WRLCK */ && acc == O_RDONLY))) { ret = -EBADF; break; }
            uint64_t size = 0;
            long lk = fz_lk_fd(o, &size);
            if (lk < 0) { ret = lk; break; }
            // 始まりの位置: ロック用ファイルの位置・大きさではなく、このファイルの位置・大きさで
            if (fl.whence == 1 /* SEEK_CUR */) { fl.start += (long)fz_getoff(fd); fl.whence = 0; }
            else if (fl.whence == 2 /* SEEK_END */) { fl.start += (long)size; fl.whence = 0; }
            if (fl.start < 0) { ret = -EINVAL; break; }
            if (cmd == 7 || cmd == 38) {  // 待つものは、待つ間ほかのスレッドの FUSE を止めない
                fz_unlock(&g_fuse_mu);
                ret = z2_raw_svc(SYS_fcntl, lk, cmd, (long)&fl, 0, 0, 0);
                fz_lock(&g_fuse_mu);
            } else ret = z2_raw_svc(SYS_fcntl, lk, cmd, (long)&fl, 0, 0, 0);
            if (ret == 0 && !set) memcpy((void *)r[2], &fl, sizeof(fl));
        }
        else ret = z2_raw_svc(SYS_fcntl, fd, cmd, (long)r[2], 0, 0, 0);    // F_GETFD・F_SETFD など
        break;
    }
    case SYS_dup:
        ret = z2_raw_svc(SYS_dup, fd, 0, 0, 0, 0, 0);
        if (ret >= 0) { long e = fz_map_fd(ret, oi); if (e < 0) { z2_raw_svc(SYS_close, ret, 0, 0, 0, 0, 0); ret = e; } }
        break;
    case SYS_dup3: {  // (old = この fd, new, flags): new に見せかけの fd があればそれも閉じたことに
        long nf = (long)(int)r[1];
        if (nf == fd) { ret = -EINVAL; break; }
        int prev = fz_of_of_fd(nf);
        ret = z2_raw_svc(SYS_dup3, fd, nf, (long)r[2], 0, 0, 0);
        if (ret >= 0) {
            if (prev >= 0) { fz_unmap_fd(nf); fz_release(prev); }
            long e = fz_map_fd(nf, oi);
            if (e < 0) { z2_raw_svc(SYS_close, nf, 0, 0, 0, 0, 0); ret = e; }
        }
        break;
    }
    case SYS_ioctl: ret = -ENOTTY; break;
    case SYS_flock: {  // 開いたもの (fz_of) ごとのロック用ファイルの開いたものへ (fork・dup で分けたものは同じ)
        if (opath) { ret = -EBADF; break; }
        long lk = fz_lk_fd(o, 0);
        if (lk < 0) { ret = lk; break; }
        if (!((int)r[1] & 4 /* LOCK_NB */) && ((int)r[1] & 3)) {
            fz_unlock(&g_fuse_mu);
            ret = z2_raw_svc(SYS_flock, lk, (long)r[1], 0, 0, 0, 0);
            fz_lock(&g_fuse_mu);
        } else ret = z2_raw_svc(SYS_flock, lk, (long)r[1], 0, 0, 0, 0);
        break;
    }
    case SYS_fchdir:  // 開いたフォルダへ (find・シェルの cd - など)
        ret = o->isdir ? fz_enter(o->mi, o->path) : -ENOTDIR;
        break;
    case SYS_fsetxattr: ret = fz_xattr(o->mi, o->node, 0, (const char *)r[1], (void *)r[2], (size_t)r[3], (uint32_t)r[4]); break;
    case SYS_fgetxattr: ret = fz_xattr(o->mi, o->node, 1, (const char *)r[1], (void *)r[2], (size_t)r[3], 0); break;
    case SYS_flistxattr: ret = fz_xattr(o->mi, o->node, 2, 0, (void *)r[1], (size_t)r[2], 0); break;
    case SYS_fremovexattr: ret = fz_xattr(o->mi, o->node, 3, (const char *)r[1], 0, 0, 0); break;
    case SYS_fallocate: ret = -EOPNOTSUPP; break;
    case SYS_copy_file_range: ret = -EXDEV; break;  // copy_file_range: 呼んだ側は read・write に切り替える
    case SYS_splice: ret = -EINVAL; break;  // splice
    default:
        fz_unlock(&g_fuse_mu);
        return 0;
    }
    fz_unlock(&g_fuse_mu);
    r[0] = (unsigned long long)ret;
    return 1;
}

// ---- 使う側: パスの syscall ----
// path (dirfd からの相対もある) がマウント先の中なら、マウントの番号とゲストの絶対パスを返す。中でなければ -1
static int fz_classify(long dirfd, const char *path, int follow, char *guest) {
    int dof = (int)dirfd == AT_FDCWD ? -1 : fz_of_of_fd(dirfd);
    if (!path || !path[0]) {  // AT_EMPTY_PATH・utimensat(fd, NULL): fd そのもの
        if (dof < 0) return -1;
        size_t l = strlen(g_fof[dof].path);
        memcpy(guest, g_fof[dof].path, l + 1);
        return g_fof[dof].mi;
    }
    static char base[Z2P_MAX], host[Z2P_MAX];
    if (path[0] == '/') { base[0] = '/'; base[1] = 0; }
    else if ((int)dirfd == AT_FDCWD) { if (z2p_guest_cwd(base) < 0) return -1; }
    else if (dof >= 0) { size_t l = strlen(g_fof[dof].path); memcpy(base, g_fof[dof].path, l + 1); }
    else if (z2p_guest_fd_path(dirfd, base) < 0) return -1;
    z2p_fuse_stop = 1;
    long e = z2p_resolve(base, path, follow, host, guest);
    z2p_fuse_stop = 0;
    if (e != 1) return -1;
    const char *rel;
    int mi = fuse_mount_of(guest, &rel);
    if (mi < 0) return -1;
    // マウント先の外へ出る .. (ls -la の "/mnt/.." など) は FUSE の外: 呼んだ側の普通の読み替えに任せる
    int depth = 0;
    for (const char *q = rel; *q;) {
        while (*q == '/') q++;
        if (!*q) break;
        const char *c = q;
        while (*q && *q != '/') q++;
        size_t cl = (size_t)(q - c);
        if (cl == 2 && c[0] == '.' && c[1] == '.') { if (--depth < 0) return -1; }
        else if (!(cl == 1 && c[0] == '.')) depth++;
    }
    return mi;
}

static long fz_open(int mi, const char *guest, long flags, long mode) {
    struct fz_ctx c = { mi, 0, { 0 } };
    unsigned char at[88];
    uint64_t node = 0, parent = 0, fh = 0;
    char name[256];
    int acc = (int)(flags & O_ACCMODE), created = 0;
    long e;
    const char *rel = fz_rel(mi, guest);
    if (flags & O_CREAT) {
        if ((e = fz_walk(&c, rel, 1, 1, 0, at, &parent, name)) < 0) {
            if (e == -EEXIST) e = fz_walk(&c, rel, 1, 0, &node, at, 0, 0);  // マウント先そのもの
            if (e < 0) goto out;
        } else {
            e = fz_lookup(&c, parent, name, strlen(name), &node, at);
            if (e == 0 && (flags & O_EXCL)) { e = -EEXIST; goto out; }
            if (e == 0 && (FA_U32(at, FA_MODE) & 0170000) == 0120000 && !(flags & O_NOFOLLOW)) {
                e = fz_walk(&c, rel, 1, 0, &node, at, 0, 0);  // 名前がリンクなら、たどった先
                if (e < 0) goto out;
            } else if (e == -ENOENT) {
                // Linux の CREATE と同じく、許可ビットに通常ファイルの種別を付ける。
                struct { uint32_t flags, mode, umask, oflags; } ci = {
                    (uint32_t)(flags & ~(long)O_NOCTTY), ((uint32_t)mode & 07777) | 0100000,
                    (uint32_t)fz_umask(), 0
                };
                unsigned char co[144];
                size_t ol = 0;
                if ((e = fz_call(mi, FUSE_CREATE, parent, &ci, sizeof(ci), name, strlen(name) + 1, 0, 0, co, sizeof(co), &ol)) < 0) goto out;
                if (ol < 144) { e = -EIO; goto out; }
                node = *(uint64_t *)co;
                memcpy(at, co + 40, 88);
                fh = *(uint64_t *)(co + 128);
                created = 1;
            } else if (e < 0) goto out;
        }
    } else if ((e = fz_walk(&c, rel, !(flags & O_NOFOLLOW), 0, &node, at, 0, 0)) < 0) goto out;
    {
        uint32_t ft = FA_U32(at, FA_MODE) & 0170000;
        int isdir = ft == 0040000;
        if (flags & 010000000 /* O_PATH */) {
            // 開かずに場所だけ持つ
        } else if (ft == 0120000) { e = -ELOOP; goto out; }
        else if (isdir) {
            if (acc != O_RDONLY) { e = -EISDIR; goto out; }
            struct { uint32_t flags, oflags; } oi = { (uint32_t)flags, 0 };
            uint64_t oo[2] = { 0, 0 };
            if ((e = fz_call(mi, FUSE_OPENDIR, node, &oi, sizeof(oi), 0, 0, 0, 0, oo, sizeof(oo), 0)) < 0) goto out;
            fh = oo[0];
        } else if (!created) {
            if (flags & O_DIRECTORY) { e = -ENOTDIR; goto out; }
            if ((flags & O_TRUNC) && acc != O_RDONLY && (e = fz_setattr(mi, node, 0, 8, 0, 0, 0, 0, 0, 0, 0, 0)) < 0) goto out;
            struct { uint32_t flags, oflags; } oi = { (uint32_t)(flags & ~(long)(O_CREAT | O_EXCL | O_NOCTTY | O_TRUNC)), 0 };
            uint64_t oo[2] = { 0, 0 };
            if ((e = fz_call(mi, FUSE_OPEN, node, &oi, sizeof(oi), 0, 0, 0, 0, oo, sizeof(oo), 0)) < 0) goto out;
            fh = oo[0];
        }
        e = fz_new_fd(mi, node, fh, isdir, flags, guest);
        if (e >= 0) { if (!created) fz_keep(&c, node); }
        else if (!(flags & 010000000)) {  // fd が作れなかった: 開いたものを返す
            struct { uint64_t fh; uint32_t flags, rflags; uint64_t lock; } ri = { fh, (uint32_t)flags, 0, 0 };
            fz_call(mi, isdir ? FUSE_RELEASEDIR : FUSE_RELEASE, node, &ri, sizeof(ri), 0, 0, 0, 0, 0, 0, 0);
            if (created) fz_forget(mi, node);
        }
    }
out:
    fz_done(&c);
    return e;
}

// パスの syscall がマウント先の中なら受け持つ。受け持ったら 1 (*ret に答え)
// exec するファイル guest (ゲストのパス) が FUSE の中なら、中身を memfd に読み込んで host に "/proc/self/fd/N" を書き、
// *mfd にその番号を入れて 1 を返す (z2k はプログラムを自分で読むので、ホストのパスで開けるものが要る)。
// FUSE の外なら 0、失敗は負の errno。memfd は CLOEXEC で、番号は 980 以上 (プログラムの fd と重ねない)。読み終えたら閉じる
// FUSE の中のリンクが外を指していたら、その先をホストのパスにして host に書き、2 を返す (*mfd はそのまま)
static long fz_exec_file(const char *guest, char *host, long *mfd) {
    if (!g_fuse_on || !fuse_active() || !guest || !guest[0]) return 0;
    static char g[Z2P_MAX], outp[Z2P_MAX];
    fz_lock(&g_fuse_mu);
    int mi = -1;
    long ffd = -EXDEV, e = 0, out = -1;
    for (int i = 0; i < 16; i++) {  // 外へ出たら、その先のパスで振り分け直す (別の FUSE の中かもしれない)
        g_fz_out_on = 0;
        mi = fz_classify(AT_FDCWD, guest, 1, g);
        if (mi < 0) break;
        ffd = fz_open(mi, g, O_RDONLY, 0);
        if (ffd != -EXDEV || !g_fz_out_on) break;
        memcpy(outp, g_fz_out, strlen(g_fz_out) + 1);
        guest = outp;
    }
    if (mi < 0) {
        fz_unlock(&g_fuse_mu);
        if (guest != outp) return 0;  // はじめから FUSE の外
        long t = to_host(outp, 1, host);
        return t < 0 ? t : 2;
    }
    if (ffd == -EXDEV && g_fz_out_on) ffd = -ELOOP;
    if (ffd < 0) { fz_unlock(&g_fuse_mu); return ffd; }
    int of = fz_of_of_fd(ffd);
    unsigned char at[88];
    if (of < 0) e = -EIO;
    else if ((e = fz_getattr(g_fof[of].mi, g_fof[of].node, g_fof[of].fh, 1, at)) == 0) {
        uint32_t md = FA_U32(at, FA_MODE);
        if ((md & 0170000) != 0100000) e = -EACCES;  // 普通のファイルでなければ (カーネルと同じ)
        else if (!(md & 0111)) e = -EACCES;          // どの実行ビットも無い
    }
    if (e == 0) {
        long m = z2_raw_svc(SYS_memfd_create, (long)"z2k-fuse-exec", 1 /* MFD_CLOEXEC */, 0, 0, 0, 0);
        if (m < 0) e = m;
        else {
            out = z2_raw_svc(SYS_fcntl, m, 1030 /* F_DUPFD_CLOEXEC */, 980, 0, 0, 0);
            z2_raw_svc(SYS_close, m, 0, 0, 0, 0, 0);
            if (out < 0) e = out;
        }
        for (uint64_t pos = 0; e == 0;) {
            long k = fz_read(&g_fof[of], g_fzio, sizeof(g_fzio), pos);
            if (k < 0) { e = k; break; }
            if (k == 0) break;
            for (long w = 0; w < k && e == 0;) {
                long x = z2_raw_svc(SYS_pwrite64, out, (long)(g_fzio + w), k - w, (long)(pos + (uint64_t)w), 0, 0);
                if (x <= 0) e = x < 0 ? x : -EIO; else w += x;
            }
            pos += (uint64_t)k;
        }
    }
    // 見せかけの fd を閉じる (close と同じ手順)
    fz_unmap_fd(ffd);
    z2_raw_svc(SYS_close, ffd, 0, 0, 0, 0, 0);
    if (of >= 0) fz_release(of);
    fz_unlock(&g_fuse_mu);
    if (e < 0) { if (out >= 0) z2_raw_svc(SYS_close, out, 0, 0, 0, 0, 0); return e; }
    size_t o = put_str_raw(host, "/proc/self/fd/");
    o += put_dec(host + o, (unsigned long)out);
    host[o] = 0;
    *mfd = out;
    return 1;
}
// 1 = 受け持った (*ret)、0 = FUSE の外、2 = たどる途中で外へ出た (r のパスを buf の外のパスに替えた。振り分け直す)
static int fz_path1(long nr, unsigned long long *r, long *ret, char *buf) {
    int di = -1, pi = -1, follow = 1, two = 0;
    const struct pspec *ps = 0;
    if (nr == SYS_linkat || nr == SYS_renameat || nr == SYS_renameat2) { di = 0; pi = 1; two = 1; follow = nr == SYS_linkat && (r[4] & AT_SYMLINK_FOLLOW); }
    else {
        for (int i = 0; i < NPATH; i++) if (kPath[i].nr == nr) { ps = &kPath[i]; break; }
        if (!ps) return 0;
        di = ps->dirfd; pi = ps->path; follow = path_follow(ps, r);
    }
    static char g1[Z2P_MAX], g2[Z2P_MAX];
    long dfd = di >= 0 ? (long)(int)r[di] : AT_FDCWD;
    fz_lock(&g_fuse_mu);
    g_fz_out_on = 0;
    int mi = fz_classify(dfd, (const char *)r[pi], follow, g1), mi2 = -1;
    if (two) mi2 = fz_classify((long)(int)r[2], (const char *)r[3], 0, g2);
    if (mi < 0 && mi2 < 0) { fz_unlock(&g_fuse_mu); return 0; }
    if (two && mi != mi2) { fz_unlock(&g_fuse_mu); *ret = -EXDEV; return 1; }
    // AT_EMPTY_PATH などで path が空・NULL のときは fd の操作 (newfstatat・statx・utimensat・fchownat)
    int empty = !r[pi] || !((const char *)r[pi])[0];
    struct fz_ctx c = { mi, 0, { 0 } };
    unsigned char at[88];
    uint64_t node = 0, parent = 0, node2 = 0, parent2 = 0;
    static char name[256], name2[256];
    const char *rel = fz_rel(mi, g1);
    long e = 0;
    int dof = empty ? fz_of_of_fd(dfd) : -1;
#define WALK(fl) (dof >= 0 ? (node = g_fof[dof].node, fz_getattr(mi, node, 0, 0, at)) : fz_walk(&c, rel, (fl), 0, &node, at, 0, 0))
    switch (nr) {
    case SYS_openat: case 437 /* openat2 */: {
        long fl = nr == 437 ? (long)((const uint64_t *)r[2])[0] : (long)r[2];
        long md = nr == 437 ? (long)((const uint64_t *)r[2])[1] : (long)r[3];
        e = fz_open(mi, g1, fl, md);
        break;
    }
    case SYS_newfstatat: case SYS_statx: case SYS_faccessat: case 439 /* faccessat2 */: {
        if ((e = WALK(follow)) < 0) break;
        if (nr == SYS_newfstatat) fz_fill_stat((unsigned char *)r[2], at, mi, node, g1);
        else if (nr == SYS_statx) fz_fill_statx((unsigned char *)r[4], at, mi, node, g1);
        else if (((int)r[2] & 1 /* X_OK */) && (FA_U32(at, FA_MODE) & 0170000) != 0040000 && !(FA_U32(at, FA_MODE) & 0111)) e = -EACCES;
        break;
    }
    case SYS_unlinkat: case SYS_mkdirat: case SYS_mknodat: case SYS_symlinkat: {
        int pidx = nr == SYS_symlinkat ? 2 : 1;
        (void)pidx;
        if ((e = fz_walk(&c, rel, 0, 1, 0, at, &parent, name)) < 0) break;
        unsigned char eo[128];
        if (nr == SYS_unlinkat) e = fz_call(mi, (r[2] & 0x200 /* AT_REMOVEDIR */) ? FUSE_RMDIR : FUSE_UNLINK, parent, name, strlen(name) + 1, 0, 0, 0, 0, 0, 0, 0);
        else {
            if (nr == SYS_mkdirat) {
                uint32_t mi_[2] = { (uint32_t)r[2], (uint32_t)fz_umask() };
                e = fz_call(mi, FUSE_MKDIR, parent, mi_, sizeof(mi_), name, strlen(name) + 1, 0, 0, eo, sizeof(eo), 0);
            } else if (nr == SYS_mknodat) {
                uint32_t mode = (uint32_t)r[2];
                if (!(mode & 0170000)) mode |= 0100000;
                uint32_t mn[4] = { mode, (uint32_t)r[3], (uint32_t)fz_umask(), 0 };
                e = fz_call(mi, FUSE_MKNOD, parent, mn, sizeof(mn), name, strlen(name) + 1, 0, 0, eo, sizeof(eo), 0);
            } else {
                const char *tg = (const char *)r[0];
                e = fz_call(mi, FUSE_SYMLINK, parent, name, strlen(name) + 1, tg, strlen(tg) + 1, 0, 0, eo, sizeof(eo), 0);
            }
            if (e == 0) fz_forget(mi, *(uint64_t *)eo);
        }
        break;
    }
    case SYS_readlinkat: {
        if ((e = WALK(0)) < 0) break;
        if ((FA_U32(at, FA_MODE) & 0170000) != 0120000) { e = -EINVAL; break; }
        static char lk[Z2P_MAX];
        long n = fz_readlink(mi, node, lk, sizeof(lk));
        if (n < 0) { e = n; break; }
        size_t cap = (size_t)r[3];
        if ((size_t)n > cap) n = (long)cap;
        memcpy((void *)r[2], lk, (size_t)n);
        e = n;
        break;
    }
    case SYS_fchmodat: case 452 /* fchmodat2 */:
        if ((e = WALK(follow)) < 0) break;
        e = fz_setattr(mi, node, 0, 1, (uint32_t)r[2] & 07777, 0, 0, 0, 0, 0, 0, 0);
        break;
    case SYS_fchownat: {
        if ((e = WALK(follow)) < 0) break;
        uint32_t v = 0, u = (uint32_t)r[2], g = (uint32_t)r[3];
        if (u != 0xffffffffu) v |= 2;
        if (g != 0xffffffffu) v |= 4;
        if (v) e = fz_setattr(mi, node, 0, v, 0, u, g, 0, 0, 0, 0, 0);
        break;
    }
    case SYS_utimensat: {
        if ((e = WALK(follow)) < 0) break;
        int64_t a_ = 0, m_ = 0; uint32_t an = 0, mn = 0;
        uint32_t v = fz_times((const long *)r[2], &a_, &an, &m_, &mn);
        if (v) e = fz_setattr(mi, node, 0, v, 0, 0, 0, 0, a_, an, m_, mn);
        break;
    }
    case SYS_truncate:
        if ((e = WALK(1)) < 0) break;
        e = fz_setattr(mi, node, 0, 8, 0, 0, 0, (uint64_t)r[1], 0, 0, 0, 0);
        break;
    case SYS_statfs:
        if ((e = WALK(1)) < 0) break;
        e = fz_statfs(mi, node, (unsigned char *)r[1]);
        break;
    case SYS_chdir:  // マウント先そのもの (中から .. で戻るときも) と中のフォルダ (fz_enter)
        if (rel[0]) {
            if ((e = WALK(1)) < 0) break;
            if ((FA_U32(at, FA_MODE) & 0170000) != 0040000) { e = -ENOTDIR; break; }
        }
        e = fz_enter(mi, g1);
        break;
    case SYS_linkat: {
        if ((e = fz_walk(&c, rel, follow, 0, &node, at, 0, 0)) < 0) break;
        if ((e = fz_walk(&c, fz_rel(mi, g2), 0, 1, 0, at, &parent2, name2)) < 0) break;
        unsigned char eo[128];
        e = fz_call(mi, FUSE_LINK, parent2, &node, 8, name2, strlen(name2) + 1, 0, 0, eo, sizeof(eo), 0);
        if (e == 0) fz_forget(mi, *(uint64_t *)eo);
        break;
    }
    case SYS_renameat: case SYS_renameat2: {
        if ((e = fz_walk(&c, rel, 0, 1, 0, at, &parent, name)) < 0) break;
        if ((e = fz_walk(&c, fz_rel(mi, g2), 0, 1, 0, at, &parent2, name2)) < 0) break;
        uint32_t fl = nr == SYS_renameat2 ? (uint32_t)r[4] : 0;
        if (fl) {
            struct { uint64_t newdir; uint32_t flags, pad; } ri = { parent2, fl, 0 };
            e = fz_call(mi, FUSE_RENAME2, parent, &ri, sizeof(ri), name, strlen(name) + 1, name2, strlen(name2) + 1, 0, 0, 0);
        } else {
            e = fz_call(mi, FUSE_RENAME, parent, &parent2, 8, name, strlen(name) + 1, name2, strlen(name2) + 1, 0, 0, 0);
        }
        break;
    }
    case SYS_setxattr: case SYS_lsetxattr:
        if ((e = WALK(follow)) < 0) break;
        e = fz_xattr(mi, node, 0, (const char *)r[1], (void *)r[2], (size_t)r[3], (uint32_t)r[4]);
        break;
    case SYS_getxattr: case SYS_lgetxattr:
        if ((e = WALK(follow)) < 0) break;
        e = fz_xattr(mi, node, 1, (const char *)r[1], (void *)r[2], (size_t)r[3], 0);
        break;
    case SYS_listxattr: case SYS_llistxattr:
        if ((e = WALK(follow)) < 0) break;
        e = fz_xattr(mi, node, 2, 0, (void *)r[1], (size_t)r[2], 0);
        break;
    case SYS_removexattr: case SYS_lremovexattr:
        if ((e = WALK(follow)) < 0) break;
        e = fz_xattr(mi, node, 3, (const char *)r[1], 0, 0, 0);
        break;
    default:  // inotify など
        e = (nr == SYS_inotify_add_watch) ? -ENOSPC : -EOPNOTSUPP;
        break;
    }
#undef WALK
    (void)node2;
    fz_done(&c);
    if (e == -EXDEV && g_fz_out_on && !two) {  // 外へ出た: その先のパスで振り分け直す
        size_t l = strlen(g_fz_out);
        memcpy(buf, g_fz_out, l + 1);
        r[pi] = (unsigned long long)(uintptr_t)buf;
        if (di >= 0) r[di] = (unsigned long long)AT_FDCWD;
        fz_unlock(&g_fuse_mu);
        return 2;
    }
    fz_unlock(&g_fuse_mu);
    *ret = e;
    return 1;
}
// パスの syscall がマウント先の中なら受け持つ (1)。受け持たないとき (0) は、a に呼んだ側が使う引数を置く (r の写し。
// FUSE の中のリンクが外を指していたら、そのパスに替えたもの。buf はそのパスの置き場で、呼んだ側が持つ)
static int fz_path(long nr, unsigned long long *r, long *ret, unsigned long long *a, char *buf) {
    memcpy(a, r, 6 * sizeof(*a));
    if (!g_fuse_on || !fuse_active()) return 0;
    for (int i = 0; i < 16; i++) {  // buf を読む fz_classify (g1 へ写す) の後で、fz_path1 が buf に書き直す
        int k = fz_path1(nr, a, ret, buf);
        if (k != 2) return k;
    }
    *ret = -ELOOP;
    return 1;
}

// ---- mount(2)・umount2(2) ----
// mount(src, 先, 種類, flags, data)。FUSE のものなら受け持って 1
static int fz_mount(unsigned long long *r) {
    const char *type = (const char *)r[2];
    if (!g_fuse_on || !type || !startswith(type, "fuse")) return 0;
    long ret;
    if (startswith(type, "fuseblk")) { r[0] = (unsigned long long)-ENODEV; return 1; }
    const char *data = (const char *)r[4];
    long fd = -1;
    for (const char *p = data; p && *p; p++)
        if ((p == data || p[-1] == ',') && startswith(p, "fd=")) { fd = 0; for (p += 3; *p >= '0' && *p <= '9'; p++) fd = fd * 10 + (*p - '0'); break; }
    int k = fdev_find(fd);
    if (k < 0) { r[0] = (unsigned long long)-EINVAL; return 1; }
    char host[Z2P_MAX], guest[Z2P_MAX];
    if ((ret = z2p_resolve_at2(AT_FDCWD, (const char *)r[1], 1, host, guest)) < 0) { r[0] = (unsigned long long)ret; return 1; }
    unsigned long st[Z2ST_WORDS];
    if ((ret = z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)host, (long)st, 0, 0, 0)) < 0) { r[0] = (unsigned long long)ret; return 1; }
    if ((z2st_mode(st) & 0170000) != 0040000) { r[0] = (unsigned long long)-ENOTDIR; return 1; }
    if (strlen(guest) >= sizeof(g_fuse_reg->m[0].mnt)) { r[0] = (unsigned long long)-ENAMETOOLONG; return 1; }
    if ((ret = fuse_open_reg()) < 0) { r[0] = (unsigned long long)ret; return 1; }
    fuse_reg_lock(1);
    int slot = -1;
    ret = 0;
    for (int i = 0; i < FUSE_MAXMNT; i++) {
        struct fuse_mnt *m = &g_fuse_reg->m[i];
        if (m->used && !m->unmounted && streq(m->mnt, guest)) { ret = -EBUSY; break; }
        if (slot < 0 && (!m->used || m->unmounted)) slot = i;
    }
    if (!ret && slot < 0) ret = -ENOSPC;
    if (!ret) {
        struct fuse_mnt *m = &g_fuse_reg->m[slot];
        memset(m, 0, sizeof(*m));
        m->daemon_pid = (int)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
        m->devlen = g_fdev[k].namelen;
        memcpy(m->dev, g_fdev[k].name, (size_t)m->devlen);
        memcpy(m->mnt, guest, strlen(guest) + 1);
        const char *src = (const char *)r[0];
        size_t sl = src ? strlen(src) : 0, tl = strlen(type);
        if (sl >= sizeof(m->fsname)) sl = sizeof(m->fsname) - 1;
        if (tl >= sizeof(m->fstype)) tl = sizeof(m->fstype) - 1;
        if (sl) memcpy(m->fsname, src, sl);
        memcpy(m->fstype, type, tl);
        m->max_write = 4096;
        __atomic_store_n(&m->used, 1, __ATOMIC_RELEASE);
        __atomic_add_fetch(&g_fuse_reg->nmounts, 1, __ATOMIC_SEQ_CST);
        g_fdev[k].mid = slot;
        g_fdev_pid = m->daemon_pid;
    }
    fuse_reg_lock(2);
    if (!ret) {  // FUSE_INIT を自分の名前から送る (答えは write の所で台帳へ)
        struct { struct fz_in h; uint32_t major, minor, readahead, flags; } in;
        memset(&in, 0, sizeof(in));
        in.h.len = sizeof(in); in.h.opcode = FUSE_INIT; in.h.unique = FUSE_INIT_UNIQUE;
        in.h.uid = ipc_euid(); in.h.gid = ipc_egid(); in.h.pid = (uint32_t)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
        in.major = 7; in.minor = 31; in.readahead = 131072; in.flags = 1 /* ASYNC_READ */ | 32 /* BIG_WRITES */;
        struct { uint16_t fam; char path[108]; } da;
        da.fam = 1; memcpy(da.path, g_fdev[k].name, (size_t)g_fdev[k].namelen);
        z2_raw_svc(SYS_sendto, fd, (long)&in, sizeof(in), 0, (long)&da, 2 + g_fdev[k].namelen);
    }
    r[0] = (unsigned long long)ret;
    return 1;
}
// umount2(先, flags)。FUSE のマウント先なら受け持って 1
static int fz_umount(unsigned long long *r) {
    if (!g_fuse_on || !fuse_active()) return 0;
    char host[Z2P_MAX], guest[Z2P_MAX];
    if (!r[0] || z2p_resolve_at2(AT_FDCWD, (const char *)r[0], 1, host, guest) < 0) return 0;
    int mi = -1;
    for (int i = 0; i < FUSE_MAXMNT; i++) if (g_fuse_reg->m[i].used && !g_fuse_reg->m[i].unmounted && streq(g_fuse_reg->m[i].mnt, guest)) { mi = i; break; }
    if (mi < 0) return 0;
    struct fuse_mnt *m = &g_fuse_reg->m[mi];
    fuse_reg_lock(1);
    m->unmounted = 1;
    __atomic_sub_fetch(&g_fuse_reg->nmounts, 1, __ATOMIC_SEQ_CST);
    fuse_reg_lock(2);
    // デーモンの read を ENODEV にする印を送る
    fz_lock(&g_fuse_mu);
    long s = fcl_sock();
    if (s >= 0) {
        struct { uint16_t fam; char path[108]; } da;
        da.fam = 1; memcpy(da.path, m->dev, (size_t)m->devlen);
        z2_raw_svc(SYS_sendto, s, (long)FUSE_UMOUNT_MAGIC, 8, 0, (long)&da, 2 + m->devlen);
    }
    fz_unlock(&g_fuse_mu);
    r[0] = 0;
    return 1;
}

// ---- exec をまたぐ: 残る見せかけの fd の表を memfd に書いて FUSE_CARRY_FD で渡す ----
#define FZ_CARRY_MAGIC 0x31595243u  // "CRY1"
// exec の直前に呼ぶ。渡すものがあれば 1
static int fz_carry_out(void) {
    char cw[Z2P_MAX];
    uint32_t cwl = 0;  // FUSE の中の作業フォルダ (z2p_vcwd) も渡す。まだ本物がマウント先にあるときだけ (z2p_guest_cwd で確かめる)
    if (z2p_vcwd[0] && z2p_guest_cwd(cw) == 0 && z2p_vcwd[0]) cwl = (uint32_t)strlen(cw);
    if (!g_fz_nfds && !cwl) return 0;
    long mfd = z2_raw_svc(SYS_memfd_create, (long)"z2k-fuse-carry", 0, 0, 0, 0, 0);
    if (mfd < 0) return 0;
    uint32_t hd[4] = { FZ_CARRY_MAGIC, 0, (uint32_t)g_nfdynf, 0 };
    z2_raw_svc(SYS_write, mfd, (long)hd, sizeof(hd), 0, 0, 0);
    z2_raw_svc(SYS_write, mfd, (long)g_fdynf, sizeof(int) * (unsigned long)g_nfdynf, 0, 0, 0);
    uint32_t cnt = 0;
    for (long fd = 0; fd < FUSE_FD_HI + 1024 && fd < 4096; fd++) {
        int of = -1;
        if (fd >= FUSE_FD_LO && fd < FUSE_FD_HI) of = g_fdmap[fd - FUSE_FD_LO] - 1;
        else for (int i = 0; i < 32; i++) if (g_fdyn[i].of && g_fdyn[i].fd == fd) of = g_fdyn[i].of - 1;
        if (of < 0 || !g_fof[of].used) continue;
        long fl = z2_raw_svc(SYS_fcntl, fd, 1 /* F_GETFD */, 0, 0, 0, 0);
        if (fl < 0 || (fl & 1 /* FD_CLOEXEC */)) continue;  // exec で閉じる
        fz_wit_cloexec(&g_fof[of], 0);  // 証人も新しい z2k へ
        int32_t rec[2] = { (int32_t)fd, of };
        z2_raw_svc(SYS_write, mfd, (long)rec, sizeof(rec), 0, 0, 0);
        z2_raw_svc(SYS_write, mfd, (long)&g_fof[of], sizeof(g_fof[of]), 0, 0, 0);
        cnt++;
    }
    if (cwl) z2_raw_svc(SYS_write, mfd, (long)cw, (long)cwl, 0, 0, 0);  // 表の後ろ
    hd[1] = cnt; hd[3] = cwl;
    z2_raw_svc(SYS_pwrite64, mfd, (long)hd, sizeof(hd), 0, 0, 0);
    if (!cnt && !g_nfdynf && !cwl) { z2_raw_svc(SYS_close, mfd, 0, 0, 0, 0, 0); return 0; }
    long c = z2_raw_svc(SYS_dup3, mfd, FUSE_CARRY_FD, 0, 0, 0, 0);
    z2_raw_svc(SYS_close, mfd, 0, 0, 0, 0, 0);
    return c == FUSE_CARRY_FD;
}
// exec が失敗して戻ったとき: 渡すために外した証人の CLOEXEC を戻す
static void fz_carry_undo(void) {
    for (int i = 0; i < FUSE_MAXOF; i++) if (g_fof[i].used) fz_wit_cloexec(&g_fof[i], 1);
}
// 起動し直した z2k が、プログラムを動かす前に呼ぶ
static void fz_carry_in(void) {
    unsigned long st[Z2ST_WORDS];
    if (z2_raw_svc(SYS_fstat, FUSE_CARRY_FD, (long)st, 0, 0, 0, 0) < 0) return;
    uint32_t hd[4];
    if (z2_raw_svc(SYS_pread64, FUSE_CARRY_FD, (long)hd, sizeof(hd), 0, 0, 0) != (long)sizeof(hd) || hd[0] != FZ_CARRY_MAGIC) return;
    long off = sizeof(hd);
    g_nfdynf = (int)(hd[2] > 64 ? 64 : hd[2]);
    z2_raw_svc(SYS_pread64, FUSE_CARRY_FD, (long)g_fdynf, sizeof(int) * (unsigned long)g_nfdynf, off, 0, 0);
    off += (long)(sizeof(int) * hd[2]);
    for (uint32_t i = 0; i < hd[1]; i++) {
        int32_t rec[2];
        struct fz_of o;
        if (z2_raw_svc(SYS_pread64, FUSE_CARRY_FD, (long)rec, sizeof(rec), off, 0, 0) != (long)sizeof(rec)) break;
        off += sizeof(rec);
        if (z2_raw_svc(SYS_pread64, FUSE_CARRY_FD, (long)&o, sizeof(o), off, 0, 0) != (long)sizeof(o)) break;
        off += sizeof(o);
        int of = rec[1];
        if (of < 0 || of >= FUSE_MAXOF) continue;
        if (!g_fof[of].used) { g_fof[of] = o; g_fof[of].refs = 0; }
        long fd = rec[0];
        if (fd >= FUSE_FD_LO && fd < FUSE_FD_HI) g_fdmap[fd - FUSE_FD_LO] = (short)(of + 1);
        else for (int k = 0; k < 32; k++) if (!g_fdyn[k].of) { g_fdyn[k].fd = (int)fd; g_fdyn[k].of = (short)(of + 1); break; }  // フィルタは exec を越えて残っている
        g_fof[of].refs++;
        g_fz_nfds++;
        fz_wit_cloexec(&g_fof[of], 1);  // 次の exec では、また表に載るものだけ渡す
    }
    // FUSE の中の作業フォルダ: exec では本物の作業フォルダ (マウント先) はそのまま
    if (hd[3] && hd[3] < Z2P_MAX && z2_raw_svc(SYS_pread64, FUSE_CARRY_FD, (long)z2p_vcwd, (long)hd[3], off, 0, 0) == (long)hd[3]) {
        z2p_vcwd[hd[3]] = 0;
        if (z2_raw_svc(SYS_getcwd, (long)z2p_vcwd_host, sizeof(z2p_vcwd_host), 0, 0, 0, 0) < 0) z2p_vcwd[0] = 0;
    }
    z2_raw_svc(SYS_close, FUSE_CARRY_FD, 0, 0, 0, 0, 0);
}

// ---- /proc/mounts・mountinfo に FUSE のマウントを足す ----
// fusermount3 -u は外す前に /proc/mounts で「FUSE のマウントか」を確かめる (無ければ「not mounted」)。df・findmnt も読む。
// 本物の中身の後ろに台帳のマウントを足した写しを memfd で返す。0 = 当てはまらない
static int fz_mounts_kind(const char *p) {
    if (streq(p, "/proc/mounts") || streq(p, "/etc/mtab")) return 1;
    if (!startswith(p, "/proc/")) return 0;
    const char *q = p + 6;
    if (startswith(q, "self/")) q += 5;
    else if (startswith(q, "thread-self/")) q += 12;
    else { if (*q < '0' || *q > '9') return 0; while (*q >= '0' && *q <= '9') q++; if (*q++ != '/') return 0; }
    return streq(q, "mounts") ? 1 : streq(q, "mountinfo") ? 2 : 0;
}
static long fz_mounts_open(int kind, long flags) {
    static char buf[131072];
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)(kind == 2 ? "/proc/self/mountinfo" : "/proc/self/mounts"), O_RDONLY | O_CLOEXEC, 0, 0, 0);
    long n = 0, k;
    if (fd >= 0) {
        while (n < (long)sizeof(buf) - 8192 && (k = z2_raw_svc(SYS_read, fd, (long)(buf + n), (long)sizeof(buf) - 8192 - n, 0, 0, 0)) > 0) n += k;
        z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    }
    for (int i = 0; i < FUSE_MAXMNT && n < (long)sizeof(buf) - 1024; i++) {
        const struct fuse_mnt *m = &g_fuse_reg->m[i];
        if (!m->used || m->unmounted) continue;
        const char *src = m->fsname[0] ? m->fsname : m->fstype;
        size_t o = (size_t)n;
#define ADD(s) do { size_t l_ = strlen(s); if (o + l_ < sizeof(buf)) { memcpy(buf + o, s, l_); o += l_; } } while (0)
        if (kind == 2) {
            char num[24];
            num[put_dec(num, 9000ul + (unsigned long)i)] = 0; ADD(num); ADD(" 1 0:");
            num[put_dec(num, 200ul + (unsigned long)i)] = 0; ADD(num); ADD(" / "); ADD(m->mnt);
            ADD(" rw,nosuid,nodev,relatime - "); ADD(m->fstype); ADD(" "); ADD(src); ADD(" rw,user_id=0,group_id=0\n");
        } else {
            ADD(src); ADD(" "); ADD(m->mnt); ADD(" "); ADD(m->fstype); ADD(" rw,nosuid,nodev,relatime,user_id=0,group_id=0 0 0\n");
        }
#undef ADD
        n = (long)o;
    }
    long mfd = z2_raw_svc(SYS_memfd_create, (long)"z2k-mounts", (flags & O_CLOEXEC) ? 1 : 0, 0, 0, 0, 0);
    if (mfd < 0) return mfd;
    for (long w = 0; w < n;) { long x = z2_raw_svc(SYS_write, mfd, (long)(buf + w), n - w, 0, 0, 0); if (x <= 0) break; w += x; }
    z2_raw_svc(SYS_lseek, mfd, 0, 0, 0, 0, 0);
    return mfd;
}
