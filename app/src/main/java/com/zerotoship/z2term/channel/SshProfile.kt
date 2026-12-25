package com.zerotoship.z2term.channel

import android.content.Context
import com.zerotoship.z2term.gui.rdp.RdpTarget
import com.zerotoship.z2term.gui.rfb.VncTarget
import com.zerotoship.z2term.net.HostAddress
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

/** ポート転送の種類。`ssh` のオプションと同じ 3 つ。 */
enum class ForwardKind(val flag: String) {
    /** `-L`: 遠くのサービスをこちらへ引き込む。 */
    LOCAL("-L"),

    /** `-R`: こちら側を遠くから触れるようにする。 */
    REMOTE("-R"),

    /** `-D`: SOCKS プロキシ。宛先は繋いだ相手ではなく**使う側が 1 接続ごとに指定する**。 */
    SOCKS("-D"),
}

/**
 * ポート転送 1 件分の設定。[kind] で意味が変わる。
 *
 * **`-L` ([ForwardKind.LOCAL]・既定)**: 遠くのサービスを**こちらへ引き込む**。
 * 端末の `bindAddress:localPort` で待ち受け、リモートから見た `remoteHost:remotePort` へ繋ぐ。
 * bindAddress を 127.0.0.1 にすると端末上の他アプリだけ、0.0.0.0 にすると同 Wi-Fi の他機からも届く (注意)。
 * 例: `localPort=8080, remoteHost=localhost, remotePort=80` で、リモートの HTTP を端末の
 * `127.0.0.1:8080` として見る。
 *
 * **`-R` ([ForwardKind.REMOTE])**: 逆向き。**こちら側を遠くから触れるようにする** (A2)。
 * リモートの `bindAddress:remotePort` で待ち受け、端末から見た `remoteHost:localPort` へ繋ぐ。
 * 携帯回線のスマホは外から直接繋げないので、スマホ側から自宅サーバーへ張った接続を逆走させる。
 * 例: `kind=REMOTE, remotePort=2222, remoteHost=127.0.0.1, localPort=2222` で、
 * 自宅サーバーの `127.0.0.1:2222` からスマホの sshd に入れる。
 * ⚠ **`-R` は常駐 ([SshProfile.residentTunnel]) と組み合わせて初めて意味を持つ**
 * (入りたい時にスマホ側でタブを開いている必要があるなら、外から入る意味が無い)。
 *
 * **`-D` ([ForwardKind.SOCKS]・0.8.524)**: 端末の `bindAddress:localPort` を **SOCKS プロキシ**に
 * する。**宛先を先に決めない**のが `-L` との違いで、使う側が 1 接続ごとに指定した相手へ、繋いだ
 * 先の網から出て行く。⚠ [remoteHost] / [remotePort] は使わない。
 */
data class PortForward(
    /** 待ち受けアドレス。`-L` / `-D` は端末側、`-R` はリモート側 (既定: 127.0.0.1) */
    val bindAddress: String = "127.0.0.1",
    /** `-L` / `-D`: 端末側の待ち受けポート / `-R`: 端末から見た接続先ポート */
    val localPort: Int,
    /** `-L`: リモートから見た接続先ホスト / `-R`: 端末から見た接続先ホスト / `-D`: 使わない */
    val remoteHost: String,
    /** `-L`: リモートから見た接続先ポート / `-R`: リモート側の待ち受けポート / `-D`: 使わない */
    val remotePort: Int,
    /** 転送の種類。既定は `-L`。 */
    val kind: ForwardKind = ForwardKind.LOCAL
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("bindAddress", bindAddress)
        put("localPort", localPort)
        put("remoteHost", remoteHost)
        put("remotePort", remotePort)
        put("kind", kind.name)
        // ⚠ 0.8.523 までの版は `reverse` しか読まない。`-L` / `-R` はそのまま読めるように
        // 併記しておく (`-D` は旧版では `-L` として読まれ、繋がらずに失敗するだけで済む)。
        put("reverse", kind == ForwardKind.REMOTE)
    }

    /** 一覧に出す 1 行 (`-L 127.0.0.1:8080 → localhost:80` のような形)。 */
    fun describe(): String = when (kind) {
        ForwardKind.REMOTE ->
            "-R ${HostAddress.hostPort(bindAddress, remotePort)} → ${HostAddress.hostPort(remoteHost, localPort)}"
        ForwardKind.SOCKS ->
            "-D ${HostAddress.hostPort(bindAddress, localPort)}"
        ForwardKind.LOCAL ->
            "-L ${HostAddress.hostPort(bindAddress, localPort)} → ${HostAddress.hostPort(remoteHost, remotePort)}"
    }

    companion object {
        fun fromJson(o: JSONObject): PortForward = PortForward(
            bindAddress = o.optString("bindAddress", "127.0.0.1"),
            localPort = o.optInt("localPort"),
            remoteHost = o.optString("remoteHost"),
            remotePort = o.optInt("remotePort"),
            kind = kindOf(o.optString("kind"), o.optBoolean("reverse", false))
        )

        /**
         * 保存済みの値から種類を決める。
         *
         * ⚠ **0.8.523 までに書かれたものには `kind` が無い**。そこでは `reverse` が正本なので、
         * 名前が読めなければそちらへ落とす (読めない名前を `-L` として黙って扱うと、`-R` の
         * 設定が向きを変えて張られる)。
         */
        internal fun kindOf(kindName: String?, reverse: Boolean): ForwardKind =
            ForwardKind.entries.firstOrNull { it.name == kindName }
                ?: if (reverse) ForwardKind.REMOTE else ForwardKind.LOCAL
    }
}

