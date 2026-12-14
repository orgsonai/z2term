// z2ovl.h — 新エンジンの試作: OverlayFS の互換レイヤー (§ovl・段階 4 の小計画・L1)
//
// mount -t overlay -o lowerdir=A:B,upperdir=U,workdir=W overlay M を、z2k のバインドの表で受ける。
//   - 層の説明は mount の置き場 (z2ns.h の mnt_backing) の中のフォルダ "<置き場>/.z2k-ovl" に書き (layers)、
//     M にそのフォルダを差し込む。名前が "/.z2k-ovl" で終わるバインドが overlay の印。表に入るので、
//     mount の名前空間の共有・fork・exec の引き継ぎ・pivot_root はほかのバインドと同じに働く
//   - 名前を引く (z2path.h の z2p_map から ovl_map): 上の層 (upper) → 下の層 (lowerdir の左から) の順に探す。
//     消した印 (whiteout) のある名前は無い。不透明なフォルダ (opaque) の下は、それより下の層を見ない。
//     上の層で途中がファイルなら、その下も下の層を見ない
//   - 印はカーネルの userxattr の形: whiteout = 空のファイル + xattr "user.overlay.whiteout"
//     (本物の形の 0:0 の文字の装置も whiteout と読む)、opaque = xattr "user.overlay.opaque" = "y"。
//     プログラムが付ける trusted.overlay.* は user.overlay.* に読み替える (アプリは trusted.* を書けない)
//   - 書く前の準備 (ovl_prepare。z2k.c の xlat_arg_op から): 下の層のものを書き換えるときは上の層へ写し上げる
//     (copy-up。途中のフォルダも)。作るときは上の層に親フォルダを作り、whiteout があれば外す (フォルダなら opaque に)。
//     消すときは上の層のものを消し、下の層にもあれば whiteout を置く。下の層のフォルダの rename は EXDEV
//     (本物の overlay の redirect_dir なしと同じ。mv は写して消すやり方に切り替える)
//   - 一覧 (getdents64): 層をまたぐフォルダは O_DIRECTORY で開いたときに、合わせた一覧の「見せ用フォルダ」を
//     "<説明>/v/" に作って (空のファイル・フォルダ・リンクで種類をそろえる) それを開かせる。中身が変わらなければ使い回す。
//     見せ用フォルダのパスは z2p_unmap (ovl_unmap) で M の中のゲストのパスに戻す (fd を基準にしたパス・fchdir・getcwd)
//   - upperdir の無い mount は読み専用 (書くと EROFS)
// ⚠ L1。まだ無いもの: fd で書き換える操作の copy-up (O_RDONLY で開いた下の層のファイルへの fchmod・fchown は下の層に効く)・
//   index・metacopy・redirect_dir・下の層のハードリンクの同一性・whiteout の stat を 0:0 の装置に見せること
//   (ゲストのツールが層のフォルダを直に読んで whiteout を探す場合)・/proc/mounts への表示・見せ用フォルダの d_ino

#ifndef Z2OVL_H
#define Z2OVL_H

#define OVL_MAXL 64     // 下の層の数 (コンテナのイメージの層)
#define OVL_PLEN 400    // 層のホストのパスの長さ
struct ovl_desc { char desc[1024]; int nl, has_upper; char upper[OVL_PLEN]; char lower[OVL_MAXL][OVL_PLEN]; };
static struct ovl_desc g_ovl_cache[4];
static int g_ovl_next;
static int g_ovl_lock;
static char g_ovl_buf[65536];  // 写し上げの読み書き (g_ovl_lock の中で使う)

static int ovl_is_host(const char *h) {  // overlay の印のバインドのホスト側か
    size_t l = strlen(h), tl = sizeof(OVL_TAG) - 1;
    return l > tl && !memcmp(h + l - tl, OVL_TAG, tl);
}
static size_t ovl_cat(char *o, const char *a, const char *b) {  // o = a + b。長すぎれば 0
    size_t al = strlen(a), bl = strlen(b);
    if (al + bl + 1 > Z2P_MAX) return 0;
    memcpy(o, a, al); memcpy(o + al, b, bl + 1);
    return al + bl;
}
// 層の説明を読む (覚えておく)。無ければ 0
static const struct ovl_desc *ovl_get(const char *desc) {
    for (int i = 0; i < 4; i++) if (g_ovl_cache[i].desc[0] && streq(g_ovl_cache[i].desc, desc)) return &g_ovl_cache[i];
    char p[Z2P_MAX];
    if (!ovl_cat(p, desc, "/layers")) return 0;
    long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDONLY | O_CLOEXEC, 0, 0, 0);
    if (fd < 0) return 0;
    static char b[OVL_MAXL * OVL_PLEN + 2 * OVL_PLEN];
    while (__atomic_exchange_n(&g_ovl_lock, 1, __ATOMIC_ACQUIRE)) {}
    long n = 0, k;
    while (n < (long)sizeof(b) - 1 && (k = z2_raw_svc(SYS_read, fd, (long)(b + n), (long)(sizeof(b) - 1 - n), 0, 0, 0)) > 0) n += k;
    z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
    b[n > 0 ? n : 0] = 0;
    struct ovl_desc *d = &g_ovl_cache[g_ovl_next];
    g_ovl_next = (g_ovl_next + 1) % 4;
    d->desc[0] = 0;
    d->nl = 0; d->has_upper = 0;
    for (char *s = b; *s;) {
        char *e = s;
        while (*e && *e != '\n') e++;
        size_t l = (size_t)(e - s);
        if (l > 2 && l - 2 < OVL_PLEN) {
            if (s[0] == 'U') { memcpy(d->upper, s + 2, l - 2); d->upper[l - 2] = 0; d->has_upper = 1; }
            else if (s[0] == 'L' && d->nl < OVL_MAXL) { memcpy(d->lower[d->nl], s + 2, l - 2); d->lower[d->nl][l - 2] = 0; d->nl++; }
        }
        s = *e ? e + 1 : e;
    }
    size_t dl = strlen(desc);
    if ((d->nl || d->has_upper) && dl < sizeof(d->desc)) memcpy(d->desc, desc, dl + 1);
    __atomic_store_n(&g_ovl_lock, 0, __ATOMIC_RELEASE);
    return d->desc[0] ? d : 0;
}

