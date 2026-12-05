// z2disk — USB メモリ (またはディスクの形のファイル) を FUSE でファイルとして見せる。`z2-disk` (Z2DiskScript.kt) の中身 (1.1.38)
//
//   z2disk serve <元> <マウント先>      元: usb:/dev/bus/usb/BBB/DDD か file:<ディスクの形のファイル>
//     マウント先に  disk (全体) / p1 p2 … (パーティションごと) / info (名前・大きさ。読むだけ)  を見せる。
//     マウントできたら標準出力に "ready" と出して裏へ回る。umount で終わり、USB メモリは Android へ返す。
//   z2disk probe <元>                   名前・大きさ・パーティションを出すだけ (マウントしない)
//   z2disk allowed <usbfs のパス>        アプリが USB の許可を持っているか (0 = ある・13 = 無い・ほか = 開けない)
//
// ⚠ 失敗は標準エラーに「z2disk: <印>[: <strerror>]」で出す。印は言語に依らない短い英語で、`z2-disk` が
//   利用者の言語の文に置き換える (印を変えたら Z2DiskScript.kt の fail_msg も直す)。
//   FUSE を開けない (z2root では Android が /dev/fuse を開かせない) ときの印は nofuse。
// ⚠ USB メモリとのやり取り (Bulk-Only Transport + SCSI) は自前。usbfs の ioctl (USBDEVFS_BULK) を直接使い、
//   libusb も libfuse も使わない (ライセンスの追加なし)。usbfs の fd は z2term のアプリが Android の UsbManager から
//   開いたものを、抽象名前空間の UNIX ソケット (環境変数 Z2USB_SOCKET) の SCM_RIGHTS で受け取る
//   (静的リンクだと LD_PRELOAD の libz2usb.so が効かないので、同じ手順をここで踏む)。
// ⚠ CLAIMINTERFACE で使用中なら、USBDEVFS_DISCONNECT_CLAIM (IF_DRIVER) で usb-storage か uas から取得する。
//   uas からは、同じインターフェースに Bulk-Only の代替設定がある機器だけ取得し、その設定に切り替える。
//   Android がマウント中かの確認は z2-disk 側。終わったら USBDEVFS_CONNECT でカーネルへ返す。
// ⚠ Android が開いた usbfs の fd は読み位置が記述子の末尾にある (開くときに読んでいる)。記述子は pread で先頭から読む。
//
// 作り方: scripts/build-z2root.sh が NDK で静的に作り、jniLibs/arm64-v8a/libz2disk.so として同梱する
//   (rootfs へは /usr/local/bin/z2disk として配る)。試しなら gcc -O2 -Wall -o /tmp/z2disk z2disk.c
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <linux/fuse.h>
#include <linux/usb/ch9.h>
#include <linux/usbdevice_fs.h>
#include <signal.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mount.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/uio.h>
#include <sys/un.h>
#include <dirent.h>
#include <time.h>
#include <unistd.h>

// ---------------------------------------------------------------- 元 (USB かファイル)
static int g_kind;              // 1 = usb / 2 = file
static int g_fd = -1;
static uint64_t g_size;         // バイト
static uint32_t g_bs = 512;     // ブロックの大きさ
static char g_vendor[9], g_product[17], g_rev[5];
static char g_src[256];

static _Noreturn void die(const char *m) { fprintf(stderr, "z2disk: %s\n", m); exit(1); }
static _Noreturn void dief(const char *m, int e) { fprintf(stderr, "z2disk: %s: %s\n", m, strerror(e)); exit(1); }

// ---- USB (Bulk-Only Transport + SCSI) ----
static int g_if = -1, g_in = -1, g_out = -1, g_claimed, g_disc, g_bot_ready;
static uint32_t g_tag = 1;

static int bulk(int ep, void *buf, unsigned len, unsigned ms) {
    struct usbdevfs_bulktransfer b = { .ep = (unsigned)ep, .len = len, .timeout = ms, .data = buf };
    return ioctl(g_fd, USBDEVFS_BULK, &b);
}
static void clear_halt(int ep) { unsigned e = (unsigned)ep; ioctl(g_fd, USBDEVFS_CLEAR_HALT, &e); }

// Bulk-Only Mass Storage Reset と両方の向きの止まりの解除 (やり取りが崩れたとき)
static void bot_reset(void) {
    struct usbdevfs_ctrltransfer c = { .bRequestType = 0x21, .bRequest = 0xff, .wValue = 0, .wIndex = (uint16_t)g_if, .wLength = 0, .timeout = 2000, .data = 0 };
    ioctl(g_fd, USBDEVFS_CONTROL, &c);
    clear_halt(g_in); clear_halt(g_out);
}

// usbfs の 1 回の転送 (USBDEVFS_BULK) の上限 (1.1.91)。カーネルの proc_bulk は len 全体を kmalloc で一続きに確保するので、
// 128KB (order 5) はメモリが細切れのとき (コンテナを動かしている間など) ENOMEM になり、EIO で書けなかった。
// 32KB (order 3 = PAGE_ALLOC_COSTLY_ORDER) まではカーネルが回収・詰め直しをして確保する
#define BULK_MAX (32u << 10)

