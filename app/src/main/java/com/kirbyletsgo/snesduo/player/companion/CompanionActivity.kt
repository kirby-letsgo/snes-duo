// Adapted from gba-duo v1.0.5 (https://github.com/khumam/gba-duo), GPL-3.0-or-later.
package com.kirbyletsgo.snesduo.player.companion

import android.app.Activity
import android.app.ActivityOptions
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import com.kirbyletsgo.snesduo.companion.CompanionController
import com.kirbyletsgo.snesduo.companion.android.ComposeHostOwner
import com.kirbyletsgo.snesduo.companion.android.companionView
import com.kirbyletsgo.snesduo.companion.android.setTextEntry
import com.kirbyletsgo.snesduo.companion.android.setUpForCompanion

/**
 * The companion on the main display while the game runs on a secondary one (Android only allows a Presentation on
 * secondary displays). Its own task, started and finished by the game through [show] and [close]; never runs on its
 * own. Not focusable; keys and joystick motion go to the game. Each instance has its own [ComposeHostOwner].
 */
class CompanionActivity : Activity() {
    /** One game's link to its companion activity. Main thread only. */
    class Session internal constructor(
        internal val displayId: Int,
        internal val controller: CompanionController,
        internal val input: CompanionInput,
        /** The activity finished without the game asking (e.g. Android or the player closed it). */
        internal val onLost: () -> Unit
    ) {
        internal var activity: CompanionActivity? = null
    }

    private val owner = ComposeHostOwner()
    private var session: Session? = null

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
        s.controller.onTextFocus = { editing -> window.setTextEntry(editing) }
        setContentView(companionView(this, owner) { s.controller.Content() })
    }

    override fun onStart() {
        super.onStart()
        owner.onHostStart()
    }

    override fun onStop() {
        owner.onHostStop()
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (current !== session) recreate() // a new game's companion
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
        owner.destroy()
        session?.let {
            if (it.activity === this) {
                it.activity = null
                it.controller.onTextFocus = {}
                if (isFinishing && current === it) {
                    current = null
                    it.onLost()
                }
            }
        }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "CompanionActivity"
        private var current: Session? = null

        /** Shows [controller] on display [displayId]; null if Android refused. */
        fun show(
            from: Activity,
            displayId: Int,
            controller: CompanionController,
            input: CompanionInput,
            onLost: () -> Unit
        ): Session? {
            current?.let(::close)
            val session = Session(displayId, controller, input, onLost)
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
