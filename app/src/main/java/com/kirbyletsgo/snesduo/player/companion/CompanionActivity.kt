// Adapted from gba-duo v1.0.5 (https://github.com/khumam/gba-duo), GPL-3.0-or-later.
package com.kirbyletsgo.snesduo.player.companion

import android.app.Activity
import android.app.ActivityOptions
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.ui.platform.ComposeView
import com.kirbyletsgo.snesduo.companion.CompanionController
import com.kirbyletsgo.snesduo.companion.android.ComposeHostOwner
import com.kirbyletsgo.snesduo.companion.android.companionView
import com.kirbyletsgo.snesduo.companion.android.setTextEntry
import com.kirbyletsgo.snesduo.companion.android.setUpForCompanion
import com.kirbyletsgo.snesduo.ui.library.shelf.ShowsGame

/**
 * The companion on the main display while the game runs on a secondary one (Android only allows a Presentation on
 * secondary displays). Its own task, started and finished by the game through [show] and [close]; never runs on its
 * own (started without a session, e.g. after process death, it finishes at once). Not focusable; keys and joystick
 * motion go to the game. Each instance has its own [ComposeHostOwner].
 */
class CompanionActivity :
    Activity(),
    ShowsGame {
    /** One game's link to its companion activity. Main thread only. */
    class Session internal constructor(
        internal val displayId: Int,
        internal val controller: CompanionController,
        internal val input: CompanionInput,
        internal val events: Events
    ) {
        internal var activity: CompanionActivity? = null
    }

    /** What the game hears about its companion activity. */
    interface Events {
        /** Started (true) or stopped (false), e.g. HOME pressed on its display. */
        fun onVisible(visible: Boolean)

        /** Finished without the game asking (Android or the player closed it). */
        fun onLost()
    }

    private val owner = ComposeHostOwner()
    private var session: Session? = null
    private var textFocusHook: ((Boolean) -> Unit)? = null
    private var content: ComposeView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val s = current
        if (s == null) {
            finishAndRemoveTask()
            return
        }
        session = s
        s.activity = this
        window.setUpForCompanion()
        val hook: (Boolean) -> Unit = { editing -> window.setTextEntry(editing) }
        textFocusHook = hook
        s.controller.onTextFocus = hook
        content = companionView(this, owner) { s.controller.Content() }.also(::setContentView)
    }

    override fun onStart() {
        super.onStart()
        owner.onHostStart()
        mine()?.events?.onVisible(true)
    }

    override fun onStop() {
        owner.onHostStop()
        mine()?.events?.onVisible(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        when {
            current == null -> finishAndRemoveTask() // its game already closed it
            current !== session -> recreate() // a new game's companion
        }
    }

    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        if (isTopResumedActivity) session?.input?.onBecameTop?.invoke()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        session?.input?.onKey?.invoke(event) == true || super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        session?.input?.onMotion?.invoke(event) == true || super.dispatchGenericMotionEvent(event)

    override fun onDestroy() {
        // Dispose now rather than on window detach, which may come later (or, in tests, never).
        content?.disposeComposition()
        content = null
        owner.destroy() // no-op if onCreate finished before attaching it
        session?.let { s ->
            textFocusHook?.let(s.controller::releaseTextFocus)
            if (s.activity === this) {
                s.activity = null
                if (isFinishing && current === s) {
                    current = null
                    s.events.onLost()
                }
            }
        }
        textFocusHook = null
        session = null
        super.onDestroy()
    }

    /** This instance's session while it's still the game's current one. */
    private fun mine(): Session? = session?.takeIf { it === current && it.activity === this }

    companion object {
        private const val TAG = "CompanionActivity"

        /** Holds the controller (and through it the game's activity) until [close]: the game must close it. */
        private var current: Session? = null

        /** Shows [controller] on display [displayId]; null if Android refused. */
        fun show(
            from: Activity,
            displayId: Int,
            controller: CompanionController,
            input: CompanionInput,
            events: Events
        ): Session? {
            current?.let(::close)
            val session = Session(displayId, controller, input, events)
            current = session
            return if (start(from, displayId)) {
                session
            } else {
                current = null
                null
            }
        }

        /** Sends it behind other tasks while the game is stopped (HOME). */
        fun sendToBack(session: Session) {
            session.activity?.moveTaskToBack(true)
        }

        /** Brings it back to the front of its display (starting it again if Android destroyed it meanwhile). */
        fun raise(from: Activity, session: Session) {
            if (current === session) start(from, session.displayId)
        }

        fun close(session: Session) {
            if (current === session) current = null
            session.activity?.finishAndRemoveTask()
            session.activity = null
        }

        private fun start(from: Activity, displayId: Int): Boolean = try {
            val intent = Intent(from, CompanionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            from.startActivity(intent, ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle())
            true
        } catch (
            // SecurityException (display not trusted), ActivityNotFoundException, ...
            @Suppress("TooGenericExceptionCaught") e: RuntimeException
        ) {
            Log.e(TAG, "Couldn't show the companion on display $displayId", e)
            false
        }
    }
}
