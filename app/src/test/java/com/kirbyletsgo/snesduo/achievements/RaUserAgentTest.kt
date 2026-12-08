package com.kirbyletsgo.snesduo.achievements

import org.junit.Assert.assertEquals
import org.junit.Test

class RaUserAgentTest {
    @Test fun `follows RetroAchievements' format`() {
        assertEquals(
            "SNESDuo/0.1.0 (Android 14) bsnes/115 rcheevos/12.5",
            RaUserAgent.build("0.1.0", "14", "rcheevos/12.5")
        )
    }

    @Test fun `without the native library the vendored rcheevos version stands in`() {
        assertEquals("rcheevos/12.5.0", RaUserAgent.rcheevosClause { "rcheevos/12.5.0" })
        assertEquals(RaUserAgent.RCHEEVOS_FALLBACK, RaUserAgent.rcheevosClause { throw UnsatisfiedLinkError("none") })
    }
}
