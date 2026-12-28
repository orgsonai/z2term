// z2net.h — z2k の仮想ネットワーク (§vnet・段階 4)。z2k.c から 1 回だけ、z2ns.h の後に取り込む
//
// Android のアプリは net の名前空間を作れない (unshare -n は EPERM)。z2k がプロセスの中で net の名前空間の役をする
// (計画書の「本物に近い仮想ネットワーク」。段に分けて作る):
//   N1 (ここ): 名前空間そのものと中の表。最初の (Android の) 名前空間以外では、netlink (ip link・ip addr・ip route・
//       getifaddrs) を z2k の表から答え、書き換えも受ける。初めは lo だけ (止まっている)。veth・bridge・dummy を作れる
//   N2: 中のプロセスの TCP/UDP のソケットを AF_UNIX に差し替え、名前空間の中の IP どうしは z2k が相手の待ち受けへ
//       直接つなぐ (⚠ まだ: 今は中のソケットも Android の本物のまま = 外と通信できてしまう)
//   N3: veth の片方を別の名前空間へ (IFLA_NET_NS_FD・PID)・bridge で名前空間どうしをつなぐ・外へは本物のソケットに差し替える
//   N4: Podman (netavark の bridge・nftables・-p)  N5: DNS
//
// 表は名前空間ごとのファイル <rootfs>/dev/shm/.z2k-net/ns-<名前>/alive 1 枚 (MAP_SHARED) で、同じ名前空間のプロセスで共有する
// (mount の名前空間と同じく、仲間全員が flock の共有ロックで持ち、誰も持たなくなったら片付ける。ほかの名前空間の表も
// 名前で開ける = N3)。exec では閉じない決まった番号の fd (NS_NET_FD) で引き継ぎ、起動し直した z2k が "N" を見て写し直す。
// 名前空間の番号はそのファイルの inode

#define NS_NET_FD_P 957                 // exec で引き継ぐ net の memfd (EXEC_FD 956 と pid の 958 の間)
#define NS_NET_MAGIC 0x5a326e6574ul   // "Z2net"
#define VN_MAXIF 32
#define VN_MAXADDR 64
#define VN_MAXRT 64
#define VN_MAXSOCK 1024
#define VN_MAP (128 * 1024)
#define VN_HOST "host"             // 最初の (Android の) 名前空間に重ねる表の名前 (§vnet N4・vn_host)

struct vn_if {
    int used, idx;
    char name[16];
    char kind[16];            // "" (lo)・"veth"・"bridge"・"dummy"
    uint32_t flags;           // IFF_UP などのうち、設定で決まるもの (RUNNING・LOWER_UP は答えるときに足す)
    uint32_t mtu;
    uint16_t type;            // ARPHRD_*
    uint8_t mac[6];
    int master;               // 繋いだ bridge の番号 (0 = 無し)
    int peer;                 // veth の相手の番号 (peer_ns の名前空間の中。0 = 無し)
    char peer_ns[48];         // veth の相手の名前空間: "" = 同じ・"-" = 最初の (Android の) 名前空間 = 外への出口・ほかは名前
};
struct vn_addr {
    int used, ifidx;
    uint8_t family, plen, scope, pad;
    uint8_t addr[16];         // IFA_LOCAL (v6 は IFA_ADDRESS)
};
struct vn_rt {
    int used, oif;
    uint8_t family, dst_len, table, proto, scope, type, pad[2];
    uint8_t dst[16], gw[16], src[16];
    uint32_t prio;
    int has_gw, has_src;
};
// 名前空間の中の TCP・UDP のソケット (§vnet N2)。本物は AF_UNIX で、抽象名 "\0z2kv/<名前空間の名前>/<id>" に bind してある
struct vn_sock {
    uint32_t id;
    uint8_t used, family, type, fl;   // type: 1 = STREAM・2 = DGRAM。fl: VS_*
    uint16_t lport, rport;            // ホストの順 (表の中だけ)
    uint8_t lip[16], rip[16];         // IPv6 の形 (IPv4 は ::ffff:a.b.c.d)
};
#define VS_BOUND 1
#define VS_LISTEN 2
#define VS_CONN 4
#define VS_V6ONLY 8
#define VN_DNS_PORT 53
#define VN_IP_PKTINFO 8
struct vn_dns_redirect {
    uint8_t ip[4];
    uint16_t port;  // 0 = 規則なし
};
struct net_ns {
    unsigned long magic;
    int lock, next_idx;
    unsigned int gen, seq_mac, next_id, next_port;
    char name[48];                    // 置き場のフォルダの名前 ("ns-" の後)
    struct vn_if ifs[VN_MAXIF];
    struct vn_addr addrs[VN_MAXADDR];
    struct vn_rt rts[VN_MAXRT];
    struct vn_sock socks[VN_MAXSOCK];
    struct vn_dns_redirect dns_redirects[2];  // TCP・UDP の順。既存の共有表の末尾に追加
};
_Static_assert(sizeof(struct net_ns) <= VN_MAP, "net の表が大きすぎる");

// 今の net の名前空間の表。本物と同じくスレッドごと (1.0.313): 主スレッドでないスレッドが名前空間を変えたら、そのスレッドだけの
// 組 (g_nsov: 表の写し・fd・inode) を作り、そのスレッドの g_net・g_net_ino・NS_NET_FD はそれを指す。ほかのスレッドとプロセス
// (g_net_p・fd 957) はそのまま。組の無いスレッドは今までどおりプロセスのもの。組があるときだけ gettid で探す
// (1.0.297〜1.0.312 はプロセスごとで、Go・netavark のスレッドが中に入っている間、ほかのスレッドからも中に見えた:
//  netavark が中で aardvark-dns を起こして bind できない・別の名前空間と言われた)
static struct net_ns *g_net_p;        // 0 = 最初の (Android の) 名前空間
static unsigned long g_net_ino_p;
// 今の名前空間の alive のホストのパス (1.1.32): プログラムが fd 957 を閉じても、exec の前に開き直せるように
// (runc 1.5 の init は exec の前に /proc/self/fd の 3 番以上を 1 つずつ close する。作り直すと空の名前空間になって eth0 が消えた)
static char g_net_path[Z2P_MAX];
// ⚠ 64 組 (1.1.12)。8 組だった 1.1.11 までは、dockerd がコンテナを続けて起こして 9 つ目のスレッドが同時に中に入ると溢れ、
//   プロセスの表 (g_net_p) を付け替えて古い写しを外し、読んでいたほかのスレッドが SIGSEGV (docker run の 67・145・178 回目)
#define NS_THR_MAX 64
// tp: そのスレッドの TLS (tpidr_el0)。fork の子で、fork を呼んだスレッドの組を見分ける (下の vnet_fork_fix)
static struct {
    int tid, socket_filter;
    long fd;
    struct net_ns *net;
    unsigned long ino, tp;
} g_nsov[NS_THR_MAX];  // fd: 表 (最初の名前空間なら /dev/null)
static int g_nsov_n, g_nsthr_lock, g_nsov_pid;  // g_nsov_pid: 組を作ったプロセス (fork の子では違う)
static inline unsigned long vnet_tp(void) { return z2arch_tp(); }  // aarch64: tpidr_el0・x86_64: fs のベース (z2arch.h)
static int vm_shared_with_parent(void);
static int vnet_fork_fix(int pid, int tid);
static void netns_slot_free(int i);
static int vnet_ov(void) {  // このスレッドの組の番号 (無ければ -1)
    if (!__atomic_load_n(&g_nsov_n, __ATOMIC_ACQUIRE)) return -1;
    int tid = (int)z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0);
    for (int i = 0; i < NS_THR_MAX; i++)
        if (__atomic_load_n(&g_nsov[i].tid, __ATOMIC_ACQUIRE) == tid) {
            if (!g_nsov[i].tp || g_nsov[i].tp == vnet_tp()) return i;
            netns_slot_free(i);  // 同じ番号の、終わったスレッドの組 (exit は捕まえない・z2path.h の g_z2pov の ⚠)
        }
    int pid = (int)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
    if (pid != __atomic_load_n(&g_nsov_pid, __ATOMIC_ACQUIRE) && tid == pid) return vnet_fork_fix(pid, tid);
    return -1;
}
// 答えを作る間だけの一時的な付け替え (1.1.2): そのスレッドだけに効く (tid ごとの組)。1.1.1 までは g_net (プロセスの値) を
// 書き換えていたので、付け替えている間にほかのスレッドがその表を自分の名前空間と見て、戻した瞬間に途中で 0 を読んで落ちた
// (curl の名前引きの 2 つのスレッドが同時に connect → vnet_host_connect。pacman -Syu が SIGSEGV)。入れ子は前の値を返して戻す
#define NTMP_MAX 64
#define VN_TMP_NEW ((void *)1)   // 組を新しく取った (戻すときに手放す)
#define VN_TMP_FULL ((void *)2)  // 組が足りない (付け替えない)
static struct { int tid; struct net_ns *net; } g_ntmp[NTMP_MAX];
static int g_ntmp_n;
static int vnet_tmp_i(int tid) {
    for (int i = 0; i < NTMP_MAX; i++) if (__atomic_load_n(&g_ntmp[i].tid, __ATOMIC_ACQUIRE) == tid) return i;
    return -1;
}
static struct net_ns **vnet_netp(void) {
    if (__atomic_load_n(&g_ntmp_n, __ATOMIC_ACQUIRE)) {
        int t = vnet_tmp_i((int)z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0));
        if (t >= 0) return &g_ntmp[t].net;
    }
    int i = vnet_ov(); return i < 0 ? &g_net_p : &g_nsov[i].net;
}
static void *vnet_tmp_push(struct net_ns *n) {  // このスレッドの g_net を n にする。戻り値を vnet_tmp_pop に渡す
    int tid = (int)z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0);
    int i = __atomic_load_n(&g_ntmp_n, __ATOMIC_ACQUIRE) ? vnet_tmp_i(tid) : -1;
    if (i >= 0) { void *old = g_ntmp[i].net; g_ntmp[i].net = n; return old; }
    for (i = 0; i < NTMP_MAX; i++) {
        int z = 0;
        if (__atomic_compare_exchange_n(&g_ntmp[i].tid, &z, tid, 0, __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE)) {
            g_ntmp[i].net = n;
            __atomic_add_fetch(&g_ntmp_n, 1, __ATOMIC_ACQ_REL);
            return VN_TMP_NEW;
        }
    }
    return VN_TMP_FULL;
}
static void vnet_tmp_pop(void *t) {
    if (t == VN_TMP_FULL) return;
    int i = vnet_tmp_i((int)z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0));
    if (i < 0) return;
    if (t != VN_TMP_NEW) { g_ntmp[i].net = (struct net_ns *)t; return; }
    g_ntmp[i].net = 0;
    __atomic_sub_fetch(&g_ntmp_n, 1, __ATOMIC_ACQ_REL);
    __atomic_store_n(&g_ntmp[i].tid, 0, __ATOMIC_RELEASE);
}
static unsigned long *vnet_inop(void) { int i = vnet_ov(); return i < 0 ? &g_net_ino_p : &g_nsov[i].ino; }
static long vnet_fdn(void) { int i = vnet_ov(); return i < 0 ? NS_NET_FD_P : g_nsov[i].fd; }
#define g_net (*vnet_netp())
#define g_net_ino (*vnet_inop())
#define NS_NET_FD (vnet_fdn())
static void vnet_devnull_onto(long fd) {  // fd の番号を /dev/null で埋めておく (組の fd の番号を手放さない)
    long d = z2_raw_svc(SYS_openat, AT_FDCWD, (long)"/dev/null", O_RDONLY | O_CLOEXEC, 0, 0, 0);
    if (d < 0) return;
    z2_raw_svc(SYS_dup3, d, fd, O_CLOEXEC, 0, 0, 0);
    z2_raw_svc(SYS_close, d, 0, 0, 0, 0, 0);
}
// g_net_carry (z2k.c): 起動し直し: "N" で NS_NET_FD を受け取った

static void net_lock(void) { ns_lock(&g_net->lock); }
static void net_unlock(void) { ns_unlock(&g_net->lock); }

// 名前空間を移るときの古い写しの片付け (1.1.12): munmap せず、同じ番地に空の匿名のメモリを重ねてファイルを手放す
// (vn_nsc_drop と同じ)。ほかのスレッドが途中で読んでいても落ちずに空の表を読むだけ。番地は使い回さない
static void vn_retire(struct net_ns *t) {
    if (t) z2_raw_svc(SYS_mmap, (long)t, VN_MAP, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_FIXED, -1, 0);
}
static int netns_map(long fd) {
    unsigned long st[Z2ST_WORDS];
    if (z2_raw_svc(SYS_fstat, fd, (long)st, 0, 0, 0, 0) < 0 || (unsigned long)((long *)st)[6] < sizeof(struct net_ns)) return -1;
    long a = z2_raw_svc(SYS_mmap, 0, VN_MAP, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (a < 0 && a > -4096) return -1;
    struct net_ns *n = (struct net_ns *)a;
    if (n->magic != NS_NET_MAGIC) { z2_raw_svc(SYS_munmap, a, VN_MAP, 0, 0, 0, 0); return -1; }
    vn_retire(g_net);
    g_net = n;
    g_net_ino = st[1];
    char lk[40];
    size_t lo = put_str_raw(lk, "/proc/self/fd/");
    lo += put_dec(lk + lo, (unsigned long)fd);
    lk[lo] = 0;
    long pl = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)lk, (long)g_net_path, sizeof(g_net_path) - 1, 0, 0);
    g_net_path[pl > 0 && g_net_path[0] == '/' ? pl : 0] = 0;
    return 0;
}
static void vn_mac(struct net_ns *n, uint8_t *mac) {  // 手元で決めた MAC (02: = 手元で割り当てたもの)
    unsigned int v = ++n->seq_mac * 2654435761u ^ (unsigned int)(unsigned long)n;
    mac[0] = 0x02; mac[1] = 0x5a; mac[2] = (uint8_t)(v >> 24); mac[3] = (uint8_t)(v >> 16); mac[4] = (uint8_t)(v >> 8); mac[5] = (uint8_t)v;
}
static struct vn_if *vn_if_new(struct net_ns *n, const char *name, const char *kind) {
    for (int i = 0; i < VN_MAXIF; i++) {
        struct vn_if *f = &n->ifs[i];
        if (f->used) continue;
        memset(f, 0, sizeof(*f));
        f->used = 1; f->idx = ++n->next_idx;
        size_t l = strlen(name); if (l > 15) l = 15;
        memcpy(f->name, name, l); f->name[l] = 0;
        l = strlen(kind); if (l > 15) l = 15;
        memcpy(f->kind, kind, l); f->kind[l] = 0;
        f->mtu = 1500; f->type = 1 /* ARPHRD_ETHER */;
        f->flags = 0x2 /* BROADCAST */ | 0x1000 /* MULTICAST */;
        vn_mac(n, f->mac);
        return f;
    }
    return 0;
}

