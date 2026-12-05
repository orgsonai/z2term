package com.zerotoship.z2term.channel

import android.content.Context
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.zerotoship.z2term.core.SessionManager
import com.zerotoship.z2term.net.HostAddress
import com.zerotoship.z2term.proot.CliText
import com.zerotoship.z2term.service.TunnelManager
import com.zerotoship.z2term.settings.LocaleHelper
import com.zerotoship.z2term.usb.SerialDevices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * `z2-conn` (1.1.95) — 接続先 (📜 → 接続先) を端末から登録・削除し、それぞれの入口を開く。
 *
 * ⚠ **画面と同じ一覧 ([SshProfileStore]) を読み書きする。** 別の置き場を作ると二重管理になる。
 * ⚠ **開き方も画面のボタンと同じ道を通す** (TerminalScreen の onConnect / onSftp / onService)。
 * - 接続 (SSH / シリアル): 新しいタブで開く。今のタブで開くとそこのシェルが終わるため。
 * - SFTP と FTP / SMB / WebDAV: ファイル画面。画面の中の状態なので [RemoteFileRequests] 経由で頼む。
 * - VNC / RDP: 画面タブ。SSH の転送を張るのに時間がかかる (ホスト鍵の確認が出ることもある) ので、
 *   受付の 1 本きりの作業スレッドを塞がないよう裏で開き、失敗は画面と同じくトーストで出す。
 *
 * ⚠ 秘密 (パスワード・鍵) は引数で受けるが、端末側の `z2-conn` が標準入力やファイルから読んで
 * 渡す形にしてある (コマンド行や履歴に残さないため)。保存時は画面と同じく Keystore で暗号化される。
 */
