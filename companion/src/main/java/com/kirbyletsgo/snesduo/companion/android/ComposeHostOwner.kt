// Adapted from gba-duo v1.0.5 (https://github.com/khumam/gba-duo), GPL-3.0-or-later.
package com.kirbyletsgo.snesduo.companion.android

import android.content.Context
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/**
 * Compose needs a lifecycle and a saved-state registry from its host view. The companion's hosts (a Presentation,
 * a plain platform Activity) don't provide them, so this supplies them.
 *
 * One owner per host window, attached once (in the host's onCreate) and [destroy]ed with it; a new window gets a new
 * owner. The host forwards its start/stop with [onHostStart]/[onHostStop] so Compose pauses with it. Main thread only.
 */
class ComposeHostOwner :
    LifecycleOwner,
    SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    /** Call once the host view exists (in the host's onCreate). */
    fun attach(host: View) {
        savedState.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
        host.setViewTreeLifecycleOwner(this)
        host.setViewTreeSavedStateRegistryOwner(this)
    }

    /** Call from the host's onStart: back to RESUMED after [onHostStop]. */
    fun onHostStart() {
        if (registry.currentState.isAtLeast(Lifecycle.State.CREATED)) registry.currentState = Lifecycle.State.RESUMED
    }

    /** Call from the host's onStop (screen off, window hidden): CREATED, so lifecycle-aware effects pause. */
    fun onHostStop() {
        if (registry.currentState.isAtLeast(Lifecycle.State.STARTED)) registry.currentState = Lifecycle.State.CREATED
    }

    /** True once [destroy] ended an attached owner. */
    val isDestroyed: Boolean get() = registry.currentState == Lifecycle.State.DESTROYED

    /**
     * Call when the host goes away; disposes the compositions. Does nothing if the owner was never attached (the host
     * finished before creating its view: LifecycleRegistry can't go from INITIALIZED to DESTROYED) or is already
     * destroyed.
     */
    fun destroy() {
        val state = registry.currentState
        if (state == Lifecycle.State.INITIALIZED || state == Lifecycle.State.DESTROYED) return
        registry.currentState = Lifecycle.State.DESTROYED
    }
}

/** A ComposeView showing [content], owned by [owner]. */
fun companionView(context: Context, owner: ComposeHostOwner, content: @Composable () -> Unit): ComposeView =
    ComposeView(context).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        setContent(content)
        owner.attach(this)
    }

/**
 * Sets up a window hosting the companion: **not focusable** (touching it never pulls controller focus from the game
 * on the other display; touch still works; [WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM] keeps a text field
 * typeable) and **full screen** (no system bars over the pack; an edge swipe shows them briefly).
 */
fun Window.setUpForCompanion() {
    addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
    attributes = attributes.apply {
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }
    setDecorFitsSystemWindows(false)
    // decorView creates the decor (a Presentation calls this before setContentView); its controller is the same.
    decorView.windowInsetsController?.apply {
        systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        hide(WindowInsets.Type.systemBars())
    }
}

/** Focusable only while one of the pack's text fields is being edited; the hosts forward keys to the game anyway. */
fun Window.setTextEntry(editing: Boolean) {
    val both = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
    if (editing) {
        clearFlags(both)
        setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
    } else {
        addFlags(both)
    }
}
