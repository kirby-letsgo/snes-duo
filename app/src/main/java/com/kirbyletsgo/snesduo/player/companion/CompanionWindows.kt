package com.kirbyletsgo.snesduo.player.companion

import android.app.Activity
import android.os.SystemClock
import com.kirbyletsgo.snesduo.companion.CompanionController
import com.kirbyletsgo.snesduo.secondscreen.SecondScreenWindows

/**
 * Puts [controller] on the display the game isn't on and keeps it there ([SecondScreenWindows]): a
 * [CompanionPresentation] on another display, or [CompanionActivity] on the main display when the game is on a
 * secondary one; nothing on a one-display device. [onAvailable] says whether the companion is on screen ([isShowing]),
 * so the caller only runs the pack's script while it can be seen. Main thread only.
 *
 * The owner MUST call [close] from its onDestroy: a companion activity's session is held statically and reaches the
 * owner's activity through [controller], so a window left open leaks it.
 */
class CompanionWindows(
    activity: Activity,
    controller: CompanionController,
    input: CompanionInput,
    onAvailable: (Boolean) -> Unit = {},
    clock: () -> Long = SystemClock::uptimeMillis
) {
    private val windows = SecondScreenWindows(
        activity,
        SecondScreenWindows.Labels(TAG, owner = "game", window = "companion"),
        newPresentation = { display -> CompanionPresentation(activity, display, controller, input) },
        activityWindows = SecondScreenWindows.ActivityWindows { displayId, events ->
            showActivity(activity, displayId, controller, input, events)
        },
        onAvailable = onAvailable,
        clock = clock
    )

    /** Robolectric can't put the game on a secondary display; tests set its display here. */
    internal var gameDisplayForTest: Int?
        get() = windows.ownerDisplayForTest
        set(value) {
            windows.ownerDisplayForTest = value
        }

    /** True while the companion is on screen. */
    val isShowing: Boolean get() = windows.isShowing

    /**
     * Shows the companion if there is another display; false on a one-display device. With [started] false (the game
     * is in the background) nothing opens until [onStart].
     */
    fun open(started: Boolean = true): Boolean = windows.open(started)

    fun close() = windows.close()

    fun onStop() = windows.onStop()

    fun onStart() = windows.onStart()

    private companion object {
        const val TAG = "CompanionWindows"

        fun showActivity(
            activity: Activity,
            displayId: Int,
            controller: CompanionController,
            input: CompanionInput,
            events: SecondScreenWindows.ActivityEvents
        ): SecondScreenWindows.ActivityWindow? {
            val relay = object : CompanionActivity.Events {
                override fun onVisible(visible: Boolean) = events.onVisible(visible)

                override fun onLost() = events.onLost()
            }
            val session = CompanionActivity.show(activity, displayId, controller, input, relay) ?: return null
            return object : SecondScreenWindows.ActivityWindow {
                override fun sendToBack() = CompanionActivity.sendToBack(session)

                override fun raise() = CompanionActivity.raise(activity, session)

                override fun close() = CompanionActivity.close(session)
            }
        }
    }
}
