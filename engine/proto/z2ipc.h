// z2ipc.h — z2k の SysV IPC (§ipc・段階 3)。z2k.c の中で、道具 (sc・memcpy・to_host・g_cred など) の後に 1 回だけ読む
//
// Android はアプリに SysV IPC (shmget・semget・msgget など) を許さない (ENOSYS)。X の MIT-SHM、
// データベース、古いデスクトップのプログラムなどが使う。関係のないプロセスどうしが同じ鍵 (key) で同じものを
// 使うので、プロセスの中だけで覚えても足りない。z2k は次の形で、同じ rootfs の z2k のプロセスどうしで共有する。
//   - 台帳: ゲストの /dev/shm/.z2k-ipc/registry (実体は <rootfs>/dev/shm)。全プロセスが MAP_SHARED で写す
//   - 中身: shm.<id> (共有メモリそのもの)・sem.<id> (セマフォの値)・msg.<id> (メッセージの待ち行列)
//   - 排他: プロセスどうしは台帳の先頭 1 バイトの fcntl のロック (持っていたプロセスが落ちるとカーネルが外す。
//     fork した子には写らない)。同じプロセスのスレッドどうしは g_ipc_tlock
//   - 待ち: セマフォとメッセージは、中身のファイルの先頭の gen を futex で待つ (共有の写しなのでプロセスをまたぐ)
//   - 共有メモリの IPC_RMID: 本物と同じく、付けているプロセスが残っている間は消さない。付けている数 (nattch) は
//     /proc/<pid>/maps に shm.<id> が出てくる数で数え、0 になったら消す
// ⚠ SEM_UNDO は受けるが、プロセスが終わったときに戻さない (終わりを知る仕組みが無い)
// ⚠ 権限は見かけの uid・gid (§cred) で本物と同じ規則で確かめる。root の見せかけでなければ本物の uid

#define IPC_SLOTS 64
#define IPC_REG_MAGIC 0x31435049u  // "IPC1"
#define IPC_SEMMSL 250
#define IPC_SEMOPM 500
#define IPC_SEMVMX 32767
#define IPC_MSGMNB 16384
#define IPC_MSGMAX 8192
#define IPC_MSGCAP 65536  // 待ち行列のファイルの大きさ (qbytes の上限)
#define IPC_SHMMAX (~0ul - (1ul << 24))
enum { IK_SHM, IK_SEM, IK_MSG };

// 受け持つ syscall。aarch64 では mq_* が 180〜185・SysV が 186〜197 と並ぶが、x86_64 はばらばら
// (shmget 29・semget 64・msgget 68・mq_open 240 など) なので名前の一覧で見る
static const int g_ipc_nrs[] = {
    SYS_mq_open, SYS_mq_unlink, SYS_mq_timedsend, SYS_mq_timedreceive, SYS_mq_notify, SYS_mq_getsetattr,
    SYS_msgget, SYS_msgctl, SYS_msgrcv, SYS_msgsnd, SYS_semget, SYS_semctl, SYS_semtimedop, SYS_semop,
    SYS_shmget, SYS_shmctl, SYS_shmat, SYS_shmdt,
};
#define IPC_NNRS ((int)(sizeof(g_ipc_nrs) / sizeof(g_ipc_nrs[0])))
static inline int ipc_is_mq(long nr) {
    return nr == SYS_mq_open || nr == SYS_mq_unlink || nr == SYS_mq_timedsend || nr == SYS_mq_timedreceive ||
           nr == SYS_mq_notify || nr == SYS_mq_getsetattr;
}
static inline int ipc_is_sysv(long nr) {
    for (int i = 6; i < IPC_NNRS; i++) if (g_ipc_nrs[i] == nr) return 1;
    return 0;
}

struct ipc_ent {
    int used, removed;
    int key;
    unsigned int uid, gid, cuid, cgid, mode;
    unsigned short seq, pad0;
    long ctime, t1, t2;      // shm: atime・dtime / sem: otime / msg: stime・rtime
    int cpid, lpid, lrpid, pad1;
    unsigned long n;         // shm: 大きさ / sem: 数 / msg: qbytes
};
struct ipc_reg { unsigned int magic, ver; struct ipc_ent e[3][IPC_SLOTS]; };
struct ipc_semv { int val, pid, ncnt, zcnt; };
struct ipc_semf { unsigned int gen, pad; struct ipc_semv s[]; };
struct ipc_msgf { unsigned int gen, pad; unsigned long cbytes, qnum, used; unsigned char data[]; };  // [long 種類][unsigned long 長さ][中身 (8 揃え)]...

static struct ipc_reg *g_ipc_reg;
static long g_ipc_fd = -1;
static char g_ipc_dir[Z2P_MAX];
// IPC 名前空間 (§ns・z2ns.h): 空 = 最初の名前空間 (<rootfs>/dev/shm/.z2k-ipc)。入っていれば、その名前空間の置き場
// (<…>/.z2k-ipc/ns-<名前>) のホストのパス。exec の後は NS_IPC_FD の指す場所から決める (chroot の後も同じ置き場)
static char g_ipcns_dir[Z2P_MAX];
static int g_ipc_tlock;
static unsigned long g_ipc_pagesz = 4096;
static struct { unsigned long addr, size; int id; } g_shm_at[64];
static struct { int kind, id; void *p; unsigned long size; } g_ipc_map[32];

static long ipc_now(void) {
    struct { long s, ns; } ts = { 0, 0 };
    z2_raw_svc(SYS_clock_gettime, 0 /* CLOCK_REALTIME */, (long)&ts, 0, 0, 0, 0);
    return ts.s;
}
static unsigned int ipc_euid(void) { return g_fakeroot ? g_cred.uid[CR_EFF] : (unsigned int)g_real_uid; }
static unsigned int ipc_egid(void) { return g_fakeroot ? g_cred.gid[CR_EFF] : (unsigned int)g_real_gid; }
static int ipc_priv(void) { return g_fakeroot && (g_cred.capeff || g_cred.uid[CR_EFF] == 0); }

// 台帳を開いて写す (プロセスで 1 回。fork の子は写しと fd を受け継ぐ。exec では z2k の起動し直しで開き直す)
static long ipc_open(void) {
    if (g_ipc_reg) return 0;
    if (g_ipcns_dir[0]) {
        size_t nl = strlen(g_ipcns_dir);
        if (nl + 32 > sizeof(g_ipc_dir)) return -ENAMETOOLONG;
        memcpy(g_ipc_dir, g_ipcns_dir, nl + 1);
    } else {
        char d[Z2P_MAX];
        long e = to_host("/dev/shm", 1, d);
        if (e < 0) return e;
        size_t dl = strlen(d);
        if (dl + 32 > sizeof(g_ipc_dir)) return -ENAMETOOLONG;
        memcpy(g_ipc_dir, d, dl);
        memcpy(g_ipc_dir + dl, "/.z2k-ipc", 10);
        z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)g_ipc_dir, 0700, 0, 0, 0);
    }
    char p[Z2P_MAX];
    size_t l = strlen(g_ipc_dir);
    memcpy(p, g_ipc_dir, l); memcpy(p + l, "/registry", 10);
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDWR | O_CREAT | O_CLOEXEC, 0600, 0, 0);
    if (fd < 0) return fd;
    long m = z2_raw_svc(SYS_fcntl, fd, 1030 /* F_DUPFD_CLOEXEC */, 980, 0, 0, 0);
    if (m >= 0) { z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); fd = m; }
    unsigned long sz = (sizeof(struct ipc_reg) + 4095) & ~4095ul;
    unsigned long st[Z2ST_WORDS];
    if (z2_raw_svc(SYS_fstat, fd, (long)st, 0, 0, 0, 0) == 0 && (unsigned long)((long *)st)[6] < sz)  // st_size
        z2_raw_svc(SYS_ftruncate, fd, (long)sz, 0, 0, 0, 0);
    long a = z2_raw_svc(SYS_mmap, 0, (long)sz, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (a < 0 && a > -4096) { z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); return a; }
    g_ipc_fd = fd;
    g_ipc_reg = (struct ipc_reg *)a;
    return 0;
}
static void ipc_plock(int type) {  // 1 = F_WRLCK, 2 = F_UNLCK。プロセスどうしの排他 (台帳の先頭 1 バイト)
    struct { short type, whence; int pad; long start, len; int pid, pad2; } fl = { (short)type, 0, 0, 0, 1, 0, 0 };
    while (z2_raw_svc(SYS_fcntl, g_ipc_fd, 7 /* F_SETLKW */, (long)&fl, 0, 0, 0) == -EINTR) {}
}
static long ipc_lock(void) {
    while (__atomic_exchange_n(&g_ipc_tlock, 1, __ATOMIC_ACQUIRE)) {}
    long e = ipc_open();
    if (e < 0) { __atomic_store_n(&g_ipc_tlock, 0, __ATOMIC_RELEASE); return e; }
    ipc_plock(1);
    if (g_ipc_reg->magic != IPC_REG_MAGIC) { memset(g_ipc_reg, 0, sizeof(*g_ipc_reg)); g_ipc_reg->magic = IPC_REG_MAGIC; g_ipc_reg->ver = 1; }
    return 0;
}
static void ipc_unlock(void) {
    ipc_plock(2);
    __atomic_store_n(&g_ipc_tlock, 0, __ATOMIC_RELEASE);
}

