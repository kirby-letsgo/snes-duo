package com.kirbyletsgo.snesduo.ui

import android.view.KeyEvent
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.delay

/** Width of the ring around the focused control; thick enough to spot at arm's length. */
val FocusRingWidth = 3.dp

/**
 * A text button (or a filled one when [filled]) that shows a clear ring while it has D-pad focus; Material's own
 * focus highlight is too faint on a handheld.
 */
@Composable
fun NavButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    filled: Boolean = false
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val ring = if (focused) {
        Modifier.border(FocusRingWidth, MaterialTheme.colorScheme.onSurface, ButtonDefaults.shape)
    } else {
        Modifier
    }
    if (filled) {
        Button(onClick, modifier.then(ring), enabled, interactionSource = interaction) { Text(text) }
    } else {
        TextButton(onClick, modifier.then(ring), enabled, interactionSource = interaction) { Text(text) }
    }
}

/** One choice in a [ControllerDialog]; a button that isn't [enabled] is shown dimmed and does nothing. */
class DialogButton(val text: String, val enabled: Boolean, val onClick: () -> Unit) {
    constructor(text: String, onClick: () -> Unit) : this(text, true, onClick)
}

/**
 * An alert dialog a gamepad can drive. Dialogs get their own window, so the activity's [ControllerNav.translate]
 * never sees their keys; this translates gamepad A/B/Start itself and swallows other gamepad buttons. The confirm
 * button (or the dismiss button when [focusDismiss]) gets initial focus, unless [initialFocus] (a control in
 * [content], such as a form's first field) takes it.
 *
 * With [armDelayMs] > 0 (a dialog that can pop up while the player is busy with something else), nothing answers it
 * for that long, and controller keys pressed before then never count ([KeyArming]).
 */
@Suppress("LongParameterList") // all but the first three have defaults
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ControllerDialog(
    title: String,
    confirm: DialogButton,
    onDismiss: () -> Unit,
    dismiss: DialogButton? = null,
    focusDismiss: Boolean = false,
    armDelayMs: Long = 0L,
    initialFocus: FocusRequester? = null,
    content: @Composable () -> Unit
) {
    var armed by remember { mutableStateOf(armDelayMs <= 0L) }
    val arming = remember { KeyArming() }
    if (!armed) {
        LaunchedEffect(Unit) {
            delay(armDelayMs)
            armed = true
        }
    }
    val guard: (() -> Unit) -> () -> Unit = { action -> { if (armed) action() } }
    BasicAlertDialog(onDismissRequest = guard(onDismiss)) {
        val view = LocalView.current
        val initial = remember { FocusRequester() }
        LaunchedEffect(Unit) { (initialFocus ?: initial).requestFocus() }
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                if (armDelayMs > 0L && !arming.pass(native.keyCode, native.action, native.repeatCount, armed)) {
                    return@onPreviewKeyEvent true
                }
                val window = (view.parent as? DialogWindowProvider)?.window
                if (ControllerNav.navigationKeyFor(native.keyCode) != null && window != null) {
                    window.callback?.dispatchKeyEvent(ControllerNav.translate(native))
                    true
                } else {
                    // Swallow other gamepad buttons so Android's fallbacks (BACK, DPAD_CENTER, MENU) don't fire.
                    KeyEvent.isGamepadButton(native.keyCode)
                }
            }
        ) {
            Column(Modifier.padding(24.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(16.dp))
                Box(Modifier.weight(1f, fill = false)) { content() }
                Spacer(Modifier.height(24.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    val dismissFocused = dismiss != null && focusDismiss
                    dismiss?.let {
                        val mod = if (dismissFocused) Modifier.focusRequester(initial) else Modifier
                        NavButton(it.text, guard(it.onClick), mod, enabled = it.enabled)
                    }
                    NavButton(
                        confirm.text,
                        guard(confirm.onClick),
                        if (dismissFocused) Modifier else Modifier.focusRequester(initial),
                        enabled = confirm.enabled
                    )
                }
            }
        }
    }
}

/** A gamepad button glyph and what it does, for the hint bar. */
@Composable
fun ButtonHint(button: String, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(28.dp)
                .border(2.dp, MaterialTheme.colorScheme.onSurfaceVariant, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(button, style = MaterialTheme.typography.labelLarge)
        }
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp).widthIn(max = 200.dp)
        )
    }
}
