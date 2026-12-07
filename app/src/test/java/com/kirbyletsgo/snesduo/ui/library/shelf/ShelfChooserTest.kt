package com.kirbyletsgo.snesduo.ui.library.shelf

import android.view.KeyEvent
import com.kirbyletsgo.snesduo.companion.PackChoices
import com.kirbyletsgo.snesduo.companion.PackManifest
import com.kirbyletsgo.snesduo.packs.PACK_NONE
import com.kirbyletsgo.snesduo.ui.library.shelf.ShelfChooser.Command
import com.kirbyletsgo.snesduo.ui.library.shelf.ShelfChooser.Key
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ShelfChooserTest {
    private fun m(id: String) = PackManifest.parse(
        """{"id":"$id","name":"${id.uppercase()}","version":"1.0","formatVersion":3,"match":{"title":["X"]}}"""
    )

    private val choices = PackChoices(exact = listOf(m("a")), mayWork = emptyList(), others = listOf(m("c")))

    /** Items: 0 Automatic (A), 1 No companion, 2 A 1.0, 3 C 1.0, 4 Import. */
    private fun loaded(packId: String? = null) = ShelfChooser.loaded(ChooserState(1, "Game"), choices, packId)

    private fun ChooserState.press(vararg keys: Key): ShelfChooser.Result =
        keys.fold(ShelfChooser.Result(this)) { r, k -> ShelfChooser.onKey(r.state, k) }

    @Test fun `loading lists the rows plus import and highlights the stored choice`() {
        val state = loaded("c")
        assertEquals(5, state.items!!.size)
        assertEquals(ChooserItem.Import, state.items!!.last())
        assertEquals("c", state.selected)
        assertEquals(3, state.highlight)
        assertEquals(0, loaded().highlight)
    }

    @Test fun `a chosen pack that's gone marks automatic`() {
        val state = loaded("gone")
        assertNull(state.selected)
        assertEquals(0, state.highlight)
    }

    @Test fun `moves stay inside the list`() {
        assertEquals(0, loaded().press(Key.UP).state.highlight)
        assertEquals(4, loaded().press(Key.DOWN, Key.DOWN, Key.DOWN, Key.DOWN, Key.DOWN).state.highlight)
    }

    @Test fun `A applies the highlighted choice and marks it`() {
        val result = loaded().press(Key.DOWN, Key.A)
        assertEquals(Command.Apply(PACK_NONE), result.command)
        assertEquals(PACK_NONE, result.state.selected)
        assertEquals(Command.Apply(null), loaded("c").press(Key.UP, Key.UP, Key.UP, Key.A).command)
    }

    @Test fun `Y asks before deleting, with Cancel highlighted`() {
        val asked = loaded().press(Key.DOWN, Key.DOWN, Key.Y).state
        assertEquals("a", asked.confirmDelete?.value)
        assertFalse(asked.deleteHighlighted)
        val cancelled = ShelfChooser.onKey(asked, Key.A)
        assertNull(cancelled.command)
        assertNull(cancelled.state.confirmDelete)
        assertNull(ShelfChooser.onKey(asked, Key.B).state.confirmDelete)
        val deleted = asked.press(Key.RIGHT, Key.A)
        assertEquals(Command.Delete(asked.confirmDelete!!), deleted.command)
        assertNull(deleted.state.confirmDelete)
        assertNull(asked.press(Key.RIGHT, Key.LEFT, Key.A).command)
    }

    @Test fun `Y on automatic or none does nothing`() {
        assertNull(loaded().press(Key.Y).state.confirmDelete)
        assertNull(loaded().press(Key.DOWN, Key.Y).state.confirmDelete)
    }

    @Test fun `the last line imports and B goes back`() {
        val last = loaded().press(Key.DOWN, Key.DOWN, Key.DOWN, Key.DOWN)
        assertEquals(Command.Import, ShelfChooser.onKey(last.state, Key.A).command)
        assertEquals(Command.Back, loaded().press(Key.B).command)
    }

    @Test fun `while loading only B does anything`() {
        val loading = ChooserState(1, "Game")
        assertEquals(Command.Back, ShelfChooser.onKey(loading, Key.B).command)
        assertEquals(ShelfChooser.Result(loading), ShelfChooser.onKey(loading, Key.A))
    }

    @Test fun `taps highlight then press`() {
        assertEquals(Command.Apply("c"), ShelfChooser.tap(loaded(), 3).command)
        assertEquals("a", ShelfChooser.tapDelete(loaded(), 2).state.confirmDelete?.value)
        val asked = ShelfChooser.tapDelete(loaded(), 2).state
        assertEquals(Command.Delete(asked.confirmDelete!!), ShelfChooser.tapConfirm(asked, delete = true).command)
        assertNull(ShelfChooser.tapConfirm(asked, delete = false).command)
    }

    @Test fun `controller keys map to chooser keys`() {
        assertEquals(Key.UP, ShelfChooser.keyFor(KeyEvent.KEYCODE_DPAD_UP))
        assertEquals(Key.A, ShelfChooser.keyFor(KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(Key.A, ShelfChooser.keyFor(KeyEvent.KEYCODE_DPAD_CENTER))
        assertEquals(Key.B, ShelfChooser.keyFor(KeyEvent.KEYCODE_BUTTON_B))
        assertEquals(Key.B, ShelfChooser.keyFor(KeyEvent.KEYCODE_BACK))
        assertEquals(Key.Y, ShelfChooser.keyFor(KeyEvent.KEYCODE_BUTTON_Y))
        assertNull(ShelfChooser.keyFor(KeyEvent.KEYCODE_BUTTON_X))
    }
}
