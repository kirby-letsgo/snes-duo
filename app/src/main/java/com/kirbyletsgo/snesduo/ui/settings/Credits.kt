package com.kirbyletsgo.snesduo.ui.settings

/**
 * One entry on Settings › About › Credits & licenses (spec §2). [license] and [licenseFile] (the full text, under
 * `assets/licenses/`) are set for code the app contains; services and research sources only get thanks.
 * [noticeFile] (also under `assets/licenses/`) holds the component's own copyright notice when the license text is
 * a generic one (LGPL 2.1, MPL 2.0); the license page shows it first.
 */
data class Credit(
    val name: String,
    val note: String,
    val url: String,
    val license: String? = null,
    val licenseFile: String? = null,
    val noticeFile: String? = null
)

/** Who SNES Duo builds on and thanks. NOTICE and README.md's Credits section list the same. */
object Credits {
    const val SOURCE_URL = "https://github.com/kirby-letsgo/snes-duo"
    const val LICENSES_DIR = "licenses"
    private const val GPL = "GPL v3"
    private const val GPL_FILE = "GPL-3.0.txt"
    private const val MIT = "MIT"
    private const val APACHE = "Apache 2.0"
    private const val APACHE_FILE = "Apache-2.0.txt"

    val software: List<Credit> = listOf(
        Credit("SNES Duo", "This app.", SOURCE_URL, GPL, GPL_FILE),
        Credit(
            "bsnes",
            "byuu/Near and contributors. Runs the games.",
            "https://github.com/bsnes-emu/bsnes",
            "GPL v3; libco and nall: ISC",
            "bsnes.txt"
        ),
        Credit(
            "SPC_DSP and snes_ntsc",
            "Shay Green (blargg). The sound chip and the NTSC filter inside bsnes.",
            "https://github.com/bsnes-emu/bsnes/tree/master/bsnes/sfc/dsp",
            "LGPL 2.1 or later (used under GPL v3)",
            "LGPL-2.1.txt",
            noticeFile = "blargg.txt"
        ),
        Credit(
            "SameBoy",
            "Lior Halphon. Super Game Boy support inside bsnes.",
            "https://github.com/LIJI32/SameBoy",
            "MIT (Expat)",
            "sameboy.txt"
        ),
        Credit(
            "LZMA SDK",
            "Igor Pavlov. Archive decoding inside bsnes.",
            "https://www.7-zip.org/sdk.html",
            "Public domain",
            "lzma-sdk.txt"
        ),
        Credit(
            "libretro API",
            "The RetroArch team. The interface between SNES Duo and bsnes.",
            "https://github.com/libretro/RetroArch",
            MIT,
            "libretro-h.txt"
        ),
        Credit(
            "gba-duo",
            "khumam. The inspiration for SNES Duo, and the origin of its companion pack format and of code adapted " +
                "from it.",
            "https://github.com/khumam/gba-duo",
            GPL,
            GPL_FILE
        ),
        Credit("Lua 5.4", "Lua.org, PUC-Rio. Runs companion-pack scripts.", "https://www.lua.org", MIT, "lua.txt"),
        Credit(
            "rcheevos",
            "RetroAchievements.org. Achievements.",
            "https://github.com/RetroAchievements/rcheevos",
            MIT,
            "rcheevos.txt"
        ),
        Credit(
            "LZ4",
            "Yann Collet. Compresses the rewind history.",
            "https://github.com/lz4/lz4",
            "BSD 2-Clause",
            "lz4.txt"
        ),
        Credit("OkHttp and Okio", "Square. Network requests.", "https://square.github.io/okhttp/", APACHE, APACHE_FILE),
        Credit(
            "Public Suffix List",
            "Mozilla and the list's contributors. Bundled in OkHttp, which uses it to match cookies to domains.",
            "https://publicsuffix.org",
            "MPL 2.0",
            "MPL-2.0.txt",
            noticeFile = "publicsuffix.txt"
        ),
        Credit(
            "Android Jetpack",
            "Google and the Android Open Source Project. Compose, Room, DataStore and the other AndroidX libraries.",
            "https://developer.android.com/jetpack",
            APACHE,
            APACHE_FILE
        ),
        Credit("Kotlin and kotlinx.coroutines", "JetBrains.", "https://kotlinlang.org", APACHE, APACHE_FILE)
    )

