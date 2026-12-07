package com.kirbyletsgo.snesduo.ui.settings

import android.annotation.SuppressLint
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.kirbyletsgo.snesduo.controls.Binding
import com.kirbyletsgo.snesduo.controls.CaptureKeyGate
import com.kirbyletsgo.snesduo.controls.CaptureTarget
import com.kirbyletsgo.snesduo.controls.Change
import com.kirbyletsgo.snesduo.controls.ControlScheme
import com.kirbyletsgo.snesduo.controls.ControlTexts
import com.kirbyletsgo.snesduo.controls.GAME_BUTTONS
import com.kirbyletsgo.snesduo.controls.HotkeyAction
import com.kirbyletsgo.snesduo.controls.KeyCapture
import com.kirbyletsgo.snesduo.controls.KeyNames
import com.kirbyletsgo.snesduo.graph
import com.kirbyletsgo.snesduo.ui.ControllerNav
import com.kirbyletsgo.snesduo.ui.library.shelf.HostsShelf
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * Settings › Controls: pick a row, press a button. While a capture runs every key goes to it (the capture is drawn
 * in this window, not a dialog, so keys reach [dispatchKeyEvent]); keys still held when it ends are swallowed until
 * released, so e.g. cancelling with BACK doesn't also leave the page. D-pad keys Android synthesizes from the stick
 * or hat are ignored during a capture (a real D-pad button can still be assigned). Analog-only triggers can't be
 * assigned here; they still act as L2 / R2 in game.
 */
class ControlsActivity :
    ComponentActivity(),
    HostsShelf {
    private class Capture(val target: CaptureTarget, val keys: KeyCapture)

    /** null until the saved scheme has loaded (the screen waits, so focus lands on real rows). */
    private var scheme by mutableStateOf<ControlScheme?>(null)
    private var capture by mutableStateOf<Capture?>(null)

    /** One-shot messages for the snackbar; the same text twice shows twice. */
    private val noteQueue = Channel<String>(Channel.BUFFERED)

    private val gate = CaptureKeyGate()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { graph.settings.settings.collect { scheme = it.controls } }
        }
        // The clock only matters while a capture runs (it cancels long holds).
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                snapshotFlow { capture != null }.collectLatest { capturing ->
                    while (capturing) {
                        delay(TICK_MS)
                        tick()
                    }
                }
            }
        }
        val actions = ControlsActions(
            onCapture = ::startCapture,
            onCancelCapture = ::endCapture,
            onClear = ::clear,
            onReset = ::reset,
            onBack = ::finish
        )
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                scheme?.let { ControlsScreen(it, capture?.target, noteQueue.receiveAsFlow(), actions) }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        capture = null
        gate.reset()
    }

    // androidx marks ComponentActivity.dispatchKeyEvent @RestrictTo, but overriding it is the intended way.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        val isDown = event.action == KeyEvent.ACTION_DOWN
        val isUp = event.action == KeyEvent.ACTION_UP
        val current = capture
        if (current != null && CaptureKeyGate.isSynthesizedDpad(code, event.flags)) return true
        return when (gate.onKey(code, isDown, isUp, event.repeatCount, capturing = current != null)) {
            CaptureKeyGate.Verdict.SWALLOW -> true
            CaptureKeyGate.Verdict.PASS -> ControllerNav.dispatch(event) { super.dispatchKeyEvent(it) }
            CaptureKeyGate.Verdict.DELIVER -> {
                if ((isDown || isUp) && current != null) {
                    onOutcome(current, current.keys.onKey(code, isDown, event.eventTime, event.repeatCount))
                }
                true
            }
        }
    }

    private fun clear(target: CaptureTarget) {
        val s = scheme ?: return
        when (target) {
            is CaptureTarget.Action -> applyChange(s.assignAction(target.action, null))
            CaptureTarget.HotkeyButton -> applyChange(s.setHotkeyButton(null))
            is CaptureTarget.Button -> Unit
        }
    }

    private fun reset(kind: ControlsReset) {
        val s = scheme ?: return
        save(if (kind == ControlsReset.BUTTONS) s.withDefaultButtons() else s.withDefaultHotkeys())
    }

    private fun startCapture(target: CaptureTarget) {
        val s = scheme ?: return
        gate.captureStarted()
        capture = Capture(target, KeyCapture(s.hotkeyButton, allowCombo = target is CaptureTarget.Action))
    }

    private fun tick() {
        val current = capture ?: return
        onOutcome(current, current.keys.onTick(SystemClock.uptimeMillis()))
    }

    private fun onOutcome(current: Capture, outcome: KeyCapture.Outcome) {
        when (outcome) {
            KeyCapture.Outcome.Waiting -> Unit
            KeyCapture.Outcome.Cancelled -> endCapture()
            is KeyCapture.Outcome.Captured -> {
                endCapture()
                assign(current.target, outcome.binding)
            }
        }
    }

    /** Keys still held (e.g. BACK that cancelled) must not act on the page when released. */
    private fun endCapture() {
        capture = null
        gate.captureEnded()
    }

    private fun assign(target: CaptureTarget, binding: Binding) {
        val s = scheme ?: return
        val isHotkeyButton = target == CaptureTarget.HotkeyButton
        val unassigned = if (isHotkeyButton) s.actionsUnassignedBy(binding.keyCode) else emptyList()
        val change = when (target) {
            is CaptureTarget.Button -> s.assignButton(target.bit, binding.keyCode)
            is CaptureTarget.Action -> s.assignAction(target.action, binding)
            CaptureTarget.HotkeyButton -> s.setHotkeyButton(binding.keyCode)
        }
        applyChange(change, ControlTexts.unassigned(unassigned))
    }

    private fun applyChange(change: Change, extraNote: String? = null) {
        when (change) {
            is Change.Refused -> noteQueue.trySend(ControlTexts.refusal(change.reason))
            is Change.Done -> {
                save(change.scheme)
                (ControlTexts.moved(change.moved) ?: extraNote)?.let { noteQueue.trySend(it) }
            }
        }
    }

    /** Written through the app scope so a change made just before leaving the page still lands. */
    private fun save(next: ControlScheme) {
        scheme = next
        graph.writes.launch { graph.settings.setControls(next) }
    }

    private companion object {
        const val TICK_MS = 100L
    }
}