// 1 つの SCSI コマンド。0 = 成功 / 1 = 機器が失敗と答えた / -1 = 転送の失敗。データは BULK_MAX ずつ運ぶ
static int scsi(const uint8_t *cb, int cblen, void *data, uint32_t len, int in, uint32_t *got) {
    uint8_t cbw[31] = {0};
    uint32_t tag = g_tag++;
    memcpy(cbw, "USBC", 4);
    memcpy(cbw + 4, &tag, 4);
    memcpy(cbw + 8, &len, 4);
    cbw[12] = in ? 0x80 : 0;
    cbw[14] = (uint8_t)cblen;
    memcpy(cbw + 15, cb, (size_t)cblen);
    if (bulk(g_out, cbw, 31, 5000) != 31) { bot_reset(); return -1; }
    int n = 0;
    if (len) {
        uint32_t done = 0;
        while (done < len) {  // 足りない分は続けて (機器によっては短く切って返す)
            uint32_t want = len - done > BULK_MAX ? BULK_MAX : len - done;
            int r = bulk(in ? g_in : g_out, (uint8_t *)data + done, want, 30000);
            if (r < 0) { if (errno == EPIPE) { clear_halt(in ? g_in : g_out); break; } bot_reset(); return -1; }
            if (r == 0) break;
            done += (uint32_t)r;
            if (in && (uint32_t)r < want) break;  // 頼んだより短い = 機器がデータを終えた
            if (in && (uint32_t)r % 512) break;  // 短い包み = 終わり
        }
        n = (int)done;
    }
    if (got) *got = (uint32_t)n;
    uint8_t csw[13];
    int r = bulk(g_in, csw, 13, 10000);
    if (r < 0 && errno == EPIPE) { clear_halt(g_in); r = bulk(g_in, csw, 13, 10000); }
    if (r != 13 || memcmp(csw, "USBS", 4) != 0) { bot_reset(); return -1; }
    return csw[12] ? 1 : 0;
}

// Z2USB_SOCKET のアプリ内の受付に "OPEN <path>\n" を送り、SCM_RIGHTS で usbfs の fd を受け取る (libz2usb.so と同じ手順)
static int usb_open_broker(const char *path) {
    const char *name = getenv("Z2USB_SOCKET");
    // SSH のログインシェルには環境変数が届かないので、アプリが書いておいた名前を読む (1.1.74)。
    // 1.1.73 までは ssh から使うと USB を開けず、許可済みなのに「許可されませんでした」で終わった。
    static char from_file[128];
    if (!name || !*name) {
        FILE *f = fopen("/root/.z2term/usb-socket", "re");
        if (f) {
            if (fgets(from_file, sizeof from_file, f)) {
                from_file[strcspn(from_file, "\r\n")] = 0;
                if (*from_file) name = from_file;
            }
            fclose(f);
        }
    }
    if (!name || !*name) return open(path, O_RDWR | O_CLOEXEC);  // アプリの外 (普通の Linux) ではそのまま開く
    int s = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (s < 0) return -1;
    struct sockaddr_un a = { .sun_family = AF_UNIX };
    size_t nl = strlen(name);
    if (nl + 1 >= sizeof(a.sun_path)) { close(s); errno = ENAMETOOLONG; return -1; }
    memcpy(a.sun_path + 1, name, nl);
    if (connect(s, (struct sockaddr *)&a, (socklen_t)(offsetof(struct sockaddr_un, sun_path) + 1 + nl)) < 0) { int e = errno; close(s); errno = e; return -1; }
    char req[300];
    int rl = snprintf(req, sizeof req, "OPEN %s\n", path);
    if (write(s, req, (size_t)rl) != rl) { int e = errno; close(s); errno = e; return -1; }
    unsigned char st = 5;
    struct iovec iov = { &st, 1 };
    union { struct cmsghdr al; unsigned char b[CMSG_SPACE(sizeof(int))]; } ctl;
    memset(&ctl, 0, sizeof ctl);
    struct msghdr msg = { .msg_iov = &iov, .msg_iovlen = 1, .msg_control = ctl.b, .msg_controllen = sizeof ctl.b };
    ssize_t n = recvmsg(s, &msg, 0);
    close(s);
    if (n == 1 && st == EACCES) {
        // 受付は z2term 自身の uid だけに答える。root の端末の chroot エンジンのシェルは本物の root なので断られるが、
        // usbfs を自分で開ける。1.1.87 までは許可済みでも許可の画面を待ち、「許可されませんでした」で終わった (1.1.88)。
        // z2k・z2root ではアプリの uid なので、ここで開けずに今までどおり EACCES を返す
        int fd = open(path, O_RDWR | O_CLOEXEC);
        if (fd >= 0) return fd;
        errno = EACCES;
        return -1;
    }
    if (n != 1 || st) { errno = st ? st : EIO; return -1; }
    struct cmsghdr *c = CMSG_FIRSTHDR(&msg);
    if (!c || c->cmsg_level != SOL_SOCKET || c->cmsg_type != SCM_RIGHTS) { errno = EIO; return -1; }
    int fd;
    memcpy(&fd, CMSG_DATA(c), sizeof fd);
    return fd;
}

