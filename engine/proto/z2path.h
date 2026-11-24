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

struct z2p_ctx {
    char root[Z2P_MAX];   // rootfs のホストのパス (末尾の / なし)。空なら読み替えない
    size_t root_len;
};
static struct z2p_ctx g_z2p;

static const char *const kBinds[] = { "/proc", "/dev", "/sys" };

// ゲストの絶対パス g (正規化済み) が素通しの場所の中なら 1
static int z2p_in_bind(const char *g) {
    for (size_t i = 0; i < sizeof(kBinds) / sizeof(kBinds[0]); i++) {
        size_t n = strlen(kBinds[i]);
        if (!memcmp(g, kBinds[i], n) && (g[n] == 0 || g[n] == '/')) return 1;
    }
    return 0;
}

// ゲストの絶対パス (正規化済み) → ホストのパス。成功 0 / 長すぎる -ENAMETOOLONG
static long z2p_map(const char *g, char *host) {
    size_t gl = strlen(g);
    if (z2p_in_bind(g)) {
        if (gl + 1 > Z2P_MAX) return -ENAMETOOLONG;
        memcpy(host, g, gl + 1);
        return 0;
    }
    if (g_z2p.root_len + gl + 1 > Z2P_MAX) return -ENAMETOOLONG;
    memcpy(host, g_z2p.root, g_z2p.root_len);
    if (gl == 1) { host[g_z2p.root_len] = 0; return 0; }  // "/" は rootfs そのもの
    memcpy(host + g_z2p.root_len, g, gl + 1);
    return 0;
}

// ホストのパス → ゲストのパス (rootfs の中なら先頭を外す。素通しの場所ならそのまま)。
// rootfs の外で素通しでもない場所は "/" とみなす。
static void z2p_unmap(const char *host, char *g) {
    size_t hl = strlen(host), rl = g_z2p.root_len;
    if (rl && hl >= rl && !memcmp(host, g_z2p.root, rl) && (host[rl] == 0 || host[rl] == '/')) {
        if (host[rl] == 0) { g[0] = '/'; g[1] = 0; return; }
        memcpy(g, host + rl, hl - rl + 1);
        return;
    }
    if (z2p_in_bind(host)) { memcpy(g, host, hl + 1); return; }
    g[0] = '/'; g[1] = 0;
}

// いまのゲストの作業フォルダ
static long z2p_guest_cwd(char *g) {
    char host[Z2P_MAX];
    long r = sc(SYS_getcwd, (long)host, sizeof(host), 0, 0, 0, 0);
    if (r < 0) return r;
    z2p_unmap(host, g);
    return 0;
}

// fd が指すもののゲストのパス (/proc/self/fd/N を読んで逆向きに読み替える)
static long z2p_guest_fd_path(long fd, char *g) {
    char lnk[32], host[Z2P_MAX];
    memcpy(lnk, "/proc/self/fd/", 14);
    int i = 14; char d[20]; int k = 0; unsigned long v = (unsigned long)fd;
    do { d[k++] = (char)('0' + v % 10); v /= 10; } while (v);
    while (k) lnk[i++] = d[--k];
    lnk[i] = 0;
    long n = sc(SYS_readlinkat, AT_FDCWD, (long)lnk, (long)host, sizeof(host) - 1, 0, 0);
    if (n < 0) return n;
    host[n] = 0;
    if (host[0] != '/') return -ENOTDIR;  // パイプ・ソケットなど
    z2p_unmap(host, g);
    return 0;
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
        if (z2p_in_bind(g)) {
            // 素通しの場所に入った: 残りはそのまま付けてカーネルに任せる
            size_t rl = strlen(rest);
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
    if (trailing_slash) { size_t hl = strlen(host); if (hl + 2 <= Z2P_MAX && host[hl - 1] != '/') { host[hl] = '/'; host[hl + 1] = 0; } }
    return 0;
}

// dirfd とパスからホストのパスを作る (相対パスは dirfd か作業フォルダを基準に)。
// path が空で AT_EMPTY_PATH のときなど、読み替えない場合は呼ばない。
static long z2p_resolve_at(long dirfd, const char *path, int follow_last, char *host) {
    char base[Z2P_MAX];
    if (path[0] == '/') { base[0] = '/'; base[1] = 0; }
    else if ((int)dirfd == AT_FDCWD) { long e = z2p_guest_cwd(base); if (e < 0) return e; }
    else { long e = z2p_guest_fd_path(dirfd, base); if (e < 0) return e; }
    return z2p_resolve(base, path, follow_last, host, 0);
}

#endif
