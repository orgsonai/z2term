package com.zerotoship.z2term.ui.terminal.keyboard

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStream
import java.nio.ByteOrder

/**
 * かな漢字「文」変換エンジン (コスト最小経路 = Viterbi)。
 *
 * 旧来の「SKK 辞書を最長一致で食べる」方式は、辞書に稀語・姓 (きょうの→京野 等) が在ると
 * それを丸ごと拾ってゴミ変換になっていた。本エンジンは **IPADIC (MeCab) の単語コスト + 品詞
 * 接続コスト行列**で、読み全体を「最尤の単語列」に一発変換する (実 IME と同じ原理)。
 *
 * アセット:
 *  - `kkc_lex.tsv`    : `読み(ひらがな)\t表層\t左文脈ID\t右文脈ID\t単語コスト` を読み順ソート。
 *                       IPADIC 2.7.0 由来 (固有名詞/地名/組織は除いて軽量化)。
 *  - `kkc_freq.tsv`   : 頻度補正。`読み\t表層\t左文脈ID\t足すコスト`。同じ読み・同じ品詞の語のうち、
 *                       実際の文章で少ないほうを後ろへ回す (1.0.135)。無くても動く。
 *                       作り方と決め方は `scripts/build-kkc-freq.sh` / `scripts/build_kkc_freq.py`。
 *  - `kkc_names.tsv`  : 文の中で使う地名・人名。形は `kkc_lex.tsv` と同じ。IPADIC の固有名詞のうち、
 *                       実際の文章によく出るものだけ (1.0.136)。無くても動く。作り方は同上。
 *  - `kkc_matrix.bin` : 接続コスト行列。先頭に uint16 lsize, rsize (LE)、続けて int16 × lsize*rsize。
 *                       接続コスト(左ノードの右ID lr, 右ノードの左ID rl) = matrix[lr + rl*lsize]。
 *
 * 文節 ([bunsetsu]) は「内容語 + 後続のひらがな(助詞/助動詞)」でまとめ、ブロックごと変換 UI に使う。
 *
 * ⭐ **後から入れる辞書 (1.2.13)**: 設定で「日本語変換の精度を上げる」を入れた人だけ、語と接続コストを
 * Mozc の辞書 ([MozcDict]・約 128 万語) に替える。APK の大きさを変えないためダウンロード式。
 * 入っていればそちらだけを読み、IPADIC 一式 (`kkc_lex.tsv` 等) は読まない (メモリを二重に使わない)。
 * ⚠ IPADIC 用の補正 (頻度補正・地名・カタカナ化の抑止などの読み込み時ペナルティ) は Mozc には掛けない —
 * 文脈 ID が別物で、評価セットでも掛けて正解数が変わらなかった (Mozc のコストは最初から変換用)。
 * 共起・補完・次の語・学習は表層だけで引くので、どちらの辞書でも同じに効く。
 */
object KkcConverter {

    /** 1 語彙エントリ。surface=表層, lc/rc=左右文脈ID, cost=単語生起コスト。 */
    internal class Entry(val surface: String, val lc: Int, val rc: Int, val cost: Int)

    /** 語と接続コストの引き先。同梱の IPADIC ([MapDict]) か、後から入れた Mozc ([MozcDict.Mapped])。 */
    internal interface Dict {
        /** 読みに完全一致する語。無ければ null。 */
        fun lookup(reading: String): List<Entry>?
        /** 接続コスト。左ノードの右文脈 [leftRc] → 右ノードの左文脈 [rightLc]。 */
        fun conn(leftRc: Int, rightLc: Int): Int
        /** Mozc の辞書なら true (設定画面の表示用)。 */
        val isMozc: Boolean
    }

    /** 同梱の IPADIC。読み込み時の補正を済ませた表をメモリに持つ。 */
    private class MapDict(
        private val lex: Map<String, List<Entry>>,
        private val matrix: ShortArray,
        private val lsize: Int,
    ) : Dict {
        override fun lookup(reading: String): List<Entry>? = lex[reading]
        override fun conn(leftRc: Int, rightLc: Int): Int {
            if (matrix.isEmpty()) return 0
            val idx = leftRc + rightLc * lsize
            return if (idx in matrix.indices) matrix[idx].toInt() else 0
        }
        override val isMozc: Boolean get() = false
    }

    /** 今使っている辞書。差し替えは丸ごと 1 回の代入で行う (変換の途中で語と行列が食い違わないように)。 */
    @Volatile private var dict: Dict? = null

    val loaded: Boolean get() = dict != null

    /** 後から入れた Mozc の辞書で変換しているか。 */
    val usingMozc: Boolean get() = dict?.isMozc == true

    private val loadLock = Any()
    @Volatile private var auxLoaded = false

    /** 未知かな (辞書に無い読み) 1 文字を残すときのコスト。実語より十分高くしておく。 */
    private const val UNK_COST = 17000

