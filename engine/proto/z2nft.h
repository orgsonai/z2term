// ---- nftables (NETLINK_NETFILTER) の代わり (§nft・1.0.311・N4 の -p の段 1) ----------------------------------
// Android はアプリに NETLINK_NETFILTER を開かせない (nft は「Unable to initialize Netlink socket: Permission denied」)。
// netavark の nftables の口は nft (-j -f - と -j list table inet netavark) を呼ぶので、nft が話す netlink を z2k が受ける。
//   - socket(AF_NETLINK, *, NETLINK_NETFILTER) も §nl の代わり (AF_UNIX の対) にして、要求はここ (nft_process) で答える
//   - 表・鎖・規則・集合・集合の要素は、要求の属性を塊のまま覚える (式は解かない)。handle と世代 (genid) は z2k が振る
//   - 置き場は名前空間ごとの共有のファイル <置き場>/ns-<名前>/nft (最初の名前空間は ns-host/nft)。プロセスをまたいで同じ表
//   - batch (BATCH_BEGIN〜END) は写しの上で行い、全部が通ったときだけ書き戻す (本物と同じく、1 つでも失敗すれば何も変わらない)
//   - 名前の無い集合 (`{ udp, tcp }` の "__set%d") は本物と同じく __set<番号> を振り、それを指す規則の lookup の名前も書き換える
// ⚠ 規則はパケットには効かない (z2k の §vnet はソケットの段で真似るので、パケットが無い)。-p (DNAT) は段 2 で規則から読む
// ⚠ まだ無いもの: OBJ・FLOWTABLE (一覧は空・作ると EOPNOTSUPP)・鎖の名前の変更・規則の置き換えの一部・監視 (nft monitor)

#define NFT_MAP (1u << 20)
#define NFT_MAGIC 0x7a326e6674303031ul
enum { NFTK_TABLE = 1, NFTK_CHAIN, NFTK_RULE, NFTK_SET, NFTK_ELEM };
struct nft_rec {
    uint16_t kind, dead;
    uint32_t size;            // この記録の大きさ (8 の倍数)
    uint8_t family, pad[7];
    uint64_t handle;          // 表・鎖・規則・集合の handle (要素は 0)
    int64_t order;            // 規則の並び (鎖の中で小さい順)。表は次に振る handle (本物と同じく表ごとに 1 から・鎖・規則・集合で共通)
    uint64_t owner;           // 名前の無い集合を使う規則の handle (規則を消すと集合も消える)
    char table[64];
    char name[64];            // 鎖・集合の名前。規則は鎖の名前・要素は集合の名前
    uint32_t alen, pad2;      // 属性の長さ
    unsigned char attrs[];    // 要求の属性 (handle などの答えるときに足すものは抜いてある)
};
struct nft_store {
    unsigned long magic;
    int lock;
    uint32_t gen;
    uint64_t next_handle;
    uint32_t used;            // data のうち使っている長さ
    uint32_t pad;
    unsigned char data[];
};
#define NFT_DATA_MAX (NFT_MAP - sizeof(struct nft_store))

static struct { char name[48]; struct nft_store *s; } g_nfts[4];
static unsigned char g_nft_tmp[NFT_MAP];  // batch の写し
static int g_nft_inbatch, g_nft_bad;     // batch の中・その batch で失敗したものがある
static struct nft_store *g_nft_cur;      // batch の中で書き換える表 (g_nft_tmp)

// 今の net の名前空間の表を開いて写す (g_net は nl_process がソケットを作った名前空間にしてある)
static struct nft_store *nft_store_get(void) {
    char nm[48];
    if (g_net) { size_t n = strlen(g_net->name); if (n > 47) n = 47; memcpy(nm, g_net->name, n); nm[n] = 0; }
    else memcpy(nm, VN_HOST, sizeof(VN_HOST));
    for (int k = 0; k < 4; k++) if (g_nfts[k].s && streq(g_nfts[k].name, nm)) return g_nfts[k].s;
    char p[Z2P_MAX];
    if (net_base(p) < 0) return 0;
    size_t bl = strlen(p), nl = strlen(nm);
    if (bl + nl + 16 > sizeof(p)) return 0;
    z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)p, 0700, 0, 0, 0);
    memcpy(p + bl, "/ns-", 4); memcpy(p + bl + 4, nm, nl + 1);
    if (!g_net) z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)p, 0700, 0, 0, 0);  // ns-host (片付けない)
    memcpy(p + bl + 4 + nl, "/nft", 5);
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDWR | O_CREAT | O_CLOEXEC, 0600, 0, 0);
    if (fd < 0) return 0;
    z2_raw_svc(SYS_flock, fd, 2 /* LOCK_EX */, 0, 0, 0, 0);  // 作るのは 1 人だけ
    unsigned long st[Z2ST_WORDS];
    long a = -1;
    if (z2_raw_svc(SYS_fstat, fd, (long)st, 0, 0, 0, 0) == 0 &&
        ((unsigned long)((long *)st)[6] >= NFT_MAP || z2_raw_svc(SYS_ftruncate, fd, NFT_MAP, 0, 0, 0, 0) == 0))
        a = z2_raw_svc(SYS_mmap, 0, NFT_MAP, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    struct nft_store *s = (a < 0 && a > -4096) || a == -1 ? 0 : (struct nft_store *)a;
    if (s && s->magic != NFT_MAGIC) { memset(s, 0, sizeof(*s)); s->gen = 1; s->next_handle = 1; s->magic = NFT_MAGIC; }
    z2_raw_svc(SYS_flock, fd, 8 /* LOCK_UN */, 0, 0, 0, 0);
    z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    if (!s) return 0;
    static int slot;
    int k = slot++ % 4;
    if (g_nfts[k].s) z2_raw_svc(SYS_munmap, (long)g_nfts[k].s, NFT_MAP, 0, 0, 0, 0);
    memcpy(g_nfts[k].name, nm, strlen(nm) + 1); g_nfts[k].s = s;
    return s;
}

// ---- 属性 ----
static uint32_t nft_be32(const unsigned char *p) { return ((uint32_t)p[0] << 24) | ((uint32_t)p[1] << 16) | ((uint32_t)p[2] << 8) | p[3]; }
static uint64_t nft_be64(const unsigned char *p) { return ((uint64_t)nft_be32(p) << 32) | nft_be32(p + 4); }
static void nft_put32(unsigned char *p, uint32_t v) { p[0] = (unsigned char)(v >> 24); p[1] = (unsigned char)(v >> 16); p[2] = (unsigned char)(v >> 8); p[3] = (unsigned char)v; }
static void nft_put64(unsigned char *p, uint64_t v) { nft_put32(p, (uint32_t)(v >> 32)); nft_put32(p + 4, (uint32_t)v); }
// 属性の並び (a, n) から種類 t のもの。長さを *l に
static const unsigned char *nft_attr(const unsigned char *a, unsigned long n, int t, unsigned long *l) {
    for (unsigned long o = 0; o + 4 <= n;) {
        uint16_t al = *(const uint16_t *)(a + o), at = *(const uint16_t *)(a + o + 2) & 0x3fff;
        if (al < 4 || o + al > n) break;
        if (at == t) { if (l) *l = al - 4u; return a + o + 4; }
        o += NLM_ALIGN(al);
    }
    return 0;
}
static const unsigned char *g_nft_bad_at;  // 悪かった属性の頭 (拡張 ACK の場所。nft_op が付ける・1.0.334)
static const unsigned char *nft_attr_hdr(const unsigned char *a, unsigned long n, int t) { const unsigned char *v = nft_attr(a, n, t, 0); return v ? v - 4 : 0; }
static int nft_attr_str(const unsigned char *a, unsigned long n, int t, char *out, size_t cap) {
    unsigned long l;
    const unsigned char *v = nft_attr(a, n, t, &l);
    if (!v || !l) return 0;
    size_t k = 0;
    while (k < l && k + 1 < cap && v[k]) { out[k] = (char)v[k]; k++; }
    out[k] = 0;
    return k > 0;
}
static int nft_attr_u64(const unsigned char *a, unsigned long n, int t, uint64_t *v) {
    unsigned long l;
    const unsigned char *p = nft_attr(a, n, t, &l);
    if (!p || l < 8) return 0;
    *v = nft_be64(p);
    return 1;
}
static int nft_attr_u32(const unsigned char *a, unsigned long n, int t, uint32_t *v) {
    unsigned long l;
    const unsigned char *p = nft_attr(a, n, t, &l);
    if (!p || l < 4) return 0;
    *v = nft_be32(p);
    return 1;
}
// 種類が drop[] のどれかの属性を抜いて out へ写す。長さを返す
static unsigned long nft_attr_strip(unsigned char *out, const unsigned char *a, unsigned long n, const int *drop, int nd) {
    unsigned long w = 0;
    for (unsigned long o = 0; o + 4 <= n;) {
        uint16_t al = *(const uint16_t *)(a + o), at = *(const uint16_t *)(a + o + 2) & 0x3fff;
        if (al < 4 || o + al > n) break;
        int skip = 0;
        for (int k = 0; k < nd; k++) if (drop[k] == at) skip = 1;
        if (!skip) { unsigned long al4 = NLM_ALIGN(al); memcpy(out + w, a + o, o + al4 <= n ? al4 : al); w += al4; }
        o += NLM_ALIGN(al);
    }
    return w;
}
static unsigned long nft_put_attr(unsigned char *o, uint16_t type, const void *v, unsigned long vl) {
    *(uint16_t *)o = (uint16_t)(4 + vl); *(uint16_t *)(o + 2) = type;
    if (vl) memcpy(o + 4, v, vl);
    unsigned long n = NLM_ALIGN(4 + vl);
    for (unsigned long k = 4 + vl; k < n; k++) o[k] = 0;
    return n;
}