static void usb_give_back(void) {
    if (g_kind != 1 || g_fd < 0) return;
    if (g_bot_ready) {
        g_bot_ready = 0;
        uint8_t sc[10] = { 0x35 };  // SYNCHRONIZE CACHE
        scsi(sc, 10, 0, 0, 0, 0);
    }
    if (g_claimed) { unsigned i = (unsigned)g_if; ioctl(g_fd, USBDEVFS_RELEASEINTERFACE, &i); g_claimed = 0; }
    if (g_disc) {
        struct usbdevfs_ioctl c = { .ifno = g_if, .ioctl_code = USBDEVFS_CONNECT, .data = 0 };
        ioctl(g_fd, USBDEVFS_IOCTL, &c);
        g_disc = 0;
    }
}

struct bot_interface { int number, alt, in, out, has_uas, set_alt; };

static struct bot_interface bot_find(const uint8_t *d, size_t len) {
    struct bot_interface selected = { .number = -1 }, current = { .number = -1 };
    uint8_t alternatives[256] = {0}, has_uas[256] = {0};
    for (size_t i = 0; i < len; i += d[i]) {
        if (d[i] < 2 || d[i] > len - i) break;
        if (d[i + 1] == USB_DT_INTERFACE) {
            current.number = -1;
            if (d[i] < USB_DT_INTERFACE_SIZE) continue;
            int number = d[i + 2], alt = d[i + 3];
            if (alt != 0) alternatives[number] = 1;
            if (d[i + 5] != USB_CLASS_MASS_STORAGE) continue;
            if (d[i + 7] == 0x62) has_uas[number] = 1;  // USB Attached SCSI
            if (d[i + 7] == 0x50)
                current = (struct bot_interface){ .number = number, .alt = alt };
        } else if (current.number >= 0 && d[i + 1] == USB_DT_ENDPOINT && d[i] >= USB_DT_ENDPOINT_SIZE &&
                   (d[i + 3] & USB_ENDPOINT_XFERTYPE_MASK) == USB_ENDPOINT_XFER_BULK &&
                   (d[i + 2] & USB_ENDPOINT_NUMBER_MASK)) {
            if (d[i + 2] & USB_DIR_IN) current.in = d[i + 2]; else current.out = d[i + 2];
            if (selected.number < 0 && current.in && current.out) selected = current;
        }
    }
    if (selected.number >= 0) {
        selected.has_uas = has_uas[selected.number];
        selected.set_alt = alternatives[selected.number];
    }
    return selected;
}

static struct bot_interface usb_read_bot(void) {
    // Android が開いた fd は読み位置が記述子の末尾にあるので pread で先頭から読む。
    uint8_t device[USB_DT_DEVICE_SIZE];
    if (pread(g_fd, device, sizeof device, 0) != sizeof device || device[1] != USB_DT_DEVICE)
        die("notstorage");
    unsigned configs = device[17];
    uint8_t active = 0;
    if (configs > 1) {
        struct usbdevfs_ctrltransfer c = {
            .bRequestType = USB_DIR_IN, .bRequest = USB_REQ_GET_CONFIGURATION,
            .wLength = 1, .timeout = 2000, .data = &active
        };
        int n = ioctl(g_fd, USBDEVFS_CONTROL, &c);
        if (n != 1) dief("open", n < 0 ? errno : EIO);
    }
    off_t offset = USB_DT_DEVICE_SIZE;
    for (unsigned i = 0; i < configs; i++) {
        uint8_t header[USB_DT_CONFIG_SIZE];
        if (pread(g_fd, header, sizeof header, offset) != sizeof header || header[1] != USB_DT_CONFIG)
            break;
        size_t len = (size_t)header[2] | (size_t)header[3] << 8;
        if (header[0] < sizeof header || len < header[0]) break;
        if (configs == 1 || active == header[5]) {
            uint8_t *desc = calloc(1, len);
            if (!desc) die("nomem");
            struct bot_interface bot = { .number = -1 };
            if (pread(g_fd, desc, len, offset) == (ssize_t)len)
                bot = bot_find(desc + header[0], len - header[0]);
            free(desc);
            if (bot.number >= 0) return bot;
            break;
        }
        offset += (off_t)len;
    }
    die("notstorage");
}

static void usb_claim_bot(struct bot_interface bot) {
    g_if = bot.number; g_in = bot.in; g_out = bot.out;
    unsigned ifn = (unsigned)g_if;
    if (ioctl(g_fd, USBDEVFS_CLAIMINTERFACE, &ifn) != 0) {
        if (errno != EBUSY) dief("claim", errno);
        // ドライバーの確認と取得を 1 回の ioctl にする。他プロセスの usbfs を外さない。
        struct usbdevfs_disconnect_claim dc = {
            .interface = ifn, .flags = USBDEVFS_DISCONNECT_CLAIM_IF_DRIVER, .driver = "usb-storage"
        };
        int r = ioctl(g_fd, USBDEVFS_DISCONNECT_CLAIM, &dc);
        if (r != 0 && errno == EBUSY && bot.has_uas) {
            strcpy(dc.driver, "uas");
            r = ioctl(g_fd, USBDEVFS_DISCONNECT_CLAIM, &dc);
        }
        if (r != 0) {
            int e = errno;
            dief(e == EBUSY ? "busy" : "claim", e);
        }
        g_disc = 1;
    }
    g_claimed = 1;
    if (bot.set_alt) {
        struct usbdevfs_setinterface s = { .interface = ifn, .altsetting = (unsigned)bot.alt };
        if (ioctl(g_fd, USBDEVFS_SETINTERFACE, &s) != 0) {
            int e = errno;
            usb_give_back();
            dief("claim", e);
        }
    }
    g_bot_ready = 1;
}

