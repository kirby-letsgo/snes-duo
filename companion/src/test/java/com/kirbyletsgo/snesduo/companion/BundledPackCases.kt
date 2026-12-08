package com.kirbyletsgo.snesduo.companion

/** Every bundled pack's pages, first page first; screenshot tests are generated from it. One block per pack task. */
object BundledPackCases {
    val PAGES: List<Pair<String, String>> = listOf(
        "zelda-alttp" to "items",
        "zelda-alttp" to "status",
        "zelda-alttp" to "dungeons",
        "chrono-trigger" to "party",
        "chrono-trigger" to "battle",
        "chrono-trigger" to "items",
        "super-metroid" to "status",
        "super-metroid" to "items",
        "super-metroid" to "map",
        "super-mario-world" to "level",
        "super-mario-world" to "world",
        "super-castlevania-4" to "status",
        "super-castlevania-4" to "boss",
        "super-mario-kart" to "race",
        "super-mario-kart" to "cup",
        "super-mario-kart" to "records",
        "super-mario-rpg" to "party",
        "super-mario-rpg" to "battle",
        "super-mario-rpg" to "gear",
        "yoshis-island" to "level",
        "yoshis-island" to "scores",
        "yoshis-island" to "items"
    )

    /** Each pack's first page. */
    val FIRST_PAGES: List<Pair<String, String>> get() = PAGES.distinctBy { it.first }
}