static void ipc_path(char *o, int kind, int id) {
    size_t l = strlen(g_ipc_dir);
    memcpy(o, g_ipc_dir, l);
    const char *pre = kind == IK_SHM ? "/shm." : kind == IK_SEM ? "/sem." : "/msg.";
    memcpy(o + l, pre, 5); l += 5;
    l += put_dec(o + l, (unsigned long)id);
    o[l] = 0;
}
static int ipc_id(int slot, const struct ipc_ent *e) { return (int)e->seq * IPC_SLOTS + slot; }
// id から欄を引く。removed も返す (共有メモリは消す指定の後も付けられる)。無ければ 0
static struct ipc_ent *ipc_get(int kind, long id, int *slot) {
    if (id < 0) return 0;
    int s = (int)(id % IPC_SLOTS);
    struct ipc_ent *e = &g_ipc_reg->e[kind][s];
    if (!e->used || (long)e->seq != id / IPC_SLOTS) return 0;
    if (slot) *slot = s;
    return e;
}
// 権限 (本物と同じ規則): want は 4 = 読み・2 = 書き (alter)
static int ipc_perm_ok(const struct ipc_ent *e, int want) {
    if (ipc_priv()) return 1;
    unsigned int u = ipc_euid(), g = ipc_egid(), m = e->mode;
    if (u == e->uid || u == e->cuid) m >>= 6;
    else if (g == e->gid || g == e->cgid) m >>= 3;
    return (m & (unsigned int)want) == (unsigned int)want;
}
static int ipc_owner(const struct ipc_ent *e) { unsigned int u = ipc_euid(); return ipc_priv() || u == e->uid || u == e->cuid; }

// *get の共通部分: 見つけるか作る。作るときは make (中身のファイルを作る) を呼ぶ。戻り値は id か -errno
static long ipc_get_or_make(int kind, int key, long flg, unsigned long n, int (*fits)(const struct ipc_ent *, unsigned long),
                            long (*make)(int id, unsigned long n)) {
    if (key != 0 /* IPC_PRIVATE */) {
        for (int s = 0; s < IPC_SLOTS; s++) {
            struct ipc_ent *e = &g_ipc_reg->e[kind][s];
            if (!e->used || e->removed || e->key != key) continue;
            if ((flg & 01000) && (flg & 02000)) return -EEXIST;  // IPC_CREAT | IPC_EXCL
            if (!fits(e, n)) return -EINVAL;
            int want = ((flg & 0444) ? 4 : 0) | ((flg & 0222) ? 2 : 0);
            if (!ipc_perm_ok(e, want)) return -EACCES;
            return ipc_id(s, e);
        }
        if (!(flg & 01000)) return -ENOENT;
    }
    int s = -1;
    for (int i = 0; i < IPC_SLOTS; i++) if (!g_ipc_reg->e[kind][i].used) { s = i; break; }
    if (s < 0) return -ENOSPC;
    struct ipc_ent *e = &g_ipc_reg->e[kind][s];
    unsigned short seq = (unsigned short)((e->seq + 1) & 0x7fff);
    int id = (int)seq * IPC_SLOTS + s;
    long r = make(id, n);
    if (r < 0) return r;
    memset(e, 0, sizeof(*e));
    e->used = 1; e->key = key; e->seq = seq;
    e->uid = e->cuid = ipc_euid(); e->gid = e->cgid = ipc_egid();
    e->mode = (unsigned int)(flg & 0777);
    e->cpid = (int)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
    e->ctime = ipc_now();
    e->n = n;
    return id;
}
static long ipc_make_file(int kind, int id, unsigned long size) {
    char p[Z2P_MAX];
    ipc_path(p, kind, id);
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDWR | O_CREAT | O_TRUNC | O_CLOEXEC, 0600, 0, 0);
    if (fd < 0) return fd;
    long r = z2_raw_svc(SYS_ftruncate, fd, (long)size, 0, 0, 0, 0);
    z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    return r < 0 ? r : 0;
}
static void ipc_unlink(int kind, int id) {
    char p[Z2P_MAX];
    ipc_path(p, kind, id);
    z2_raw_svc(SYS_unlinkat, AT_FDCWD, (long)p, 0, 0, 0, 0);
}
// sem・msg の中身を写す (プロセスで id ごとに 1 回)
static void *ipc_map(int kind, int id, unsigned long size) {
    for (int i = 0; i < 32; i++) if (g_ipc_map[i].p && g_ipc_map[i].kind == kind && g_ipc_map[i].id == id) return g_ipc_map[i].p;
    char p[Z2P_MAX];
    ipc_path(p, kind, id);
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDWR | O_CLOEXEC, 0, 0, 0);
    if (fd < 0) return 0;
    long a = z2_raw_svc(SYS_mmap, 0, (long)size, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    if (a < 0 && a > -4096) return 0;
    int slot = 0;
    for (int i = 0; i < 32; i++) if (!g_ipc_map[i].p) { slot = i; break; }
    if (g_ipc_map[slot].p) z2_raw_svc(SYS_munmap, (long)g_ipc_map[slot].p, (long)g_ipc_map[slot].size, 0, 0, 0, 0);
    g_ipc_map[slot].kind = kind; g_ipc_map[slot].id = id; g_ipc_map[slot].p = (void *)a; g_ipc_map[slot].size = size;
    return (void *)a;
}
static void ipc_unmap(int kind, int id) {
    for (int i = 0; i < 32; i++)
        if (g_ipc_map[i].p && g_ipc_map[i].kind == kind && g_ipc_map[i].id == id) {
            z2_raw_svc(SYS_munmap, (long)g_ipc_map[i].p, (long)g_ipc_map[i].size, 0, 0, 0, 0);
            g_ipc_map[i].p = 0;
        }
}
static void ipc_wake(unsigned int *gen) {
    __atomic_add_fetch(gen, 1, __ATOMIC_SEQ_CST);
    z2_raw_svc(SYS_futex, (long)gen, 1 /* FUTEX_WAKE */, 0x7fffffff, 0, 0, 0);
}
// gen が g のままなら待つ。ts は相対の残り時間 (NULL なら待ち続ける)。戻り値は 0・-EINTR・-ETIMEDOUT
static long ipc_wait(unsigned int *gen, unsigned int g, const long *deadline) {
    struct { long s, ns; } rel, now;
    void *tp = 0;
    if (deadline) {
        z2_raw_svc(SYS_clock_gettime, 1 /* CLOCK_MONOTONIC */, (long)&now, 0, 0, 0, 0);
        long d = (deadline[0] - now.s) * 1000000000l + (deadline[1] - now.ns);
        if (d <= 0) return -ETIMEDOUT;
        rel.s = d / 1000000000l; rel.ns = d % 1000000000l;
        tp = &rel;
    }
    long r = z2_raw_svc(SYS_futex, (long)gen, 0 /* FUTEX_WAIT */, (long)g, (long)tp, 0, 0);
    if (r == -EINTR || r == -ETIMEDOUT) return r;
    return 0;
}