// ---- 表の記録 ----
static struct nft_rec *nft_first(struct nft_store *s) { return s->used ? (struct nft_rec *)s->data : 0; }
static struct nft_rec *nft_next(struct nft_store *s, struct nft_rec *r) {
    unsigned char *n = (unsigned char *)r + r->size;
    return n < s->data + s->used ? (struct nft_rec *)n : 0;
}
#define NFT_FOR(s, r) for (struct nft_rec *r = nft_first(s); r; r = nft_next(s, r)) if (!r->dead)
static void nft_compact(struct nft_store *s) {  // 消した記録を詰める (写しの上で)
    unsigned long w = 0;
    for (struct nft_rec *r = nft_first(s); r;) {
        struct nft_rec *nx = nft_next(s, r);
        uint32_t sz = r->size;
        if (!r->dead) { if ((unsigned char *)r != s->data + w) memmove(s->data + w, r, sz); w += sz; }
        r = nx;
    }
    s->used = (uint32_t)w;
}
static struct nft_rec *nft_add(struct nft_store *s, int kind, int fam, const char *table, const char *name, const unsigned char *a, unsigned long al) {
    unsigned long sz = (sizeof(struct nft_rec) + al + 7) & ~7ul;
    if (s->used + sz > NFT_DATA_MAX) nft_compact(s);
    if (s->used + sz > NFT_DATA_MAX) return 0;
    struct nft_rec *r = (struct nft_rec *)(s->data + s->used);
    memset(r, 0, sizeof(*r));
    r->kind = (uint16_t)kind; r->size = (uint32_t)sz; r->family = (uint8_t)fam;
    size_t tl = strlen(table), nl = name ? strlen(name) : 0;
    if (tl > 63) tl = 63;
    if (nl > 63) nl = 63;
    memcpy(r->table, table, tl); r->table[tl] = 0;
    if (name) { memcpy(r->name, name, nl); r->name[nl] = 0; }
    r->alen = (uint32_t)al;
    if (al) memcpy(r->attrs, a, al);
    s->used += (uint32_t)sz;
    return r;
}
static struct nft_rec *nft_find(struct nft_store *s, int kind, int fam, const char *table, const char *name, uint64_t handle) {
    NFT_FOR(s, r) {
        if (r->kind != kind || r->family != fam) continue;
        if (kind != NFTK_TABLE && !streq(r->table, table)) continue;
        if (handle ? r->handle == handle : streq(r->name, name)) return r;
    }
    return 0;
}
static struct nft_rec *nft_table(struct nft_store *s, int fam, const char *t) {
    NFT_FOR(s, r) if (r->kind == NFTK_TABLE && r->family == fam && streq(r->table, t)) return r;
    return 0;
}
static uint64_t nft_new_handle(struct nft_store *s, int fam, const char *t) {
    struct nft_rec *tb = nft_table(s, fam, t);
    if (!tb) return s->next_handle++;
    if (tb->order < 1) tb->order = 1;
    return (uint64_t)tb->order++;
}
static void nft_del_rule(struct nft_store *s, struct nft_rec *r) {  // 規則と、それだけが使う名前の無い集合
    r->dead = 1;
    NFT_FOR(s, x) if ((x->kind == NFTK_SET || x->kind == NFTK_ELEM) && x->owner && x->owner == r->handle && x->family == r->family && streq(x->table, r->table)) x->dead = 1;
}
static void nft_del_set(struct nft_store *s, struct nft_rec *r) {
    r->dead = 1;
    NFT_FOR(s, x) if (x->kind == NFTK_ELEM && x->family == r->family && streq(x->table, r->table) && streq(x->name, r->name)) x->dead = 1;
}

// ---- 答え ----
static unsigned char g_nft_out[65536];
static unsigned long nft_msg_begin(unsigned char *o, int i, int msg, uint16_t flags, uint32_t seq, int fam, struct nft_store *s) {
    nl_hdr(o, (uint16_t)((10 << 8) | msg), flags, seq, g_nl[i].portid);
    o[16] = (unsigned char)fam; o[17] = 0;
    uint16_t g = s ? (uint16_t)s->gen : 0;
    o[18] = (unsigned char)(g >> 8); o[19] = (unsigned char)g;
    return 20;
}
static void nft_msg_end(int i, unsigned char *o, unsigned long n) {
    ((struct z2_nlmsghdr *)o)->len = (uint32_t)n;
    nl_put(i, o, n);
}
static unsigned long nft_rec_msg(unsigned char *o, int i, struct nft_store *s, struct nft_rec *r, uint16_t flags, uint32_t seq) {
    static const int kmsg[] = { 0, 0 /* NEWTABLE */, 3 /* NEWCHAIN */, 6 /* NEWRULE */, 9 /* NEWSET */, 12 /* NEWSETELEM */ };
    unsigned long n = nft_msg_begin(o, i, kmsg[r->kind], flags, seq, r->family, s);
    unsigned char b[8];
    if (r->kind == NFTK_TABLE) {
        n += nft_put_attr(o + n, 1 /* NAME */, r->table, strlen(r->table) + 1);
        memcpy(o + n, r->attrs, r->alen); n += r->alen;
        uint32_t use = 0;
        NFT_FOR(s, x) if (x->kind == NFTK_CHAIN && x->family == r->family && streq(x->table, r->table)) use++;
        nft_put32(b, use); n += nft_put_attr(o + n, 3 /* USE */, b, 4);
        nft_put64(b, r->handle); n += nft_put_attr(o + n, 4 /* HANDLE */, b, 8);
    } else if (r->kind == NFTK_CHAIN) {
        n += nft_put_attr(o + n, 1 /* TABLE */, r->table, strlen(r->table) + 1);
        nft_put64(b, r->handle); n += nft_put_attr(o + n, 2 /* HANDLE */, b, 8);
        n += nft_put_attr(o + n, 3 /* NAME */, r->name, strlen(r->name) + 1);
        memcpy(o + n, r->attrs, r->alen); n += r->alen;
        uint32_t use = 0;
        NFT_FOR(s, x) if (x->kind == NFTK_RULE && x->family == r->family && streq(x->table, r->table) && streq(x->name, r->name)) use++;
        nft_put32(b, use); n += nft_put_attr(o + n, 6 /* USE */, b, 4);
    } else if (r->kind == NFTK_RULE) {
        n += nft_put_attr(o + n, 1 /* TABLE */, r->table, strlen(r->table) + 1);
        n += nft_put_attr(o + n, 2 /* CHAIN */, r->name, strlen(r->name) + 1);
        nft_put64(b, r->handle); n += nft_put_attr(o + n, 3 /* HANDLE */, b, 8);
        memcpy(o + n, r->attrs, r->alen); n += r->alen;
    } else if (r->kind == NFTK_SET) {
        n += nft_put_attr(o + n, 1 /* TABLE */, r->table, strlen(r->table) + 1);
        n += nft_put_attr(o + n, 2 /* NAME */, r->name, strlen(r->name) + 1);
        memcpy(o + n, r->attrs, r->alen); n += r->alen;
        nft_put64(b, r->handle); n += nft_put_attr(o + n, 16 /* HANDLE */, b, 8);
    }
    return n;
}
// 集合の要素の答え: 同じ集合の記録の要素を 1 つの ELEMENTS にまとめる
static unsigned long nft_elems_msg(unsigned char *o, int i, struct nft_store *s, struct nft_rec *set, uint16_t flags, uint32_t seq) {
    unsigned long n = nft_msg_begin(o, i, 12 /* NEWSETELEM */, flags, seq, set->family, s);
    n += nft_put_attr(o + n, 1 /* TABLE */, set->table, strlen(set->table) + 1);
    n += nft_put_attr(o + n, 2 /* SET */, set->name, strlen(set->name) + 1);
    unsigned long at = n;
    n += 4;
    NFT_FOR(s, x) {
        if (x->kind != NFTK_ELEM || x->family != set->family || !streq(x->table, set->table) || !streq(x->name, set->name)) continue;
        if (n + x->alen + 64 > sizeof(g_nft_out)) break;
        memcpy(o + n, x->attrs, x->alen); n += x->alen;
    }
    *(uint16_t *)(o + at) = (uint16_t)(n - at); *(uint16_t *)(o + at + 2) = 3 /* ELEMENTS */ | 0x8000 /* NLA_F_NESTED */;
    return n;
}

// 一覧: kind の記録で、family (0 = 全部)・表 (空 = 全部)・鎖 (規則だけ・空 = 全部) に当たるもの。規則は鎖ごとに並びの順
static void nft_dump(int i, const struct z2_nlmsghdr *q, struct nft_store *s, int kind, int fam, const char *table, const char *chain) {
    if (kind == NFTK_RULE) {
        NFT_FOR(s, c) {
            if (c->kind != NFTK_CHAIN || (fam && c->family != fam) || (table[0] && !streq(c->table, table)) || (chain[0] && !streq(c->name, chain))) continue;
            int64_t last = (int64_t)0x8000000000000000ll;
            for (;;) {  // 鎖の規則を order の小さい順に (数は少ない)
                struct nft_rec *best = 0;
                NFT_FOR(s, r) {
                    if (r->kind != NFTK_RULE || r->family != c->family || !streq(r->table, c->table) || !streq(r->name, c->name)) continue;
                    if (r->order > last && (!best || r->order < best->order)) best = r;
                }
                if (!best) break;
                last = best->order;
                unsigned long n = nft_rec_msg(g_nft_out, i, s, best, 2 /* NLM_F_MULTI */, q->seq);
                nft_msg_end(i, g_nft_out, n);
            }
        }
    } else {
        NFT_FOR(s, r) {
            if (r->kind != kind || (fam && r->family != fam) || (table[0] && !streq(r->table, table))) continue;
            unsigned long n = kind == NFTK_ELEM ? 0 : nft_rec_msg(g_nft_out, i, s, r, 2, q->seq);
            if (n) nft_msg_end(i, g_nft_out, n);
        }
    }
    nl_done(i, q);
}

