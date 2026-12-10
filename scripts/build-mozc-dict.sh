#!/bin/sh
# 後から入れる変換辞書 (Mozc の辞書) の zip を作る。できた zip は GitHub のリリース
# (タグ dict-mozc-<版>) に置き、アプリの MozcDict.kt に URL・大きさ・sha256 を書く。
#
#   sh scripts/build-mozc-dict.sh <Mozc のコミット> <出力 zip>
#
# 中身の形式は scripts/build_mozc_dict.py の先頭を参照。
set -eu
commit=$1
out=$2
here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
base="https://raw.githubusercontent.com/google/mozc/$commit"
for f in dictionary00.txt dictionary01.txt dictionary02.txt dictionary03.txt dictionary04.txt \
         dictionary05.txt dictionary06.txt dictionary07.txt dictionary08.txt dictionary09.txt \
         connection_single_column.txt README.txt; do
  curl -sfL -o "$work/$f" "$base/src/data/dictionary_oss/$f"
done
curl -sfL -o "$work/LICENSE" "$base/LICENSE"
python3 "$here/build_mozc_dict.py" "$work" "$work/LICENSE" "$commit" "$out"
ls -l "$out"
sha256sum "$out"
