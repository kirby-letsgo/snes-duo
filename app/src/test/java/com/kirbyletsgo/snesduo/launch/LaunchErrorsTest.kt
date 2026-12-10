package com.kirbyletsgo.snesduo.launch

import java.io.FileNotFoundException
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class LaunchErrorsTest {
    @Test fun `a revoked folder grant says to re-add the folder`() {
        val error = IOException("Folder access was revoked", SecurityException("Permission Denial: content://x"))
        assertEquals(
            "Couldn't open Zelda: SNES Duo lost access to its folder. In Folders, remove the folder and add it again.",
            LaunchErrors.prepareFailed("Zelda", error)
        )
    }

    @Test fun `a file that isn't a ROM says so`() {
        val text = LaunchErrors.prepareFailed("Zelda", IllegalArgumentException("No .sfc or .smc file in that zip"))
        assertEquals("Couldn't open Zelda: it isn't a SNES ROM (.sfc or .smc, or a .zip with one inside).", text)
    }

    @Test fun `raw exception text never reaches the player`() {
        val raw = "open failed: ENOENT content://com.android.externalstorage.documents/tree/primary%3ARoms"
        listOf(FileNotFoundException(raw), IOException(raw), IllegalStateException(raw)).forEach {
            assertFalse(LaunchErrors.prepareFailed("Zelda", it).contains("content://"))
        }
        assertEquals(
            "Couldn't open Zelda: the file is gone. Rescan, or add its folder again in Folders.",
            LaunchErrors.prepareFailed("Zelda", FileNotFoundException(raw))
        )
    }
}
