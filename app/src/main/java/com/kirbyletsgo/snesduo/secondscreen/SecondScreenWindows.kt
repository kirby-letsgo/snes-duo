package com.kirbyletsgo.snesduo.secondscreen

import android.app.Activity
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.WindowManager
import com.kirbyletsgo.snesduo.player.companion.CompanionPlacement
import com.kirbyletsgo.snesduo.player.companion.CompanionPlacement.Step
import com.kirbyletsgo.snesduo.player.companion.CompanionPlacement.Target

/**
 * Keeps one window on a display [activity] isn't on ([CompanionPlacement]): a [HostedPresentation] from
 * [newPresentation] on another display or, only when [activityWindows] is given and the activity is on a secondary
 * display, an activity window on the main display. Follows displays as they come and go: hidden while the activity is
 * stopped (HOME), closed when its display goes away, opened again (or moved) when a display is added or the activity
 * changes display. A window Android takes away is re-placed, at most a few times per target
 * ([CompanionPlacement.Retries]) until the next [onStart]. [onAvailable] says whether the window is on screen
 * ([isShowing]). Every placement decision is logged under [Labels.tag] with the displays it was based on. Main thread
 * only.
 *
 * The owner MUST call [close] from its onDestroy: a Presentation left open leaks the activity's window, and an
 * activity window may hold the owner through its content.
 */
