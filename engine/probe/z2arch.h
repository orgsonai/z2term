// z2arch.h — z2k の CPU ごとの違いをここに集める (aarch64 / x86_64)
//
// z2k の処理は aarch64 で書き始めたので、中身は aarch64 の形を「共通の形」として扱う:
//   - 処理役の中のレジスタの写し r[] は aarch64 の並び (r[0]〜r[5] が引数、r[0] が戻り値、r[31] が sp)。
//     x86_64 では入口 (z2k.c の on_sigsys_body) で rdi・rsi・rdx・r10・r8・r9 をこの並びへ詰め替え、
//     出口で戻す (z2arch_regs_load / z2arch_regs_store)
//   - パスを受け取る syscall は *at の形 (openat など)。x86_64 にだけある古い形 (open・stat など) は
//     入口で *at の形へ読み替える (z2k.c の x86_legacy_to_at)
//   - clone の引数は aarch64 の順 (flags, stack, ptid, tls, ctid)。x86_64 は tls と ctid が逆なので、
//     入口で入れ替え、本物を呼ぶときは z2_clone5 で CPU の順に戻す
//   - struct stat は CPU で並びが違う (x86_64 は 144 バイト・aarch64 は 128 バイト)。
//     受け取る場所は Z2ST_WORDS 個の unsigned long で取り、中身は Z2ST_* の位置で読み書きする
//
// syscall の番号は数字で書かず、<sys/syscall.h> の SYS_xxx を使う (CPU ごとに番号が違う)。
// 424 番以降 (pidfd_send_signal・io_uring・clone3・close_range・openat2・faccessat2 など) は
// どの CPU でも同じ番号なので、数字のままでよい。
#ifndef Z2ARCH_H
#define Z2ARCH_H

#include <linux/audit.h>
#include <stdint.h>

#if defined(__aarch64__)

#define Z2_AUDIT_ARCH AUDIT_ARCH_AARCH64
#define Z2_EM_MACHINE 183 /* EM_AARCH64 */
// z2_raw_svc_end (svc の次) から、入口の範囲の終わりまで (ret の 4 バイト)
#define Z2_SVC_TAIL 4
// PTRACE_GETREGSET (NT_PRSTATUS) の user_pt_regs: regs[31], sp, pc, pstate
#define Z2_PTRACE_PC 32
// ブレークポイントの命令 (BRK #0)。止まったときの pc は命令の番地そのもの
#define Z2_BRK_INSN(orig) (((orig) & ~0xffffffffull) | 0xd4200000ull)
#define Z2_BRK_PC_ADJ 0

// スレッドごとに違う TLS の番地 (同じスレッドを見分けるのに使う)
static inline unsigned long z2arch_tp(void) { unsigned long tp; __asm__ volatile("mrs %0, tpidr_el0" : "=r"(tp)); return tp; }

// struct stat (asm-generic): dev 0, ino 8, mode 16 (u32), nlink 20 (u32), uid 24, gid 28, rdev 32,
// size 48, blksize 56 (i32), blocks 64, atime 72, mtime 88, ctime 104。全部で 128 バイト
#define Z2ST_WORDS 16
#define Z2ST_OFF_MODE 16
#define Z2ST_OFF_NLINK 20
#define Z2ST_NLINK_BYTES 4
#define Z2ST_OFF_UID 24
#define Z2ST_OFF_GID 28
#define Z2ST_OFF_RDEV 32
#define Z2ST_BLKSIZE_BYTES 4

#elif defined(__x86_64__)

#define Z2_AUDIT_ARCH AUDIT_ARCH_X86_64
#define Z2_EM_MACHINE 62 /* EM_X86_64 */
// z2_raw_svc_end (syscall の次) から、入口の範囲の終わりまで (ret の 1 バイト)。
// seccomp_data.instruction_pointer は syscall 命令の次 (= z2_raw_svc_end) を指す
#define Z2_SVC_TAIL 1
// PTRACE_GETREGSET (NT_PRSTATUS) の user_regs_struct: r15 r14 r13 r12 rbp rbx r11 r10 r9 r8
// rax rcx rdx rsi rdi orig_rax rip ... (rip は 16 番目)
#define Z2_PTRACE_PC 16
// ブレークポイントの命令 (int3 = 0xcc)。止まったときの rip は命令の次 (番地 + 1)
#define Z2_BRK_INSN(orig) (((orig) & ~0xffull) | 0xccull)
#define Z2_BRK_PC_ADJ 1

