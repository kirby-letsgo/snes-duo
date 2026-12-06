package com.kirbyletsgo.snesduo.packs

import com.kirbyletsgo.snesduo.companion.runtime.CartMap
import org.junit.Assert.assertEquals
import org.junit.Test

class CompanionGameTest {
    @Test fun `cart map follows the chip first, then the map mode`() {
        assertEquals(CartMap.SA1, CompanionGame.cartMap("LOROM", "SA-1"))
        assertEquals(CartMap.SA1, CompanionGame.cartMap("SA1", null))
        assertEquals(CartMap.SUPERFX, CompanionGame.cartMap("LOROM", "Super FX"))
        assertEquals(CartMap.LOROM, CompanionGame.cartMap("LOROM", null))
        assertEquals(CartMap.LOROM, CompanionGame.cartMap("EXLOROM", "DSP"))
        assertEquals(CartMap.HIROM, CompanionGame.cartMap("HIROM", null))
        assertEquals(CartMap.HIROM, CompanionGame.cartMap("EXHIROM", null))
        assertEquals(CartMap.NONE, CompanionGame.cartMap("SPC7110", "SPC7110"))
        assertEquals(CartMap.NONE, CompanionGame.cartMap(null, null))
    }
}
