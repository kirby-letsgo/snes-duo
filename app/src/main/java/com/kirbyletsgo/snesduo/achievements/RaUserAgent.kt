package com.kirbyletsgo.snesduo.achievements

/**
 * SNES Duo's User-Agent for RetroAchievements, in the format its Hardcore Compliance Requirements ask for:
 * `EmulatorName/version (OS version) core/version`, then rcheevos' own clause.
 */
object RaUserAgent {
    /** bsnes's version (engine/bsnes/bsnes/emulator/emulator.hpp, Emulator::Version). */
    const val BSNES_VERSION = "115"

    fun build(appVersion: String, androidRelease: String, rcheevos: String): String =
        "SNESDuo/$appVersion (Android $androidRelease) bsnes/$BSNES_VERSION $rcheevos"
}
