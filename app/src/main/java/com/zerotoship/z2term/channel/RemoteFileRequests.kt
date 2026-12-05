package com.zerotoship.z2term.channel

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 端末から頼まれた「ファイル画面を開く」(`z2-conn open`・1.1.95) を画面へ渡す受け口。
 *
 * ファイル画面 (SftpSheet) は TerminalScreen の中の状態として開くので、アプリの外 (z2api の
 * 受付) からは直接開けない。ここに 1 件置き、画面に出ている側が [take] で受け取って開く。
 *
 * ⚠ **受け取れるのは 1 か所だけ。** 端末タブと GUI タブの両方が見張っているので、
 * [take] が成功した側だけが開く (同じ接続が 2 枚開かない)。
 * ⚠ **古い依頼は捨てる。** アプリを閉じている間に頼んだものが、何時間も後に開いたとき
 * 突然出ないようにする。
 */
object RemoteFileRequests {
    data class Request(
        val profile: SshProfile,
        val service: RemoteService?,
        val at: Long = SystemClock.elapsedRealtime(),
    )

    private const val MAX_AGE_MS = 5 * 60_000L
    private val mutable = MutableStateFlow<Request?>(null)
    val pending: StateFlow<Request?> = mutable.asStateFlow()

    fun post(request: Request) {
        mutable.value = request
    }

    /** 受け取れたら true (開くのはその呼び手だけ)。古すぎる依頼は捨てて false。 */
    fun take(request: Request): Boolean {
        if (!mutable.compareAndSet(request, null)) return false
        return SystemClock.elapsedRealtime() - request.at <= MAX_AGE_MS
    }
}