// /proc/<pid>/maps に、名前が suffix で終わる写しが何回出てくるか (共有メモリを付けている数)
static unsigned long ipc_count_maps(const char *suffix) {
    static char buf[16384], name[64];
    size_t sl = strlen(suffix);
    unsigned long count = 0;
    long dfd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)"/proc", O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
    if (dfd < 0) return 0;
    static unsigned char de[8192];
    long n;
    while ((n = z2_raw_svc(SYS_getdents64, dfd, (long)de, sizeof(de), 0, 0, 0)) > 0) {
        for (long off = 0; off < n;) {
            unsigned short reclen = *(unsigned short *)(de + off + 16);
            const char *dn = (const char *)(de + off + 19);
            off += reclen;
            if (dn[0] < '0' || dn[0] > '9') continue;
            size_t o = 0;
            memcpy(name, "/proc/", 6); o = 6;
            size_t nl = strlen(dn);
            if (nl > 20) continue;
            memcpy(name + o, dn, nl); o += nl;
            memcpy(name + o, "/maps", 6);
            long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)name, O_RDONLY | O_CLOEXEC, 0, 0, 0);
            if (fd < 0) continue;
            // 行ごとに、行末が suffix か見る。読み取りの区切りをまたぐ行は、行の頭から次の読み取りへ持ち越す
            size_t have = 0;
            long k;
            while ((k = z2_raw_svc(SYS_read, fd, (long)(buf + have), (long)(sizeof(buf) - have), 0, 0, 0)) > 0) {
                have += (size_t)k;
                size_t start = 0;
                for (size_t i = 0; i < have; i++) {
                    if (buf[i] != '\n') continue;
                    size_t ll = i - start;
                    if (ll >= sl && !memcmp(buf + i - sl, suffix, sl)) count++;
                    start = i + 1;
                }
                if (start == 0 && have == sizeof(buf)) have = 0;  // 長すぎる行は捨てる
                else { memmove(buf, buf + start, have - start); have -= start; }
            }
            z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
        }
    }
    z2_raw_svc(SYS_close, dfd, 0, 0, 0, 0, 0);
    return count;
}
// /proc/<pid>/maps で探す名前: "/.z2k-ipc/shm.<id>"、名前空間の中なら "/.z2k-ipc/ns-<名前>/shm.<id>"
static void ipc_shm_suffix(char *o, int id) {
    size_t l = 0;
    const char *ns = 0;
    for (const char *q = g_ipcns_dir; *q; q++) if (startswith(q, "/.z2k-ipc/")) ns = q;
    if (ns) { size_t n = strlen(ns); if (n > 80) n = 80; memcpy(o, ns, n); l = n; }
    else { memcpy(o, "/.z2k-ipc", 9); l = 9; }
    memcpy(o + l, "/shm.", 5); l += 5;
    l += put_dec(o + l, (unsigned long)id);
    o[l] = 0;
}
static unsigned long ipc_shm_nattch(int id) { char sfx[128]; ipc_shm_suffix(sfx, id); return ipc_count_maps(sfx); }
// 別の IPC 名前空間へ移ったとき (§ns): 前の名前空間の台帳と中身の写しを手放す。付けている共有メモリはそのまま
// (本物も unshare の前に付けたものは使い続けられる)。開いているキューの fd も本物と同じく使い続けられる
static void ipc_reset(void) {
    while (__atomic_exchange_n(&g_ipc_tlock, 1, __ATOMIC_ACQUIRE)) {}
    if (g_ipc_reg) z2_raw_svc(SYS_munmap, (long)g_ipc_reg, (long)((sizeof(struct ipc_reg) + 4095) & ~4095ul), 0, 0, 0, 0);
    if (g_ipc_fd >= 0) z2_raw_svc(SYS_close, g_ipc_fd, 0, 0, 0, 0, 0);
    g_ipc_reg = 0;
    g_ipc_fd = -1;
    for (int i = 0; i < 32; i++)
        if (g_ipc_map[i].p) { z2_raw_svc(SYS_munmap, (long)g_ipc_map[i].p, (long)g_ipc_map[i].size, 0, 0, 0, 0); g_ipc_map[i].p = 0; }
    for (int i = 0; i < 64; i++) if (g_shm_at[i].addr) g_shm_at[i].id = -1;  // 付けたままの共有メモリは前の名前空間のもの
    __atomic_store_n(&g_ipc_tlock, 0, __ATOMIC_RELEASE);
}
// 消す指定の済んだ共有メモリで、もう誰も付けていないものを消す (鍵を持って呼ぶ)
static void ipc_shm_gc(void) {
    for (int s = 0; s < IPC_SLOTS; s++) {
        struct ipc_ent *e = &g_ipc_reg->e[IK_SHM][s];
        if (!e->used || !e->removed) continue;
        int id = ipc_id(s, e);
        if (ipc_shm_nattch(id)) continue;
        ipc_unlink(IK_SHM, id);
        e->used = 0;
    }
}

// struct ipc64_perm (asm-generic・48 バイト) を書く
static void ipc_put_perm(unsigned char *o, const struct ipc_ent *e) {
    memset(o, 0, 48);
    *(int *)(o + 0) = e->removed ? 0 : e->key;
    *(unsigned int *)(o + 4) = e->uid; *(unsigned int *)(o + 8) = e->gid;
    *(unsigned int *)(o + 12) = e->cuid; *(unsigned int *)(o + 16) = e->cgid;
    *(unsigned int *)(o + 20) = e->mode;
    *(unsigned short *)(o + 24) = e->seq;
}
static long ipc_set_perm(struct ipc_ent *e, const unsigned char *in) {
    if (!in) return -EFAULT;
    if (!ipc_owner(e)) return -EPERM;
    e->uid = *(const unsigned int *)(in + 4); e->gid = *(const unsigned int *)(in + 8);
    e->mode = (e->mode & ~0777u) | (*(const unsigned int *)(in + 20) & 0777u);
    e->ctime = ipc_now();
    return 0;
}
static int ipc_max_index(int kind) {
    int m = 0;
    for (int s = 0; s < IPC_SLOTS; s++) if (g_ipc_reg->e[kind][s].used) m = s;
    return m;
}

// ---- 共有メモリ ----
static int shm_fits(const struct ipc_ent *e, unsigned long n) { return n <= e->n; }
static long shm_make(int id, unsigned long n) { return ipc_make_file(IK_SHM, id, n); }
static int sem_fits(const struct ipc_ent *e, unsigned long n) { return n <= e->n; }
static long sem_make(int id, unsigned long n) { return ipc_make_file(IK_SEM, id, 8 + n * sizeof(struct ipc_semv)); }
static int msg_fits(const struct ipc_ent *e, unsigned long n) { (void)e; (void)n; return 1; }
static long msg_make(int id, unsigned long n) { (void)n; return ipc_make_file(IK_MSG, id, sizeof(struct ipc_msgf) + IPC_MSGCAP); }

