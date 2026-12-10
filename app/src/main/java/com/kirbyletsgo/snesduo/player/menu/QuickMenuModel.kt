package com.kirbyletsgo.snesduo.player.menu

import android.view.KeyEvent
import com.kirbyletsgo.snesduo.achievements.AchievementRow
import com.kirbyletsgo.snesduo.player.AspectMode
import com.kirbyletsgo.snesduo.saves.SlotInfo
import com.kirbyletsgo.snesduo.saves.StateSlots

enum class MenuPage { MAIN, SAVE, LOAD, RESET, OVERWRITE, ACHIEVEMENTS, QUIT }

sealed interface MenuItem {
    data object Resume : MenuItem

    data object SaveState : MenuItem

    data object LoadState : MenuItem

    data class FastForward(val speed: Int) : MenuItem

    data class Aspect(val mode: AspectMode) : MenuItem

    data class IntegerScale(val on: Boolean) : MenuItem

    data object Reset : MenuItem

    data object Quit : MenuItem

    data class Slot(val info: SlotInfo) : MenuItem

    data object ConfirmReset : MenuItem

    data class ConfirmOverwrite(val slot: Int) : MenuItem

    data object ConfirmQuit : MenuItem

    /** Cancel on a confirm page: back one level. */
    data object Back : MenuItem

    /** The only row of an empty page (no achievements): back one level. */
    data object BackToMenu : MenuItem

    /** RetroAchievements items, listed only while the game has a session ([MenuValues.ra]). */
    sealed interface Ra : MenuItem

    data object Achievements : Ra

    data class Achievement(val row: AchievementRow) : Ra
}

/** What the player should do after a key or tap. */
sealed interface MenuEffect {
    data object None : MenuEffect

    /** Close the menu and resume. */
    data object Close : MenuEffect

    data class SaveState(val slot: Int) : MenuEffect

    data class LoadState(val slot: Int) : MenuEffect

    data object CycleFastForward : MenuEffect

    data object CycleAspect : MenuEffect

    data object ToggleIntegerScale : MenuEffect

    data object Reset : MenuEffect

    data object Quit : MenuEffect
}

/**
 * The values the menu shows. [safety]: the safety states ([StateSlots.SAFETY_STATES]); saved ones can be loaded.
 * [ra]: the game's RetroAchievements, or null without a session (then no RetroAchievements items).
 */
data class MenuValues(
    val ffSpeed: Int,
    val aspect: AspectMode,
    val integerScale: Boolean,
    val slots: List<SlotInfo>,
    val safety: List<SlotInfo> = emptyList(),
    val ra: RaMenu? = null
)

/** [emptySlot]: the Load page's empty slot the player just chose (the menu says so); null otherwise. */
data class QuickMenuState(val page: MenuPage, val items: List<MenuItem>, val selected: Int, val emptySlot: Int? = null)

/**
 * The quick menu as a state machine: D-pad up/down move, A / D-pad centre / Enter activate, B / BACK go back (closing
 * from the main page). Taps call [select]. Setting items keep the menu open and report an effect; the player applies it
 * and sets [values] so the labels update (the selected item stays selected). Main thread only.
 */
class QuickMenuModel(initial: MenuValues) {
    var values: MenuValues = initial
        set(value) {
            field = value
            val current = state.items.getOrNull(state.selected)
            val again = items(page).indexOf(current)
            state = build(page, if (again >= 0) again else state.selected)
        }

    private var page = MenuPage.MAIN
    private var overwriteSlot = 0

    var state: QuickMenuState = build(MenuPage.MAIN, 0)
        private set

    /**
     * Held-key repeats ([repeatCount] > 0) only keep scrolling with up/down; they never confirm, go back or close, so
     * holding A can't walk through a confirm page.
     */
    fun onKey(keyCode: Int, repeatCount: Int = 0): MenuEffect = when {
        keyCode == KeyEvent.KEYCODE_DPAD_UP -> move(-1)
        keyCode == KeyEvent.KEYCODE_DPAD_DOWN -> move(1)
        repeatCount > 0 -> MenuEffect.None
        keyCode in CONFIRM_KEYS -> select(state.selected)
        keyCode in BACK_KEYS -> back()
        else -> MenuEffect.None
    }

    /** Opens the quit confirm page directly (the Exit hotkey); Cancel goes on to the main page. */
    fun confirmQuit() {
        open(MenuPage.QUIT)
    }

    fun select(index: Int): MenuEffect {
        val item = state.items.getOrNull(index) ?: return MenuEffect.None
        state = state.copy(selected = index)
        return activate(item)
    }

    private fun activate(item: MenuItem): MenuEffect = when (item) {
        MenuItem.Resume -> MenuEffect.Close
        MenuItem.SaveState -> open(MenuPage.SAVE)
        MenuItem.LoadState -> open(MenuPage.LOAD)
        is MenuItem.FastForward -> MenuEffect.CycleFastForward
        is MenuItem.Aspect -> MenuEffect.CycleAspect
        is MenuItem.IntegerScale -> MenuEffect.ToggleIntegerScale
        MenuItem.Reset -> open(MenuPage.RESET)
        MenuItem.Quit -> open(MenuPage.QUIT)
        is MenuItem.Slot -> slotEffect(item.info)
        MenuItem.ConfirmReset, MenuItem.ConfirmQuit, is MenuItem.ConfirmOverwrite -> confirm(item)
        MenuItem.Back, MenuItem.BackToMenu -> back()
        is MenuItem.Ra -> activateRa(item)
    }