static unsigned int ovl_mode(const unsigned long *st) { return z2st_mode(st); }
static int ovl_whiteout_st(const char *p, const unsigned long *st) {  // p (lstat 済み) が whiteout か
    unsigned int m = ovl_mode(st) & 0170000;
    if (m == 0020000 && z2st_rdev(st) == 0) return 1;  // 本物の形: 0:0 の文字の装置 (st_rdev)
    if (m != 0100000 || ((const long *)st)[6] != 0) return 0;  // 空のファイルだけ
    char v[4];
    return z2_raw_svc(SYS_lgetxattr, (long)p, (long)"user.overlay.whiteout", (long)v, sizeof(v), 0, 0) >= 0;
}
static int ovl_opaque(const char *p) {
    char v[4];
    long n = z2_raw_svc(SYS_lgetxattr, (long)p, (long)"user.overlay.opaque", (long)v, sizeof(v), 0, 0);
    return n >= 1 && v[0] == 'y';
}
// 1 つの層で tail ("/a/b"。空なら層の根) をたどる。0 = ある (out にパス)・1 = 無い・2 = whiteout で隠れている。
// *cut: この層の途中にファイルか opaque のフォルダがあり、tail は下の層では探さない
static int ovl_walk(const char *base, const char *tail, char *out, int *cut) {
    size_t bl = strlen(base), tl = strlen(tail);
    if (bl + tl + 1 > Z2P_MAX) return 1;
    memcpy(out, base, bl); memcpy(out + bl, tail, tl + 1);
    if (!tl) return 0;
    unsigned long st[Z2ST_WORDS];
    size_t i = bl + 1;  // tail の 1 つ目の部分の後ろを探す
    for (;;) {
        while (out[i] && out[i] != '/') i++;
        int last = !out[i];
        char save = out[i];
        out[i] = 0;
        long e = z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)out, (long)st, AT_SYMLINK_NOFOLLOW, 0, 0);
        if (e < 0) { out[i] = save; return 1; }
        if (ovl_whiteout_st(out, st)) { out[i] = save; return 2; }
        if (last) return 0;
        out[i] = save;
        if ((ovl_mode(st) & 0170000) != 0040000) { *cut = 1; return 1; }  // 途中がフォルダでない
        out[i] = 0;
        if (ovl_opaque(out)) *cut = 1;
        out[i] = save;
        i++;
    }
}
// 合わせた見え方で tail を探す。0 = ある (out・*layer: -1 = 上の層、0.. = 下の層)。1 = 無い
static int ovl_find(const struct ovl_desc *d, const char *tail, char *out, int *layer) {
    int cut = 0, r;
    if (d->has_upper) {
        r = ovl_walk(d->upper, tail, out, &cut);
        if (r == 0) { *layer = -1; return 0; }
        if (r == 2) return 1;
    }
    for (int i = 0; i < d->nl && !cut; i++) {
        int c2 = 0;
        r = ovl_walk(d->lower[i], tail, out, &c2);
        if (r == 0) { *layer = i; return 0; }
        if (r == 2) return 1;
        cut = c2;
    }
    return 1;
}
// 下の層だけで探す (消すときに whiteout が要るか)。ある = 1
static int ovl_in_lower(const struct ovl_desc *d, const char *tail) {
    char p[Z2P_MAX];
    int cut = 0;
    if (d->has_upper && ovl_walk(d->upper, tail, p, &cut) == 2) return 0;  // 上の層の途中で隠れている
    for (int i = 0; i < d->nl && !cut; i++) {
        int c2 = 0;
        int r = ovl_walk(d->lower[i], tail, p, &c2);
        if (r == 0) return 1;
        if (r == 2) return 0;
        cut = c2;
    }
    return 0;
}

// z2p_map から: overlay の印のバインド b の下の tail ("" か "/…") のホストのパス。無ければ説明の中の空の場所
static long ovl_map(const struct z2p_bind *b, const char *tail, char *host) {
    const struct ovl_desc *d = ovl_get(b->host);
    int layer;
    if (d && ovl_find(d, tail, host, &layer) == 0) return 0;
    char t[Z2P_MAX];
    if (!ovl_cat(t, b->host, "/.none") || !ovl_cat(host, t, tail)) return -ENAMETOOLONG;
    return 0;
}