static long shm_get(long key, unsigned long size, long flg) {
    ipc_shm_gc();
    if (size > IPC_SHMMAX) return -EINVAL;
    int exists = 0;  // 作るときは 1 バイト以上 (既存を引くときは 0 でよい)
    if (key != 0)
        for (int s = 0; s < IPC_SLOTS; s++) {
            const struct ipc_ent *e = &g_ipc_reg->e[IK_SHM][s];
            if (e->used && !e->removed && e->key == (int)key) exists = 1;
        }
    if (!exists && size < 1) return -EINVAL;
    return ipc_get_or_make(IK_SHM, (int)key, flg, size, shm_fits, shm_make);
}
static long shm_at(long id, unsigned long addr, long flg) {
    int s;
    struct ipc_ent *e = ipc_get(IK_SHM, id, &s);
    if (!e) return -EINVAL;
    int ro = (flg & 010000 /* SHM_RDONLY */) != 0;
    if (!ipc_perm_ok(e, ro ? 4 : 6)) return -EACCES;
    if (addr & (g_ipc_pagesz - 1)) {
        if (flg & 020000 /* SHM_RND */) addr &= ~(g_ipc_pagesz - 1);
        else return -EINVAL;
    }
    char p[Z2P_MAX];
    ipc_path(p, IK_SHM, (int)id);
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, (ro ? O_RDONLY : O_RDWR) | O_CLOEXEC, 0, 0, 0);
    if (fd < 0) return fd;
    int prot = PROT_READ | (ro ? 0 : PROT_WRITE) | ((flg & 0100000 /* SHM_EXEC */) ? PROT_EXEC : 0);
    int mf = MAP_SHARED;
    if (addr) mf |= (flg & 040000 /* SHM_REMAP */) ? MAP_FIXED : 0x100000 /* MAP_FIXED_NOREPLACE */;
    long a = z2_raw_svc(SYS_mmap, (long)addr, (long)e->n, prot, mf, fd, 0);
    z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    if (a < 0 && a > -4096) return a == -EEXIST ? -EINVAL : a;
    if (addr && (unsigned long)a != addr) { z2_raw_svc(SYS_munmap, a, (long)e->n, 0, 0, 0, 0); return -EINVAL; }  // 古いカーネル
    int k = -1;
    for (int i = 0; i < 64; i++) if (!g_shm_at[i].addr) { k = i; break; }
    if (k >= 0) { g_shm_at[k].addr = (unsigned long)a; g_shm_at[k].size = e->n; g_shm_at[k].id = (int)id; }
    e->t1 = ipc_now();
    e->lpid = (int)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
    return a;
}
static long shm_dt(unsigned long addr) {
    for (int i = 0; i < 64; i++) {
        if (g_shm_at[i].addr != addr || !addr) continue;
        z2_raw_svc(SYS_munmap, (long)addr, (long)g_shm_at[i].size, 0, 0, 0, 0);
        g_shm_at[i].addr = 0;
        if (g_shm_at[i].id < 0) return 0;  // 前の IPC 名前空間で付けたもの (§ns): 外すだけ
        struct ipc_ent *e = ipc_get(IK_SHM, g_shm_at[i].id, 0);
        if (e) { e->t2 = ipc_now(); e->lpid = (int)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0); }
        ipc_shm_gc();
        return 0;
    }
    return -EINVAL;
}
static void shm_fill(unsigned char *o, const struct ipc_ent *e, int id) {
    memset(o, 0, 112);
    ipc_put_perm(o, e);
    if (e->removed) *(unsigned int *)(o + 20) |= 01000;  // SHM_DEST
    *(unsigned long *)(o + 48) = e->n;
    *(long *)(o + 56) = e->t1; *(long *)(o + 64) = e->t2; *(long *)(o + 72) = e->ctime;
    *(int *)(o + 80) = e->cpid; *(int *)(o + 84) = e->lpid;
    *(unsigned long *)(o + 88) = ipc_shm_nattch(id);
}
static long shm_ctl(long id, long cmd, unsigned char *buf) {
    cmd &= ~0x100l;  // IPC_64
    if (cmd == 3 /* IPC_INFO */ || cmd == 14 /* SHM_INFO */) {
        if (!buf) return -EFAULT;
        if (cmd == 3) {
            unsigned long *v = (unsigned long *)buf;
            memset(buf, 0, 72);
            v[0] = IPC_SHMMAX; v[1] = 1; v[2] = IPC_SLOTS; v[3] = IPC_SLOTS; v[4] = IPC_SHMMAX;
        } else {
            memset(buf, 0, 48);
            int used = 0; unsigned long tot = 0;
            for (int s = 0; s < IPC_SLOTS; s++) {
                const struct ipc_ent *e = &g_ipc_reg->e[IK_SHM][s];
                if (e->used) { used++; tot += (e->n + g_ipc_pagesz - 1) / g_ipc_pagesz; }
            }
            *(int *)buf = used; *(unsigned long *)(buf + 8) = tot; *(unsigned long *)(buf + 16) = tot;
        }
        return ipc_max_index(IK_SHM);
    }
    if (cmd == 13 /* SHM_STAT */ || cmd == 15 /* SHM_STAT_ANY */) {
        if (id < 0 || id >= IPC_SLOTS) return -EINVAL;
        struct ipc_ent *e = &g_ipc_reg->e[IK_SHM][id];
        if (!e->used) return -EINVAL;
        if (cmd == 13 && !ipc_perm_ok(e, 4)) return -EACCES;
        if (!buf) return -EFAULT;
        int full = ipc_id((int)id, e);
        shm_fill(buf, e, full);
        return full;
    }
    int s;
    struct ipc_ent *e = ipc_get(IK_SHM, id, &s);
    if (!e) return -EINVAL;
    switch (cmd) {
    case 2: /* IPC_STAT */
        if (!ipc_perm_ok(e, 4)) return -EACCES;
        if (!buf) return -EFAULT;
        shm_fill(buf, e, (int)id);
        return 0;
    case 1: /* IPC_SET */ return ipc_set_perm(e, buf);
    case 0: /* IPC_RMID */
        if (!ipc_owner(e)) return -EPERM;
        e->removed = 1;
        ipc_shm_gc();
        return 0;
    case 11: case 12: /* SHM_LOCK・SHM_UNLOCK */ return 0;
    }
    return -EINVAL;
}