// ---- 名前の無い集合の名前を、規則の式の中でも書き換える ----
// lookup (NFTA_LOOKUP_SET 1・SET_ID 4)・dynset (NFTA_DYNSET_SET_NAME 1・SET_ID 2) が "…%d" と SET_ID で指すものを、振った名前に
static struct { uint32_t id; char name[64]; uint64_t handle; } g_nft_ids[64];  // この batch で作った集合 (SET_ID → 名前)
static int g_nft_nids;
static const char *nft_id_name(uint32_t id) {
    for (int k = 0; k < g_nft_nids; k++) if (g_nft_ids[k].id == id) return g_nft_ids[k].name;
    return 0;
}
// 式の並び (EXPRESSIONS の中身) を書き換えて out へ。名前の無い集合を使ったら *used に集合の名前を足す
static unsigned long nft_fix_exprs(unsigned char *out, const unsigned char *a, unsigned long n, char used[][64], int *nused) {
    unsigned long w = 0;
    for (unsigned long o = 0; o + 4 <= n;) {
        uint16_t al = *(const uint16_t *)(a + o);
        if (al < 4 || o + al > n) break;
        const unsigned char *e = a + o + 4;  // NFTA_LIST_ELEM の中: NAME 1・DATA 2
        unsigned long el = al - 4u, nl2;
        char nm[16] = { 0 };
        nft_attr_str(e, el, 1, nm, sizeof(nm));
        const unsigned char *d = nft_attr(e, el, 2, &nl2);
        int setattr = streq(nm, "lookup") ? 1 : streq(nm, "dynset") ? 1 : 0, idattr = streq(nm, "lookup") ? 4 : 2;
        char sn[64]; uint32_t sid;
        const char *real = 0;
        if (setattr && d && nft_attr_str(d, nl2, setattr, sn, sizeof(sn)) && nft_attr_u32(d, nl2, idattr, &sid)) real = nft_id_name(sid);
        if (!real && setattr && d && nft_attr_str(d, nl2, setattr, sn, sizeof(sn))) real = sn;  // 名前で指している
        if (real && setattr && d) {  // ELEM を作り直す: NAME はそのまま・DATA の中の集合の名前を差し替えて SET_ID を抜く
            unsigned long eo = w;
            w += 4;
            for (unsigned long p = 0; p + 4 <= el;) {
                uint16_t bl = *(const uint16_t *)(e + p), bt = *(const uint16_t *)(e + p + 2);
                if (bl < 4 || p + bl > el) break;
                if ((bt & 0x3fff) == 2) {  // DATA
                    unsigned long dofs = w;
                    w += 4;
                    for (unsigned long q2 = 0; q2 + 4 <= nl2;) {
                        uint16_t cl = *(const uint16_t *)(d + q2), ct = *(const uint16_t *)(d + q2 + 2) & 0x3fff;
                        if (cl < 4 || q2 + cl > nl2) break;
                        if (ct == setattr) w += nft_put_attr(out + w, (uint16_t)setattr, real, strlen(real) + 1);
                        else if (ct != idattr) { memcpy(out + w, d + q2, NLM_ALIGN(cl)); w += NLM_ALIGN(cl); }
                        q2 += NLM_ALIGN(cl);
                    }
                    *(uint16_t *)(out + dofs) = (uint16_t)(w - dofs); *(uint16_t *)(out + dofs + 2) = bt;
                } else { memcpy(out + w, e + p, NLM_ALIGN(bl)); w += NLM_ALIGN(bl); }
                p += NLM_ALIGN(bl);
            }
            *(uint16_t *)(out + eo) = (uint16_t)(w - eo); *(uint16_t *)(out + eo + 2) = *(const uint16_t *)(a + o + 2);
            if (real != sn && *nused < 16) { size_t rl = strlen(real); memcpy(used[*nused], real, rl + 1); (*nused)++; }
            else if (startswith(real, "__set") && *nused < 16) { size_t rl = strlen(real); memcpy(used[*nused], real, rl + 1); (*nused)++; }
        } else { memcpy(out + w, a + o, NLM_ALIGN(al)); w += NLM_ALIGN(al); }
        o += NLM_ALIGN(al);
    }
    return w;
}

