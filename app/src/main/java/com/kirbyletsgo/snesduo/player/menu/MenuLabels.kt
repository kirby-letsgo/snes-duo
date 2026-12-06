package com.kirbyletsgo.snesduo.player.menu

/** Text for the quick menu. Pure; [format] turns a save time (epoch millis) into a date string. */
object MenuLabels {
    fun title(page: MenuPage): String = when (page) {
        MenuPage.MAIN -> "Paused"
        MenuPage.SAVE -> "Save state"
        MenuPage.LOAD -> "Load state"
        MenuPage.RESET -> "Reset the game?"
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
        is MenuItem.Slot -> "Slot ${item.info.slot} — " + (item.info.savedAt?.let(format) ?: "empty")
        MenuItem.ConfirmReset -> "Reset (unsaved progress is lost)"
        MenuItem.Back -> "Cancel"
    }
}