// ---- セマフォ ----
static long sem_get(long key, long nsems, long flg) {
    if (nsems < 0 || nsems > IPC_SEMMSL) return -EINVAL;
    int exists = 0;
    if (key != 0)
        for (int s = 0; s < IPC_SLOTS; s++) {
            const struct ipc_ent *e = &g_ipc_reg->e[IK_SEM][s];
            if (e->used && e->key == (int)key) exists = 1;
        }
    if (!exists && nsems == 0) return -EINVAL;
    return ipc_get_or_make(IK_SEM, (int)key, flg, (unsigned long)nsems, sem_fits, sem_make);
}
// semop / semtimedop。ts は相対の待ち時間 (NULL で待ち続ける)。鍵を持たずに呼ぶ
static long sem_op(long id, const unsigned char *sops, unsigned long nsops, const long *ts) {
    if (nsops < 1) return -EINVAL;
    if (nsops > IPC_SEMOPM) return -E2BIG;
    if (!sops) return -EFAULT;
    long deadline[2], *dl = 0;
    if (ts) {
        if (ts[0] < 0 || ts[1] < 0 || ts[1] >= 1000000000l) return -EINVAL;
        struct { long s, ns; } now;
        z2_raw_svc(SYS_clock_gettime, 1, (long)&now, 0, 0, 0, 0);
        deadline[0] = now.s + ts[0]; deadline[1] = now.ns + ts[1];
        if (deadline[1] >= 1000000000l) { deadline[0]++; deadline[1] -= 1000000000l; }
        dl = deadline;
    }
    static unsigned char ops[IPC_SEMOPM * 6];
    int waited = 0, wnum = -1, wzero = 0;
    for (;;) {
        long le = ipc_lock();
        if (le < 0) return le;
        memcpy(ops, sops, nsops * 6);  // struct sembuf { unsigned short num; short op; short flg; }
        int s;
        struct ipc_ent *e = ipc_get(IK_SEM, id, &s);
        if (!e) { ipc_unlock(); return waited ? -EIDRM : -EINVAL; }
        struct ipc_semf *f = (struct ipc_semf *)ipc_map(IK_SEM, (int)id, 8 + e->n * sizeof(struct ipc_semv));
        if (!f) { ipc_unlock(); return -EIDRM; }
        if (wnum >= 0) { if (wzero) f->s[wnum].zcnt--; else f->s[wnum].ncnt--; wnum = -1; }
        int alter = 0;
        for (unsigned long i = 0; i < nsops; i++) {
            unsigned short num = *(unsigned short *)(ops + i * 6);
            short op = *(short *)(ops + i * 6 + 2);
            if (num >= e->n) { ipc_unlock(); return -EFBIG; }
            if (op) alter = 1;
        }
        if (!ipc_perm_ok(e, alter ? 2 : 4)) { ipc_unlock(); return -EACCES; }
        // 全部まとめて当てられるかを写しで試す
        static int tmp[IPC_SEMMSL];
        for (unsigned long k = 0; k < e->n; k++) tmp[k] = f->s[k].val;
        int block = -1, bzero = 0, bnowait = 0;
        long err = 0;
        for (unsigned long i = 0; i < nsops; i++) {
            unsigned short num = *(unsigned short *)(ops + i * 6);
            short op = *(short *)(ops + i * 6 + 2), fl = *(short *)(ops + i * 6 + 4);
            if (op > 0) { if (tmp[num] + op > IPC_SEMVMX) { err = -ERANGE; break; } tmp[num] += op; }
            else if (op < 0) { if (tmp[num] >= -op) tmp[num] += op; else { block = num; bnowait = fl & 04000; break; } }
            else if (tmp[num] != 0) { block = num; bzero = 1; bnowait = fl & 04000; break; }
        }
        if (err) { ipc_unlock(); return err; }
        if (block < 0) {
            int pid = (int)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
            for (unsigned long k = 0; k < e->n; k++) f->s[k].val = tmp[k];
            for (unsigned long i = 0; i < nsops; i++) f->s[*(unsigned short *)(ops + i * 6)].pid = pid;
            e->t1 = ipc_now();
            ipc_wake(&f->gen);
            ipc_unlock();
            return 0;
        }
        if (bnowait) { ipc_unlock(); return -EAGAIN; }
        if (bzero) f->s[block].zcnt++; else f->s[block].ncnt++;
        wnum = block; wzero = bzero;
        unsigned int g = __atomic_load_n(&f->gen, __ATOMIC_SEQ_CST);
        ipc_unlock();
        long w = ipc_wait(&f->gen, g, dl);
        waited = 1;
        if (w == -EINTR || w == -ETIMEDOUT) {
            if (ipc_lock() == 0) {
                struct ipc_ent *e2 = ipc_get(IK_SEM, id, 0);
                if (e2) { if (wzero) f->s[wnum].zcnt--; else f->s[wnum].ncnt--; }
                ipc_unlock();
            }
            return w == -EINTR ? -EINTR : -EAGAIN;
        }
    }
}
// struct semid64_ds。aarch64 (asm-generic の 64 ビット): otime 48・ctime 56・nsems 64 (88 バイト)。
// x86_64 は otime と ctime の後ろに空きがある: otime 48・ctime 64・nsems 80 (104 バイト)。
// msqid64_ds・shmid64_ds は x86_64 も asm-generic と同じ並び
static void sem_fill(unsigned char *o, const struct ipc_ent *e) {
#if defined(__x86_64__)
    memset(o, 0, 104);
    ipc_put_perm(o, e);
    *(long *)(o + 48) = e->t1; *(long *)(o + 64) = e->ctime; *(unsigned long *)(o + 80) = e->n;
#else
    memset(o, 0, 88);
    ipc_put_perm(o, e);
    *(long *)(o + 48) = e->t1; *(long *)(o + 56) = e->ctime; *(unsigned long *)(o + 64) = e->n;
#endif
}
static long sem_ctl(long id, long num, long cmd, unsigned long arg) {
    cmd &= ~0x100l;
    if (cmd == 3 /* IPC_INFO */ || cmd == 19 /* SEM_INFO */) {
        int *v = (int *)arg;
        if (!v) return -EFAULT;
        int sets = 0, tot = 0;
        for (int s = 0; s < IPC_SLOTS; s++) if (g_ipc_reg->e[IK_SEM][s].used) { sets++; tot += (int)g_ipc_reg->e[IK_SEM][s].n; }
        v[0] = IPC_SLOTS * IPC_SEMMSL; v[1] = IPC_SLOTS; v[2] = IPC_SLOTS * IPC_SEMMSL; v[3] = IPC_SLOTS * IPC_SEMMSL;
        v[4] = IPC_SEMMSL; v[5] = IPC_SEMOPM; v[6] = IPC_SEMOPM; v[7] = cmd == 19 ? sets : 20; v[8] = IPC_SEMVMX; v[9] = cmd == 19 ? tot : 16384;
        return ipc_max_index(IK_SEM);
    }
    if (cmd == 18 /* SEM_STAT */ || cmd == 20 /* SEM_STAT_ANY */) {
        if (id < 0 || id >= IPC_SLOTS) return -EINVAL;
        struct ipc_ent *e = &g_ipc_reg->e[IK_SEM][id];
        if (!e->used) return -EINVAL;
        if (cmd == 18 && !ipc_perm_ok(e, 4)) return -EACCES;
        if (!arg) return -EFAULT;
        sem_fill((unsigned char *)arg, e);
        return ipc_id((int)id, e);
    }
    int s;
    struct ipc_ent *e = ipc_get(IK_SEM, id, &s);
    if (!e) return -EINVAL;
    struct ipc_semf *f = (struct ipc_semf *)ipc_map(IK_SEM, (int)id, 8 + e->n * sizeof(struct ipc_semv));
    if (!f) return -EIDRM;
    int pid = (int)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
    switch (cmd) {
    case 0: /* IPC_RMID */
        if (!ipc_owner(e)) return -EPERM;
        e->used = 0;
        ipc_wake(&f->gen);
        ipc_unmap(IK_SEM, (int)id);
        ipc_unlink(IK_SEM, (int)id);
        return 0;
    case 1: /* IPC_SET */ return ipc_set_perm(e, (const unsigned char *)arg);
    case 2: /* IPC_STAT */
        if (!ipc_perm_ok(e, 4)) return -EACCES;
        if (!arg) return -EFAULT;
        sem_fill((unsigned char *)arg, e);
        return 0;
    }
    if (cmd == 13 /* GETALL */ || cmd == 17 /* SETALL */) {
        unsigned short *a = (unsigned short *)arg;
        if (!a) return -EFAULT;
        if (cmd == 13) {
            if (!ipc_perm_ok(e, 4)) return -EACCES;
            for (unsigned long k = 0; k < e->n; k++) a[k] = (unsigned short)f->s[k].val;
            return 0;
        }
        if (!ipc_perm_ok(e, 2)) return -EACCES;
        for (unsigned long k = 0; k < e->n; k++) if (a[k] > IPC_SEMVMX) return -ERANGE;
        for (unsigned long k = 0; k < e->n; k++) { f->s[k].val = a[k]; f->s[k].pid = pid; }
        e->ctime = ipc_now();
        ipc_wake(&f->gen);
        return 0;
    }
    if (num < 0 || (unsigned long)num >= e->n) return -EINVAL;
    switch (cmd) {
    case 11: /* GETPID */ if (!ipc_perm_ok(e, 4)) return -EACCES; return f->s[num].pid;
    case 12: /* GETVAL */ if (!ipc_perm_ok(e, 4)) return -EACCES; return f->s[num].val;
    case 14: /* GETNCNT */ if (!ipc_perm_ok(e, 4)) return -EACCES; return f->s[num].ncnt;
    case 15: /* GETZCNT */ if (!ipc_perm_ok(e, 4)) return -EACCES; return f->s[num].zcnt;
    case 16: { /* SETVAL: arg は値そのもの (union semun の int) */
        int v = (int)arg;
        if (!ipc_perm_ok(e, 2)) return -EACCES;
        if (v < 0 || v > IPC_SEMVMX) return -ERANGE;
        f->s[num].val = v; f->s[num].pid = pid;
        e->ctime = ipc_now();
        ipc_wake(&f->gen);
        return 0;
    }
    }
    return -EINVAL;
}

