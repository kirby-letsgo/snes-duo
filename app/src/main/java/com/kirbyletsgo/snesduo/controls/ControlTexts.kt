package com.kirbyletsgo.snesduo.controls

/** What the Controls page is capturing a key for. */
sealed interface CaptureTarget {
    data class Button(val bit: Int) : CaptureTarget

    data class Action(val action: HotkeyAction) : CaptureTarget

    data object HotkeyButton : CaptureTarget
}

/** Messages for the Controls page. Pure. */
object ControlTexts {
    fun targetName(target: Target): String = when (target) {
        is Target.Button -> "SNES ${KeyNames.gameButton(target.bit)}"
        is Target.Action -> KeyNames.actionName(target.action)
    }

    fun moved(moved: Moved?): String? = moved?.let {
        if (it.keyCode == 0) {
            "${targetName(it.to)} is now unassigned"
        } else {
            "${targetName(it.to)} moved to ${KeyNames.name(it.keyCode)}"
        }
    }

    fun unassigned(actions: List<HotkeyAction>): String? =
        if (actions.isEmpty()) null else "Unassigned: " + actions.joinToString(", ") { KeyNames.actionName(it) }

    fun refusal(reason: Refusal): String = when (reason) {
        Refusal.BACK_KEY -> "Back always opens the quick menu"
        Refusal.IS_HOTKEY_BUTTON -> "That's the hotkey button"
        Refusal.WOULD_LEAVE_BUTTON_EMPTY ->
            "That button is used by a SNES button. Give this action a single button first, then it can swap."
        Refusal.NO_HOTKEY_BUTTON -> "Set a hotkey button first"
    }

    fun captureTitle(target: CaptureTarget): String = when (target) {
        is CaptureTarget.Button -> "Press a button for SNES ${KeyNames.gameButton(target.bit)}"
        is CaptureTarget.Action -> "Press a button for ${KeyNames.actionName(target.action)}"
        CaptureTarget.HotkeyButton -> "Press the hotkey button"
    }

    fun captureHint(target: CaptureTarget, hotkeySet: Boolean): String {
        val combo = if (target is CaptureTarget.Action &&
            hotkeySet
        ) {
            ", or hold the hotkey button and press another"
        } else {
            ""
        }
        return "Press a button$combo. Hold any button for 2 seconds to cancel. Back or a tap outside also cancels."
    }
}
