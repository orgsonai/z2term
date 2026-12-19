#!/usr/bin/bash
# z2term-aur-launcher
# Keep configuration local to this invocation. The package manager owns /usr/bin.
real=/usr/bin/yay
say() {
    case @APP_LANG@ in
        ja*) printf '%s\n' "$1" ;;
        *) printf '%s\n' "$2" ;;
    esac
}
if (( EUID != 0 )) || [[ -n ${SUDO_USER:-}${DOAS_USER:-} ]]; then
    exec "$real" "$@"
fi
# yay without arguments means -Syu, which can build AUR updates.
(( $# )) || set -- -Syu
mode=$1
case $mode in
    -S*[siwlp]*|--search|--info) exec "$real" "$@" ;;
    -S*|--sync|-G*|--getpkgbuild|--z2-arm64) ;;
    *) exec "$real" "$@" ;;
esac
for arg in "$@"; do
    case $arg in
        --save|--search|--info|--builddir|--builddir=*|--makepkg|--makepkg=*|--gpg|--gpg=*) exec "$real" "$@" ;;
    esac
done
# makepkg refuses root. Build as alarm, else the first regular user, else a
# dedicated account without login that is created once.
builder=z2aur
build_user() {
    local name uid
    uid=$(id -u alarm 2>/dev/null)
    [[ $uid =~ ^[1-9][0-9]*$ ]] && { echo alarm; return; }
    while IFS=: read -r name _ uid _; do
        [[ $uid =~ ^[0-9]+$ ]] && (( uid >= 1000 && uid < 60000 )) && { echo "$name"; return; }
    done < <(getent passwd)
    uid=$(id -u "$builder" 2>/dev/null)
    [[ $uid =~ ^[1-9][0-9]*$ ]] && { echo "$builder"; return; }
    command -v useradd >/dev/null || return 1
    useradd -r -m -d "/var/lib/$builder" -s /usr/bin/nologin -c 'z2term AUR build' "$builder" || return 1
    say "AUR のビルド用に、ログインできない利用者 $builder を作りました。" "Created $builder, an account without login, to build AUR packages."
    echo "$builder"
}
if ! user=$(build_user); then
    exec "$real" "$@"
fi
cache=/var/cache/z2term-aur
# The build user needs to pass through the cache, but not to list it.
[[ ! -L $cache ]] && mkdir -p -m 711 "$cache" && [[ -O $cache ]] &&
    chmod 711 "$cache" || exit 1
export SUDO_USER=$user
# yay 13.1 loses its own switch to SUDO_USER, so makepkg and gpg go through helpers.
makepkg=()
for tool in makepkg gpg; do
    helper=/usr/local/lib/z2term-aur-$tool
    [[ ! -L $helper && -O $helper && -x $helper ]] && makepkg+=("--$tool" "$helper")
done
# Git checks ownership even for files created by the emulated uid.
n=${GIT_CONFIG_COUNT:-0}
[[ $n =~ ^[0-9]+$ ]] || exit 1
export "GIT_CONFIG_KEY_$n=safe.directory" "GIT_CONFIG_VALUE_$n=$cache/*"
export GIT_CONFIG_COUNT=$((10#$n + 1))

advise() {
    local dir=$1 base=$2 arch
    [[ ! -L $dir && ! -L $dir/.SRCINFO && ! -L $dir/PKGBUILD && -f $dir/.SRCINFO && -f $dir/PKGBUILD ]] || return 1
    arch=$(awk '$1=="arch" && $2=="=" && $3 ~ /^[A-Za-z0-9_+-]+$/ {print $3}' "$dir/.SRCINFO")
    [[ -n $arch ]] || return 1
    if grep -qxE 'aarch64|any' <<<"$arch"; then
        if [[ $mode == --z2-arm64 ]]; then
            printf '%s (arch = %s)\n' "$base" "${arch//$'\n'/ }"
            say 'ARM64 は対象に含まれます。実際のビルド可否は依存関係にもよります。' 'ARM64 is listed or architecture independent. Check the dependencies too.'
        fi
        return 0
    fi
    printf 'ARM64: %s (arch = %s)\n' "$base" "${arch//$'\n'/ }"
    if grep -Eiq '(^[[:space:]]*source_x86_64|x86_64[.]|amd64[.]|linux-x64|--x64)' "$dir/.SRCINFO" "$dir/PKGBUILD" || [[ $base == *-bin ]]; then
        say 'x86 向けの配布物を確認してください。ARM64 版とそのチェックサム、またはソース版が必要です。' 'Check for x86 binaries. Use an ARM64 archive with its checksum or a source package.'
    elif grep -q 'electron-builder' "$dir/PKGBUILD"; then
        say 'electron-builder --linux --arm64 を検討し、package() の取り込み先を ARM64 版の出力に合わせてください。' 'Check electron-builder --linux --arm64 and update package() to match the ARM64 output path.'
    else
        say 'ソースと依存関係が ARM64 に対応していれば、PKGBUILD の arch に aarch64 を追加できます。' 'Review dependencies and sources before adding aarch64 to arch in PKGBUILD.'
    fi
    printf 'PKGBUILD: %s/PKGBUILD\n' "$dir"
    say '以下は検索候補です。ARM64 対応は各候補の arch と配布物を確認してください。' 'Search matches only. Check arch and sources for each candidate.'
    local stem=${base%-bin}
    stem=${stem%-git}
    [[ -n $stem ]] || return 0
    "$real" --builddir "$cache" -Ssaq -- "$stem" |
        awk -v name="$base" -v stem="$stem" '$0!=name && ($0==stem || /(-git|-src|-arm64|-aarch64)$/) {print "AUR? " $0}' | head -10
    return 0
}

if [[ $1 == --z2-arm64 ]]; then
    [[ $# == 2 && $2 =~ ^[a-zA-Z0-9_+][a-zA-Z0-9_.+-]*$ ]] || {
        echo 'yay --z2-arm64 <package>' >&2
        exit 2
    }
    dir=$(mktemp -d "$cache/check.XXXXXXXX") || exit 1
    (cd "$dir" && "$real" --builddir "$cache" -G "$2") || exit 1
    for file in "$dir"/*/.SRCINFO; do
        [[ -f $file ]] || exit 1
        advise "${file%/*}" "$2" || printf 'Check arch in %s\n' "$file"
    done
    exit 0
fi
"$real" --builddir "$cache" "${makepkg[@]}" "$@"
rc=$?
if (( rc != 0 && rc < 128 )) && [[ $(uname -m) == aarch64 && $1 == -S && $# == 2 && $2 =~ ^[a-zA-Z0-9_+][a-zA-Z0-9_.+-]*$ ]]; then
    advise "$cache/$2" "$2" >&2
fi
exit "$rc"
