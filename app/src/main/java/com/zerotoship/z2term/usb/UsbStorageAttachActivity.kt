package com.zerotoship.z2term.usb

import android.app.Activity
import android.os.Bundle
import android.widget.Toast
import com.zerotoship.z2term.R

/**
 * USB メモリを挿したときの「Z2Term で開きますか？」で z2term を選んだときに開く (1.1.38・`z2-disk`)。
 *
 * Android はこの確認で z2term を選ぶと、**その機器の USB の許可も一緒に出す**。だから `z2-usb allow` を
 * 打たなくても、すぐ端末のタブで `z2-disk` を使える。この画面は短いお知らせを出して閉じるだけで、何も覚えない。
 * USB メモリは Android の usb-storage が掴んだままなので、ファイラーから見えるのも今までどおり
 * (`z2-disk` で書き込むときだけ外す)。
 */
class UsbStorageAttachActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Toast.makeText(applicationContext, R.string.usb_storage_ready, Toast.LENGTH_LONG).show()
        finish()
    }
}