static void usb_attach(const char *path) {
    g_fd = usb_open_broker(path);
    if (g_fd < 0) dief("open", errno);
    usb_claim_bot(usb_read_bot());
    uint8_t buf[64];
    uint32_t got = 0;
    uint8_t inq[6] = { 0x12, 0, 0, 0, 36, 0 };
    if (scsi(inq, 6, buf, 36, 1, &got) != 0 || got < 36) { usb_give_back(); die("inquiry"); }
    memcpy(g_vendor, buf + 8, 8); memcpy(g_product, buf + 16, 16); memcpy(g_rev, buf + 32, 4);
    for (int t = 0; t < 20; t++) {  // 挿した直後・外した直後は「準備中」が返る
        uint8_t tur[6] = {0};
        if (scsi(tur, 6, 0, 0, 0, 0) == 0) break;
        uint8_t rs[6] = { 0x03, 0, 0, 0, 18, 0 };
        scsi(rs, 6, buf, 18, 1, 0);
        usleep(250000);
    }
    uint8_t rc[10] = { 0x25 };
    if (scsi(rc, 10, buf, 8, 1, &got) != 0 || got != 8) { usb_give_back(); die("capacity"); }
    uint32_t last = (uint32_t)buf[0] << 24 | buf[1] << 16 | buf[2] << 8 | buf[3];
    g_bs = (uint32_t)buf[4] << 24 | buf[5] << 16 | buf[6] << 8 | buf[7];
    uint64_t blocks = (uint64_t)last + 1;
    if (last == 0xffffffffu) {  // 2TB を超える: READ CAPACITY(16)
        uint8_t r16[16] = { 0x9e, 0x10 };
        r16[13] = 32;
        if (scsi(r16, 16, buf, 32, 1, &got) != 0 || got < 12) { usb_give_back(); die("capacity"); }
        uint64_t l = 0;
        for (int k = 0; k < 8; k++) l = l << 8 | buf[k];
        blocks = l + 1;
        g_bs = (uint32_t)buf[8] << 24 | buf[9] << 16 | buf[10] << 8 | buf[11];
    }
    if (g_bs < 512 || g_bs > 4096 || (g_bs & (g_bs - 1))) { usb_give_back(); die("blocksize"); }
    g_size = blocks * g_bs;
}

// lba から cnt ブロック。1 回の SCSI は 1MB まで
static int usb_rw(uint64_t lba, uint32_t cnt, void *buf, int wr) {
    uint8_t *p = buf;
    while (cnt) {
        uint32_t n = cnt;
        if ((uint64_t)n * g_bs > (1u << 20)) n = (1u << 20) / g_bs;
        uint8_t cb[16] = {0};
        int cl;
        if (lba + n > 0xffffffffull) {  // READ(16) / WRITE(16)
            cb[0] = wr ? 0x8a : 0x88;
            for (int k = 0; k < 8; k++) cb[2 + k] = (uint8_t)(lba >> (56 - 8 * k));
            cb[10] = (uint8_t)(n >> 24); cb[11] = (uint8_t)(n >> 16); cb[12] = (uint8_t)(n >> 8); cb[13] = (uint8_t)n;
            cl = 16;
        } else {
            cb[0] = wr ? 0x2a : 0x28;
            cb[2] = (uint8_t)(lba >> 24); cb[3] = (uint8_t)(lba >> 16); cb[4] = (uint8_t)(lba >> 8); cb[5] = (uint8_t)lba;
            cb[7] = (uint8_t)(n >> 8); cb[8] = (uint8_t)n;
            cl = 10;
        }
        uint32_t got = 0;
        int r = -1;
        for (int t = 0; t < 3 && r != 0; t++) {
            r = scsi(cb, cl, p, n * g_bs, !wr, &got);
            if (r == 0 && got != n * g_bs) r = -1;
        }
        if (r != 0) return -EIO;
        p += (size_t)n * g_bs; lba += n; cnt -= n;
    }
    return 0;
}

// ---- ファイル (試し・ディスクのイメージ) ----
static void file_attach(const char *path) {
    g_fd = open(path, O_RDWR | O_CLOEXEC);
    if (g_fd < 0) dief("file", errno);
    struct stat st;
    if (fstat(g_fd, &st) < 0) dief("file", errno);
    g_size = (uint64_t)st.st_size;
    g_bs = 512;
    if (g_size % g_bs) die("filesize");
    memcpy(g_vendor, "file    ", 8);
    const char *b = strrchr(path, '/'); b = b ? b + 1 : path;
    snprintf(g_product, sizeof g_product, "%-16.16s", b);
    memcpy(g_rev, "0   ", 4);
}

