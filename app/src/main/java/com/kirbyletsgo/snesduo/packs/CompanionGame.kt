package com.kirbyletsgo.snesduo.packs

import com.kirbyletsgo.snesduo.companion.runtime.CartMap
import com.kirbyletsgo.snesduo.library.db.GameEntity

/** What the companion needs to know about the game being played. [packChoice]: game_settings.packId. */
data class CompanionGame(
    val crc32: Long,
    val title: String,
    val headerTitle: String,
    val cartMap: CartMap,
    val packChoice: String?
) {
    companion object {
        fun of(crc32: Long, game: GameEntity?, packChoice: String?) = CompanionGame(
            crc32 = crc32,
            title = game?.title.orEmpty(),
            headerTitle = game?.headerTitle.orEmpty(),
            cartMap = cartMap(game?.mapMode, game?.chip),
            packChoice = packChoice
        )

        /** From the library's header fields (MapMode names, SnesHeader chip names). */
        fun cartMap(mapMode: String?, chip: String?): CartMap = when {
            chip == "SA-1" || mapMode == "SA1" -> CartMap.SA1
            chip == "Super FX" -> CartMap.SUPERFX
            mapMode == "LOROM" || mapMode == "EXLOROM" -> CartMap.LOROM
            mapMode == "HIROM" || mapMode == "EXHIROM" -> CartMap.HIROM
            else -> CartMap.NONE // S-DD1, SPC7110: their RAM goes through the chip; mem.sram still works
        }
    }
}
