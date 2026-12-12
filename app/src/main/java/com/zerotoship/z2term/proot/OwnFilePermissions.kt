package com.zerotoship.z2term.proot

import android.system.Os
import android.system.OsConstants
import java.io.File

/**
 * z2term が OS の中へ書くファイルとフォルダを、OS の一般ユーザーにも読めるようにする (1.2.38)。
 *
 * アプリのプロセスの umask は 0077 なので、アプリが直接書いたものは 600・700 になる。root の chroot では
 * 一般ユーザーが本当に別の uid になり、`/etc/bash.bashrc` やフォントの設定を読めなかった (#9 の残り)。
 * アプリ全体の umask は変えない (設定や鍵などアプリ自身のファイルまで読める権限になる)。
 *
 * 足すのは読み取り (フォルダは通り抜けも) だけ。書き込みは付けず、今ある権限も外さない。
 */
internal object OwnFilePermissions {
    /** z2term が作る・書き足すもの。秘密の入るものは無い。 */
    private val PATHS = listOf(
        "etc/bash.bashrc", "etc/zsh", "etc/zsh/zshrc", "etc/profile.d",
        "etc/mpv", "etc/mpv/mpv.conf",
        "etc/fonts", "etc/fonts/conf.d", "etc/fonts/conf.d/99-z2term-android-fonts.conf",
        "usr/local/sbin", "usr/local/bin", "usr/local/share",
        "usr/local/share/z2term", "usr/local/share/z2term/macros",
        "usr/local/share/fonts", "usr/local/share/fonts/z2term-android",
    )

    fun apply(rootfs: File) {
        for (path in PATHS) runCatching {
            val file = File(rootfs, path).path
            val st = Os.lstat(file) // リンクはたどらない
            val directory = OsConstants.S_ISDIR(st.st_mode)
            if (!directory && !OsConstants.S_ISREG(st.st_mode)) return@runCatching
            val now = st.st_mode and 0b111_111_111_111
            val want = readableByAll(now, directory)
            if (want != now) Os.chmod(file, want)
        }
    }

    fun readableByAll(mode: Int, directory: Boolean): Int =
        mode or if (directory) 0b000_101_101 else 0b000_100_100
}
