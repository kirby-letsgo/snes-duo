// Adapted from gba-duo v1.0.5 (https://github.com/khumam/gba-duo), GPL-3.0-or-later.
package com.kirbyletsgo.snesduo.player.companion

import android.content.Context
import android.view.Display
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.runtime.Composable
import com.kirbyletsgo.snesduo.companion.CompanionController
import com.kirbyletsgo.snesduo.companion.android.setTextEntry
import com.kirbyletsgo.snesduo.secondscreen.HostedPresentation

/**
 * The companion on a secondary display while the game runs on another ([HostedPresentation] does the window and its
 * Compose lifecycle). Any key or joystick event that reaches it anyway goes to the game; it becomes focusable only
 * while a pack text field is edited.
 */
class CompanionPresentation(
    context: Context,
    display: Display,
    private val controller: CompanionController,
    private val input: CompanionInput
) : HostedPresentation(context, display) {
    private var textFocusHook: ((Boolean) -> Unit)? = null

    override fun onWindowReady() {
        val hook: (Boolean) -> Unit = { editing -> window?.setTextEntry(editing) }
        textFocusHook = hook
        controller.onTextFocus = hook
    }

    @Composable
    override fun Content() {
        controller.Content()
    }

    override fun onRelease() {
        textFocusHook?.let(controller::releaseTextFocus)
        textFocusHook = null
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = input.onKey(event) || super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        input.onMotion(event) || super.dispatchGenericMotionEvent(event)
}
