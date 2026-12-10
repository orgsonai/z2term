#!/usr/bin/env python3
"""
後から入れる変換辞書 (Mozc の辞書) をアプリ用の 1 ファイル `kkc_mozc.dic` に変換し、zip に詰める。
手順の全体は scripts/build-mozc-dict.sh。

使い方:
    python3 scripts/build_mozc_dict.py <dictionary_oss の場所> <Mozc の LICENSE> <Mozc のコミット> <出力 zip>

入力 (Mozc のリポジトリ https://github.com/google/mozc の src/data/dictionary_oss/):
    dictionary00.txt 〜 dictionary09.txt : 読み \t 左文脈ID \t 右文脈ID \t 単語コスト \t 表層
    connection_single_column.txt         : 1 行目が品詞 ID の数 N、続けて N*N 行の接続コスト。
                                           k 行目 (0 始まり) = 左の語の右文脈ID (k / N) → 右の語の左文脈ID (k % N)
                                           (向きは評価セットで確かめた。逆向きだと正解が 104 → 55 文に落ちる)
    README.txt                           : 辞書の出所とライセンス (zip に同梱する)

出力 `kkc_mozc.dic` (リトルエンディアン。アプリはファイルを mmap して直接引く):
    0   "Z2KD"
    4   int32 形式の版 (1)
    8   int32 読みの数 nR
    12  int32 語の数 nE
    16  int32 文字の数 nC (UTF-16 の 2 バイト単位)
    20  int32 行列の大きさ N (lsize = rsize = N)
    24  int32 0 (予約)
    28  int32 0 (予約)
    32  読みの表 (nR+1) 個 × [int32 文字の位置, int32 読みの長さ, int32 最初の語の番号]
        読み i の語は [番号_i, 番号_{i+1})。最後の 1 個は番兵 (長さ 0, 番号 nE)。
        読みは Kotlin の String.compareTo と同じ順 (UTF-16 の符号単位) に並べる。アプリは 2 分探索で引く。
    ..  語の表 nE 個 × [int32 表層の文字の位置, int16 表層の長さ, int16 左文脈ID, int16 右文脈ID, int16 コスト]
        同じ読みの中はコストの安い順。
    ..  文字 nC 個 × uint16
    ..  接続コスト N*N 個 × int16。アプリの `kkc_matrix.bin` と同じ向き:
        接続コスト(左の語の右文脈 lr, 右の語の左文脈 rl) = matrix[lr + rl*N]

⚠ Mozc の値はそのまま使う。IPADIC 用の補正 (カタカナ化の抑止など) は掛けない
   (評価セットで掛けても正解数が変わらず、Mozc のコストは最初から変換用に作られている)。
"""
import array
import os
import struct
import sys
import zipfile

MAGIC = b"Z2KD"
FORMAT_VERSION = 1


def u16(s):
    b = s.encode("utf-16-le")
    return [b[k] | (b[k + 1] << 8) for k in range(0, len(b), 2)]


def build_dic(src):
    by_reading = {}
    for i in range(10):
        with open(os.path.join(src, "dictionary%02d.txt" % i), encoding="utf-8") as f:
            for line in f:
                p = line.rstrip("\n").split("\t")
                if len(p) < 5 or not p[0] or not p[4]:
                    continue
                by_reading.setdefault(p[0], []).append((int(p[3]), p[4], int(p[1]), int(p[2])))

    readings = sorted(by_reading.keys(), key=u16)
    chars = array.array("H")
    rtable = bytearray()
    etable = bytearray()
    n_entries = 0
    max_id = 0
    for r in readings:
        rc_units = u16(r)
        rtable += struct.pack("<iii", len(chars), len(rc_units), n_entries)
        chars.extend(rc_units)
        for cost, surface, lc, rc in sorted(by_reading[r], key=lambda e: e[0]):
            cu = u16(surface)
            etable += struct.pack("<ihhhh", len(chars), len(cu), lc, rc, max(-32768, min(32767, cost)))
            chars.extend(cu)
            n_entries += 1
            max_id = max(max_id, lc, rc)
    rtable += struct.pack("<iii", len(chars), 0, n_entries)

    with open(os.path.join(src, "connection_single_column.txt"), encoding="utf-8") as f:
        n = int(f.readline())
        src_costs = array.array("h", (int(x) for x in f))
    if len(src_costs) != n * n:
        raise SystemExit("connection: %d 個 (期待 %d)" % (len(src_costs), n * n))
    if max_id >= n:
        raise SystemExit("文脈ID %d が行列の大きさ %d を超えている" % (max_id, n))
    # Mozc は [左の右文脈][右の左文脈] の行優先。アプリは lr + rl*N なので入れ替える。
    matrix = array.array("h", bytes(2 * n * n))
    for lr in range(n):
        base = lr * n
        for rl in range(n):
            matrix[lr + rl * n] = src_costs[base + rl]

    if sys.byteorder != "little":
        chars.byteswap()
        matrix.byteswap()
    header = MAGIC + struct.pack("<iiiiiii", FORMAT_VERSION, len(readings), n_entries, len(chars), n, 0, 0)
    return header + bytes(rtable) + bytes(etable) + chars.tobytes() + matrix.tobytes(), len(readings), n_entries


def main():
    src, license_path, commit, out_zip = sys.argv[1:5]
    dic, n_r, n_e = build_dic(src)
    with open(license_path, encoding="utf-8") as f:
        license_text = f.read()
    with open(os.path.join(src, "README.txt"), encoding="utf-8") as f:
        readme = f.read()
    notice = (
        "z2term の変換辞書 kkc_mozc.dic は、Mozc (https://github.com/google/mozc) の\n"
        "src/data/dictionary_oss (コミット %s) を z2term の形式に並べ替えたものです。\n"
        "語・コストは変えていません。作り方は z2term の scripts/build-mozc-dict.sh。\n"
        "kkc_mozc.dic is the Mozc open-source dictionary (src/data/dictionary_oss at commit %s)\n"
        "rearranged into z2term's format, with words and costs unchanged.\n\n"
        "===== Mozc LICENSE =====\n\n%s\n\n===== src/data/dictionary_oss/README.txt =====\n\n%s"
    ) % (commit, commit, license_text, readme)
    # 中身が同じなら同じ zip になるよう、時刻を固定する (sha256 をアプリに書くため)。
    stamp = (2026, 1, 1, 0, 0, 0)
    with zipfile.ZipFile(out_zip, "w") as z:
        for name, data in (("kkc_mozc.dic", dic), ("MOZC-DICT-NOTICE.txt", notice.encode("utf-8"))):
            info = zipfile.ZipInfo(name, date_time=stamp)
            info.compress_type = zipfile.ZIP_DEFLATED
            info.external_attr = 0o644 << 16
            z.writestr(info, data, compresslevel=9)
    print("readings=%d entries=%d dic=%d bytes" % (n_r, n_e, len(dic)))


if __name__ == "__main__":
    main()