// ---- 一覧の見せ用フォルダ ----------------------------------------------------------------------
static uint64_t ovl_fnv(uint64_t h, const void *p, size_t n) {
    for (size_t i = 0; i < n; i++) h = (h ^ ((const unsigned char *)p)[i]) * 1099511628211ull;
    return h;
}
static size_t ovl_hex(char *o, uint64_t v) {
    static const char x[] = "0123456789abcdef";
    for (int i = 0; i < 16; i++) o[i] = x[(v >> (60 - 4 * i)) & 15];
    o[16] = 0;
    return 16;
}
struct ovl_lst { char *buf; size_t used, cap; unsigned int *slot; unsigned nslot; unsigned n; };
// 名前を足す (すでにあれば 0)。buf: [種類 1 バイト][名前][0]
static int ovl_lst_add(struct ovl_lst *l, const char *nm, size_t nl, unsigned char ty) {
    uint64_t h = ovl_fnv(1469598103934665603ull, nm, nl);
    unsigned i = (unsigned)h & (l->nslot - 1);
    while (l->slot[i]) {
        const char *e = l->buf + l->slot[i] - 1;
        if (!memcmp(e + 1, nm, nl) && !e[1 + nl]) return 0;
        i = (i + 1) & (l->nslot - 1);
    }
    if (l->used + nl + 2 > l->cap || l->n + 1 >= l->nslot / 2) return -1;
    l->slot[i] = (unsigned)l->used + 1;
    l->buf[l->used] = (char)ty;
    memcpy(l->buf + l->used + 1, nm, nl); l->buf[l->used + 1 + nl] = 0;
    l->used += nl + 2;
    l->n++;
    return 1;
}
// 合わせた一覧を作る。*sig は中身の印 (層のフォルダの inode・変更時刻)。名前の種類 0xff = whiteout (見せない)
static long ovl_list(const struct ovl_desc *d, const char *tail, struct ovl_lst *l, uint64_t *sig) {
    char p[Z2P_MAX];
    *sig = 1469598103934665603ull;
    int any = 0;
    for (int li = d->has_upper ? -1 : 0; li < d->nl; li++) {
        int c2 = 0;
        int r = ovl_walk(li < 0 ? d->upper : d->lower[li], tail, p, &c2);
        if (r == 2) break;                     // 隠れている: 下の層も見ない
        if (r != 0) { if (c2) break; continue; }  // この層には無い (途中がファイルか opaque なら下も見ない)
        unsigned long st[Z2ST_WORDS];
        if (z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)p, (long)st, 0, 0, 0) < 0 || (ovl_mode(st) & 0170000) != 0040000) break;
        *sig = ovl_fnv(*sig, &li, sizeof(li));
        *sig = ovl_fnv(*sig, &st[1], 8);    // st_ino
        *sig = ovl_fnv(*sig, &st[11], 16);  // st_mtime・st_mtime_nsec
        *sig = ovl_fnv(*sig, &st[13], 16);  // st_ctime・st_ctime_nsec
        any = 1;
        long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)p, O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
        if (fd < 0) return fd;
        char db[4096];
        size_t pl = strlen(p);
        long n;
        while ((n = z2_raw_svc(SYS_getdents64, fd, (long)db, sizeof(db), 0, 0, 0)) > 0) {
            for (long o = 0; o < n;) {
                unsigned short rl = *(unsigned short *)(db + o + 16);
                unsigned char ty = (unsigned char)db[o + 18];
                const char *nm = db + o + 19;
                size_t nl = strlen(nm);
                o += rl;
                if ((nl == 1 && nm[0] == '.') || (nl == 2 && nm[0] == '.' && nm[1] == '.')) continue;
                // 種類と whiteout は lstat で見る (d_type が無い・whiteout の形は d_type では分からない)
                unsigned long es[Z2ST_WORDS];
                if (pl + 1 + nl + 1 > sizeof(p)) continue;
                p[pl] = '/'; memcpy(p + pl + 1, nm, nl + 1);
                int wh = 0;
                if ((ty == 8 /* DT_REG */ || ty == 2 /* DT_CHR */ || ty == 0) &&
                    z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)p, (long)es, AT_SYMLINK_NOFOLLOW, 0, 0) == 0) {
                    wh = ovl_whiteout_st(p, es);
                    if (!ty) { unsigned m = ovl_mode(es) & 0170000; ty = m == 0040000 ? 4 : m == 0120000 ? 10 : 8; }
                }
                p[pl] = 0;
                if (ovl_lst_add(l, nm, nl, wh ? 0xff : ty) < 0) { z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0); return -ENOMEM; }
            }
        }
        z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
        if (c2 || ovl_opaque(p)) break;  // 不透明: 下の層は見ない
    }
    return any ? 0 : -ENOENT;
}
static long ovl_lst_alloc(struct ovl_lst *l) {
    const size_t cap = 4u << 20, ns = 1u << 18;  // 名前 4MB・表 256K 個
    long a = z2_raw_svc(SYS_mmap, 0, (long)(cap + ns * 4), PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (a < 0 && a > -4096) return a;
    l->buf = (char *)a; l->cap = cap; l->used = 0; l->slot = (unsigned int *)(a + (long)cap); l->nslot = ns; l->n = 0;
    return 0;
}
static void ovl_lst_free(struct ovl_lst *l) { z2_raw_svc(SYS_munmap, (long)l->buf, (long)(l->cap + l->nslot * 4), 0, 0, 0, 0); }

// tail のフォルダの見せ用フォルダを用意して、そのパスを out に。作れなければ負の errno
static long ovl_view(const struct ovl_desc *d, const char *tail, unsigned int mode, char *out) {
    struct ovl_lst l;
    long e = ovl_lst_alloc(&l);
    if (e < 0) return e;
    uint64_t sig;
    if ((e = ovl_list(d, tail, &l, &sig)) < 0) { ovl_lst_free(&l); return e; }
    char nm[40], vd[Z2P_MAX], side[Z2P_MAX], tmp[Z2P_MAX];
    ovl_hex(nm, ovl_fnv(1469598103934665603ull, tail, strlen(tail)));
    nm[16] = '-';
    ovl_hex(nm + 17, sig);
    size_t dl = strlen(d->desc);
    if (dl + 3 + 34 + 40 > Z2P_MAX) { ovl_lst_free(&l); return -ENAMETOOLONG; }
    memcpy(vd, d->desc, dl); memcpy(vd + dl, "/v", 3);
    z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)vd, 0700, 0, 0, 0);
    vd[dl + 2] = '/'; memcpy(vd + dl + 3, nm, 34);
    unsigned long st[Z2ST_WORDS];
    if (z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)vd, (long)st, 0, 0, 0) == 0) {  // 同じ中身の分がある
        ovl_lst_free(&l);
        memcpy(out, vd, strlen(vd) + 1);
        return 0;
    }
    // 写しを作ってから名前を付ける (ほかのプロセスと同時でも、どちらかの完成品だけが見える)
    size_t vl = strlen(vd);
    memcpy(side, vd, vl); memcpy(side + vl, ".g", 3);
    memcpy(tmp, vd, dl + 3);
    size_t k = dl + 3 + put_str_raw(tmp + dl + 3, "tmp-");
    k += put_dec(tmp + k, (unsigned long)z2_raw_svc(SYS_gettid, 0, 0, 0, 0, 0, 0));
    tmp[k++] = '-';
    ovl_hex(tmp + k, sig);
    long sf = z2_raw_svc(SYS_openat, AT_FDCWD, (long)side, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600, 0, 0);
    if (sf >= 0) { z2_raw_svc(SYS_write, sf, (long)tail, (long)strlen(tail), 0, 0, 0); z2_raw_svc(SYS_close, sf, 0, 0, 0, 0, 0); }
    if ((e = z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)tmp, 0700, 0, 0, 0)) < 0 && e != -EEXIST) { ovl_lst_free(&l); return e; }
    long vfd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)tmp, O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0, 0, 0);
    if (vfd < 0) { ovl_lst_free(&l); return vfd; }
    for (size_t o = 0; o < l.used;) {
        unsigned char ty = (unsigned char)l.buf[o];
        const char *n = l.buf + o + 1;
        o += strlen(n) + 2;
        if (ty == 0xff) continue;
        if (ty == 4) z2_raw_svc(SYS_mkdirat, vfd, (long)n, 0755, 0, 0, 0);
        else if (ty == 10) z2_raw_svc(SYS_symlinkat, (long)".", vfd, (long)n, 0, 0, 0);
        else { long f = z2_raw_svc(SYS_openat, vfd, (long)n, O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, 0644, 0, 0); if (f >= 0) z2_raw_svc(SYS_close, f, 0, 0, 0, 0, 0); }
    }
    z2_raw_svc(SYS_fchmod, vfd, (long)(mode & 07777), 0, 0, 0, 0);
    z2_raw_svc(SYS_close, vfd, 0, 0, 0, 0, 0);
    ovl_lst_free(&l);
    if (z2_raw_svc(SYS_renameat, AT_FDCWD, (long)tmp, AT_FDCWD, (long)vd, 0, 0) < 0) {
        // ほかのプロセスが先に作った: こちらの写しはそのまま捨て置く (umount で置き場ごと消える)
        if (z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)vd, (long)st, 0, 0, 0) < 0) { memcpy(out, tmp, strlen(tmp) + 1); return 0; }
    }
    memcpy(out, vd, strlen(vd) + 1);
    return 0;
}