// 自分の表 (fd 957) があれば、その本物の場所から求める。コンテナの中は mount の名前空間が別で /dev/shm も
// 差し替わる (crun が重ねる) ので、/dev/shm から求めるとほかの表 (host・ほかの名前空間) が見つからない (1.0.300)
static long net_base(char *base) {  // .z2k-net のホストのパス
    char g[Z2P_MAX];
    if (g_net) {
        char fp[40];
        size_t fo = put_str_raw(fp, "/proc/self/fd/");
        fo += put_dec(fp + fo, (unsigned long)NS_NET_FD);  // スレッドの組なら組の fd (1.0.313)
        fp[fo] = 0;
        long n = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)fp, (long)g, sizeof(g) - 1, 0, 0);
        if (n > 0) {
            g[n] = 0;
            const char *p = 0;
            for (const char *q = g; *q; q++) if (!memcmp(q, "/.z2k-net/ns-", 13)) p = q;
            if (p && (size_t)(p - g) + 80 < Z2P_MAX) { size_t bl = (size_t)(p - g); memcpy(base, g, bl); memcpy(base + bl, "/.z2k-net", 10); return 0; }
        }
    }
    long e = to_host("/dev/shm", 1, g);
    if (e < 0) return e;
    size_t bl = strlen(g);
    if (bl + 80 > Z2P_MAX) return -ENAMETOOLONG;
    memcpy(base, g, bl); memcpy(base + bl, "/.z2k-net", 10);
    return 0;
}
static long vs_filter(void);
// 新しい net の名前空間を作って入る。中は止まった lo だけ (本物と同じ)
static void netns_thread_note(void);
static long netns_new(void) {
    char base[Z2P_MAX], path[Z2P_MAX], nm[48];
    long e = net_base(base);
    if (e >= 0) netns_thread_note();  // 主スレッドでなければ変える前を取っておく (下の g_nsthr)
    if (e < 0) return -EPERM;  // rootfs を使わないときは作れない
    size_t bl = strlen(base);
    z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)base, 0700, 0, 0, 0);
    ipcns_gc(base);
    struct { long s, ns; } ts = { 0, 0 };
    z2_raw_svc(SYS_clock_gettime, 1 /* CLOCK_MONOTONIC */, (long)&ts, 0, 0, 0, 0);
    size_t k = put_dec(nm, (unsigned long)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0));
    nm[k++] = '-';
    k += put_dec(nm + k, ((unsigned long)ts.s * 1000000000ul + (unsigned long)ts.ns) % 1000000000000ul);
    nm[k] = 0;
    memcpy(path, base, bl); memcpy(path + bl, "/ns-", 4); memcpy(path + bl + 4, nm, k + 1);
    if ((e = z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)path, 0700, 0, 0, 0)) < 0) return e;
    size_t pl = strlen(path);
    memcpy(path + pl, "/alive", 7);
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)path, O_RDWR | O_CREAT, 0600, 0, 0);  // CLOEXEC なし (exec で引き継ぐ)
    if (fd < 0) return fd;
    z2_raw_svc(SYS_flock, fd, 1 /* LOCK_SH */, 0, 0, 0, 0);
    e = z2_raw_svc(SYS_ftruncate, fd, VN_MAP, 0, 0, 0, 0);
    long a = e < 0 ? e : z2_raw_svc(SYS_mmap, 0, VN_MAP, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (a < 0 && a > -4096) { z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); return a; }
    struct net_ns *n = (struct net_ns *)a;
    memcpy(n->name, nm, k + 1);
    n->next_port = 32768;
    struct vn_if *lo = vn_if_new(n, "lo", "");
    lo->type = 772 /* ARPHRD_LOOPBACK */; lo->mtu = 65536; lo->flags = 0x8 /* LOOPBACK */;
    memset(lo->mac, 0, 6);
    n->magic = NS_NET_MAGIC;
    if (fd != NS_NET_FD) {
        e = z2_raw_svc(SYS_dup3, fd, NS_NET_FD, 0, 0, 0, 0);
        z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
        if (e < 0) { z2_raw_svc(SYS_munmap, a, VN_MAP, 0, 0, 0, 0); return e; }
    }
    vn_retire(g_net);
    unsigned long st[Z2ST_WORDS];
    g_net_ino = z2_raw_svc(SYS_fstat, NS_NET_FD, (long)st, 0, 0, 0, 0) == 0 ? st[1] : 0;
    g_net = n;
    memcpy(g_net_path, path, strlen(path) + 1);
    return vs_filter();
}
// 最初の名前空間へ戻る (setns で最初の名前空間の印へ入ったとき)
static void netns_leave(void) {
    if (!g_net) return;
    struct net_ns *old = g_net;
    g_net = 0; g_net_ino = 0; g_net_path[0] = 0;
    vn_retire(old);
    int i = vnet_ov();
    if (i >= 0) vnet_devnull_onto(g_nsov[i].fd);  // スレッドの組: 番号は残す
    else z2_raw_svc(SYS_close, NS_NET_FD_P, 0, 0, 0, 0, 0);
}
// 主スレッドでないスレッドが名前空間を変える前に、そのスレッドの組を作る (上の g_nsov)。組には今のプロセスの名前空間を写し、
// この後の変更 (netns_new・ns_join・netns_leave) は組に効く。スレッドの exit は捕まえず (1.1.15・z2path.h の g_z2pov の ⚠)、居なくなった
// スレッドの組はここで片付け、同じ番号の別のスレッドとは TLS の番地 (tp) で見分ける (vnet_ov)。
// Go (containers/common の netns.NewNS) はスレッドで unshare して bind した後、戻さずにそのスレッドを捨てる
static int vnet_multi_thread(void) {  // スレッドが 2 つ以上 (/proc/self/task の中)
    long d = z2_raw_svc(SYS_openat, AT_FDCWD, (long)"/proc/self/task", O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
    if (d < 0) return 1;  // 分からなければスレッドごとに
    unsigned char de[1024];
    long n;
    int c = 0;
    while (c < 2 && (n = z2_raw_svc(SYS_getdents64, d, (long)de, sizeof(de), 0, 0, 0)) > 0)
        for (long o = 0; o < n && c < 2;) { const char *dn = (const char *)(de + o + 19); o += *(unsigned short *)(de + o + 16); if (dn[0] != '.') c++; }
    z2_raw_svc(SYS_close, d, 0, 0, 0, 0, 0);
    return c >= 2;
}
// 主スレッドも、ほかにスレッドがあれば組を作る (1.0.330。本物は主スレッドでもスレッドごと。Go は主スレッド (M0) で
// netns.NewNS することがあり、プロセスごと付け替わっている間にほかのスレッドが起こした netavark がコンテナの名前空間で
// bridge・veth を作った = コンテナの中に podman0 が見えて eth0 が引けない)。1 つだけなら今までどおりプロセスごと (同じ結果)
static void netns_thread_note(void) {
    long tid = z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0);
    if (vnet_ov() >= 0) return;
    if (tid == z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0) && !vnet_multi_thread()) return;
    ns_lock(&g_nsthr_lock);
    for (int i = 0; i < NS_THR_MAX; i++) {  // 居なくなったスレッドの組 (tkill(番号, 0) が ESRCH)
        int t = __atomic_load_n(&g_nsov[i].tid, __ATOMIC_ACQUIRE);
        if (t > 0 && z2_raw_svc(SYS_tkill, t, 0, 0, 0, 0, 0) == -ESRCH) netns_slot_free(i);
    }
    int fi = -1;
    for (int i = 0; i < NS_THR_MAX && fi < 0; i++) if (!g_nsov[i].tid) fi = i;
    if (fi < 0) { ns_unlock(&g_nsthr_lock); return; }  // ⚠ 溢れたら今までどおりプロセスごと
    long fd;
    if (g_net_p) fd = z2_raw_svc(SYS_fcntl, NS_NET_FD_P, 1030 /* F_DUPFD_CLOEXEC */, 900, 0, 0, 0);
    else {
        long d = z2_raw_svc(SYS_openat, AT_FDCWD, (long)"/dev/null", O_RDONLY | O_CLOEXEC, 0, 0, 0);
        fd = d < 0 ? d : z2_raw_svc(SYS_fcntl, d, 1030, 900, 0, 0, 0);
        if (d >= 0) z2_raw_svc(SYS_close, d, 0, 0, 0, 0, 0);
    }
    if (fd < 0) { ns_unlock(&g_nsthr_lock); return; }
    struct net_ns *n = 0;
    if (g_net_p) {
        long a = z2_raw_svc(SYS_mmap, 0, VN_MAP, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
        if (a < 0 && a > -4096) { z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); ns_unlock(&g_nsthr_lock); return; }
        n = (struct net_ns *)a;
    }
    g_nsov[fi].fd = fd; g_nsov[fi].net = n; g_nsov[fi].ino = g_net_ino_p; g_nsov[fi].tp = vnet_tp();
    g_nsov[fi].socket_filter = 0;
    __atomic_store_n(&g_nsov_pid, (int)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0), __ATOMIC_RELEASE);
    __atomic_store_n(&g_nsov[fi].tid, (int)tid, __ATOMIC_RELEASE);
    __atomic_add_fetch(&g_nsov_n, 1, __ATOMIC_ACQ_REL);
    ns_unlock(&g_nsthr_lock);
}
// fork の子 (1.1.1): 組は親のスレッドのもの (番号が親のスレッド)。本物では子は fork を呼んだスレッドの名前空間を受け継ぎ、子の
// スレッドはみなそこから生まれるので、その組をプロセスの名前空間 (g_net_p・fd 957) にして、組を全部消す。fork を呼んだスレッドは子の
// 主スレッドになり TLS (tpidr_el0) もそのままなので、主スレッドから呼ばれたときに tp で見分ける (1.0.330〜1.1.0 は組が見つからず、
// 子はプロセスの名前空間に戻った)。tp が 0 か同じ tp の組が 2 つ以上なら分からないのでプロセスのまま。vfork の子 (親とメモリを共有)
// は親の表なので触らない (netns_carry_out が vfork を呼んだスレッドの組を探す)。前のプロセスの名前空間の写しは外さない (§1.0.337 と同じく、
// 読んでいる途中のスレッドがあり得る。fork の子ごとに 1 つ)
static int vnet_fork_fix(int pid, int tid) {
    (void)tid;
    if (vm_shared_with_parent()) return -1;
    ns_lock(&g_nsthr_lock);
    if (__atomic_load_n(&g_nsov_pid, __ATOMIC_ACQUIRE) == pid) { ns_unlock(&g_nsthr_lock); return -1; }
    unsigned long tp = vnet_tp();
    int hit = -1, many = 0;
    for (int i = 0; tp && i < NS_THR_MAX; i++)
        if (__atomic_load_n(&g_nsov[i].tid, __ATOMIC_ACQUIRE) && g_nsov[i].tp == tp) { if (hit >= 0) many = 1; hit = i; }
    if (many) hit = -1;
    if (hit >= 0) {
        if (g_nsov[hit].net) {
            if (z2_raw_svc(SYS_dup3, g_nsov[hit].fd, NS_NET_FD_P, 0, 0, 0, 0) >= 0) { g_net_p = g_nsov[hit].net; g_net_ino_p = g_nsov[hit].ino; g_nsov[hit].net = 0; }
        } else {  // 最初の (Android の) 名前空間
            z2_raw_svc(SYS_close, NS_NET_FD_P, 0, 0, 0, 0, 0);
            g_net_p = 0; g_net_ino_p = 0;
        }
    }
    for (int i = 0; i < NS_THR_MAX; i++) {
        if (!__atomic_load_n(&g_nsov[i].tid, __ATOMIC_ACQUIRE)) continue;
        // ⚠ 写しは munmap しない (1.1.12): vfork の子を普通の fork の子と見誤ると、親とメモリを共有しているので親の写しが外れる
        //   (1.1.11 までの vm_shared_with_parent の取り合いで dockerd が SIGSEGV)。普通の fork の子でも残るのは触った頁の分だけ
        z2_raw_svc(SYS_close, g_nsov[i].fd, 0, 0, 0, 0, 0);
        g_nsov[i].net = 0;
        __atomic_store_n(&g_nsov[i].tid, 0, __ATOMIC_RELEASE);
    }
    __atomic_store_n(&g_nsov_n, 0, __ATOMIC_RELEASE);
    __atomic_store_n(&g_nsov_pid, pid, __ATOMIC_RELEASE);
    ns_unlock(&g_nsthr_lock);
    return -1;
}
static void netns_leave(void);
// スレッドの exit (z2k.c): そのスレッドの組を消す (プロセスの名前空間はもともと変わっていない)。exit そのものは本物を呼ぶ
static void netns_slot_free(int i) {
    struct net_ns *old = g_nsov[i].net;
    z2_raw_svc(SYS_close, g_nsov[i].fd, 0, 0, 0, 0, 0);
    g_nsov[i].net = 0;
    __atomic_store_n(&g_nsov[i].tid, 0, __ATOMIC_RELEASE);
    __atomic_sub_fetch(&g_nsov_n, 1, __ATOMIC_ACQ_REL);
    vn_retire(old);
}
static void netns_thread_exit(void) {
    int i = vnet_ov();
    if (i < 0) return;
    struct net_ns *old = g_nsov[i].net;
    z2_raw_svc(SYS_close, g_nsov[i].fd, 0, 0, 0, 0, 0);
    g_nsov[i].net = 0;
    __atomic_store_n(&g_nsov[i].tid, 0, __ATOMIC_RELEASE);
    __atomic_sub_fetch(&g_nsov_n, 1, __ATOMIC_ACQ_REL);
    vn_retire(old);  // 1.1.12: munmap しない (上の vn_retire)
}
static int g_vs_filter;  // 名前空間の中のソケットのフィルタを入れた (fork・exec を越えて残る)
static void netns_carry_in(void) {
    if (!g_net_carry) return;
    g_vs_filter = 1;
    if (netns_map(NS_NET_FD) < 0) g_net = 0;
}
// 親の、vfork (clone の CLONE_VFORK) の中で止まっているスレッドの番号 (/proc/<親>/task/*/syscall。無ければ 0)
static long vfork_parent_tid(void) {
    long pp = z2_raw_svc(SYS_getppid, 0, 0, 0, 0, 0, 0);
    char p[64], b[128];
    size_t o = put_str_raw(p, "/proc/");
    o += put_dec(p + o, (unsigned long)pp);
    size_t base = o + put_str_raw(p + o, "/task");
    long d = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
    if (d < 0) return 0;
    unsigned char de[2048];
    long n, found = 0;
    while (!found && (n = z2_raw_svc(SYS_getdents64, d, (long)de, sizeof(de), 0, 0, 0)) > 0) {
        for (long q = 0; q < n && !found;) {
            const char *dn = (const char *)(de + q + 19);
            q += *(unsigned short *)(de + q + 16);
            if (dn[0] < '1' || dn[0] > '9' || strlen(dn) > 10) continue;
            size_t k = base;
            p[k++] = '/'; k += put_str_raw(p + k, dn); put_str_raw(p + k, "/syscall");
            long f = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDONLY | O_CLOEXEC, 0, 0, 0);
            p[base] = 0;
            if (f < 0) continue;
            long r = z2_raw_svc(SYS_read, f, (long)b, sizeof(b) - 1, 0, 0, 0);
            z2_raw_svc(SYS_close, f, 0, 0, 0, 0, 0);
            if (r <= 4) continue;
            b[r] = 0;
            // 先頭は 10 進の番号。clone の番号は CPU で違う (aarch64 220・x86_64 56)。1.2.215 までは 220 だけを見ていたので、
            // x86_64 ではスレッドが入った名前空間が子に渡らず、dockerd の iptables が外の名前空間に規則を入れていた
            long sn = 0;
            const char *c = b;
            for (; *c >= '0' && *c <= '9'; c++) sn = sn * 10 + (*c - '0');
#ifdef SYS_vfork
            if (sn == SYS_vfork) {  // 引数が無い (z2k が捕まえない端末)
                for (const char *t = dn; *t >= '0' && *t <= '9'; t++) found = found * 10 + (*t - '0');
                continue;
            }
#endif
            if (sn != SYS_clone || !startswith(c, " 0x")) continue;  // clone (第 1 引数がフラグ)
            unsigned long fl = 0;
            for (c += 3; (*c >= '0' && *c <= '9') || (*c >= 'a' && *c <= 'f'); c++) fl = (fl << 4) | (unsigned long)(*c <= '9' ? *c - '0' : *c - 'a' + 10);
            if (!(fl & 0x4000 /* CLONE_VFORK */)) continue;
            long v = 0;
            for (const char *c = dn; *c >= '0' && *c <= '9'; c++) v = v * 10 + (*c - '0');
            found = v;
        }
    }
    z2_raw_svc(SYS_close, d, 0, 0, 0, 0, 0);
    return found;
}
// exec の前: NS_NET_FD が今の名前空間のままか。閉じられていたら作り直す (中身は空に戻る)
static int netns_carry_out(void) {
    // 名前空間を変えたスレッドの exec: そのスレッドの名前空間を fd 957 で渡す (本物と同じ)。ほかのスレッドから起こした子は
    // 組が無いのでプロセスの名前空間のまま (1.0.310 の特別扱いは要らなくなった)
    int ov = vnet_ov();
    // vfork の子 (親とメモリを共有): 本物と同じく vfork を呼んだスレッドの名前空間を受け継ぐ (1.0.330)。そのスレッドの組を探す
    if (ov < 0 && __atomic_load_n(&g_nsov_n, __ATOMIC_ACQUIRE) && vm_shared_with_parent()) {
        // vfork の子の TLS は呼んだスレッドと同じなので、tp で見分ける (1.2.216)。/proc で「vfork の中のスレッド」を探すのは、
        // 複数のスレッドが同時に子を起こすと別のスレッドに当たり、眠りにつく前の親は「running」で見つからなかった。
        // 終わったスレッドの組は、TLS の番地を次のスレッドが使い回すので除く
        unsigned long tp = vnet_tp();
        int many = 0;
        for (int i = 0; tp && i < NS_THR_MAX; i++) {
            int t = __atomic_load_n(&g_nsov[i].tid, __ATOMIC_ACQUIRE);
            if (t <= 0 || g_nsov[i].tp != tp || z2_raw_svc(SYS_tkill, t, 0, 0, 0, 0, 0) == -ESRCH) continue;
            if (ov >= 0) many = 1;
            ov = i;
        }
        if (!tp || many) {  // TLS では決められない: /proc から探す
            long vt = vfork_parent_tid();
            ov = -1;
            for (int i = 0; vt > 0 && i < NS_THR_MAX; i++) if (__atomic_load_n(&g_nsov[i].tid, __ATOMIC_ACQUIRE) == (int)vt) { ov = i; break; }
        }
    }
    if (ov >= 0) {
        if (!g_nsov[ov].net) { z2_raw_svc(SYS_close, NS_NET_FD_P, 0, 0, 0, 0, 0); return 0; }
        return z2_raw_svc(SYS_dup3, g_nsov[ov].fd, NS_NET_FD_P, 0, 0, 0, 0) >= 0;
    }
    if (!g_net) return 0;
    unsigned long st[Z2ST_WORDS];
    if (z2_raw_svc(SYS_fstat, NS_NET_FD, (long)st, 0, 0, 0, 0) == 0 && st[1] == g_net_ino) return carry_keep(NS_NET_FD);
    if (g_net_path[0]) {  // 閉じられていた: 覚えたパスから開き直す (mount・IPC と同じ)。同じ名前空間のままか inode で確かめる
        long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)g_net_path, O_RDWR, 0, 0, 0);
        if (fd >= 0) {
            if (z2_raw_svc(SYS_fstat, fd, (long)st, 0, 0, 0, 0) == 0 && st[1] == g_net_ino) {
                z2_raw_svc(SYS_flock, fd, 1 /* LOCK_SH */, 0, 0, 0, 0);
                if (fd != NS_NET_FD) { z2_raw_svc(SYS_dup3, fd, NS_NET_FD, 0, 0, 0, 0); z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); }
                return 1;
            }
            z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
        }
    }
    return netns_new() == 0;
}

// netlink のソケットを作った名前空間 (z2k.c の g_nl[].ns)
static void vnet_ns_name(char *out) {
    if (!g_net) { out[0] = 0; return; }
    size_t n = strlen(g_net->name);
    if (n > 47) n = 47;
    memcpy(out, g_net->name, n); out[n] = 0;
}
static struct net_ns *vn_ns_get(const char *name);
static void *vnet_ns_swap(const char *name) {  // このスレッドだけ (vnet_tmp_push)
    struct net_ns *cur = g_net, *n = cur;
    if (!name[0]) n = 0;
    else if (!cur || !streq(cur->name, name)) n = vn_ns_get(name);  // ⚠ 無くなった名前空間なら最初の名前空間として答える
    return vnet_tmp_push(n);
}
static void vnet_ns_restore(void *old) { vnet_tmp_pop(old); }