static int blk_rw(uint64_t lba, uint32_t cnt, void *buf, int wr) {
    if (g_kind == 1) return usb_rw(lba, cnt, buf, wr);
    size_t len = (size_t)cnt * g_bs;
    off_t off = (off_t)(lba * g_bs);
    size_t done = 0;
    while (done < len) {
        ssize_t r = wr ? pwrite(g_fd, (char *)buf + done, len - done, off + (off_t)done) : pread(g_fd, (char *)buf + done, len - done, off + (off_t)done);
        if (r < 0) { if (errno == EINTR) continue; return -errno; }
        if (r == 0) return -EIO;
        done += (size_t)r;
    }
    return 0;
}
static int blk_sync(void) {
    if (g_kind == 1) { uint8_t sc[10] = { 0x35 }; return scsi(sc, 10, 0, 0, 0, 0) < 0 ? -EIO : 0; }
    return fsync(g_fd) < 0 ? -errno : 0;
}

// バイトの位置で読み書き (ブロックの途中は読んでから書く)
static uint8_t g_edge[4096];
static int byte_rw(uint64_t off, uint32_t len, uint8_t *buf, int wr) {
    while (len) {
        uint64_t lba = off / g_bs;
        uint32_t in = (uint32_t)(off % g_bs);
        if (in || len < g_bs) {  // 端
            uint32_t n = g_bs - in; if (n > len) n = len;
            int e = blk_rw(lba, 1, g_edge, 0);
            if (e) return e;
            if (wr) { memcpy(g_edge + in, buf, n); if ((e = blk_rw(lba, 1, g_edge, 1))) return e; }
            else memcpy(buf, g_edge + in, n);
            off += n; buf += n; len -= n;
            continue;
        }
        uint32_t cnt = len / g_bs;
        int e = blk_rw(lba, cnt, buf, wr);
        if (e) return e;
        off += (uint64_t)cnt * g_bs; buf += (size_t)cnt * g_bs; len -= cnt * g_bs;
    }
    return 0;
}

// ---------------------------------------------------------------- パーティション (MBR・GPT)
#define MAXPART 16
static struct part { uint64_t off, len; } g_part[MAXPART];
static int g_npart, g_ptdirty = 1;
static char g_pttype[8] = "none";

static uint32_t le32(const uint8_t *p) { return (uint32_t)p[0] | (uint32_t)p[1] << 8 | (uint32_t)p[2] << 16 | (uint32_t)p[3] << 24; }
static uint64_t le64(const uint8_t *p) { return le32(p) | (uint64_t)le32(p + 4) << 32; }

static void parts_scan(void) {
    if (!g_ptdirty) return;
    g_ptdirty = 0; g_npart = 0; strcpy(g_pttype, "none");
    uint8_t s[4096];
    if (blk_rw(0, 1, s, 0)) return;
    if (s[510] != 0x55 || s[511] != 0xaa) return;
    int gpt = 0;
    for (int i = 0; i < 4; i++) if (s[446 + i * 16 + 4] == 0xee) gpt = 1;
    if (gpt) {
        uint8_t h[4096];
        if (blk_rw(1, 1, h, 0) || memcmp(h, "EFI PART", 8)) return;
        uint64_t elba = le64(h + 72);
        uint32_t ne = le32(h + 80), es = le32(h + 84);
        if (es < 128 || es > 1024 || ne > 1024) return;
        strcpy(g_pttype, "gpt");
        uint8_t *tab = malloc((size_t)ne * es + g_bs);
        if (!tab) return;
        uint32_t nb = (uint32_t)(((uint64_t)ne * es + g_bs - 1) / g_bs);
        if (blk_rw(elba, nb, tab, 0) == 0)
            for (uint32_t i = 0; i < ne && g_npart < MAXPART; i++) {
                uint8_t *e = tab + (size_t)i * es;
                int empty = 1;
                for (int k = 0; k < 16; k++) if (e[k]) empty = 0;
                if (empty) continue;
                uint64_t a = le64(e + 32), z = le64(e + 40);
                if (z < a || (z + 1) * g_bs > g_size) continue;
                g_part[g_npart].off = a * g_bs; g_part[g_npart].len = (z - a + 1) * g_bs; g_npart++;
            }
        free(tab);
        return;
    }
    strcpy(g_pttype, "mbr");
    for (int i = 0; i < 4; i++) {
        uint8_t *e = s + 446 + i * 16;
        uint32_t st = le32(e + 8), n = le32(e + 12);
        if (!e[4] || !n || e[4] == 0x05 || e[4] == 0x0f || e[4] == 0x85) { g_part[g_npart].off = 0; g_part[g_npart].len = 0; g_npart++; continue; }  // 空き・拡張は番号だけ取る
        if ((uint64_t)(st + (uint64_t)n) * g_bs > g_size) { g_part[g_npart].off = 0; g_part[g_npart].len = 0; g_npart++; continue; }
        g_part[g_npart].off = (uint64_t)st * g_bs; g_part[g_npart].len = (uint64_t)n * g_bs; g_npart++;
    }
    while (g_npart && !g_part[g_npart - 1].len) g_npart--;
}

