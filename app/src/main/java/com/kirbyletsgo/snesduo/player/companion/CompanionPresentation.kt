// Adapted from gba-duo v1.0.5 (https://github.com/khumam/gba-duo), GPL-3.0-or-later.
package com.kirbyletsgo.snesduo.player.companion

import android.app.Presentation
import android.content.Context
import android.os.Bundle
import android.view.Display
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.ui.platform.ComposeView
import com.kirbyletsgo.snesduo.companion.CompanionController
import com.kirbyletsgo.snesduo.companion.android.ComposeHostOwner
import com.kirbyletsgo.snesduo.companion.android.companionView
import com.kirbyletsgo.snesduo.companion.android.setTextEntry
import com.kirbyletsgo.snesduo.companion.android.setUpForCompanion

/**
 * The companion on a secondary display while the game runs on another. Not focusable (touch works, controller focus
 * stays with the game); any key or joystick event that reaches it anyway goes to the game. One instance per window:
 * [hide]/[show] pause and resume it (the Compose lifecycle follows), dismissing it ends it.
 */
class CompanionPresentation(
    context: Context,
    display: Display,
    private val controller: CompanionController,
    private val input: CompanionInput
) : Presentation(context, display) {
    private val owner = ComposeHostOwner()
    private var textFocusHook: ((Boolean) -> Unit)? = null
    private var content: ComposeView? = null

    /** True between our own [hide] and the next [show]. */
    var hiddenByUs = false
        private set

    /** Ended: dismissed or [release]d; can't be shown again. */
    val isEnded: Boolean get() = owner.isDestroyed

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.setUpForCompanion()
        val hook: (Boolean) -> Unit = { editing -> window?.setTextEntry(editing) }
        textFocusHook = hook
        controller.onTextFocus = hook
        content = companionView(context, owner) { controller.Content() }.also(::setContentView)
    }

    override fun onStart() {
        super.onStart()
        owner.onHostStart()
    }

    /** Dialog.show() after hide() only makes the window visible again (no onStart), so resume here too. */
    override fun show() {
        hiddenByUs = false
        super.show()
        owner.onHostStart()
    }

    override fun hide() {
        owner.onHostStop()
        super.hide()
        hiddenByUs = true
    }

    /** Called when dismissed (also when its display goes away). */
    override fun onStop() {
        release()
        super.onStop()
    }

    /** Ends this window's companion hookup; also used when [show] failed (no onStop follows then). */
    fun release() {
        textFocusHook?.let { if (controller.onTextFocus === it) controller.onTextFocus = {} }
        textFocusHook = null
        content?.disposeComposition()
        content = null
        owner.destroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = input.onKey(event) || super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        input.onMotion(event) || super.dispatchGenericMotionEvent(event)
}
