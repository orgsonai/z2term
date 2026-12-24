package com.zerotoship.z2term.automation

/** 実行にかかった時間を、画面に出す単位に分ける (1.2.178)。 */
internal object ActionElapsed {
    data class Parts(val hours: Long, val minutes: Long, val seconds: Double)

    /** 秒は 0.1 秒まで。先に丸めるので「60.0 秒」にはならない。 */
    fun parts(ms: Long): Parts {
        val tenths = (ms.coerceAtLeast(0) + 50) / 100
        return Parts(tenths / 36000, tenths / 600 % 60, tenths % 600 / 10.0)
    }
}
