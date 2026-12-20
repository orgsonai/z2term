package com.zerotoship.z2term.proot

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * z2term が rootfs に置く台本は、Arch で足りない道具を入れるとき部分的な更新をしないこと (1.2.118)。
 *
 * `pacman -Sy <pkg>` や `pacman -Syy && pacman -S <pkg>` は一覧だけ新しくして、入れたものだけを最新にする。
 * 古いままのライブラリと食い違って OS ごと動かなくなることがあり、Arch が公式に禁じている。
 * 1.2.117 までは GUI 一式・音声・adb・スキャナー・dropbear の導入がこの形だった。
 * 入れるときは `pacman -Syu --needed <pkg>` (一覧を新しくして全体も更新する) にする。
 */
class NoPartialUpgradeTest {

    private val sources = listOf(File("src/main/java"), File("src/main/assets"))
        .flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "sh", "py", "") }.toList() }

    // -S の後に y が付き u が付かない形 (-Sy・-Syy・-Syw など)。-Syu・-Syyu・-Syuw は許す。
    private val partial = Regex("""pacman\s+-S(?=[a-zA-Z]*y)(?![a-zA-Z]*u)[a-zA-Z]+\b""")

    @Test
    fun sourcesAreFound() {
        assertTrue("台本のソースが見つからない (テストの作業ディレクトリが app/ でない)", sources.size > 50)
    }

    @Test
    fun scriptsDoNotDoPartialUpgrades() {
        val found = sources.flatMap { file ->
            file.readLines().mapIndexedNotNull { i, line ->
                if (partial.containsMatchIn(line)) "${file.path}:${i + 1}: ${line.trim()}" else null
            }
        }
        assertTrue("部分的な更新 (pacman -Sy) が残っている:\n" + found.joinToString("\n"), found.isEmpty())
    }
}