    /**
     * 辞書に無い**学習ブロック** (利用者が実際に確定した読みの塊) を合成ノードとして
     * ラティスへ入れるときの基準コスト。ここから学習ボーナスを引いた値がノードコストになる。
     *
     * ⚠ **[UNK_COST] を基準にしてはいけない** (0.8.493 で修正)。以前は
     * `UNK_COST - bonus` で組んでいたため、ボーナスが上限 (8500) でもノードコストが 8500 残り、
     * 辞書がその区間を安く分割できるケース (実測: 総コスト 6000 台) には**何度確定しても
     * 永久に勝てなかった**。「同じ塊を毎回手で区切り直さないといけない」の直接の原因がこれ。
     *
     * 学習ブロックは「利用者がその区切りでその表層を選んだ」という実績そのものなので、
     * 未知語の推定コスト (UNK) ではなく**辞書の一般語と同程度**から始めて、使うほど下がる。
     *   count=1 (bonus 3000〜4000) → 6000〜5000  … 1 度確定すれば次から効く
     *   count=2 (bonus 4500) → 4500
     *   count>=3 → 下限 [LEARNED_BLOCK_MIN_COST]
     */
    private const val LEARNED_BLOCK_COST = 9000

    /**
     * 学習ブロック合成ノードのコスト**下限**。
     *
     * ⚠ **これ以上安くしてはいけない** (実測で決めた値)。合成ノードは lc=rc=0 の
     * BOS/EOS 文脈近似なので、**どこへでも安く繋がってしまう**。コストを下げすぎると、
     * 学習した塊がその読みを部分文字列として含む**別の語の途中**にまで割り込み、
     * 辞書が正しく 1 語で変換していた読みを壊す (実測: 4 文字の塊を 1 つ学習しただけで、
     * その塊を先頭に含む別語が軒並み崩れた)。
     *
     * 実測した安全域は「実効コスト 4000〜6000」。4000 未満は割り込み、7000 以上だと
     * 学習が効かない。使い込んでも 4000 で頭打ちにして、**誤変換を増やさない範囲で最強**に
     * 張り付かせる。
     */
    private const val LEARNED_BLOCK_MIN_COST = 4000

    /**
     * 「読みを単純にカタカナへ写しただけの表層」(surface == カタカナ(reading)) に課す生起コスト
     * ペナルティ (Phase 3, G4 カタカナ化抑止)。
     *
     * IPADIC は擬音語/記号的名詞にカタカナ表層を低コストで持つため (例 ほん→ホン 3692 < 本 5947)、
     * そのままだと一般のかな漢字変換で過剰にカタカナ化する。対応する漢字/かな語があればそちらに
     * 負けるだけのペナルティを足す。
     *
     * ただし読みに長音符「ー」を含むものは正当な外来語 (コーヒー/データ/メール) なので除外する。
     * ネイティブ語の読みに「ー」は出ないため、これで外来語のカタカナ表記を壊さずに済む。
     */
    private const val KATAKANA_DUP_PENALTY = 4000

    /**
     * 「平仮名で書くのが普通なのに漢字が勝つ」和語に課す生起コストペナルティ。
     *
     * 補助動詞 (ある・いる・なる・する・くださる・いただく) や形式名詞 (こと・もの・ところ・
     * ため・ほど) は現代表記でほぼ平仮名で書くが、IPADIC は漢字表層 (在り / 居る / 下さい /
     * 事 / 物 …) を平仮名表層より低コストで持つため、平仮名で打っても漢字が勝つ
     * (例: もんだいありません → 問題在りません, してください → して下さい)。
     * 該当「読み → 漢字」だけにペナルティを足し、平仮名表層が勝つようにする。漢字側は候補一覧の
     * 下位に残るので、本当に漢字で書きたい時は選べる (選べば学習で昇格)。
     */
    private const val KANA_PREFERRED_PENALTY = 4000

    /**
     * ペナルティ対象の「読み → その読みで抑制したい漢字 (表層の先頭字)」。
     *
     * 読みで厳密に絞ることで、同じ漢字でも別語・別読み (有名=ゆう / 入れ=いれ→入 / 鳴る=なる→鳴 /
     * 仕事=しごと / 時間=じかん …) を巻き込まない。表層の先頭字が対応集合に在るときだけ加点する。
     */
    /**
     * 「1 モーラの平仮名読みに、記号 (＆ ２ ５ ｔｈｅ …) の表層が低コストで付く」IPADIC 由来の
     * 異常エントリに課すペナルティ。
     *
     * IPADIC は意味的な当て字 (＆=「と」= and、２=「に」、５=「ご」…) を素の平仮名表層より
     * 低コストで持つため、そのままだと「と」を打っただけで最優先候補が「＆」になる
     * (読み「と」: ＆ 3177 < と 5381)。端末 IME では 1 文字助詞をそのまま打ちたい場面が
     * 圧倒的に多いので、素の平仮名/漢字に必ず負けるだけの下駄を履かせて最下位へ落とす
     * (候補一覧には残るので、本当に記号が欲しければ選べる)。
     */
    private const val SYMBOL_READING_PENALTY = 10000

