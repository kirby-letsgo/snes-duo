package com.kirbyletsgo.snesduo.player.companion

import android.app.Activity
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.WindowManager
import com.kirbyletsgo.snesduo.companion.CompanionController
import com.kirbyletsgo.snesduo.player.companion.CompanionPlacement.Step
import com.kirbyletsgo.snesduo.player.companion.CompanionPlacement.Target

/**
 * Puts [controller] on the display the game isn't on ([CompanionPlacement]) and keeps it there as displays come and
 * go: hidden while the game is stopped (HOME), closed when its display goes away, opened again (or moved) when a
 * display is added or the game changes display. [onAvailable] says whether a companion window exists, so the caller
 * only runs the pack's script while there is somewhere to show it. Every placement decision is logged with the
 * displays it was based on. Main thread only.
 */
class CompanionWindows(
    private val activity: Activity,
    private val controller: CompanionController,
    private val input: CompanionInput,
    private val onAvailable: (Boolean) -> Unit = {}
) : DisplayManager.DisplayListener {
    private val displays = activity.getSystemService(DisplayManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var target: Target = Target.None
    private var presentation: CompanionPresentation? = null
    private var session: CompanionActivity.Session? = null

    /** Targets Android refused; tried again after the game comes back (onStart). */
    private val failed = mutableSetOf<Target>()
    private var opened = false
    private var started = true
    private var hidden = false

    /** True while the companion has a window. */
    val isShowing: Boolean get() = target != Target.None

    /** Shows the companion if there is another display; false on a one-display device. */
    fun open(): Boolean {
        if (!opened) {
            opened = true
            displays?.registerDisplayListener(this, handler)
        }
        reconcile("open")
        return isShowing
    }

    fun close() {
        if (!opened) return
        opened = false
        displays?.unregisterDisplayListener(this)
        handler.removeCallbacksAndMessages(null)
        tearDown()
    }

    fun onStop() {
        started = false
        presentation?.let {
            it.hide()
            hidden = true
        }
        session?.let {
            CompanionActivity.sendToBack(it)
            hidden = true
        }
    }

    fun onStart() {
        started = true
        failed.clear()
        if (hidden) {
            hidden = false
            presentation?.let(::showAgain)
            session?.let { CompanionActivity.raise(activity, it) }
        }
        if (opened) reconcile("start")
    }

    private fun showAgain(p: CompanionPresentation) {
        try {
            p.show()
        } catch (e: WindowManager.InvalidDisplayException) {
            Log.w(TAG, "Companion display gone while the game was stopped", e)
            tearDown()
        }
    }

    private fun reconcile(reason: String) {
        if (!opened) return
        val gameDisplay = activity.display?.displayId ?: CompanionPlacement.MAIN_DISPLAY
        val facts = displayFacts()
        val desired = CompanionPlacement.choose(
            gameDisplay,
            CompanionPlacement.candidates(facts),
            current = target,
            failed = failed
        )
        val step = CompanionPlacement.step(target, desired, started)
        if (step != Step.Keep || reason == "open") {
            Log.i(TAG, "$reason: game on $gameDisplay, displays $facts, companion $target -> $desired ($step)")
        }
        when (step) {
            Step.Keep -> Unit
            Step.Close -> tearDown()
            is Step.Open -> show(step.target)
            is Step.Replace -> {
                tearDown()
                show(step.target)
            }
        }
    }

    private fun displayFacts(): List<CompanionPlacement.DisplayFacts> {
        val manager = displays ?: return emptyList()
        val presentationIds = manager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).map { it.displayId }
        return manager.displays.map {
            CompanionPlacement.DisplayFacts(
                id = it.displayId,
                presentation = it.displayId in presentationIds,
                private = (it.flags and Display.FLAG_PRIVATE) != 0
            )
        }
    }

    private fun show(to: Target) {
        val ok = when (to) {
            is Target.Presentation -> showPresentation(to.displayId)
            is Target.Activity -> showActivity(to.displayId)
            Target.None -> false
        }
        if (ok) {
            setTarget(to)
        } else {
            Log.w(TAG, "Companion couldn't be shown at $to; not trying it again until the game restarts")
            failed += to
            handler.post { reconcile("retry elsewhere") }
        }
    }

    private fun showPresentation(displayId: Int): Boolean {
        val display = displays?.getDisplay(displayId) ?: return false
        val p = CompanionPresentation(activity, display, controller, input)
        p.setOnDismissListener {
            if (presentation === p) { // dismissed by Android (its display went away), not by tearDown()
                presentation = null
                setTarget(Target.None)
                handler.post { reconcile("presentation dismissed") }
            }
        }
        return try {
            p.show()
            presentation = p
            true
        } catch (e: WindowManager.InvalidDisplayException) {
            Log.w(TAG, "Companion display $displayId unavailable", e)
            false
        } catch (e: WindowManager.BadTokenException) {
            Log.w(TAG, "Companion window refused on display $displayId", e)
            false
        }
    }

    private fun showActivity(displayId: Int): Boolean {
        lateinit var created: CompanionActivity.Session
        val s = CompanionActivity.show(activity, displayId, controller, input) {
            if (session === created) {
                Log.i(TAG, "Companion activity closed outside the game")
                session = null
                setTarget(Target.None)
            }
        } ?: return false
        created = s
        session = s
        return true
    }

    private fun tearDown() {
        presentation?.let {
            presentation = null
            it.dismiss()
        }
        session?.let {
            session = null
            CompanionActivity.close(it)
        }
        hidden = false
        setTarget(Target.None)
    }

    private fun setTarget(to: Target) {
        val was = isShowing
        target = to
        if (was != isShowing) onAvailable(isShowing)
    }

    override fun onDisplayAdded(displayId: Int) = reconcile("display $displayId added")

    override fun onDisplayRemoved(displayId: Int) {
        if (target == Target.Presentation(displayId)) tearDown()
        reconcile("display $displayId removed")
    }

    /** Also how a move of the game to another display is noticed. Cheap when nothing changes. */
    override fun onDisplayChanged(displayId: Int) = reconcile("display $displayId changed")

    private companion object {
        const val TAG = "CompanionWindows"
    }
}
