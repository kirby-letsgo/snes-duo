package com.kirbyletsgo.snesduo.player.companion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LuaValuesTest {
    @Test fun `only strings, numbers and booleans reach Lua`() {
        assertEquals("a", LuaValues.scalar("a"))
        assertEquals(3L, LuaValues.scalar(3))
        assertEquals(3L, LuaValues.scalar(3L))
        assertEquals(1.5, LuaValues.scalar(1.5f))
        assertEquals(true, LuaValues.scalar(true))
        assertNull(LuaValues.scalar(listOf(1)))
        assertNull(LuaValues.scalar(null))
    }
}