// 要素 (NFTA_LIST_ELEM の中) の鍵: NFTA_SET_ELEM_KEY (1) の中の NFTA_DATA_VALUE (1)
static const unsigned char *nft_elem_key(const unsigned char *e, unsigned long el, unsigned long *kl) {
    unsigned long l;
    const unsigned char *k = nft_attr(e, el, 1, &l);
    return k ? nft_attr(k, l, 1, kl) : 0;
}
// ---- 書き換え (batch の中。s は写し) ----
static unsigned char g_nft_ab[65536];
static int nft_op(struct nft_store *s, const struct z2_nlmsghdr *q) {
    int msg = q->type & 0xff, fam = ((const unsigned char *)q)[16];
    const unsigned char *a = (const unsigned char *)q + 20;
    unsigned long n = q->len - 20u;
    char t[64] = { 0 }, nm[64] = { 0 };
    uint64_t h = 0;
    int excl = (q->flags & 0x200) != 0;
    switch (msg) {
    case 0: {  // NEWTABLE (NAME 1・FLAGS 2・USERDATA 6)
        if (!nft_attr_str(a, n, 1, t, sizeof(t))) return -EINVAL;
        struct nft_rec *r = nft_table(s, fam, t);
        if (r && excl) g_nft_bad_at = nft_attr_hdr(a, n, 1);  // 本物も名前を指す
        if (r) return excl ? -EEXIST : 0;
        static const int drop[] = { 1, 3, 4 };
        unsigned long al = nft_attr_strip(g_nft_ab, a, n, drop, 3);
        r = nft_add(s, NFTK_TABLE, fam, t, 0, g_nft_ab, al);
        if (!r) return -ENOMEM;
        r->handle = s->next_handle++;
        return 0;
    }
    case 2: case 26: {  // DELTABLE・DESTROYTABLE (NAME 1・HANDLE 4)
        nft_attr_str(a, n, 1, t, sizeof(t)); nft_attr_u64(a, n, 4, &h);
        struct nft_rec *r = 0;
        NFT_FOR(s, x) if (x->kind == NFTK_TABLE && x->family == fam && (h ? x->handle == h : streq(x->table, t))) r = x;
        if (!r) return msg == 26 ? 0 : -ENOENT;
        NFT_FOR(s, x) if (x->family == fam && streq(x->table, r->table)) x->dead = 1;
        return 0;
    }
    case 3: {  // NEWCHAIN (TABLE 1・HANDLE 2・NAME 3・HOOK 4・POLICY 5・TYPE 7・FLAGS 10・ID 11・USERDATA 12)
        if (!nft_attr_str(a, n, 1, t, sizeof(t))) return -EINVAL;
        if (!nft_table(s, fam, t)) { g_nft_bad_at = nft_attr_hdr(a, n, 1); return -ENOENT; }
        if (!nft_attr_str(a, n, 3, nm, sizeof(nm))) return -EINVAL;
        static const int drop[] = { 1, 2, 3, 6, 11 };
        unsigned long al = nft_attr_strip(g_nft_ab, a, n, drop, 5);
        if (nft_attr(a, n, 4, 0) && !nft_attr(a, n, 5, 0)) {  // 基本の鎖 (hook あり) は本物はいつも方針を答える (既定は accept)。nft はそれで基本の鎖と見る
            unsigned char b[4]; nft_put32(b, 1 /* NF_ACCEPT */);
            al += nft_put_attr(g_nft_ab + al, 5 /* POLICY */, b, 4);
        }
        struct nft_rec *r = nft_find(s, NFTK_CHAIN, fam, t, nm, 0);
        if (r) {
            if (excl) { g_nft_bad_at = nft_attr_hdr(a, n, 3); return -EEXIST; }
            if (!nft_attr(a, n, 5, 0)) return 0;  // 方針 (POLICY) の書き換えだけ受ける
            uint64_t oh = r->handle; r->dead = 1;
            struct nft_rec *r2 = nft_add(s, NFTK_CHAIN, fam, t, nm, g_nft_ab, al);
            if (!r2) return -ENOMEM;
            r2->handle = oh;
            return 0;
        }
        r = nft_add(s, NFTK_CHAIN, fam, t, nm, g_nft_ab, al);
        if (!r) return -ENOMEM;
        r->handle = nft_new_handle(s, fam, t);
        return 0;
    }
    case 5: case 27: {  // DELCHAIN・DESTROYCHAIN (TABLE 1・HANDLE 2・NAME 3)。中の規則も消える
        nft_attr_str(a, n, 1, t, sizeof(t)); nft_attr_str(a, n, 3, nm, sizeof(nm)); nft_attr_u64(a, n, 2, &h);
        struct nft_rec *r = nft_find(s, NFTK_CHAIN, fam, t, nm, h);
        if (!r) return msg == 27 ? 0 : -ENOENT;
        NFT_FOR(s, x) if (x->kind == NFTK_RULE && x->family == fam && streq(x->table, t) && streq(x->name, r->name)) nft_del_rule(s, x);
        r->dead = 1;
        return 0;
    }
    case 6: {  // NEWRULE (TABLE 1・CHAIN 2・HANDLE 3・EXPRESSIONS 4・POSITION 6・USERDATA 7・ID 8・POSITION_ID 9・CHAIN_ID 10)
        if (!nft_attr_str(a, n, 1, t, sizeof(t)) || !nft_attr_str(a, n, 2, nm, sizeof(nm))) return -EINVAL;
        if (!nft_table(s, fam, t)) return -ENOENT;
        if (!nft_find(s, NFTK_CHAIN, fam, t, nm, 0)) return -ENOENT;
        uint64_t pos = 0, rh = 0;
        nft_attr_u64(a, n, 6, &pos);
        int replace = (q->flags & 0x100) && nft_attr_u64(a, n, 3, &rh);
        // 並び: APPEND は pos の後 (無ければ最後)、そうでなければ pos の前 (無ければ最初)
        int64_t lo = (int64_t)0x8000000000000000ll + 1, hi = (int64_t)0x7fffffffffffffffll, ref = 0;
        int have_ref = 0;
        struct nft_rec *old = 0;
        NFT_FOR(s, x) {
            if (x->kind != NFTK_RULE || x->family != fam || !streq(x->table, t) || !streq(x->name, nm)) continue;
            if (replace && x->handle == rh) old = x;
            if (pos && x->handle == pos) { ref = x->order; have_ref = 1; }
        }
        if (replace && !old) return -ENOENT;
        if (pos && !have_ref) return -ENOENT;
        int64_t ord;
        if (old) ord = old->order;
        else {
            int append = (q->flags & 0x800) != 0;
            int64_t mn = 0, mx = 0; int any = 0;
            NFT_FOR(s, x) {
                if (x->kind != NFTK_RULE || x->family != fam || !streq(x->table, t) || !streq(x->name, nm)) continue;
                if (!any || x->order < mn) mn = x->order;
                if (!any || x->order > mx) mx = x->order;
                any = 1;
                if (have_ref && append && x->order > ref && x->order < hi) hi = x->order;
                if (have_ref && !append && x->order < ref && x->order > lo) lo = x->order;
            }
            if (!any) ord = 0;
            else if (!have_ref) ord = append ? mx + 1024 : mn - 1024;
            else if (append) ord = hi == (int64_t)0x7fffffffffffffffll ? ref + 1024 : ref + (hi - ref) / 2;
            else ord = lo == (int64_t)0x8000000000000000ll + 1 ? ref - 1024 : lo + (ref - lo) / 2;
            if (have_ref && (ord == ref || ord == hi || ord == lo)) return -ENOSPC;  // ⚠ 間が詰まった (並べ直しはまだ)
        }
        // 式の中の名前の無い集合を振った名前に
        unsigned long el;
        const unsigned char *ex = nft_attr(a, n, 4, &el);
        static unsigned char fixed[32768];
        char used[16][64]; int nused = 0;
        unsigned long w = 0;
        static const int drop[] = { 1, 2, 3, 4, 6, 8, 9, 10 };
        w = nft_attr_strip(g_nft_ab, a, n, drop, 8);
        if (ex) {
            unsigned long fl = nft_fix_exprs(fixed, ex, el, used, &nused);
            if (w + fl + 8 > sizeof(g_nft_ab)) return -E2BIG;
            *(uint16_t *)(g_nft_ab + w) = (uint16_t)(4 + fl); *(uint16_t *)(g_nft_ab + w + 2) = 4 | 0x8000;
            memcpy(g_nft_ab + w + 4, fixed, fl);
            w += 4 + fl;
        }
        uint64_t nh = old ? old->handle : nft_new_handle(s, fam, t);
        if (old) nft_del_rule(s, old);
        struct nft_rec *r = nft_add(s, NFTK_RULE, fam, t, nm, g_nft_ab, w);
        if (!r) return -ENOMEM;
        r->handle = nh; r->order = ord;
        for (int k = 0; k < nused; k++)  // 名前の無い集合はこの規則のもの
            NFT_FOR(s, x) if ((x->kind == NFTK_SET || x->kind == NFTK_ELEM) && !x->owner && x->family == fam && streq(x->table, t) && streq(x->name, used[k]) && startswith(x->name, "__")) x->owner = nh;
        return 0;
    }
    case 8: case 28: {  // DELRULE・DESTROYRULE (TABLE 1・CHAIN 2・HANDLE 3)。handle が無ければ鎖 (か表) の規則を全部
        if (!nft_attr_str(a, n, 1, t, sizeof(t))) return -EINVAL;
        if (!nft_table(s, fam, t)) return msg == 28 ? 0 : -ENOENT;
        int hc = nft_attr_str(a, n, 2, nm, sizeof(nm));
        if (hc && !nft_find(s, NFTK_CHAIN, fam, t, nm, 0)) return msg == 28 ? 0 : -ENOENT;
        if (nft_attr_u64(a, n, 3, &h)) {
            struct nft_rec *r = 0;
            NFT_FOR(s, x) if (x->kind == NFTK_RULE && x->family == fam && streq(x->table, t) && x->handle == h) r = x;
            if (!r) return msg == 28 ? 0 : -ENOENT;
            nft_del_rule(s, r);
            return 0;
        }
        NFT_FOR(s, x) if (x->kind == NFTK_RULE && x->family == fam && streq(x->table, t) && (!hc || streq(x->name, nm))) nft_del_rule(s, x);
        return 0;
    }
    case 9: {  // NEWSET (TABLE 1・NAME 2・…・ID 10・HANDLE 16)
        if (!nft_attr_str(a, n, 1, t, sizeof(t)) || !nft_attr_str(a, n, 2, nm, sizeof(nm))) return -EINVAL;
        if (!nft_table(s, fam, t)) return -ENOENT;
        uint32_t id = 0;
        int hasid = nft_attr_u32(a, n, 10, &id);
        int pct = 0;
        for (const char *c = nm; *c; c++) if (c[0] == '%' && c[1] == 'd') pct = 1;
        if (pct) {  // 名前の無い集合: "__set%d" の %d を空いている一番小さい番号に (本物と同じ)
            char base[48]; size_t bl = 0;
            for (const char *c = nm; *c && !(c[0] == '%' && c[1] == 'd') && bl < 40; c++) base[bl++] = *c;
            for (unsigned k = 0; k < 100000; k++) {
                memcpy(nm, base, bl);
                size_t dl = put_dec(nm + bl, k);
                nm[bl + dl] = 0;
                if (!nft_find(s, NFTK_SET, fam, t, nm, 0)) break;
            }
        } else if (nft_find(s, NFTK_SET, fam, t, nm, 0)) return excl ? -EEXIST : 0;
        static const int drop[] = { 1, 2, 10, 16 };
        unsigned long al = nft_attr_strip(g_nft_ab, a, n, drop, 4);
        struct nft_rec *r = nft_add(s, NFTK_SET, fam, t, nm, g_nft_ab, al);
        if (!r) return -ENOMEM;
        r->handle = nft_new_handle(s, fam, t);
        if (hasid && g_nft_nids < 64) { g_nft_ids[g_nft_nids].id = id; memcpy(g_nft_ids[g_nft_nids].name, nm, strlen(nm) + 1); g_nft_ids[g_nft_nids].handle = r->handle; g_nft_nids++; }
        return 0;
    }
    case 11: case 29: {  // DELSET・DESTROYSET (TABLE 1・NAME 2・HANDLE 16)
        nft_attr_str(a, n, 1, t, sizeof(t)); nft_attr_str(a, n, 2, nm, sizeof(nm)); nft_attr_u64(a, n, 16, &h);
        struct nft_rec *r = nft_find(s, NFTK_SET, fam, t, nm, h);
        if (!r) return msg == 29 ? 0 : -ENOENT;
        nft_del_set(s, r);
        return 0;
    }
    case 12: {  // NEWSETELEM (TABLE 1・SET 2・ELEMENTS 3・SET_ID 4)
        if (!nft_attr_str(a, n, 1, t, sizeof(t))) return -EINVAL;
        uint32_t id;
        const char *sn = nft_attr_u32(a, n, 4, &id) ? nft_id_name(id) : 0;
        if (!sn) { if (!nft_attr_str(a, n, 2, nm, sizeof(nm))) return -EINVAL; sn = nm; }
        struct nft_rec *set = nft_find(s, NFTK_SET, fam, t, sn, 0);
        if (!set) return -ENOENT;
        unsigned long el;
        const unsigned char *e = nft_attr(a, n, 3, &el);
        if (!e || !el) return 0;
        struct nft_rec *r = nft_add(s, NFTK_ELEM, fam, t, set->name, e, el);
        if (!r) return -ENOMEM;
        // libnftnl は要素の属性の種類を 1, 2, 3 … と数えて送るが、本物の答えはどれも NFTA_LIST_ELEM (1)。nft は 1 しか読まない
        for (unsigned long o = 0; o + 4 <= r->alen;) {
            uint16_t al = *(uint16_t *)(r->attrs + o);
            if (al < 4) break;
            *(uint16_t *)(r->attrs + o + 2) = (uint16_t)((*(uint16_t *)(r->attrs + o + 2) & 0xc000) | 1);
            o += NLM_ALIGN(al);
        }
        r->owner = set->owner;
        return 0;
    }
    case 14: case 30: {  // DELSETELEM・DESTROYSETELEM: 要素の指定が無ければ空にする。あれば鍵 (KEY の DATA_VALUE) が同じものを外す (1.0.316)
        if (!nft_attr_str(a, n, 1, t, sizeof(t)) || !nft_attr_str(a, n, 2, nm, sizeof(nm))) return -EINVAL;
        struct nft_rec *set = nft_find(s, NFTK_SET, fam, t, nm, 0);
        if (!set) return msg == 30 ? 0 : -ENOENT;
        unsigned long el;
        const unsigned char *e = nft_attr(a, n, 3, &el);
        if (!e) {
            NFT_FOR(s, x) if (x->kind == NFTK_ELEM && x->family == fam && streq(x->table, t) && streq(x->name, nm)) x->dead = 1;
            return 0;
        }
        for (unsigned long o = 0; o + 4 <= el;) {  // 要求の要素ごと
            uint16_t al = *(const uint16_t *)(e + o);
            if (al < 4 || o + al > el) break;
            unsigned long kl;
            const unsigned char *k = nft_elem_key(e + o + 4, al - 4u, &kl);
            const unsigned char *eh = e + o;  // この要素の入れ子 (本物は見つからない要素を指す)
            o += NLM_ALIGN(al);
            if (!k) return -EINVAL;
            int found = 0;
            NFT_FOR(s, x) {
                if (found || x->kind != NFTK_ELEM || x->family != fam || !streq(x->table, t) || !streq(x->name, nm)) continue;
                // 記録の中の要素から、鍵が同じものを詰めて外す
                unsigned long w = 0;
                for (unsigned long q = 0; q + 4 <= x->alen;) {
                    uint16_t bl = *(uint16_t *)(x->attrs + q);
                    if (bl < 4 || q + bl > x->alen) break;
                    unsigned long xl;
                    const unsigned char *xk = nft_elem_key(x->attrs + q + 4, bl - 4u, &xl);
                    unsigned long step = NLM_ALIGN(bl);
                    if (!found && xk && xl == kl && !memcmp(xk, k, kl)) found = 1;
                    else { if (w != q) memmove(x->attrs + w, x->attrs + q, step); w += step; }
                    q += step;
                }
                x->alen = (uint32_t)w;
                if (!w) x->dead = 1;
            }
            if (!found && msg == 14) { g_nft_bad_at = eh; return -ENOENT; }
        }
        return 0;
    }
    default:
        return -EOPNOTSUPP;  // OBJ・FLOWTABLE など
    }
}