// ---- ほかの名前空間の表 (§vnet N3) ----
static struct vn_if *vn_if_by_idx_t(struct net_ns *N, int idx);
// 名前で開いて写す (プロセスの中で NSC_MAX まで覚える)。閉じた名前空間の写しも消えずに残る (読むだけなら害は無い)
// ⚠ 溢れると古いものを外す (munmap)。外した写しを呼び手がまだ持っていると、その番地に別の表が写って読み違える
//   (bridge に死んだ口が並ぶと 1 回の経路探しで 8 つを超え、host の表を外して 10.88.0.1 がホストと分からず本物の外へ出た)。
//   host の表は vn_host の写し (外さない) を使い、覚える数も増やした
#define NSC_MAX 32
static struct { char name[48]; struct net_ns *t; } g_nsc[NSC_MAX];
static void vn_nsc_drop(struct net_ns *t) {
    if (t == g_net_p) return;
    for (int i = 0; i < NS_THR_MAX; i++) if (__atomic_load_n(&g_nsov[i].tid, __ATOMIC_ACQUIRE) && g_nsov[i].net == t) return;
    z2_raw_svc(SYS_mmap, (long)t, VN_MAP, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_FIXED, -1, 0);
}
static struct net_ns *vn_host(int create);
static struct net_ns *vn_ns_get(const char *name) {
    if (!name || !name[0] || streq(name, "-")) return 0;
    if (g_net && streq(name, g_net->name)) return g_net;
    if (streq(name, VN_HOST)) return vn_host(0);
    for (int k = 0; k < NSC_MAX; k++) if (g_nsc[k].t && streq(g_nsc[k].name, name)) return g_nsc[k].t;
    char base[Z2P_MAX];
    if (net_base(base) < 0) return 0;
    size_t bl = strlen(base), nl = strlen(name);
    if (bl + nl + 16 > sizeof(base)) return 0;
    memcpy(base + bl, "/ns-", 4); memcpy(base + bl + 4, name, nl); memcpy(base + bl + 4 + nl, "/alive", 7);
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)base, O_RDWR | O_CLOEXEC, 0, 0, 0);
    if (fd < 0) return 0;
    long a = z2_raw_svc(SYS_mmap, 0, VN_MAP, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    if (a < 0 && a > -4096) return 0;
    struct net_ns *t = (struct net_ns *)a;
    if (t->magic != NS_NET_MAGIC || !streq(t->name, name)) { z2_raw_svc(SYS_munmap, a, VN_MAP, 0, 0, 0, 0); return 0; }
    static int slot;
    int k = slot++ % NSC_MAX;
    // 追い出した写しは munmap しない (1.0.337): ほかのスレッドの g_net・処理の途中の手元の変数がまだ指していることがある
    // (dockerd はコンテナごとに名前空間を作り、33 個目で一番古い写しを外した瞬間に、それを読んでいたスレッドが SIGSEGV)。
    // 1.1.1: 同じ番地に空の (匿名の) メモリを MAP_FIXED で重ねて、表のファイルを手放す (消えた名前空間のファイルも残らない)。
    // 読んでいる途中のスレッドは空の表 (magic 0・口 0 個) を読むだけで落ちない。番地はほかの表に使い回さない (読み違えの元)。
    // 名前空間として今使っている写し (プロセス・スレッドの組の g_net) は外さない
    if (g_nsc[k].t) vn_nsc_drop(g_nsc[k].t);
    memcpy(g_nsc[k].name, name, nl + 1); g_nsc[k].t = t;
    return t;
}
// ---- 最初の名前空間に重ねる表 "host" (§vnet N4) ----
// 本物の Android の表は書き換えられない (bridge・veth を作れない)。最初の名前空間で作ったもの (と、そこへ動いてきた veth の片方)
// だけを持つ表を重ね、netlink の一覧は本物 + この表で答える (z2k.c の nl_process1)。番号は 10000 から (本物と重ならない)。
// 片付けない (本物でも bridge は消すまで残る)。この表を通る行き先は外 (本物のネットワーク) へ出る (vn_route_out_t・vs_dest3)
static struct net_ns *g_vhost;
static struct net_ns *vn_host(int create) {
    if (g_vhost) return g_vhost;
    char base[Z2P_MAX];
    if (net_base(base) < 0) return 0;
    size_t bl = strlen(base);
    if (bl + 24 > sizeof(base)) return 0;
    if (create) z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)base, 0700, 0, 0, 0);
    memcpy(base + bl, "/ns-" VN_HOST, 9);
    if (create) z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)base, 0700, 0, 0, 0);
    memcpy(base + bl + 8, "/alive", 7);
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)base, O_RDWR | O_CLOEXEC | (create ? O_CREAT : 0), 0600, 0, 0);
    if (fd < 0) return 0;
    z2_raw_svc(SYS_flock, fd, 2 /* LOCK_EX */, 0, 0, 0, 0);  // 作るのは 1 人だけ
    unsigned long st[Z2ST_WORDS];
    long a = -1;
    if (z2_raw_svc(SYS_fstat, fd, (long)st, 0, 0, 0, 0) == 0 &&
        ((unsigned long)((long *)st)[6] >= sizeof(struct net_ns) || (create && z2_raw_svc(SYS_ftruncate, fd, VN_MAP, 0, 0, 0, 0) == 0)))
        a = z2_raw_svc(SYS_mmap, 0, VN_MAP, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    struct net_ns *n = (a < 0 && a > -4096) || a == -1 ? 0 : (struct net_ns *)a;
    if (n && n->magic != NS_NET_MAGIC) {
        if (!create) { z2_raw_svc(SYS_munmap, a, VN_MAP, 0, 0, 0, 0); n = 0; }
        else { memcpy(n->name, VN_HOST, sizeof(VN_HOST)); n->next_idx = 9999; n->next_port = 32768; n->magic = NS_NET_MAGIC; }
    }
    z2_raw_svc(SYS_flock, fd, 8 /* LOCK_UN */, 0, 0, 0, 0);
    z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    g_vhost = n;
    return n;
}
static int vn_is_host(const struct net_ns *N) { return N && streq(N->name, VN_HOST); }
static int vnet_cur_init(void) { return !g_net; }  // 今の表が最初の名前空間 (z2k.c の netlink から)
// リンクの答え (…/.z2k-net/ns-<名前>/alive) から名前空間の名前。z2k の net の名前空間でなければ "-" (最初の名前空間)
static void vn_ns_of_link(const char *l, char *out) {
    out[0] = '-'; out[1] = 0;
    const char *p = 0;
    for (const char *q = l; *q; q++) if (!memcmp(q, "/.z2k-net/ns-", 13)) p = q + 13;
    if (!p) return;
    const char *e = p;
    while (*e && *e != '/') e++;
    if (!streq(e, "/alive") || e - p >= 48 || e == p) return;
    memcpy(out, p, (size_t)(e - p)); out[e - p] = 0;
}
static long vn_ns_of_pid(long v, char *out) {  // IFLA_NET_NS_PID
    long real = v;
    if (g_pid.t && (real = pid_r_of(v)) < 0) return -ESRCH;
    if (z2_raw_svc(SYS_kill, real, 0, 0, 0, 0, 0) == -ESRCH) return -ESRCH;
    char p[48], l[Z2P_MAX];
    size_t o = put_str_raw(p, "/proc/");
    o += put_dec(p + o, (unsigned long)real);
    put_str_raw(p + o, "/fd/957");
    long n = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)p, (long)l, sizeof(l) - 1, 0, 0);
    if (n < 0) { out[0] = '-'; out[1] = 0; return 0; }
    l[n] = 0;
    vn_ns_of_link(l, out);
    return 0;
}
static long vn_ns_of_fd(long fd, char *out) {  // IFLA_NET_NS_FD (/proc/<pid>/ns/net・/run/netns/<名前> を開いたもの)
    char p[40], l[Z2P_MAX];
    size_t o = put_str_raw(p, "/proc/self/fd/");
    o += put_dec(p + o, (unsigned long)fd);
    p[o] = 0;
    long n = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)p, (long)l, sizeof(l) - 1, 0, 0);
    if (n < 0) return -EBADF;
    l[n] = 0;
    vn_ns_of_link(l, out);
    return 0;
}
// veth の相手 (と、その表)。最初の名前空間にいるときは 0 で *outside = 1
static struct vn_if *vn_peer_of(struct net_ns *N, const struct vn_if *f, struct net_ns **pt, int *outside) {
    *outside = 0; *pt = 0;
    if (!streq(f->kind, "veth")) return 0;
    if (streq(f->peer_ns, "-")) { *outside = 1; return 0; }
    struct net_ns *T = f->peer_ns[0] ? vn_ns_get(f->peer_ns) : N;
    if (!T || !f->peer) return 0;
    *pt = T;
    return vn_if_by_idx_t(T, f->peer);
}

// ---- netlink (NETLINK_ROUTE) を表から答える ----
static struct vn_if *vn_if_by_idx_t(struct net_ns *N, int idx) {
    for (int i = 0; i < VN_MAXIF; i++) if (N->ifs[i].used && N->ifs[i].idx == idx) return &N->ifs[i];
    return 0;
}
static struct vn_if *vn_if_by_idx(int idx) { return vn_if_by_idx_t(g_net, idx); }
static struct vn_if *vn_if_by_name_t(struct net_ns *N, const char *nm) {
    for (int i = 0; i < VN_MAXIF; i++) if (N->ifs[i].used && streq(N->ifs[i].name, nm)) return &N->ifs[i];
    return 0;
}
static struct vn_if *vn_if_by_name(const char *nm) { return vn_if_by_name_t(g_net, nm); }
static int vn_running_t(struct net_ns *N, const struct vn_if *f) {  // 繋がっている (RUNNING・LOWER_UP)
    if (!(f->flags & 1)) return 0;
    if (streq(f->kind, "veth")) {
        struct net_ns *T; int out;
        const struct vn_if *p = vn_peer_of(N, f, &T, &out);
        return out || (p && (p->flags & 1));  // 外への出口の相手は動いているものとする
    }
    return 1;
}
static int vn_running(const struct vn_if *f) { return vn_running_t(g_net, f); }
static int vn_addr_bytes(int family) { return family == 10 /* AF_INET6 */ ? 16 : 4; }

// 属性 (struct nlattr の並び) から type のものを探す。見つかれば値の先頭と長さ
static const unsigned char *vn_attr(const unsigned char *p, unsigned long len, uint16_t type, unsigned long *vl) {
    for (unsigned long a = 0; a + 4 <= len;) {
        const uint16_t *at = (const uint16_t *)(p + a);
        if (at[0] < 4 || a + at[0] > len) break;
        if ((at[1] & 0x3fff) == type) { *vl = at[0] - 4u; return p + a + 4; }
        a += NLM_ALIGN(at[0]);
    }
    return 0;
}

static unsigned long vn_link_msg(unsigned char *o, const struct vn_if *f, uint16_t mflags, uint32_t seq, uint32_t pid, uint16_t type) {
    uint32_t fl = f->flags;
    int run = vn_running(f);
    if (run) fl |= 0x40 /* RUNNING */ | 0x10000 /* LOWER_UP */;
    unsigned long n = nl_hdr(o, type, mflags, seq, pid);
    o[n] = 0; o[n + 1] = 0; *(uint16_t *)(o + n + 2) = f->type;
    *(int32_t *)(o + n + 4) = f->idx; *(uint32_t *)(o + n + 8) = fl; *(uint32_t *)(o + n + 12) = 0;
    n += 16;
    n += nl_attr(o + n, 3 /* IFLA_IFNAME */, f->name, strlen(f->name) + 1);
    n += nl_attr(o + n, 4 /* IFLA_MTU */, &f->mtu, 4);
    uint32_t qlen = 1000, grp = 0;
    n += nl_attr(o + n, 13 /* IFLA_TXQLEN */, &qlen, 4);
    unsigned char op = f->type == 772 ? (f->flags & 1 ? 0 /* UNKNOWN */ : 2 /* DOWN */) : run ? 6 /* UP */ : (f->flags & 1) ? 7 /* LOWERLAYERDOWN */ : 2, lm = 0;
    if (f->type == 772 && (f->flags & 1)) op = 0;
    n += nl_attr(o + n, 16 /* IFLA_OPERSTATE */, &op, 1);
    n += nl_attr(o + n, 17 /* IFLA_LINKMODE */, &lm, 1);
    n += nl_attr(o + n, 27 /* IFLA_GROUP */, &grp, 4);
    static const uint8_t bc[6] = { 0xff, 0xff, 0xff, 0xff, 0xff, 0xff };
    n += nl_attr(o + n, 1 /* IFLA_ADDRESS */, f->mac, 6);
    n += nl_attr(o + n, 2 /* IFLA_BROADCAST */, f->type == 772 ? f->mac : bc, 6);
    if (f->master) n += nl_attr(o + n, 10 /* IFLA_MASTER */, &f->master, 4);
    if (f->peer) n += nl_attr(o + n, 5 /* IFLA_LINK */, &f->peer, 4);
    if (f->peer_ns[0]) { int32_t nsid = 0; n += nl_attr(o + n, 37 /* IFLA_LINK_NETNSID */, &nsid, 4); }  // 相手は別の名前空間
    if (f->kind[0]) {  // IFLA_LINKINFO { IFLA_INFO_KIND }
        unsigned long st = n;
        n += 4;
        n += nl_attr(o + n, 1 /* IFLA_INFO_KIND */, f->kind, strlen(f->kind) + 1);  // 本物と同じく終わりの NUL まで (Go の netlink は最後の 1 バイトを落として読む・1.0.316)
        *(uint16_t *)(o + st) = (uint16_t)(n - st); *(uint16_t *)(o + st + 2) = 18;  // 本物 (rtnl_fill_ifinfo の nla_nest_start_noflag) と同じく NLA_F_NESTED を付けない。Go の netlink は種類を印ごと比べ、0x8012 だと中身を読まず docker0 を device と見た (1.0.317)
    }
    ((struct z2_nlmsghdr *)o)->len = (uint32_t)n;
    return n;
}
static unsigned long vn_addr_msg(unsigned char *o, const struct vn_addr *a, uint16_t mflags, uint32_t seq, uint32_t pid, uint16_t type) {
    const struct vn_if *f = vn_if_by_idx(a->ifidx);
    unsigned long n = nl_hdr(o, type, mflags, seq, pid);
    o[n] = a->family; o[n + 1] = a->plen; o[n + 2] = 0x80 /* IFA_F_PERMANENT */; o[n + 3] = a->scope;
    *(uint32_t *)(o + n + 4) = (uint32_t)a->ifidx;
    n += 8;
    int bl = vn_addr_bytes(a->family);
    n += nl_attr(o + n, 1 /* IFA_ADDRESS */, a->addr, bl);
    if (a->family == 2) {
        n += nl_attr(o + n, 2 /* IFA_LOCAL */, a->addr, 4);
        if (a->plen < 31) {
            uint8_t b[4]; memcpy(b, a->addr, 4);
            uint32_t m = a->plen ? 0xffffffffu << (32 - a->plen) : 0;
            uint8_t mm[4] = { (uint8_t)(m >> 24), (uint8_t)(m >> 16), (uint8_t)(m >> 8), (uint8_t)m };
            for (int k = 0; k < 4; k++) b[k] = (uint8_t)(b[k] | (uint8_t)~mm[k]);
            if (a->scope != 254) n += nl_attr(o + n, 4 /* IFA_BROADCAST */, b, 4);
        }
        if (f) n += nl_attr(o + n, 3 /* IFA_LABEL */, f->name, strlen(f->name) + 1);
    }
    uint32_t ci[4] = { 0xffffffffu, 0xffffffffu, 0, 0 };
    n += nl_attr(o + n, 6 /* IFA_CACHEINFO */, ci, 16);
    uint32_t af = 0x80;
    n += nl_attr(o + n, 8 /* IFA_FLAGS */, &af, 4);
    ((struct z2_nlmsghdr *)o)->len = (uint32_t)n;
    return n;
}
static unsigned long vn_rt_msg(unsigned char *o, const struct vn_rt *r, uint16_t mflags, uint32_t seq, uint32_t pid) {
    unsigned long n = nl_hdr(o, 24 /* RTM_NEWROUTE */, mflags, seq, pid);
    o[n] = r->family; o[n + 1] = r->dst_len; o[n + 2] = 0; o[n + 3] = 0;
    o[n + 4] = r->table; o[n + 5] = r->proto; o[n + 6] = r->scope; o[n + 7] = r->type;
    *(uint32_t *)(o + n + 8) = 0;
    n += 12;
    int bl = vn_addr_bytes(r->family);
    uint32_t tb = r->table;
    n += nl_attr(o + n, 15 /* RTA_TABLE */, &tb, 4);
    if (r->dst_len) n += nl_attr(o + n, 1 /* RTA_DST */, r->dst, bl);
    if (r->prio) n += nl_attr(o + n, 6 /* RTA_PRIORITY */, &r->prio, 4);
    if (r->has_src) n += nl_attr(o + n, 7 /* RTA_PREFSRC */, r->src, bl);
    if (r->has_gw) n += nl_attr(o + n, 5 /* RTA_GATEWAY */, r->gw, bl);
    if (r->oif) n += nl_attr(o + n, 4 /* RTA_OIF */, &r->oif, 4);
    ((struct z2_nlmsghdr *)o)->len = (uint32_t)n;
    return n;
}
// 一覧の答えを溜めて、いっぱいになったら置く
struct vn_out { int i; unsigned long o; };
static void vn_flush(struct vn_out *w) { if (w->o) { nl_put(w->i, g_nl_out, w->o); w->o = 0; } }
static unsigned char *vn_room(struct vn_out *w) { if (w->o + 1024 > sizeof(g_nl_out)) vn_flush(w); return g_nl_out + w->o; }

// アドレスから出る経路 (本物のカーネルが足すもの): local の表の local の経路と、main の表の繋がっている網の経路
static void vn_dump_routes(struct vn_out *w, int family, uint32_t seq, uint32_t pid) {
    for (int k = 0; k < VN_MAXADDR; k++) {
        const struct vn_addr *a = &g_net->addrs[k];
        if (!a->used || (family && a->family != family)) continue;
        const struct vn_if *f = vn_if_by_idx(a->ifidx);
        if (!f || !(f->flags & 1)) continue;
        int bl = vn_addr_bytes(a->family), lo = f->type == 772;
        struct vn_rt r;
        memset(&r, 0, sizeof(r));
        r.family = a->family; r.table = 255 /* local */; r.proto = 2 /* kernel */; r.scope = 254 /* host */; r.type = 2 /* local */;
        r.oif = a->ifidx; r.has_src = a->family == 2;
        memcpy(r.src, a->addr, bl);
        if (lo && a->family == 2) { r.dst_len = a->plen; memcpy(r.dst, a->addr, 4); r.dst[3] = 0; if (a->plen <= 8) { r.dst[1] = r.dst[2] = 0; } }
        else { r.dst_len = (uint8_t)(bl * 8); memcpy(r.dst, a->addr, bl); }
        unsigned char *o = vn_room(w);
        w->o += vn_rt_msg(o, &r, 2 /* MULTI */, seq, pid);
        if (lo || (a->family == 2 && a->plen >= 32) || (a->family == 10 && a->plen >= 128)) continue;
        if (!vn_running(f)) continue;
        memset(&r, 0, sizeof(r));
        r.family = a->family; r.table = 254 /* main */; r.proto = 2; r.scope = 253 /* link */; r.type = 1 /* unicast */;
        r.dst_len = a->plen; r.oif = a->ifidx;
        memcpy(r.dst, a->addr, bl);
        for (int b = a->plen; b < bl * 8; b++) r.dst[b / 8] &= (uint8_t)~(0x80 >> (b % 8));
        if (a->family == 2) { r.has_src = 1; memcpy(r.src, a->addr, 4); } else r.prio = 256;
        o = vn_room(w);
        w->o += vn_rt_msg(o, &r, 2, seq, pid);
    }
    for (int k = 0; k < VN_MAXRT; k++) {
        const struct vn_rt *r = &g_net->rts[k];
        if (!r->used || (family && r->family != family)) continue;
        const struct vn_if *f = r->oif ? vn_if_by_idx(r->oif) : 0;
        if (r->oif && (!f || !vn_running(f))) continue;  // 止まったインターフェースの経路は見えない
        unsigned char *o = vn_room(w);
        w->o += vn_rt_msg(o, r, 2, seq, pid);
    }
}

static void vn_del_if_refs(int idx) {  // インターフェースを消すとき、そのアドレスと経路も消える
    for (int k = 0; k < VN_MAXADDR; k++) if (g_net->addrs[k].used && g_net->addrs[k].ifidx == idx) g_net->addrs[k].used = 0;
    for (int k = 0; k < VN_MAXRT; k++) if (g_net->rts[k].used && g_net->rts[k].oif == idx) g_net->rts[k].used = 0;
    for (int k = 0; k < VN_MAXIF; k++) if (g_net->ifs[k].used && g_net->ifs[k].master == idx) g_net->ifs[k].master = 0;
}
static void vn_lo_up(struct vn_if *f) {  // lo を上げると 127.0.0.1/8 と ::1/128 が付く (無ければ)
    int have4 = 0, have6 = 0;
    for (int k = 0; k < VN_MAXADDR; k++) if (g_net->addrs[k].used && g_net->addrs[k].ifidx == f->idx) { if (g_net->addrs[k].family == 2) have4 = 1; else have6 = 1; }
    for (int k = 0; k < VN_MAXADDR && (!have4 || !have6); k++) {
        struct vn_addr *a = &g_net->addrs[k];
        if (a->used) continue;
        memset(a, 0, sizeof(*a));
        a->used = 1; a->ifidx = f->idx; a->scope = 254 /* host */;
        if (!have4) { a->family = 2; a->plen = 8; a->addr[0] = 127; a->addr[3] = 1; have4 = 1; }
        else { a->family = 10; a->plen = 128; a->addr[15] = 1; have6 = 1; }
    }
}

static void vn_del_if_t(struct net_ns *N, struct vn_if *f) {  // 表 N のインターフェースを消す (アドレス・経路・bridge の繋ぎも)
    int idx = f->idx;
    for (int k = 0; k < VN_MAXADDR; k++) if (N->addrs[k].used && N->addrs[k].ifidx == idx) N->addrs[k].used = 0;
    for (int k = 0; k < VN_MAXRT; k++) if (N->rts[k].used && N->rts[k].oif == idx) N->rts[k].used = 0;
    for (int k = 0; k < VN_MAXIF; k++) if (N->ifs[k].used && N->ifs[k].master == idx) N->ifs[k].master = 0;
    f->used = 0;
}
// インターフェース f (今の名前空間の表の中。ロックを持って呼ぶ) を名前空間 tn へ動かす (§vnet N3)。"-" = 最初の名前空間
// (veth の相手がそこにいる = こちらの端は外への出口)。本物と同じく、動かすとアドレスは消え、止まった状態になる
// ⚠ 2 つの表のロックを続けて取る (同時に逆向きに動かすと止まりうる)
static int vn_move(struct vn_if *f, const char *tn) {
    // 最初の (Android の) 名前空間へ: 本物と同じくそこに現れる = 重ねた表 host へ (1.0.322。消していたので、Docker が後片付けで
    // コンテナの端を戻してから名前で消すと見つからず、host の表に相手の無い veth が溜まって 32 個でいっぱい = ENOBUFS)
    if (streq(tn, "-") && vn_host(1)) tn = VN_HOST;
    if (streq(tn, g_net->name)) return 0;
    if (f->type == 772) return -22;  // lo は動かせない
    struct net_ns *PT; int out;
    struct vn_if *pf = vn_peer_of(g_net, f, &PT, &out);
    if (streq(tn, "-")) {
        if (pf) {
            if (PT != g_net) ns_lock(&PT->lock);
            pf->peer_ns[0] = '-'; pf->peer_ns[1] = 0; pf->peer = 0;
            if (PT != g_net) ns_unlock(&PT->lock);
        }
        vn_del_if_t(g_net, f);
        return 0;
    }
    struct net_ns *T = vn_ns_get(tn);
    if (!T) return -22;
    ns_lock(&T->lock);
    if (vn_if_by_name_t(T, f->name)) { ns_unlock(&T->lock); return -17; }
    struct vn_if *nf = vn_if_new(T, f->name, f->kind);
    if (!nf) { ns_unlock(&T->lock); return -105; }
    nf->mtu = f->mtu; nf->type = f->type; memcpy(nf->mac, f->mac, 6); nf->flags = f->flags & ~1u;
    if (out) { nf->peer_ns[0] = '-'; nf->peer_ns[1] = 0; }
    else if (pf) {
        nf->peer = pf->idx;
        if (PT == T) nf->peer_ns[0] = 0; else memcpy(nf->peer_ns, PT->name, strlen(PT->name) + 1);
        int other = PT != g_net && PT != T;
        if (other) ns_lock(&PT->lock);
        pf->peer = nf->idx;
        if (PT == T) pf->peer_ns[0] = 0; else memcpy(pf->peer_ns, T->name, strlen(T->name) + 1);
        if (other) ns_unlock(&PT->lock);
    }
    ns_unlock(&T->lock);
    vn_del_if_t(g_net, f);
    return 0;
}
static long vn_ns_target(const unsigned char *at, unsigned long al, char *tn) {  // IFLA_NET_NS_PID・FD があれば 1
    unsigned long vl;
    const unsigned char *v;
    if ((v = vn_attr(at, al, 19 /* IFLA_NET_NS_PID */, &vl)) && vl == 4) { long e = vn_ns_of_pid(*(const int32_t *)v, tn); return e < 0 ? e : 1; }
    if ((v = vn_attr(at, al, 28 /* IFLA_NET_NS_FD */, &vl)) && vl == 4) { long e = vn_ns_of_fd(*(const int32_t *)v, tn); return e < 0 ? e : 1; }
    return 0;
}

