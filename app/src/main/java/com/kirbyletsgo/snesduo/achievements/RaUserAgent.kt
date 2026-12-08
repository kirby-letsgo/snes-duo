package com.kirbyletsgo.snesduo.achievements

/**
 * SNES Duo's User-Agent for RetroAchievements, in the format its Hardcore Compliance Requirements ask for:
 * `EmulatorName/version (OS version) core/version`, then rcheevos' own clause.
 */
object RaUserAgent {
    /** bsnes's version (engine/bsnes/bsnes/emulator/emulator.hpp, Emulator::Version). */
    const val BSNES_VERSION = "115"

    /** rcheevos' clause for the vendored v12.5.0, used when the native library can't be asked. */
    const val RCHEEVOS_FALLBACK = "rcheevos/12.5"

    /**
     * rcheevos' own clause from [clause] (a native call), or [RCHEEVOS_FALLBACK] when the native library is missing
     * or broken. Never throws, so building the client can't crash the screen that asked for it.
     */
    fun rcheevosClause(clause: () -> String): String = try {
        clause()
    } catch (ignored: LinkageError) {
        RCHEEVOS_FALLBACK
    }

    fun build(appVersion: String, androidRelease: String, rcheevos: String): String =
        "SNESDuo/$appVersion (Android $androidRelease) bsnes/$BSNES_VERSION $rcheevos"
}