    /**
     * 「ふつうの語があるのに、変わった書き方のほうが安い」IPADIC 由来のエントリに課すペナルティ
     * (1.0.134)。対象は 2 文字以上の読みで、**同じ読みにふつうの語 (漢字・かな・全部カタカナ) が
     * 在るときだけ**。
     *
     *  - **記号だけの表層**: かける→× (-279)・あんど→＆・あっと→＠・いち→１。記号は負のコストまで
     *    あるので、0 未満を 0 に切り上げてから [SYMBOL_READING_PENALTY] を足す。
     *  - **カタカナとひらがなが混ざる表層**: する→スる・あがる→アガる・えらい→エラい・かえっ→カエっ。
     *    こちらは [MIXED_SCRIPT_PENALTY] を足す。
     *  - **漢字 + カタカナ 1 字で終わる表層**: かく→斯ク・ほうそ→訪ソ。同じく [MIXED_SCRIPT_PENALTY]。
     *
     * ⚠ **ふつうの語が無い読みには手を出さない**。あるふぁ→α・あいでぃー→ＩＤ のように記号が
     * 唯一の答えの読みや、ださい→ダサい のようにその書き方しか無い語を沈めないため。
     * ⚠ 読みに長音符「ー」を含むもの (外来語) は混ざりの判定から外す ([KATAKANA_DUP_PENALTY] と同じ)。
     * 候補一覧には残るので、欲しいときは選べる (選べば学習で上がる)。
     *
     * 下げ幅 4000 は実測で決めた値: 評価セットで正解が 3 文増え、壊れた文は 0。6000 にすると
     * さぼる→サボる が さぼる に負ける。
     */
    private const val MIXED_SCRIPT_PENALTY = 4000

    private enum class OddKind { NONE, SYMBOL, MIXED }

    private fun isKata(c: Char): Boolean = c in 'ァ'..'ヶ'
    private fun isPlainHira(c: Char): Boolean = c in 'ぁ'..'ゖ'
    private fun isKanji(c: Char): Boolean =
        c.code in 0x4E00..0x9FFF || c.code in 0x3400..0x4DBF || c == '々'

    /** [MIXED_SCRIPT_PENALTY] の説明にある「変わった書き方」の種類。 */
    private fun oddKind(reading: String, surface: String): OddKind {
        if (surface.isEmpty()) return OddKind.NONE
        if (isSymbolSurface(surface)) return OddKind.SYMBOL
        if ('ー' in reading) return OddKind.NONE
        val hasKata = surface.any(::isKata)
        val hasKanji = surface.any(::isKanji)
        if (hasKata && !hasKanji && surface.any(::isPlainHira)) return OddKind.MIXED
        val n = surface.length
        if (n >= 2 && isKata(surface[n - 1]) && isKanji(surface[n - 2])) return OddKind.MIXED
        return OddKind.NONE
    }

    /** 表層が「仮名でも漢字でもない」= 記号 (全角英数含む) だけで構成されているか。 */
    private fun isSymbolSurface(surface: String): Boolean =
        surface.isNotEmpty() && surface.none { isHira(it) || isKanjiOrKata(it) }

    private val KANA_PREFERRED: Map<String, Set<Char>> = run {
        val aru = setOf('在', '有', '或')
        val iru = setOf('居')
        val naru = setOf('成')
        val suru = setOf('為')
        val kudasaru = setOf('下')
        val itadaku = setOf('頂')
        mapOf(
            // 存在動詞 ある
            "ある" to aru, "あり" to aru, "あら" to aru, "あろ" to aru, "あれ" to aru, "あっ" to aru,
            // 補助動詞 いる
            "いる" to iru, "いれ" to iru, "いろ" to iru, "いよ" to iru, "いた" to iru,
            // 補助動詞 なる (〜になる)
            "なる" to naru, "なり" to naru, "なら" to naru, "なれ" to naru, "なろ" to naru, "なっ" to naru,
            // 補助動詞 する (為る)
            "する" to suru, "すれ" to suru, "せよ" to suru,
            // 補助動詞 くださる / ください (〜してください)
            "ください" to kudasaru, "くださる" to kudasaru, "くださり" to kudasaru,
            "くださっ" to kudasaru, "くださら" to kudasaru, "くだされ" to kudasaru,
            // 補助動詞 いただく
            "いただく" to itadaku, "いただき" to itadaku, "いただい" to itadaku,
            "いただけ" to itadaku, "いただか" to itadaku, "いただこ" to itadaku,
            // 形式名詞
            "こと" to setOf('事'),
            "もの" to setOf('物', '者'),
            "ところ" to setOf('所'),
            "ため" to setOf('為'),
            "ほど" to setOf('程'),
        )
    }

    /** Phase 4 共起 (コロケーション) 集合。`kkc_colloc.bloom` から読込。未配置なら null。 */
    @Volatile var collocationFilter: ExistenceFilter? = null
        private set

    suspend fun ensureLoaded(context: Context) {
        if (loaded && auxLoaded) return
        withContext(Dispatchers.IO) {
            synchronized(loadLock) {
                if (dict == null) dict = MozcDict.open(context) ?: loadBundled(context)
                if (!auxLoaded) { loadAux(context); auxLoaded = true }
            }
        }
    }

    /**
     * 辞書を選び直す (後から入れる辞書を入れた・消した直後)。読み終えてから 1 回で差し替えるので、
     * 読んでいる間も変換は前の辞書で動き続ける。
     */
    suspend fun reloadDictionary(context: Context) {
        withContext(Dispatchers.IO) {
            synchronized(loadLock) {
                dict = MozcDict.open(context) ?: (dict?.takeIf { !it.isMozc } ?: loadBundled(context))
            }
        }
    }

