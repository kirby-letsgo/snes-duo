package com.kirbyletsgo.snesduo.companion

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** The module builds and its unit tests see the real org.json (not Android's stub). */
class ModuleSmokeTest {
    @Test
    fun orgJsonIsReal() {
        assertEquals(3, JSONObject("""{"a":3}""").getInt("a"))
    }
}
