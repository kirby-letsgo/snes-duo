package com.kirbyletsgo.snesduo.packs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PackVersionTest {
    @Test
    fun comparesCorePartsNumerically() {
        assertTrue(PackVersion.compare("1.10.0", "1.9.0") > 0)
        assertTrue(PackVersion.compare("1.0", "1.0.1") < 0)
        assertEquals(0, PackVersion.compare("1.0", "1.0.0"))
        assertTrue(PackVersion.compare("0.0.0", "1") < 0)
    }

    @Test
    fun followsSemverPrereleasePrecedence() {
        assertTrue(PackVersion.compare("1.0.0", "1.0.0-beta") > 0) // a release beats its prerelease
        assertTrue(PackVersion.compare("1.0.0-beta", "1.0.0-alpha") > 0)
        assertTrue(PackVersion.compare("1.0.0-alpha.1", "1.0.0-alpha") > 0) // more identifiers win
        assertTrue(PackVersion.compare("1.0.0-alpha.10", "1.0.0-alpha.9") > 0) // numeric identifiers numerically
        assertTrue(PackVersion.compare("1.0.0-2", "1.0.0-alpha") < 0) // numeric below alphanumeric
        assertTrue(PackVersion.compare("1.0.1-alpha", "1.0.0") > 0)
    }

    @Test
    fun ignoresBuildMetadata() {
        assertEquals(0, PackVersion.compare("1.0.0+x", "1.0.0"))
        assertEquals(0, PackVersion.compare("1.0.0-beta+exp.sha.5114f85", "1.0.0-beta"))
        assertTrue(PackVersion.compare("1.0.1+old", "1.0.0+new") > 0)
    }

    @Test
    fun unparsableVersionsRankLowest() {
        assertTrue(PackVersion.compare("0.0.1", "banana") > 0) // a bundled update beats a junk imported version
        assertTrue(PackVersion.compare("v2", "1.0.0") < 0)
        assertTrue(PackVersion.compare("1..0", "0.0.0") < 0)
        assertTrue(PackVersion.compare("1.0.0-", "0.1") < 0)
        assertEquals(0, PackVersion.compare("banana", "v2"))
    }
}