    /** 後から入れる辞書のファイルを直接開いて使う (JVM ユニットテスト用)。 */
    internal fun loadMozcFile(file: java.io.File) {
        dict = MozcDict.Mapped.open(file)
    }

    /** 同梱の IPADIC 一式を読む。 */
    private fun loadBundled(context: Context): Dict {
        // 頻度補正は無くても動く (古い APK の資産構成や、取り出し損ねでも変換は止めない)。
        val freq = runCatching { context.assets.open("kkc_freq.tsv").bufferedReader(Charsets.UTF_8) }.getOrNull()
        val names = runCatching { context.assets.open("kkc_names.tsv").bufferedReader(Charsets.UTF_8) }.getOrNull()
        try {
            context.assets.open("kkc_matrix.bin").use { ms ->
                context.assets.open("kkc_lex.tsv").bufferedReader(Charsets.UTF_8).use { lr ->
                    return buildBundled(ms, lr, freq, names)
                }
            }
        } finally {
            runCatching { freq?.close() }
            runCatching { names?.close() }
        }
    }

    /** 辞書によらない表 (共起・補完・次の語)。1 回だけ読む。 */
    private fun loadAux(context: Context) {
        run {
            runCatching {
                context.assets.open("kkc_colloc.bloom").use { collocationFilter = ExistenceFilter.load(it) }
            }
            // 補完用の「よく使われる語」の表。変換の辞書と一緒に読む (読み込む場所を増やさない)。
            runCatching {
                context.assets.open("kkc_predict.tsv").bufferedReader(Charsets.UTF_8).use { PredictionDict.loadFrom(it) }
            }
            // 確定した語の次に出す語の表。
            runCatching {
                context.assets.open("kkc_next.tsv").bufferedReader(Charsets.UTF_8).use { NextWordDict.loadFrom(it) }
            }
            // 学習リランカー (HistoryReranker) がまだ載っていなければ共起リランカーを既定で入れる。
            // ImeHistoryStore.ensureLoaded は CompositeReranker で上書きするので順序非依存。
            if (reranker === IdentityReranker && collocationFilter != null) {
                reranker = CollocationReranker({ collocationFilter })
            }
        }
    }

    /**
     * Android Context を介さずに直接ロードする (JVM ユニットテスト用)。
     * [matrixStream] = kkc_matrix.bin、[lexReader] = kkc_lex.tsv (UTF-8)。
     * 呼び出し側はストリームの close を行うこと。
     *
     * [freqReader] = kkc_freq.tsv (UTF-8)。渡すと頻度補正を足す。渡さなければ IPADIC のコストのまま
     * (既存のテストは渡さずに読み、辞書だけの順位を固定している)。
     *
     * ⭐ **頻度補正 (1.0.135)**: IPADIC の単語コストは文章を単語に区切るためのもので、同じ読みの語を
     * 選び分けるのには向かない (かみ: 加味 < 髪 < 神 < 紙、ひと: ひと < 人、あう: 遇う < 会う)。
     * 長文で「ふつう使わない語が先に出る」原因がこれ。補正は**同じ読み・同じ品詞 ID の語どうし**で、
     * 少ない語を後ろへ回すだけ (足すだけで、引かない)。⚠ 安くする補正は入れない — その読みの
     * 最安コストが下がると、別の品詞の正しい語に勝ってしまう。
     *
     * [namesReader] = kkc_names.tsv (UTF-8)。渡すと地名・人名を足す。
     *
     * ⭐ **地名・人名 (1.0.136)**: kkc_lex.tsv は固有名詞を外してあるので、文の中では 東京・大阪・田中 が
     * 候補に 1 つも出なかった (とうきょうへいきます → 当供へ行きます)。よく出るものだけを戻す。
     * ⚠ コストは IPADIC の値そのままで、上のペナルティ類は掛けない (アメリカ のように読みを
     * カタカナにしただけの名前が、カタカナ化の抑止で沈むため)。⚠ ペナルティの判定が終わってから足す
     * (名前が「ふつうの語」として数えられると、[MIXED_SCRIPT_PENALTY] の掛かり方が変わる)。
     */
    fun loadFromStreams(
        matrixStream: InputStream,
        lexReader: BufferedReader,
        freqReader: BufferedReader? = null,
        namesReader: BufferedReader? = null,
    ) {
        dict = buildBundled(matrixStream, lexReader, freqReader, namesReader)
    }

