package com.zerotoship.z2term.automation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 取り消せないかもしれない操作の名前 ([UiBridgePolicy.irreversible]、1.2.67)。聞き過ぎより聞き漏らしを避ける。 */
class IrreversibleLabelTest {
    private fun risky(label: String) = UiBridgePolicy.irreversible(label)

    @Test fun catchesSendingPostingBuyingAndDeleting() {
        listOf("送信", "メッセージを送信", "投稿する", "購入手続きへ", "注文を確定する", "お支払い", "削除", "送金する",
            "Send", "Post reply", "Posting…", "Buy now", "Place order", "Pay", "Checkout", "Delete", "Submit",
            "发送", "購買", "보내기", "결제", "Enviar", "Supprimer", "Löschen", "Отправить", "Gönder", "Thanh toán", "Kirim")
            .forEach { assertTrue(it, risky(it)) }
    }

    @Test fun leavesOrdinaryButtonsAlone() {
        listOf("戻る", "検索", "次へ", "OK", "キャンセル", "設定", "ログイン", "Search", "Next", "Back", "Cancel", "Settings",
            "Repost count", "Đăng nhập", "Sign in", "新しいタブで開く")
            .forEach { assertFalse(it, risky(it)) }
    }

    @Test fun looksAtResourceIds() {
        assertTrue(UiBridgePolicy.irreversible(null, id = "com.example:id/send_button"))
        assertTrue(UiBridgePolicy.irreversible(null, id = "com.example:id/btn_delete"))
        assertTrue(UiBridgePolicy.irreversible(null, id = "com.example:id/sendButton"))
        assertFalse(UiBridgePolicy.irreversible(null, id = "com.android.chrome:id/search_box_text"))
        assertFalse(UiBridgePolicy.irreversible(null, null))
    }

    @Test fun selectorsAreCheckedAsTheyAreWritten() {
        assertTrue(risky("text=送信"))
        assertTrue(risky("desc~=Delete"))
        assertTrue(risky("id=com.example:id/post"))
        assertFalse(risky("text=次へ"))
    }

    /** 「OK」「はい」のような確認のボタン (1.2.68)。ほかの名前の一部としては当てない。 */
    @Test fun recognisesBareConfirmButtons() {
        listOf("OK", "ok", "はい", "確認", "確定", "続行", "Yes", "Confirm", "Continue", "确定", "확인", "Aceptar", "Oui", "Да", " OK ")
            .forEach { assertTrue(it, UiBridgePolicy.confirmLike(it)) }
        listOf("OK Google", "確認メールを再送", "キャンセル", "No", "いいえ", "Cancel", "Yesterday", null)
            .forEach { assertFalse(it.toString(), UiBridgePolicy.confirmLike(it)) }
    }
}