// ---- メッセージの待ち行列 ----
static long msg_get(long key, long flg) {
    long r = ipc_get_or_make(IK_MSG, (int)key, flg, IPC_MSGMNB, msg_fits, msg_make);
    return r;
}
static long msg_snd(long id, const unsigned char *mp, unsigned long sz, long flg) {
    if (!mp) return -EFAULT;
    if (sz > IPC_MSGMAX) return -EINVAL;
    long type = *(const long *)mp;
    if (type < 1) return -EINVAL;
    unsigned long need = 16 + ((sz + 7) & ~7ul);
    int waited = 0;
    for (;;) {
        long le = ipc_lock();
        if (le < 0) return le;
        struct ipc_ent *e = ipc_get(IK_MSG, id, 0);
        if (!e) { ipc_unlock(); return waited ? -EIDRM : -EINVAL; }
        if (!ipc_perm_ok(e, 2)) { ipc_unlock(); return -EACCES; }
        struct ipc_msgf *q = (struct ipc_msgf *)ipc_map(IK_MSG, (int)id, sizeof(struct ipc_msgf) + IPC_MSGCAP);
        if (!q) { ipc_unlock(); return -EIDRM; }
        if (q->cbytes + sz <= e->n && q->used + need <= IPC_MSGCAP) {
            unsigned char *d = q->data + q->used;
            *(long *)d = type; *(unsigned long *)(d + 8) = sz;
            memcpy(d + 16, mp + 8, sz);
            q->used += need; q->qnum++; q->cbytes += sz;
            e->t1 = ipc_now(); e->lpid = (int)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
            ipc_wake(&q->gen);
            ipc_unlock();
            return 0;
        }
        if (flg & 04000 /* IPC_NOWAIT */) { ipc_unlock(); return -EAGAIN; }
        unsigned int g = __atomic_load_n(&q->gen, __ATOMIC_SEQ_CST);
        ipc_unlock();
        if (ipc_wait(&q->gen, g, 0) == -EINTR) return -EINTR;
        waited = 1;
    }
}
static long msg_rcv(long id, unsigned char *mp, unsigned long sz, long typ, long flg) {
    if (!mp) return -EFAULT;
    if ((long)sz < 0) return -EINVAL;
    int copy = (flg & 040000 /* MSG_COPY */) != 0;
    if (copy && !(flg & 04000)) return -EINVAL;
    int waited = 0;
    for (;;) {
        long le = ipc_lock();
        if (le < 0) return le;
        struct ipc_ent *e = ipc_get(IK_MSG, id, 0);
        if (!e) { ipc_unlock(); return waited ? -EIDRM : -EINVAL; }
        if (!ipc_perm_ok(e, 4)) { ipc_unlock(); return -EACCES; }
        struct ipc_msgf *q = (struct ipc_msgf *)ipc_map(IK_MSG, (int)id, sizeof(struct ipc_msgf) + IPC_MSGCAP);
        if (!q) { ipc_unlock(); return -EIDRM; }
        // 受け取るものを選ぶ (0: 先頭・正: その種類の先頭 (MSG_EXCEPT ならそれ以外)・負: |typ| 以下でいちばん小さい種類)
        unsigned long off = 0, pick = ~0ul, idx = 0;
        long best = 0;
        while (off < q->used) {
            long t = *(long *)(q->data + off);
            unsigned long l = *(unsigned long *)(q->data + off + 8);
            int ok;
            if (copy) ok = (long)idx == typ;
            else if (typ == 0) ok = 1;
            else if (typ > 0) ok = (flg & 020000 /* MSG_EXCEPT */) ? t != typ : t == typ;
            else ok = t <= -typ && (pick == ~0ul || t < best);
            if (ok) { pick = off; best = t; if (typ >= 0 || copy) break; }
            off += 16 + ((l + 7) & ~7ul);
            idx++;
        }
        if (pick != ~0ul) {
            unsigned char *d = q->data + pick;
            unsigned long l = *(unsigned long *)(d + 8), need = 16 + ((l + 7) & ~7ul);
            if (l > sz && !(flg & 010000 /* MSG_NOERROR */)) { ipc_unlock(); return -E2BIG; }
            unsigned long n = l < sz ? l : sz;
            *(long *)mp = *(long *)d;
            memcpy(mp + 8, d + 16, n);
            if (!copy) {
                memmove(d, d + need, q->used - pick - need);
                q->used -= need; q->qnum--; q->cbytes -= l;
                e->t2 = ipc_now(); e->lrpid = (int)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
                ipc_wake(&q->gen);
            }
            ipc_unlock();
            return (long)n;
        }
        if (flg & 04000) { ipc_unlock(); return -ENOMSG; }
        unsigned int g = __atomic_load_n(&q->gen, __ATOMIC_SEQ_CST);
        ipc_unlock();
        if (ipc_wait(&q->gen, g, 0) == -EINTR) return -EINTR;
        waited = 1;
    }
}
static void msg_fill(unsigned char *o, const struct ipc_ent *e, const struct ipc_msgf *q) {
    memset(o, 0, 120);
    ipc_put_perm(o, e);
    *(long *)(o + 48) = e->t1; *(long *)(o + 56) = e->t2; *(long *)(o + 64) = e->ctime;
    *(unsigned long *)(o + 72) = q ? q->cbytes : 0; *(unsigned long *)(o + 80) = q ? q->qnum : 0;
    *(unsigned long *)(o + 88) = e->n;
    *(int *)(o + 96) = e->lpid; *(int *)(o + 100) = e->lrpid;
}
static long msg_ctl(long id, long cmd, unsigned char *buf) {
    cmd &= ~0x100l;
    if (cmd == 3 /* IPC_INFO */ || cmd == 12 /* MSG_INFO */) {
        if (!buf) return -EFAULT;
        int *v = (int *)buf;
        memset(buf, 0, 32);
        int qs = 0, msgs = 0, bytes = 0;
        for (int s = 0; s < IPC_SLOTS; s++) {
            const struct ipc_ent *e = &g_ipc_reg->e[IK_MSG][s];
            if (!e->used) continue;
            qs++;
            const struct ipc_msgf *q = (const struct ipc_msgf *)ipc_map(IK_MSG, ipc_id(s, e), sizeof(struct ipc_msgf) + IPC_MSGCAP);
            if (q) { msgs += (int)q->qnum; bytes += (int)q->cbytes; }
        }
        v[0] = cmd == 12 ? qs : 32000; v[1] = cmd == 12 ? msgs : 16384; v[2] = IPC_MSGMAX; v[3] = IPC_MSGMNB;
        v[4] = IPC_SLOTS; v[5] = 16; v[6] = cmd == 12 ? bytes : 16384; *(unsigned short *)(buf + 28) = 0xffff;
        return ipc_max_index(IK_MSG);
    }
    if (cmd == 11 /* MSG_STAT */ || cmd == 13 /* MSG_STAT_ANY */) {
        if (id < 0 || id >= IPC_SLOTS) return -EINVAL;
        struct ipc_ent *e = &g_ipc_reg->e[IK_MSG][id];
        if (!e->used) return -EINVAL;
        if (cmd == 11 && !ipc_perm_ok(e, 4)) return -EACCES;
        if (!buf) return -EFAULT;
        int full = ipc_id((int)id, e);
        msg_fill(buf, e, (const struct ipc_msgf *)ipc_map(IK_MSG, full, sizeof(struct ipc_msgf) + IPC_MSGCAP));
        return full;
    }
    struct ipc_ent *e = ipc_get(IK_MSG, id, 0);
    if (!e) return -EINVAL;
    struct ipc_msgf *q = (struct ipc_msgf *)ipc_map(IK_MSG, (int)id, sizeof(struct ipc_msgf) + IPC_MSGCAP);
    switch (cmd) {
    case 0: /* IPC_RMID */
        if (!ipc_owner(e)) return -EPERM;
        e->used = 0;
        if (q) ipc_wake(&q->gen);
        ipc_unmap(IK_MSG, (int)id);
        ipc_unlink(IK_MSG, (int)id);
        return 0;
    case 1: { /* IPC_SET: 権限と qbytes */
        long r = ipc_set_perm(e, buf);
        if (r < 0) return r;
        unsigned long qb = *(const unsigned long *)(buf + 88);
        if (qb > IPC_MSGMNB && !ipc_priv()) return -EPERM;
        e->n = qb > IPC_MSGCAP ? IPC_MSGCAP : qb;
        if (q) ipc_wake(&q->gen);
        return 0;
    }
    case 2: /* IPC_STAT */
        if (!ipc_perm_ok(e, 4)) return -EACCES;
        if (!buf) return -EFAULT;
        msg_fill(buf, e, q);
        return 0;
    }
    return -EINVAL;
}