// RTM_NEWLINK・RTM_SETLINK・RTM_DELLINK。0 か負の errno
static int vn_setlink(const struct z2_nlmsghdr *q, int del) {
    if (q->len < 32) return -22;
    const unsigned char *p = (const unsigned char *)q + 16;
    int idx = *(const int32_t *)(p + 4);
    uint32_t ifl = *(const uint32_t *)(p + 8), chg = *(const uint32_t *)(p + 12);
    const unsigned char *at = p + 16;
    unsigned long al = q->len - 32, vl;
    char name[16] = { 0 };
    const unsigned char *v = vn_attr(at, al, 3 /* IFLA_IFNAME */, &vl);
    if (v && vl) { size_t l = vl > 15 ? 15 : vl; memcpy(name, v, l); name[l] = 0; }
    struct vn_if *f = idx ? vn_if_by_idx(idx) : name[0] ? vn_if_by_name(name) : 0;
    if (del) {
        if (!f) return -19 /* ENODEV */;
        if (f->type == 772) return -95 /* EOPNOTSUPP */;
        struct net_ns *PT; int out;
        struct vn_if *pf = vn_peer_of(g_net, f, &PT, &out);
        vn_del_if_t(g_net, f);
        if (pf) {  // veth は対で消える (相手が別の名前空間でも)
            if (PT != g_net) ns_lock(&PT->lock);
            vn_del_if_t(PT, pf);
            if (PT != g_net) ns_unlock(&PT->lock);
        }
        return 0;
    }
    char kind[16] = { 0 };
    const unsigned char *li = vn_attr(at, al, 18 /* IFLA_LINKINFO */, &vl), *data = 0;
    unsigned long dl = 0;
    if (li) {
        unsigned long kl;
        const unsigned char *k = vn_attr(li, vl, 1 /* IFLA_INFO_KIND */, &kl);
        if (k && kl) { size_t l = kl > 15 ? 15 : kl; memcpy(kind, k, l); kind[l] = 0; if (l && !kind[l - 1]) {} }
        data = vn_attr(li, vl, 2 /* IFLA_INFO_DATA */, &dl);
    }
    // NLM_F_CREATE・NLM_F_EXCL は RTM_NEWLINK だけのもの。RTM_SETLINK は見ない (本物と同じ。netavark は
    // lo を上げる SETLINK にも CREATE|EXCL を付けてくる)。無ければ ENODEV
    int newlink = q->type == 16;
    if (!f) {
        if (!newlink || !(q->flags & 0x400 /* NLM_F_CREATE */)) return -19;
        if (!kind[0]) return -95;
        if (!streq(kind, "veth") && !streq(kind, "bridge") && !streq(kind, "dummy")) return -95;  // ⚠ ほかの種類はまだ
        char nm[16];
        if (name[0]) memcpy(nm, name, 16);
        else {  // 名前が無ければ <種類><番号>
            size_t l = strlen(kind); memcpy(nm, kind, l);
            for (int c = 0; c < 100; c++) { nm[l] = (char)('0' + c % 10); nm[l + 1] = 0; if (c >= 10) { nm[l] = (char)('0' + c / 10); nm[l + 1] = (char)('0' + c % 10); nm[l + 2] = 0; } if (!vn_if_by_name(nm)) break; }
        }
        if (vn_if_by_name(nm)) return -17 /* EEXIST */;
        f = vn_if_new(g_net, nm, kind);
        if (!f) return -105 /* ENOBUFS */;
        if (streq(kind, "veth")) {  // 相手: IFLA_INFO_DATA { VETH_INFO_PEER { ifinfomsg, IFLA_IFNAME… } }
            char pn[16] = { 0 }, ptn[48];
            int peer_move = 0;
            unsigned long pl;
            const unsigned char *pp = data ? vn_attr(data, dl, 1 /* VETH_INFO_PEER */, &pl) : 0;
            if (pp && pl >= 16) {
                unsigned long nl;
                const unsigned char *pv = vn_attr(pp + 16, pl - 16, 3, &nl);
                if (pv && nl) { size_t l = nl > 15 ? 15 : nl; memcpy(pn, pv, l); pn[l] = 0; }
                long te = vn_ns_target(pp + 16, pl - 16, ptn);
                if (te < 0) { vn_del_if_refs(f->idx); f->used = 0; return (int)te; }
                peer_move = te == 1;
            }
            if (!pn[0]) for (int c = 0; c < 100; c++) { memcpy(pn, "veth", 4); pn[4] = (char)('0' + c % 10); pn[5] = 0; if (c >= 10) { pn[4] = (char)('0' + c / 10); pn[5] = (char)('0' + c % 10); pn[6] = 0; } if (!vn_if_by_name(pn)) break; }
            if (vn_if_by_name(pn)) { vn_del_if_refs(f->idx); f->used = 0; return -17; }
            struct vn_if *pf = vn_if_new(g_net, pn, "veth");
            if (!pf) { f->used = 0; return -105; }
            f->peer = pf->idx; pf->peer = f->idx;
            if (peer_move) {  // 相手は別の名前空間に作る (作ってから動かす)
                int e = vn_move(pf, ptn);
                if (e < 0) { vn_del_if_t(g_net, pf); vn_del_if_t(g_net, f); return e; }
            }
        }
        if (streq(kind, "dummy")) f->flags = 0x80 /* NOARP */ | 0x2;
    } else if (newlink && (q->flags & 0x400) && (q->flags & 0x200 /* NLM_F_EXCL */)) return -17;
    char tn[48];
    long te = vn_ns_target(at, al, tn);
    if (te < 0) return (int)te;
    if (idx && name[0] && !streq(name, f->name)) {  // 名前を変える
        if (vn_if_by_name(name)) return -17;
        memcpy(f->name, name, 16);
    }
    if (!chg && (ifl & 1)) chg = 1;  // 古い形: 指定のフラグをそのまま
    if (chg & 1) {
        f->flags = (f->flags & ~1u) | (ifl & 1);
        if ((f->flags & 1) && f->type == 772) vn_lo_up(f);
    }
    if ((v = vn_attr(at, al, 4 /* IFLA_MTU */, &vl)) && vl == 4) f->mtu = *(const uint32_t *)v;
    if ((v = vn_attr(at, al, 1 /* IFLA_ADDRESS */, &vl)) && vl == 6) memcpy(f->mac, v, 6);
    if ((v = vn_attr(at, al, 10 /* IFLA_MASTER */, &vl)) && vl == 4) {
        int m = *(const int32_t *)v;
        if (m) { struct vn_if *mf = vn_if_by_idx(m); if (!mf || !streq(mf->kind, "bridge")) return -22; }
        f->master = m;
    }
    if (te == 1) return vn_move(f, tn);  // ip link set <dev> netns <pid|名前> (ほかの変更の後に)
    return 0;
}
// RTM_NEWADDR・RTM_DELADDR
static int vn_setaddr(const struct z2_nlmsghdr *q, int del) {
    if (q->len < 24) return -22;
    const unsigned char *p = (const unsigned char *)q + 16;
    uint8_t family = p[0], plen = p[1], scope = p[3];
    int idx = *(const int32_t *)(p + 4);
    if (family != 2 && family != 10) return -97 /* EAFNOSUPPORT */;
    int bl = vn_addr_bytes(family);
    if (plen > bl * 8) return -22;
    unsigned long vl;
    const unsigned char *v = vn_attr(p + 8, q->len - 24, 2 /* IFA_LOCAL */, &vl);
    if (!v) v = vn_attr(p + 8, q->len - 24, 1 /* IFA_ADDRESS */, &vl);
    if (!v || (int)vl != bl) return -22;
    struct vn_if *f = vn_if_by_idx(idx);
    if (!f) return -19;
    for (int k = 0; k < VN_MAXADDR; k++) {
        struct vn_addr *a = &g_net->addrs[k];
        if (!a->used || a->ifidx != idx || a->family != family || memcmp(a->addr, v, bl)) continue;
        if (del) { a->used = 0; return 0; }
        if (q->flags & 0x200 /* EXCL */) return -17;
        a->plen = plen; a->scope = scope;
        return 0;
    }
    if (del) return -99 /* EADDRNOTAVAIL */;
    for (int k = 0; k < VN_MAXADDR; k++) {
        struct vn_addr *a = &g_net->addrs[k];
        if (a->used) continue;
        memset(a, 0, sizeof(*a));
        a->used = 1; a->ifidx = idx; a->family = family; a->plen = plen; a->scope = scope;
        memcpy(a->addr, v, bl);
        return 0;
    }
    return -105;
}
// RTM_NEWROUTE・RTM_DELROUTE (足したものだけ持つ。アドレスから出る経路は答えるときに作る)
static int vn_setroute(const struct z2_nlmsghdr *q, int del) {
    if (q->len < 28) return -22;
    const unsigned char *p = (const unsigned char *)q + 16;
    struct vn_rt r;
    memset(&r, 0, sizeof(r));
    r.family = p[0]; r.dst_len = p[1]; r.table = p[4] ? p[4] : 254; r.proto = p[5] ? p[5] : 3 /* boot */; r.scope = p[6]; r.type = p[7] ? p[7] : 1;
    if (r.family != 2 && r.family != 10) return -97;
    int bl = vn_addr_bytes(r.family);
    const unsigned char *at = p + 12, *v;
    unsigned long al = q->len - 28, vl;
    if ((v = vn_attr(at, al, 1 /* RTA_DST */, &vl)) && (int)vl == bl) memcpy(r.dst, v, bl);
    if ((v = vn_attr(at, al, 5 /* RTA_GATEWAY */, &vl)) && (int)vl == bl) { memcpy(r.gw, v, bl); r.has_gw = 1; }
    if ((v = vn_attr(at, al, 7 /* RTA_PREFSRC */, &vl)) && (int)vl == bl) { memcpy(r.src, v, bl); r.has_src = 1; }
    if ((v = vn_attr(at, al, 4 /* RTA_OIF */, &vl)) && vl == 4) r.oif = *(const int32_t *)v;
    if ((v = vn_attr(at, al, 6 /* RTA_PRIORITY */, &vl)) && vl == 4) r.prio = *(const uint32_t *)v;
    if ((v = vn_attr(at, al, 15 /* RTA_TABLE */, &vl)) && vl == 4) r.table = (uint8_t)*(const uint32_t *)v;
    if (r.oif && !vn_if_by_idx(r.oif)) return -19;
    for (int k = 0; k < VN_MAXRT; k++) {
        struct vn_rt *e = &g_net->rts[k];
        if (!e->used || e->family != r.family || e->dst_len != r.dst_len || memcmp(e->dst, r.dst, bl) || e->table != r.table) continue;
        if (del) { e->used = 0; return 0; }
        if ((q->flags & 0x200 /* EXCL */) || !(q->flags & 0x100 /* REPLACE */)) return -17;
        r.used = 1; *e = r;
        return 0;
    }
    if (del) return -3 /* ESRCH */;
    if (!r.oif && r.has_gw) {  // 出口を決める: 行き先を含むアドレスの付いたインターフェース
        for (int k = 0; k < VN_MAXADDR && !r.oif; k++) {
            const struct vn_addr *a = &g_net->addrs[k];
            if (!a->used || a->family != r.family) continue;
            int ok = 1;
            for (int b = 0; b < a->plen && ok; b++) if (((a->addr[b / 8] ^ r.gw[b / 8]) >> (7 - b % 8)) & 1) ok = 0;
            if (ok) r.oif = a->ifidx;
        }
        if (!r.oif) return -101 /* ENETUNREACH */;
    }
    if (!r.scope) r.scope = r.has_gw ? 0 /* universe */ : 253 /* link */;
    for (int k = 0; k < VN_MAXRT; k++) if (!g_net->rts[k].used) { r.used = 1; g_net->rts[k] = r; return 0; }
    return -105;
}

static int vn_pfx_has(const uint8_t *net, int plen, const uint8_t *x) {  // x が net/plen に入る
    for (int b = 0; b < plen; b++) if (((net[b / 8] ^ x[b / 8]) >> (7 - b % 8)) & 1) return 0;
    return 1;
}
// 1 つの行き先の経路を引く (本物の fib_lookup と同じく、自分のアドレス・lo の範囲は local、ほかはいちばん長く一致する経路)。0 か負の errno
static int vn_route_get(const struct z2_nlmsghdr *q, struct vn_rt *out) {
    const unsigned char *p = (const unsigned char *)q + 16, *v;
    int fam = p[0], bl = vn_addr_bytes(fam);
    if (fam != 2 && fam != 10) return -97;
    unsigned long vl;
    uint8_t dst[16] = { 0 };
    if ((v = vn_attr(p + 12, q->len - 28, 1 /* RTA_DST */, &vl)) && (int)vl == bl) memcpy(dst, v, bl);
    memset(out, 0, sizeof(*out));
    out->family = (uint8_t)fam; out->dst_len = (uint8_t)(bl * 8); memcpy(out->dst, dst, bl);
    out->table = 254; out->proto = 0; out->scope = 0; out->type = 1;
    int best = -1, bprio = 0;
    const struct vn_addr *srcA = 0;
    for (int k = 0; k < VN_MAXADDR; k++) {  // 自分のアドレス・lo の範囲 (local)
        const struct vn_addr *a = &g_net->addrs[k];
        if (!a->used || a->family != fam) continue;
        const struct vn_if *f = vn_if_by_idx(a->ifidx);
        if (!f || !(f->flags & 1)) continue;
        if (!memcmp(a->addr, dst, bl) || (f->type == 772 && fam == 2 && vn_pfx_has(a->addr, a->plen, dst))) {
            const struct vn_if *lo = 0;
            for (int j = 0; j < VN_MAXIF; j++) if (g_net->ifs[j].used && g_net->ifs[j].type == 772) { lo = &g_net->ifs[j]; break; }
            out->table = 255; out->type = 2 /* local */; out->scope = 254 /* host */; out->oif = lo ? lo->idx : a->ifidx;
            out->has_src = 1; memcpy(out->src, dst, bl);
            return 0;
        }
    }
    for (int k = 0; k < VN_MAXADDR; k++) {  // 繋がっている範囲 (proto kernel の経路)
        const struct vn_addr *a = &g_net->addrs[k];
        if (!a->used || a->family != fam || (int)a->plen <= best) continue;
        const struct vn_if *f = vn_if_by_idx(a->ifidx);
        if (!f || f->type == 772 || !vn_running(f) || !vn_pfx_has(a->addr, a->plen, dst)) continue;
        best = a->plen; out->oif = a->ifidx; out->has_gw = 0; srcA = a; bprio = 0;
    }
    for (int k = 0; k < VN_MAXRT; k++) {  // 足した経路 (main)
        const struct vn_rt *r = &g_net->rts[k];
        if (!r->used || r->family != fam || r->table != 254 || r->type != 1 || r->dst_len < best) continue;
        const struct vn_if *f = r->oif ? vn_if_by_idx(r->oif) : 0;
        if (!f || !vn_running(f) || !vn_pfx_has(r->dst, r->dst_len, dst)) continue;
        if (r->dst_len == best && r->prio >= (uint32_t)bprio && best >= 0) continue;
        best = r->dst_len; bprio = (int)r->prio; out->oif = r->oif;
        out->has_gw = r->has_gw; memcpy(out->gw, r->gw, bl);
        out->has_src = r->has_src; memcpy(out->src, r->src, bl); srcA = 0;
    }
    if (best < 0) return -101 /* ENETUNREACH */;
    if (!out->has_src) {  // 出口のアドレスを src に
        if (!srcA) for (int k = 0; k < VN_MAXADDR && !srcA; k++) if (g_net->addrs[k].used && g_net->addrs[k].family == fam && g_net->addrs[k].ifidx == out->oif) srcA = &g_net->addrs[k];
        if (srcA) { out->has_src = 1; memcpy(out->src, srcA->addr, bl); }
    }
    return 0;
}

// リンクを足した・変えたら、同じ名前空間でリンクの知らせ (RTMGRP_LINK) を購読しているソケットへ RTM_NEWLINK を流す
// (本物は rtmsg_ifinfo)。⚠ 同じプロセスのソケットだけ (Docker は veth を UP にしてから、知らせで UP を待つ)
static void vn_link_notify(const struct z2_nlmsghdr *q) {
    if (q->len < 32) return;
    const unsigned char *p = (const unsigned char *)q + 16;
    int idx = *(const int32_t *)(p + 4);
    unsigned long vl;
    char nm[16] = { 0 };
    const unsigned char *v = vn_attr(p + 16, q->len - 32, 3 /* IFLA_IFNAME */, &vl);
    if (v && vl) { size_t l = vl > 15 ? 15 : vl; memcpy(nm, v, l); }
    const struct vn_if *f = idx ? vn_if_by_idx(idx) : nm[0] ? vn_if_by_name(nm) : 0;
    if (!f) return;  // 別の名前空間へ移した
    unsigned char b[512];
    unsigned long n = 0;
    for (int j = 0; j < NL_MAX; j++) {
        if (g_nl[j].peer <= 0 || g_nl[j].proto != 0 || !(g_nl[j].groups & 1) || !streq(g_nl[j].ns, g_net->name)) continue;
        if (!n) n = vn_link_msg(b, f, 0, 0, 0, 16);
        nl_put(j, b, n);
    }
}

