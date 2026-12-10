package com.zerotoship.z2term.ui.terminal.keyboard

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * 後から入れる変換辞書 (Mozc の辞書・1.2.13)。
 *
 * 同梱の IPADIC は 2007 年の約 24 万語で、コストも文章を単語に区切るためのもの。Mozc の辞書は約 128 万語で、
 * コストが最初から変換用に作られている (評価セットの 1 位正解: IPADIC 57 → Mozc 104 / 134 文。どちらも補正なし)。
 * ⚠ APK の大きさを増やさないため**同梱しない**。設定 › キーボード・入力 › 日本語入力 で入れた人だけが
 * z2term の GitHub リリースから取りに行く (約 20MB、展開後 約 57MB)。
 *
 * - 中身は Mozc の src/data/dictionary_oss を `scripts/build-mozc-dict.sh` で並べ替えた 1 ファイル `kkc_mozc.dic`
 *   (形式は `scripts/build_mozc_dict.py` の先頭)。語・コストは変えていない。
 * - ファイルを mmap して直接引く ([Mapped])。128 万語を Kotlin のオブジェクトにすると数百 MB になるため。
 * - ⚠ 取ってきた zip は [SHA256] と突き合わせてから展開する。壊れた・差し替えられたファイルは使わない。
 * - ライセンスは BSD-3-Clause (Mozc) + NAIST (IPADIC 由来の語)。zip に `MOZC-DICT-NOTICE.txt` が入り、
 *   設定 › OSS ライセンス にも出す。
 */
object MozcDict {

    /** 配布物の版。中身を作り直したら上げ、[URL]・[SIZE]・[SHA256] を合わせる。 */
    private const val PACK_VERSION = 1
    private const val URL = "https://github.com/orgsonai/z2term/releases/download/dict-mozc-$PACK_VERSION/z2term-mozc-dict-$PACK_VERSION.zip"
    const val SIZE = 20_359_175L
    private const val SHA256 = "178ce8e58863b0bb0214abc8ad62f5339e9bb9112f046e9f24bc7b30f942cad6"

    private const val DIR = "kkc"
    private const val FILE = "kkc_mozc.dic"
    private const val NOTICE = "MOZC-DICT-NOTICE.txt"
    private const val MAGIC = 0x444B325A  // "Z2KD" (LE)
    private const val FORMAT_VERSION = 1
    private const val HEADER = 32

    sealed interface State {
        /** 入っていない。 */
        data object Absent : State
        /** 取ってきている。[done]/[total] はバイト数。 */
        data class Downloading(val done: Long, val total: Long) : State
        /** 確かめて展開している。 */
        data object Installing : State
        /** 入っている。[bytes] はスマホの中で使っている大きさ。 */
        data class Installed(val bytes: Long) : State
        /** 失敗した。[message] は原因 (英語の例外文のことがある)。 */
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Absent)
    val state: StateFlow<State> = _state

    /** 設定画面を閉じても取りに行き続けるよう、画面とは別のスコープで動かす。 */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var job: Job? = null

    private fun dir(context: Context) = File(context.filesDir, DIR)
    private fun file(context: Context) = File(dir(context), FILE)

    /** 今の状態を読み直す (設定画面を開いたとき)。取りに行っている最中は触らない。 */
    fun refresh(context: Context) {
        if (job?.isActive == true) return
        val f = file(context)
        _state.value = if (f.isFile) State.Installed(f.length()) else State.Absent
    }

    /** 入っていれば開いて返す。無い・壊れているときは null (同梱の IPADIC で変換を続ける)。 */
    internal fun open(context: Context): KkcConverter.Dict? {
        val f = file(context)
        if (!f.isFile) return null
        return runCatching { Mapped.open(f) }.getOrNull()
    }

