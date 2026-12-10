package com.kirbyletsgo.snesduo.ui.library.shelf

import android.view.KeyEvent
import com.kirbyletsgo.snesduo.companion.PackChoices
import com.kirbyletsgo.snesduo.packs.PackChoiceRow
import com.kirbyletsgo.snesduo.packs.PackChoiceRows

/** One line of the second-screen pack chooser. */
sealed interface ChooserItem {
    data class Choice(val row: PackChoiceRow) : ChooserItem

    /** "Import pack (.zip)…": opens the import on the other screen. */
    data object Import : ChooserItem
}

/**
 * The pack chooser on the second screen, for game [crc32]. [items] is null while the installed packs are read.
 * [selected] is the stored choice as the chooser marks it ([PackChoiceRows.selected]); [highlight] is the controller's
 * line. [confirmDelete] is the pack a delete is being asked for, with [deleteHighlighted] false (Cancel) at first.
 */
data class ChooserState(
    val crc32: Long,
    val title: String,
    val items: List<ChooserItem>? = null,
    val selected: String? = null,
    val highlight: Int = 0,
    val confirmDelete: PackChoiceRow? = null,
    val deleteHighlighted: Boolean = false,
    val message: String? = null
) {
    val highlighted: ChooserItem? get() = items?.getOrNull(highlight)
}

/** The chooser's controller logic, pure: each key gives the next state and maybe a command for the shelf. */
object ShelfChooser {
    enum class Key {
        UP,
        DOWN,
        LEFT,
        RIGHT,
        A,
        B,
        Y;

        /** Moves act on press and repeat; buttons act on release. */
        val isMove: Boolean get() = this == UP || this == DOWN || this == LEFT || this == RIGHT
    }

    sealed interface Command {
        data class Apply(val packId: String?) : Command

        data class Delete(val row: PackChoiceRow) : Command

        data object Import : Command

        data object Back : Command
    }

    data class Result(val state: ChooserState, val command: Command? = null)

    /** The chooser key for a raw key code (the library passes events before ControllerNav translates them). */
    fun keyFor(keyCode: Int): Key? = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP -> Key.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> Key.DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> Key.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> Key.RIGHT
        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_START,
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> Key.A
        KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> Key.B
        KeyEvent.KEYCODE_BUTTON_Y -> Key.Y
        else -> null
    }

    /**
     * [state] with the installed packs: [PackChoiceRows] plus the import line. The first load highlights the stored
     * choice; a reload (after a delete) keeps the highlighted position.
     */
    fun loaded(state: ChooserState, choices: PackChoices, packId: String?): ChooserState {
        val rows = PackChoiceRows.build(choices)
        val items = rows.map { ChooserItem.Choice(it) } + ChooserItem.Import
        val selected = PackChoiceRows.selected(rows, packId)
        val highlight = if (state.items == null) {
            rows.indexOfFirst { it.value == selected }.coerceAtLeast(0)
        } else {
            state.highlight.coerceIn(0, items.lastIndex)
        }
        return state.copy(items = items, selected = selected, highlight = highlight, confirmDelete = null)
    }

    fun onKey(state: ChooserState, key: Key): Result {
        val items = state.items ?: return if (key == Key.B) Result(state, Command.Back) else Result(state)
        state.confirmDelete?.let { return onConfirmKey(state, it, key) }
        return when (key) {
            Key.UP -> Result(state.copy(highlight = (state.highlight - 1).coerceAtLeast(0)))
            Key.DOWN -> Result(state.copy(highlight = (state.highlight + 1).coerceAtMost(items.lastIndex)))
            Key.LEFT, Key.RIGHT -> Result(state)
            Key.A -> press(state)
            Key.B -> Result(state, Command.Back)
            Key.Y -> askDelete(state)
        }
    }

    /** A tap on line [index]: highlight it and press A. */
    fun tap(state: ChooserState, index: Int): Result =
        if (state.confirmDelete != null) Result(state) else onKey(state.copy(highlight = index), Key.A)

    /** A tap on line [index]'s Delete: highlight it and press Y. */
    fun tapDelete(state: ChooserState, index: Int): Result =
        if (state.confirmDelete != null) Result(state) else onKey(state.copy(highlight = index), Key.Y)

    /** A tap on the confirm box's Delete ([delete]) or Cancel button. */
    fun tapConfirm(state: ChooserState, delete: Boolean): Result = onKey(state.copy(deleteHighlighted = delete), Key.A)

    private fun press(state: ChooserState): Result = when (val item = state.highlighted) {
        is ChooserItem.Choice ->
            Result(state.copy(selected = item.row.value, message = null), Command.Apply(item.row.value))
        ChooserItem.Import -> Result(state, Command.Import)
        null -> Result(state)
    }

    private fun askDelete(state: ChooserState): Result {
        val row = (state.highlighted as? ChooserItem.Choice)?.row?.takeIf { it.deletable } ?: return Result(state)
        return Result(state.copy(confirmDelete = row, deleteHighlighted = false))
    }

    private fun onConfirmKey(state: ChooserState, row: PackChoiceRow, key: Key): Result = when (key) {
        Key.LEFT -> Result(state.copy(deleteHighlighted = false))
        Key.RIGHT -> Result(state.copy(deleteHighlighted = true))
        Key.A -> if (state.deleteHighlighted) {
            Result(state.copy(confirmDelete = null), Command.Delete(row))
        } else {
            Result(state.copy(confirmDelete = null))
        }
        Key.B -> Result(state.copy(confirmDelete = null))
        Key.UP, Key.DOWN, Key.Y -> Result(state)
    }
}