// z2p_unmap から: host が見せ用フォルダ (layers = 0)・overlay の層 (layers = 1) の中なら、ゲストのパスを g に作って 1
static int ovl_unmap(const char *host, char *g, int layers) {
    size_t hl = strlen(host);
    for (int i = 0; i < g_z2p.nbinds; i++) {
        const struct z2p_bind *b = &g_z2p.binds[i];
        if (!ovl_is_host(b->host)) continue;
        const char *rest = 0;
        char tl[Z2P_MAX];
        tl[0] = 0;
        size_t dl = b->hlen;
        if (!layers && hl >= dl + 3 && !memcmp(host, b->host, dl) && !memcmp(host + dl, "/v/", 3)) {  // 見せ用フォルダ
            const char *nm = host + dl + 3;
            const char *e = nm;
            while (*e && *e != '/') e++;
            char side[Z2P_MAX];
            size_t sl = (size_t)(e - host);
            if (sl + 3 > sizeof(side)) continue;
            memcpy(side, host, sl); memcpy(side + sl, ".g", 3);
            long fd = z2_raw_svc(SYS_openat, AT_FDCWD, (long)side, O_RDONLY | O_CLOEXEC, 0, 0, 0);
            if (fd < 0) continue;
            long n = z2_raw_svc(SYS_read, fd, (long)tl, sizeof(tl) - 1, 0, 0, 0);
            z2_raw_svc(SYS_close, fd, 0, 0, 0, 0, 0);
            if (n < 0) continue;
            tl[n] = 0;
            rest = e;
        } else if (!layers) {
            continue;
        } else {
            const struct ovl_desc *d = ovl_get(b->host);
            if (!d) continue;
            size_t best = 0;
            for (int li = d->has_upper ? -1 : 0; li < d->nl; li++) {
                const char *lp = li < 0 ? d->upper : d->lower[li];
                size_t ll = strlen(lp);
                if (ll > best && hl >= ll && prefix_of(host, lp, ll)) { best = ll; rest = host + ll; }
            }
            if (!rest) continue;
        }
        size_t gl = b->glen == 1 ? 0 : b->glen, tln = strlen(tl), rl = strlen(rest);
        if (gl + tln + rl + 2 > Z2P_MAX) return 0;
        memcpy(g, b->guest, gl); memcpy(g + gl, tl, tln); memcpy(g + gl + tln, rest, rl + 1);
        if (!g[0]) { g[0] = '/'; g[1] = 0; }
        return 1;
    }
    return 0;
}