/**
 * 接続先の主な入口。旧データにはこの項目が無いため、読み込み時の既定は [SSH]。
 * SSH の無い NAS / WebDAV サーバーも同じ接続先一覧へ登録できるようにする。
 */
enum class ConnectionProtocol {
    SSH,
    WEBDAV,
    SMB,
    /**
     * USB シリアル (1.0.201)。ネットワークを通らず、設定は [SshProfile.serial] に持つ。
     * ⚠ 1.0.200 までの版はこの値を読めず SSH として読む (ホストが空の SSH 接続先に見える)。
     */
    SERIAL,
}

/**
 * SSH 接続先の外側に並べるリモートサービス。
 *
 * [opensDesktopTab] が true のものは**ファイル画面ではなく GUI タブ**を開く。呼び出し側が
 * プロトコル名を並べて分岐しなくて済むよう、どちら側の入口かをここに持たせている。
 */
enum class RemoteServiceProtocol(val defaultPort: Int, val opensDesktopTab: Boolean = false) {
    FTP(21),
    SMB(445),
    WEBDAV(443),
    VNC(VncTarget.DEFAULT_PORT, opensDesktopTab = true),
    RDP(RdpTarget.DEFAULT_PORT, opensDesktopTab = true)
}

/**
 * 1 件の FTP / SMB / WebDAV / VNC / RDP 接続設定。
 *
 * [useSshTunnel] が true のとき、[host]:[remotePort] は SSH サーバーから見た接続先で、
 * Android 側の 127.0.0.1:[localPort] へ一時的に `-L` 転送する。[localPort] が 0 なら
 * OS に空きポートを選ばせる。false のときはサービス個別の [host] を使わず、親の
 * [SshProfile.host]:[remotePort] へ直接接続する。
 */