static int g_info_len;
static char g_info[1024];
static void info_make(void) {
    parts_scan();
    int o = snprintf(g_info, sizeof g_info, "source=%s\nvendor=%.8s\nproduct=%.16s\nrevision=%.4s\nsize=%llu\nblock=%u\ntable=%s\n",
                     g_src, g_vendor, g_product, g_rev, (unsigned long long)g_size, g_bs, g_pttype);
    for (int i = 0; i < g_npart && o < (int)sizeof g_info - 64; i++)
        if (g_part[i].len) o += snprintf(g_info + o, sizeof g_info - (size_t)o, "p%d=%llu+%llu\n", i + 1, (unsigned long long)g_part[i].off, (unsigned long long)g_part[i].len);
    g_info_len = o;
}

// ---------------------------------------------------------------- FUSE (z2k がカーネルの役をする。libfuse は使わない)
// ノード: 1 = 根 / 2 = info / 3 = disk / 4 + i = p(i+1)
#define NODE_INFO 2
#define NODE_DISK 3
#define NODE_PART 4

static int g_fuse = -1;
static uint64_t g_reads, g_writes;

static int node_attr(uint64_t node, struct fuse_attr *a) {
    memset(a, 0, sizeof *a);
    time_t now = time(0);
    a->ino = node; a->nlink = 1; a->uid = getuid(); a->gid = getgid();
    a->atime = a->mtime = a->ctime = (uint64_t)now; a->blksize = g_bs;
    if (node == FUSE_ROOT_ID) { a->mode = S_IFDIR | 0755; a->nlink = 2; return 0; }
    if (node == NODE_INFO) { info_make(); a->mode = S_IFREG | 0444; a->size = (uint64_t)g_info_len; return 0; }
    if (node == NODE_DISK) { a->mode = S_IFREG | 0600; a->size = g_size; a->blocks = g_size / 512; return 0; }
    parts_scan();
    if (node >= NODE_PART && node < NODE_PART + (uint64_t)g_npart && g_part[node - NODE_PART].len) {
        a->mode = S_IFREG | 0600; a->size = g_part[node - NODE_PART].len; a->blocks = a->size / 512; return 0;
    }
    return -ENOENT;
}
static uint64_t name_node(const char *n) {
    if (!strcmp(n, "info")) return NODE_INFO;
    if (!strcmp(n, "disk")) return NODE_DISK;
    if (n[0] == 'p' && n[1] >= '1' && n[1] <= '9') {
        char *e; long k = strtol(n + 1, &e, 10);
        if (!*e && k >= 1 && k <= MAXPART) { parts_scan(); if (k <= g_npart && g_part[k - 1].len) return (uint64_t)(NODE_PART + k - 1); }
    }
    return 0;
}
// ノードの中の位置をディスクの位置へ。範囲の外は 0 を返す (読みは 0 バイト・書きは ENOSPC)
static int node_span(uint64_t node, uint64_t off, uint32_t *len, uint64_t *dev) {
    uint64_t base, size;
    if (node == NODE_DISK) { base = 0; size = g_size; }
    else { parts_scan(); uint64_t i = node - NODE_PART; if (node < NODE_PART || i >= (uint64_t)g_npart || !g_part[i].len) return -ENOENT; base = g_part[i].off; size = g_part[i].len; }
    if (off >= size) { *len = 0; return 0; }
    if (off + *len > size) *len = (uint32_t)(size - off);
    *dev = base + off;
    return 0;
}

static void reply(uint64_t unique, int err, const void *body, size_t blen) {
    struct fuse_out_header h = { .len = (uint32_t)(sizeof h + (err ? 0 : blen)), .error = err, .unique = unique };
    struct iovec v[2] = { { &h, sizeof h }, { (void *)body, err ? 0 : blen } };
    if (writev(g_fuse, v, (err || !blen) ? 1 : 2) < 0 && errno != ENOENT) {}
}

static uint8_t *g_buf;
#define BUFSZ ((1u << 20) + 8192)

