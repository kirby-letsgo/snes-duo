package com.kirbyletsgo.snesduo.player.companion

import android.app.Activity
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.WindowManager
import com.kirbyletsgo.snesduo.companion.CompanionController
import com.kirbyletsgo.snesduo.player.companion.CompanionPlacement.Step
import com.kirbyletsgo.snesduo.player.companion.CompanionPlacement.Target

/**
 * Puts [controller] on the display the game isn't on ([CompanionPlacement]) and keeps it there as displays come and
 * go: hidden while the game is stopped (HOME), closed when its display goes away, opened again (or moved) when a
 * display is added or the game changes display. A window Android takes away is re-placed, at most a few times per
 * target ([CompanionPlacement.Retries]) until the game's next start. [onAvailable] says whether the companion is on
 * screen ([isShowing]), so the caller only runs the pack's script while it can be seen. Every placement decision is
 * logged with the displays it was based on. Main thread only.
 *
 * The owner MUST call [close] from its onDestroy: a companion activity's session is held statically and reaches the
 * owner's activity through [controller], so a window left open leaks it.
 */
class CompanionWindows(
    private val activity: Activity,
    private val controller: CompanionController,
    private val input: CompanionInput,
    private val onAvailable: (Boolean) -> Unit = {},
    private val clock: () -> Long = SystemClock::uptimeMillis
) : DisplayManager.DisplayListener {
    private val displays = activity.getSystemService(DisplayManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var target: Target = Target.None
    private var presentation: CompanionPresentation? = null
    private var session: CompanionActivity.Session? = null

    /** Targets Android refused or kept taking away; tried again after the game comes back (onStart). */
    private val failed = mutableSetOf<Target>()
    private val retries = CompanionPlacement.Retries()
    private var opened = false
    private var started = true

    /** The companion activity is stopped (e.g. HOME on its display) while it's still the companion's window. */
    private var activityStopped = false
    private var reported = false

    /** Robolectric can't put the game on a secondary display; tests set its display here. */
    internal var gameDisplayForTest: Int? = null

    /** True while the companion is on screen. */
    val isShowing: Boolean get() = target != Target.None && !(target is Target.Activity && activityStopped)

    /**
     * Shows the companion if there is another display; false on a one-display device. With [started] false (the game
     * is in the background) nothing opens until [onStart].
     */
    fun open(started: Boolean = true): Boolean {
        this.started = started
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
        presentation?.hide()
        session?.let(CompanionActivity::sendToBack)
    }

    fun onStart() {
        started = true
        failed.clear()
        retries.reset()
        presentation?.let(::showAgain)
        session?.let { CompanionActivity.raise(activity, it) }
        if (opened) reconcile("start")
    }

    /** Shows a Presentation we hid in [onStop] again, unless it ended or its display went away meanwhile. */
    private fun showAgain(p: CompanionPresentation) {
        if (!p.hiddenByUs) return
        // Not p.isShowing: Dialog.isShowing() is false after hide() too. isEnded is set by a dismiss (onStop).
        if (!p.isEnded && p.display.isValid) {
            p.show() // after our hide() this only makes the window visible again
        } else {
            Log.i(TAG, "Companion presentation ended while the game was stopped")
            tearDown()
        }
    }

    private fun reconcile(reason: String) {
        if (!opened || activity.isFinishing || activity.isDestroyed) return
        val gameDisplay = gameDisplayId()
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

    /**
     * The game window's display (its decor view's once attached; Activity.display otherwise). peekDecorView: reading
     * decorView would create the decor, breaking requestWindowFeature when [open] runs in onCreate.
     */
    private fun gameDisplayId(): Int = gameDisplayForTest
        ?: activity.window?.peekDecorView()?.display?.displayId
        ?: runCatching { activity.display?.displayId }.getOrNull()
        ?: CompanionPlacement.MAIN_DISPLAY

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
                lost(Target.Presentation(displayId), "presentation dismissed")
            }
        }
        val error = try {
            p.show()
            null
        } catch (e: WindowManager.InvalidDisplayException) {
            e
        } catch (e: WindowManager.BadTokenException) {
            e
        }
        if (error != null) {
            Log.w(TAG, "Companion window refused on display $displayId", error)
            p.release() // onCreate ran but no onStop will follow
            return false
        }
        presentation = p
        return true
    }

    private fun showActivity(displayId: Int): Boolean {
        activityStopped = false
        lateinit var created: CompanionActivity.Session
        val events = object : CompanionActivity.Events {
            override fun onVisible(visible: Boolean) {
                if (session !== created) return
                activityStopped = !visible
                report()
            }

            override fun onLost() {
                if (session !== created) return
                session = null
                closedByPlayer(Target.Activity(displayId))
            }
        }
        created = CompanionActivity.show(activity, displayId, controller, input, events) ?: return false
        session = created
        return true
    }

    /**
     * The companion activity finished without the game asking: only the player (or a task removal they made) does
     * that, since Android destroying it for memory doesn't finish it (it's started again on the game's next start).
     * The player's choice stands: that target isn't used again until the game's next onStart. A Presentation can't
     * be told apart (a dismiss is always Android's: its display went away), so it keeps re-place-with-cap.
     */
    private fun closedByPlayer(at: Target) {
        Log.i(TAG, "Companion activity at $at closed by the player; not reopening it until the game restarts")
        failed += at
        setTarget(Target.None)
        handler.post { reconcile("companion activity closed by the player") }
    }

    /** Android took the window at [at] away: re-place it, unless that keeps happening there. */
    private fun lost(at: Target, reason: String) {
        if (retries.lost(at, clock())) {
            Log.w(TAG, "Companion keeps losing its window at $at; not using it until the game restarts")
            failed += at
        }
        setTarget(Target.None)
        handler.post { reconcile(reason) }
    }

    private fun tearDown() {
        presentation?.let {
            presentation = null
            it.dismiss()
            it.release() // dismissing a hidden or never-shown one may not reach onStop
        }
        session?.let {
            session = null
            CompanionActivity.close(it)
        }
        setTarget(Target.None)
    }

    private fun setTarget(to: Target) {
        target = to
        if (to !is Target.Activity) activityStopped = false
        report()
    }

    private fun report() {
        val now = isShowing
        if (now != reported) {
            reported = now
            onAvailable(now)
        }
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