data class RemoteService(
    val id: String,
    val protocol: RemoteServiceProtocol,
    val name: String = "",
    val useSshTunnel: Boolean = true,
    val host: String = "localhost",
    val remotePort: Int = protocol.defaultPort,
    val localPort: Int = 0,
    val user: String = "",
    /** 平文。永続化時は [KeystoreCrypt] で暗号化する。 */
    val password: String = "",
    /** FTP の開始フォルダ / SMB 共有名 / WebDAV のベースパス。 */
    val path: String = "",
    /** SMB / RDP (NTLM) の認証ドメイン。 */
    val domain: String = "",
    /** WebDAV だけで使用。true=https / false=http。 */
    val webDavHttps: Boolean = true,
    /**
     * **RDP のフォルダ共有 (rdpdr ドライブ)**。ON にすると端末の [sharePath] を
     * 相手のデスクトップから `\\tsclient\<shareName>` として読み書きできる。
     * ⚠ 既定 OFF = 明示 opt-in。端末のフォルダを相手に開けっぱなしにしない。
     */
    val shareFolder: Boolean = false,
    /** 相手に見せる端末側のフォルダ。空なら既定の置き場 ([RdpShareDefaults.PATH])。 */
    val sharePath: String = "",
    /** 相手の一覧に出る共有名。空なら [RdpShareDefaults.NAME]。 */
    val shareName: String = "",
) {
    val label: String get() = name.ifBlank { protocol.name }

    /**
     * 転送時はサービスホスト、直通時はこのサービスを登録した SSH ホストを使う。
     *
     * ⚠ **SMB は localhost では繋がらない**（画面の注意書きどおり）。SMB のホストが空、または
     * localhost / 127.x / ::1 のときは、SSH サーバーから見た自分の宛先として SSH ホストを使う
     * （1.0.140 までは追加時の既定が localhost で、注意書きと既定値が食い違っていた）。
     */
    fun connectionHost(sshProfile: SshProfile): String = HostAddress.normalize(
        when {
            !useSshTunnel -> sshProfile.host
            protocol == RemoteServiceProtocol.SMB && isUnusableSmbHost(host) -> sshProfile.host
            else -> host
        }
    )

    fun endpointDescription(sshProfile: SshProfile? = null): String = buildString {
        append(HostAddress.hostPort(
            if (sshProfile == null) host else connectionHost(sshProfile),
            remotePort,
        ))
        if (path.isNotBlank()) append('/').append(path.trim('/'))
    }

    fun toJson(encryptSecrets: Boolean): JSONObject = JSONObject().apply {
        put("id", id)
        put("protocol", protocol.name)
        put("name", name)
        put("useSshTunnel", useSshTunnel)
        put("host", host)
        put("remotePort", remotePort)
        put("localPort", localPort)
        put("user", user)
        put("password", if (encryptSecrets) KeystoreCrypt.encrypt(password) else password)
        put("path", path)
        put("domain", domain)
        put("webDavHttps", webDavHttps)
        put("shareFolder", shareFolder)
        put("sharePath", sharePath)
        put("shareName", shareName)
    }

    companion object {
        /** SMB のホストとして使えない値 (空・localhost・ループバック)。 */
        fun isUnusableSmbHost(value: String): Boolean {
            val h = HostAddress.normalize(value).lowercase()
            return h.isEmpty() || h == "localhost" || h.endsWith(".localhost") ||
                h == "localhost.localdomain" || h.startsWith("127.") ||
                h == "::1" || h == "0:0:0:0:0:0:0:1"
        }

        fun fromJson(o: JSONObject, encryptedSecrets: Boolean): RemoteService {
            val protocol = runCatching {
                RemoteServiceProtocol.valueOf(o.optString("protocol"))
            }.getOrDefault(RemoteServiceProtocol.VNC)
            val rawPassword = o.optString("password")
            return RemoteService(
                id = o.optString("id"),
                protocol = protocol,
                name = o.optString("name"),
                useSshTunnel = o.optBoolean("useSshTunnel", true),
                // SMB は localhost を使えないので、保存済みの localhost は空として読む
                // (画面では例が出て、接続は SSH ホストへ — [connectionHost])。
                host = o.optString("host", "localhost").let {
                    if (protocol == RemoteServiceProtocol.SMB && isUnusableSmbHost(it)) "" else it
                },
                remotePort = o.optInt("remotePort", protocol.defaultPort),
                localPort = o.optInt("localPort", 0),
                user = o.optString("user"),
                password = if (encryptedSecrets) {
                    runCatching { KeystoreCrypt.decrypt(rawPassword) }.getOrDefault("")
                } else rawPassword,
                path = o.optString("path"),
                domain = o.optString("domain"),
                webDavHttps = o.optBoolean("webDavHttps", true),
                shareFolder = o.optBoolean("shareFolder", false),
                sharePath = o.optString("sharePath"),
                shareName = o.optString("shareName"),
            )
        }
    }
}

