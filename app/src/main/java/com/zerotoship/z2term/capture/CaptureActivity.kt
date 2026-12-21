package com.zerotoship.z2term.capture

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle

/**
 * 許可を求めて録画を始めるための透明な画面。始まったら (断られたら) すぐ閉じ、元の画面へ戻る。
 * 常駐サービスはここが前に出ている間に起こす ([CaptureRuntime] 参照)。
 */
class CaptureActivity : Activity() {
    private var request: CaptureRuntime.Request? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val current = CaptureRuntime.get(intent.getStringExtra(REQUEST))
        request = current
        if (current == null) { finish(); return }
        current.opened.countDown()
        current.result.whenComplete { _, _ -> runOnUiThread { finish() } }
        // 作り直されたときは、出ている許可の画面の答えを待つ (2 枚目を出さない)。
        if (savedInstanceState != null) return
        if (current.sound != CaptureSound.NONE &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), CODE_PERMISSION)
        } else askProjection()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != CODE_PERMISSION) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) askProjection()
        else fail("Microphone access is not allowed (Android needs it for internal audio too). Allow it in Android settings")
    }

    @Suppress("DEPRECATION") // Activity Result API は ComponentActivity 用。ここは枠の無い Activity で足りる。
    private fun askProjection() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        // Android 14〜 の許可画面は「アプリ 1 つ」が先に選ばれている。画面全体だけを尋ねる。
        val ask = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        else manager.createScreenCaptureIntent()
        runCatching { startActivityForResult(ask, CODE_PROJECTION) }
            .onFailure { fail("This device cannot record the screen") }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != CODE_PROJECTION) return
        if (resultCode != RESULT_OK || data == null) { fail("Screen recording was not allowed"); return }
        startRecorder { putExtra(CaptureService.RESULT_CODE, resultCode).putExtra(CaptureService.RESULT_DATA, data) }
    }

    private fun startRecorder(extras: Intent.() -> Unit) {
        runCatching {
            startForegroundService(Intent(this, CaptureService::class.java).setAction(CaptureService.START)
                .putExtra(REQUEST, intent.getStringExtra(REQUEST)).apply(extras))
        }.onFailure { fail(it.message ?: "Could not start recording") }
    }

    private fun fail(message: String) {
        request?.result?.completeExceptionally(IllegalStateException(message))
    }

    override fun onDestroy() {
        if (isFinishing) fail("Recording was cancelled")
        super.onDestroy()
    }

    companion object {
        const val REQUEST = "request"
        private const val CODE_PERMISSION = 1
        private const val CODE_PROJECTION = 2
    }
}