static void serve_loop(void) {
    for (;;) {
        ssize_t n = read(g_fuse, g_buf, BUFSZ);
        if (n < 0) { if (errno == EINTR || errno == EAGAIN) continue; if (errno == ENODEV) return; return; }
        if ((size_t)n < sizeof(struct fuse_in_header)) continue;
        struct fuse_in_header *h = (struct fuse_in_header *)g_buf;
        uint8_t *in = g_buf + sizeof *h;
        switch (h->opcode) {
        case FUSE_INIT: {
            struct fuse_init_in *ii = (struct fuse_init_in *)in;
            struct fuse_init_out o;
            memset(&o, 0, sizeof o);
            o.major = FUSE_KERNEL_VERSION;
            o.minor = ii->minor < FUSE_KERNEL_MINOR_VERSION ? ii->minor : FUSE_KERNEL_MINOR_VERSION;
            o.max_readahead = ii->max_readahead;
            o.flags = FUSE_BIG_WRITES & ii->flags;
            o.max_background = 16; o.congestion_threshold = 12;
            // ⚠ z2k は要求と答えを datagram 1 つで運ぶ。カーネルは 64KB を超える datagram の頭を一続きに確保するので、
            // 1MB は常に、128KB もメモリが細切れのときに「No buffer space available」(ENOBUFS) になった。64KB に (1.1.91)
            o.max_write = 64u << 10; o.time_gran = 1; o.max_pages = 16;
            reply(h->unique, 0, &o, o.minor < 23 ? 24 : sizeof o);
            break;
        }
        case FUSE_LOOKUP: {
            if (h->nodeid != FUSE_ROOT_ID) { reply(h->unique, -ENOENT, 0, 0); break; }
            uint64_t node = name_node((const char *)in);
            struct fuse_entry_out e;
            memset(&e, 0, sizeof e);
            if (!node || node_attr(node, &e.attr)) { reply(h->unique, -ENOENT, 0, 0); break; }
            e.nodeid = node; e.generation = 1;  // 消えやすい (パーティションが変わる) ので覚えさせない
            reply(h->unique, 0, &e, sizeof e);
            break;
        }
        case FUSE_GETATTR: case FUSE_SETATTR: {  // 大きさの変更 (dd の ftruncate) は受けて何もしない (本物のディスクと同じ)
            struct fuse_attr_out a;
            memset(&a, 0, sizeof a);
            int e = node_attr(h->nodeid, &a.attr);
            reply(h->unique, e, &a, sizeof a);
            break;
        }
        case FUSE_OPEN: case FUSE_OPENDIR: {
            struct fuse_open_out o;
            memset(&o, 0, sizeof o);
            o.open_flags = FOPEN_DIRECT_IO;
            struct fuse_attr a;
            int e = node_attr(h->nodeid, &a);
            if (!e && h->opcode == FUSE_OPEN && S_ISDIR(a.mode)) e = -EISDIR;
            if (!e && h->opcode == FUSE_OPENDIR && !S_ISDIR(a.mode)) e = -ENOTDIR;
            if (!e && h->opcode == FUSE_OPEN && h->nodeid == NODE_INFO && (((struct fuse_open_in *)in)->flags & O_ACCMODE) != O_RDONLY) e = -EACCES;
            if (!e && h->opcode == FUSE_OPEN && h->nodeid == NODE_INFO) info_make();
            reply(h->unique, e, &o, sizeof o);
            break;
        }
        case FUSE_READ: {
            struct fuse_read_in *r = (struct fuse_read_in *)in;
            uint32_t len = r->size > (1u << 20) ? (1u << 20) : r->size;
            uint8_t *out = g_buf + 4096;  // 要求の頭の後ろを使う (要求はもう読み終えた)
            if (h->nodeid == NODE_INFO) {
                if (r->offset >= (uint64_t)g_info_len) { reply(h->unique, 0, 0, 0); break; }
                uint32_t k = (uint32_t)((uint64_t)g_info_len - r->offset); if (k > len) k = len;
                reply(h->unique, 0, g_info + r->offset, k);
                break;
            }
            uint64_t dev = 0;
            int e = node_span(h->nodeid, r->offset, &len, &dev);
            if (!e && len) e = byte_rw(dev, len, out, 0);
            if (!e) g_reads += len;
            reply(h->unique, e, out, e ? 0 : len);
            break;
        }
        case FUSE_WRITE: {
            struct fuse_write_in *w = (struct fuse_write_in *)in;
            uint8_t *data = in + sizeof *w;
            uint32_t len = w->size, want = w->size;
            uint64_t dev = 0;
            int e = h->nodeid == NODE_INFO ? -EACCES : node_span(h->nodeid, w->offset, &len, &dev);
            if (!e && !len && want) e = -ENOSPC;
            if (!e && len) e = byte_rw(dev, len, data, 1);
            if (!e) {
                g_writes += len;
                if (dev < (1u << 20) || dev + len + (1u << 20) > g_size) g_ptdirty = 1;  // 先頭・末尾 = パーティションの表かもしれない
            }
            struct fuse_write_out o = { .size = len };
            reply(h->unique, e, &o, sizeof o);
            break;
        }
        case FUSE_READDIR: {
            struct fuse_read_in *r = (struct fuse_read_in *)in;
            parts_scan();
            const char *names[3 + MAXPART + 2];
            uint64_t nodes[3 + MAXPART + 2];
            char pn[MAXPART][8];
            int cnt = 0;
            names[cnt] = "."; nodes[cnt++] = FUSE_ROOT_ID;
            names[cnt] = ".."; nodes[cnt++] = FUSE_ROOT_ID;
            names[cnt] = "info"; nodes[cnt++] = NODE_INFO;
            names[cnt] = "disk"; nodes[cnt++] = NODE_DISK;
            for (int i = 0; i < g_npart; i++) if (g_part[i].len) { snprintf(pn[i], sizeof pn[i], "p%d", i + 1); names[cnt] = pn[i]; nodes[cnt++] = (uint64_t)(NODE_PART + i); }
            uint8_t *out = g_buf + 4096;
            size_t o = 0;
            for (int i = (int)r->offset; i < cnt; i++) {
                size_t nl = strlen(names[i]), sz = FUSE_DIRENT_ALIGN(FUSE_NAME_OFFSET + nl);
                if (o + sz > r->size) break;
                struct fuse_dirent *d = (struct fuse_dirent *)(out + o);
                memset(d, 0, sz);
                d->ino = nodes[i]; d->off = (uint64_t)(i + 1); d->namelen = (uint32_t)nl;
                d->type = i < 2 ? DT_DIR : DT_REG;
                memcpy(d->name, names[i], nl);
                o += sz;
            }
            reply(h->unique, 0, out, o);
            break;
        }
        case FUSE_STATFS: {
            struct fuse_statfs_out s;
            memset(&s, 0, sizeof s);
            s.st.bsize = g_bs; s.st.frsize = g_bs; s.st.blocks = g_size / g_bs; s.st.namelen = 255;
            reply(h->unique, 0, &s, sizeof s);
            break;
        }
        case FUSE_FSYNC: case FUSE_FSYNCDIR: reply(h->unique, blk_sync(), 0, 0); break;
        case FUSE_FLUSH: reply(h->unique, 0, 0, 0); break;
        case FUSE_RELEASE: case FUSE_RELEASEDIR: reply(h->unique, 0, 0, 0); break;
        case FUSE_ACCESS: reply(h->unique, 0, 0, 0); break;
        case FUSE_FORGET: case FUSE_BATCH_FORGET: case FUSE_INTERRUPT: break;  // 答えない
        case FUSE_DESTROY: reply(h->unique, 0, 0, 0); return;
        case FUSE_GETXATTR: case FUSE_LISTXATTR: reply(h->unique, -ENOSYS, 0, 0); break;  // 拡張属性は持たない (ENODATA だと ls が文句を出す)
        default: reply(h->unique, -ENOSYS, 0, 0); break;
        }
    }
}