/**
 * SSH / WebDAV / SMB 共通接続先。クラス名は保存互換のため維持する。
 *
 * - PASSWORD 認証: password フィールドを使う
 * - PUBLIC_KEY 認証: privateKey (PEM テキスト) + 任意の keyPassphrase
 *
 * 永続化時、password / privateKey / keyPassphrase は [KeystoreCrypt] で
 * AES-GCM 暗号化されてから DataStore に書かれる。
 *
 * M7 で [forwards] を追加 (-L ローカルポート転送)。0.8.221 で [residentTunnel] と `-R` を追加 (A2)。
 */
data class SshProfile(
    val id: String,
    val name: String,
    val protocol: ConnectionProtocol = ConnectionProtocol.SSH,
    val host: String,
    val port: Int = 22,
    val user: String,
    val authType: AuthType = AuthType.PASSWORD,
    /**
     * **家の中での宛先** (任意)。同じネットワークにいて応答したときだけ、[host] の代わりに踏み台を
     * 通さず直接繋ぐ ([LanRoute])。外向きの [host] をルーターの折り返しに頼らず使うためのもの。
     */
    val lanHost: String = "",
    /** [lanHost] のポート。0 なら [port] と同じ。 */
    val lanPort: Int = 0,
    /** PASSWORD 認証時のパスワード (平文。永続化時に暗号化) */
    val password: String = "",
    /** PUBLIC_KEY 認証時の秘密鍵 PEM (平文。永続化時に暗号化) */
    val privateKey: String = "",
    /** 鍵にパスフレーズがある場合 (平文。永続化時に暗号化) */
    val keyPassphrase: String = "",
    /** 接続後に自動実行するコマンド (空なら何もしない) */
    val initCommand: String = "",
    /**
     * **踏み台 (`ssh -J`)**。手前から順に経由して、最後の段の中から [host] へ出る。
     * 空なら直接繋ぐ。段数の上限は設けていない ([SshSessionFactory])。
     */
    val jumpHosts: List<SshHop> = emptyList(),
    /** ポート転送のリスト (空なら何もしない)。種類は [PortForward.kind] で決まる */
    val forwards: List<PortForward> = emptyList(),
    /**
     * **常駐トンネル (A2)**: true なら、SSH タブを開いていなくてもこの接続を張り続け、
     * [forwards] を生かしたままにする ([com.zerotoship.z2term.service.TunnelManager])。
     *
     * 既定 false = 明示 opt-in。`-R` は常駐と組み合わせて初めて意味を持つので、
     * 実質ここが `-R` の opt-in も兼ねる。
     */
    val residentTunnel: Boolean = false,
    /**
     * **リモート VNC (A1)** の RFB ポート。画面 `:N` は `5900+N` なので `:1` なら 5901。
     * SSH で入るのと同じサーバのデスクトップを、同じ登録から開けるようにするためのもの。
     * ⚠ SSH の [port] とは無関係 (VNC は SSH を経由しない別の接続)。
     */
    val vncPort: Int = VncTarget.LEGACY_DEFAULT_PORT,
    /**
     * VNC 認証のパスワード (平文。永続化時に暗号化)。
     * ⚠ **SSH の [password] とは別物**。VNC 側は 8 文字までしか効かない (RFB の仕様)。
     */
    val vncPassword: String = "",
    /** WebDAV の URL 内パスとは別に使う SMB の共有名。 */
    val remotePath: String = "",
    /** SMB の認証ドメイン。SSH / WebDAV では空。 */
    val domain: String = "",
    /** SSH を踏み台にして開く FTP / SMB / WebDAV / VNC。 */
    val services: List<RemoteService> = emptyList(),
    /** [ConnectionProtocol.SERIAL] のときだけ使う。ほかの種類では既定値のまま。 */
    val serial: SerialConfig = SerialConfig(),
    /**
     * 一覧の「アーカイブ」にしまってあるか (1.2.183)。**見せる場所だけの印**で、接続・`z2-conn`・常駐トンネルは
     * 変わらない (しまっただけでトンネルを切ると、外から入る道が黙って消える)。
     */
    val archived: Boolean = false,
) {
    val hasSsh: Boolean get() = protocol == ConnectionProtocol.SSH

    val isSerial: Boolean get() = protocol == ConnectionProtocol.SERIAL

    /** 認証に使う分だけ取り出す ([SshHop.credentials] と同じ形にして経路を 1 本道にする)。 */
    fun credentials(): SshCredentials = SshCredentials(
        authType = authType,
        password = password,
        privateKey = privateKey,
        keyPassphrase = keyPassphrase,
    )

    /** 経路の説明 (`gate:22 -> 10.0.0.5:22 -> 本来の接続先`)。踏み台が無ければ接続先だけ。 */
    fun routeDescription(): String =
        (jumpHosts.map { it.describe() } + endpointDescription()).joinToString(" → ")

    val fileProtocolLabel: String get() = when (protocol) {
        ConnectionProtocol.SSH -> "SFTP"
        ConnectionProtocol.WEBDAV -> "WebDAV"
        ConnectionProtocol.SMB -> "SMB"
        ConnectionProtocol.SERIAL -> "Serial"
    }

    fun endpointDescription(): String = when (protocol) {
        ConnectionProtocol.SSH -> "$user@${HostAddress.hostPort(host, port)}"
        ConnectionProtocol.WEBDAV -> host
        ConnectionProtocol.SMB -> buildString {
            append("//").append(HostAddress.hostPort(host, port))
            if (remotePath.isNotBlank()) append('/').append(remotePath.trim('/'))
        }
        ConnectionProtocol.SERIAL -> if (serial.isTcp) "TCP " + HostAddress.hostPort(serial.tcpHost, serial.tcpPort) else buildString {
            append("USB ").append(serial.describe())
            serial.deviceLabel().takeIf { it.isNotEmpty() }?.let { append(" · ").append(it) }
        }
    }

    /** この接続先のデスクトップを開くための接続情報 (A1)。 */
    fun toVncTarget(): VncTarget = VncTarget(
        host = HostAddress.normalize(host),
        port = vncPort,
        password = vncPassword,
        name = name
    )

    enum class AuthType { PASSWORD, PUBLIC_KEY }

    /** 永続化用 JSON: 機密フィールドは Keystore 暗号化される */
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("host", host)
        put("port", port)
        put("user", user)
        put("protocol", protocol.name)
        put("authType", authType.name)
        put("lanHost", lanHost)
        put("lanPort", lanPort)
        put("residentTunnel", residentTunnel)
        put("vncPort", vncPort)
        put("vncPassword", KeystoreCrypt.encrypt(vncPassword))
        put("password", KeystoreCrypt.encrypt(password))
        put("privateKey", KeystoreCrypt.encrypt(privateKey))
        put("keyPassphrase", KeystoreCrypt.encrypt(keyPassphrase))
        put("initCommand", initCommand)
        put("forwards", JSONArray().also { arr ->
            forwards.forEach { arr.put(it.toJson()) }
        })
        put("jumpHosts", JSONArray().also { arr ->
            jumpHosts.forEach { arr.put(it.toJson(encryptSecrets = true)) }
        })
        put("remotePath", remotePath)
        put("domain", domain)
        put("services", JSONArray().also { arr ->
            services.forEach { arr.put(it.toJson(encryptSecrets = true)) }
        })
        if (isSerial) put("serial", serial.toJson())
        if (archived) put("archived", true)
    }

    /**
     * 持ち出し用の JSON (**Keystore 暗号化を通さない平文**)。
     *
     * Keystore の鍵は端末に紐づくので、暗号化済みの値をそのまま持ち出しても**移した先で復号
     * できない**。持ち出しでは平文に戻し、ファイル全体をパスフレーズで暗号化し直す
     * ([com.zerotoship.z2term.backup.BackupManager])。呼び元が秘密を含めない選択をした場合、
     * 秘密フィールドは空で渡ってくる。
     */
    fun toPlainJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("protocol", protocol.name)
        put("host", host)
        put("port", port)
        put("user", user)
        put("authType", authType.name)
        put("lanHost", lanHost)
        put("lanPort", lanPort)
        put("residentTunnel", residentTunnel)
        put("vncPort", vncPort)
        put("vncPassword", vncPassword)
        put("password", password)
        put("privateKey", privateKey)
        put("keyPassphrase", keyPassphrase)
        put("initCommand", initCommand)
        put("remotePath", remotePath)
        put("domain", domain)
        put("services", JSONArray().also { arr ->
            services.forEach { arr.put(it.toJson(encryptSecrets = false)) }
        })
        put("forwards", JSONArray().also { arr -> forwards.forEach { arr.put(it.toJson()) } })
        put("jumpHosts", JSONArray().also { arr ->
            jumpHosts.forEach { arr.put(it.toJson(encryptSecrets = false)) }
        })
        if (isSerial) put("serial", serial.toJson())
        if (archived) put("archived", true)
    }

    companion object {
        /** [toPlainJson] の逆 (持ち出しから戻すとき用。保存時に改めて Keystore 暗号化される)。 */
        fun fromPlainJson(o: JSONObject): SshProfile = SshProfile(
            id = o.optString("id"),
            name = o.optString("name"),
            protocol = runCatching {
                ConnectionProtocol.valueOf(o.optString("protocol", ConnectionProtocol.SSH.name))
            }.getOrDefault(ConnectionProtocol.SSH),
            host = o.optString("host"),
            port = o.optInt("port", 22),
            user = o.optString("user"),
            authType = runCatching {
                AuthType.valueOf(o.optString("authType", AuthType.PASSWORD.name))
            }.getOrDefault(AuthType.PASSWORD),
            vncPort = o.optInt("vncPort", VncTarget.LEGACY_DEFAULT_PORT),
            vncPassword = o.optString("vncPassword"),
            password = o.optString("password"),
            privateKey = o.optString("privateKey"),
            keyPassphrase = o.optString("keyPassphrase"),
            initCommand = o.optString("initCommand"),
            remotePath = o.optString("remotePath"),
            domain = o.optString("domain"),
            services = servicesFromJson(o, encryptedSecrets = false),
            forwards = runCatching {
                val arr = o.optJSONArray("forwards") ?: return@runCatching emptyList()
                List(arr.length()) { PortForward.fromJson(arr.getJSONObject(it)) }
            }.getOrDefault(emptyList()),
            residentTunnel = o.optBoolean("residentTunnel", false),
            jumpHosts = jumpHostsFromJson(o, encryptedSecrets = false),
            lanHost = o.optString("lanHost"),
            lanPort = o.optInt("lanPort", 0),
            serial = SerialConfig.fromJson(o.optJSONObject("serial")),
            archived = o.optBoolean("archived", false),
        )

        fun fromJson(o: JSONObject): SshProfile = SshProfile(
            id = o.optString("id"),
            name = o.optString("name"),
            protocol = runCatching {
                ConnectionProtocol.valueOf(o.optString("protocol", ConnectionProtocol.SSH.name))
            }.getOrDefault(ConnectionProtocol.SSH),
            host = o.optString("host"),
            port = o.optInt("port", 22),
            user = o.optString("user"),
            authType = runCatching {
                AuthType.valueOf(o.optString("authType", AuthType.PASSWORD.name))
            }.getOrDefault(AuthType.PASSWORD),
            vncPort = o.optInt("vncPort", VncTarget.LEGACY_DEFAULT_PORT),
            vncPassword = runCatching { KeystoreCrypt.decrypt(o.optString("vncPassword")) }.getOrDefault(""),
            password = runCatching { KeystoreCrypt.decrypt(o.optString("password")) }.getOrDefault(""),
            privateKey = runCatching { KeystoreCrypt.decrypt(o.optString("privateKey")) }.getOrDefault(""),
            keyPassphrase = runCatching { KeystoreCrypt.decrypt(o.optString("keyPassphrase")) }.getOrDefault(""),
            initCommand = o.optString("initCommand"),
            remotePath = o.optString("remotePath"),
            domain = o.optString("domain"),
            services = servicesFromJson(o, encryptedSecrets = true),
            forwards = runCatching {
                val arr = o.optJSONArray("forwards") ?: return@runCatching emptyList()
                List(arr.length()) { PortForward.fromJson(arr.getJSONObject(it)) }
            }.getOrDefault(emptyList()),
            residentTunnel = o.optBoolean("residentTunnel", false),
            jumpHosts = jumpHostsFromJson(o, encryptedSecrets = true),
            lanHost = o.optString("lanHost"),
            lanPort = o.optInt("lanPort", 0),
            serial = SerialConfig.fromJson(o.optJSONObject("serial")),
            archived = o.optBoolean("archived", false),
        )

        /** 踏み台の配列。旧データには無いので、無ければ「踏み台なし」。 */
        private fun jumpHostsFromJson(o: JSONObject, encryptedSecrets: Boolean): List<SshHop> =
            runCatching {
                val arr = o.optJSONArray("jumpHosts") ?: return@runCatching emptyList()
                List(arr.length()) { SshHop.fromJson(arr.getJSONObject(it), encryptedSecrets) }
            }.getOrDefault(emptyList())

        /** 0.8.438 以前の VNC 欄は、初回読込時だけ新しいサービス 1 件として扱う。 */
        private fun servicesFromJson(o: JSONObject, encryptedSecrets: Boolean): List<RemoteService> {
            if (o.has("services")) {
                val arr = o.optJSONArray("services") ?: return emptyList()
                return List(arr.length()) {
                    RemoteService.fromJson(arr.getJSONObject(it), encryptedSecrets)
                }
            }
            val protocol = runCatching {
                ConnectionProtocol.valueOf(o.optString("protocol", ConnectionProtocol.SSH.name))
            }.getOrDefault(ConnectionProtocol.SSH)
            if (protocol != ConnectionProtocol.SSH) return emptyList()
            val rawPassword = o.optString("vncPassword")
            val password = if (encryptedSecrets) {
                runCatching { KeystoreCrypt.decrypt(rawPassword) }.getOrDefault("")
            } else rawPassword
            return listOf(
                RemoteService(
                    id = "legacy-vnc-" + o.optString("id"),
                    protocol = RemoteServiceProtocol.VNC,
                    name = "VNC",
                    host = "localhost",
                    remotePort = o.optInt("vncPort", VncTarget.LEGACY_DEFAULT_PORT),
                    password = password,
                )
            )
        }
    }
}

