package com.zerotoship.z2term.proot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * `z2-macro` が**端末のコピーと同梱版の食い違いに気付かせるか**を実際の `sh` で確かめる (0.8.332)。
 *
 * 1.2.175 から `install` / `update` は入っているコピーを同梱版にそろえる。書き換えたもの
 * (と見分けられないもの) は**控えを取ってから**置き換え、控えの場所を出す。固定したものには触らない。
 * 止めて `-f` を求める形では、`-f` が自分の分を黙って消して戻せないことが不安の元だった。
 *
 * ⚠ **どちらが新しいかは分からない**。端末側の方が進んでいる例 (アプリへ取り込んでいない
 * 拡張) が実在するので、`list` で「要更新」と決めつけないことは変えない。
 */
class Z2MacroScriptTest {

    private val sh = listOf("/bin/sh", "/usr/bin/sh").firstOrNull { File(it).canExecute() }

    /**
     * 同梱サンプルの置き場は本番では `/usr/local/share/z2term/macros` 固定なので、
     * テストでは生成物の `SRC=` 行だけを差し替えて走らせる (本番へテスト用の抜け道を作らない)。
     */
    private fun scriptFor(src: File, lang: String = "ja"): String {
        val body = z2MacroScript(lang)
        val line = body.lines().first { it.startsWith("SRC=") }
        return body.replace(line, "SRC=${src.absolutePath}")
    }

    private fun run(src: File, home: File, vararg args: String): Pair<Int, String> {
        val f = File.createTempFile("z2macro", ".sh").apply { writeText(scriptFor(src)) }
        try {
            val pb = ProcessBuilder(listOf(sh!!, f.absolutePath) + args).redirectErrorStream(true)
            pb.environment()["HOME"] = home.absolutePath
            val p = pb.start()
            val out = p.inputStream.bufferedReader().readText()
            return p.waitFor() to out
        } finally {
            f.delete()
        }
    }

    /** 同梱サンプル 1 本だけの置き場と、空のホームを用意する。 */
    private fun fixture(bundled: String): Pair<File, File> {
        val src = File.createTempFile("z2macro-src", "").apply { delete(); mkdirs() }
        File(src, "demo.sh").writeText("#!/bin/sh\n# demo.sh — 見本\necho $bundled\n")
        val home = File.createTempFile("z2macro-home", "").apply { delete(); mkdirs() }
        return src to home
    }

    @Test
    fun listShowsWhetherTheCopyIsCurrent() {
        assumeTrue("sh が無い環境なのでスキップ", sh != null)
        val (src, home) = fixture("new")
        try {
            val (_, notInstalled) = run(src, home, "list")
            assertTrue("未導入と出ていない: $notInstalled", notInstalled.contains("未導入"))

            run(src, home, "install", "demo.sh")
            val (_, installed) = run(src, home, "list")
            assertTrue("「同じ」と出ていない: $installed", installed.contains("同じ"))

            // 端末のコピーだけ書き換える (同梱版が直った場合も、自分で足した場合も同じ見え方)。
            File(home, ".z2term/macros/demo.sh").writeText("#!/bin/sh\n# demo.sh — 見本\necho old\n")
            // 入れたときの同梱版 (元) が残っているので、書き換えたと分かる (1.0.198)。
            val (_, edited) = run(src, home, "list")
            assertTrue("書き換え済と出ていない: $edited", edited.contains("書き換え済"))
            // 元が無い (1.0.197 までに入れた) コピーは見分けられないので「差分あり」のまま。
            File(home, ".z2term/macros/.bundled").deleteRecursively()
            val (_, differs) = run(src, home, "list")
            assertTrue("差分ありと出ていない: $differs", differs.contains("差分あり"))
            // ⚠ 「要更新」と書かない。どちらが新しいかは分からない (端末側の方が進んでいる例が実在する)。
            assertTrue("どちらが新しいか断定している: $differs", !differs.contains("要更新"))

            // ⚠ 状態が違っても**説明の開始位置が揃う**こと。printf の %-Ns はバイトで数えるので、
            // 全角の状態語をそのまま流すと 2 桁ずれる (0.8.333 で実機の出力を見て気付いた)。
            val both = (run(src, home, "list").second + notInstalled).lines().filter { it.contains("demo.sh —") }
            // ⚠ 文字数ではなく**見た目の桁**で比べる (全角 1 文字 = 2 桁)。文字数で比べると、
            // 正しく揃っている出力を「ずれている」と誤判定する。
            val cols = both.map { line ->
                line.take(line.indexOf("demo.sh —", 1)).sumOf { if (it.code < 0x80) 1 else 2 }
            }.toSet()
            assertEquals("状態によって説明の開始位置がずれている: $both", 1, cols.size)
        } finally {
            src.deleteRecursively(); home.deleteRecursively()
        }
    }

