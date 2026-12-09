package com.ark.proot.terminal

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout
import com.ark.proot.ProotTerminalSession
import com.termux.view.TerminalView

/**
 * Default native Android View wrapping Termux [TerminalView] preconfigured for [ProotTerminalSession].
 */
class ProotTerminalView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    val terminalView: TerminalView = TerminalView(context, attrs).apply {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    init {
        addView(
            terminalView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )
    }

    fun attachProotSession(
        session: ProotTerminalSession,
        controller: ProotTerminalController,
        sessionId: String
    ) {
        controller.attach(terminalView, session, sessionId)
    }
}