class SecondScreenWindows(
    private val activity: Activity,
    private val labels: Labels,
    private val newPresentation: (Display) -> HostedPresentation,
    private val activityWindows: ActivityWindows? = null,
    private val onAvailable: (Boolean) -> Unit = {},
    private val clock: () -> Long = SystemClock::uptimeMillis
) : DisplayManager.DisplayListener {
    /** How the log names things: its [tag], the activity owning the window ([owner]) and the [window]. */
    data class Labels(val tag: String, val owner: String, val window: String)

    /** Opens the window as an activity on the main display ([Target.Activity]). */
    fun interface ActivityWindows {
        /** Starts it on [displayId]; null if Android refused. [events] arrive later, on the main thread. */
        fun show(displayId: Int, events: ActivityEvents): ActivityWindow?
    }

    /** What the owner hears about a window that is an activity. */
    interface ActivityEvents {
        /** Started (true) or stopped (false), e.g. HOME pressed on its display. */
        fun onVisible(visible: Boolean)

        /** Finished without the owner asking (Android or the player closed it). */
        fun onLost()
    }

    /** A shown activity window. */
    interface ActivityWindow {
        /** Behind other tasks while the owner is stopped. */
        fun sendToBack()

        /** Back to the front (started again if Android destroyed it meanwhile). */
        fun raise()

        fun close()
    }

    private val displays = activity.getSystemService(DisplayManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var target: Target = Target.None
    private var presentation: HostedPresentation? = null
    private var activityWindow: ActivityWindow? = null

    /** Targets Android refused or kept taking away; tried again after the owner comes back ([onStart]). */
    private val failed = mutableSetOf<Target>()
    private val retries = CompanionPlacement.Retries()
    private var opened = false
    private var started = true

    /** The activity window is stopped (e.g. HOME on its display) while it's still the window. */
    private var activityStopped = false
    private var reported = false

    /** Robolectric can't put the owner on a secondary display; tests set its display here. */
    internal var ownerDisplayForTest: Int? = null

    /** True while the window is on screen: not while the owner is stopped (a Presentation is hidden then). */
    val isShowing: Boolean
        get() = when (target) {
            Target.None -> false
            is Target.Activity -> !activityStopped
            is Target.Presentation -> started
        }

    /** True between [open] and [close]. */
    val isOpen: Boolean get() = opened

    /**
     * Shows the window if there is another display; false when there's none. With [started] false (the owner is in
     * the background) nothing opens until [onStart]. May be called again after [close].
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
        activityWindow?.sendToBack()
        report()
    }

    /**
     * Runs [action] once the window's first frame is on screen ([HostedPresentation.afterFirstFrame]), or at once
     * when there's no presentation (one display, or an activity window).
     */
    fun afterFirstFrame(timeoutMs: Long, action: () -> Unit) {
        presentation?.afterFirstFrame(timeoutMs, action) ?: action()
    }

    fun onStart() {
        started = true
        failed.clear()
        retries.reset()
        presentation?.let(::showAgain)
        activityWindow?.raise()
        if (opened) reconcile("start")
        report()
    }

    /** Shows a Presentation we hid in [onStop] again, unless it ended or its display went away meanwhile. */
    private fun showAgain(p: HostedPresentation) {
        if (!p.hiddenByUs) return
        // Not p.isShowing: Dialog.isShowing() is false after hide() too. isEnded is set by a dismiss (onStop).
        if (!p.isEnded && p.display.isValid) {
            p.show() // after our hide() this only makes the window visible again
        } else {
            Log.i(labels.tag, "The ${labels.window} presentation ended while the ${labels.owner} was stopped")
            tearDown()
        }
    }

    private fun reconcile(reason: String) {
        if (!opened || activity.isFinishing || activity.isDestroyed) return
        val ownerDisplay = ownerDisplayId()
        val facts = displayFacts()
        val desired = CompanionPlacement.choose(
            ownerDisplay,
            CompanionPlacement.candidates(facts),
            current = target,
            failed = failed,
            activityFallback = activityWindows != null
        )
        val step = CompanionPlacement.step(target, desired, started)
        if (step != Step.Keep || reason == "open") {
            val placed = "${labels.window} $target -> $desired ($step)"
            Log.i(labels.tag, "$reason: ${labels.owner} on $ownerDisplay, displays $facts, $placed")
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
     * The owner window's display (its decor view's once attached; Activity.display otherwise). peekDecorView: reading
     * decorView would create the decor, breaking requestWindowFeature when [open] runs in onCreate.
     */
    private fun ownerDisplayId(): Int = ownerDisplayForTest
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
            Log.w(labels.tag, "The ${labels.window} couldn't be shown at $to; not trying it again until a restart")
            failed += to
            handler.post { reconcile("retry elsewhere") }
        }
    }

    private fun showPresentation(displayId: Int): Boolean {
        val display = displays?.getDisplay(displayId) ?: return false
        val p = newPresentation(display)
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
            Log.w(labels.tag, "The ${labels.window} window was refused on display $displayId", error)
            p.release() // onCreate ran but no onStop will follow
            return false
        }
        presentation = p
        return true
    }

    private fun showActivity(displayId: Int): Boolean {
        val windows = activityWindows ?: return false
        activityStopped = false
        lateinit var created: ActivityWindow
        val events = object : ActivityEvents {
            override fun onVisible(visible: Boolean) {
                if (activityWindow !== created) return
                activityStopped = !visible
                report()
            }

            override fun onLost() {
                if (activityWindow !== created) return
                activityWindow = null
                closedByPlayer(Target.Activity(displayId))
            }
        }
        created = windows.show(displayId, events) ?: return false
        activityWindow = created
        return true
    }

    /**
     * The activity window finished without the owner asking: only the player (or a task removal they made) does
     * that, since Android destroying it for memory doesn't finish it. The player's choice stands: that target isn't
     * used again until the next [onStart]. A Presentation can't be told apart (a dismiss is always Android's: its
     * display went away), so it keeps re-place-with-cap.
     */
    private fun closedByPlayer(at: Target) {
        Log.i(labels.tag, "The ${labels.window} activity at $at was closed by the player; not reopening it yet")
        failed += at
        setTarget(Target.None)
        handler.post { reconcile("${labels.window} activity closed by the player") }
    }

    /** Android took the window at [at] away: re-place it, unless that keeps happening there. */
    private fun lost(at: Target, reason: String) {
        if (retries.lost(at, clock())) {
            Log.w(labels.tag, "The ${labels.window} keeps losing its window at $at; not using it until a restart")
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
        activityWindow?.let {
            activityWindow = null
            it.close()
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

    /** Also how a move of the owner to another display is noticed. Cheap when nothing changes. */
    override fun onDisplayChanged(displayId: Int) = reconcile("display $displayId changed")
}