private val Context.sshDataStore: DataStore<Preferences> by preferencesDataStore(name = "z2term_ssh")

class SshProfileStore(private val context: Context) {

    val profiles: Flow<List<SshProfile>> = context.sshDataStore.data.map { p ->
        readList(p[KEY])
    }

    suspend fun upsert(profile: SshProfile) {
        context.sshDataStore.edit { p ->
            val list = readList(p[KEY]).toMutableList()
            val idx = list.indexOfFirst { it.id == profile.id }
            if (idx >= 0) list[idx] = profile else list.add(profile)
            p[KEY] = serialize(list)
        }
    }

    /** 並びを ids の順にする (一覧の「並び替え」・1.1.29)。ids に無いもの (並べ替えている間に足されたもの) は後ろに残す */
    suspend fun reorder(ids: List<String>) {
        context.sshDataStore.edit { p ->
            val list = readList(p[KEY])
            val rank = ids.withIndex().associate { it.value to it.index }
            p[KEY] = serialize(list.sortedBy { rank[it.id] ?: Int.MAX_VALUE })
        }
    }

    /** アーカイブへしまう / 出す (1.2.183)。並びは変えないので、出すと元の位置に戻る。 */
    suspend fun setArchived(id: String, archived: Boolean) {
        context.sshDataStore.edit { p ->
            p[KEY] = serialize(readList(p[KEY]).map { if (it.id == id) it.copy(archived = archived) else it })
        }
    }