    /** [loadFromStreams] の中身。読んだ辞書を返すだけで、差し替えは呼び出し側が行う。 */
    private fun buildBundled(
        matrixStream: InputStream,
        lexReader: BufferedReader,
        freqReader: BufferedReader?,
        namesReader: BufferedReader?,
    ): Dict {
        val bytes = matrixStream.readBytes()
        val bb = java.nio.ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val lsize = bb.short.toInt() and 0xFFFF
        val rsize = bb.short.toInt() and 0xFFFF
        val arr = ShortArray(lsize * rsize)
        bb.asShortBuffer().get(arr)

        // 頻度補正: 「読み\t表層\t左文脈ID」→ 足すコスト。lex の行の先頭 3 列をそのまま鍵にする。
        val freq = HashMap<String, Int>()
        freqReader?.useLines { lines ->
            for (line in lines) {
                if (line.isEmpty() || line[0] == '#') continue
                val cut = line.lastIndexOf('\t')
                if (cut <= 0) continue
                val add = line.substring(cut + 1).toIntOrNull() ?: continue
                if (add > 0) freq[line.substring(0, cut)] = add
            }
        }

        val map = HashMap<String, ArrayList<Entry>>(120_000)
        lexReader.useLines { lines ->
            for (line in lines) {
                val t1 = line.indexOf('\t'); if (t1 < 0) continue
                val t2 = line.indexOf('\t', t1 + 1); if (t2 < 0) continue
                val t3 = line.indexOf('\t', t2 + 1); if (t3 < 0) continue
                val t4 = line.indexOf('\t', t3 + 1); if (t4 < 0) continue
                val reading = line.substring(0, t1)
                val surface = line.substring(t1 + 1, t2)
                val lc = line.substring(t2 + 1, t3).toIntOrNull() ?: continue
                val rc = line.substring(t3 + 1, t4).toIntOrNull() ?: continue
                val cost = line.substring(t4 + 1).toIntOrNull() ?: continue
                // 読みの単純カタカナ写し表層はペナルティを足して過剰なカタカナ化を抑える。
                // 長音符を含む読み (=外来語) は除外し、正当なカタカナ表記を守る。
                var adjCost = if ('ー' !in reading && surface == hiraganaToKatakana(reading)) {
                    cost + KATAKANA_DUP_PENALTY
                } else {
                    cost
                }
                // 平仮名で書くのが普通な和語 (補助動詞/形式名詞) の漢字表層は平仮名表層に負ける
                // ようペナルティを足す (平仮名で打ったのに 在り/下さい/事 等が勝つのを防ぐ)。
                // 「読み → 抑制したい漢字」の対応で別語・別読みは巻き込まない。
                if (surface.isNotEmpty() && KANA_PREFERRED[reading]?.contains(surface[0]) == true) {
                    adjCost += KANA_PREFERRED_PENALTY
                }
                // 1 文字平仮名の読みに記号表層 (＆ ２ ５ …) が最優先で付くのを抑止。
                // 「と」で ＆、「に」で ２ …が最上位候補になる IPADIC の当て字を最下位へ落とす。
                if (reading.length == 1 && isHira(reading[0]) && isSymbolSurface(surface)) {
                    adjCost += SYMBOL_READING_PENALTY
                }
                if (freq.isNotEmpty()) adjCost += freq[line.substring(0, t3)] ?: 0
                map.getOrPut(reading) { ArrayList(2) }.add(Entry(surface, lc, rc, adjCost))
            }
        }
        // ふつうの語がある読みでは、記号だけ・カタカナ混ざりの表層を沈める ([MIXED_SCRIPT_PENALTY])。
        // 「ふつうの語が在るか」は読みの全エントリを見ないと決まらないので、読み終えてから直す。
        for ((reading, entries) in map) {
            if (reading.length < 2) continue
            val kinds = entries.map { oddKind(reading, it.surface) }
            if (kinds.none { it == OddKind.NONE } || kinds.all { it == OddKind.NONE }) continue
            for (i in entries.indices) {
                val e = entries[i]
                val cost = when (kinds[i]) {
                    OddKind.SYMBOL -> e.cost.coerceAtLeast(0) + SYMBOL_READING_PENALTY
                    OddKind.MIXED -> e.cost + MIXED_SCRIPT_PENALTY
                    OddKind.NONE -> continue
                }
                entries[i] = Entry(e.surface, e.lc, e.rc, cost)
            }
        }
        // 地名・人名。ペナルティの判定が終わってから、IPADIC のコストのまま足す。
        namesReader?.useLines { lines ->
            for (line in lines) {
                if (line.isEmpty() || line[0] == '#') continue
                val p = line.split('\t')
                if (p.size < 5) continue
                val lc = p[2].toIntOrNull() ?: continue
                val rc = p[3].toIntOrNull() ?: continue
                val cost = p[4].toIntOrNull() ?: continue
                val entries = map.getOrPut(p[0]) { ArrayList(2) }
                if (entries.none { it.surface == p[1] && it.lc == lc }) entries.add(Entry(p[1], lc, rc, cost))
            }
        }
        return MapDict(map, arr, lsize)
    }

    private fun isHira(c: Char): Boolean = c in 'ぁ'..'ゖ' || c == 'ー' || c == 'ゔ'
    private fun isKanjiOrKata(c: Char): Boolean =
        c.code in 0x4E00..0x9FFF || c.code in 0x3400..0x4DBF || c in 'ァ'..'ヶ' || c == '々'