// SysV IPC の syscall (msgget〜shmdt。g_ipc_nrs) を受け持つ。受け持ったら 1
static int sysv_handle(long nr, unsigned long long *r) {
    if (!ipc_is_sysv(nr)) return 0;
    long ret;
    // 待つことのある semop・semtimedop・msgsnd・msgrcv は、鍵を自分で取り外しする
    if (nr == SYS_semop || nr == SYS_semtimedop) {
        ret = sem_op((long)r[0], (const unsigned char *)r[1], (unsigned long)r[2], nr == SYS_semtimedop ? (const long *)r[3] : 0);
        r[0] = (unsigned long long)ret;
        return 1;
    }
    if (nr == SYS_msgsnd) { r[0] = (unsigned long long)msg_snd((long)r[0], (const unsigned char *)r[1], (unsigned long)r[2], (long)r[3]); return 1; }
    if (nr == SYS_msgrcv) { r[0] = (unsigned long long)msg_rcv((long)r[0], (unsigned char *)r[1], (unsigned long)r[2], (long)r[3], (long)r[4]); return 1; }
    ret = ipc_lock();
    if (ret == 0) {
        switch (nr) {
        case SYS_shmget: ret = shm_get((long)(int)r[0], (unsigned long)r[1], (long)r[2]); break;
        case SYS_shmat:  ret = shm_at((long)(int)r[0], (unsigned long)r[1], (long)r[2]); break;
        case SYS_shmdt:  ret = shm_dt((unsigned long)r[0]); break;
        case SYS_shmctl: ret = shm_ctl((long)(int)r[0], (long)(int)r[1], (unsigned char *)r[2]); break;
        case SYS_semget: ret = sem_get((long)(int)r[0], (long)(int)r[1], (long)r[2]); break;
        case SYS_semctl: ret = sem_ctl((long)(int)r[0], (long)(int)r[1], (long)(int)r[2], (unsigned long)r[3]); break;
        case SYS_msgget: ret = msg_get((long)(int)r[0], (long)r[1]); break;
        case SYS_msgctl: ret = msg_ctl((long)(int)r[0], (long)(int)r[1], (unsigned char *)r[2]); break;
        default: ret = -ENOSYS;
        }
        ipc_unlock();
    }
    r[0] = (unsigned long long)ret;
    return 1;
}

// ---- POSIX のメッセージキュー (mq_open 180 〜 mq_getsetattr 185) --------------------------------
// Android はこれも許さない (ENOSYS)。キューは /dev/shm/.z2k-ipc/mq/<名前> のファイルで、mq_open はそのファイルを
// 開いた本物の fd を返す (本物の Linux でもキューは fd: close・poll の対象・O_NONBLOCK は fcntl)。送受信は
// fd を /proc/self/fd で引いて、キューのファイルを写して行う。並びは優先度の高い順、同じ優先度なら来た順。
// ⚠ mq_notify (届いたら知らせる) は登録できない (ENOSYS)。外すだけなら成功
#define MQ_MAGIC 0x3151514du  // "MQQ1"
#define MQ_MAXMSG_MAX 1024
#define MQ_MSGSIZE_MAX 65536
struct mq_file {
    unsigned int magic, gen;
    long maxmsg, msgsize, curmsgs;
    unsigned int uid, gid, mode, pad;
    unsigned long used;
    unsigned char data[];  // [unsigned 優先度][unsigned pad][unsigned long 長さ][中身 (8 揃え)]...
};
static struct { unsigned long dev, ino; void *p; unsigned long size; } g_mq_map[16];

