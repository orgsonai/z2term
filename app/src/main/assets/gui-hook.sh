#!/bin/sh
# z2term-gui-hook
# OS のパッケージを更新した後に呼ばれる (pacman のフック・apt の DPkg::Post-Invoke・apk の commit hook)。
# GUI まわりのパッケージの版が変わったときだけ、z2gui selftest で GUI につながるかを裏で試す。
# だめならアプリが通知する。更新そのものは止めない (この台本は常に 0 で終わる)。
[ "${1:-post-commit}" = post-commit ] || exit 0   # apk は pre-commit でも呼ぶ
[ -x /usr/local/bin/z2gui ] || exit 0
versions() {
    if command -v pacman >/dev/null 2>&1; then
        pacman -Q xorg-server-xvfb xorg-server-common tigervnc openbox 2>/dev/null
    elif command -v dpkg-query >/dev/null 2>&1; then
        dpkg-query -W -f '${Package} ${Version}\n' xvfb xserver-common tigervnc-standalone-server openbox 2>/dev/null
    elif command -v apk >/dev/null 2>&1; then
        apk list --installed xvfb xorg-server tigervnc openbox 2>/dev/null
    fi
}
now=$(versions | sort)
[ -n "$now" ] || exit 0                          # GUI 一式を入れていない
state=/var/lib/z2term/gui-packages
[ "$now" = "$(cat "$state" 2>/dev/null)" ] && exit 0
mkdir -p /var/lib/z2term 2>/dev/null && printf '%s\n' "$now" > "$state"
# 更新を待たせないよう裏で試す。結果は /tmp/z2gui-selftest.log にも残す。
if command -v setsid >/dev/null 2>&1; then
    setsid /usr/local/bin/z2gui selftest --notify </dev/null >/tmp/z2gui-selftest.log 2>&1 &
else
    /usr/local/bin/z2gui selftest --notify </dev/null >/tmp/z2gui-selftest.log 2>&1 &
fi
exit 0