// x86_64 の TLS の番地 (fs のベース)。%fs:0 の中身は C ライブラリ次第 (Go は自分の TLS を使う) なので、
// カーネルに fs のベースそのものを聞く (arch_prctl の ARCH_GET_FS。捕まえない syscall)。
// z2_raw_svc は z2trap.h が先に宣言する (このファイルは z2trap.h から読む)
static inline unsigned long z2arch_tp(void) {
    unsigned long tp = 0;
    z2_raw_svc(SYS_arch_prctl, 0x1003 /* ARCH_GET_FS */, (long)&tp, 0, 0, 0, 0);
    return tp;
}

// struct stat (x86_64): dev 0, ino 8, nlink 16 (u64), mode 24 (u32), uid 28, gid 32, rdev 40,
// size 48, blksize 56 (i64), blocks 64, atime 72, mtime 88, ctime 104。全部で 144 バイト
#define Z2ST_WORDS 18
#define Z2ST_OFF_MODE 24
#define Z2ST_OFF_NLINK 16
#define Z2ST_NLINK_BYTES 8
#define Z2ST_OFF_UID 28
#define Z2ST_OFF_GID 32
#define Z2ST_OFF_RDEV 40
#define Z2ST_BLKSIZE_BYTES 8

#else
#error "z2k は aarch64 と x86_64 だけ"
#endif

// clone を本物で呼ぶ。引数は aarch64 の順 (flags, stack, ptid, tls, ctid) で渡す (z2k の中の共通の形)
#if defined(__x86_64__)
#define z2_clone5(fl, stk, ptid, tls, ctid) z2_raw_svc(SYS_clone, (long)(fl), (long)(stk), (long)(ptid), (long)(ctid), (long)(tls), 0)
#else
#define z2_clone5(fl, stk, ptid, tls, ctid) z2_raw_svc(SYS_clone, (long)(fl), (long)(stk), (long)(ptid), (long)(tls), (long)(ctid), 0)
#endif

// struct stat の中身 (どの CPU でも同じ位置のもの)
#define Z2ST_OFF_DEV 0
#define Z2ST_OFF_INO 8
#define Z2ST_OFF_SIZE 48
#define Z2ST_OFF_BLKSIZE 56
#define Z2ST_OFF_BLOCKS 64
#define Z2ST_OFF_ATIME 72
#define Z2ST_OFF_MTIME 88
#define Z2ST_OFF_CTIME 104

static inline uint32_t z2st_mode(const void *st) { return *(const uint32_t *)((const unsigned char *)st + Z2ST_OFF_MODE); }
static inline uint32_t z2st_uid(const void *st) { return *(const uint32_t *)((const unsigned char *)st + Z2ST_OFF_UID); }
static inline uint32_t z2st_gid(const void *st) { return *(const uint32_t *)((const unsigned char *)st + Z2ST_OFF_GID); }
static inline unsigned long z2st_rdev(const void *st) { return *(const unsigned long *)((const unsigned char *)st + Z2ST_OFF_RDEV); }
static inline unsigned long z2st_nlink(const void *st) {
    const unsigned char *p = (const unsigned char *)st + Z2ST_OFF_NLINK;
    return Z2ST_NLINK_BYTES == 8 ? *(const unsigned long *)p : *(const uint32_t *)p;
}
static inline void z2st_set_mode(void *st, uint32_t v) { *(uint32_t *)((unsigned char *)st + Z2ST_OFF_MODE) = v; }
static inline void z2st_set_uid(void *st, uint32_t v) { *(uint32_t *)((unsigned char *)st + Z2ST_OFF_UID) = v; }
static inline void z2st_set_gid(void *st, uint32_t v) { *(uint32_t *)((unsigned char *)st + Z2ST_OFF_GID) = v; }
static inline void z2st_set_rdev(void *st, unsigned long v) { *(unsigned long *)((unsigned char *)st + Z2ST_OFF_RDEV) = v; }
static inline void z2st_set_nlink(void *st, unsigned long v) {
    unsigned char *p = (unsigned char *)st + Z2ST_OFF_NLINK;
    if (Z2ST_NLINK_BYTES == 8) *(unsigned long *)p = v; else *(uint32_t *)p = (uint32_t)v;
}
static inline void z2st_set_blksize(void *st, long v) {
    unsigned char *p = (unsigned char *)st + Z2ST_OFF_BLKSIZE;
    if (Z2ST_BLKSIZE_BYTES == 8) *(long *)p = v; else *(int32_t *)p = (int32_t)v;
}
// st を unsigned long の配列で持つときの位置 (どの CPU でも同じもの)
#define Z2ST_W_DEV 0
#define Z2ST_W_INO 1
#define Z2ST_W_SIZE 6
#define Z2ST_W_ATIME 9
#define Z2ST_W_MTIME 11
#define Z2ST_W_CTIME 13

#endif