    /** The "do it" item of a confirm page. */
    private fun confirm(item: MenuItem): MenuEffect = when (item) {
        MenuItem.ConfirmReset -> MenuEffect.Reset
        MenuItem.ConfirmQuit -> MenuEffect.Quit
        is MenuItem.ConfirmOverwrite -> confirmOverwrite(item.slot)
        else -> MenuEffect.None
    }

    private fun activateRa(item: MenuItem.Ra): MenuEffect = when (item) {
        MenuItem.Achievements -> open(MenuPage.ACHIEVEMENTS)
        is MenuItem.Achievement -> MenuEffect.None
    }

    /** Saving over an occupied slot asks first (the confirm page starts on Cancel). */
    private fun slotEffect(info: SlotInfo): MenuEffect = when {
        page == MenuPage.SAVE && info.savedAt != null -> {
            overwriteSlot = info.slot
            open(MenuPage.OVERWRITE)
        }
        page == MenuPage.SAVE -> MenuEffect.SaveState(info.slot)
        info.savedAt != null -> MenuEffect.LoadState(info.slot)
        else -> {
            state = state.copy(emptySlot = info.slot)
            MenuEffect.None
        }
    }

    private fun confirmOverwrite(slot: Int): MenuEffect {
        page = MenuPage.SAVE
        state = build(MenuPage.SAVE, values.slots.indexOfFirst { it.slot == slot })
        return MenuEffect.SaveState(slot)
    }

    private fun open(next: MenuPage): MenuEffect {
        page = next
        // Destructive confirm pages start on Cancel.
        state = build(next, if (next in CONFIRM_PAGES) 1 else 0)
        return MenuEffect.None
    }

    private fun back(): MenuEffect {
        if (page == MenuPage.MAIN) return MenuEffect.Close
        if (page == MenuPage.OVERWRITE) {
            page = MenuPage.SAVE
            state = build(MenuPage.SAVE, values.slots.indexOfFirst { it.slot == overwriteSlot })
            return MenuEffect.None
        }
        val from = PAGE_ITEMS.getValue(page)
        page = MenuPage.MAIN
        val main = items(MenuPage.MAIN)
        state = build(MenuPage.MAIN, main.indexOf(from).coerceAtLeast(0))
        return MenuEffect.None
    }

    private fun move(step: Int): MenuEffect {
        val count = state.items.size
        if (count > 0) state = state.copy(selected = (state.selected + step + count) % count, emptySlot = null)
        return MenuEffect.None
    }

    private fun build(page: MenuPage, selected: Int): QuickMenuState {
        val items = items(page)
        return QuickMenuState(page, items, selected.coerceIn(0, maxOf(0, items.lastIndex)))
    }

    private fun items(page: MenuPage): List<MenuItem> = when (page) {
        MenuPage.MAIN -> mainItems()
        MenuPage.SAVE -> values.slots.map { MenuItem.Slot(it) }
        MenuPage.LOAD -> (values.slots + values.safety.filter { it.savedAt != null }).map { MenuItem.Slot(it) }
        MenuPage.RESET -> listOf(MenuItem.ConfirmReset, MenuItem.Back)
        MenuPage.OVERWRITE -> listOf(MenuItem.ConfirmOverwrite(overwriteSlot), MenuItem.Back)
        MenuPage.QUIT -> listOf(MenuItem.ConfirmQuit, MenuItem.Back)
        MenuPage.ACHIEVEMENTS ->
            values.ra?.rows.orEmpty().map { MenuItem.Achievement(it) }.ifEmpty { listOf(MenuItem.BackToMenu) }
    }

    private fun mainItems(): List<MenuItem> {
        val ra = values.ra
        return buildList {
            add(MenuItem.Resume)
            add(MenuItem.SaveState)
            add(MenuItem.LoadState)
            if (ra != null) add(MenuItem.Achievements)
            add(MenuItem.FastForward(values.ffSpeed))
            add(MenuItem.Aspect(values.aspect))
            add(MenuItem.IntegerScale(values.integerScale))
            add(MenuItem.Reset)
            add(MenuItem.Quit)
        }
    }

    private companion object {
        val CONFIRM_KEYS = setOf(
            KeyEvent.KEYCODE_BUTTON_A,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER
        )
        val BACK_KEYS = setOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_B)
        val CONFIRM_PAGES = setOf(MenuPage.RESET, MenuPage.OVERWRITE, MenuPage.QUIT)

        /** The main-page item that opens each sub-page. */
        val PAGE_ITEMS = mapOf(
            MenuPage.SAVE to MenuItem.SaveState,
            MenuPage.LOAD to MenuItem.LoadState,
            MenuPage.RESET to MenuItem.Reset,
            MenuPage.OVERWRITE to MenuItem.SaveState,
            MenuPage.QUIT to MenuItem.Quit,
            MenuPage.ACHIEVEMENTS to MenuItem.Achievements
        )
    }
}
