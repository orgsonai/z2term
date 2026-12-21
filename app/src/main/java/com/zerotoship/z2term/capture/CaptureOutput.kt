package com.zerotoship.z2term.capture

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 録ったものを端末の共有ストレージへ置く。書き終わるまでほかのアプリには見せない。 */
internal class CaptureOutput(private val context: Context, collection: Uri, folder: String, extension: String, mime: String) {
    private val resolver = context.contentResolver
    private val uri: Uri = checkNotNull(resolver.insert(collection, ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME,
            "z2-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + "." + extension)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    })) { "Could not create the file" }

    fun open(): ParcelFileDescriptor = checkNotNull(resolver.openFileDescriptor(uri, "rw")) { "Could not open the file" }

    /** ほかのアプリに見せて、端末 (distro) から見えるパスを返す。 */
    fun publish(): String {
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        @Suppress("DEPRECATION") // 端末へ返すのは URI ではなくパス。
        val path = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        return guestPath(checkNotNull(path) { "Could not find the saved file" },
            Environment.getExternalStorageDirectory().absolutePath)
    }

    fun discard() { runCatching { resolver.delete(uri, null, null) } }

    companion object {
        /** [guestPath] で返したファイルがまだあるか。 */
        @Suppress("SdCardPath")
        fun exists(path: String): Boolean = java.io.File(
            if (path.startsWith("/sdcard/")) Environment.getExternalStorageDirectory().absolutePath + path.removePrefix("/sdcard") else path).exists()

        /** 端末の中では共有ストレージが /sdcard に見える。 */
        @Suppress("SdCardPath")
        fun guestPath(path: String, storage: String): String =
            if (path.startsWith("$storage/")) "/sdcard" + path.removePrefix(storage) else path
    }
}