// ---- 書く前の準備 ----------------------------------------------------------------------------
// 上の層に作る。本物はマウントした root の権限で写し上げる (中のプロセスの uid は関係ない) ので、上の層の親フォルダが
// 書けない権限 (Podman は上の層の / を下の層の / に合わせる。Alpine の層の / は 0555) で EACCES になったら、親にだけ
// 書く権限を足して作り直し、元に戻す。up は作るもののホストのパス
static long ovl_mk(long nr, long a0, long a1, long a2, long a3, const char *up) { return dac_mk(nr, a0, a1, a2, a3, up); }
// whiteout を置く (空のファイル + user.overlay.whiteout)。⚠ 権限は 0600: user.* の xattr は、書くのにも読むのにも
// そのファイルの権限が要る (本物の whiteout は権限 0 の装置だが、それを真似ると印を読めない)
static long ovl_put_whiteout(const char *p) {
    long f = ovl_mk(SYS_openat, AT_FDCWD, (long)p, O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, 0600, p);
    if (f < 0) return f;
    long e = z2_raw_svc(SYS_fsetxattr, f, (long)"user.overlay.whiteout", (long)"y", 1, 0, 0);
    z2_raw_svc(SYS_close, f, 0, 0, 0, 0, 0);
    if (e < 0) z2_raw_svc(SYS_unlinkat, AT_FDCWD, (long)p, 0, 0, 0, 0);
    return e;
}
// 上の層に tail の親フォルダをそろえる (無い段は、見えているフォルダの権限で作る)
static long ovl_parents(const struct ovl_desc *d, const char *tail) {
    char up[Z2P_MAX], t[Z2P_MAX], real[Z2P_MAX];
    size_t tl = strlen(tail);
    if (tl + 1 > sizeof(t)) return -ENAMETOOLONG;
    memcpy(t, tail, tl + 1);
    for (size_t i = 1; i < tl; i++) {
        if (t[i] != '/') continue;
        t[i] = 0;
        if (!ovl_cat(up, d->upper, t)) return -ENAMETOOLONG;
        unsigned long st[Z2ST_WORDS];
        long e = z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)up, (long)st, AT_SYMLINK_NOFOLLOW, 0, 0);
        if (e == -ENOENT) {
            int layer;
            unsigned int mode = 0755;
            if (ovl_find(d, t, real, &layer) == 0 && z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)real, (long)st, 0, 0, 0) == 0) mode = ovl_mode(st) & 07777;
            else { t[i] = '/'; return -ENOENT; }  // 見えていないフォルダの中には作れない
            e = ovl_mk(SYS_mkdirat, AT_FDCWD, (long)up, (long)(mode | 0700), 0, up);
            if (e < 0 && e != -EEXIST) { t[i] = '/'; return e; }
            if ((mode | 0700) != mode) z2_raw_svc(SYS_fchmodat, AT_FDCWD, (long)up, (long)mode, 0, 0, 0);
        } else if (e < 0) { t[i] = '/'; return e; }
        else if (ovl_whiteout_st(up, st)) { t[i] = '/'; return -ENOENT; }
        t[i] = '/';
    }
    return 0;
}
// 下の層の src (tail の見えている実体) を上の層へ写す
static long ovl_copy_up(const struct ovl_desc *d, const char *tail, const char *src) {
    long e = ovl_parents(d, tail);
    if (e < 0) return e;
    char up[Z2P_MAX];
    if (!ovl_cat(up, d->upper, tail)) return -ENAMETOOLONG;
    unsigned long st[Z2ST_WORDS];
    if ((e = z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)src, (long)st, AT_SYMLINK_NOFOLLOW, 0, 0)) < 0) return e;
    unsigned int m = ovl_mode(st), ty = m & 0170000;
    if (ty == 0040000) {
        e = ovl_mk(SYS_mkdirat, AT_FDCWD, (long)up, (long)((m & 07777) | 0700), 0, up);
        if (e == 0 && (m & 0700) != 0700) z2_raw_svc(SYS_fchmodat, AT_FDCWD, (long)up, (long)(m & 07777), 0, 0, 0);
        return e == -EEXIST ? 0 : e;
    }
    if (ty == 0120000) {
        char lk[Z2P_MAX];
        long n = z2_raw_svc(SYS_readlinkat, AT_FDCWD, (long)src, (long)lk, sizeof(lk) - 1, 0, 0);
        if (n < 0) return n;
        lk[n] = 0;
        e = ovl_mk(SYS_symlinkat, (long)lk, AT_FDCWD, (long)up, 0, up);
        return e == -EEXIST ? 0 : e;
    }
    if (ty == 0010000) {  // FIFO
        e = ovl_mk(SYS_mknodat, AT_FDCWD, (long)up, (long)m, 0, up);
        return e == -EEXIST ? 0 : e;
    }
    // 普通のファイル (装置などは空のファイルで)。途中で失敗したら半端なものを残さない
    long in = ty == 0100000 ? z2_raw_svc(SYS_openat, AT_FDCWD, (long)src, O_RDONLY | O_CLOEXEC, 0, 0, 0) : -1;
    if (ty == 0100000 && in < 0) return in;
    long out = ovl_mk(SYS_openat, AT_FDCWD, (long)up, O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, (long)((m & 07777) | 0200), up);
    if (out < 0) { if (in >= 0) z2_raw_svc(SYS_close, in, 0, 0, 0, 0, 0); return out == -EEXIST ? 0 : out; }
    e = 0;
    if (in >= 0) {
        while (__atomic_exchange_n(&g_ovl_lock, 1, __ATOMIC_ACQUIRE)) {}
        long n;
        while ((n = z2_raw_svc(SYS_read, in, (long)g_ovl_buf, sizeof(g_ovl_buf), 0, 0, 0)) > 0) {
            for (long w = 0; w < n;) {
                long k = z2_raw_svc(SYS_write, out, (long)(g_ovl_buf + w), n - w, 0, 0, 0);
                if (k <= 0) { e = k < 0 ? k : -EIO; break; }
                w += k;
            }
            if (e < 0) break;
        }
        if (n < 0) e = n;
        __atomic_store_n(&g_ovl_lock, 0, __ATOMIC_RELEASE);
        z2_raw_svc(SYS_close, in, 0, 0, 0, 0, 0);
    }
    if (e == 0 && (m & 0200) == 0) z2_raw_svc(SYS_fchmod, out, (long)(m & 07777), 0, 0, 0, 0);
    if (e == 0) {  // 時刻も写す (make などが見る)
        struct { long s, ns; } ts[2] = { { (long)st[9], (long)st[10] }, { (long)st[11], (long)st[12] } };
        z2_raw_svc(SYS_utimensat, out, 0, (long)ts, 0, 0, 0);
    }
    z2_raw_svc(SYS_close, out, 0, 0, 0, 0, 0);
    if (e < 0) z2_raw_svc(SYS_unlinkat, AT_FDCWD, (long)up, 0, 0, 0, 0);
    return e;
}