    @Test
    fun installReplacesAnEditedCopyAfterBackingItUp() {
        assumeTrue("sh が無い環境なのでスキップ", sh != null)
        val (src, home) = fixture("new")
        val copy = File(home, ".z2term/macros/demo.sh")
        val backups = File(home, ".z2term/macros/.backup")
        try {
            run(src, home, "install", "demo.sh")

            // 同じ中身なら「同じ」と言うだけ。控えも作らない。
            val (_, same) = run(src, home, "install", "demo.sh")
            assertTrue("同じだと言っていない: $same", same.contains("同じ内容がすでに入っています"))
            assertTrue("同じなのに控えを作った", !backups.exists())

            // 書き換えたコピーは控えを取ってから置き換え、控えの場所と残し方を出す。
            copy.writeText("#!/bin/sh\n# demo.sh — 見本\necho mine\n")
            val (_, replaced) = run(src, home, "install", "demo.sh")
            assertTrue("置き換えていない: $replaced", copy.readText().contains("echo new"))
            assertTrue("置き換えたと言っていない: $replaced", replaced.contains("控えに残して、同梱版に置き換えました"))
            val kept = backups.listFiles().orEmpty().filter { it.name.startsWith("demo.sh.") }
            assertEquals("控えが 1 つではない: $kept", 1, kept.size)
            assertTrue("控えが元の中身ではない", kept[0].readText().contains("echo mine"))
            assertTrue("控えの場所が出ていない: $replaced", replaced.contains(kept[0].absolutePath))
            assertTrue("残し方が出ていない: $replaced", replaced.contains("z2-macro hold demo"))

            // 控えはマクロごとに新しい 5 個まで。
            repeat(7) { i ->
                copy.appendText("# $i\n")
                run(src, home, "install", "demo.sh")
            }
            val all = backups.listFiles().orEmpty().filter { it.name.startsWith("demo.sh.") }
            assertEquals("控えが 5 個に収まっていない: $all", 5, all.size)
            assertTrue("新しい控えが残っていない", all.any { it.readText().contains("# 6") })

            // 古い案内の -f を打っても同じ動き (控えを取る)。
            copy.appendText("# f\n")
            val (_, forced) = run(src, home, "install", "-f", "demo.sh")
            assertTrue("-f で控えの場所が出ていない: $forced", forced.contains(".backup/demo.sh."))
        } finally {
            src.deleteRecursively(); home.deleteRecursively()
        }
    }

    /**
     * `remove` は**同梱版と同じコピーだけ**を黙って消す (1.0.6)。違うコピーは自分で書き換えた分かも
     * しれず、消すと戻せないので止める。同梱に無い名前 (= 自分で書いたマクロ) には触らない。
     */
    @Test
    fun removeKeepsACopyYouEdited() {
        assumeTrue("sh が無い環境なのでスキップ", sh != null)
        val (src, home) = fixture("new")
        val copy = File(home, ".z2term/macros/demo.sh")
        val own = File(home, ".z2term/macros/mine.sh")
        try {
            val (_, absent) = run(src, home, "remove", "demo")
            assertTrue("入っていないと言っていない: $absent", absent.contains("入っていません"))

            run(src, home, "install", "demo")
            own.writeText("#!/bin/sh\necho mine\n")
            val (_, unknown) = run(src, home, "remove", "mine")
            assertTrue("自分で書いたマクロを消している: $unknown", own.exists())

            copy.writeText("#!/bin/sh\n# demo.sh — 見本\necho edited\n")
            val (_, differs) = run(src, home, "remove", "demo")
            assertTrue("書き換えたコピーを消している: $differs", copy.exists())
            assertTrue("消す手段が出ていない: $differs", differs.contains("z2-macro remove -f demo.sh"))
            assertTrue(
                "diff より先に -f を勧めている: $differs",
                differs.indexOf("z2-macro diff") < differs.indexOf("z2-macro remove -f")
            )

            run(src, home, "remove", "-f", "demo")
            assertTrue("-f でも消えていない", !copy.exists())

            run(src, home, "install", "demo")
            val (_, removed) = run(src, home, "remove", "demo")
            assertTrue("同じコピーが消えていない: $removed", !copy.exists())
            assertTrue("消したと言っていない: $removed", removed.contains("消しました"))
        } finally {
            src.deleteRecursively(); home.deleteRecursively()
        }
    }