static void src_attach(const char *src) {
    snprintf(g_src, sizeof g_src, "%s", src);
    if (!strncmp(src, "usb:", 4)) { g_kind = 1; usb_attach(src + 4); }
    else if (!strncmp(src, "file:", 5)) { g_kind = 2; file_attach(src + 5); }
    else die("source");
}

static void on_signal(int s) { (void)s; usb_give_back(); _exit(1); }

int main(int argc, char **argv) {
    if (argc >= 3 && !strcmp(argv[1], "allowed")) {  // 許可の有無だけ (外さない・掴まない)
        int fd = usb_open_broker(argv[2]);
        if (fd < 0) return errno == EACCES ? 13 : 1;
        close(fd);
        return 0;
    }
    if (argc >= 3 && !strcmp(argv[1], "probe")) {
        src_attach(argv[2]);
        info_make();
        fputs(g_info, stdout);
        usb_give_back();
        return 0;
    }
    if (argc < 4 || strcmp(argv[1], "serve")) {
        fprintf(stderr, "usage: z2disk serve <usb:/dev/bus/usb/BBB/DDD|file:PATH> <mountpoint>\n       z2disk probe <source>\n       z2disk allowed </dev/bus/usb/BBB/DDD>\n");
        return 2;
    }
    signal(SIGINT, on_signal); signal(SIGTERM, on_signal); signal(SIGHUP, on_signal);
    signal(SIGPIPE, SIG_IGN);
    src_attach(argv[2]);
    g_buf = malloc(BUFSZ);
    if (!g_buf) { usb_give_back(); die("nomem"); }
    // 先に裏へ回ってから mount する: z2k は mount したプロセスをデーモンとして覚え、それが居なければ使う側に ENOTCONN を返す。
    // mount の後に fork して親が先に終わると、子が最初の要求を読むまでの間に使った側が ENOTCONN になる
    int pp[2];
    if (pipe(pp) < 0) { usb_give_back(); dief("pipe", errno); }
    pid_t c = fork();
    if (c < 0) { usb_give_back(); dief("fork", errno); }
    if (c > 0) {  // 呼んだ側: 子が mount できたかを待って "ready" (失敗は errno)。USB は子が持つので返さない
        close(pp[1]);
        int e = -1;
        if (read(pp[0], &e, sizeof e) != (ssize_t)sizeof e) e = EIO;
        if (e == -2) die("nofuse");  // z2root: Android が /dev/fuse を開かせない (z2k は自分で FUSE の役をする)
        if (e) dief("mount", e);
        printf("ready\n"); fflush(stdout);
        _exit(0);
    }
    close(pp[0]);
    setsid();
    int e = 0;
    g_fuse = open("/dev/fuse", O_RDWR | O_CLOEXEC);
    if (g_fuse < 0) e = -2;
    if (!e) {
        char opts[160];
        snprintf(opts, sizeof opts, "fd=%d,rootmode=40000,user_id=%u,group_id=%u,allow_other", g_fuse, getuid(), getgid());
        if (mount("z2disk", argv[3], "fuse.z2disk", MS_NOSUID | MS_NODEV, opts) < 0) e = errno;
    }
    if (write(pp[1], &e, sizeof e) < 0) {}
    close(pp[1]);
    if (e) { usb_give_back(); _exit(1); }
    int dn = open("/dev/null", O_RDWR);
    if (dn >= 0) { dup2(dn, 0); dup2(dn, 1); dup2(dn, 2); if (dn > 2) close(dn); }
    serve_loop();
    blk_sync();
    usb_give_back();
    return 0;
}