object ConnectionCommands {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())

    fun command(context: Context, args: List<String>): String {
        val t = CliText(LocaleHelper.language(context))
        val store = SshProfileStore(context.applicationContext)
        val profiles = runBlocking { store.profiles.first() }
        return when (val sub = args.getOrNull(0).orEmpty()) {
            "list" -> profiles.mapIndexed { i, p ->
                listOf((i + 1).toString(), p.id, kindOf(p), p.name, p.endpointDescription(),
                    entrances(p).joinToString(",")).joinToString("\t")
            }.joinToString("\n")
            "add" -> add(context, store, profiles, args.drop(1), t)
            "remove" -> {
                val p = resolve(profiles, args.getOrNull(1).orEmpty(), t)
                runBlocking { store.delete(p.id) }
                // 常駐トンネルだったものは張りっぱなしにしない (残りは生きたまま)。
                if (p.hasSsh && p.residentTunnel) runCatching { TunnelManager.reload(context.applicationContext) }
                p.name
            }
            "open" -> open(context, profiles, args.drop(1), t)
            else -> throw IllegalArgumentException(t("conn.unknownSub",
                en = "z2-conn: unknown subcommand (see z2-conn --help):",
                ja = "z2-conn: 知らないサブコマンドです (z2-conn --help):") + " $sub")
        }
    }

    /** 一覧の「種類」列。 */
    private fun kindOf(p: SshProfile): String = when (p.protocol) {
        ConnectionProtocol.SSH -> "ssh"
        ConnectionProtocol.WEBDAV -> "webdav"
        ConnectionProtocol.SMB -> "smb"
        ConnectionProtocol.SERIAL -> if (p.serial.isTcp) "serial-tcp" else "serial"
    }

    /** その接続先で開ける入口。先頭が既定 (`open` で入口を省いたとき)。画面のボタンと同じ並び。 */
    private fun entrances(p: SshProfile): List<String> = when {
        p.hasSsh -> listOf("ssh", "sftp") + p.services.map { it.label }
        p.isSerial -> listOf("serial")
        else -> listOf("files")
    }

    /**
     * `<接続先>` を 1 件へ。番号 → id → 名前 (完全一致) → 名前 (前方一致) の順
     * (`z2-server` / `z2-session` と同じ。指定の書き方を 2 つ覚えさせない)。
     * ⚠ 複数に当たったら選ばない — 別の相手へ繋いだり消したりしないため。
     */
    private fun resolve(profiles: List<SshProfile>, target: String, t: CliText): SshProfile {
        val notFound = t("conn.notFound",
            en = "z2-conn: no such connection (see 'z2-conn list'):",
            ja = "z2-conn: その接続先はありません ('z2-conn list' で一覧):")
        if (target.isBlank()) throw IllegalArgumentException("$notFound ''")
        target.toIntOrNull()?.let { n ->
            return profiles.getOrNull(n - 1) ?: throw IllegalArgumentException("$notFound $target")
        }
        profiles.firstOrNull { it.id == target }?.let { return it }
        val exact = profiles.filter { it.name == target }
        if (exact.size == 1) return exact[0]
        val prefix = if (exact.isEmpty()) profiles.filter { it.name.startsWith(target) } else exact
        if (prefix.size == 1) return prefix[0]
        if (prefix.size > 1) throw IllegalArgumentException(t("conn.ambiguous",
            en = "z2-conn: the name matches more than one connection; use the id from 'z2-conn list':",
            ja = "z2-conn: 同じ名前の接続先が複数あります。'z2-conn list' の id で指定してください:") + " $target")
        throw IllegalArgumentException("$notFound $target")
    }

    // --- open ---

    private fun open(context: Context, profiles: List<SshProfile>, args: List<String>, t: CliText): String {
        val p = resolve(profiles, args.getOrNull(0).orEmpty(), t)
        val want = args.getOrNull(1).orEmpty().ifBlank { entrances(p).first() }
        val badEntrance = t("conn.badEntrance",
            en = "z2-conn: that connection has no such entrance (the last column of 'z2-conn list'):",
            ja = "z2-conn: その接続先にその入口はありません ('z2-conn list' の最後の列):") +
            " $want (${entrances(p).joinToString(", ")})"
        return when {
            p.isSerial -> {
                if (want != "serial") throw IllegalArgumentException(badEntrance)
                // 画面と同じく、機器を覚えていない接続先で 2 本以上挿してあるときは選べない。
                // ⚠ ここで勝手に 1 本選ぶと別の機器へ書き込む。画面で 1 度選べば次からは覚えている。
                if (!p.serial.isTcp && !p.serial.hasDevice) {
                    val candidates = SerialDevices.candidates(context.getSystemService(UsbManager::class.java))
                    if (candidates.size > 1) throw IllegalStateException(t("conn.serialPick",
                        en = "z2-conn: several serial devices are plugged in and this connection has not learned one yet. Connect once from the app and pick it.",
                        ja = "z2-conn: シリアル機器が複数挿してあり、この接続先はまだどれも覚えていません。一度アプリから接続して選んでください。"))
                }
                openTerminal(context, p)
            }
            p.hasSsh -> when (want) {
                "ssh" -> openTerminal(context, p)
                "sftp" -> openFiles(p, null)
                else -> {
                    val service = pickService(p, want) ?: throw IllegalArgumentException(badEntrance)
                    if (service.protocol.opensDesktopTab) openDesktop(context, p, service) else openFiles(p, service)
                }
            }
            else -> {
                if (want != "files") throw IllegalArgumentException(badEntrance)
                openFiles(p, null)
            }
        }
    }

    /** サービスの名前 → 番号 (1 始まり) → 種類 (その種類が 1 つだけのとき) の順。大文字小文字は見ない。 */
    private fun pickService(p: SshProfile, want: String): RemoteService? {
        p.services.filter { it.label.equals(want, ignoreCase = true) }.let { if (it.size == 1) return it[0] }
        want.toIntOrNull()?.let { return p.services.getOrNull(it - 1) }
        return p.services.filter { it.protocol.name.equals(want, ignoreCase = true) }.singleOrNull()
    }

    /** 新しいタブで SSH / シリアルを開き、そのタブの id を返す (`z2-session send` に渡せる)。 */
    private fun openTerminal(context: Context, p: SshProfile): String = onMain {
        SessionManager.openNew(context).also { it.connectSsh(p) }.id
    }

    private fun openFiles(p: SshProfile, service: RemoteService?): String {
        RemoteFileRequests.post(RemoteFileRequests.Request(p, service))
        return service?.label ?: p.fileProtocolLabel
    }

    private fun openDesktop(context: Context, p: SshProfile, service: RemoteService): String {
        val app = context.applicationContext
        scope.launch {
            runCatching { RemoteServiceConnector.desktopTarget(p, service, app) }
                .onSuccess { target -> withContext(Dispatchers.Main) { SessionManager.openRemoteDesktop(app, target) } }
                .onFailure { error ->
                    withContext(Dispatchers.Main) {
                        Toast.makeText(app, error.message ?: error.javaClass.simpleName, Toast.LENGTH_LONG).show()
                    }
                }
        }
        return service.label
    }

    private fun <T> onMain(block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val latch = CountDownLatch(1)
        var result: Result<T>? = null
        main.post { result = runCatching(block); latch.countDown() }
        if (!latch.await(5, TimeUnit.SECONDS)) throw IllegalStateException("z2-conn: the app did not respond")
        return result!!.getOrThrow()
    }

    // --- add ---

    /**
     * `add <種類> <名前> [宛先] [--user U] [--password P] [--key-text PEM] [--passphrase P]
     * [--init CMD] [--domain D] [--baud N]`。`--password` などは端末側の z2-conn が組み立てる。
     *
     * ⚠ **同じ名前は断る** (名前で開けなくなるため。画面は重複を止めていない)。
     * ⚠ 数字だけの名前も断る (番号として読まれ、別の接続先を開く)。
     */
    private fun add(
        context: Context,
        store: SshProfileStore,
        profiles: List<SshProfile>,
        args: List<String>,
        t: CliText,
    ): String {
        val usage = t("conn.addUsage",
            en = "usage: z2-conn add ssh|webdav|smb|serial|serial-tcp <name> [address] [options] (see z2-conn --help)",
            ja = "usage: z2-conn add ssh|webdav|smb|serial|serial-tcp <名前> [宛先] [オプション] (z2-conn --help)")
        val positional = ArrayList<String>()
        val opts = HashMap<String, String>()
        var i = 0
        while (i < args.size) {
            val a = args[i]
            if (a.startsWith("--")) {
                val key = a.removePrefix("--")
                if (key !in OPTIONS) throw IllegalArgumentException(t("conn.badOption",
                    en = "z2-conn: unknown option:", ja = "z2-conn: 知らないオプションです:") + " $a")
                opts[key] = args.getOrNull(i + 1) ?: throw IllegalArgumentException(usage)
                i += 2
            } else {
                positional += a
                i++
            }
        }
        val kind = positional.getOrNull(0).orEmpty()
        val name = positional.getOrNull(1).orEmpty().trim()
        val dest = positional.getOrNull(2).orEmpty().trim()
        if (name.isEmpty() || positional.size > 3) throw IllegalArgumentException(usage)
        if (name.toIntOrNull() != null) throw IllegalArgumentException(t("conn.numericName",
            en = "z2-conn: a name made only of digits would be read as a list index; pick another:",
            ja = "z2-conn: 数字だけの名前は一覧の番号と区別できません。別の名前にしてください:") + " $name")
        if (profiles.any { it.name == name }) throw IllegalArgumentException(t("conn.duplicate",
            en = "z2-conn: a connection with that name already exists:",
            ja = "z2-conn: その名前の接続先は既にあります:") + " $name")
        val needDest = t("conn.needDestination",
            en = "z2-conn: this kind needs an address:", ja = "z2-conn: この種類は宛先が要ります:") + " $kind"
        val badPort = t("conn.badPort",
            en = "z2-conn: the port must be 1..65535:", ja = "z2-conn: ポートは 1〜65535 です:")
        val user = opts["user"].orEmpty()
        val password = opts["password"].orEmpty()
        val id = UUID.randomUUID().toString()

        val profile = when (kind) {
            "ssh" -> {
                if (dest.isEmpty()) throw IllegalArgumentException(needDest)
                val (destUser, rest) = dest.lastIndexOf('@').let { at ->
                    if (at > 0) dest.substring(0, at) to dest.substring(at + 1) else "" to dest
                }
                val (host, port) = hostPort(rest, 22, badPort)
                val sshUser = user.ifEmpty { destUser }
                if (host.isEmpty() || sshUser.isEmpty()) throw IllegalArgumentException(t("conn.sshNeedsUser",
                    en = "z2-conn: ssh needs user@host (or --user):",
                    ja = "z2-conn: ssh は 利用者@ホスト (または --user) が要ります:") + " $dest")
                val key = opts["key-text"].orEmpty()
                SshProfile(
                    id = id, name = name, protocol = ConnectionProtocol.SSH, host = host, port = port, user = sshUser,
                    authType = if (key.isNotEmpty()) SshProfile.AuthType.PUBLIC_KEY else SshProfile.AuthType.PASSWORD,
                    password = if (key.isEmpty()) password else "",
                    privateKey = key,
                    keyPassphrase = if (key.isNotEmpty()) opts["passphrase"].orEmpty() else "",
                    initCommand = opts["init"].orEmpty(),
                )
            }
            "webdav" -> {
                if (!dest.startsWith("http://") && !dest.startsWith("https://"))
                    throw IllegalArgumentException(t("conn.webdavUrl",
                        en = "z2-conn: webdav needs a URL starting with http:// or https://:",
                        ja = "z2-conn: webdav は http:// か https:// で始まる URL が要ります:") + " $dest")
                SshProfile(id = id, name = name, protocol = ConnectionProtocol.WEBDAV, host = dest,
                    port = if (dest.startsWith("https://")) 443 else 80, user = user, password = password)
            }
            "smb" -> {
                if (dest.isEmpty()) throw IllegalArgumentException(needDest)
                // host[:port][/共有]。⚠ IPv6 は [::1]:445/share のように角括弧で書く (/ の前の : と区別できないため)。
                val slash = if (dest.startsWith("[")) dest.indexOf('/', dest.indexOf(']').coerceAtLeast(0))
                else dest.indexOf('/')
                val authority = if (slash >= 0) dest.substring(0, slash) else dest
                val share = if (slash >= 0) dest.substring(slash + 1).trim('/') else ""
                val (host, port) = hostPort(authority, 445, badPort)
                if (host.isEmpty()) throw IllegalArgumentException(needDest)
                SshProfile(id = id, name = name, protocol = ConnectionProtocol.SMB, host = host, port = port,
                    user = user, password = password, remotePath = share, domain = opts["domain"].orEmpty())
            }
            "serial", "serial-tcp" -> {
                val baud = opts["baud"]?.let { b ->
                    b.toIntOrNull()?.takeIf { it > 0 } ?: throw IllegalArgumentException(t("conn.badBaud",
                        en = "z2-conn: --baud must be a positive number:", ja = "z2-conn: --baud は正の数です:") + " $b")
                } ?: SerialConfig.DEFAULT_BAUD
                val serial = if (kind == "serial-tcp") {
                    if (dest.isEmpty()) throw IllegalArgumentException(needDest)
                    val (host, port) = hostPort(dest, SerialConfig.DEFAULT_TCP_PORT, badPort)
                    SerialConfig(baudRate = baud, transport = SerialTransport.TCP, tcpHost = host, tcpPort = port)
                } else {
                    // USB の機器は、最初に繋いだときにタブが覚える (画面で作ったときと同じ)。
                    if (dest.isNotEmpty()) throw IllegalArgumentException(usage)
                    SerialConfig(baudRate = baud)
                }
                SshProfile(id = id, name = name, protocol = ConnectionProtocol.SERIAL, host = "", user = "", serial = serial)
            }
            else -> throw IllegalArgumentException(usage)
        }
        runBlocking { store.upsert(profile) }
        return "${profiles.size + 1}\t$id\t$name"
    }

    /** `host[:port]` / `[v6]:port` / 角括弧なしの v6 (ポートなし)。 */
    private fun hostPort(value: String, defaultPort: Int, badPort: String): Pair<String, Int> {
        fun port(text: String): Int = text.toIntOrNull()?.takeIf { it in 1..65535 }
            ?: throw IllegalArgumentException("$badPort $text")
        val v = value.trim()
        if (v.startsWith("[")) {
            val close = v.indexOf(']')
            if (close < 0) return HostAddress.normalize(v) to defaultPort
            val rest = v.substring(close + 1)
            return HostAddress.normalize(v.substring(0, close + 1)) to
                (if (rest.startsWith(":")) port(rest.substring(1)) else defaultPort)
        }
        if (v.count { it == ':' } == 1) {
            val (h, p) = v.split(':')
            return HostAddress.normalize(h) to port(p)
        }
        return HostAddress.normalize(v) to defaultPort
    }

    private val OPTIONS = setOf("user", "password", "key-text", "passphrase", "init", "domain", "baud")
}