static long mq_dir(char *o) {
    size_t l = strlen(g_ipc_dir);
    memcpy(o, g_ipc_dir, l); memcpy(o + l, "/mq", 4);
    z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)o, 0700, 0, 0, 0);
    return (long)(l + 3);
}
static long mq_name_path(const char *name, char *o) {
    if (!name) return -EFAULT;
    size_t nl = strlen(name);
    if (nl == 0) return -ENOENT;
    if (nl > 255) return -ENAMETOOLONG;
    for (size_t i = 0; i < nl; i++) if (name[i] == '/') return -EACCES;
    long l = mq_dir(o);
    if ((size_t)l + 1 + nl + 1 > Z2P_MAX) return -ENAMETOOLONG;
    o[l] = '/'; memcpy(o + l + 1, name, nl + 1);
    return 0;
}
static unsigned long mq_size(long maxmsg, long msgsize) {
    return sizeof(struct mq_file) + (unsigned long)maxmsg * (16 + (((unsigned long)msgsize + 7) & ~7ul));
}
// fd のキューを写す。キューでなければ 0
static struct mq_file *mq_of_fd(long fd) {
    unsigned long st[Z2ST_WORDS];
    if (fd < 0 || z2_raw_svc(SYS_fstat, fd, (long)st, 0, 0, 0, 0) < 0) return 0;
    unsigned long dev = st[0], ino = st[1], size = (unsigned long)((long *)st)[6];
    for (int i = 0; i < 16; i++) if (g_mq_map[i].p && g_mq_map[i].dev == dev && g_mq_map[i].ino == ino) return (struct mq_file *)g_mq_map[i].p;
    char lnk[40], path[Z2P_MAX];
    memcpy(lnk, "/proc/self/fd/", 14);
    size_t o = 14 + put_dec(lnk + 14, (unsigned long)fd);
    lnk[o] = 0;
    long n = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)lnk, (long)path, sizeof(path) - 1, 0, 0);
    if (n <= 0) return 0;
    path[n] = 0;
    int is_mq = 0;
    // "…/.z2k-ipc/mq/<名前>" か、IPC 名前空間の "…/.z2k-ipc/ns-<名前>/mq/<名前>"
    for (long i = 0; i + 10 <= n && !is_mq; i++)
        if (!memcmp(path + i, "/.z2k-ipc/", 10)) {
            const char *q = path + i + 10;
            if (startswith(q, "ns-")) { while (*q && *q != '/') q++; q++; }
            if (startswith(q, "mq/")) is_mq = 1;
        }
    if (!is_mq || size < sizeof(struct mq_file)) return 0;
    long rw = z2_raw_svc(SYS_openat, AT_FDCWD, (long)lnk, O_RDWR | O_CLOEXEC, 0, 0, 0);  // 読み専用で開いた fd でも書けるように開き直す
    if (rw < 0) return 0;
    long a = z2_raw_svc(SYS_mmap, 0, (long)size, PROT_READ | PROT_WRITE, MAP_SHARED, rw, 0);
    z2_raw_svc(SYS_close, rw, 0, 0, 0, 0, 0);
    if (a < 0 && a > -4096) return 0;
    struct mq_file *q = (struct mq_file *)a;
    if (q->magic != MQ_MAGIC) { z2_raw_svc(SYS_munmap, a, (long)size, 0, 0, 0, 0); return 0; }
    int k = 0;
    for (int i = 0; i < 16; i++) if (!g_mq_map[i].p) { k = i; break; }
    if (g_mq_map[k].p) z2_raw_svc(SYS_munmap, (long)g_mq_map[k].p, (long)g_mq_map[k].size, 0, 0, 0, 0);
    g_mq_map[k].dev = dev; g_mq_map[k].ino = ino; g_mq_map[k].p = q; g_mq_map[k].size = size;
    return q;
}
static int mq_perm_ok(const struct mq_file *q, int want) {
    struct ipc_ent e;
    memset(&e, 0, sizeof(e));
    e.uid = e.cuid = q->uid; e.gid = e.cgid = q->gid; e.mode = q->mode;
    return ipc_perm_ok(&e, want);
}
static long mq_open_(const char *name, long oflag, long mode, const long *attr) {
    char p[Z2P_MAX];
    long e = mq_name_path(name, p);
    if (e < 0) return e;
    int acc = (int)(oflag & O_ACCMODE);
    if (acc == O_ACCMODE) return -EINVAL;
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDWR | O_CLOEXEC, 0, 0, 0);
    if (fd >= 0 && (oflag & O_CREAT) && (oflag & O_EXCL)) { z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); return -EEXIST; }
    if (fd < 0) {
        if (fd != -ENOENT || !(oflag & O_CREAT)) return fd;
        long maxmsg = 10, msgsize = 8192;
        if (attr) {
            maxmsg = attr[1]; msgsize = attr[2];
            if (maxmsg <= 0 || msgsize <= 0 || maxmsg > MQ_MAXMSG_MAX || msgsize > MQ_MSGSIZE_MAX) return -EINVAL;
        }
        fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDWR | O_CREAT | O_EXCL | O_CLOEXEC, 0600, 0, 0);
        if (fd == -EEXIST) return -EEXIST;
        if (fd < 0) return fd;
        unsigned long sz = mq_size(maxmsg, msgsize);
        if (z2_raw_svc(SYS_ftruncate, fd, (long)sz, 0, 0, 0, 0) < 0) { z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); return -ENOSPC; }
        struct mq_file h;
        memset(&h, 0, sizeof(h));
        h.maxmsg = maxmsg; h.msgsize = msgsize;
        h.uid = ipc_euid(); h.gid = ipc_egid(); h.mode = (unsigned int)(mode & 0777);
        h.magic = MQ_MAGIC;
        z2_raw_svc(SYS_pwrite64, fd, (long)&h, sizeof(h), 0, 0, 0);
    } else {
        struct mq_file h;
        if (z2_raw_svc(SYS_pread64, fd, (long)&h, sizeof(h), 0, 0, 0) != (long)sizeof(h) || h.magic != MQ_MAGIC) {
            z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
            return -EINVAL;
        }
        int want = acc == O_RDONLY ? 4 : acc == O_WRONLY ? 2 : 6;
        if (!mq_perm_ok(&h, want)) { z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); return -EACCES; }
    }
    z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    // プログラムに渡す fd は頼まれた向きで開く (送受信の EBADF を本物と同じにする)。キューの fd は常に CLOEXEC
    return z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, acc | (oflag & O_NONBLOCK) | O_CLOEXEC, 0, 0, 0);
}
static long mq_wait_abs(unsigned int *gen, unsigned int g, const long *abs) {
    long r = z2_raw_svc(SYS_futex, (long)gen, abs ? (9 /* FUTEX_WAIT_BITSET */ | 256 /* FUTEX_CLOCK_REALTIME */) : 0,
                        (long)g, (long)abs, 0, abs ? (long)0xffffffff : 0);
    return (r == -EINTR || r == -ETIMEDOUT) ? r : 0;
}
static long mq_send(long fd, const unsigned char *msg, unsigned long len, unsigned long prio, const long *abs) {
    long fl = z2_raw_svc(SYS_fcntl, fd, 3 /* F_GETFL */, 0, 0, 0, 0);
    if (fl < 0) return -EBADF;
    if ((fl & O_ACCMODE) == O_RDONLY) return -EBADF;
    if (prio >= 32768) return -EINVAL;
    if (abs && (abs[1] < 0 || abs[1] >= 1000000000l)) return -EINVAL;
    for (;;) {
        long le = ipc_lock();
        if (le < 0) return le;
        struct mq_file *q = mq_of_fd(fd);
        if (!q) { ipc_unlock(); return -EBADF; }
        if ((long)len > q->msgsize) { ipc_unlock(); return -EMSGSIZE; }
        if (q->curmsgs < q->maxmsg) {
            unsigned long need = 16 + ((len + 7) & ~7ul), off = 0;
            // 同じか高い優先度のものの後ろへ入れる
            while (off < q->used) {
                unsigned int pr = *(unsigned int *)(q->data + off);
                if (pr < prio) break;
                off += 16 + ((*(unsigned long *)(q->data + off + 8) + 7) & ~7ul);
            }
            memmove(q->data + off + need, q->data + off, q->used - off);
            *(unsigned int *)(q->data + off) = (unsigned int)prio;
            *(unsigned int *)(q->data + off + 4) = 0;
            *(unsigned long *)(q->data + off + 8) = len;
            memcpy(q->data + off + 16, msg, len);
            q->used += need; q->curmsgs++;
            ipc_wake(&q->gen);
            ipc_unlock();
            return 0;
        }
        if (fl & O_NONBLOCK) { ipc_unlock(); return -EAGAIN; }
        unsigned int g = __atomic_load_n(&q->gen, __ATOMIC_SEQ_CST);
        ipc_unlock();
        long w = mq_wait_abs(&q->gen, g, abs);
        if (w < 0) return w;
    }
}
static long mq_recv(long fd, unsigned char *msg, unsigned long len, unsigned int *prio, const long *abs) {
    long fl = z2_raw_svc(SYS_fcntl, fd, 3, 0, 0, 0, 0);
    if (fl < 0) return -EBADF;
    if ((fl & O_ACCMODE) == O_WRONLY) return -EBADF;
    if (abs && (abs[1] < 0 || abs[1] >= 1000000000l)) return -EINVAL;
    for (;;) {
        long le = ipc_lock();
        if (le < 0) return le;
        struct mq_file *q = mq_of_fd(fd);
        if (!q) { ipc_unlock(); return -EBADF; }
        if ((long)len < q->msgsize) { ipc_unlock(); return -EMSGSIZE; }
        if (q->curmsgs > 0) {
            unsigned long l = *(unsigned long *)(q->data + 8), need = 16 + ((l + 7) & ~7ul);
            if (prio) *prio = *(unsigned int *)q->data;
            memcpy(msg, q->data + 16, l);
            memmove(q->data, q->data + need, q->used - need);
            q->used -= need; q->curmsgs--;
            ipc_wake(&q->gen);
            ipc_unlock();
            return (long)l;
        }
        if (fl & O_NONBLOCK) { ipc_unlock(); return -EAGAIN; }
        unsigned int g = __atomic_load_n(&q->gen, __ATOMIC_SEQ_CST);
        ipc_unlock();
        long w = mq_wait_abs(&q->gen, g, abs);
        if (w < 0) return w;
    }
}
static long mq_getsetattr_(long fd, const long *nw, long *old) {
    long fl = z2_raw_svc(SYS_fcntl, fd, 3, 0, 0, 0, 0);
    if (fl < 0) return -EBADF;
    long le = ipc_lock();
    if (le < 0) return le;
    struct mq_file *q = mq_of_fd(fd);
    if (!q) { ipc_unlock(); return -EBADF; }
    if (old) {
        memset(old, 0, 8 * sizeof(long));
        old[0] = fl & O_NONBLOCK; old[1] = q->maxmsg; old[2] = q->msgsize; old[3] = q->curmsgs;
    }
    ipc_unlock();
    if (nw) {
        if (nw[0] & ~(long)O_NONBLOCK) return -EINVAL;
        z2_raw_svc(SYS_fcntl, fd, 4 /* F_SETFL */, (fl & ~(long)O_NONBLOCK) | (nw[0] & O_NONBLOCK), 0, 0, 0);
    }
    return 0;
}
// mq_* (mq_open〜mq_getsetattr) を受け持つ。受け持ったら 1
static int mq_handle(long nr, unsigned long long *r) {
    if (!ipc_is_mq(nr)) return 0;
    long ret;
    switch (nr) {
    case SYS_mq_open: {  // mq_open (name, oflag, mode, attr): 名前は C ライブラリが先頭の / を外して渡す
        long e = ipc_lock();
        if (e < 0) { ret = e; break; }
        ret = mq_open_((const char *)r[0], (long)(int)r[1], (long)r[2], (const long *)r[3]);
        ipc_unlock();
        break;
    }
    case SYS_mq_unlink: {  // mq_unlink
        char p[Z2P_MAX];
        long e = ipc_lock();
        if (e < 0) { ret = e; break; }
        ret = mq_name_path((const char *)r[0], p);
        if (ret == 0) ret = z2_raw_svc(SYS_unlinkat, AT_FDCWD, (long)p, 0, 0, 0, 0);
        ipc_unlock();
        break;
    }
    case SYS_mq_timedsend: ret = mq_send((long)(int)r[0], (const unsigned char *)r[1], (unsigned long)r[2], (unsigned long)(unsigned int)r[3], (const long *)r[4]); break;
    case SYS_mq_timedreceive: ret = mq_recv((long)(int)r[0], (unsigned char *)r[1], (unsigned long)r[2], (unsigned int *)r[3], (const long *)r[4]); break;
    case SYS_mq_notify: ret = r[1] ? -ENOSYS : 0; break;  // mq_notify
    default:  ret = mq_getsetattr_((long)(int)r[0], (const long *)r[1], (long *)r[2]); break;
    }
    r[0] = (unsigned long long)ret;
    return 1;
}