    /** 取りに行く。終わったら変換の辞書を差し替える。 */
    fun install(context: Context) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        job = scope.launch {
            val d = dir(app).apply { mkdirs() }
            val zip = File(d, "download.zip.part")
            try {
                download(zip) { !isActive }
                _state.value = State.Installing
                if (sha256(zip) != SHA256) error("checksum mismatch")
                val tmp = File(d, "$FILE.part")
                unpack(zip, tmp, File(d, NOTICE))
                Mapped.open(tmp)  // 形式を確かめる (開けなければ例外)
                if (!tmp.renameTo(file(app))) error("rename failed")
                KkcConverter.reloadDictionary(app)
                _state.value = State.Installed(file(app).length())
            } catch (e: Throwable) {
                File(d, "$FILE.part").delete()
                _state.value = if (isActive) State.Failed(e.message ?: e.javaClass.simpleName) else State.Absent
            } finally {
                zip.delete()
            }
        }
    }

    /** 消して同梱の辞書へ戻す。 */
    fun remove(context: Context) {
        val app = context.applicationContext
        job?.cancel()
        scope.launch {
            // 先に同梱の辞書へ切り替えてから消す (消した後に変換が空振りしないように)。
            val f = file(app)
            val tmp = File(dir(app), "$FILE.removing")
            if (f.renameTo(tmp)) {
                KkcConverter.reloadDictionary(app)
                tmp.delete()
            }
            File(dir(app), NOTICE).delete()
            _state.value = State.Absent
        }
    }

    private fun download(out: File, cancelled: () -> Boolean) {
        _state.value = State.Downloading(0, SIZE)
        val conn = (URL(URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "z2term")
        }
        try {
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) error("HTTP $code")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: SIZE
            conn.inputStream.use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var lastShown = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (cancelled()) error("cancelled")
                        output.write(buf, 0, n)
                        done += n
                        if (done > SIZE * 2) error("too large")
                        if (done - lastShown >= 256 * 1024) {
                            lastShown = done
                            _state.value = State.Downloading(done, total)
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** zip から辞書と告知文だけを取り出す (名前で選ぶので、zip の中のパスは使わない)。 */
    private fun unpack(zip: File, dic: File, notice: File) {
        var found = false
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val target = when (e.name) {
                    FILE -> dic.also { found = true }
                    NOTICE -> notice
                    else -> null
                }
                if (target != null) target.outputStream().use { z.copyTo(it) }
            }
        }
        if (!found) error("$FILE not in archive")
    }

    /** `kkc_mozc.dic` を mmap して引く辞書。形式は `scripts/build_mozc_dict.py` の先頭。 */
    internal class Mapped private constructor(private val buf: ByteBuffer) : KkcConverter.Dict {
        private val nR = buf.getInt(8)
        private val nE = buf.getInt(12)
        private val nC = buf.getInt(16)
        private val n = buf.getInt(20)
        private val rBase = HEADER
        private val eBase = rBase + 12 * (nR + 1)
        private val cBase = eBase + 12 * nE
        private val mBase = cBase + 2 * nC

        /** よく引く読みの語を作り直さないための小さな控え (打つたびに同じ読みを何度も引く)。 */
        private val cache = object : LinkedHashMap<String, List<KkcConverter.Entry>>(512, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<KkcConverter.Entry>>?) = size > 2048
        }

        override val isMozc: Boolean get() = true

        override fun conn(leftRc: Int, rightLc: Int): Int {
            if (leftRc !in 0 until n || rightLc !in 0 until n) return 0
            return buf.getShort(mBase + 2 * (leftRc + rightLc * n)).toInt()
        }

        override fun lookup(reading: String): List<KkcConverter.Entry>? {
            synchronized(cache) { cache[reading]?.let { return it.ifEmpty { null } } }
            val found = search(reading)
            val list = if (found < 0) emptyList() else entriesOf(found)
            synchronized(cache) { cache[reading] = list }
            return list.ifEmpty { null }
        }

        private fun search(r: String): Int {
            var lo = 0
            var hi = nR - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val c = compareAt(mid, r)
                if (c < 0) lo = mid + 1 else if (c > 0) hi = mid - 1 else return mid
            }
            return -1
        }

        /** 読み [i] と [r] を String.compareTo と同じ順で比べる。 */
        private fun compareAt(i: Int, r: String): Int {
            val at = rBase + 12 * i
            val off = buf.getInt(at)
            val len = buf.getInt(at + 4)
            val m = minOf(len, r.length)
            for (k in 0 until m) {
                val a = buf.getChar(cBase + 2 * (off + k))
                val b = r[k]
                if (a != b) return a - b
            }
            return len - r.length
        }

        private fun entriesOf(i: Int): List<KkcConverter.Entry> {
            val from = buf.getInt(rBase + 12 * i + 8)
            val to = buf.getInt(rBase + 12 * (i + 1) + 8)
            val out = ArrayList<KkcConverter.Entry>(to - from)
            for (e in from until to) {
                val at = eBase + 12 * e
                val off = buf.getInt(at)
                val len = buf.getShort(at + 4).toInt()
                val chars = CharArray(len) { k -> buf.getChar(cBase + 2 * (off + k)) }
                out.add(
                    KkcConverter.Entry(
                        String(chars),
                        buf.getShort(at + 6).toInt(),
                        buf.getShort(at + 8).toInt(),
                        buf.getShort(at + 10).toInt(),
                    )
                )
            }
            return out
        }

        companion object {
            fun open(f: File): Mapped {
                val buf = RandomAccessFile(f, "r").use { raf ->
                    raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, raf.length())
                }.order(ByteOrder.LITTLE_ENDIAN)
                require(buf.capacity() >= HEADER && buf.getInt(0) == MAGIC) { "not a z2term dictionary" }
                require(buf.getInt(4) == FORMAT_VERSION) { "unknown dictionary format" }
                val nR = buf.getInt(8).toLong()
                val nE = buf.getInt(12).toLong()
                val nC = buf.getInt(16).toLong()
                val n = buf.getInt(20).toLong()
                val expected = HEADER + 12 * (nR + 1) + 12 * nE + 2 * nC + 2 * n * n
                require(nR > 0 && n > 0 && expected == buf.capacity().toLong()) { "broken dictionary" }
                return Mapped(buf)
            }
        }
    }
}
