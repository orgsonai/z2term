package com.zerotoship.z2term.proot

/**
 * 1.2.35 までに入れた OS の権限を、root の chroot で 1 回だけ直す (1.2.39・#9)。
 *
 * 1.2.35 までの展開は所有者の権限しか付けず、`/`・`/usr/bin`・`/tmp` まで 700 だった。z2root / z2k の
 * 「一般ユーザー」は本当はアプリの uid なので困らないが、root の chroot では本当に別の uid になり、
 * シェルも起動できない。1.2.36〜1.2.38 で入れた OS も `/tmp` に一般ユーザーが書けない。
 *
 * - 直すのは、グループ・その他の権限が**まったく無い**ものだけ。足すのは読み取りと、フォルダの通過・
 *   もともと実行できるものの実行だけ。setuid・setgid の付いたものは、コマンドの置き場にあるもの
 *   (sudo・su・passwd・ssh-agent など。展開で 4700・2700 になっていた) だけを直す。
 * - 秘密の入るもの ([SECRET_NAMES]) と `/root`・`/home` の中身・`/var` の知らないフォルダは触らない。
 * - 済んだ印は OS の中に置く。1 回しか走らないので、その後に利用者が閉じたものは閉じたまま。
 * - ⚠ 印の有無は root で見る。chroot で作ったファイルはラベルが違い、アプリからは見えないことがある。
 */
internal object OldInstallPermissions {
    /** 済んだ印 (rootfs 直下)。新しく入れる OS には展開の最後に付ける。 */
    const val MARKER = ".z2term-permissions"

    /** 中まで全部直すもの。`usr/local/etc` は設定なので [CONFIG] の方で見る。 */
    private const val PROGRAMS =
        "usr opt bin sbin lib lib64 var/lib/dpkg var/lib/apt var/lib/pacman var/lib/apk var/cache/man var/cache/fontconfig"

    /** コマンドの置き場。 */
    private const val COMMANDS = "usr/bin usr/sbin bin sbin"

    /** 秘密の名前を除いて直すもの。 */
    private const val CONFIG = "etc usr/local/etc"

    /** 入口のフォルダだけ直すもの (中身は見ない)。 */
    private const val ENTRANCES =
        ". home mnt media srv run var var/cache var/lib var/lib/misc var/local var/log var/opt var/spool"

    /** [CONFIG] の中で触らない名前。フォルダなら中身ごと。 */
    val SECRET_NAMES = listOf(
        "*shadow*", "sudoers*", "opasswd", ".pwd.lock", "gnupg", "private", "credstore*", "crontabs",
        "ssh_host_*", "sshd_config*", "polkit-1", "netplan", "system-connections", "wpa_supplicant*", "iwd",
        "wireguard", "openvpn", "ipsec*", "swanctl", "strongswan*", "ppp", "letsencrypt", "crypttab", "cryptsetup-keys.d",
        "auth.conf*", "debian.cnf", "sasl_passwd*", "smbpasswd", "*htpasswd*", "passwd.client", "msmtprc",
        "*.key", "*_key", "key.json", "privkey*", "*.keytab", "*.p12", "*.pfx", "*.kdbx",
        "*secret*", "*credential*", "*token*",
    )

    /** root で、マウントを張る前に走らせる台本。`RFS` に rootfs のパスが入っていること。 */
    fun script(): String = buildString {
        append("(\n")
        append("cd \"\$RFS\" 2>/dev/null && [ ! -e ").append(MARKER).append(" ] || exit 0\n")
        // リンク (`/bin` → `usr/bin` など) はたどらない
        append("real() { R=; for d in \"\$@\"; do [ -d \"\$d\" ] && [ ! -L \"\$d\" ] && R=\"\$R \$d\"; done; [ -n \"\$R\" ]; }\n")
        append("ok=1\n")
        append("real ").append(PROGRAMS).append(" && { find \$R -xdev -path usr/local/etc -prune -o ")
            .append(CLOSED).append(" || ok=; }\n")
        append("real ").append(COMMANDS).append(" && { find \$R -xdev -type f ! -perm /077 -print0")
            .append(CHMOD).append(" || ok=; }\n")
        append("real ").append(CONFIG).append(" && { find \$R -xdev \\( ")
            .append(SECRET_NAMES.joinToString(" -o ") { "-name '$it'" })
            .append(" \\) -prune -o ").append(CLOSED).append(" || ok=; }\n")
        append("real tmp var/tmp && { chmod 1777 \$R || ok=; }\n")
        // 入口は最後。途中で止まったら印が無いので、次の起動でやり直す
        append("real ").append(ENTRANCES).append(" && { chmod go+rx \$R || ok=; }\n")
        append("[ -n \"\$ok\" ] && : > ").append(MARKER).append('\n')
        append(") 2>/dev/null </dev/null\n")
    }

    // ⚠ Android の find の `-exec … +` は、数万件あると「Argument list too long」で途中で止まる (g13 の Arch)。
    // xargs で小分けにする。
    private const val CHMOD = " | xargs -0 -r -n 500 chmod go+rX"
    private const val CLOSED = "\\( -type f -o -type d \\) ! -perm /7077 -print0$CHMOD"
}