    suspend fun delete(id: String) {
        context.sshDataStore.edit { p ->
            val list = readList(p[KEY]).filterNot { it.id == id }
            p[KEY] = serialize(list)
        }
    }

    /**
     * 接続先をまるごと JSON にする (持ち出し用・0.8.239)。
     *
     * ⚠ **保存されている秘密は Keystore 暗号化されていて、端末の外では復号できない**
     * (Keystore の鍵は端末に紐づく)。そのため持ち出しでは [SshProfile.toJson] ではなく
     * **平文に戻した JSON** を作り、パスフレーズで暗号化し直すのが呼び元の責任
     * ([com.zerotoship.z2term.backup.BackupManager])。ここは平文/秘密なしの選択だけを引き受ける。
     */
    suspend fun exportRaw(includeSecrets: Boolean): String {
        val list = profiles.first()
        val arr = JSONArray()
        list.forEach { p ->
            val strip = if (includeSecrets) p else
                p.copy(
                    password = "",
                    privateKey = "",
                    keyPassphrase = "",
                    vncPassword = "",
                    services = p.services.map { it.copy(password = "") },
                    // 踏み台の秘密も落とす。ここを忘れると「秘密なし」で持ち出したはずの
                    // ファイルに踏み台のパスワードだけが残る。
                    jumpHosts = p.jumpHosts.map {
                        it.copy(password = "", privateKey = "", keyPassphrase = "")
                    },
                )
            arr.put(strip.toPlainJson())
        }
        return arr.toString()
    }

