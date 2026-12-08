package com.kirbyletsgo.snesduo.packs

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Test

class BundledStateTest {
    private val file = File(Files.createTempDirectory("state").toFile(), "bundled-packs.json")

    @Test
    fun roundTripsAndDefaultsWhenMissingOrBroken() {
        assertEquals(BundledState.EMPTY, BundledState.read(file))
        val state = BundledState(7L, mapOf("a.zip" to "ab12"), mapOf("a" to "ff00"), setOf("b"))
        BundledState.write(file, state)
        assertEquals(state, BundledState.read(file))
        file.writeText("{ not json")
        assertEquals(BundledState.EMPTY, BundledState.read(file))
    }
}
