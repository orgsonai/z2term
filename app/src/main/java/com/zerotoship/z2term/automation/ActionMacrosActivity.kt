package com.zerotoship.z2term.automation

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.zerotoship.z2term.security.AppLock
import com.zerotoship.z2term.settings.AppSettings
import com.zerotoship.z2term.settings.LocaleHelper
import com.zerotoship.z2term.ui.components.LocalArrangeGuard
import com.zerotoship.z2term.ui.theme.Z2TermTheme
import com.zerotoship.z2term.ui.theme.ZtsBgPrimary
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** Standalone entry point; the tools tab embeds the same manager directly. */
class ActionMacrosActivity : ComponentActivity() {
    private lateinit var editor: ActionMacrosEditor

    override fun attachBaseContext(newBase: Context) { super.attachBaseContext(LocaleHelper.applyScreen(newBase)) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        actionBar?.hide()
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        editor = ActionMacrosEditor(this, savedInstanceState, onClose = { finish() })
        // 一覧の「編集」中は、戻るを「完了」と同じにする (コマンド一覧と同じ)。
        var finishArranging: (() -> Unit)? = null
        val guard: ((() -> Unit)?) -> Unit = { finishArranging = it }
        setContent {
            Z2TermTheme {
                Surface(color = ZtsBgPrimary, modifier = Modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalArrangeGuard provides guard) {
                        ActionMacrosContent(editor, rememberScrollState(),
                            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing))
                    }
                }
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { finishArranging?.invoke() ?: editor.leave() }
        })
        lifecycleScope.launch {
            AppSettings(applicationContext).flow.collect { AppLock.applyPolicy(it.appLockEnabled, it.appLockGraceSec) }
        }
        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_HISTORY, false)) editor.openHistory()
        editor.start()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_HISTORY, false)) editor.openHistory()
    }

    override fun onStart() { super.onStart(); AppLock.onEnterForeground() }
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) AppLock.onLeaveForeground()
    }
    override fun onResume() {
        super.onResume()
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    override fun onPause() {
        if (AppLock.isEnabledNow()) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        super.onPause()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putAll(editor.saveState())
        super.onSaveInstanceState(outState)
    }
    override fun onDestroy() { editor.dispose(); super.onDestroy() }
    companion object {
        /** 開いたら実行履歴を出す (止まったときの通知から、1.2.142)。 */
        const val EXTRA_HISTORY = "open_history"
    }
}