    val thanks: List<Credit> = listOf(
        Credit(
            "RetroAchievements",
            "The achievement sets, the server, and the community that makes them.",
            "https://retroachievements.org"
        ),
        Credit("ScreenScraper", "The cover-art database behind Scrape library.", "https://www.screenscraper.fr")
    )

    val research: List<Credit> = listOf(
        Credit(
            "Data Crystal",
            "RAM maps: Chrono Trigger, Super Mario Kart, Super Mario RPG, Yoshi's Island.",
            "https://datacrystal.tcrf.net"
        ),
        Credit("TASVideos", "Super Castlevania IV and Super Mario Kart resources.", "https://tasvideos.org"),
        Credit("SMW Central", "Super Mario World RAM map.", "https://www.smwcentral.net"),
        Credit("P.JBoy", "Super Metroid RAM map.", "https://patrickjohnston.org"),
        Credit("Kejardon", "Super Metroid RAM map.", "https://jathys.zophar.net/supermetroid/kejardon/RAMMap.txt"),
        Credit("sm-json-data", "Super Metroid room data.", "https://github.com/vg-json-data/sm-json-data"),
        Credit("VARIA Randomizer", "Super Metroid event list.", "https://github.com/theonlydude/RandomMetroidSolver"),
        Credit("robob27", "Super Metroid EmoTracker autotracking.", "https://github.com/robob27/sm_robob27"),
        Credit(
            "z3randomizer",
            "A Link to the Past RAM and save labels.",
            "https://github.com/KatDevsGames/z3randomizer"
        ),
        Credit("snesrev/zelda3", "A Link to the Past reimplementation.", "https://github.com/snesrev/zelda3"),
        Credit(
            "brunovalads",
            "Yoshi's Island disassembly.",
            "https://github.com/brunovalads/yoshisisland-disassembly"
        ),
        Credit(
            "Arnethegreat",
            "Yoshi's Island practice hack references.",
            "https://github.com/Arnethegreat/yoshisisland-practice-hack"
        ),
        Credit("guiguilegui", "Super Mario Kart Lua scripts.", "https://github.com/guiguilegui/SuperMarioKart"),
        Credit("smkdan", "Super Mario Kart notes.", "https://smkdan.eludevisibility.org/smk.html"),
        Credit("Almar's Guides", "Super Castlevania IV Pro Action Replay codes.", "https://almarsguides.com")
    )
}

/** Texts of the credits page. */
internal object CreditsTexts {
    fun about(versionName: String): String =
        "SNES Duo $versionName is free software under the GNU General Public License v3: you can share " +
            "and change it. Its complete source code, bsnes included, is at ${Credits.SOURCE_URL} and " +
            "attached to every release."

    const val NO_GAMES = "No games are included. Super Nintendo, SNES and the game names are trademarks of their " +
        "owners; SNES Duo isn't affiliated with or endorsed by Nintendo."
    const val LOADING = "Loading…"
    const val UNREADABLE = "Couldn't read this license text."
}

/**
 * Splits a license text into paragraphs for a list the D-pad scrolls: blank lines separate them, a paragraph's hard
 * line breaks become spaces (the texts are wrapped for 80 columns, the screen isn't), and `----` rules are dropped.
 */
internal object LicenseText {
    private val rule = Regex("-{4,}")
    private val paragraphBreak = Regex("\n[ \t]*\n")
    private val lineBreak = Regex("[ \t]*\n[ \t]*")

    fun paragraphs(text: String): List<String> = text.replace("\r\n", "\n")
        .lines()
        .filterNot { rule.matches(it.trim()) }
        .joinToString("\n")
        .split(paragraphBreak)
        .map { it.trim().replace(lineBreak, " ") }
        .filter { it.isNotEmpty() }
}