enum class ControlsReset { BUTTONS, HOTKEYS }

class ControlsActions(
    val onCapture: (CaptureTarget) -> Unit,
    val onCancelCapture: () -> Unit,
    val onClear: (CaptureTarget) -> Unit,
    val onReset: (ControlsReset) -> Unit,
    val onBack: () -> Unit
)

private const val CAPTURE_SCRIM_ALPHA = 0.7f

@Composable
fun ControlsScreen(scheme: ControlScheme, capturing: CaptureTarget?, notes: Flow<String>, actions: ControlsActions) {
    val snackbar = remember { SnackbarHostState() }
    val initialFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { initialFocus.requestFocus() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(notes, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            notes.collect {
                snackbar.currentSnackbarData?.dismiss()
                snackbar.showSnackbar(it)
            }
        }
    }
    BackHandler(enabled = capturing != null, onBack = actions.onCancelCapture)
    Box(Modifier.fillMaxSize()) {
        SettingsScaffold("Controls", actions.onBack, selectHint = "Assign", snackbar = snackbar) { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                item { NoteText(NEXT_LAUNCH_NOTE) }
                buttonRows(scheme, actions, initialFocus)
                hotkeyRows(scheme, actions)
            }
        }
        if (capturing != null) CaptureOverlay(capturing, scheme.hotkeyButton != null, actions.onCancelCapture)
    }
}

private fun LazyListScope.buttonRows(scheme: ControlScheme, actions: ControlsActions, initialFocus: FocusRequester) {
    item { SectionHeader("Buttons") }
    items(GAME_BUTTONS) { bit ->
        ValueRow(
            label = "SNES ${KeyNames.gameButton(bit)}",
            value = KeyNames.name(scheme.buttons.getValue(bit)),
            modifier = if (bit == GAME_BUTTONS.first()) Modifier.focusRequester(initialFocus) else Modifier
        ) { actions.onCapture(CaptureTarget.Button(bit)) }
    }
    item { LinkRow("Reset buttons to default", onClick = { actions.onReset(ControlsReset.BUTTONS) }) }
}

private fun LazyListScope.hotkeyRows(scheme: ControlScheme, actions: ControlsActions) {
    item { SectionHeader("Hotkeys") }
    item {
        val hotkey = scheme.hotkeyButton
        ValueRow(
            label = "Hotkey button",
            value = hotkey?.let(KeyNames::name) ?: "Not set",
            onClear = if (hotkey != null) ({ actions.onClear(CaptureTarget.HotkeyButton) }) else null
        ) { actions.onCapture(CaptureTarget.HotkeyButton) }
    }
    items(HotkeyAction.entries) { action ->
        val binding = scheme.actions[action]
        ValueRow(
            label = KeyNames.actionName(action),
            value = KeyNames.describe(binding, scheme.hotkeyButton, "Not set"),
            onClear = if (binding != null) ({ actions.onClear(CaptureTarget.Action(action)) }) else null
        ) { actions.onCapture(CaptureTarget.Action(action)) }
    }
    item { LinkRow("Reset hotkeys to default", onClick = { actions.onReset(ControlsReset.HOTKEYS) }) }
}

/** Drawn in this window (not a dialog) so key events keep reaching the activity. Not focusable. */
@Composable
private fun CaptureOverlay(target: CaptureTarget, hotkeySet: Boolean, onCancel: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = CAPTURE_SCRIM_ALPHA))
            .pointerInput(Unit) { detectTapGestures { onCancel() } },
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            tonalElevation = 6.dp,
            modifier = Modifier.padding(24.dp).widthIn(max = 420.dp)
        ) {
            // A polite live region, so a screen reader announces the prompt when the capture starts.
            Column(Modifier.padding(24.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
                Text(ControlTexts.captureTitle(target), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(12.dp))
                Text(ControlTexts.captureHint(target, hotkeySet))
            }
        }
    }
}
