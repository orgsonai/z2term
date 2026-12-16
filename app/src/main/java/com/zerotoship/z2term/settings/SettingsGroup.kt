package com.zerotoship.z2term.settings

import androidx.annotation.StringRes
import com.zerotoship.z2term.R

/**
 * 設定ページの項目グループ (アコーディオンの単位)。
 *
 * 設定項目が増えて 1 本の長いリストでは目的の設定に辿り着けなくなったため、関連する
 * セクションをグループに束ね、開閉できるようにした (要望)。**宣言順が画面上の
 * 表示順**で、機能の関連が近いものが隣り合うよう並べ替えてある。
 *
 * [id] は開閉状態の永続化キー ([SettingsGroupStore]) に使う固定文字列。**改名しないこと**
 * (改名するとユーザーの開閉状態が既定へ戻る)。
 *
 * [defaultOpen] は保存が無いとき (初回) の状態。開閉はユーザー操作で永続化されるので
 * 重要度は低く、よく触る「表示」「キーボード」だけ開いておく。
 */
enum class SettingsGroup(
    val id: String,
    @param:StringRes val titleRes: Int,
    @param:StringRes val descriptionRes: Int,
    val defaultOpen: Boolean
) {
    /** 表示言語 (1.2.64 からここ) / テーマ / フォントファミリー / フォントサイズ / スクロールバック行数 */
    DISPLAY(
        "display",
        R.string.settings_group_display,
        R.string.settings_group_display_desc,
        true
    ),

    /**
     * キーボードの大きさ / 独自キーボードスタイル / キーボード位置 (横画面) /
     * 日本語 IME 学習履歴。入力方法の有効化は権限グループ。表示言語は 1.2.64 で表示の群へ移した。
     *
     * 「入力・言語」グループはここへ統合した (要望)。⚠ どれも**打つときの設定**で、
     * キーボードを探した人が別のグループを開き直すことになっていたため。
     * 旧グループの id `"input"` は [SettingsGroupStore] に残るが、参照が無いので無視される。
     */
    KEYBOARD(
        "keyboard",
        R.string.settings_group_keyboard,
        R.string.settings_group_keyboard_desc,
        true
    ),

    /**
     * 電池と通信 (1.2.64・利用者の要望)。省電力モード・バックグラウンド常駐 🔒・画面消灯ロック 🔅・
     * 通信量の上限・プロセス保護。⚠ 省電力モードと通信量の上限は 📜 › サーバー に、プロセス保護は権限の群に、
     * 🔒 🔅 はツールバーの節 (ボタンを隠したときだけ) にあったが、どれもアプリ全体に効くのでここへ集めた。
     * 初めて見る人が見落とさないよう、最初は開いておく。
     */
    POWER(
        "power",
        R.string.settings_group_power,
        R.string.settings_group_power_desc,
        true
    ),

    /** ディストロ / OS データの削除 / 外部ストレージ / 初期コマンド */
    LINUX(
        "linux",
        R.string.settings_group_linux,
        R.string.settings_group_linux_desc,
        false
    ),

    /**
     * GUI (1.1.118・利用者の要望で Linux 環境から独立させた)。直接表示・音・表示倍率と、
     * タッチ操作 (ジェスチャーごとの動き・時間・速さ)。ローカル GUI・VNC・RDP・仮想マシンの
     * どの GUI タブにも効く。⚠ VNC・RDP は Linux を入れていなくても使うので、Linux 環境の中に
     * 置くと探しに来た人が開かない。タッチ操作も別画面ではなくここに直接並べる。
     */
    GUI(
        "gui",
        R.string.settings_group_gui,
        R.string.settings_group_gui_desc,
        false
    ),

    /**
     * Permissions, app lock and notification/event logging. Keep the persisted accordion ID.
     *
     * アプリロック (0.8.421) は 1.1.118 までは独立した見出しだった。GUI を独立させた分、見出しを
     * 増やさないよう、誰が何をできるかの設定としてここへまとめた (利用者の判断)。
     */
    PERMISSIONS(
        "automation",
        R.string.settings_group_automation,
        R.string.settings_group_automation_desc,
        false
    ),

    /**
     * エッジパネルの設定への入口 (0.8.654)。それまでは端のバーからパネルを開き、メニューの外を
     * 長押しするしか入る道が無く、オフのままでは設定を触れなかった (利用者の指摘)。
     *
     * QR ツール (0.8.602・読み取りと作成の入口) も 1.1.118 からここに置く。それまでは独立した
     * 見出しだった (アプリロックと同じく、GUI を独立させた分を減らす・利用者の判断)。どちらも
     * 画面の外から呼ぶ道具の入口。どこからでも呼べる入口は `z2-qr` (タイル・エッジパネル)。
     */
    EDGE_PANEL(
        "edge_panel",
        R.string.settings_group_edge,
        R.string.settings_group_edge_desc,
        false
    ),

    /** 端末リセット / キャッシュ削除 / 設定の初期化 */
    MAINTENANCE(
        "maintenance",
        R.string.settings_group_maintenance,
        R.string.settings_group_maintenance_desc,
        false
    ),

    /** 実験的・開発者向け / 実行エンジン (裏設定。解放時のみ中身が出る) */
    DEVELOPER(
        "developer",
        R.string.settings_group_developer,
        R.string.settings_group_developer_desc,
        false
    ),

    /**
     * 使い方 (Tips) — **画面に出ていない操作**の一覧 (0.8.399)。
     *
     * ⛔ ここに設定は置かない。トグルが混ざると読み物でなくなり、設定を探しに来た人と
     * 使い方を知りたい人の両方が迷う。
     *
     * 既定は閉じた状態。見出しと説明だけ見えていれば「何かある」ことは伝わるので、
     * 毎回開いて設定の上を長くする必要は無い (利用者判断)。
     */
    TIPS(
        "tips",
        R.string.settings_group_tips,
        R.string.settings_group_tips_desc,
        false
    ),

    /** アプリ情報 / OSS ライセンス */
    ABOUT(
        "about",
        R.string.settings_group_about,
        R.string.settings_group_about_desc,
        false
    );

    companion object {
        /** 画面上の表示順 (= 宣言順)。 */
        val ALL: List<SettingsGroup> = entries.toList()
    }
}