// 名前空間の中の netlink の要求 1 つ。受け持ったら 1 (最初の名前空間では 0 で、今までどおり)
static int vnet_nl(int i, const struct z2_nlmsghdr *q) {
    if (!g_net) return 0;
    uint32_t pid = g_nl[i].portid;
    int dump = (q->flags & 0x300) == 0x300 || (q->flags & 0x100 && (q->type == 18 || q->type == 22 || q->type == 26));
    int e = 0, done = 0;
    net_lock();
    switch (q->type) {
    case 18: {  // RTM_GETLINK
        if (q->flags & 0x300) {
            struct vn_out w = { i, 0 };
            int mf = nl_req_master(q);  // IFLA_MASTER で絞る (本物と同じ)
            for (int k = 0; k < VN_MAXIF; k++) if (g_net->ifs[k].used && (!mf || g_net->ifs[k].master == mf)) { unsigned char *o = vn_room(&w); w.o += vn_link_msg(o, &g_net->ifs[k], 2, q->seq, pid, 16); }
            vn_flush(&w);
            done = 1;
            break;
        }
        const unsigned char *p = (const unsigned char *)q + 16;
        int idx = q->len >= 32 ? *(const int32_t *)(p + 4) : 0;
        unsigned long vl;
        const unsigned char *v = q->len > 32 ? vn_attr(p + 16, q->len - 32, 3, &vl) : 0;
        char nm[16] = { 0 };
        if (v && vl) { size_t l = vl > 15 ? 15 : vl; memcpy(nm, v, l); }
        const struct vn_if *f = idx ? vn_if_by_idx(idx) : nm[0] ? vn_if_by_name(nm) : 0;
        if (!f) { e = -19; break; }
        unsigned long n = vn_link_msg(g_nl_out, f, 0, q->seq, pid, 16);
        nl_put(i, g_nl_out, n);
        if (q->flags & 4) nl_error(i, q, 0);
        net_unlock();
        return 1;
    }
    case 16: case 19: e = vn_setlink(q, 0); break;  // RTM_NEWLINK・RTM_SETLINK
    case 17: e = vn_setlink(q, 1); break;           // RTM_DELLINK
    case 20: e = vn_setaddr(q, 0); break;           // RTM_NEWADDR
    case 21: e = vn_setaddr(q, 1); break;           // RTM_DELADDR
    case 22: {  // RTM_GETADDR (一覧。ifa_index があればそのインターフェースだけ = NETLINK_GET_STRICT_CHK の形)
        int fam = q->len >= 17 ? ((const unsigned char *)q)[16] : 0;
        int fidx = q->len >= 24 ? *(const int32_t *)((const unsigned char *)q + 20) : 0;
        struct vn_out w = { i, 0 };
        for (int k = 0; k < VN_MAXADDR; k++) {
            const struct vn_addr *a = &g_net->addrs[k];
            if (!a->used || (fam && a->family != fam) || (fidx && a->ifidx != fidx)) continue;
            unsigned char *o = vn_room(&w);
            w.o += vn_addr_msg(o, a, 2, q->seq, pid, 20);
        }
        vn_flush(&w);
        done = 1;
        break;
    }
    case 24: e = vn_setroute(q, 0); break;          // RTM_NEWROUTE
    case 25: e = vn_setroute(q, 1); break;          // RTM_DELROUTE
    case 26: {  // RTM_GETROUTE (一覧・1 つの行き先を引く形 (ip route get・Go の RouteGet))
        int fam = q->len >= 17 ? ((const unsigned char *)q)[16] : 0;
        if (!(q->flags & 0x300) && q->len >= 28) {
            struct vn_rt r;
            e = vn_route_get(q, &r);
            if (e) break;
            unsigned long n = vn_rt_msg(g_nl_out, &r, 0, q->seq, pid);
            nl_put(i, g_nl_out, n);
            if (q->flags & 4) nl_error(i, q, 0);
            net_unlock();
            return 1;
        }
        struct vn_out w = { i, 0 };
        vn_dump_routes(&w, fam, q->seq, pid);
        vn_flush(&w);
        done = 1;
        break;
    }
    case 30: case 66: case 34: case 82: case 78: case 74:  // NEIGH・NEIGHTBL・RULE・NETCONF・NSID・QDISC などの一覧は空
        if (q->flags & 0x300) done = 1; else e = -95;
        break;
    default: e = -95; break;
    }
    if (!done && e == 0 && !(q->flags & 0x300) && q->type != 18) {
        __atomic_add_fetch(&g_net->gen, 1, __ATOMIC_RELEASE);
        if (q->type == 16 || q->type == 19) vn_link_notify(q);
    }
    net_unlock();
    (void)dump;
    if (done) nl_done(i, q);
    else if (e || (q->flags & 4 /* NLM_F_ACK */)) nl_error(i, q, e);
    return 1;
}

// ---- 最初の名前空間の netlink のうち、重ねた表 "host" で受けるもの (§vnet N4・z2k.c の nl_process1 から) ----
static unsigned long nl_link(unsigned char *o, int idx, const char *want, uint16_t flags, uint32_t seq, uint32_t pid);  // z2k.c
static int nl_real_has(const char *nm) { unsigned char b[1024]; return nm[0] && nl_link(b, 0, nm, 0, 0, 0) > 0; }
static int vnet_host_call(int i, const struct z2_nlmsghdr *q, struct net_ns *H) {
    void *t = vnet_tmp_push(H);  // ⚠ 答えを作る間だけ・このスレッドだけ (vnet_ns_swap と同じ)
    int r = vnet_nl(i, q);
    vnet_tmp_pop(t);
    return r;
}
// 受け持ったら 1。作る (bridge・veth・dummy) のは root の見せかけのときだけ (本物の root と同じく作れる)
static int vnet_host_nl(int i, const struct z2_nlmsghdr *q) {
    int t = q->type;
    const unsigned char *p = (const unsigned char *)q + 16;
    struct net_ns *H = vn_host(0);
    unsigned long vl;
    const unsigned char *v;
    if (t == 16 || t == 17 || t == 18 || t == 19) {  // LINK
        if (q->len < 32 || (t == 18 && (q->flags & 0x300))) return 0;  // 一覧は nl_getlink が足す (vnet_host_dump)
        int idx = *(const int32_t *)(p + 4);
        char nm[16] = { 0 };
        if ((v = vn_attr(p + 16, q->len - 32, 3 /* IFLA_IFNAME */, &vl)) && vl) { size_t l = vl > 15 ? 15 : vl; memcpy(nm, v, l); nm[l] = 0; }
        if (H && ((idx && vn_if_by_idx_t(H, idx)) || (!idx && nm[0] && vn_if_by_name_t(H, nm)))) return vnet_host_call(i, q, H);
        if (t != 16 || !(q->flags & 0x400 /* NLM_F_CREATE */) || idx) return 0;
        char kind[16] = { 0 };
        const unsigned char *li = vn_attr(p + 16, q->len - 32, 18 /* IFLA_LINKINFO */, &vl);
        unsigned long kl;
        const unsigned char *k = li ? vn_attr(li, vl, 1 /* IFLA_INFO_KIND */, &kl) : 0;
        if (k && kl) { size_t l = kl > 15 ? 15 : kl; memcpy(kind, k, l); kind[l] = 0; }
        if (!streq(kind, "veth") && !streq(kind, "bridge") && !streq(kind, "dummy")) return 0;  // 本物へ (断られる)
        if (!ns_priv()) return 0;
        if (nl_real_has(nm)) { nl_error(i, q, -17 /* EEXIST */); return 1; }
        if (!(H = vn_host(1))) return 0;
        return vnet_host_call(i, q, H);
    }
    if (!H) return 0;
    if (t == 20 || t == 21 || t == 22) {  // ADDR (一覧は ifa_index が重ねた表のものだけ)
        if (q->len < 24) return 0;
        int idx = *(const int32_t *)(p + 4);
        if (t == 22 && !(q->flags & 0x300)) return 0;
        if (!idx || !vn_if_by_idx_t(H, idx)) return 0;
        return vnet_host_call(i, q, H);
    }
    if (t == 24 || t == 25) {  // ROUTE (出口が重ねた表のインターフェースのもの)
        if (q->len < 28) return 0;
        if (!(v = vn_attr(p + 12, q->len - 28, 4 /* RTA_OIF */, &vl)) || vl != 4 || !vn_if_by_idx_t(H, *(const int32_t *)v)) return 0;
        return vnet_host_call(i, q, H);
    }
    return 0;
}
// 重ねた表にあるか (最初の名前空間の一覧に足すものがあるか)
static int vnet_host_has(void) {
    struct net_ns *H = vn_host(0);
    if (!H) return 0;
    for (int k = 0; k < VN_MAXIF; k++) if (H->ifs[k].used) return 1;
    return 0;
}
// 最初の名前空間の一覧 (本物の後) に、重ねた表の分を足す。NLMSG_DONE はしない
// 重ねた表 H で、相手の名前空間がもう無い veth を消す (本物では名前空間が消えると中の veth が消え、相手も消える。
// z2k の表は誰も alive を持たなくなっても残るので、bridge に死んだ口が残り、netavark が bridge を片付けられなかった)。
// 無い = フォルダが無い・誰も alive を持たず bind の印 (ns_pinned) も無い。H のロックを持って呼ぶ
static void vn_host_prune(struct net_ns *H) {
    char base[Z2P_MAX], dn[64];
    if (net_base(base) < 0) return;
    long bfd = -1;
    for (int k = 0; k < VN_MAXIF; k++) {
        struct vn_if *f = &H->ifs[k];
        if (!f->used || !streq(f->kind, "veth") || !f->peer_ns[0]) continue;
        if (streq(f->peer_ns, "-")) { vn_del_if_t(H, f); continue; }  // 相手が本物の名前空間 = もう居ない (1.0.321 までの vn_move が残したもの)
        size_t nl = strlen(f->peer_ns);
        if (nl + 12 > sizeof(dn)) continue;
        if (bfd < 0 && (bfd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)base, O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0, 0)) < 0) return;
        memcpy(dn, "ns-", 3); memcpy(dn + 3, f->peer_ns, nl); memcpy(dn + 3 + nl, "/alive", 7);
        long fd = z2_raw_svc(SYS_openat, bfd, (long)dn, O_RDONLY | O_CLOEXEC, 0, 0, 0);
        int dead = fd == -ENOENT;
        if (fd >= 0) {
            dn[3 + nl] = 0;
            if (z2_raw_svc(SYS_flock, fd, 2 /* LOCK_EX */ | 4 /* LOCK_NB */, 0, 0, 0, 0) == 0) dead = !ns_pinned(base, bfd, dn);
            z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
        }
        if (dead) vn_del_if_t(H, f);
    }
    if (bfd >= 0) z2_raw_svc(SYS_close, bfd, 0, 0, 0, 0, 0);
}
static void vnet_host_dump(int i, const struct z2_nlmsghdr *q) {
    struct net_ns *H = vn_host(0);
    if (!H) return;
    void *t = vnet_tmp_push(H);
    uint32_t pid = g_nl[i].portid;
    int fam = q->len >= 17 ? ((const unsigned char *)q)[16] : 0;
    struct vn_out w = { i, 0 };
    net_lock();
    if (q->type == 18) {
        int mf = nl_req_master(q);  // IFLA_MASTER で絞る (本物と同じ)
        vn_host_prune(H);
        for (int k = 0; k < VN_MAXIF; k++) if (H->ifs[k].used && (!mf || H->ifs[k].master == mf)) { unsigned char *o = vn_room(&w); w.o += vn_link_msg(o, &H->ifs[k], 2, q->seq, pid, 16); }
    } else if (q->type == 22) {
        for (int k = 0; k < VN_MAXADDR; k++) {
            const struct vn_addr *a = &H->addrs[k];
            if (!a->used || (fam && a->family != fam)) continue;
            unsigned char *o = vn_room(&w);
            w.o += vn_addr_msg(o, a, 2, q->seq, pid, 20);
        }
    } else if (q->type == 26) vn_dump_routes(&w, fam, q->seq, pid);
    vn_flush(&w);
    net_unlock();
    vnet_tmp_pop(t);
}

// ---- /proc/sys/net (§vnet N4) ----
// 本物では名前空間ごと。z2k の名前空間 (と最初の名前空間に重ねた表) の中で書いたものは、本物の代わりに
// <置き場>/ns-<名前>/sysctl/<パスの / を . に> に書き、読むときはそれを返す (root の見せかけのときだけ。
// Android は書かせない: netavark は ip_forward を 1 にする)。表のインターフェースの conf・neigh/<名前>/ は、
// まだ書いていなければ本物の default/ を読む (Linux でも新しいインターフェースは default の値で始まる)
static int vnet_sysctl_file(const struct net_ns *N, const char *k, char *out) {
    if (net_base(out) < 0) return 0;
    size_t o = strlen(out), nl = strlen(N->name), kl = strlen(k);
    if (o + nl + kl + 16 >= Z2P_MAX) return 0;
    o += put_str_raw(out + o, "/ns-");
    memcpy(out + o, N->name, nl); o += nl;
    o += put_str_raw(out + o, "/sysctl/");
    for (const char *s = k; *s; s++) out[o++] = *s == '/' ? '.' : *s;
    out[o] = 0;
    return 1;
}
static void vnet_sysctl_default(char *h, struct net_ns *N) {
    char *k = h + 14;  // "/proc/sys/net/" の後
    if (!N || !(startswith(k, "ipv4/") || startswith(k, "ipv6/"))) return;
    char *s = k + 5;
    size_t sl = startswith(s, "conf/") ? 5 : startswith(s, "neigh/") ? 6 : 0;
    if (!sl) return;
    char *nm = s + sl, *e = nm;
    while (*e && *e != '/') e++;
    size_t nl = (size_t)(e - nm);
    if (!nl || nl > 15 || !*e) return;
    char name[16];
    memcpy(name, nm, nl); name[nl] = 0;
    if (streq(name, "all") || streq(name, "default") || !vn_if_by_name_t(N, name)) return;
    if (z2_raw_svc(SYS_faccessat, AT_FDCWD, (long)h, 0, 0, 0, 0) != -ENOENT) return;  // 本物にある (lo など)
    char tail[Z2P_MAX];
    size_t tl = strlen(e);
    if ((size_t)(nm - h) + 7 + tl >= Z2P_MAX) return;
    memcpy(tail, e, tl + 1);
    memcpy(nm, "default", 7);
    memcpy(nm + 7, tail, tl + 1);
}
// Android はアプリに読ませないもの (ip_forward など) がある。書いていなければ Linux の既定の値で答える (値の分かるものだけ。
// netavark は書く前に今の値を読んで比べる)。k は "/proc/sys/net/" の後
static const char *vnet_sysctl_dflt(const char *k) {
    if (streq(k, "ipv4/ip_forward")) return "0\n";
    if (streq(k, "ipv4/ip_unprivileged_port_start")) return "1024\n";
    if (streq(k, "ipv4/ping_group_range")) return "1\t0\n";
    if (!startswith(k, "ipv4/conf/") && !startswith(k, "ipv6/conf/")) return 0;
    const char *t = strrchr_(k, '/');
    if (!t) return 0;
    t++;
    static const char *const zero[] = { "forwarding", "mc_forwarding", "route_localnet", "arp_notify", "rp_filter", "proxy_arp", "disable_ipv6" };
    static const char *const one6[] = { "accept_ra", "autoconf", "accept_dad" };
    for (unsigned i = 0; i < sizeof(zero) / sizeof(zero[0]); i++) if (streq(t, zero[i])) return "0\n";
    if (k[3] == '6') for (unsigned i = 0; i < sizeof(one6) / sizeof(one6[0]); i++) if (streq(t, one6[i])) return "1\n";
    return 0;
}
// h は /proc/sys/net/… (ホストのパス・書き換えることがある)。open で fd を作ったら 1 (*ret)
static int vnet_sysctl(char *h, int is_open, long flags, long *ret) {
    int w = is_open && (flags & O_ACCMODE) != O_RDONLY;
    struct net_ns *N = g_net ? g_net : vn_host(w && g_fakeroot);
    char sp[Z2P_MAX];
    if (N && vnet_sysctl_file(N, h + 14, sp)) {
        if (w) {
            if (!g_fakeroot) return 0;  // 本物の答え (EACCES)
            if (!g_net) { long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)h, flags, 0, 0, 0); if (fd >= 0) { *ret = fd; return 1; } }
            char d[Z2P_MAX];
            size_t dl = (size_t)(strrchr_(sp, '/') - sp);
            memcpy(d, sp, dl); d[dl] = 0;
            z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)d, 0700, 0, 0, 0);
            *ret = z2_raw_svc(SYS_openat, AT_FDCWD, (long)sp, O_WRONLY | O_CREAT | O_TRUNC | (flags & O_CLOEXEC), 0644, 0, 0);
            return 1;
        }
        if (is_open) {
            long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)sp, O_RDONLY | (flags & O_CLOEXEC), 0, 0, 0);
            if (fd >= 0) { *ret = fd; return 1; }
        }
    }
    vnet_sysctl_default(h, N);
    if (is_open && !w && g_fakeroot) {  // 本物が読ませないときは既定の値
        long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)h, flags, 0, 0, 0);
        const char *dv = fd == -EACCES ? vnet_sysctl_dflt(h + 14) : 0;
        if (dv) {
            fd = z2_raw_svc(SYS_memfd_create, (long)"z2k-sysctl", (flags & O_CLOEXEC) ? 1 : 0, 0, 0, 0, 0);
            if (fd >= 0) { z2_raw_svc(SYS_write, fd, (long)dv, (long)strlen(dv), 0, 0, 0); z2_raw_svc(SYS_lseek, fd, 0, 0, 0, 0, 0); }
        }
        *ret = fd;
        return 1;
    }
    return 0;
}

// ---- 名前空間の中の TCP・UDP のソケット (§vnet N2) ----
// 最初の名前空間以外のプロセスが socket(AF_INET・AF_INET6, STREAM・DGRAM) を作ると、本物の AF_UNIX の同じ形を作り、
// 抽象名 "\0z2kv/<名前空間の名前>/<id>" に bind して渡す。正体は名前で分かる (fork・exec・dup を越えて表が要らない)。
// bind・listen は IP:port を表に書くだけ。connect は表で相手の待ち受けを探し、その抽象名へ本物の connect をする
// (データは本物の AF_UNIX を通る = 速く、poll・epoll・fork もそのまま)。UDP は相手の抽象名へ sendto し、受けた側は
// 送り主の抽象名から IP:port に戻す。表の項目が生きているかは、同じ抽象名へ bind できるかで確かめる (副作用が無い)
// 名前空間の外の IP へは、外への経路 (ip route add default …) があれば本物の Android のソケットに差し替えて出る (NAT と同じ見え方)。
// ⚠ まだ: ほかの名前空間の IP へ veth・bridge を通って (N3)・ping (ICMP)・RAW・マルチキャスト・ブロードキャスト・
//   非同期の connect は相手が待ち受けていればすぐ繋がる (EINPROGRESS にはならない)
struct vs_un { uint16_t family; char path[108]; };
static uint32_t vs_mkname(struct vs_un *u, const char *nsname, uint32_t id) {
    u->family = 1 /* AF_UNIX */;
    size_t o = 0;
    u->path[o++] = 0;
    memcpy(u->path + o, "z2kv/", 5); o += 5;
    size_t l = strlen(nsname);
    memcpy(u->path + o, nsname, l); o += l;
    u->path[o++] = '/';
    for (int k = 28; k >= 0; k -= 4) u->path[o++] = "0123456789abcdef"[(id >> k) & 15];
    return (uint32_t)(2 + o);
}
static int vs_parse(const struct vs_un *u, uint32_t len, char *ns, uint32_t *id) {
    if (len < 2 + 1 + 5 + 1 + 1 + 8 || len > sizeof(*u) || u->family != 1 || u->path[0] != 0 || memcmp(u->path + 1, "z2kv/", 5)) return 0;
    const char *p = u->path + 6, *end = u->path + (len - 2), *sl = 0;
    for (const char *q = p; q < end; q++) if (*q == '/') sl = q;
    if (!sl || end - sl - 1 != 8 || sl - p >= 48 || sl == p) return 0;
    memcpy(ns, p, (size_t)(sl - p)); ns[sl - p] = 0;
    uint32_t v = 0;
    for (const char *q = sl + 1; q < end; q++) {
        char c = *q;
        v <<= 4;
        if (c >= '0' && c <= '9') v |= (uint32_t)(c - '0'); else if (c >= 'a' && c <= 'f') v |= (uint32_t)(c - 'a' + 10); else return 0;
    }
    *id = v;
    return 1;
}
// fd がこの名前空間の z2k のソケットなら 1 (id を返す)
static int vs_self(long fd, uint32_t *id) {
    struct vs_un u;
    uint32_t l = sizeof(u);
    char ns[48];
    if (z2_raw_svc(SYS_getsockname, fd, (long)&u, (long)&l, 0, 0, 0) < 0) return 0;
    return vs_parse(&u, l, ns, id) && streq(ns, g_net->name);
}
static struct vn_sock *vs_get_t(struct net_ns *N, uint32_t id) {
    for (int k = 0; k < VN_MAXSOCK; k++) if (N->socks[k].used && N->socks[k].id == id) return &N->socks[k];
    return 0;
}
static struct vn_sock *vs_get(uint32_t id) { return vs_get_t(g_net, id); }
static int vs_alive_t(struct net_ns *N, uint32_t id, int type) {  // 同じ名前に bind できなければ、まだ誰かが持っている (抽象名は種類ごとに別なので同じ種類で)
    struct vs_un u;
    uint32_t l = vs_mkname(&u, N->name, id);
    long s = z2_raw_svc(SYS_socket, 1, type | 02000000, 0, 0, 0, 0);
    if (s < 0) return 1;
    long e = z2_raw_svc(SYS_bind, s, (long)&u, l, 0, 0, 0);
    z2_raw_svc(SYS_close, s, 0, 0, 0, 0, 0);
    return e == -EADDRINUSE;
}
static int vs_alive(uint32_t id, int type) { return vs_alive_t(g_net, id, type); }
static struct vn_sock *vs_new(void) {  // ロックを持って呼ぶ
    for (int pass = 0; pass < 2; pass++) {
        for (int k = 0; k < VN_MAXSOCK; k++) if (!g_net->socks[k].used) { memset(&g_net->socks[k], 0, sizeof(g_net->socks[k])); return &g_net->socks[k]; }
        for (int k = 0; k < VN_MAXSOCK; k++) if (!vs_alive(g_net->socks[k].id, g_net->socks[k].type)) g_net->socks[k].used = 0;  // いっぱい: 閉じたものを片付ける
    }
    return 0;
}

