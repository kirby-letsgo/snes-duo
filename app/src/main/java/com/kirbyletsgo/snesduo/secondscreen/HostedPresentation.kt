// Adapted from gba-duo v1.0.5 (https://github.com/khumam/gba-duo), GPL-3.0-or-later.
package com.kirbyletsgo.snesduo.secondscreen

import android.app.Presentation
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import com.kirbyletsgo.snesduo.companion.android.ComposeHostOwner
import com.kirbyletsgo.snesduo.companion.android.companionView
import com.kirbyletsgo.snesduo.companion.android.setUpForCompanion

/**
 * A Presentation showing Compose [Content] on a second display, placed by [SecondScreenWindows]. Not focusable: touch
 * works, controller focus stays with the activity on the other display. One instance per window, with its own
 * [ComposeHostOwner]: [hide]/[show] pause and resume it, dismissing it ends it.
 */
abstract class HostedPresentation(context: Context, display: Display) : Presentation(context, display) {
    private val owner = ComposeHostOwner()
    private var content: ComposeView? = null

    /** True between our own [hide] and the next [show]. */
    var hiddenByUs = false
        private set

    /** Ended: dismissed or [release]d; can't be shown again. */
    val isEnded: Boolean get() = owner.isDestroyed

    @Composable
    protected abstract fun Content()

    /** In onCreate, once the window is set up and before the content is set. */
    protected open fun onWindowReady() = Unit

    /** The first thing [release] does: undo what [onWindowReady] hooked up. May run more than once. */
    protected open fun onRelease() = Unit

    final override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.setUpForCompanion()
        onWindowReady()
        content = companionView(context, owner) { Content() }.also(::setContentView)
    }

    final override fun onStart() {
        super.onStart()
        owner.onHostStart()
    }

    /** Dialog.show() after hide() only makes the window visible again (no onStart), so resume here too. */
    final override fun show() {
        hiddenByUs = false
        super.show()
        owner.onHostStart()
    }

    final override fun hide() {
        owner.onHostStop()
        super.hide()
        hiddenByUs = true
    }

    /** Called when dismissed (also when its display goes away). */
    final override fun onStop() {
        release()
        super.onStop()
    }

    /** Ends this window's content; also used when [show] failed (no onStop follows then). */
    fun release() {
        onRelease()
        content?.disposeComposition()
        content = null
        owner.destroy()
    }

    /**
     * Runs [action] once, on the main thread, when this window's first frame has been committed, or after [timeoutMs]
     * if no commit is reported (screen off, a software-rendered window; Robolectric never commits frames). Used to
     * close a previous window only once this one is really on screen.
     */
    fun afterFirstFrame(timeoutMs: Long, action: () -> Unit) {
        val decor = window?.decorView ?: return action()
        val main = Handler(Looper.getMainLooper())
        val gate = FirstFrameGate(post = { main.post(it) }, postDelayed = { r, ms -> main.postDelayed(r, ms) }, action)
        decor.viewTreeObserver.registerFrameCommitCallback(gate::onFrameCommitted)
        gate.arm(timeoutMs)
    }
}
