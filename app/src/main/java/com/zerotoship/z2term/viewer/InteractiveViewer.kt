package com.zerotoship.z2term.viewer

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.zerotoship.z2term.R
import com.zerotoship.z2term.security.AppLock
import com.zerotoship.z2term.settings.AppSettings
import com.zerotoship.z2term.settings.LocaleHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Separate from read-only snapshots, panels and their registered shell handlers. */
class InteractiveViewer : ComponentActivity() {
    private val id by lazy { requireNotNull(intent.getStringExtra("session")) }
    private var web: WebView? = null
    private var port: WebMessagePort? = null
    private var draftBusy = false
    private var draftResult: Pair<String, String>? = null
    private var fileBusy = false
    private var stream: SaveBuffer? = null
    private var source: OpenBuffer? = null
    private var pickInPieces = false
    private var pending: ByteArray? = null
    private var visible = false
    private var awaitingApproval = true
    private var authenticating = false
    private var fileResult: Pair<String, String>? = null
    private val messages = ViewerMessages { runOnUiThread { drain() } }

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(LocaleHelper.applyScreen(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        actionBar?.hide()
        val page = runCatching { ViewerStore.read(this, "page-$id") }.getOrNull()
        if (page == null) { finish(); return }
        initialPage = page
        live += id
        lifecycleScope.launch {
            AppSettings(applicationContext).flow.collect { AppLock.applyPolicy(it.appLockEnabled, it.appLockGraceSec) }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                AlertDialog.Builder(this@InteractiveViewer).setMessage(R.string.interactive_exit)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.viewer_close) { _, _ -> finish() }.show()
            }
        })
        lifecycleScope.launch { AppLock.state.collect { checkLock() } }
    }

    private fun checkLock() {
        val unlocked = AppLock.state.value == AppLock.State.UNLOCKED
        web?.visibility = if (unlocked) android.view.View.VISIBLE else android.view.View.INVISIBLE
        if (!visible || isFinishing || isDestroyed) return
        if (!unlocked) {
            if (!authenticating && AppLock.state.value == AppLock.State.LOCKED) {
                authenticating = true
                AppLock.authenticate(this, getString(R.string.lock_prompt_title), getString(R.string.lock_prompt_subtitle)) {
                    authenticating = false
                    if (it) AppLock.unlock() else finish()
                }
            }
            return
        }
        if (awaitingApproval) {
            awaitingApproval = false
            AlertDialog.Builder(this).setTitle(R.string.interactive_title).setMessage(R.string.interactive_warning)
                .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
                .setOnCancelListener { finish() }
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    if (AppLock.state.value == AppLock.State.UNLOCKED) showPage(initialPage) else finish()
                }.show()
        }
        draftResult?.let { draftResult = null; post(it.first, it.second) }
        fileResult?.let { fileResult = null; post(it.first, it.second) }
        drain()
    }

    private lateinit var initialPage: ViewerPage

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private fun showPage(page: ViewerPage) {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xff171b22.toInt()) }
        val pad = (12 * resources.displayMetrics.density).toInt()
        root.addView(TextView(this).apply {
            text = "←   " + page.title.ifBlank { getString(R.string.interactive_title) }
            setTextColor(0xff8ce2c5.toInt()); setPadding(pad, pad, pad, pad); isSingleLine = true
            setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        }, LinearLayout.LayoutParams(-1, -2))
        val browser = WebView(this)
        web = browser
        // Every touch position reaches the page (1.2.162). Android otherwise batches a touch's moves into one event
        // per frame, and WebView hands the page only the newest position of it, so a
        // drawing page loses every corner a finger passes within a frame, and all of them when a frame runs late.
        browser.setOnTouchListener { view, event ->
            if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) view.requestUnbufferedDispatch(event)
            false
        }
        browser.settings.apply {
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
            domStorageEnabled = false
            setSupportZoom(false)
            javaScriptCanOpenWindowsAutomatically = false
            javaScriptEnabled = true
            // Everything shown comes from here, so there is no address to look up.
            safeBrowsingEnabled = false
        }
        val html = POLICY + page.html
        // The page gets an https address that exists nowhere and is answered below, so it counts as a secure context
        // and has getCoalescedEvents: every finger position within a frame (1.2.172). The sandbox header keeps its
        // origin opaque, as about:blank was, so a page still cannot leave anything in the WebView's storage.
        val address = "https://view-$id.invalid/"
        var plain = false
        browser.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                if (!plain && request.isForMainFrame && request.url.toString() == address) {
                    return WebResourceResponse("text/html", "UTF-8", 200, "OK",
                        mapOf("Content-Security-Policy" to SANDBOX, "Cache-Control" to "no-store"), html.byteInputStream())
                }
                // Some WebView versions intercept the initial inline document as well.
                if (request.isForMainFrame && request.url.scheme in setOf("data", "about")) {
                    return WebResourceResponse("text/html", "UTF-8", html.byteInputStream())
                }
                return WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(), null)
            }

            // Should a WebView refuse the address, show the page the way it was before 1.2.172.
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (plain || web !== view || !request.isForMainFrame || request.url.toString() != address) return
                plain = true
                view.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                // Also called for the error page of an address that failed.
                if (port != null || web !== view || (url == address) == plain) return
                val pair = view.createWebMessageChannel()
                port = pair[0]
                pair[0].setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
                    override fun onMessage(source: WebMessagePort, message: WebMessage) {
                        if (port !== pair[0]) return
                        runCatching { handle(JSONObject(message.data ?: "")) }.onFailure { report(it.message ?: "Invalid message") }
                    }
                })
                view.postWebMessage(WebMessage("z2-view", arrayOf(pair[1])), Uri.EMPTY)
                messages.attach(id)
                drain()
            }
        }
        root.addView(browser, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(root)
        browser.loadUrl(address)
    }

    private fun post(type: String, data: String = "") {
        port?.postMessage(WebMessage(JSONObject().put("type", type).put("data", data).toString()))
    }
    private fun report(reason: String) = post("error", reason.take(240))
    private fun drain() {
        if (!visible || port == null || AppLock.state.value != AppLock.State.UNLOCKED) return
        repeat(16) { post("message", messages.poll() ?: return) }
    }

    private fun handle(request: JSONObject) {
        if (!fileBusy && request.optString("type") == "saveAbort") { discardStream(); return }
        if (!fileBusy && request.optString("type") == "openAbort") { discardSource(); return }
        if (request.optString("type") == "draft") {
            if (!visible || AppLock.state.value != AppLock.State.UNLOCKED || draftBusy) {
                post("draftError", "Viewer inactive or busy")
                return
            }
            draftBusy = true
            lifecycleScope.launch {
                draftResult = try {
                    "draftResult" to withContext(Dispatchers.IO) {
                        ViewerDrafts.access(noBackupFilesDir, request.getString("key"), request.getString("action"),
                            request.optInt("slot", 0), request.optString("revision"), request.optString("data"))
                    }
                } catch (e: Exception) {
                    "draftError" to (if (e is java.io.IOException) "Draft I/O error" else e.message.orEmpty().take(120))
                }
                draftBusy = false
                checkLock()
            }
            return
        }
        check(visible && AppLock.state.value == AppLock.State.UNLOCKED) { "Viewer is inactive" }
        if (request.getString("type") == "reply") { messages.reply(request.getString("data")); return }
        check(!fileBusy) { "File picker busy" }
        val type = request.getString("type")
        check(stream == null || type in listOf("saveChunk", "saveEnd")) { "Export busy" }
        check(source == null || type == "openChunk") { "Import busy" }
        when (type) {
            "saveChunk" -> {
                val target = checkNotNull(stream)
                fileBusy = true
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            val data = request.getString("data")
                            require(data.length <= SaveBuffer.CHUNK / 3 * 4)
                            target.append(Base64.decode(data, Base64.NO_WRAP))
                        }
                        fileResult = "saveReady" to ""
                    } catch (e: Exception) {
                        discardStream()
                        fileResult = "error" to (e.message ?: "Export failed").take(240)
                    } finally {
                        fileBusy = false
                        checkLock()
                    }
                }
            }
            "saveEnd" -> {
                save.launch(checkNotNull(stream).name)
                fileBusy = true
            }
            // Opening in pieces (1.2.188): the counterpart of saveBegin, for files over the limit of `open`.
            "openBegin" -> {
                pickInPieces = true
                pick.launch(arrayOf("*/*"))
                fileBusy = true
            }
            "openChunk" -> {
                val from = checkNotNull(source)
                fileBusy = true
                lifecycleScope.launch {
                    try {
                        val piece = withContext(Dispatchers.IO) { from.next() }
                        if (piece.isEmpty()) discardSource()
                        fileResult = "openData" to Base64.encodeToString(piece, Base64.NO_WRAP)
                    } catch (e: Exception) {
                        discardSource()
                        fileResult = "error" to (e.message ?: "File error").take(240)
                    } finally {
                        fileBusy = false
                        checkLock()
                    }
                }
            }
            "open" -> {
                pickInPieces = false
                pick.launch(arrayOf("*/*"))
                fileBusy = true
            }
            "save", "saveBegin" -> {
                val name = request.getString("name")
                require(name.length in 1..100 && !name.startsWith('.') &&
                    name.none { it == '/' || it == '\\' || it.isISOControl() })
                if (type == "saveBegin") {
                    stream = SaveBuffer(cacheDir, name)
                    post("saveReady")
                    return
                }
                val data = request.getString("data")
                require(data.length <= 4 * ((LIMIT + 2) / 3))
                val bytes = Base64.decode(data, Base64.NO_WRAP)
                require(bytes.size <= LIMIT)
                save.launch(name)
                pending = bytes
                fileBusy = true
            }
            else -> error("Unknown message")
        }
    }

    private val pick = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (pickInPieces) openSource(uri) else transfer(uri, null)
    }
    private val save = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val bytes = pending
        pending = null
        if (stream != null) {
            if (uri == null) {
                discardStream()
                fileBusy = false
                fileResult = "cancel" to ""
                checkLock()
            } else transfer(uri, null, stream)
        } else if (bytes != null) transfer(uri, bytes) else fileBusy = false
    }

    private fun discardStream() {
        val old = stream
        stream = null
        runCatching { old?.close() }
    }

    private fun discardSource() {
        val old = source
        source = null
        runCatching { old?.close() }
    }

    private fun openSource(uri: Uri?) {
        if (uri == null) { fileBusy = false; fileResult = "cancel" to ""; checkLock(); return }
        lifecycleScope.launch {
            fileResult = try {
                source = withContext(Dispatchers.IO) {
                    require(uri.scheme == "content")
                    OpenBuffer(checkNotNull(contentResolver.openInputStream(uri)))
                }
                "openReady" to ""
            } catch (e: Exception) { "error" to (e.message ?: "File error").take(240) }
            fileBusy = false
            checkLock()
        }
    }

    private fun transfer(uri: Uri?, bytes: ByteArray?, export: SaveBuffer? = null) {
        if (uri == null) { fileBusy = false; fileResult = "cancel" to ""; checkLock(); return }
        lifecycleScope.launch {
            try {
                val data = withContext(Dispatchers.IO) {
                    require(uri.scheme == "content")
                    if (export != null) {
                        checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { export.copyTo(it) }
                        ""
                    } else if (bytes == null) {
                        val input = checkNotNull(contentResolver.openInputStream(uri))
                        val out = java.io.ByteArrayOutputStream()
                        input.use {
                            val buffer = ByteArray(16384)
                            while (true) {
                                val n = it.read(buffer)
                                if (n < 0) break
                                require(out.size() + n <= LIMIT) { "File exceeds 8 MiB" }
                                out.write(buffer, 0, n)
                            }
                        }
                        Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                    } else {
                        checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                        ""
                    }
                }
                fileResult = (if (bytes == null && export == null) "file" else "saved") to data
                checkLock()
            } catch (e: Exception) { report(e.message ?: "File error") }
            finally {
                if (export != null) discardStream()
                fileBusy = false
            }
        }
    }

    override fun onStart() { super.onStart(); AppLock.onEnterForeground() }
    override fun onResume() { super.onResume(); visible = true; checkLock() }
    override fun onPause() { visible = false; super.onPause() }
    override fun onStop() {
        if (!isChangingConfigurations) AppLock.onLeaveForeground()
        super.onStop()
    }
    override fun onDestroy() {
        discardStream()
        discardSource()
        messages.detach(id)
        port?.close(); port = null
        web?.let { (it.parent as? LinearLayout)?.removeView(it); it.stopLoading(); it.destroy() }
        web = null
        if (!isChangingConfigurations) live -= id
        if (isFinishing) ViewerStore.remove(this, "page-$id")
        super.onDestroy()
    }

    companion object {
        private const val LIMIT = 8 * 1024 * 1024
        private const val SANDBOX = "sandbox allow-scripts allow-forms allow-modals"
        private const val POLICY = "<!doctype html><meta charset=utf-8><meta http-equiv=\"Content-Security-Policy\" " +
            "content=\"default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data: blob:; " +
            "media-src data: blob:; font-src data:; connect-src 'none'; frame-src 'none'; worker-src 'none'; form-action 'none'; base-uri 'none'\">"
        internal fun open(context: Context, staging: File, stage: String, title: String): String {
            require(stage.matches(Regex("view-[a-zA-Z0-9]{10}")))
            val directory = File(staging, stage)
            val file = File(directory, "page.html")
            require(directory.canonicalFile.parentFile == staging.canonicalFile && file.canonicalFile.parentFile == directory.canonicalFile)
            require(title.toByteArray().size <= ViewerPage.TITLE_LIMIT)
            val id = UUID.randomUUID().toString()
            ViewerStore.put(context, "page-$id", ViewerPage(ViewerPage.read(file, ViewerPage.HTML_LIMIT), title))
            live += id
            context.startActivity(Intent(context, InteractiveViewer::class.java).putExtra("session", id).setData(address(id))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK))
            return id
        }

        /** Pages running in this process, or just being started. */
        private val live = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        private fun address(id: String) = Uri.fromParts("z2-view", id, null)

        /**
         * Brings a page that is still open to the front (`z2-view --show`, 1.2.178), so a macro can return to its page
         * instead of adding a task on every start. A task whose page Android has ended holds nothing but the old
         * HTML waiting to be run again: it is removed, and the caller opens the page anew.
         */
        internal fun show(context: Context, id: String) {
            val task = context.getSystemService(android.app.ActivityManager::class.java).appTasks.firstOrNull {
                runCatching { it.taskInfo.baseIntent.data == address(id) }.getOrDefault(false)
            }
            if (task != null && id in live) { task.moveToFront(); return }
            task?.finishAndRemoveTask()
            live -= id
            error("Viewer session closed")
        }
    }
}
