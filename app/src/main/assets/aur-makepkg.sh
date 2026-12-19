#!/usr/bin/bash
# z2term-aur-makepkg
# yay passes this file as --makepkg and --gpg (under the name z2term-aur-gpg). Its own
# switch to SUDO_USER is lost before the child starts, so the switch is made here.
# Keys must land in the same keyring that makepkg checks. Unprivileged callers run as is.
case ${0##*/} in
    *gpg) real=/usr/bin/gpg ;;
    *) real=/usr/bin/makepkg ;;
esac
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
if [[ $real == */makepkg && $rest != "$dir" && -n $rest && $rest != */* && ! -L $cache ]]; then
    find "$dir" -xdev ! -uid "$uid" -exec chown -h "$uid:$gid" {} + || exit 1
fi
# Owners are not checked: z2term shows every file as owned by root.
[[ -n $home && -d $home ]] || home=/tmp
exec runuser -u "$name" -- env HOME="$home" USER="$name" LOGNAME="$name" "$real" "$@"
