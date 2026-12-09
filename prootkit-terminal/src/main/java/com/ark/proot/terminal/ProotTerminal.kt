package com.ark.proot.terminal

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.ark.proot.ProotTerminalSession
import kotlinx.coroutines.delay

private const val ESC = "\u001B"
private val BAR_BG = Color(0xFF1B1B1B)
private val KEY_FG = Color(0xFFFFFFFF)
private val KEY_ACTIVE_FG = Color(0xFF80DEEA)
private val KEY_PRESSED_BG = Color(0xFF7F7F7F)

/**
 * Jetpack Compose VT100/ANSI terminal widget backed by Termux [TerminalView] and [ProotTerminalSession].
 * Includes the two-row [ProotExtraKeysBar] below the terminal by default ([showExtraKeys] = true).
 */
@Composable
fun ProotTerminal(
    session: ProotTerminalSession,
    sessionId: String,
    controller: ProotTerminalController,
    modifier: Modifier = Modifier,
    backgroundColor: Color = Color.Black,
    showExtraKeys: Boolean = true
) {
    Column(modifier = modifier.background(backgroundColor)) {
        AndroidView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(backgroundColor)
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .padding(horizontal = 8.dp),
            factory = { ctx ->
                ProotTerminalView(ctx).apply {
                    terminalView.setBackgroundColor(backgroundColor.toArgb())
                    attachProotSession(session, controller, sessionId)
                }
            },
            update = { view ->
                view.terminalView.setBackgroundColor(backgroundColor.toArgb())
                view.attachProotSession(session, controller, sessionId)
            },
            onRelease = { view ->
                controller.detach(view.terminalView)
            }
        )
        if (showExtraKeys) {
            ProotExtraKeysBar(controller = controller)
        }
    }
}

/**
 * Termux-style two-row extra-keys bar (`ESC`, `/`, `―`, `HOME`, `↑`, `END`, `PGUP`,
 * `↹`, `CTRL`, `ALT`, `←`, `↓`, `→`, `PGDN`) matching Termux ExtraKeysView defaults.
 */
@Composable
fun ProotExtraKeysBar(
    controller: ProotTerminalController,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(BAR_BG)
            .windowInsetsPadding(
                WindowInsets.navigationBars
                    .only(WindowInsetsSides.Bottom)
                    .exclude(WindowInsets.ime)
            )
    ) {
        Row(Modifier.fillMaxWidth()) {
            ExtraKey("ESC") { controller.sendText(ESC) }
            ExtraKey("/") { controller.sendText("/") }
            ExtraKey("―") { controller.sendText("-") }
            ExtraKey("HOME") { controller.sendText("$ESC[H") }
            ExtraKey("↑", repeatable = true) { controller.sendText("$ESC[A") }
            ExtraKey("END") { controller.sendText("$ESC[F") }
            ExtraKey("PGUP", repeatable = true) { controller.sendText("$ESC[5~") }
        }
        Row(Modifier.fillMaxWidth()) {
            ExtraKey("↹") { controller.sendText("\t") }
            ExtraKey(
                label = "CTRL",
                active = controller.ctrlActive,
                onLongClick = controller::toggleCtrlLock,
                onClick = controller::toggleCtrl
            )
            ExtraKey(
                label = "ALT",
                active = controller.altActive,
                onLongClick = controller::toggleAltLock,
                onClick = controller::toggleAlt
            )
            ExtraKey("←", repeatable = true) { controller.sendText("$ESC[D") }
            ExtraKey("↓", repeatable = true) { controller.sendText("$ESC[B") }
            ExtraKey("→", repeatable = true) { controller.sendText("$ESC[C") }
            ExtraKey("PGDN", repeatable = true) { controller.sendText("$ESC[6~") }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RowScope.ExtraKey(
    label: String,
    active: Boolean = false,
    repeatable: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    fun haptic() = view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)

    if (repeatable) {
        LaunchedEffect(pressed) {
            if (pressed) {
                onClick()
                haptic()
                delay(400)
                while (true) {
                    onClick()
                    haptic()
                    delay(80)
                }
            }
        }
    }

    val clickMod = if (repeatable) {
        Modifier.clickable(interactionSource = interaction, indication = null) { }
    } else {
        Modifier.combinedClickable(
            interactionSource = interaction,
            indication = null,
            onClick = {
                onClick()
                haptic()
            },
            onLongClick = onLongClick?.let { lc ->
                {
                    lc()
                    haptic()
                }
            }
        )
    }

    Box(
        modifier = Modifier
            .weight(1f)
            .height(40.dp)
            .padding(1.dp)
            .background(if (pressed) KEY_PRESSED_BG else Color.Transparent)
            .then(clickMod),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label.uppercase(),
            color = if (active) KEY_ACTIVE_FG else KEY_FG,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
        )
    }
}
