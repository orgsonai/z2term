package com.zerotoship.z2term.ui.terminal.keyboard

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * 後から入れる辞書 ([MozcDict]・1.2.13) の読み方と、評価セットでの正解数。
 *
 * 辞書のファイルはリポジトリに無い (APK に入れないため)。`scripts/build-mozc-dict.sh` で作った zip の
 * `kkc_mozc.dic` を環境変数 `Z2_MOZC_DIC` で渡したときだけ走る。
 *   Z2_MOZC_DIC=/path/to/kkc_mozc.dic ./gradlew :app:testDebugUnitTest --tests '*MozcDictEvalTest*'
 */
class MozcDictEvalTest {

    /** 同じ JVM で流れるほかのテストのために、同梱の辞書へ戻す。 */
    @After
    fun restoreBundled() {
        if (!KkcConverter.usingMozc) return
        File(locate("src/main/assets/kkc_matrix.bin")).inputStream().use { ms ->
            File(locate("src/main/assets/kkc_lex.tsv")).bufferedReader(Charsets.UTF_8).use { lr ->
                KkcConverter.loadFromStreams(ms, lr)
            }
        }
    }

    private fun dicOrSkip(): File {
        val path = System.getenv("Z2_MOZC_DIC")
        assumeTrue("Z2_MOZC_DIC が無いので飛ばす", path != null && File(path).isFile)
        return File(path!!)
    }

    @Test
    fun looksUpWordsAndConverts() {
        KkcConverter.loadMozcFile(dicOrSkip())
        assertTrue(KkcConverter.usingMozc)
        // 2 分探索で引けること (先頭・途中・無い読み)。
        assertTrue("会う" in KkcConverter.wordsFor("あう", 50))
        assertTrue("東京" in KkcConverter.wordsFor("とうきょう", 50))
        assertTrue(KkcConverter.wordsFor("ゔゔゔゔゔ").isEmpty())
        assertEquals("今日はいい天気ですね", KkcConverter.convert("きょうはいいてんきですね"))
    }

    @Test
    fun evaluate() {
        KkcConverter.loadMozcFile(dicOrSkip())
        val prev = KkcConverter.reranker
        KkcConverter.reranker = KkcConverter.IdentityReranker
        try {
            val cases = File(locate("src/test/resources/kkc_eval.tsv")).readLines()
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .map { it.split('\t') }.filter { it.size >= 2 }
            val top1 = cases.count { KkcConverter.nbest(it[0], 1).firstOrNull()?.surface == it[1] }
            println("Mozc TOP1 (no rerank): $top1 / ${cases.size}")
            // IPADIC (補正なし) は 57 文。Mozc は試作で 104 文だった。
            assertTrue("Mozc TOP1 $top1", top1 >= 100)
        } finally {
            KkcConverter.reranker = prev
        }
    }

    private fun locate(rel: String): String {
        for (base in listOf(".", "app", "../app")) {
            val f = File(base, rel)
            if (f.exists()) return f.path
        }
        error("not found: $rel")
    }
}
