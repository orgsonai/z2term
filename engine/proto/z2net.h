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
// 表は名前空間ごとの memfd 1 枚 (MAP_SHARED) で、同じ名前空間のプロセスで共有する。exec では閉じない決まった番号の
// fd (NS_NET_FD) で引き継ぎ、起動し直した z2k が "N" を見て写し直す (UTS と同じ)。番号は memfd の inode

#define NS_NET_FD 957                 // exec で引き継ぐ net の memfd (EXEC_FD 956 と pid の 958 の間)
#define NS_NET_MAGIC 0x5a326e6574ul   // "Z2net"
#define VN_MAXIF 32
#define VN_MAXADDR 64
#define VN_MAXRT 64
#define VN_MAP (64 * 1024)

struct vn_if {
    int used, idx;
    char name[16];
    char kind[16];            // "" (lo)・"veth"・"bridge"・"dummy"
    uint32_t flags;           // IFF_UP などのうち、設定で決まるもの (RUNNING・LOWER_UP は答えるときに足す)
    uint32_t mtu;
    uint16_t type;            // ARPHRD_*
    uint8_t mac[6];
    int master;               // 繋いだ bridge の番号 (0 = 無し)
    int peer;                 // veth の相手の番号 (同じ名前空間のとき。0 = 無し)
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
struct net_ns {
    unsigned long magic;
    int lock, next_idx;
    unsigned int gen, seq_mac;
    struct vn_if ifs[VN_MAXIF];
    struct vn_addr addrs[VN_MAXADDR];
    struct vn_rt rts[VN_MAXRT];
};
_Static_assert(sizeof(struct net_ns) <= VN_MAP, "net の表が大きすぎる");

static struct net_ns *g_net;          // 0 = 最初の (Android の) 名前空間
static unsigned long g_net_ino;
// g_net_carry (z2k.c): 起動し直し: "N" で NS_NET_FD を受け取った

static void net_lock(void) { ns_lock(&g_net->lock); }
static void net_unlock(void) { ns_unlock(&g_net->lock); }

static int netns_map(long fd) {
    unsigned long st[16];
    if (z2_raw_svc(SYS_fstat, fd, (long)st, 0, 0, 0, 0) < 0 || (unsigned long)((long *)st)[6] < sizeof(struct net_ns)) return -1;
    long a = z2_raw_svc(SYS_mmap, 0, VN_MAP, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (a < 0 && a > -4096) return -1;
    struct net_ns *n = (struct net_ns *)a;
    if (n->magic != NS_NET_MAGIC) { z2_raw_svc(SYS_munmap, a, VN_MAP, 0, 0, 0, 0); return -1; }
    if (g_net) z2_raw_svc(SYS_munmap, (long)g_net, VN_MAP, 0, 0, 0, 0);
    g_net = n;
    g_net_ino = st[1];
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

// 新しい net の名前空間を作って入る。中は止まった lo だけ (本物と同じ)
static long netns_new(void) {
    long fd = z2_raw_svc(279 /* memfd_create */, (long)"z2k-net", 0, 0, 0, 0, 0);  // CLOEXEC なし (exec で引き継ぐ)
    if (fd < 0) return fd;
    long e = z2_raw_svc(SYS_ftruncate, fd, VN_MAP, 0, 0, 0, 0);
    long a = e < 0 ? e : z2_raw_svc(SYS_mmap, 0, VN_MAP, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (a < 0 && a > -4096) { z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); return a; }
    struct net_ns *n = (struct net_ns *)a;
    struct vn_if *lo = vn_if_new(n, "lo", "");
    lo->type = 772 /* ARPHRD_LOOPBACK */; lo->mtu = 65536; lo->flags = 0x8 /* LOOPBACK */;
    memset(lo->mac, 0, 6);
    n->magic = NS_NET_MAGIC;
    if (fd != NS_NET_FD) {
        e = z2_raw_svc(SYS_dup3, fd, NS_NET_FD, 0, 0, 0, 0);
        z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
        if (e < 0) { z2_raw_svc(SYS_munmap, a, VN_MAP, 0, 0, 0, 0); return e; }
    }
    if (g_net) z2_raw_svc(SYS_munmap, (long)g_net, VN_MAP, 0, 0, 0, 0);
    unsigned long st[16];
    g_net_ino = z2_raw_svc(SYS_fstat, NS_NET_FD, (long)st, 0, 0, 0, 0) == 0 ? st[1] : 0;
    g_net = n;
    return 0;
}
// 最初の名前空間へ戻る (setns で最初の名前空間の印へ入ったとき)
static void netns_leave(void) {
    if (!g_net) return;
    z2_raw_svc(SYS_munmap, (long)g_net, VN_MAP, 0, 0, 0, 0);
    g_net = 0; g_net_ino = 0;
    z2_raw_svc(SYS_close, NS_NET_FD, 0, 0, 0, 0, 0);
}
static void netns_carry_in(void) {
    if (g_net_carry && netns_map(NS_NET_FD) < 0) g_net = 0;
}
// exec の前: NS_NET_FD が今の名前空間のままか。閉じられていたら作り直す (中身は空に戻る)
static int netns_carry_out(void) {
    if (!g_net) return 0;
    unsigned long st[16];
    if (z2_raw_svc(SYS_fstat, NS_NET_FD, (long)st, 0, 0, 0, 0) == 0 && st[1] == g_net_ino) return 1;
    return netns_new() == 0;
}

// ---- netlink (NETLINK_ROUTE) を表から答える ----
static struct vn_if *vn_if_by_idx(int idx) {
    for (int i = 0; i < VN_MAXIF; i++) if (g_net->ifs[i].used && g_net->ifs[i].idx == idx) return &g_net->ifs[i];
    return 0;
}
static struct vn_if *vn_if_by_name(const char *nm) {
    for (int i = 0; i < VN_MAXIF; i++) if (g_net->ifs[i].used && streq(g_net->ifs[i].name, nm)) return &g_net->ifs[i];
    return 0;
}
static int vn_running(const struct vn_if *f) {  // 繋がっている (RUNNING・LOWER_UP)
    if (!(f->flags & 1)) return 0;
    if (streq(f->kind, "veth")) { const struct vn_if *p = f->peer ? vn_if_by_idx(f->peer) : 0; return p && (p->flags & 1); }
    return 1;
}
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
    if (f->kind[0]) {  // IFLA_LINKINFO { IFLA_INFO_KIND }
        unsigned long st = n;
        n += 4;
        n += nl_attr(o + n, 1 /* IFLA_INFO_KIND */, f->kind, strlen(f->kind));
        *(uint16_t *)(o + st) = (uint16_t)(n - st); *(uint16_t *)(o + st + 2) = 18 | 0x8000 /* NLA_F_NESTED */;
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
        int peer = f->peer;
        vn_del_if_refs(f->idx); f->used = 0;
        struct vn_if *pf = peer ? vn_if_by_idx(peer) : 0;
        if (pf) { vn_del_if_refs(pf->idx); pf->used = 0; }  // veth は対で消える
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
    if (!f) {
        if (!(q->flags & 0x400 /* NLM_F_CREATE */)) return -19;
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
            char pn[16] = { 0 };
            unsigned long pl;
            const unsigned char *pp = data ? vn_attr(data, dl, 1 /* VETH_INFO_PEER */, &pl) : 0;
            if (pp && pl >= 16) {
                unsigned long nl;
                const unsigned char *pv = vn_attr(pp + 16, pl - 16, 3, &nl);
                if (pv && nl) { size_t l = nl > 15 ? 15 : nl; memcpy(pn, pv, l); pn[l] = 0; }
                if (vn_attr(pp + 16, pl - 16, 28 /* IFLA_NET_NS_FD */, &nl) || vn_attr(pp + 16, pl - 16, 19 /* IFLA_NET_NS_PID */, &nl)) {
                    vn_del_if_refs(f->idx); f->used = 0;
                    return -95;  // ⚠ 相手を別の名前空間に作るのは N3
                }
            }
            if (!pn[0]) for (int c = 0; c < 100; c++) { memcpy(pn, "veth", 4); pn[4] = (char)('0' + c % 10); pn[5] = 0; if (c >= 10) { pn[4] = (char)('0' + c / 10); pn[5] = (char)('0' + c % 10); pn[6] = 0; } if (!vn_if_by_name(pn)) break; }
            if (vn_if_by_name(pn)) { vn_del_if_refs(f->idx); f->used = 0; return -17; }
            struct vn_if *pf = vn_if_new(g_net, pn, "veth");
            if (!pf) { f->used = 0; return -105; }
            f->peer = pf->idx; pf->peer = f->idx;
        }
        if (streq(kind, "dummy")) f->flags = 0x80 /* NOARP */ | 0x2;
    } else if ((q->flags & 0x400) && (q->flags & 0x200 /* NLM_F_EXCL */)) return -17;
    if (vn_attr(at, al, 28 /* IFLA_NET_NS_FD */, &vl) || vn_attr(at, al, 19 /* IFLA_NET_NS_PID */, &vl)) return -95;  // ⚠ N3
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
            for (int k = 0; k < VN_MAXIF; k++) if (g_net->ifs[k].used) { unsigned char *o = vn_room(&w); w.o += vn_link_msg(o, &g_net->ifs[k], 2, q->seq, pid, 16); }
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
    case 22: {  // RTM_GETADDR (一覧)
        int fam = q->len >= 17 ? ((const unsigned char *)q)[16] : 0;
        struct vn_out w = { i, 0 };
        for (int k = 0; k < VN_MAXADDR; k++) {
            const struct vn_addr *a = &g_net->addrs[k];
            if (!a->used || (fam && a->family != fam)) continue;
            unsigned char *o = vn_room(&w);
            w.o += vn_addr_msg(o, a, 2, q->seq, pid, 20);
        }
        vn_flush(&w);
        done = 1;
        break;
    }
    case 24: e = vn_setroute(q, 0); break;          // RTM_NEWROUTE
    case 25: e = vn_setroute(q, 1); break;          // RTM_DELROUTE
    case 26: {  // RTM_GETROUTE (一覧。1 つの行き先を引く形は ⚠ まだ: 一覧で答える)
        int fam = q->len >= 17 ? ((const unsigned char *)q)[16] : 0;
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
    }
    net_unlock();
    (void)dump;
    if (done) nl_done(i, q);
    else if (e || (q->flags & 4 /* NLM_F_ACK */)) nl_error(i, q, e);
    return 1;
}