    /**
     * 持ち出した接続先を取り込む (同じ id は置き換え・無いものは追加)。
     *
     * [keepLocalSecrets] = 秘密を含めずに書き出したものを戻すとき (1.2.29・利用者の指摘)。同じ id は
     * 秘密以外を置き換え、パスワード・鍵・合言葉は端末に今あるものを残す。1.2.28 までは丸ごと置き換えて
     * いたため、秘密なしのバックアップを戻すと端末に入っていた秘密まで空になった。
     * 秘密を含めたものは従来どおり丸ごと置き換える (利用者の指定)。
     */
    suspend fun importRaw(json: String, keepLocalSecrets: Boolean = false) {
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return
        context.sshDataStore.edit { p ->
            val list = readList(p[KEY]).toMutableList()
            for (i in 0 until arr.length()) {
                val prof = runCatching { SshProfile.fromPlainJson(arr.getJSONObject(i)) }.getOrNull() ?: continue
                val idx = list.indexOfFirst { it.id == prof.id }
                if (idx >= 0) {
                    list[idx] = if (keepLocalSecrets) withSecretsOf(prof, list[idx]) else prof
                } else {
                    list.add(prof)
                }
            }
            p[KEY] = serialize(list)
        }
    }

    /**
     * [incoming] に [local] の秘密を移す。⚠ id が同じでも宛先が違えば移さない — 古いバックアップで
     * 宛先やユーザーが変わっていると、端末の秘密を別の相手へ送ることになる。接続先は 種類・宛先・ポート・
     * ユーザー・LAN の宛先・ドメイン、サービスはそれに加えてサービス自身の 種類・転送の有無・宛先・ポート・ユーザー・
     * ドメイン・https、踏み台は 宛先・ポート・ユーザー がすべて同じときだけ移す。
     */
    private fun withSecretsOf(incoming: SshProfile, local: SshProfile): SshProfile {
        val sameEndpoint = incoming.protocol == local.protocol && incoming.host == local.host &&
            incoming.port == local.port && incoming.user == local.user &&
            incoming.lanHost == local.lanHost && incoming.lanPort == local.lanPort &&
            incoming.domain == local.domain   // SMB の認証ドメイン (1.2.31)
        val base = if (!sameEndpoint) incoming else incoming.copy(
            password = local.password,
            privateKey = local.privateKey,
            keyPassphrase = local.keyPassphrase,
            vncPassword = if (incoming.vncPort == local.vncPort) local.vncPassword else incoming.vncPassword,
        )
        return base.copy(
            services = incoming.services.map { s ->
                if (!sameEndpoint) return@map s
                val old = local.services.firstOrNull {
                    it.id == s.id && it.protocol == s.protocol && it.useSshTunnel == s.useSshTunnel &&
                        it.host == s.host && it.remotePort == s.remotePort && it.user == s.user &&
                        it.domain == s.domain && it.webDavHttps == s.webDavHttps
                } ?: return@map s
                s.copy(password = old.password)
            },
            jumpHosts = incoming.jumpHosts.map { h ->
                val old = local.jumpHosts.firstOrNull { it.host == h.host && it.port == h.port && it.user == h.user }
                    ?: return@map h
                h.copy(password = old.password, privateKey = old.privateKey, keyPassphrase = old.keyPassphrase)
            },
        )
    }

    private fun readList(raw: String?): List<SshProfile> {
        if (raw == null) return emptyList()
        val arr = try { JSONArray(raw) } catch (e: Exception) { return emptyList() }
        return List(arr.length()) { SshProfile.fromJson(arr.getJSONObject(it)) }
    }

    private fun serialize(list: List<SshProfile>): String {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        return arr.toString()
    }

    companion object {
        private val KEY = stringPreferencesKey("profiles")
    }
}