// 書く前の準備。guest は正規化したゲストのパス、host はその読み替え (書き換えることがある)。
// oflags は open の flags (OV_CREATE のとき)。0 か負の errno
static long ovl_prepare(int op, const char *guest, char *host, long oflags, struct ovl_post *post) {
    post->kind = 0;
    if (op == OV_READ) return 0;
    const struct z2p_bind *b = z2p_find_bind(guest);
    if (!b || !ovl_is_host(b->host) || b->raw) return 0;
    const struct ovl_desc *d = ovl_get(b->host);
    if (!d) return 0;
    const char *tail = b->glen == 1 ? guest : guest + b->glen;
    if (tail[0] == '/' && !tail[1]) tail = "";
    char real[Z2P_MAX], up[Z2P_MAX];
    int layer = 0;
    int found = ovl_find(d, tail, real, &layer) == 0;
    if (op == OV_VIEW) {
        unsigned long st[Z2ST_WORDS];
        if (!found || z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)real, (long)st, 0, 0, 0) < 0 || (ovl_mode(st) & 0170000) != 0040000) return 0;
        char v[Z2P_MAX];
        if (ovl_view(d, tail, ovl_mode(st), v) == 0) memcpy(host, v, strlen(v) + 1);
        return 0;
    }
    if (!d->has_upper) return -EROFS;
    if (!tail[0]) {  // 根そのもの (mkdir -p は / から作ろうとする: 本物は EEXIST)
        if (op == OV_WRITE) { memcpy(host, d->upper, strlen(d->upper) + 1); return 0; }
        if (op == OV_MKDIR) return -EEXIST;
        if (op == OV_CREATE) return (oflags & O_EXCL) ? -EEXIST : -EISDIR;
        return -EBUSY;
    }
    if (!ovl_cat(up, d->upper, tail)) return -ENAMETOOLONG;
    long e;
    switch (op) {
    case OV_WRITE: case OV_RENSRC:
        if (!found) return 0;  // 無い: そのまま (ENOENT)
        if (op == OV_RENSRC) {  // 下の層とつながったフォルダは動かせない (上の層だけ・opaque のものは動かせる)
            unsigned long st[Z2ST_WORDS];
            if (z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)real, (long)st, AT_SYMLINK_NOFOLLOW, 0, 0) == 0 &&
                (ovl_mode(st) & 0170000) == 0040000 && (layer >= 0 || (ovl_in_lower(d, tail) && !ovl_opaque(up)))) return -EXDEV;
        }
        if (layer >= 0 && (e = ovl_copy_up(d, tail, real)) < 0) return e;
        memcpy(host, up, strlen(up) + 1);
        if (op == OV_RENSRC && ovl_in_lower(d, tail)) { post->kind = 3; memcpy(post->path, up, strlen(up) + 1); }
        return 0;
    case OV_CREATE: case OV_MKDIR: case OV_RENDST:
        if (found && layer < 0) { memcpy(host, up, strlen(up) + 1); return 0; }
        if (found) {
            if (op == OV_CREATE && ((oflags & O_ACCMODE) != O_RDONLY || (oflags & O_TRUNC)) && !(oflags & O_EXCL)) {
                if ((e = ovl_copy_up(d, tail, real)) < 0) return e;
                memcpy(host, up, strlen(up) + 1);
            } else if (op == OV_RENDST) {
                if ((e = ovl_parents(d, tail)) < 0) return e;
                memcpy(host, up, strlen(up) + 1);  // 上の層に置けば下の層のものは隠れる
            }
            return 0;  // ほか (O_EXCL・mkdir・mknod・symlink) は下の層の場所のまま: 本物と同じく EEXIST
        }
        if ((e = ovl_parents(d, tail)) < 0) return e;
        {
            unsigned long st[Z2ST_WORDS];
            if (z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)up, (long)st, AT_SYMLINK_NOFOLLOW, 0, 0) == 0 && ovl_whiteout_st(up, st)) {
                z2_raw_svc(SYS_unlinkat, AT_FDCWD, (long)up, 0, 0, 0, 0);
                if (op == OV_MKDIR) { post->kind = 2; memcpy(post->path, up, strlen(up) + 1); }  // 消した名前の下は見せない
            }
        }
        memcpy(host, up, strlen(up) + 1);
        return 0;
    case OV_DELETE: case OV_RMDIR: {
        if (!found) return 0;
        if (op == OV_DELETE && layer >= 0) {  // unlink でフォルダは消せない (本物と同じ)
            unsigned long st[Z2ST_WORDS];
            if (z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)real, (long)st, AT_SYMLINK_NOFOLLOW, 0, 0) == 0 &&
                (ovl_mode(st) & 0170000) == 0040000) { post->kind = 1; post->ret = -EISDIR; return 0; }
        }
        int lower = ovl_in_lower(d, tail);
        if (op == OV_RMDIR) {  // 合わせた見え方で空か
            unsigned long rs[Z2ST_WORDS];
            if (z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)real, (long)rs, AT_SYMLINK_NOFOLLOW, 0, 0) == 0 &&
                (ovl_mode(rs) & 0170000) != 0040000) { post->kind = 1; post->ret = -ENOTDIR; return 0; }
            struct ovl_lst l;
            if ((e = ovl_lst_alloc(&l)) < 0) return e;
            uint64_t sig;
            e = ovl_list(d, tail, &l, &sig);
            int nonempty = 0;
            for (size_t o = 0; o < l.used && e == 0;) { if ((unsigned char)l.buf[o] != 0xff) { nonempty = 1; break; } o += strlen(l.buf + o + 1) + 2; }
            if (e == 0 && !nonempty && layer < 0) {  // 上の層のフォルダの中の whiteout を片付けてから消す
                char p[Z2P_MAX];
                size_t ul = strlen(up);
                for (size_t o = 0; o < l.used;) {
                    const char *n = l.buf + o + 1;
                    size_t nl = strlen(n);
                    o += nl + 2;
                    if (ul + 1 + nl + 1 > sizeof(p)) continue;
                    memcpy(p, up, ul); p[ul] = '/'; memcpy(p + ul + 1, n, nl + 1);
                    z2_raw_svc(SYS_unlinkat, AT_FDCWD, (long)p, 0, 0, 0, 0);
                }
            }
            ovl_lst_free(&l);
            if (e < 0 && e != -ENOENT) return e;
            if (nonempty) { post->kind = 1; post->ret = -ENOTEMPTY; return 0; }
        }
        if (layer < 0) {  // 上の層にある: 消して、下の層にもあれば後で whiteout
            memcpy(host, up, strlen(up) + 1);
            if (lower) { post->kind = 3; memcpy(post->path, up, strlen(up) + 1); }
            return 0;
        }
        if ((e = ovl_parents(d, tail)) < 0) return e;  // 下の層だけ: whiteout を置いて、消せたことに
        e = ovl_put_whiteout(up);
        post->kind = 1; post->ret = e;
        return 0;
    }
    }
    return 0;
}
// 本物を呼んだ後の始末 (ret は答え)
static void ovl_post_done(const struct ovl_post *post, long ret) {
    if (ret < 0) return;
    if (post->kind == 2) z2_raw_svc(SYS_lsetxattr, (long)post->path, (long)"user.overlay.opaque", (long)"y", 1, 0, 0);
    if (post->kind == 3) ovl_put_whiteout(post->path);
}