// 一覧・1 つの問い合わせ (batch の外)
static void nft_get(int i, const struct z2_nlmsghdr *q, struct nft_store *s) {
    int msg = q->type & 0xff, fam = ((const unsigned char *)q)[16];
    const unsigned char *a = (const unsigned char *)q + 20;
    unsigned long n = q->len - 20u;
    int dump = (q->flags & 0x300) == 0x300;
    char t[64] = { 0 }, nm[64] = { 0 };
    switch (msg) {
    case 16: {  // GETGEN → NEWGEN (GEN_ID 1・PROC_PID 2・PROC_NAME 3)
        unsigned long o = nft_msg_begin(g_nft_out, i, 15, 0, q->seq, 0, s);
        unsigned char b[4];
        nft_put32(b, s->gen); o += nft_put_attr(g_nft_out + o, 1, b, 4);
        nft_msg_end(i, g_nft_out, o);
        return;
    }
    case 1:  // GETTABLE
        if (dump) { nft_dump(i, q, s, NFTK_TABLE, fam, "", ""); return; }
        if (!nft_attr_str(a, n, 1, t, sizeof(t))) { nl_error(i, q, -EINVAL); return; }
        { struct nft_rec *r = nft_table(s, fam, t);
          if (!r) { nl_error(i, q, -ENOENT); return; }
          nft_msg_end(i, g_nft_out, nft_rec_msg(g_nft_out, i, s, r, 0, q->seq)); }
        if (q->flags & 4) nl_error(i, q, 0);
        return;
    case 4:  // GETCHAIN (TABLE 1・NAME 3)
        nft_attr_str(a, n, 1, t, sizeof(t));
        if (dump) { nft_dump(i, q, s, NFTK_CHAIN, fam, t, ""); return; }
        nft_attr_str(a, n, 3, nm, sizeof(nm));
        { struct nft_rec *r = t[0] ? nft_find(s, NFTK_CHAIN, fam, t, nm, 0) : 0;
          if (!r) { nl_error(i, q, -ENOENT); return; }
          nft_msg_end(i, g_nft_out, nft_rec_msg(g_nft_out, i, s, r, 0, q->seq)); }
        if (q->flags & 4) nl_error(i, q, 0);
        return;
    case 7: case 25:  // GETRULE・GETRULE_RESET (TABLE 1・CHAIN 2)
        nft_attr_str(a, n, 1, t, sizeof(t)); nft_attr_str(a, n, 2, nm, sizeof(nm));
        if (dump) { nft_dump(i, q, s, NFTK_RULE, fam, t, nm); return; }
        nl_error(i, q, -EOPNOTSUPP);
        return;
    case 10:  // GETSET (TABLE 1・NAME 2)
        nft_attr_str(a, n, 1, t, sizeof(t));
        if (dump) { nft_dump(i, q, s, NFTK_SET, fam, t, ""); return; }
        nft_attr_str(a, n, 2, nm, sizeof(nm));
        { struct nft_rec *r = t[0] ? nft_find(s, NFTK_SET, fam, t, nm, 0) : 0;
          if (!r) { nl_error(i, q, -ENOENT); return; }
          nft_msg_end(i, g_nft_out, nft_rec_msg(g_nft_out, i, s, r, 0, q->seq)); }
        if (q->flags & 4) nl_error(i, q, 0);
        return;
    case 13: case 33: {  // GETSETELEM (TABLE 1・SET 2): 一覧で 1 つの集合
        if (!nft_attr_str(a, n, 1, t, sizeof(t)) || !nft_attr_str(a, n, 2, nm, sizeof(nm))) { nl_error(i, q, -EINVAL); return; }
        struct nft_rec *set = nft_find(s, NFTK_SET, fam, t, nm, 0);
        if (!set) { nl_error(i, q, -ENOENT); return; }
        nft_msg_end(i, g_nft_out, nft_elems_msg(g_nft_out, i, s, set, 2, q->seq));
        nl_done(i, q);
        return;
    }
    case 19: case 21: case 23:  // GETOBJ・GETOBJ_RESET・GETFLOWTABLE: 何も無い
        if (dump) nl_done(i, q); else nl_error(i, q, -ENOENT);
        return;
    default:
        nl_error(i, q, -EOPNOTSUPP);
    }
}

// ---- -p (ポートの公開・段 2・1.0.311) ----------------------------------------------------------------
// 最初の名前空間の規則から DNAT の形 (`tcp dport <公開する番号> … dnat ip to <中の IP>:<port>`) を集め、公開する番号ごとに中継の
// プロセス (nft_proxy) を起こす。中継は本物の Android の 0.0.0.0:<番号> (ip daddr の指定があればその IP) で待ち、受けた接続を
// §vnet の名前空間の中の待ち受けへ繋いで両方向に流す。規則が消えたら (世代が変わるたびに 1 秒ごとに見る) 終わる。
// 同じ番号で待てなければ (もう中継が居る) すぐ終わるので、batch のたびに起こしても重ならない。TCP と UDP
struct nft_map { uint8_t proto, pad; uint16_t hport, cport; uint8_t hip[4], cip[4]; };
// iptables (nf_tables 版) の -j DNAT は nft の nat の式ではなく、iptables の拡張を包んだ式 (xt target "DNAT") で入る
// (Alpine の netavark は firewall_driver が iptables・1.1.47)。属性は NAME 1・REV 2・INFO 3 で、INFO は nf_nat_* の構造体そのまま
// (flags と rangesize はこの機械の並び、IP と port はネットワークの並び)。IPv4 の表だけ
static int nft_xt_dnat(const struct nft_rec *r, const unsigned char *d, unsigned long dl, int have_port, int l4, struct nft_map *m) {
    char tn[16] = { 0 };
    uint32_t rev = 0, flags = 0;
    unsigned long il;
    nft_attr_str(d, dl, 1, tn, sizeof(tn));
    nft_attr_u32(d, dl, 2, &rev);
    const unsigned char *in = nft_attr(d, dl, 3, &il), *ip, *pt;
    if (!streq(tn, "DNAT") || r->family != 2 /* NFPROTO_IPV4 */ || !have_port || !in) return 0;
    if (rev == 0) {  // nf_nat_ipv4_multi_range_compat: rangesize・flags・min_ip・max_ip・min・max
        uint32_t rs;
        if (il < 20) return 0;
        memcpy(&rs, in, 4); memcpy(&flags, in + 4, 4);
        if (rs != 1) return 0;
        ip = in + 8; pt = in + 16;
    } else if (rev == 1 || rev == 2) {  // nf_nat_range・nf_nat_range2: flags・min_addr (16)・max_addr (16)・min_proto・max_proto (・base_proto)
        if (il < 40) return 0;
        memcpy(&flags, in, 4);
        ip = in + 4; pt = in + 36;
    } else return 0;
    if (!(flags & 1 /* NF_NAT_RANGE_MAP_IPS */)) return 0;
    memcpy(m->cip, ip, 4);
    m->cport = flags & 2 /* NF_NAT_RANGE_PROTO_SPECIFIED */ ? (uint16_t)((pt[0] << 8) | pt[1]) : m->hport;
    m->proto = (uint8_t)l4;
    return 1;
}
// 規則の式から DNAT を 1 つ読む。見つかれば 1
static int nft_rule_dnat(const struct nft_rec *r, struct nft_map *m) {
    unsigned long el;
    const unsigned char *ex = nft_attr(r->attrs, r->alen, 4, &el);
    if (!ex) return 0;
    enum { RK_NONE, RK_L4, RK_DPORT, RK_DADDR };
    int rk[32] = { 0 };
    unsigned char rv[32][16];
    unsigned char rvl[32] = { 0 };
    int l4 = 6, have_port = 0;
    memset(m, 0, sizeof(*m));
    for (unsigned long o = 0; o + 4 <= el;) {
        uint16_t al = *(const uint16_t *)(ex + o);
        if (al < 4 || o + al > el) break;
        const unsigned char *e = ex + o + 4;
        unsigned long l = al - 4u, dl;
        char nm[16] = { 0 };
        nft_attr_str(e, l, 1, nm, sizeof(nm));
        const unsigned char *d = nft_attr(e, l, 2, &dl);
        uint32_t reg = 0, v = 0;
        if (d && streq(nm, "meta") && nft_attr_u32(d, dl, 1, &reg) && nft_attr_u32(d, dl, 2, &v) && reg < 32)
            rk[reg] = v == 16 /* NFT_META_L4PROTO */ ? RK_L4 : RK_NONE;
        else if (d && streq(nm, "payload") && nft_attr_u32(d, dl, 1, &reg) && reg < 32) {
            uint32_t base = 0, off = 0, len = 0;
            nft_attr_u32(d, dl, 2, &base); nft_attr_u32(d, dl, 3, &off); nft_attr_u32(d, dl, 4, &len);
            // IPv4 の protocol (network header + 9) は iptables の -p の形 (nft は meta l4proto)
            rk[reg] = base == 2 && off == 2 && len == 2 ? RK_DPORT : base == 1 && off == 16 && len == 4 ? RK_DADDR
                    : base == 1 && off == 9 && len == 1 ? RK_L4 : RK_NONE;
        } else if (d && streq(nm, "cmp") && nft_attr_u32(d, dl, 1, &reg) && reg < 32) {
            uint32_t op = 1; unsigned long vl, xl;
            nft_attr_u32(d, dl, 2, &op);
            const unsigned char *x = nft_attr(d, dl, 3, &xl), *val = x ? nft_attr(x, xl, 1, &vl) : 0;
            if (op == 0 /* EQ */ && val) {
                if (rk[reg] == RK_L4 && vl >= 1) l4 = val[0];
                else if (rk[reg] == RK_DPORT && vl >= 2) { m->hport = (uint16_t)((val[0] << 8) | val[1]); have_port = 1; }
                else if (rk[reg] == RK_DADDR && vl >= 4) memcpy(m->hip, val, 4);
            }
        } else if (d && streq(nm, "immediate") && nft_attr_u32(d, dl, 1, &reg) && reg < 32) {
            unsigned long xl, vl;
            const unsigned char *x = nft_attr(d, dl, 2, &xl), *val = x ? nft_attr(x, xl, 1, &vl) : 0;
            if (val && vl <= 16) { memcpy(rv[reg], val, vl); rvl[reg] = (unsigned char)vl; }
        } else if (d && streq(nm, "nat")) {
            uint32_t ty = 9, fam = 0, ra = 0, rp = 0;
            nft_attr_u32(d, dl, 1, &ty); nft_attr_u32(d, dl, 2, &fam); nft_attr_u32(d, dl, 3, &ra); nft_attr_u32(d, dl, 5, &rp);
            if (ty != 1 /* NFT_NAT_DNAT */ || fam != 2 /* NFPROTO_IPV4 */ || !have_port || ra >= 32 || rp >= 32 || rvl[ra] != 4) return 0;
            memcpy(m->cip, rv[ra], 4);
            m->cport = rp && rvl[rp] == 2 ? (uint16_t)((rv[rp][0] << 8) | rv[rp][1]) : m->hport;
            m->proto = (uint8_t)l4;
            return 1;
        } else if (d && streq(nm, "target")) {  // iptables の -j (規則の最後の式)
            return nft_xt_dnat(r, d, dl, have_port, l4, m);
        }
        o += NLM_ALIGN(al);
    }
    return 0;
}
static int nft_maps(struct nft_store *s, struct nft_map *out, int cap) {  // 表のすべての DNAT
    int n = 0;
    NFT_FOR(s, r) if (r->kind == NFTK_RULE && n < cap && nft_rule_dnat(r, &out[n])) n++;
    return n;
}
#ifndef Z2NFT_SHIM
// 名前空間内の内蔵 DNS はループバックの 53 番を、同じ IP の空きポートへ DNAT する。
// 規則を書き戻したときだけ表を差し替える。削除された規則の転送もここで消える。
static void nft_dns_sync(struct nft_store *S) {
    struct vn_dns_redirect redirects[2] = { 0 };
    NFT_FOR(S, r) {
        struct nft_map m;
        if (r->kind != NFTK_RULE || !nft_rule_dnat(r, &m) || m.hport != VN_DNS_PORT ||
            m.hip[0] != 127 || memcmp(m.hip, m.cip, 4) || !m.cport || m.cport == m.hport ||
            (m.proto != 6 && m.proto != 17)) continue;
        struct vn_dns_redirect *d = &redirects[m.proto == 17];
        memcpy(d->ip, m.hip, sizeof(d->ip));
        d->port = m.cport;
    }
    net_lock();
    memcpy(g_net->dns_redirects, redirects, sizeof(redirects));
    net_unlock();
}

