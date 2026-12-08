package com.kirbyletsgo.snesduo.player.menu

import com.kirbyletsgo.snesduo.saves.StateSlots

/** Text for the quick menu. Pure; [format] turns a save time (epoch millis) into a date string. */
object MenuLabels {
    fun title(page: MenuPage): String = when (page) {
        MenuPage.MAIN -> "Paused"
        MenuPage.SAVE -> "Save state"
        MenuPage.LOAD -> "Load state"
        MenuPage.RESET -> "Reset the game?"
        MenuPage.OVERWRITE -> "Overwrite this slot?"
        MenuPage.ACHIEVEMENTS -> "Achievements"
    }

    fun label(item: MenuItem, format: (Long) -> String): String = when (item) {
        MenuItem.Resume -> "Resume"
        MenuItem.SaveState -> "Save state"
        MenuItem.LoadState -> "Load state"
        is MenuItem.FastForward -> "Fast-forward speed: ${item.speed}×"
        is MenuItem.Aspect -> "Aspect: ${item.mode.label}"
        is MenuItem.IntegerScale -> "Integer scaling: ${if (item.on) "On" else "Off"}"
        MenuItem.Reset -> "Reset"
        MenuItem.Quit -> "Quit"
        MenuItem.ConfirmReset, is MenuItem.ConfirmOverwrite, MenuItem.Back -> confirmLabel(item)
        is MenuItem.Slot -> slotName(item.info.slot) + " — " + (item.info.savedAt?.let(format) ?: "empty")
        is MenuItem.Ra -> raLabel(item)
    }

    fun slotName(slot: Int) = when (slot) {
        StateSlots.SAFETY -> SAFETY_NAME
        StateSlots.SAFETY_PREVIOUS -> "$SAFETY_NAME (previous session)"
        else -> "Slot $slot"
    }

    /** How the safety state ([StateSlots.SAFETY]) is called in the menu and notices. */
    const val SAFETY_NAME = "Before a pack changed the game"

    private fun raLabel(item: MenuItem.Ra): String = when (item) {
        MenuItem.Achievements -> "Achievements"
        is MenuItem.Achievement -> item.row.title
    }

    private fun confirmLabel(item: MenuItem): String = when (item) {
        MenuItem.ConfirmReset -> "Reset (unsaved progress is lost)"
        is MenuItem.ConfirmOverwrite -> "Overwrite slot ${item.slot}"
        else -> "Cancel"
    }
}
