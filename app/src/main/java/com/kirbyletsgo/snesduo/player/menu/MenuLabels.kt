package com.kirbyletsgo.snesduo.player.menu

import com.kirbyletsgo.snesduo.achievements.RaTexts
import com.kirbyletsgo.snesduo.controls.ControlScheme
import com.kirbyletsgo.snesduo.controls.HotkeyAction
import com.kirbyletsgo.snesduo.controls.KeyNames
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
        MenuPage.QUIT -> "Quit the game?"
    }

    /** What quitting costs; also said before the library switches games. */
    const val QUIT_WARNING =
        "Its battery save is written when it quits; progress since your last in-game save or save state is lost."

    const val NO_ACHIEVEMENTS = "This game has no achievements"

    /**
     * The line under [state]'s title, or null: the hotkey hint ([hotkeys], from [hotkeyHint]) on the main page, the
     * quit warning, an empty slot just chosen, or "no achievements" once they've loaded ([ra]) and there are none.
     */
    fun note(state: QuickMenuState, hotkeys: String?, ra: RaMenu?): String? = when (state.page) {
        MenuPage.MAIN -> hotkeys
        MenuPage.QUIT -> QUIT_WARNING
        MenuPage.LOAD -> state.emptySlot?.let { "Slot $it is empty" }
        MenuPage.ACHIEVEMENTS ->
            NO_ACHIEVEMENTS.takeIf { ra != null && ra.rows.isEmpty() && ra.summary != RaTexts.LOADING }
        else -> null
    }

    /** "Select + R1 save · Select + L1 load" from the player's controls; null when neither is assigned. */
    fun hotkeyHint(scheme: ControlScheme): String? = listOfNotNull(
        scheme.actions[HotkeyAction.QUICK_SAVE]?.let { KeyNames.describe(it, scheme.hotkeyButton, "") + " save" },
        scheme.actions[HotkeyAction.QUICK_LOAD]?.let { KeyNames.describe(it, scheme.hotkeyButton, "") + " load" }
    ).joinToString(" · ").ifEmpty { null }

    fun label(item: MenuItem, format: (Long) -> String): String = when (item) {
        MenuItem.Resume -> "Resume"
        MenuItem.SaveState -> "Save state"
        MenuItem.LoadState -> "Load state"
        is MenuItem.FastForward -> "Fast-forward speed: ${item.speed}×"
        is MenuItem.Aspect -> "Aspect: ${item.mode.label}"
        is MenuItem.IntegerScale -> "Integer scaling: ${if (item.on) "On" else "Off"}"
        MenuItem.Reset -> "Reset"
        MenuItem.Quit -> "Quit"
        MenuItem.ConfirmReset, is MenuItem.ConfirmOverwrite, MenuItem.ConfirmQuit, MenuItem.Back, MenuItem.BackToMenu ->
            confirmLabel(item)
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
        MenuItem.ConfirmQuit -> "Quit"
        MenuItem.BackToMenu -> "Back"
        else -> "Cancel"
    }
}
