package com.kirbyletsgo.snesduo.ui.settings

import org.junit.Assert.assertTrue
import org.junit.Test

class RewindBufferNoteTest {
    @Test fun `the note scales the 64 MB estimate with the chosen size`() {
        assertTrue(rewindBufferNote(64).contains("64 MB of history keeps roughly 7 to 25 minutes"))
        assertTrue(rewindBufferNote(32).contains("32 MB of history keeps roughly 4 to 13 minutes"))
        assertTrue(rewindBufferNote(128).contains("128 MB of history keeps roughly 14 to 50 minutes"))
    }
}