// z2k 自身の記録 (Z2K_TRACE・Z2K_CRASHLOG) の置き場。guest の読み替え host が overlay の中なら、上の層のパスに直す。
// 読み替えただけのパスは、まだ無いファイルでは説明の中の空の場所 ("/.none") で作れず、下の層のファイルではイメージを
// 書き換えてしまう。下の層にあれば写し上げ、無ければ上の層に親フォルダだけそろえる (ファイルは書くときに作る。
// 落ちたときの記録は、落ちるまで何も作らないため)。書けない overlay なら EROFS
static long ovl_log_path(const char *guest, char *host) {
    const struct z2p_bind *b = z2p_find_bind(guest);
    if (!b || !ovl_is_host(b->host) || b->raw) return 0;
    const struct ovl_desc *d = ovl_get(b->host);
    if (!d || !d->has_upper || b->ro) return -EROFS;
    const char *tail = b->glen == 1 ? guest : guest + b->glen;
    if (!tail[0] || !tail[1]) return -EISDIR;
    char real[Z2P_MAX];
    int layer = 0;
    long e = ovl_find(d, tail, real, &layer) == 0 ? (layer >= 0 ? ovl_copy_up(d, tail, real) : 0) : ovl_parents(d, tail);
    if (e < 0 && e != -ENOENT) return e;  // ENOENT: 親フォルダがまだ無い。プログラムが上の層に作れば、その後は書ける
    return ovl_cat(host, d->upper, tail) ? 0 : -ENAMETOOLONG;
}