// IP (16 バイトの IPv6 の形。IPv4 は ::ffff:a.b.c.d)
static int ip_v4m(const uint8_t *ip) { static const uint8_t p[12] = { 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xff, 0xff }; return !memcmp(ip, p, 12); }
static int ip_any(const uint8_t *ip) { for (int k = 0; k < 16; k++) if (ip[k] && !(ip_v4m(ip) && k < 12)) return 0; return 1; }
static int ip_loop(const uint8_t *ip) {
    if (ip_v4m(ip)) return ip[12] == 127;
    for (int k = 0; k < 15; k++) if (ip[k]) return 0;
    return ip[15] == 1;
}
static void ip_set_v4(uint8_t *ip, const uint8_t *v4) { memset(ip, 0, 10); ip[10] = ip[11] = 0xff; memcpy(ip + 12, v4, 4); }
// この名前空間の IP か (0.0.0.0・:: も 1)
static int vn_ip_local_t(struct net_ns *N, const uint8_t *ip) {
    if (ip_any(ip)) return 1;
    if (ip_loop(ip)) { const struct vn_if *lo = vn_if_by_idx_t(N, 1); return lo && (lo->flags & 1); }
    for (int k = 0; k < VN_MAXADDR; k++) {
        const struct vn_addr *a = &N->addrs[k];
        if (!a->used) continue;
        const struct vn_if *f = vn_if_by_idx_t(N, a->ifidx);
        if (!f || !(f->flags & 1)) continue;
        if (a->family == 2 ? (ip_v4m(ip) && !memcmp(ip + 12, a->addr, 4)) : !memcmp(ip, a->addr, 16)) return 1;
    }
    return 0;
}
static int vn_ip_local(const uint8_t *ip) { return vn_ip_local_t(g_net, ip); }
// sockaddr → IP・port。AF_UNSPEC なら 1
static int vs_sa_in(const unsigned char *sa, uint32_t len, int sockfam, uint8_t *ip, uint16_t *port) {
    if (!sa || len < 2) return -EINVAL;
    uint16_t f = *(const uint16_t *)sa;
    if (f == 0) return 1;
    if (len < 4) return -EINVAL;
    *port = (uint16_t)((sa[2] << 8) | sa[3]);
    if (f == 2) {
        if (len < 16) return -EINVAL;
        if (sockfam == 10) return -EAFNOSUPPORT;  // ⚠ 本物は IPv6 のソケットに IPv4 の形を渡すと EAFNOSUPPORT (bind) か EINVAL
        ip_set_v4(ip, sa + 4);
        return 0;
    }
    if (f == 10) {
        if (len < 24) return -EINVAL;
        if (sockfam == 2) return -EAFNOSUPPORT;
        memcpy(ip, sa + 8, 16);
        return 0;
    }
    return -EAFNOSUPPORT;
}
// IP・port → ソケットの種類の sockaddr。全部の長さを返し、cap まで書く
static uint32_t vs_sa_out(unsigned char *out, uint32_t cap, int sockfam, const uint8_t *ip, uint16_t port) {
    unsigned char b[28];
    memset(b, 0, sizeof(b));
    uint32_t n;
    *(uint16_t *)b = (uint16_t)sockfam;
    b[2] = (uint8_t)(port >> 8); b[3] = (uint8_t)port;
    if (sockfam == 2) { memcpy(b + 4, ip + 12, 4); n = 16; }
    else { memcpy(b + 8, ip, 16); n = 28; }
    if (out) memcpy(out, b, cap < n ? cap : n);
    return n;
}
// bind の重なり (本物の inet6_bind と同じ考え): IPv4 の範囲と IPv6 の範囲ごとに見る。IPv4 のソケットと、IPv6 の
// IPv4 の形 (::ffff:a.b.c.d) は IPv4 だけ。IPv6 の :: は、IPV6_V6ONLY でなければ両方、V6ONLY なら IPv6 だけ。
// ほかの IPv6 のアドレスは IPv6 だけ。同じ範囲を持ち、その範囲で片方が何でも受けるか同じアドレスなら重なる
// ⚠ 1.1.21 までは「どちらかが 0.0.0.0 か :: なら重なる」だけで、nginx (0.0.0.0:80 と V6ONLY の [::]:80 を両方持つ) が
//   コンテナの中で「bind() to [::]:80 failed (98: Address in use)」で起動しなかった (-p の試しが届かなかった本当の理由)
static int ip_v6zero(const uint8_t *ip) { for (int k = 0; k < 16; k++) if (ip[k]) return 0; return 1; }
static int vs_covers4(const uint8_t *ip, int fam, int v6only) { return fam == 2 || ip_v4m(ip) || (ip_v6zero(ip) && !v6only); }
static int vs_covers6(const uint8_t *ip, int fam) { return fam == 10 && !ip_v4m(ip); }
static int vs_any4(const uint8_t *ip) { return ip_v6zero(ip) || (ip_v4m(ip) && !ip[12] && !ip[13] && !ip[14] && !ip[15]); }
static int ip_overlap2(const uint8_t *a, int fa, int oa, const uint8_t *b, int fb, int ob) {
    if (vs_covers4(a, fa, oa) && vs_covers4(b, fb, ob) && (vs_any4(a) || vs_any4(b) || (ip_v4m(a) && ip_v4m(b) && !memcmp(a + 12, b + 12, 4)))) return 1;
    if (vs_covers6(a, fa) && vs_covers6(b, fb) && (ip_v6zero(a) || ip_v6zero(b) || !memcmp(a, b, 16))) return 1;
    return 0;
}
// その type・port・IP に bind しているもの (生きているもの)。v は除く (v は bind する側。その種類と V6ONLY で重なりを見る)
static struct vn_sock *vs_bound_on_t(struct net_ns *N, int type, uint16_t port, const uint8_t *ip, const struct vn_sock *v) {
    int vf = v ? v->family : (ip_v4m(ip) ? 2 : 10), vo = v ? !!(v->fl & VS_V6ONLY) : 0;
    for (int k = 0; k < VN_MAXSOCK; k++) {
        struct vn_sock *e = &N->socks[k];
        if (!e->used || e == v || e->type != type || !(e->fl & VS_BOUND) || e->lport != port ||
            !ip_overlap2(e->lip, e->family, !!(e->fl & VS_V6ONLY), ip, vf, vo)) continue;
        if (!vs_alive_t(N, e->id, e->type)) { e->used = 0; continue; }
        return e;
    }
    return 0;
}
static struct vn_sock *vs_bound_on(int type, uint16_t port, const uint8_t *ip, const struct vn_sock *v) { return vs_bound_on_t(g_net, type, port, ip, v); }
static int vs_autobind(struct vn_sock *v, const uint8_t *ip) {  // ロックを持って呼ぶ。ip は使う送り主の IP (0 = 何でも)
    static const uint8_t any4[16] = { 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xff, 0xff, 0, 0, 0, 0 }, any6[16] = { 0 };
    const uint8_t *src = ip ? ip : v->family == 2 ? any4 : any6;
    for (int t = 0; t < 28232; t++) {
        uint16_t p = (uint16_t)(32768 + (g_net->next_port++ % 28232));
        if (!vs_bound_on(v->type, p, src, v)) {
            memcpy(v->lip, src, 16); v->lport = p; v->fl |= VS_BOUND;
            return 0;
        }
    }
    return -EADDRINUSE;
}
// 待ち受けを探す (生きているもの)
static struct vn_sock *vs_listener_t(struct net_ns *N, const uint8_t *ip, uint16_t port, int fam) {
    for (int k = 0; k < VN_MAXSOCK; k++) {
        struct vn_sock *e = &N->socks[k];
        if (!e->used || e->type != 1 || !(e->fl & VS_LISTEN) || e->lport != port) continue;
        if (!(ip_any(e->lip) || !memcmp(e->lip, ip, 16))) continue;
        if (e->family == 2 && !ip_v4m(ip)) continue;
        if (e->family == 10 && ip_v4m(ip) && (e->fl & VS_V6ONLY)) continue;
        (void)fam;
        if (!vs_alive_t(N, e->id, e->type)) { e->used = 0; continue; }
        return e;
    }
    return 0;
}
static struct vn_sock *vs_listener(const uint8_t *ip, uint16_t port, int fam) { return vs_listener_t(g_net, ip, port, fam); }
static struct vn_sock *vs_dgram_on_t(struct net_ns *N, const uint8_t *ip, uint16_t port) {
    for (int k = 0; k < VN_MAXSOCK; k++) {
        struct vn_sock *e = &N->socks[k];
        if (!e->used || e->type != 2 || !(e->fl & VS_BOUND) || e->lport != port) continue;
        if (!(ip_any(e->lip) || !memcmp(e->lip, ip, 16))) continue;
        if (e->family == 2 && !ip_v4m(ip)) continue;
        if (!vs_alive_t(N, e->id, e->type)) { e->used = 0; continue; }
        return e;
    }
    return 0;
}
static struct vn_sock *vs_dgram_on(const uint8_t *ip, uint16_t port) { return vs_dgram_on_t(g_net, ip, port); }
// 同じ名前空間の IPv4 ループバックで DNS のポートだけを読み替える。net_lock を持って呼ぶ
static uint16_t vs_dns_port(const uint8_t *ip, uint16_t port, int type, int reply) {
    const struct vn_dns_redirect *d = &g_net->dns_redirects[type - 1];
    if (!d->port || port != (reply ? d->port : VN_DNS_PORT) || !ip_v4m(ip) || memcmp(ip + 12, d->ip, 4))
        return port;
    return reply ? VN_DNS_PORT : d->port;
}
// 足した経路のうち ip に当たるもの (既定の経路も) があるか。動いているインターフェースのものだけ
static int vn_route_out_t(struct net_ns *N, const uint8_t *ip) {
    if (vn_is_host(N)) return 1;  // 最初の名前空間に重ねた表: その先は本物のネットワーク (§vnet N4)
    int v4 = ip_v4m(ip);
    for (int k = 0; k < VN_MAXRT; k++) {
        const struct vn_rt *r = &N->rts[k];
        if (!r->used || (r->family == 2) != v4 || (r->type != 1 && r->type != 0)) continue;
        const struct vn_if *f = r->oif ? vn_if_by_idx_t(N, r->oif) : 0;
        if (r->oif && (!f || !vn_running_t(N, f))) continue;
        const uint8_t *d = v4 ? ip + 12 : ip;
        int ok = 1;
        for (int b = 0; b < r->dst_len && ok; b++) if (((r->dst[b / 8] ^ d[b / 8]) >> (7 - b % 8)) & 1) ok = 0;
        if (ok) return 1;
    }
    return 0;
}
static int vn_route_out(const uint8_t *ip) { return vn_route_out_t(g_net, ip); }
// ---- 名前空間どうし (§vnet N3) ----
// アドレス a の網に ip が入っているか (a 自身は除く)
static int vn_addr_net_has(const struct vn_addr *a, const uint8_t *ip) {
    int v4 = ip_v4m(ip);
    if ((a->family == 2) != v4) return 0;
    const uint8_t *d = v4 ? ip + 12 : ip;
    int bl = vn_addr_bytes(a->family);
    if (!memcmp(a->addr, d, bl)) return 0;
    for (int b = 0; b < a->plen; b++) if (((a->addr[b / 8] ^ d[b / 8]) >> (7 - b % 8)) & 1) return 0;
    return 1;
}
static void vn_addr_ip(const struct vn_addr *a, uint8_t *ip) { if (a->family == 2) ip_set_v4(ip, a->addr); else memcpy(ip, a->addr, 16); }
#define VN_EXT ((struct net_ns *)1)   // 外への出口 (最初の名前空間) の向こう
// インターフェース f (表 X の中) で繋がった先の名前空間のうち、ip を持つもの (無ければ 0。出口へ繋がっていれば VN_EXT)
static struct net_ns *vn_link_owner(struct net_ns *X, const struct vn_if *f, const uint8_t *ip) {
    struct net_ns *outs[VN_MAXIF + 1];
    int no = 0, ext = 0;
    struct net_ns *P; int out;
    if (streq(f->kind, "veth")) {
        const struct vn_if *pf = vn_peer_of(X, f, &P, &out);
        if (out) ext = 1;
        if (pf && P) {
            outs[no++] = P;
            if (pf->master)  // 相手が bridge の口: 同じ bridge の口の向こう
                for (int k = 0; k < VN_MAXIF && no < VN_MAXIF; k++) {
                    const struct vn_if *g = &P->ifs[k];
                    if (!g->used || g == pf || g->master != pf->master || !(g->flags & 1)) continue;
                    struct net_ns *Q; int o2;
                    const struct vn_if *qf = vn_peer_of(P, g, &Q, &o2);
                    if (o2) ext = 1;
                    if (qf && Q) outs[no++] = Q;
                }
        }
    } else if (streq(f->kind, "bridge")) {
        for (int k = 0; k < VN_MAXIF && no < VN_MAXIF; k++) {
            const struct vn_if *g = &X->ifs[k];
            if (!g->used || g->master != f->idx || !(g->flags & 1)) continue;
            struct net_ns *Q; int o2;
            const struct vn_if *qf = vn_peer_of(X, g, &Q, &o2);
            if (o2) ext = 1;
            if (qf && Q) outs[no++] = Q;
        }
    }
    for (int k = 0; k < no; k++) if (outs[k] != X && !ip_any(ip) && vn_ip_local_t(outs[k], ip)) return outs[k];
    return ext ? VN_EXT : 0;
}
// 表 X から ip を持つ名前空間を探す。src に送り主に使う X の IP。繋がった網 → gateway の経路の順 (gateway の名前空間から先は depth まで)
static struct net_ns *vn_find_owner(struct net_ns *X, const uint8_t *ip, uint8_t *src, int depth) {
    for (int k = 0; k < VN_MAXADDR; k++) {
        const struct vn_addr *a = &X->addrs[k];
        if (!a->used || !vn_addr_net_has(a, ip)) continue;
        const struct vn_if *f = vn_if_by_idx_t(X, a->ifidx);
        if (!f || !vn_running_t(X, f)) continue;
        struct net_ns *T = vn_link_owner(X, f, ip);
        if (T) { vn_addr_ip(a, src); return T; }
    }
    if (depth <= 0) return 0;
    int v4 = ip_v4m(ip), best = -1;
    for (int k = 0; k < VN_MAXRT; k++) {  // 足した経路のうち一番長く当たる gateway のもの
        const struct vn_rt *r = &X->rts[k];
        if (!r->used || !r->has_gw || (r->family == 2) != v4) continue;
        const uint8_t *d = v4 ? ip + 12 : ip;
        int ok = 1;
        for (int b = 0; b < r->dst_len && ok; b++) if (((r->dst[b / 8] ^ d[b / 8]) >> (7 - b % 8)) & 1) ok = 0;
        if (ok && (best < 0 || r->dst_len > X->rts[best].dst_len)) best = k;
    }
    if (best < 0) return 0;
    uint8_t gw[16], s2[16];
    const struct vn_rt *r = &X->rts[best];
    if (v4) ip_set_v4(gw, r->gw); else memcpy(gw, r->gw, 16);
    struct net_ns *G = vn_find_owner(X, gw, src, 0);  // gateway は繋がった網の中
    if (!G || G == VN_EXT) return G;
    if (vn_ip_local_t(G, ip)) return G;
    struct net_ns *T = vn_find_owner(G, ip, s2, depth - 1);  // gateway の名前空間が先へ送る
    if (T && T != X) return T;
    return vn_route_out_t(G, ip) ? VN_EXT : 0;
}
// 行き先の IP を整える: 0.0.0.0・:: は自分 (本物も自分へ繋がる)。名前空間の IP なら 0、ほかの名前空間なら 3 (*tp に表・src に
// 送り主の IP)、外への経路・出口があれば 2 (本物の Android のソケットで出る = NAT と同じ見え方)、どれでもなければ ENETUNREACH
static int vs_dest3(int fam, uint8_t *ip, struct net_ns **tp, uint8_t *src) {
    if (ip_any(ip)) {
        if (fam == 2 || ip_v4m(ip)) { static const uint8_t lo4[4] = { 127, 0, 0, 1 }; ip_set_v4(ip, lo4); }
        else { memset(ip, 0, 16); ip[15] = 1; }
    }
    if (vn_ip_local(ip)) return 0;
    struct net_ns *T = vn_find_owner(g_net, ip, src, 3);
    if (T == VN_EXT) return 2;
    if (vn_is_host(T)) { if (!vn_ip_local_t(T, ip)) return 2; *tp = T; return 4; }  // 4: *tp は重ねた表 (そこで待つものがあれば 3 と同じく・vs_host_sock)  // 最初の名前空間へ (bridge の向こう): 本物のソケットで出る。重ねた表の IP そのもの (10.88.0.1 など = ホスト) は 4: 本物の 127.0.0.1 へ
    if (T) { *tp = T; return 3; }
    return vn_route_out(ip) ? 2 : -ENETUNREACH;
}
// 宛先 (sockaddr_in・in6) を同じポートの本物のループバックにした写しを out に (vs_dest3 の 4: 重ねた表 host の IP = ホストそのもの)
static const unsigned char *vs_sa_loop(const unsigned char *sa, uint32_t sl, unsigned char *out) {
    uint32_t l = sl > 28 ? 28 : sl;
    memcpy(out, sa, l);
    uint16_t fam = *(const uint16_t *)out;
    if (fam == 2 && l >= 8) { out[4] = 127; out[5] = 0; out[6] = 0; out[7] = 1; }
    else if (fam == 10 && l >= 24) {
        uint8_t *a = out + 8;
        if (ip_v4m(a)) { a[12] = 127; a[13] = 0; a[14] = 0; a[15] = 1; }
        else { memset(a, 0, 16); a[15] = 1; }
    }
    return out;
}
// 抽象名の持ち主の項目 (ほかの名前空間でも。ほかの表はロックを取らずに読む)
static struct vn_sock *vs_peer_ent(const struct vs_un *u, uint32_t l) {
    char ns[48]; uint32_t id;
    if (!vs_parse(u, l, ns, &id)) return 0;
    struct net_ns *T = vn_ns_get(ns);
    return T ? vs_get_t(T, id) : 0;
}
// 相手 (抽象名 u) が 0.0.0.0 に bind していた (busybox の nc・nslookup は先に 0.0.0.0:0 へ bind する) ときの相手の IP: 本物と
// 同じく、相手の名前空間からこちらの IP (me) への経路で決まる送り主の IP にする (1.0.307 は UDP の受け取りだけ・1.0.309 で accept と getpeername も)
static void vs_fix_any_src(const struct vs_un *u, uint32_t l, const uint8_t *me, uint8_t *ip) {
    char sns[48]; uint32_t sid;
    if (!ip_any(ip) || !me || ip_any(me) || !vs_parse(u, l, sns, &sid)) return;
    struct net_ns *S = vn_ns_get(sns);
    uint8_t src[16];
    if (S == g_net) memcpy(ip, me, 16);
    else if (S) { struct net_ns *O = vn_find_owner(S, me, src, 3); if (O && O != VN_EXT) memcpy(ip, src, 16); }
}
// 外へ出るソケット: fd を本物の AF_INET・AF_INET6 の同じ形に差し替える (O_NONBLOCK・FD_CLOEXEC は引き継ぐ)。
// IPv6 のソケットで IPv4 の行き先 (::ffff:) へも、そのまま本物の IPv6 で出る。⚠ 差し替える前の setsockopt は消える
static long vs_go_real(long fd, int family, int type) {
    long fl = z2_raw_svc(SYS_fcntl, fd, 3 /* F_GETFL */, 0, 0, 0, 0), fdf = z2_raw_svc(SYS_fcntl, fd, 1 /* F_GETFD */, 0, 0, 0, 0);
    long s = z2_raw_svc(SYS_socket, family, type | 02000000, 0, 0, 0, 0);
    if (s < 0) return s;
    if (fl >= 0 && (fl & 04000)) z2_raw_svc(SYS_fcntl, s, 4 /* F_SETFL */, 04000, 0, 0, 0);
    long e = z2_raw_svc(SYS_dup3, s, fd, (fdf >= 0 && (fdf & 1)) ? 02000000 : 0, 0, 0, 0);
    z2_raw_svc(SYS_close, s, 0, 0, 0, 0, 0);
    return e < 0 ? e : 0;
}
static void vs_src_for(const uint8_t *dst, uint8_t *src) {  // 送り主の IP: 自分へなので行き先と同じ
    memcpy(src, dst, 16);
}