// 中継の始まり・終わりの記録 (<置き場>/ns-host/nft-proxy.log。中継は fd を全部閉じるので、ここだけが様子を知る手がかり)
static void nft_plog(const char *what, const struct nft_map *m, long v) {
    char p[Z2P_MAX], b[160];
    if (net_base(p) < 0) return;
    size_t o = strlen(p);
    if (o + 32 > sizeof(p)) return;
    memcpy(p + o, "/ns-" VN_HOST "/nft-proxy.log", 27);
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC, 0600, 0, 0);
    if (fd < 0) return;
    size_t n = 0;
    n += put_dec(b + n, (unsigned long)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0)); b[n++] = ' ';
    n += put_str_raw(b + n, what); b[n++] = ' ';
    n += put_str_raw(b + n, m->proto == 17 ? "udp " : "tcp ");
    n += put_dec(b + n, m->hport); b[n++] = ' ';
    for (int k = 0; k < 4; k++) { n += put_dec(b + n, m->cip[k]); b[n++] = k < 3 ? '.' : ':'; }
    n += put_dec(b + n, m->cport); b[n++] = ' ';
    if (v < 0) { b[n++] = '-'; v = -v; }
    n += put_dec(b + n, (unsigned long)v); b[n++] = '\n';
    z2_raw_svc(SYS_write, fd, (long)b, (long)n, 0, 0, 0);
    z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
}
// 世代が変わっていたら、まだ自分の DNAT があるか見る。無ければ終わる (m は新しい行き先に)
static void nft_proxy_check(struct nft_store *S, uint32_t *seen, struct nft_map *m) {
    if (S->gen == *seen) return;
    *seen = S->gen;
    struct nft_map ms[64];
    ns_lock(&S->lock);
    int n = nft_maps(S, ms, 64), still = 0;
    ns_unlock(&S->lock);
    for (int k = 0; k < n; k++) if (ms[k].proto == m->proto && ms[k].hport == m->hport && !memcmp(ms[k].hip, m->hip, 4)) { still = 1; *m = ms[k]; }
    if (!still) { nft_plog("end", m, 0); z2_raw_svc(SYS_exit_group, 0, 0, 0, 0, 0, 0); }
}
// UDP の中継: 送り主 (本物の IP:port) ごとに host の表の UDP のソケットの代わりを 1 つ持ち、中へは §vnet の sendto で送り、
// 中からの答えは送り主へ返す。60 秒何も無い送り主は片付ける
static void nft_proxy_udp(struct nft_store *S, struct nft_map m, long us) {
    enum { UMAX = 64 };
    struct { long v; unsigned char peer[28]; uint32_t pl; long last; } ss[UMAX];
    int ns2 = 0;
    uint32_t seen = S->gen;
    static unsigned char buf[65536];
    for (;;) {
        struct { int fd; short ev, rev; } pf[1 + UMAX];
        pf[0].fd = (int)us; pf[0].ev = 1; pf[0].rev = 0;
        for (int k = 0; k < ns2; k++) { pf[1 + k].fd = (int)ss[k].v; pf[1 + k].ev = 1; pf[1 + k].rev = 0; }
        struct { long s, ns; } to = { 1, 0 };
        long pn = z2_raw_svc(SYS_ppoll, (long)pf, 1 + ns2, (long)&to, 0, 8, 0);
        nft_proxy_check(S, &seen, &m);
        struct { long s, ns; } now = { 0, 0 };
        z2_raw_svc(SYS_clock_gettime, 1, (long)&now, 0, 0, 0, 0);
        int npoll = ns2;  // pf に入っている送り主 (TCP と同じ ⚠。足した送り主は次の回から・片付けは処理の後で)
        if (pn > 0) {
            if (pf[0].rev & 1) {
                unsigned char from[28]; uint32_t fl = sizeof(from);
                long n = z2_raw_svc(SYS_recvfrom, us, (long)buf, sizeof(buf), 0x40 /* DONTWAIT */, (long)from, (long)&fl);
                if (n >= 0 && fl <= sizeof(from)) {
                    int k = 0;
                    while (k < ns2 && (ss[k].pl != fl || memcmp(ss[k].peer, from, fl))) k++;
                    if (k == ns2 && ns2 < UMAX) {
                        void *t = vnet_tmp_push(vn_host(0));  // このスレッドだけ (1.1.2)
                        long v = g_net ? vs_mksock(2, 2, 0) : -1;
                        vnet_tmp_pop(t);
                        if (v >= 0) { ss[ns2].v = v; memcpy(ss[ns2].peer, from, fl); ss[ns2].pl = fl; ns2++; }
                    }
                    if (k < ns2) {
                        ss[k].last = now.s;
                        unsigned char ta[16] = { 2, 0, (unsigned char)(m.cport >> 8), (unsigned char)m.cport };
                        memcpy(ta + 4, m.cip, 4);
                        unsigned long long rr[6] = { (unsigned long long)ss[k].v, (unsigned long long)(uintptr_t)buf, (unsigned long long)n, 0, (unsigned long long)(uintptr_t)ta, 16 };
                        void *t = vnet_tmp_push(vn_host(0));
                        if (g_net) vs_handle(SYS_sendto, rr);
                        vnet_tmp_pop(t);
                    }
                }
            }
            for (int k = 0; k < npoll; k++) {
                if (!(pf[1 + k].rev & 1)) continue;
                long n = z2_raw_svc(SYS_recvfrom, ss[k].v, (long)buf, sizeof(buf), 0x40, 0, 0);
                if (n >= 0) { ss[k].last = now.s; z2_raw_svc(SYS_sendto, us, (long)buf, n, 0, (long)ss[k].peer, ss[k].pl); }
            }
        }
        for (int k = ns2 - 1; k >= 0; k--) if (now.s - ss[k].last > 60) { z2_raw_svc(SYS_close, ss[k].v, 0, 0, 0, 0, 0); ss[k] = ss[--ns2]; }
    }
}
// rootful の -p で取り置いたソケットを pidfd_getfd で分けてもらう。見つからなければ -1。
// 待ち受けている (SO_ACCEPTCONN) ものは、コンテナエンジンと監視プロセスの取り置きだけを候補にする。
// DNAT 規則を設定する時点では、エンジンがまだ監視プロセスへソケットを渡していないことがある。
// この取り置きは accept に使われない。Linux では DNAT がソケットを探す前に行き先を変える。
static long nft_steal_port(const struct nft_map *m, int udp) {
    long self = z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0);
    long pd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)"/proc", O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
    if (pd < 0) return -1;
    static unsigned char de[8192], de2[4096];
    long n, found = -1;
    while (found < 0 && (n = z2_raw_svc(SYS_getdents64, pd, (long)de, sizeof(de), 0, 0, 0)) > 0) {
        for (long o = 0; o < n && found < 0;) {
            unsigned short rl = *(unsigned short *)(de + o + 16);
            const char *dn = (const char *)(de + o + 19);
            o += rl;
            long pid = 0;
            for (const char *c = dn; *c; c++) { if (*c < '0' || *c > '9') { pid = 0; break; } pid = pid * 10 + (*c - '0'); }
            if (pid <= 0 || pid == self) continue;
            char fp[48];
            size_t k = put_str_raw(fp, "/proc/");
            k += put_dec(fp + k, (unsigned long)pid);
            put_str_raw(fp + k, "/fd");
            long fdd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)fp, O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
            if (fdd < 0) continue;
            long pfd = z2_raw_svc(434 /* pidfd_open */, pid, 0, 0, 0, 0, 0);
            int port_reserver = 0;
            {
                char cp[48], cm[16] = { 0 };
                size_t ck = put_str_raw(cp, "/proc/");
                ck += put_dec(cp + ck, (unsigned long)pid);
                put_str_raw(cp + ck, "/comm");
                long cf = z2_raw_svc(SYS_openat, AT_FDCWD, (long)cp, O_RDONLY | O_CLOEXEC, 0, 0, 0);
                if (cf >= 0) {
                    long cn = z2_raw_svc(SYS_read, cf, (long)cm, sizeof(cm) - 1, 0, 0, 0);
                    z2_raw_svc(SYS_close, cf, 0, 0, 0, 0, 0);
                    port_reserver = cn == 7 && cm[6] == '\n' &&
                                    (!memcmp(cm, "podman", 6) || !memcmp(cm, "conmon", 6));
                }
            }
            long n2;
            while (pfd >= 0 && found < 0 && (n2 = z2_raw_svc(SYS_getdents64, fdd, (long)de2, sizeof(de2), 0, 0, 0)) > 0) {
                for (long o2 = 0; o2 < n2 && found < 0;) {
                    unsigned short rl2 = *(unsigned short *)(de2 + o2 + 16);
                    const char *fn = (const char *)(de2 + o2 + 19);
                    o2 += rl2;
                    long num = 0; int ok = fn[0] != 0;
                    for (const char *c = fn; *c; c++) { if (*c < '0' || *c > '9') { ok = 0; break; } num = num * 10 + (*c - '0'); }
                    if (!ok) continue;
                    char lk[32];
                    long ll = z2_raw_svc(SYS_readlinkat, fdd, (long)fn, (long)lk, sizeof(lk) - 1, 0, 0);
                    if (ll < 8 || memcmp(lk, "socket:[", 8)) continue;
                    long f = z2_raw_svc(438 /* pidfd_getfd */, pfd, num, 0, 0, 0, 0);
                    if (f < 0) continue;
                    int dom = 0, ty = 0, acc = 0; uint32_t l1 = 4, l2 = 4, l3 = 4;
                    unsigned char sa[28]; uint32_t sl = sizeof(sa);
                    int hit = z2_raw_svc(SYS_getsockopt, f, 1, 39 /* SO_DOMAIN */, (long)&dom, (long)&l1, 0) == 0 && (dom == 2 || dom == 10) &&
                              z2_raw_svc(SYS_getsockopt, f, 1, 3 /* SO_TYPE */, (long)&ty, (long)&l2, 0) == 0 && ty == (udp ? 2 : 1) &&
                              z2_raw_svc(SYS_getsockopt, f, 1, 30 /* SO_ACCEPTCONN */, (long)&acc, (long)&l3, 0) == 0 && (!acc || port_reserver) &&
                              z2_raw_svc(SYS_getsockname, f, (long)sa, (long)&sl, 0, 0, 0) == 0 &&
                              ((sa[2] << 8) | sa[3]) == m->hport;
                    if (hit && dom == 2) hit = !memcmp(sa + 4, m->hip, 4);
                    else if (hit) {  // Go の ":<番号>" は IPv6 の [::] (IPv4 も受ける)。IPv4 の形 (::ffff:a.b.c.d) でもよい
                        uint8_t want[16]; ip_set_v4(want, m->hip);
                        hit = (ip_any(sa + 8) && ip_any(want)) || !memcmp(sa + 8, want, 16);
                    }
                    if (hit) { z2_raw_svc(SYS_fcntl, f, 2 /* F_SETFD */, 1 /* FD_CLOEXEC */, 0, 0, 0); found = f; }
                    else z2_raw_svc(SYS_close, f, 0, 0, 0, 0, 0);
                }
            }
            if (pfd >= 0) z2_raw_svc(SYS_close, pfd, 0, 0, 0, 0, 0);
            z2_raw_svc(SYS_close, fdd, 0, 0, 0, 0, 0);
        }
    }
    z2_raw_svc(SYS_close, pd, 0, 0, 0, 0, 0);
    return found;
}
static void nft_proxy_run(struct nft_store *S, struct nft_map m) {
    z2_raw_svc(SYS_setsid, 0, 0, 0, 0, 0, 0);
    z2_raw_svc(436 /* close_range */, 0, ~0u, 0, 0, 0, 0);  // netavark は nft の出力が閉じるのを待つ
    int udp = m.proto == 17;
    {   // 番号ごとに中継は 1 つ (ns-host/nft-proxy-<tcp|udp>-<番号>.lock を持ち続ける。UDP の取り置きは何度でも分けてもらえるので bind では分からない)
        char lp[Z2P_MAX];
        if (net_base(lp) == 0) {
            size_t o = strlen(lp);
            if (o + 48 < sizeof(lp)) {
                o += put_str_raw(lp + o, "/ns-" VN_HOST "/nft-proxy-");
                o += put_str_raw(lp + o, udp ? "udp-" : "tcp-");
                o += put_dec(lp + o, m.hport);
                put_str_raw(lp + o, ".lock");
                long lf = z2_raw_svc(SYS_openat, AT_FDCWD, (long)lp, O_RDWR | O_CREAT | O_CLOEXEC, 0600, 0, 0);
                if (lf >= 0 && z2_raw_svc(SYS_flock, lf, 2 /* LOCK_EX */ | 4 /* LOCK_NB */, 0, 0, 0, 0) != 0) z2_raw_svc(SYS_exit_group, 0, 0, 0, 0, 0, 0);
                if (lf >= 0) {  // 自分の pid を書く (規則が消えたら nft_proxies_sync がすぐ止める)
                    char pb[48]; size_t pn2 = put_dec(pb, (unsigned long)z2_raw_svc(SYS_getpid, 0, 0, 0, 0, 0, 0));
                    pb[pn2++] = ' ';  // 待ち受ける IP (ip daddr。無ければ 0.0.0.0)
                    for (int k = 0; k < 4; k++) { pn2 += put_dec(pb + pn2, m.hip[k]); if (k < 3) pb[pn2++] = '.'; }
                    z2_raw_svc(SYS_ftruncate, lf, 0, 0, 0, 0, 0);
                    z2_raw_svc(SYS_pwrite64, lf, (long)pb, (long)pn2, 0, 0, 0);
                }
            }
        }
    }
    long ls = z2_raw_svc(SYS_socket, 2, (udp ? 2 : 1) | 02000000, 0, 0, 0, 0);
    int one = 1;
    if (!udp) z2_raw_svc(SYS_setsockopt, ls, 1, 2 /* SO_REUSEADDR */, (long)&one, 4, 0);  // (UDP は付けない: 2 つ目の中継が同じ番号で待ててしまう)
    unsigned char sa[16] = { 2, 0, (unsigned char)(m.hport >> 8), (unsigned char)m.hport };
    memcpy(sa + 4, m.hip, 4);
    long be = ls < 0 ? ls : z2_raw_svc(SYS_bind, ls, (long)sa, 16, 0, 0, 0);
    if (be == -EADDRINUSE) {  // 取り置きのソケットなら分けてもらう
        long st = nft_steal_port(&m, udp);
        if (st >= 0) { z2_raw_svc(SYS_close, ls, 0, 0, 0, 0, 0); ls = st; be = 0; nft_plog("shared", &m, st); }
    }
    if (be == 0 && !udp) be = z2_raw_svc(SYS_listen, ls, 64, 0, 0, 0, 0);
    if (be < 0) { nft_plog("bind", &m, be); z2_raw_svc(SYS_exit_group, 0, 0, 0, 0, 0, 0); }  // もう中継が居る (か使えない番号)
    nft_plog("start", &m, 0);
    if (udp) nft_proxy_udp(S, m, ls);
    enum { PMAX = 32 };
    struct { long a, b; int ea, eb; } pr[PMAX];
    int np = 0;
    uint32_t seen = S->gen;
    static unsigned char buf[65536];
    for (;;) {
        struct { int fd; short ev, rev; } pf[1 + 2 * PMAX];
        int nf = 0;
        pf[nf].fd = (int)ls; pf[nf].ev = 1 /* POLLIN */; pf[nf].rev = 0; nf++;
        for (int k = 0; k < np; k++) {
            pf[nf].fd = pr[k].ea ? -1 : (int)pr[k].a; pf[nf].ev = 1; pf[nf].rev = 0; nf++;
            pf[nf].fd = pr[k].eb ? -1 : (int)pr[k].b; pf[nf].ev = 1; pf[nf].rev = 0; nf++;
        }
        struct { long s, ns; } to = { 1, 0 };
        long pn = z2_raw_svc(SYS_ppoll, (long)pf, nf, (long)&to, 0, 8, 0);
        nft_proxy_check(S, &seen, &m);  // 規則が変わった: まだ自分の DNAT があるか
        if (pn <= 0) continue;
        // ⚠ pf に入っているのは見張った組だけ (npoll 組)。この回に受けた組は次の回から見る。1.1.22 までは受けたばかりの組を、
        //   前の回の pf の残り (前の接続の rev) で「読める」と取り違えて、nginx 側から読もうとして止まった (2 本目から届かない)
        int npoll = np;
        if ((pf[0].rev & 1) && np < PMAX) {
            long c = z2_raw_svc(SYS_accept4, ls, 0, 0, 02000000, 0, 0);
            if (c >= 0) {
                // 中の待ち受けへ: host の表のソケットの代わりを作り、§vnet の connect (vs_handle) で繋ぐ。行き先が名前空間の中で
                // なければ (居ない IP) 繋がない (本物のソケットで外へ出て、繋がるまで中継ごと止まる)
                void *t = vnet_tmp_push(vn_host(0));  // このスレッドだけ (1.1.2)
                uint8_t ip16[16], src[16];
                ip_set_v4(ip16, m.cip);
                struct net_ns *T = g_net ? vn_find_owner(g_net, ip16, src, 3) : 0;
                long v = T && T != VN_EXT && !vn_is_host(T) ? vs_mksock(2, 1, 0) : -1;
                long e = -1;
                if (v >= 0) {
                    unsigned char ta[16] = { 2, 0, (unsigned char)(m.cport >> 8), (unsigned char)m.cport };
                    memcpy(ta + 4, m.cip, 4);
                    unsigned long long rr[6] = { (unsigned long long)v, (unsigned long long)(uintptr_t)ta, 16, 0, 0, 0 };
                    e = vs_handle(SYS_connect, rr) ? (long)rr[0] : -1;
                }
                vnet_tmp_pop(t);
                if (e == 0) { pr[np].a = c; pr[np].b = v; pr[np].ea = pr[np].eb = 0; np++; }
                else { z2_raw_svc(SYS_close, c, 0, 0, 0, 0, 0); if (v >= 0) z2_raw_svc(SYS_close, v, 0, 0, 0, 0, 0); }
            }
        }
        for (int k = 0; k < npoll; k++) {
            for (int side = 0; side < 2; side++) {
                if (side ? pr[k].eb : pr[k].ea) continue;  // 見張っていない側 (fd -1 で渡した)
                short rev = pf[1 + 2 * k + side].rev;
                if (!rev) continue;
                long from = side ? pr[k].b : pr[k].a, to2 = side ? pr[k].a : pr[k].b;
                long n = z2_raw_svc(SYS_read, from, (long)buf, sizeof(buf), 0, 0, 0);
                if (n > 0) {
                    for (long w = 0; w < n;) {
                        long x = z2_raw_svc(SYS_sendto, to2, (long)buf + w, n - w, 0x4000 /* MSG_NOSIGNAL */, 0, 0);
                        if (x <= 0) { n = -1; break; }
                        w += x;
                    }
                }
                if (n <= 0) {  // 片側が終わった: 向こうへ書き終わりを伝える
                    if (side) pr[k].eb = 1; else pr[k].ea = 1;
                    z2_raw_svc(SYS_shutdown, to2, 1 /* SHUT_WR */, 0, 0, 0, 0);
                }
            }
        }
        // 終わった組を外す (処理の後で。途中で詰めると pf の位置とずれる)。後ろから詰めるので、まだ見ていない組を飛ばさない
        for (int k = np - 1; k >= 0; k--) {
            if (!(pr[k].ea && pr[k].eb)) continue;
            z2_raw_svc(SYS_close, pr[k].a, 0, 0, 0, 0, 0); z2_raw_svc(SYS_close, pr[k].b, 0, 0, 0, 0, 0);
            pr[k] = pr[--np];
        }
    }
}
// batch を書き戻した後 (最初の名前空間の表だけ): DNAT ごとに中継を起こす (居れば起こした方がすぐ終わる)
// 規則が消えた (か待ち受ける IP が変わった) 番号の中継を、その場で止めて終わるまで待つ (錠のファイルに pid がある)。
// ⚠ 1.1.23 までは中継が 1 秒ごとの見直しで自分から終わるのを待っていたので、`podman rm -f` の直後に同じ番号で
//   `podman run -p` すると、まだ中継が番号を持っていて「address already in use」(コンテナは Created のまま) になった。
//   錠を取れたら中継はもう居ない (pid の使い回しで別のプロセスを止めない)。止めるのは pidfd で (同じ理由)
static void nft_proxies_stop_stale(const struct nft_map *ms, int n) {
    char dir[Z2P_MAX];
    if (net_base(dir) < 0) return;
    size_t dl = strlen(dir);
    if (dl + 64 > sizeof(dir)) return;
    dl += put_str_raw(dir + dl, "/ns-" VN_HOST);
    long dfd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)dir, O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
    if (dfd < 0) return;
    static unsigned char de[4096];
    long got;
    while ((got = z2_raw_svc(SYS_getdents64, dfd, (long)de, sizeof(de), 0, 0, 0)) > 0) {
        for (long o = 0; o < got;) {
            unsigned short rl = *(unsigned short *)(de + o + 16);
            const char *nm = (const char *)(de + o + 19);
            o += rl;
            int udp;
            const char *q;
            if (startswith(nm, "nft-proxy-tcp-")) udp = 0; else if (startswith(nm, "nft-proxy-udp-")) udp = 1; else continue;
            unsigned long port = 0;
            for (q = nm + 14; *q >= '0' && *q <= '9'; q++) port = port * 10 + (unsigned long)(*q - '0');
            if (!streq(q, ".lock") || !port || port > 65535) continue;
            long lf = z2_raw_svc(SYS_openat, dfd, (long)nm, O_RDWR | O_CLOEXEC, 0, 0, 0);
            if (lf < 0) continue;
            if (z2_raw_svc(SYS_flock, lf, 2 /* LOCK_EX */ | 4 /* LOCK_NB */, 0, 0, 0, 0) == 0) { z2_raw_svc(SYS_close, lf, 0, 0, 0, 0, 0); continue; }  // 居ない
            char pb[48] = { 0 };
            long rn = z2_raw_svc(SYS_pread64, lf, (long)pb, sizeof(pb) - 1, 0, 0, 0);
            long pid = 0;
            for (long k = 0; k < rn && pb[k] >= '0' && pb[k] <= '9'; k++) pid = pid * 10 + (pb[k] - '0');
            // 規則がまだあって IP も同じなら止めない。IP は中継の記録が無いので、規則に同じ番号が 1 つだけで IP が同じときだけ残す
            int keep = 0;
            struct nft_map own;
            memset(&own, 0, sizeof(own));
            for (int k = 0; k < n; k++) if (ms[k].proto == (udp ? 17 : 6) && ms[k].hport == port) { keep = 1; own = ms[k]; }
            if (keep && pid > 0) {  // 中継が待っている IP を /proc/<pid>/net ではなく自分の記録 (pid の後ろの " a.b.c.d") で見る
                const char *ip = pb; while (*ip >= '0' && *ip <= '9') ip++;
                if (*ip == ' ') {
                    uint8_t h[4] = { 0 }; int part = 0; unsigned v = 0; ip++;
                    for (; *ip && part < 4; ip++) { if (*ip == '.') { h[part++] = (uint8_t)v; v = 0; } else if (*ip >= '0' && *ip <= '9') v = v * 10 + (unsigned)(*ip - '0'); else break; }
                    if (part == 3) h[3] = (uint8_t)v;
                    if (memcmp(h, own.hip, 4)) keep = 0;
                }
            }
            if (!keep && pid > 0) {
                long pfd = z2_raw_svc(434 /* pidfd_open */, pid, 0, 0, 0, 0, 0);
                if (pfd >= 0) {
                    z2_raw_svc(424 /* pidfd_send_signal */, pfd, SIGKILL, 0, 0, 0, 0);
                    struct { int fd; short ev, rev; } pf = { (int)pfd, 1, 0 };
                    struct { long s, ns; } to = { 2, 0 };
                    z2_raw_svc(SYS_ppoll, (long)&pf, 1, (long)&to, 0, 8, 0);  // 終わるまで (番号が空くまで)
                    z2_raw_svc(SYS_close, pfd, 0, 0, 0, 0, 0);
                }
            }
            z2_raw_svc(SYS_close, lf, 0, 0, 0, 0, 0);
        }
    }
    z2_raw_svc(SYS_close, dfd, 0, 0, 0, 0, 0);
}
static void nft_proxies_sync(struct nft_store *S) {
    if (g_net) return;
    struct nft_map ms[64];
    int n = nft_maps(S, ms, 64);
    nft_proxies_stop_stale(ms, n);
    for (int k = 0; k < n; k++) {
        if (ms[k].proto != 6 && ms[k].proto != 17) continue;
        long c = z2_raw_svc(SYS_clone, 17 /* SIGCHLD */, 0, 0, 0, 0, 0);
        if (c < 0) nft_plog("clone", &ms[k], c);
        if (c == 0) {
            long g = z2_raw_svc(SYS_clone, 17, 0, 0, 0, 0, 0);
            if (g == 0) nft_proxy_run(S, ms[k]);
            if (g < 0) nft_plog("clone2", &ms[k], g);
            z2_raw_svc(SYS_exit_group, 0, 0, 0, 0, 0, 0);
        }
        if (c > 0) z2_raw_svc(SYS_wait4, c, 0, 0, 0, 0, 0);
    }
}
#else
static void nft_proxies_sync(struct nft_store *S) {  // PC の確かめ: 中継の代わりに読んだ DNAT を出す
    struct nft_map ms[64];
    int n = nft_maps(S, ms, 64);
    for (int k = 0; k < n; k++)
        fprintf(stderr, "DNAT proto=%u %u.%u.%u.%u:%u -> %u.%u.%u.%u:%u\n", ms[k].proto, ms[k].hip[0], ms[k].hip[1], ms[k].hip[2], ms[k].hip[3], ms[k].hport,
                ms[k].cip[0], ms[k].cip[1], ms[k].cip[2], ms[k].cip[3], ms[k].cport);
}
#endif

