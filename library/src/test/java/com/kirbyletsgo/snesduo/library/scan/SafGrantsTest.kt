package com.kirbyletsgo.snesduo.library.scan

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafGrantsTest {
    private val ext = "content://com.android.externalstorage.documents/tree/"
    private val roms = ext + "primary%3AROMs"

    @Test fun `a grant another folder still has is kept`() {
        assertFalse(SafGrants.mayRelease(roms, listOf(roms)))
        assertFalse(SafGrants.mayRelease(roms, listOf(ext + "primary%3AOther", roms)))
    }

    @Test fun `any other uri, nested or not, has its own grant`() {
        assertTrue(SafGrants.mayRelease(roms, emptyList()))
        assertTrue(SafGrants.mayRelease(roms, listOf(ext + "primary%3AROMs%2Fthumbnails")))
        assertTrue(SafGrants.mayRelease(ext + "primary%3AROMs%2Fthumbnails", listOf(roms)))
        assertTrue(SafGrants.mayRelease(roms, listOf(ext + "primary%3A")))
    }
}