    /**
     * Viterbi で最尤の (読み, 表層) セグメント列を返す。未ロード/変換不能なら空。
     * セグメントは IPADIC の単語単位 (今日 / の / 天気 / は / …)。
     */
    fun segments(reading: String): List<Pair<String, String>> {
        val d = dict
        if (reading.isEmpty() || d == null) return emptyList()
        val n = reading.length
        val INF = Int.MAX_VALUE / 4
        val best = IntArray(n + 1) { INF }; best[0] = 0
        val bpPos = IntArray(n + 1) { -1 }
        val bpSurf = arrayOfNulls<String>(n + 1)
        val bpRead = arrayOfNulls<String>(n + 1)
        val rcat = IntArray(n + 1)   // ベスト経路でその位置に至るノードの右文脈 ID
        for (i in 0 until n) {
            if (best[i] == INF) continue
            for (j in i + 1..n) {
                val r = reading.substring(i, j)
                val entries = d.lookup(r) ?: continue
                for (e in entries) {
                    val c = best[i] + d.conn(rcat[i], e.lc) + e.cost
                    if (c < best[j]) {
                        best[j] = c; bpPos[j] = i; bpSurf[j] = e.surface; bpRead[j] = r; rcat[j] = e.rc
                    }
                }
            }
            // 未知かな 1 文字フォールバック (接続コストは素通り、右文脈は前を引き継ぐ)。
            val j = i + 1
            val c = best[i] + UNK_COST
            if (c < best[j]) {
                best[j] = c; bpPos[j] = i; bpSurf[j] = reading.substring(i, j); bpRead[j] = reading.substring(i, j); rcat[j] = rcat[i]
            }
        }
        if (best[n] >= INF) return emptyList()
        val out = ArrayList<Pair<String, String>>()
        var j = n
        while (j > 0) {
            val i = bpPos[j]
            out.add(bpRead[j]!! to bpSurf[j]!!)
            j = i
        }
        out.reverse()
        return out
    }

    // ---------------------------------------------------------------------
    // Phase 1: N-best ラティス + リランカー土台
    //
    // segments()/convert() の 1-best Viterbi は据え置き (ベースライン保持)。
    // ここで「ラティスを陽に組んで後ろ向き A* で N-best を取り出す」段を足す。
    // mozc の NBestGenerator と同じ構造 (forward Viterbi → backward A*)。
    // Phase 2 以降の学習/共起 rerank は [reranker] 差し替えで載せる。
    // ---------------------------------------------------------------------

    /** N-best 変換候補。[segments]=(読み,表層) の列、[cost]=経路総コスト(小さいほど良い)。 */
    class Candidate(
        val surface: String,
        val segments: List<Pair<String, String>>,
        val cost: Int,
    )

    /**
     * 変換の文脈。Phase 2 以降のリランカーが参照する。
     * [prevSurface] = 直前に確定した語/文節の表層 (bigram の前語)。無ければ null。
     */
    class KkcContext(val prevSurface: String?) {
        companion object { val EMPTY = KkcContext(null) }
    }

    /** N-best 候補列の並べ替え器。Phase 2 以降 (履歴 bigram/共起) を差し込む拡張点。 */
    fun interface KkcReranker {
        fun rerank(reading: String, candidates: List<Candidate>, context: KkcContext): List<Candidate>
    }

    /** 既定: 何もしない (Viterbi コスト順のまま返す)。 */
    val IdentityReranker = KkcReranker { _, c, _ -> c }

    @Volatile var reranker: KkcReranker = IdentityReranker

    /**
     * 学習ブロック参照 (動的ブロック分割)。完全一致 reading をユーザーが確定したことがあれば
     * `(優先表層, コスト下げ幅)` を返し、未学習なら null。[ImeHistoryStore] が配線する。
     *
     * これにより「こまんど → コマンド」のように一度まとめて確定した読みは、次回以降ラティスで
     * その読み全体のノードコストが下がり、自動分割で 1 ブロックに繋ぎ止められる (頻度で強化)。
     * 辞書に無い読みでも学習表層で合成ノードを足すので、任意の「良く使う読みの塊」を覚えられる。
     */
    @Volatile var learnedBlock: ((String) -> Pair<String, Int>?)? = null

    /**
     * ユーザー辞書参照。[learnedBlock] と同じ形で `(表層, コスト下げ幅)` を返す。
     * [UserDictStore] が配線する。
     *
     * ⚠ **学習 ([learnedBlock]) の方を先に見る**。学習は「利用者が実際にその読みで選んだ結果」で、
     * ユーザー辞書は「登録しただけ」。同じ読みに両方あるなら、選ばれた実績のある表層を優先する。
     * これが無いと、辞書に 1 行足しただけで打ち慣れた変換が上書きされる。
     */
    @Volatile var userDictBlock: ((String) -> Pair<String, Int>?)? = null

    /**
     * 頻度優先 (0.8.398): `(読み, 表層)` を確定した実績に応じたコスト下げ幅を返す。
     * 実績が無ければ 0。[ImeHistoryStore] が配線する。
     *
     * ⚠ [learnedBlock] との違いは「どこに効くか」。learnedBlock は読み完全一致の**塊**を
     * 繋ぎ止めるもので 2 文字以上の読みにしか効かないが、こちらは**ラティスのノード 1 つずつ**に
     * 効くので、**長文の途中に出てくる頻用語**（とくに 1 文字の漢字）が上がる。
     * ⭐ これが無いと、[nbest] は経路の総コストだけで並ぶので、語 1 つをどれだけ使い込んでも
     * 文の中では 1 ミリも順位が変わらない。
     */
    @Volatile var unigramBonus: ((reading: String, surface: String) -> Int)? = null