// ---- mount -t overlay ------------------------------------------------------------------------
// data の "key=" の値を out に (',' まで。"\," は ',' のまま)。無ければ 0
static int ovl_opt(const char *data, const char *key, char *out, size_t cap) {
    size_t kl = strlen(key);
    for (const char *s = data; s && *s;) {
        if (!memcmp(s, key, kl) && s[kl] == '=') {
            s += kl + 1;
            size_t n = 0;
            while (*s && *s != ',' && n + 1 < cap) { if (*s == '\\' && s[1]) s++; out[n++] = *s++; }
            out[n] = 0;
            return 1;
        }
        while (*s && *s != ',') { if (*s == '\\' && s[1]) s++; s++; }
        if (*s == ',') s++;
    }
    return 0;
}
// mount の表のロックの中で呼ぶ (z2ns.h の mnt_mount)。tg はゲストの target (正規化済み)
static long ovl_mount(const char *tg, const char *data) {
    if (!data) return -EINVAL;
    static char lo[OVL_MAXL * 256], uv[Z2P_MAX], wv[Z2P_MAX];
    if (!ovl_opt(data, "lowerdir", lo, sizeof(lo)) || !lo[0]) return -EINVAL;
    int has_up = ovl_opt(data, "upperdir", uv, sizeof(uv)) && uv[0];
    if (has_up && !(ovl_opt(data, "workdir", wv, sizeof(wv)) && wv[0])) return -EINVAL;  // 本物と同じく workdir も要る
    char bk[Z2P_MAX], desc[Z2P_MAX], h[Z2P_MAX], g[Z2P_MAX];
    long e = mnt_backing(bk);
    if (e < 0) return e;
    if (!ovl_cat(desc, bk, OVL_TAG)) return -ENAMETOOLONG;
    if ((e = z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)desc, 0700, 0, 0, 0)) < 0) { mnt_drop_backing(bk); return e; }
    static char out[OVL_MAXL * OVL_PLEN + 2 * OVL_PLEN + 8];
    size_t o = 0;
    unsigned long st[Z2ST_WORDS];
    if (has_up) {
        if ((e = z2p_resolve_at2(AT_FDCWD, uv, 1, h, g)) < 0) goto fail;
        if (z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)h, (long)st, 0, 0, 0) < 0 || (ovl_mode(st) & 0170000) != 0040000) { e = -ENOENT; goto fail; }
        z2p_canon(h, sizeof(h));
        if (strlen(h) >= OVL_PLEN) { e = -ENAMETOOLONG; goto fail; }
        o += put_str_raw(out + o, "U "); o += put_str_raw(out + o, h); out[o++] = '\n';
        // 本物の overlayfs は workdir の下に work を作る (Docker は mount の後にそれを chown する・1.0.314)
        char wh[Z2P_MAX], wg[Z2P_MAX], wk[Z2P_MAX];
        // (本物はモード 0 で作るが root なので中を開ける。z2k は本当は root でないので 0700 で作る: Podman は work/work/incompat を開く)
        if (z2p_resolve_at2(AT_FDCWD, wv, 1, wh, wg) == 0 && ovl_cat(wk, wh, "/work")) z2_raw_svc(SYS_mkdirat, AT_FDCWD, (long)wk, 0700, 0, 0, 0);
    }
    int nl = 0;
    for (char *s = lo; *s;) {  // ':' で区切る ("\:" は ':' のまま)
        char one[Z2P_MAX];
        size_t n = 0;
        while (*s && *s != ':' && n + 1 < sizeof(one)) { if (*s == '\\' && s[1]) s++; one[n++] = *s++; }
        one[n] = 0;
        if (*s == ':') s++;
        if (!n) continue;
        if (nl >= OVL_MAXL) { e = -EINVAL; goto fail; }
        if ((e = z2p_resolve_at2(AT_FDCWD, one, 1, h, g)) < 0) goto fail;
        if (z2_raw_svc(SYS_newfstatat, AT_FDCWD, (long)h, (long)st, 0, 0, 0) < 0 || (ovl_mode(st) & 0170000) != 0040000) { e = -ENOENT; goto fail; }
        z2p_canon(h, sizeof(h));
        if (strlen(h) >= OVL_PLEN || o + strlen(h) + 4 > sizeof(out)) { e = -ENAMETOOLONG; goto fail; }
        o += put_str_raw(out + o, "L "); o += put_str_raw(out + o, h); out[o++] = '\n';
        nl++;
    }
    if (!nl) { e = -EINVAL; goto fail; }
    {
        char lf[Z2P_MAX];
        ovl_cat(lf, desc, "/layers");
        long f = z2_raw_svc(SYS_openat, AT_FDCWD, (long)lf, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600, 0, 0);
        if (f < 0) { e = f; goto fail; }
        long w = z2_raw_svc(SYS_write, f, (long)out, (long)o, 0, 0, 0);
        z2_raw_svc(SYS_close, f, 0, 0, 0, 0, 0);
        if (w != (long)o) { e = -EIO; goto fail; }
    }
    mnt_remove_under(tg, 0, -1);  // 下にあったものは隠れる (tmpfs と同じ)
    if ((e = mnt_add(desc, tg, 0)) < 0) goto fail;
    return 0;
fail:
    z2_raw_svc(SYS_unlinkat, AT_FDCWD, (long)desc, 0x200, 0, 0, 0);
    mnt_drop_backing(bk);
    return e;
}

#endif
