package com.zerotoship.z2term.ui.terminal.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * ユーザー辞書の 1 語を直す・消す ([UserDictStore.rewrite]、1.2.63)。
 * ⚠ 要は「その語だけが変わる」こと。ほかの語・コメント・品詞の列を落とさない。
 */
class UserDictEditTest {
    private fun e(reading: String, word: String) = UserDictStore.Entry(reading, word)

    private val dict = listOf(
        ";; 自分の単語",
        "ぜっと\tZ2Term\tz2term",
        "おるぐ /orgson/オルグ;注釈/",
        "かな\t仮名\t名詞\t注釈",
        "",
    ).joinToString("\n")

    @Test fun changingATableLineKeepsTheOtherColumnsAndLines() {
        val out = UserDictStore.rewrite(dict, e("ぜっと", "Z2Term"), e("ぜっと", "z2term"))!!
        assertEquals(listOf(";; 自分の単語", "ぜっと\tz2term\tz2term", "おるぐ /orgson/オルグ;注釈/", "かな\t仮名\t名詞\t注釈", ""), out.lines())
        val parsed = UserDictStore.parse(out)
        assertEquals(listOf("z2term"), parsed["ぜっと"])
        assertEquals(listOf("orgson", "オルグ"), parsed["おるぐ"])
        assertEquals(listOf("仮名"), parsed["かな"])
    }

    @Test fun changingOneSkkCandidateLeavesTheOthers() {
        val out = UserDictStore.rewrite(dict, e("おるぐ", "orgson"), e("おるぐ", "Orgson"))!!
        assertEquals("おるぐ /Orgson/オルグ;注釈/", out.lines()[2])
        assertEquals(listOf("Orgson", "オルグ"), UserDictStore.parse(out)["おるぐ"])
    }

    @Test fun changingTheReadingOfAnSkkCandidateMovesItToItsOwnLine() {
        val out = UserDictStore.rewrite(dict, e("おるぐ", "オルグ"), e("おるぐそん", "オルグ"))!!
        val parsed = UserDictStore.parse(out)
        assertEquals(listOf("orgson"), parsed["おるぐ"])
        assertEquals(listOf("オルグ"), parsed["おるぐそん"])
        assertEquals(dict.lines().size + 1, out.lines().size)
    }

    @Test fun aWordWithASlashCannotStayInAnSkkLine() {
        val out = UserDictStore.rewrite(dict, e("おるぐ", "orgson"), e("おるぐ", "/usr/orgson"))!!
        assertEquals(listOf("オルグ", "/usr/orgson"), UserDictStore.parse(out)["おるぐ"])
    }

    @Test fun deletingRemovesOnlyThatWord() {
        val out = UserDictStore.rewrite(dict, e("かな", "仮名"), null)!!
        assertEquals(listOf(";; 自分の単語", "ぜっと\tZ2Term\tz2term", "おるぐ /orgson/オルグ;注釈/", ""), out.lines())
        val skk = UserDictStore.rewrite(dict, e("おるぐ", "orgson"), null)!!
        assertEquals("おるぐ /オルグ;注釈/", skk.lines()[2])
        // 最後の候補を消したら行ごと消える。
        val empty = UserDictStore.rewrite(skk, e("おるぐ", "オルグ"), null)!!
        assertNull(UserDictStore.parse(empty)["おるぐ"])
        assertEquals(dict.lines().size - 1, empty.lines().size)
    }

    @Test fun duplicatesAreAllReplaced() {
        val text = "ぜっと\tZ2Term\nぜっと /Z2Term/ぜっとつー/\n"
        val out = UserDictStore.rewrite(text, e("ぜっと", "Z2Term"), e("ぜっと", "Z2"))!!
        assertEquals(listOf("Z2", "ぜっとつー"), UserDictStore.parse(out)["ぜっと"])
    }

    @Test fun aMissingWordChangesNothing() {
        assertNull(UserDictStore.rewrite(dict, e("ぜっと", "Z3"), e("ぜっと", "Z4")))
        assertNull(UserDictStore.rewrite(dict, e("ない", "無い"), null))
    }
}
