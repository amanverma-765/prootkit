package com.ark.proot.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ark.proot.ProotTerminalSession
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Owns Termux [TerminalSession] instances mapped 1:1 to [ProotTerminalSession] IDs so scrollback
 * and emulator state survive tab switches and Activity configuration changes.
 */
class ProotTerminalController(
    context: Context,
    initialFontSizeSp: Float = 14f,
    private val transcriptRows: Int = 2000,
    private val onSessionFinished: ((sessionId: String) -> Unit)? = null
) {
    private val appContext = context.applicationContext
    private val density = appContext.resources.displayMetrics.density
    private val minTextSizePx = (7f * density).roundToInt().coerceAtLeast(10)
    private val maxTextSizePx = (36f * density).roundToInt()

    private val termuxSessions = ConcurrentHashMap<String, TerminalSession>()
    private val sessionIdsByTermux = ConcurrentHashMap<TerminalSession, String>()

    @Volatile
    private var attachedView: TerminalView? = null

    var fontSizeSp by mutableFloatStateOf(initialFontSizeSp)
        private set
    var ctrlActive by mutableStateOf(false)
    var ctrlLocked by mutableStateOf(false)
    var altActive by mutableStateOf(false)
    var altLocked by mutableStateOf(false)

    private val sessionClient = object : TerminalSessionClient {
        override fun onTextChanged(changedSession: TerminalSession) {
            attachedView?.let { v ->
                if (v.currentSession === changedSession) v.onScreenUpdated()
            }
        }

        override fun onTitleChanged(changedSession: TerminalSession) {}

        override fun onSessionFinished(finishedSession: TerminalSession) {
            val id = sessionIdsByTermux.remove(finishedSession) ?: return
            termuxSessions.remove(id)
            onSessionFinished?.invoke(id)
        }

        override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {
            if (text.isNullOrEmpty()) return
            val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("Terminal", text))
        }

        override fun onPasteTextFromClipboard(session: TerminalSession?) {
            val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val text = cm?.primaryClip?.getItemAt(0)?.coerceToText(appContext)?.toString()
            if (!text.isNullOrEmpty()) session?.write(text)
        }

        override fun onBell(session: TerminalSession) {
            attachedView?.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }

        override fun onColorsChanged(session: TerminalSession) {
            attachedView?.invalidate()
        }

        override fun onTerminalCursorStateChange(state: Boolean) {}
        override fun setTerminalShellPid(session: TerminalSession, pid: Int) {}
        override fun getTerminalCursorStyle(): Int = 0
        override fun logError(tag: String?, message: String?) {}
        override fun logWarn(tag: String?, message: String?) {}
        override fun logInfo(tag: String?, message: String?) {}
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
        override fun logStackTrace(tag: String?, e: Exception?) {}
    }

    internal val viewClient = object : TerminalViewClient {
        override fun onScale(scale: Float): Float {
            if (scale < 0.9f || scale > 1.1f) {
                val curPx = spToPx(fontSizeSp)
                val nextPx = (curPx * scale).roundToInt().coerceIn(minTextSizePx, maxTextSizePx)
                if (nextPx != curPx) {
                    fontSizeSp = nextPx / density
                    attachedView?.setTextSize(nextPx)
                }
                return 1.0f
            }
            return scale
        }

        override fun onSingleTapUp(e: MotionEvent?) {
            val v = attachedView ?: return
            v.requestFocus()
            val imm = appContext.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            @Suppress("DEPRECATION")
            imm?.showSoftInput(v, 0)
        }

        override fun shouldBackButtonBeMappedToEscape(): Boolean = false
        override fun shouldEnforceCharBasedInput(): Boolean = true
        override fun shouldUseCtrlSpaceWorkaround(): Boolean = false
        override fun isTerminalViewSelected(): Boolean = true
        override fun copyModeChanged(copyMode: Boolean) {}

        override fun onKeyDown(keyCode: Int, e: android.view.KeyEvent?, session: TerminalSession?): Boolean = false
        override fun onKeyUp(keyCode: Int, e: android.view.KeyEvent?): Boolean = false
        override fun onLongPress(event: MotionEvent?): Boolean = false

        override fun readControlKey(): Boolean = ctrlActive
        override fun readAltKey(): Boolean = altActive
        override fun readShiftKey(): Boolean = false
        override fun readFnKey(): Boolean = false

        override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?): Boolean {
            attachedView?.post {
                if (ctrlActive && !ctrlLocked) ctrlActive = false
                if (altActive && !altLocked) altActive = false
            }
            return false
        }

        override fun onEmulatorSet() {}
        override fun logError(tag: String?, message: String?) {}
        override fun logWarn(tag: String?, message: String?) {}
        override fun logInfo(tag: String?, message: String?) {}
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
        override fun logStackTrace(tag: String?, e: Exception?) {}
    }

    fun attach(view: TerminalView, prootSession: ProotTerminalSession, sessionId: String) {
        attachedView = view
        view.keepScreenOn = true
        view.setTerminalViewClient(viewClient)
        applyFontSize(view)
        view.setTypeface(Typeface.MONOSPACE)

        val ts = termuxSessions.getOrPut(sessionId) {
            TerminalSession(prootSession, transcriptRows, sessionClient).also {
                sessionIdsByTermux[it] = sessionId
            }
        }
        if (view.attachSession(ts)) {
            view.requestFocus()
        }
        view.onScreenUpdated()
    }

    fun detach(view: TerminalView) {
        if (attachedView === view) attachedView = null
    }

    fun toggleCtrl() {
        val next = !ctrlActive
        ctrlActive = next
        if (!next) ctrlLocked = false
    }

    fun toggleCtrlLock() {
        val next = !ctrlActive
        ctrlActive = next
        ctrlLocked = next
    }

    fun toggleAlt() {
        val next = !altActive
        altActive = next
        if (!next) altLocked = false
    }

    fun toggleAltLock() {
        val next = !altActive
        altActive = next
        altLocked = next
    }

    fun sendText(text: String) {
        val session = attachedView?.currentSession ?: return
        session.write(text)
    }

    fun setFontSize(sp: Float) {
        fontSizeSp = sp.coerceIn(7f, 36f)
        applyFontSize(attachedView)
    }

    fun releaseSession(sessionId: String) {
        termuxSessions.remove(sessionId)?.let { ts ->
            sessionIdsByTermux.remove(ts)
            if (ts.isRunning) ts.finishIfRunning()
        }
    }

    fun releaseAll() {
        termuxSessions.values.forEach { ts ->
            if (ts.isRunning) ts.finishIfRunning()
        }
        termuxSessions.clear()
        sessionIdsByTermux.clear()
    }

    private fun spToPx(sp: Float): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        sp,
        appContext.resources.displayMetrics
    ).roundToInt().coerceIn(minTextSizePx, maxTextSizePx)

    private fun applyFontSize(view: TerminalView?) {
        view ?: return
        view.setTextSize(spToPx(fontSizeSp))
    }
}