// 名前空間の中のインターフェースの ioctl (struct ifreq: 名前 16 バイト + 中身)。本物に送ると Android の表を見て、
// SIOCS* は断られる (EPERM)。z2k の表から答える。受け持ったら 1 (r[0] に答え)
#define VN_IOCTL_N 9
static const uint32_t vn_ioctl_reqs[VN_IOCTL_N] = {
    0x8910 /* SIOCGIFNAME */, 0x8913 /* SIOCGIFFLAGS */, 0x8914 /* SIOCSIFFLAGS */, 0x8915 /* SIOCGIFADDR */,
    0x8921 /* SIOCGIFMTU */, 0x8922 /* SIOCSIFMTU */, 0x8927 /* SIOCGIFHWADDR */, 0x8933 /* SIOCGIFINDEX */,
    0x8942 /* SIOCGIFTXQLEN */,
};
static int vn_ioctl(unsigned long long *r) {
    uint32_t req = (uint32_t)r[1];
    int k = 0;
    while (k < VN_IOCTL_N && vn_ioctl_reqs[k] != req) k++;
    if (k == VN_IOCTL_N) return 0;
    unsigned char *ifr = (unsigned char *)r[2];
    if (!ifr) { r[0] = (unsigned long long)-EFAULT; return 1; }
    long e = 0;
    net_lock();
    struct vn_if *f;
    if (req == 0x8910) f = vn_if_by_idx(*(const int32_t *)(ifr + 16));
    else { char nm[16]; memcpy(nm, ifr, 15); nm[15] = 0; f = vn_if_by_name(nm); }
    if (!f) e = -ENODEV;
    else switch (req) {
    case 0x8910: memset(ifr, 0, 16); memcpy(ifr, f->name, strlen(f->name)); break;
    case 0x8913: {
        uint32_t fl = f->flags;
        if (vn_running(f)) fl |= 0x40 /* RUNNING */;
        *(uint16_t *)(ifr + 16) = (uint16_t)fl;
        break;
    }
    case 0x8914:  // 決まるのは UP だけ (netlink の vn_setlink と同じ)
        f->flags = (f->flags & ~1u) | (*(const uint16_t *)(ifr + 16) & 1u);
        if ((f->flags & 1) && f->type == 772) vn_lo_up(f);
        __atomic_add_fetch(&g_net->gen, 1, __ATOMIC_RELEASE);
        break;
    case 0x8915: {  // 最初の IPv4 のアドレス (sockaddr_in)
        e = -EADDRNOTAVAIL;
        for (int a = 0; a < VN_MAXADDR; a++) {
            const struct vn_addr *x = &g_net->addrs[a];
            if (!x->used || x->ifidx != f->idx || x->family != 2) continue;
            memset(ifr + 16, 0, 16);
            *(uint16_t *)(ifr + 16) = 2; memcpy(ifr + 20, x->addr, 4);
            e = 0;
            break;
        }
        break;
    }
    case 0x8921: *(int32_t *)(ifr + 16) = (int32_t)f->mtu; break;
    case 0x8922: {
        int32_t m = *(const int32_t *)(ifr + 16);
        if (m < 68 || m > 65536) e = -EINVAL;
        else { f->mtu = (uint32_t)m; __atomic_add_fetch(&g_net->gen, 1, __ATOMIC_RELEASE); }
        break;
    }
    case 0x8927: memset(ifr + 16, 0, 16); *(uint16_t *)(ifr + 16) = f->type; memcpy(ifr + 18, f->mac, 6); break;
    case 0x8933: *(int32_t *)(ifr + 16) = f->idx; break;
    case 0x8942: *(int32_t *)(ifr + 16) = 1000; break;  // netlink の IFLA_TXQLEN と同じ (busybox の ip link が読む)
    }
    net_unlock();
    r[0] = (unsigned long long)e;
    return 1;
}

// 今の表 (g_net) のソケットの代わり (AF_UNIX を表の抽象名に bind したもの) を作る。fd か負の値
static long vs_mksock(int dom, int base, long tf) {
    long fd = z2_raw_svc(SYS_socket, 1 /* AF_UNIX */, base | tf, 0, 0, 0, 0);
    if (fd < 0) return fd;
    net_lock();
    struct vn_sock *v = vs_new();
    long e = v ? -EADDRINUSE : -ENOBUFS;
    for (int t = 0; v && t < 16 && e == -EADDRINUSE; t++) {
        struct vs_un u;
        uint32_t i2 = ++g_net->next_id, l = vs_mkname(&u, g_net->name, i2);
        e = z2_raw_svc(SYS_bind, fd, (long)&u, l, 0, 0, 0);
        if (e == 0) { v->used = 1; v->id = i2; v->family = (uint8_t)dom; v->type = (uint8_t)base; v->fl = 0; }
    }
    net_unlock();
    if (e < 0) { z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); return e; }
    return fd;
}
static int vs_handle(long nr, unsigned long long *r);
static int g_loop_udp_bound;  // このプロセスで仮想の IPv4 ループバックに UDP を bind した
// ---- 最初の名前空間のプロセスが、重ねた表 host の IP に bind する (§vnet N5・1.0.307) ----
// aardvark-dns は bridge の入口の IP (172.30.99.1:53 など) で待つが、その IP は本物の Android には無い (EADDRNOTAVAIL)。
// その IP への bind は、そのソケットを host の表のソケットの代わり (AF_UNIX) に差し替えてから表に載せる
// (番号の低いポートも表の中なので権限は要らない)。名前空間の中から重ねた表の IP:port へ送る・繋ぐと、
// そこで待つものがあれば表のソケットへ (vs_host_sock)、無ければ今までどおり本物の 127.0.0.1 へ (vs_dest3 の 4)。
// 差し替えたソケットの送受信・名前は、そのソケットのときだけ host の表を今の表にして vs_handle が受ける (g_vhost_vs)。
// ⚠ その間 g_net はプロセスで 1 つなので、同時にほかのスレッドが受ける syscall も host の表を見る (表のソケットでなければ素通り)。
//   TCP を bind したときは listen・accept・accept4 のフィルタを全部のスレッドへ足す (1.0.309・TSYNC。tokio は別のスレッドで accept し、
//   AF_UNIX の相手の名前を渡すと Rust は受けられない)。足せなければ (合わせられないスレッド) 今までどおり本物の 127.0.0.1 へ
static int g_vhost_vs;  // このプロセスは host の表のソケットを持つ (fork で写る・exec で消える)
static int g_vhost_tcpf;  // 上の listen・accept のフィルタを入れた (fork で写る。exec の後は入れ直す: フィルタは残るが受けても害は無い)
static int vnet_host_tcp_filter(void) {
    if (g_vhost_tcpf) return 0;
    static const int nrs[] = { SYS_listen, SYS_accept, SYS_accept4 };
    int e = z2trap_install_filter_tsync(nrs, 3, Z2K_TAG);
    if (e == 0) g_vhost_tcpf = 1;
    return e;
}
static int vn_ip_hostaddr(struct net_ns *N, const uint8_t *ip) {  // 表のインターフェースのアドレスそのもの (0.0.0.0・127.x は違う)
    if (ip_any(ip) || ip_loop(ip)) return 0;
    for (int k = 0; k < VN_MAXADDR; k++) {
        const struct vn_addr *a = &N->addrs[k];
        if (!a->used) continue;
        if (a->family == 2 ? (ip_v4m(ip) && !memcmp(ip + 12, a->addr, 4)) : !memcmp(ip, a->addr, 16)) return 1;
    }
    return 0;
}
// 重ねた表 T の ip:port で待つソケットがあるか (ロックを取らずに見るだけ。繋ぐときに取り直して確かめる)
static int vs_host_sock(struct net_ns *T, int type, const uint8_t *ip, uint16_t port) {
    for (int k = 0; k < VN_MAXSOCK; k++) {
        const struct vn_sock *e = &T->socks[k];
        if (!e->used || e->type != type || !(e->fl & VS_BOUND) || e->lport != port) continue;
        if (type == 1 && !(e->fl & VS_LISTEN)) continue;
        if (ip_any(e->lip) || !memcmp(e->lip, ip, 16)) return 1;
    }
    return 0;
}
static int vnet_host_bind(unsigned long long *r) {
    if (g_net || !r[1] || r[2] < 16) return 0;
    uint16_t fam = *(const uint16_t *)r[1];
    if (fam != 2 && fam != 10) return 0;
    uint8_t ip[16]; uint16_t port = 0;
    if (vs_sa_in((const unsigned char *)r[1], (uint32_t)r[2], fam, ip, &port) != 0) return 0;
    struct net_ns *H = vn_host(0);
    if (!H || !vn_ip_hostaddr(H, ip)) return 0;
    long fd = (long)(int)r[0];
    int type = 0, dom = 0; uint32_t tl = 4, dl = 4;
    if (z2_raw_svc(SYS_getsockopt, fd, 1 /* SOL_SOCKET */, 3 /* SO_TYPE */, (long)&type, (long)&tl, 0) < 0 ||
        z2_raw_svc(SYS_getsockopt, fd, 1, 39 /* SO_DOMAIN */, (long)&dom, (long)&dl, 0) < 0) return 0;
    if ((type != 1 && type != 2) || (dom != 2 && dom != 10)) return 0;
    if (type == 1 && vnet_host_tcp_filter() != 0) return 0;  // TCP は listen・accept を受けられるときだけ (上の ⚠)
    long fl = z2_raw_svc(SYS_fcntl, fd, 3 /* F_GETFL */, 0, 0, 0, 0), fdf = z2_raw_svc(SYS_fcntl, fd, 1 /* F_GETFD */, 0, 0, 0, 0);
    void *t = vnet_tmp_push(H);  // このスレッドだけ
    long s2 = vs_mksock(dom, type, (fl > 0 && (fl & 04000)) ? 04000 : 0);
    long e = s2 < 0 ? s2 : z2_raw_svc(SYS_dup3, s2, fd, (fdf > 0 && (fdf & 1)) ? O_CLOEXEC : 0, 0, 0, 0);
    if (s2 >= 0) z2_raw_svc(SYS_close, s2, 0, 0, 0, 0, 0);
    if (e >= 0) g_vhost_vs = 1;  // 差し替えた (この後の送受信は表のソケットとして受ける)
    if (e >= 0 && !vs_handle(SYS_bind, r)) e = -EINVAL;
    if (e < 0) r[0] = (unsigned long long)e;  // (成功したときは vs_handle が r[0] に答えを入れた)
    vnet_tmp_pop(t);
    return 1;
}
// 最初の名前空間のプロセスが、bridge の向こうの名前空間の IP へ connect する (1.0.321。本物は docker0 などを通って届く):
// Docker の -p は docker-proxy がホストで待ち、受けた接続を自分で 172.17.0.2:80 などへ繋ぐ。本物の Android のソケットだと
// その IP は外へ出て届かないので、bind と同じくソケットを host の表のソケットの代わりに差し替え、§vnet の connect で中の待ち受けへ
// 繋ぐ。行き先がほかの名前空間 (vs_dest3 の 3) で、まだ本物のアドレスに bind していないソケットだけ
static int vnet_host_connect(unsigned long long *r) {
    if (g_net || !r[1] || r[2] < 16) return 0;
    uint16_t fam = *(const uint16_t *)r[1];
    if (fam != 2 && fam != 10) return 0;
    struct net_ns *H = vn_host(0);
    if (!H) return 0;
    long fd = (long)(int)r[0];
    int type = 0, dom = 0; uint32_t tl = 4, dl = 4;
    if (z2_raw_svc(SYS_getsockopt, fd, 1 /* SOL_SOCKET */, 3 /* SO_TYPE */, (long)&type, (long)&tl, 0) < 0 ||
        z2_raw_svc(SYS_getsockopt, fd, 1, 39 /* SO_DOMAIN */, (long)&dom, (long)&dl, 0) < 0) return 0;
    if ((type != 1 && type != 2) || (dom != 2 && dom != 10)) return 0;
    uint8_t ip[16], src[16]; uint16_t port = 0;
    if (vs_sa_in((const unsigned char *)r[1], (uint32_t)r[2], dom, ip, &port) != 0) return 0;
    unsigned char sn[28]; uint32_t snl = sizeof(sn);
    if (z2_raw_svc(SYS_getsockname, fd, (long)sn, (long)&snl, 0, 0, 0) < 0 || snl < 4 || sn[2] || sn[3]) return 0;  // 本物のポートに bind 済み
    struct net_ns *T = 0;
    void *t = vnet_tmp_push(H);  // このスレッドだけ (1.1.1 までは g_net を書き換えて、同時に connect したスレッドが落ちた)
    net_lock();
    int d = vs_dest3(dom, ip, &T, src);
    net_unlock();
    if (d != 3) { vnet_tmp_pop(t); return 0; }
    long fl = z2_raw_svc(SYS_fcntl, fd, 3 /* F_GETFL */, 0, 0, 0, 0), fdf = z2_raw_svc(SYS_fcntl, fd, 1 /* F_GETFD */, 0, 0, 0, 0);
    long s2 = vs_mksock(dom, type, (fl > 0 && (fl & 04000)) ? 04000 : 0);
    long e = s2 < 0 ? s2 : z2_raw_svc(SYS_dup3, s2, fd, (fdf > 0 && (fdf & 1)) ? O_CLOEXEC : 0, 0, 0, 0);
    if (s2 >= 0) z2_raw_svc(SYS_close, s2, 0, 0, 0, 0, 0);
    if (e >= 0) g_vhost_vs = 1;
    if (e >= 0 && !vs_handle(SYS_connect, r)) e = -EINVAL;
    if (e < 0) r[0] = (unsigned long long)e;
    vnet_tmp_pop(t);
    return 1;
}
static int vnet_host_vs(long nr, unsigned long long *r) {
    if (g_net || !g_vhost_vs) return 0;
    switch (nr) {
    case SYS_bind: case SYS_connect: case SYS_getsockname: case SYS_getpeername: case SYS_sendto: case SYS_recvfrom:
    case SYS_sendmsg: case SYS_recvmsg: case SYS_setsockopt: case SYS_getsockopt: case SYS_listen: case SYS_accept: case SYS_accept4: break;
    default: return 0;
    }
    struct net_ns *H = vn_host(0);
    if (!H) return 0;
    uint32_t id;
    void *t = vnet_tmp_push(H);  // このスレッドだけ
    int h = vs_self((long)(int)r[0], &id) && vs_handle(nr, r);
    vnet_tmp_pop(t);
    return h;
}

// 内蔵 DNS は名前空間内で UDP を bind し、そこを出てから IP_PKTINFO を設定して送受信する。
// DNS 規則が指す仮想ループバックのソケットにだけ、bind した名前空間の表を使う。
static int vnet_loop_dns(long nr, unsigned long long *r) {
    switch (nr) {
    case SYS_recvmsg: case SYS_sendmsg: case SYS_recvfrom: case SYS_sendto: break;
    case SYS_setsockopt:
        if ((int)r[1] != 0 /* IPPROTO_IP */ || (int)r[2] != VN_IP_PKTINFO ||
            !r[3] || (uint32_t)r[4] < sizeof(int)) return 0;
        break;
    default: return 0;
    }
    if (!__atomic_load_n(&g_loop_udp_bound, __ATOMIC_RELAXED)) return 0;
    struct vs_un u;
    uint32_t len = sizeof(u), id;
    char name[48];
    if (z2_raw_svc(SYS_getsockname, (long)(int)r[0], (long)&u, (long)&len, 0, 0, 0) < 0 ||
        !vs_parse(&u, len, name, &id)) return 0;
    struct net_ns *N = vn_ns_get(name);
    if (!N || N == g_net || vn_is_host(N)) return 0;
    ns_lock(&N->lock);
    const struct vn_sock *v = vs_get_t(N, id);
    const struct vn_dns_redirect *d = &N->dns_redirects[1];
    int dns = v && v->type == 2 && (v->fl & VS_BOUND) && d->port && v->lport == d->port &&
              ip_v4m(v->lip) && !memcmp(v->lip + 12, d->ip, 4);
    ns_unlock(&N->lock);
    if (!dns) return 0;
    // 返信に使う送信元はこのソケットの bind 先で決まる。AF_UNIX 側に IP_PKTINFO の設定は要らない。
    void *t = vnet_tmp_push(N);
    int handled = g_net == N && vs_handle(nr, r);
    vnet_tmp_pop(t);
    return handled;
}

static long vs_filter(void) {  // 名前空間の中のプロセス (と子孫) のソケットを捕まえる
    int slot = vnet_ov();
    if (g_vs_filter || (slot >= 0 && g_nsov[slot].socket_filter)) return 0;
    // bind・connect・getsockname・getpeername・sendmsg・recvmsg・宛先付きの sendto/recvfrom は rootfs のときもう捕まえている
    static const int nrs[] = { SYS_socket, SYS_listen, SYS_accept, SYS_accept4, SYS_setsockopt, SYS_getsockopt };
    if (z2trap_install_filter(nrs, 6, Z2K_TAG) != 0) return -ENOMEM;
    // インターフェースの ioctl (vn_ioctl)。crun は新しい名前空間の lo を SIOCSIFFLAGS で上げる (Podman の --network none)
    if (z2trap_install_argtrap(SYS_ioctl, 1, vn_ioctl_reqs, VN_IOCTL_N, Z2K_TAG) != 0) return -ENOMEM;
    // seccomp は呼び出したスレッドに入る。別のスレッドが名前空間に入るときも、そのスレッドに入れる。
    if (slot >= 0) g_nsov[slot].socket_filter = 1;
    else g_vs_filter = 1;
    return 0;
}