    /** ラティスのノード。BOS/EOS は surface/reading 空・cost 0 で表す。 */
    private class Node(
        val begin: Int, val end: Int,
        val surface: String, val reading: String,
        val lc: Int, val rc: Int, val cost: Int,
    )

    /**
     * ラティス + 後ろ向き A* で N-best 候補を返す。表層ユニークで最大 [k] 件、コスト昇順。
     * 1 位は [segments] と同じコストモデル (BOS 接続あり / EOS 接続コスト 0) なので
     * 辞書語のみで構成されるケースでは convert() と一致する。
     * 未ロード/変換不能なら空。最後に [reranker] を通す。
     */
    fun nbest(reading: String, k: Int, context: KkcContext = KkcContext.EMPTY): List<Candidate> {
        val d = dict
        if (reading.isEmpty() || d == null || k <= 0) return emptyList()
        val n = reading.length
        val INF = Int.MAX_VALUE / 4

        // --- ラティス構築 ---
        val startsAt = Array(n) { ArrayList<Node>() }
        val endsAt = Array(n + 1) { ArrayList<Node>() }
        val bos = Node(0, 0, "", "", 0, 0, 0)
        val eos = Node(n, n, "", "", 0, 0, 0)
        endsAt[0].add(bos)
        val blockFn = learnedBlock
        val userFn = userDictBlock
        val uniFn = unigramBonus
        for (i in 0 until n) {
            for (j in i + 1..n) {
                val r = reading.substring(i, j)
                // 学習ブロック (2 文字以上): 該当読みのノードコストを下げて 1 ブロックに繋ぎ止める。
                // 学習が無ければユーザー辞書を見る (登録語も文の中で 1 ブロックとして拾えるように)。
                val learned = if (j - i >= 2) (blockFn?.invoke(r) ?: userFn?.invoke(r)) else null
                val bonus = learned?.second ?: 0
                val entries = d.lookup(r)
                if (entries != null) {
                    for (e in entries) {
                        // 学習ボーナスは「ユーザーが実際に確定した表層」だけに効かせる。
                        // 同じ読みの全表層へ一律に掛けると、塊 (ブロック) は維持できても辞書最小
                        // コストの別表層が勝ち、ユーザーが選んだ漢字が反映されない (例: きく→聴く を
                        // 学習しても 聞く が出続ける)。学習表層へ集中させることで「打ち慣れた変換」が
                        // 文中でも勝つようにする。
                        val applies = bonus > 0 && e.surface == learned?.first
                        // 学習ブロックが効くノードに unigram を足さない (二重掛けで効きすぎ、
                        // 一度の確定が文中の別の場所まで塗り替えてしまう)。どちらか一方だけ。
                        val discount = if (applies) bonus else (uniFn?.invoke(r, e.surface) ?: 0)
                        val c = if (discount > 0) (e.cost - discount).coerceAtLeast(1) else e.cost
                        val nd = Node(i, j, e.surface, r, e.lc, e.rc, c)
                        startsAt[i].add(nd); endsAt[j].add(nd)
                    }
                }
                // 辞書に無い学習ブロックは学習表層で合成ノードを足す (lc=rc=0 で BOS/EOS 文脈近似)。
                // ユーザーが実際に確定した塊は「1 つの語彙単位」なので、長さ分の未知かな
                // (UNK_COST * 文字数) ではなく **1 語分**を基準にする。
                // ⚠ 基準は [LEARNED_BLOCK_COST] であって [UNK_COST] ではない (0.8.493)。
                //   UNK_COST 基準だとボーナス上限でもノードコストが 8500 残り、辞書がその区間を
                //   安く分割できる読み (実測: 総コスト 6000 台) には何度確定しても勝てなかった。
                if (learned != null && (entries == null || entries.none { it.surface == learned.first })) {
                    val c = (LEARNED_BLOCK_COST - bonus).coerceAtLeast(LEARNED_BLOCK_MIN_COST)
                    val nd = Node(i, j, learned.first, r, 0, 0, c)
                    startsAt[i].add(nd); endsAt[j].add(nd)
                }
            }
            // 未知かな 1 文字 (lc=rc=0 = BOS/EOS 文脈で近似。本体は UNK_COST が支配的)。
            val r1 = reading.substring(i, i + 1)
            val unk = Node(i, i + 1, r1, r1, 0, 0, UNK_COST)
            startsAt[i].add(unk); endsAt[i + 1].add(unk)
        }

        // --- 前向き最小コスト forward[node] (BOS から node を含めた最小)。EOS 接続は 0。 ---
        val forward = HashMap<Node, Int>()
        forward[bos] = 0
        for (i in 0 until n) {
            for (nd in startsAt[i]) {
                var bestPrev = INF
                for (prev in endsAt[i]) {
                    val f = forward[prev] ?: continue
                    if (f >= INF) continue
                    val c = f + d.conn(prev.rc, nd.lc)
                    if (c < bestPrev) bestPrev = c
                }
                forward[nd] = if (bestPrev >= INF) INF else bestPrev + nd.cost
            }
        }
        var fEos = INF
        for (prev in endsAt[n]) {
            val f = forward[prev] ?: continue
            if (f < fEos) fEos = f   // EOS 接続コスト 0
        }
        if (fEos >= INF) return emptyList()
        forward[eos] = fEos

        // --- 後ろ向き A*。優先度 f = g(部分,最左=node) + forward[node] - node.cost (exact 下界)。 ---
        class PP(val node: Node, val g: Int, val tail: PP?)
        val pq = java.util.PriorityQueue<PP>(compareBy { it.g + (forward[it.node] ?: INF) - it.node.cost })
        pq.add(PP(eos, 0, null))

        val out = ArrayList<Candidate>()
        val seen = HashSet<String>()
        var pops = 0
        val popLimit = 50_000
        while (pq.isNotEmpty() && out.size < k && pops < popLimit) {
            val p = pq.poll() ?: break; pops++
            val cur = p.node
            if (cur === bos) {
                val segs = ArrayList<Pair<String, String>>()
                var t = p.tail
                while (t != null && t.node !== eos) {
                    segs.add(t.node.reading to t.node.surface)
                    t = t.tail
                }
                val surf = segs.joinToString("") { it.second }
                if (surf.isNotEmpty() && seen.add(surf)) {
                    out.add(Candidate(surf, segs, p.g))
                }
                continue
            }
            for (left in endsAt[cur.begin]) {
                val fLeft = forward[left] ?: continue
                if (fLeft >= INF) continue
                val connCost = if (cur === eos) 0 else d.conn(left.rc, cur.lc)
                pq.add(PP(left, p.g + connCost + left.cost, p))
            }
        }
        return reranker.rerank(reading, out, context)
    }