// iptables-nft は -j MARK などの拡張 (xtables の match / target) を使う前に「この版はあるか」を聞く
// (NFNL_SUBSYS_NFT_COMPAT 11 の NFNL_MSG_COMPAT_GET 0。属性は NAME 1・REV 2・TYPE 3)。答えないと
// 「Extension MARK revision 0 not supported」で、netavark の iptables のネットワーク (Alpine の Podman の既定) が作れなかった (1.1.35)。
// z2k の nft は式をそのまま覚えるだけ (中継は DNAT だけ読む) なので、聞かれた版をそのまま「ある」と答える (本物と同じ形の答え)
static void nft_compat_get(int i, const struct z2_nlmsghdr *q) {
    const unsigned char *a = (const unsigned char *)q + 20;
    unsigned long al = q->len - 20;
    char name[32];
    uint32_t rev = 0, type = 0;
    if (!nft_attr_str(a, al, 1, name, sizeof(name)) || !nft_attr_u32(a, al, 2, &rev) || !nft_attr_u32(a, al, 3, &type)) {
        nl_error(i, q, -EINVAL);
        return;
    }
    unsigned char *o = g_nft_out, be[4];
    unsigned long n = nl_hdr(o, (uint16_t)((11 << 8) | 0), 0, q->seq, g_nl[i].portid);
    o[16] = ((const unsigned char *)q)[16]; o[17] = 0; o[18] = 0; o[19] = 0;  // nfgenmsg (family・版 0・res_id 0)
    n = 20;
    n += nft_put_attr(o + n, 1, name, strlen(name) + 1);
    nft_put32(be, rev); n += nft_put_attr(o + n, 2, be, 4);
    nft_put32(be, type); n += nft_put_attr(o + n, 3, be, 4);
    nft_msg_end(i, o, n);
    if (q->flags & 4 /* NLM_F_ACK */) nl_error(i, q, 0);
}

