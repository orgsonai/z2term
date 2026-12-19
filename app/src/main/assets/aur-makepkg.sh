#!/usr/bin/bash
# z2term-aur-makepkg
# yay passes this file as --makepkg. Its own switch to SUDO_USER is lost before
# makepkg starts, so the switch is made here. Unprivileged callers run makepkg as is.
real=/usr/bin/makepkg
cache=/var/cache/z2term-aur
if (( EUID != 0 )) || ! command -v runuser >/dev/null; then
    exec "$real" "$@"
fi
user=${SUDO_USER:-${DOAS_USER:-}}
entry=$(getent passwd -- "$user") || exec "$real" "$@"
IFS=: read -r name _ uid gid _ home _ <<<"$entry"
[[ $uid =~ ^[1-9][0-9]*$ && $gid =~ ^[0-9]+$ ]] || exec "$real" "$@"
# Hand over only a package directory directly below the AUR cache.
dir=$(pwd -P) || exit 1
rest=${dir#"$cache"/}
if [[ $rest != "$dir" && -n $rest && $rest != */* && ! -L $cache ]]; then
    find "$dir" -xdev ! -uid "$uid" -exec chown -h "$uid:$gid" {} + || exit 1
fi
[[ -d $home && $(stat -c %u "$home" 2>/dev/null) == "$uid" ]] || home=/tmp
exec runuser -u "$name" -- env HOME="$home" USER="$name" LOGNAME="$name" "$real" "$@"