    /**
     * 読み**全体**に完全一致する語彙エントリの表層を、単語コスト昇順で最大 [limit] 件返す
     * (= その読み 1 語ぶんの変換候補すべて)。
     *
     * ⚠ [nbest] とは役割が違う。nbest は「文としての最尤経路」を上から k 本取るので、
     * 同じ読みの 1 語候補でも下位のものは経路の順位争いに埋もれて出てこない
     * (例 とく: 疾く/得/督/都区/とく/徳 で打ち切られ、**説く・解く・溶くが候補一覧に一度も
     * 現れない**)。辞書に在る語が「順位の都合で選べない」のは変換として穴なので、
     * 完全一致の 1 語候補はここから直接引いて候補へ足す。
     *
     * 表層の重複 (同じ表層で品詞違いの複数エントリ) は最小コストのものだけ残す。
     */
    fun wordsFor(reading: String, limit: Int = 12): List<String> {
        val d = dict
        if (reading.isEmpty() || d == null || limit <= 0) return emptyList()
        val entries = d.lookup(reading) ?: return emptyList()
        return entries.sortedBy { it.cost }
            .map { it.surface }
            .distinct()
            .take(limit)
    }

    /** 読み全体の最尤変換 (文まるごと)。変換不能なら null。 */
    fun convert(reading: String): String? {
        val segs = segments(reading)
        if (segs.isEmpty()) return null
        val res = segs.joinToString("") { it.second }
        return if (res.isNotEmpty()) res else null
    }

    /**
     * 文節 (内容語 + 後続のひらがな助詞/助動詞) 単位に区切った (読み, 表層) を返す。
     * 例: きょうのてんきは → [(きょうの,今日の),(てんきは,天気は)]。
     * Viterbi の単語セグメントを「漢字/カタカナで始まる語 → 続くひらがな語を吸収」でまとめる。
     */
    fun bunsetsu(
        reading: String,
        /** 並べ替えにかける候補の数。文全体を変換した形として見せるときは 8 (候補の 1 位と同じ選び方・1.2.210)。 */
        rerankTop: Int = 1,
        context: KkcContext = KkcContext.EMPTY,
    ): List<Pair<String, String>> {
        // 自動ブロック分割は **正確なラティス最短経路** ([nbest] の 1 位) の分割を使う。
        // 位置 DP の [segments] は単一右文脈しか持たない近似で、接続コスト次第で経路が
        // ずれる (例: おねがいします → 尾根が/医師ます と誤分割し「おねが」でブロック固定、
        // 正解の「お願いします」が候補に出ない)。k=1 の nbest は reranker を通しても
        // 候補 1 件なので順不同、純粋なコスト最小経路 = 自動分割の基準として正しい。
        val segs = nbest(reading, rerankTop, context).firstOrNull()?.segments
            ?: segments(reading)   // nbest が空 (未ロード等) のときだけ近似へフォールバック
        if (segs.isEmpty()) return emptyList()
        val out = ArrayList<Pair<String, String>>()
        var curR = StringBuilder(); var curS = StringBuilder()
        var started = false
        for ((r, s) in segs) {
            val headKanji = s.isNotEmpty() && isKanjiOrKata(s[0])
            if (headKanji && started) {
                out.add(curR.toString() to curS.toString())
                curR = StringBuilder(); curS = StringBuilder()
            }
            curR.append(r); curS.append(s); started = true
        }
        if (curR.isNotEmpty()) out.add(curR.toString() to curS.toString())
        return out
    }

    /** 先頭文節の読みの長さ (自動ブロック分割の頭ブロック長)。文節が取れなければ 0。 */
    fun headBunsetsuLen(reading: String): Int {
        val b = bunsetsu(reading)
        if (b.isEmpty()) return 0
        return b[0].first.length
    }
}