// NETLINK_NETFILTER の代わりの fd に送られた要求 (g_nl_buf の len バイト) を順に処理する。nl_lock を持って呼ばれる
static void nft_process(int i, unsigned long len) {
    struct nft_store *S = nft_store_get();
    for (unsigned long off = 0; off + 16 <= len;) {
        const struct z2_nlmsghdr *q = (const struct z2_nlmsghdr *)(g_nl_buf + off);
        if (q->len < 16 || off + q->len > len) break;
        off += NLM_ALIGN(q->len);
        if (!S) { nl_error(i, q, -ENOMEM); continue; }
        if (q->type == 16) {  // NFNL_MSG_BATCH_BEGIN: 写しを作る (鍵は END まで持つ)
            ns_lock(&S->lock);
            memcpy(g_nft_tmp, S, sizeof(struct nft_store) + S->used);
            g_nft_cur = (struct nft_store *)g_nft_tmp;
            g_nft_inbatch = 1; g_nft_bad = 0; g_nft_nids = 0;
            continue;
        }
        if (q->type == 17) {  // NFNL_MSG_BATCH_END: 全部が通ったら書き戻して世代を進める
            if (g_nft_inbatch) {
                if (!g_nft_bad) {
                    struct nft_store *c = g_nft_cur;
                    nft_compact(c);
                    c->gen = S->gen + 1;
                    c->lock = S->lock;  // 鍵の値は本物のもの (いま持っている)
                    memcpy((unsigned char *)S + sizeof(unsigned long) + sizeof(int), (unsigned char *)c + sizeof(unsigned long) + sizeof(int),
                           sizeof(struct nft_store) - sizeof(unsigned long) - sizeof(int) + c->used);
#ifndef Z2NFT_SHIM
                    if (g_net) nft_dns_sync(S);
#endif
                }
                g_nft_inbatch = 0;
                int ok = !g_nft_bad;
                ns_unlock(&S->lock);
                if (ok) nft_proxies_sync(S);  // -p (段 2)
            }
            continue;
        }
        if (q->type == ((11 << 8) | 0) && q->len >= 20) { nft_compat_get(i, q); continue; }  // 拡張の版の問い合わせ (上)
        if ((q->type >> 8) != 10 || q->len < 20) { nl_error(i, q, -EOPNOTSUPP); continue; }
        int msg = q->type & 0xff;
        int is_get = msg == 1 || msg == 4 || msg == 7 || msg == 10 || msg == 13 || msg == 16 || msg == 19 || msg == 21 || msg == 23 || msg == 25 || msg == 33;
        if (is_get) {
            if (g_nft_inbatch) { nft_get(i, q, g_nft_cur); continue; }
            ns_lock(&S->lock);
            nft_get(i, q, S);
            ns_unlock(&S->lock);
            continue;
        }
        if (!g_nft_inbatch) { nl_error(i, q, -EOPNOTSUPP); continue; }  // 書き換えは batch の中だけ (本物も)
        g_nft_bad_at = 0;
        int e = nft_op(g_nft_cur, q);
        if (e && g_nft_bad_at > (const unsigned char *)q && g_nft_bad_at < (const unsigned char *)q + q->len) { g_nft_bad = 1; nl_error_ext(i, q, e, (uint32_t)(g_nft_bad_at - (const unsigned char *)q)); }
        else if (e) { g_nft_bad = 1; nl_error(i, q, e); }
        else if (q->flags & 4 /* NLM_F_ACK */) nl_error(i, q, 0);
    }
}