    /** `diff` は「どちらが自分の側か」が要る。左 (`<`) が端末のコピー。 */
    @Test
    fun diffShowsYourCopyOnTheLeft() {
        assumeTrue("sh が無い環境なのでスキップ", sh != null)
        assumeTrue("diff が無い環境なのでスキップ", File("/usr/bin/diff").canExecute())
        val (src, home) = fixture("new")
        try {
            run(src, home, "install", "demo.sh")
            File(home, ".z2term/macros/demo.sh").writeText("#!/bin/sh\n# demo.sh — 見本\necho old\n")
            val (code, out) = run(src, home, "diff", "demo.sh")
            assertEquals("違いがあるのに 0 で終わっている:\n$out", 1, code)
            assertTrue("端末のコピーが左に出ていない:\n$out", out.contains("< echo old"))
            assertTrue("同梱版が右に出ていない:\n$out", out.contains("> echo new"))
        } finally {
            src.deleteRecursively(); home.deleteRecursively()
        }
    }

    /** `--help` は間違いではないので標準出力へ出して 0 で終わる (usage は stderr + 1)。 */
    @Test
    fun helpExitsZero() {
        assumeTrue("sh が無い環境なのでスキップ", sh != null)
        val (src, home) = fixture("new")
        try {
            val (code, out) = run(src, home, "--help")
            assertEquals("--help が 0 で終わらない:\n$out", 0, code)
            assertTrue("使い方が出ていない:\n$out", out.contains("diff <名前>"))
        } finally {
            src.deleteRecursively(); home.deleteRecursively()
        }
    }

    /**
     * `update` は入れたコピーを同梱版にそろえる (1.0.198・1.2.175)。書き換えたものは控えを取ってから
     * 置き換える。`hold` で固定したものには触らない。違うのが言語だけなら更新にしない。
     */
    @Test
    fun updateBacksUpEditedCopiesAndSkipsHeldOnes() {
        assumeTrue("sh が無い環境なのでスキップ", sh != null)
        val src = File.createTempFile("z2macro-src", "").apply { delete(); mkdirs() }
        val home = File.createTempFile("z2macro-home", "").apply { delete(); mkdirs() }
        val macros = File(home, ".z2term/macros")
        fun bundle(v: String, ids: String, d: String = "# d\necho v1\n") {
            for (n in listOf("a", "b", "c")) File(src, "$n.sh").writeText("#!/bin/sh\n# $n\necho $v\n")
            File(src, "d.sh").writeText("#!/bin/sh\n$d")
            File(src, ".ids").writeText(listOf("a", "b", "c", "d").joinToString("") { "$it.sh ${if (it == "d") "d1" else ids}\n" })
        }
        try {
            bundle("v1", "id1")
            run(src, home, "install", "a", "b", "c", "d")
            File(macros, "b.sh").appendText("# mine\n")
            val (_, held) = run(src, home, "hold", "c")
            assertTrue("固定したと言っていない: $held", held.contains("固定しました"))

            bundle("v2", "id2", d = "# d (別の言語)\necho v1\n")
            val (_, list) = run(src, home, "list")
            assertTrue("更新ありと出ていない: $list", list.lines().any { it.startsWith("a.sh") && it.contains("更新あり") })
            assertTrue("固定と出ていない: $list", list.lines().any { it.startsWith("c.sh") && it.contains("固定") })
            assertTrue("言語だけの違いを更新扱いしている: $list", list.lines().any { it.startsWith("d.sh") && it.contains("同じ") })

            val (_, out) = run(src, home, "update")
            assertTrue("a が更新されていない: $out", File(macros, "a.sh").readText().contains("v2"))
            assertTrue("書き換えた b が置き換わっていない", File(macros, "b.sh").readText().contains("v2"))
            val kept = File(macros, ".backup").listFiles().orEmpty().filter { it.name.startsWith("b.sh.") }
            assertTrue("書き換えた b の控えが無い: $kept", kept.size == 1 && kept[0].readText().contains("# mine"))
            assertTrue("固定した c を上書きした", File(macros, "c.sh").readText().contains("v1"))
            assertTrue("言語だけ違う d を書き換えた", File(macros, "d.sh").readText().contains("# d\n"))
            assertTrue("書き換えた b の控えの場所が出ていない: $out", out.contains(kept[0].absolutePath))

            val (_, again) = run(src, home, "update", "a")
            assertTrue("更新するものが無いと言っていない: $again", again.contains("更新するものはありません"))

            run(src, home, "unhold", "c")
            run(src, home, "update")
            assertTrue("固定をやめた c が更新されていない", File(macros, "c.sh").readText().contains("v2"))
        } finally {
            src.deleteRecursively(); home.deleteRecursively()
        }
    }
}