// 名前空間の中のソケットの syscall。受け持ったら 1 (r[0] に答え)
static int vs_handle(long nr, unsigned long long *r) {
    if (!g_net) return 0;
    uint32_t id;
    switch (nr) {
    case SYS_ioctl: return vn_ioctl(r);
    case SYS_socket: {  // socket(domain, type, protocol)
        long dom = (long)(int)r[0], ty = (long)(int)r[1], pr = (long)(int)r[2];
        if (dom != 2 && dom != 10) return 0;
        int base = (int)(ty & 0xf);
        long tf = ty & (04000 /* SOCK_NONBLOCK */ | 02000000 /* SOCK_CLOEXEC */);
        if (base == 3 /* RAW */) { r[0] = (unsigned long long)-EPERM; return 1; }
        if (base != 1 && base != 2) { r[0] = (unsigned long long)-94 /* ESOCKTNOSUPPORT */; return 1; }
        if (base == 2 && (pr == 1 || pr == 58)) { r[0] = (unsigned long long)-EACCES; return 1; }  // ⚠ ping (ICMP) は N3
        if ((base == 1 && pr && pr != 6) || (base == 2 && pr && pr != 17)) { r[0] = (unsigned long long)-93 /* EPROTONOSUPPORT */; return 1; }
        r[0] = (unsigned long long)vs_mksock((int)dom, base, tf);
        return 1;
    }
    case SYS_bind: {
        if (!vs_self((long)(int)r[0], &id)) return 0;
        uint8_t ip[16]; uint16_t port = 0;
        long e = 0;
        net_lock();
        struct vn_sock *v = vs_get(id);
        if (!v) e = -EBADF;
        else if (v->fl & VS_BOUND) e = -EINVAL;
        else if ((e = vs_sa_in((const unsigned char *)r[1], (uint32_t)r[2], v->family, ip, &port)) == 1) e = -EAFNOSUPPORT;
        else if (e == 0 && !vn_ip_local(ip)) e = -EADDRNOTAVAIL;
        else if (e == 0 && port == 0) e = vs_autobind(v, ip);
        else if (e == 0 && vs_bound_on(v->type, port, ip, v)) e = -EADDRINUSE;
        else if (e == 0) { memcpy(v->lip, ip, 16); v->lport = port; v->fl |= VS_BOUND; }
        if (e == 0 && v->type == 2 && ip_v4m(ip) && ip[12] == 127)
            __atomic_store_n(&g_loop_udp_bound, 1, __ATOMIC_RELAXED);
        net_unlock();
        r[0] = (unsigned long long)e;
        return 1;
    }
    case SYS_listen: {  // listen
        if (!vs_self((long)(int)r[0], &id)) return 0;
        long e = 0;
        net_lock();
        struct vn_sock *v = vs_get(id);
        if (!v) e = -EBADF;
        else if (v->type != 1) e = -EOPNOTSUPP;
        else if (!(v->fl & VS_BOUND)) e = vs_autobind(v, 0);
        if (e == 0) e = z2_raw_svc(SYS_listen, (long)(int)r[0], (long)(int)r[1], 0, 0, 0, 0);
        if (e == 0) v->fl |= VS_LISTEN;
        net_unlock();
        r[0] = (unsigned long long)e;
        return 1;
    }
    case SYS_connect: {
        long fd = (long)(int)r[0];
        if (!vs_self(fd, &id)) return 0;
        uint8_t ip[16], src[16]; uint16_t port = 0;
        struct vs_un tu; uint32_t tl = 0;
        long e;
        net_lock();
        struct vn_sock *v = vs_get(id);
        if (!v) { net_unlock(); r[0] = (unsigned long long)-EBADF; return 1; }
        e = vs_sa_in((const unsigned char *)r[1], (uint32_t)r[2], v->family, ip, &port);
        if (e == 1) {  // AF_UNSPEC: UDP の相手を外す
            v->fl &= ~VS_CONN;
            net_unlock();
            struct { uint16_t f; } un = { 0 };
            z2_raw_svc(SYS_connect, fd, (long)&un, sizeof(un), 0, 0, 0);
            r[0] = 0;
            return 1;
        }
        if (e == 0 && v->type == 1 && (v->fl & VS_CONN)) e = -106 /* EISCONN */;
        struct net_ns *T = 0;
        uint8_t xsrc[16];
        if (e == 0) e = vs_dest3(v->family, ip, &T, xsrc);
        if (e == 4 && T && vs_host_sock(T, v->type, ip, port)) e = 3;  // 重ねた表の IP で待つもの (§vnet N5)
        if (e == 3) {  // ほかの名前空間: そこの待ち受けを探す (ロックは 1 つずつ)
            int ty = v->type;
            net_unlock();
            ns_lock(&T->lock);
            struct vn_sock *t3 = ty == 1 ? vs_listener_t(T, ip, port, 0) : vs_dgram_on_t(T, ip, port);
            if (t3) tl = vs_mkname(&tu, T->name, t3->id);
            ns_unlock(&T->lock);
            net_lock();
            v = vs_get(id);
            e = !v ? -EBADF : (!tl && ty == 1) ? -ECONNREFUSED : 0;
            if (e == 0 && !(v->fl & VS_BOUND)) e = vs_autobind(v, xsrc);
            if (e == 0) { memcpy(v->rip, ip, 16); v->rport = port; v->fl |= VS_CONN; }
            net_unlock();
            if (e == 0 && tl) {
                e = z2_raw_svc(SYS_connect, fd, (long)&tu, tl, 0, 0, 0);
                if (e == -EAGAIN) e = -EINPROGRESS;
                if (e < 0 && ty == 1) { net_lock(); struct vn_sock *w = vs_get(id); if (w) w->fl &= ~VS_CONN; net_unlock(); if (e == -ENOENT) e = -ECONNREFUSED; }
                if (ty == 2 && e < 0) e = 0;
            }
            r[0] = (unsigned long long)e;
            return 1;
        }
        if (e == 2 || e == 4) {  // 外へ: 本物のソケットにして本物の connect (非同期の connect もそのまま)。4 はホストの 127.0.0.1 へ
            int fam = v->family, ty = v->type;
            v->used = 0;
            net_unlock();
            unsigned char lb[28];
            const unsigned char *dst = e == 4 ? vs_sa_loop((const unsigned char *)r[1], (uint32_t)r[2], lb) : (const unsigned char *)r[1];
            long ge = vs_go_real(fd, fam, ty);
            r[0] = (unsigned long long)(ge < 0 ? ge : z2_raw_svc(SYS_connect, fd, (long)dst, (long)r[2], 0, 0, 0));
            return 1;
        }
        struct vn_sock *t = 0;
        if (e == 0) {
            uint16_t dst_port = vs_dns_port(ip, port, v->type, 0);
            t = v->type == 1 ? vs_listener(ip, dst_port, v->family) : vs_dgram_on(ip, dst_port);
            if (!t && v->type == 1) e = -ECONNREFUSED;
        }
        if (e == 0 && !(v->fl & VS_BOUND)) { vs_src_for(ip, src); e = vs_autobind(v, src); }
        if (e == 0) { memcpy(v->rip, ip, 16); v->rport = port; v->fl |= VS_CONN; if (t) tl = vs_mkname(&tu, g_net->name, t->id); }
        net_unlock();
        if (e == 0 && tl) {
            e = z2_raw_svc(SYS_connect, fd, (long)&tu, tl, 0, 0, 0);
            if (e == -EAGAIN) e = -EINPROGRESS;  // ⚠ 待ち受けの列がいっぱい
            if (e < 0 && v->type == 1) { net_lock(); struct vn_sock *w = vs_get(id); if (w) w->fl &= ~VS_CONN; net_unlock(); if (e == -ENOENT) e = -ECONNREFUSED; }
            if (v->type == 2 && e < 0) e = 0;  // UDP の connect は相手が居なくても通る
        }
        r[0] = (unsigned long long)e;
        return 1;
    }
    case SYS_accept: case SYS_accept4: {  // accept(fd, addr, len)・accept4(…, flags)
        long fd = (long)(int)r[0];
        if (!vs_self(fd, &id)) return 0;
        struct vs_un pu; uint32_t pl = sizeof(pu);
        long nf = z2_raw_svc(SYS_accept4, fd, (long)&pu, (long)&pl, nr == SYS_accept4 ? (long)(int)r[3] : 0, 0, 0);
        if (nf >= 0 && r[1] && r[2]) {
            uint8_t ip[16]; uint16_t port = 0; int fam = 2;
            static const uint8_t lo4[4] = { 127, 0, 0, 1 };
            ip_set_v4(ip, lo4);
            uint32_t cid;
            net_lock();
            struct vn_sock *v = vs_get(id), *c = vs_peer_ent(&pu, pl);
            (void)cid;
            if (v) fam = v->family;
            if (c) { memcpy(ip, c->lip, 16); port = c->lport; vs_fix_any_src(&pu, pl, c->rip, ip); }
            net_unlock();
            uint32_t *ul = (uint32_t *)r[2];
            *ul = vs_sa_out((unsigned char *)r[1], *ul, fam, ip, port);
        }
        r[0] = (unsigned long long)nf;
        return 1;
    }
    case SYS_getsockname: case SYS_getpeername: {
        long fd = (long)(int)r[0];
        if (!vs_self(fd, &id)) return 0;
        uint8_t ip[16]; uint16_t port = 0;
        memset(ip, 0, 16);
        long e = 0;
        struct vs_un pu; uint32_t pl = sizeof(pu);
        int haspeer = z2_raw_svc(SYS_getpeername, fd, (long)&pu, (long)&pl, 0, 0, 0) == 0;
        uint32_t cid;
        net_lock();
        struct vn_sock *v = vs_get(id);
        int fam = v ? v->family : 2;
        if (!v) e = -EBADF;
        else if ((v->fl & VS_LISTEN) && haspeer) {  // accept で受けた側: 自分は相手の繋いだ先・相手は相手のソケット
            struct vn_sock *c = vs_peer_ent(&pu, pl);
            (void)cid;
            if (nr == SYS_getsockname) { memcpy(ip, c ? c->rip : v->lip, 16); port = v->lport; }
            else if (c) { memcpy(ip, c->lip, 16); port = c->lport; vs_fix_any_src(&pu, pl, c->rip, ip); }
            else e = -ENOTCONN;
        } else if (nr == SYS_getsockname) {
            if (v->fl & VS_BOUND) { memcpy(ip, v->lip, 16); port = v->lport; }
            else if (fam == 2) { static const uint8_t z4[4] = { 0 }; ip_set_v4(ip, z4); }
        } else if (v->fl & VS_CONN) { memcpy(ip, v->rip, 16); port = v->rport; }
        else e = -ENOTCONN;
        net_unlock();
        if (e == 0 && r[1] && r[2]) { uint32_t *ul = (uint32_t *)r[2]; *ul = vs_sa_out((unsigned char *)r[1], *ul, fam, ip, port); }
        else if (e == 0) e = -EFAULT;
        r[0] = (unsigned long long)e;
        return 1;
    }
    case SYS_sendto: case SYS_sendmsg: {
        long fd = (long)(int)r[0];
        if (!vs_self(fd, &id)) return 0;
        unsigned char *m = nr == SYS_sendmsg ? (unsigned char *)r[1] : 0;
        const unsigned char *sa = nr == SYS_sendto ? (const unsigned char *)r[4] : m ? *(const unsigned char **)m : 0;
        uint32_t sl = nr == SYS_sendto ? (uint32_t)r[5] : m ? *(uint32_t *)(m + 8) : 0;
        if (!sa) return 0;  // 宛先なし: 本物のまま
        struct vs_un tu; uint32_t tl = 0;
        long e = 0;
        int dgram = 0;
        net_lock();
        struct vn_sock *v = vs_get(id);
        if (v && v->type == 2) {
            dgram = 1;
            uint8_t ip[16], src[16]; uint16_t port = 0;
            e = vs_sa_in(sa, sl, v->family, ip, &port);
            if (e == 1) e = -EINVAL;
            struct net_ns *T = 0;
            uint8_t xsrc[16];
            if (e == 0) e = vs_dest3(v->family, ip, &T, xsrc);
            if (e == 4 && T && vs_host_sock(T, 2, ip, port)) e = 3;  // 重ねた表の IP で待つもの (§vnet N5)
            if (e == 3) {  // ほかの名前空間の UDP
                if (!(v->fl & VS_BOUND)) e = vs_autobind(v, xsrc); else e = 0;
                net_unlock();
                if (e == 0) {
                    ns_lock(&T->lock);
                    struct vn_sock *t3 = vs_dgram_on_t(T, ip, port);
                    if (t3) tl = vs_mkname(&tu, T->name, t3->id);
                    ns_unlock(&T->lock);
                }
                net_lock();
            }
            if (e == 2 || e == 4) {  // 外へ: 本物の UDP にして本物に送る (この後の受け取りも本物)。4 はホストの 127.0.0.1 へ
                int fam = v->family;
                v->used = 0;
                net_unlock();
                unsigned char lb[28];
                const unsigned char *dst = e == 4 ? vs_sa_loop(sa, sl, lb) : sa;
                long ge = vs_go_real(fd, fam, 2);
                if (ge < 0) { r[0] = (unsigned long long)ge; return 1; }
                if (nr == SYS_sendto) r[0] = (unsigned long long)z2_raw_svc(SYS_sendto, fd, (long)r[1], (long)r[2], (long)(int)r[3], (long)dst, (long)r[5]);
                else {
                    const void *on = *(const void **)m;
                    *(const void **)m = dst;  // msg_name だけ差し替えて戻す
                    r[0] = (unsigned long long)z2_raw_svc(SYS_sendmsg, fd, (long)r[1], (long)(int)r[2], 0, 0, 0);
                    *(const void **)m = on;
                }
                return 1;
            }
            if (e == 0 && !(v->fl & VS_BOUND)) { vs_src_for(ip, src); e = vs_autobind(v, src); }
            struct vn_sock *t = e == 0 && !T ? vs_dgram_on(ip, vs_dns_port(ip, port, 2, 0)) : 0;
            if (t) tl = vs_mkname(&tu, g_net->name, t->id);
        }
        net_unlock();
        if (e < 0) { r[0] = (unsigned long long)e; return 1; }
        long len = 0;
        if (dgram && !tl) {  // 受け手が居ない UDP は黙って捨てる (本物と同じく送れたことに)
            if (nr == SYS_sendto) len = (long)r[2];
            else { const struct z2_msghdr *mh = (const struct z2_msghdr *)m; for (unsigned long k = 0; k < mh->iovlen; k++) len += (long)mh->iov[k].len; }
            r[0] = (unsigned long long)len;
            return 1;
        }
        if (nr == SYS_sendto) {
            long rr = z2_raw_svc(SYS_sendto, fd, (long)r[1], (long)r[2], (long)(int)r[3], tl ? (long)&tu : 0, tl ? (long)tl : 0);
            if (rr == -ECONNREFUSED && dgram) rr = (long)r[2];
            r[0] = (unsigned long long)rr;
        } else {
            void *on = *(void **)m; uint32_t ol = *(uint32_t *)(m + 8);
            *(void **)m = tl ? (void *)&tu : 0; *(uint32_t *)(m + 8) = tl;
            long rr = z2_raw_svc(SYS_sendmsg, fd, (long)m, (long)(int)r[2], 0, 0, 0);
            *(void **)m = on; *(uint32_t *)(m + 8) = ol;
            r[0] = (unsigned long long)rr;
        }
        return 1;
    }
    case SYS_recvfrom: case SYS_recvmsg: {
        long fd = (long)(int)r[0];
        if (!vs_self(fd, &id)) return 0;
        unsigned char *m = nr == SYS_recvmsg ? (unsigned char *)r[1] : 0;
        unsigned char *ua = nr == SYS_recvfrom ? (unsigned char *)r[4] : m ? *(unsigned char **)m : 0;
        uint32_t *ulp = nr == SYS_recvfrom ? (uint32_t *)r[5] : m ? (uint32_t *)(m + 8) : 0;
        if (!ua || !ulp) return 0;
        uint32_t ucap = *ulp;
        struct vs_un pu; uint32_t pl = sizeof(pu);
        long rr;
        if (nr == SYS_recvfrom) rr = z2_raw_svc(SYS_recvfrom, fd, (long)r[1], (long)r[2], (long)(int)r[3], (long)&pu, (long)&pl);
        else {
            *(void **)m = &pu; *(uint32_t *)(m + 8) = sizeof(pu);
            rr = z2_raw_svc(SYS_recvmsg, fd, (long)m, (long)(int)r[2], 0, 0, 0);
            pl = *(uint32_t *)(m + 8);
            *(void **)m = ua;
        }
        if (rr >= 0) {
            uint8_t ip[16]; uint16_t port = 0; int fam = 2;
            memset(ip, 0, 16);
            uint32_t sid;
            net_lock();
            struct vn_sock *v = vs_get(id), *s = 0;
            if (v) fam = v->family;
            if (v && v->type == 2) s = vs_peer_ent(&pu, pl);
            (void)sid;
            if (s) {
                memcpy(ip, s->lip, 16); port = s->lport;
                vs_fix_any_src(&pu, pl, v ? v->lip : 0, ip);  // nslookup は答えの送り主が問い合わせ先と同じか確かめる
                port = vs_dns_port(ip, port, 2, 1);
            }
            else if (v && (v->fl & VS_CONN)) { memcpy(ip, v->rip, 16); port = v->rport; }
            net_unlock();
            *ulp = vs_sa_out(ua, ucap, fam, ip, port);
        } else *ulp = ucap;
        r[0] = (unsigned long long)rr;
        return 1;
    }
    case SYS_setsockopt: {  // setsockopt(fd, level, name, val, len)
        long fd = (long)(int)r[0];
        int lv = (int)r[1], on = (int)r[2];
        if (lv == 1 /* SOL_SOCKET */ && on != 25 /* SO_BINDTODEVICE */) return 0;
        if (!vs_self(fd, &id)) return 0;
        if (lv == 41 /* IPPROTO_IPV6 */ && on == 26 /* IPV6_V6ONLY */ && r[3] && r[4] >= 4) {
            net_lock();
            struct vn_sock *v = vs_get(id);
            if (v) { if (*(const int *)r[3]) v->fl |= VS_V6ONLY; else v->fl &= ~VS_V6ONLY; }
            net_unlock();
        }
        r[0] = 0;  // IP・IPv6・TCP・UDP の設定は受けたことに (AF_UNIX には効かない)
        return 1;
    }
    case SYS_getsockopt: {  // getsockopt(fd, level, name, val, lenp)
        long fd = (long)(int)r[0];
        int lv = (int)r[1], on = (int)r[2];
        if (lv == 1 && on != 39 /* SO_DOMAIN */ && on != 38 /* SO_PROTOCOL */) return 0;
        if (!vs_self(fd, &id)) return 0;
        uint32_t *lp = (uint32_t *)r[4];
        if (!r[3] || !lp) { r[0] = (unsigned long long)-EFAULT; return 1; }
        int val = 0;
        net_lock();
        struct vn_sock *v = vs_get(id);
        if (v) {
            if (lv == 1) val = on == 39 ? v->family : v->type == 1 ? 6 : 17;
            else if (lv == 41 && on == 26) val = (v->fl & VS_V6ONLY) ? 1 : 0;
            else if (lv == 6 && on == 2 /* TCP_MAXSEG */) val = 65483;
        }
        net_unlock();
        if (lv == 6 && on == 11 /* TCP_INFO */) { memset((void *)r[3], 0, *lp); r[0] = 0; return 1; }
        uint32_t n = *lp < 4 ? *lp : 4;
        memcpy((void *)r[3], &val, n);
        *lp = n;
        r[0] = 0;
        return 1;
    }
    }
    return 0;
}
