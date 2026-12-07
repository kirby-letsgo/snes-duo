package com.kirbyletsgo.snesduo.companion

/** Every bundled pack's pages, first page first; screenshot tests are generated from it. One block per pack task. */
object BundledPackCases {
    val PAGES: List<Pair<String, String>> = listOf(
        "zelda-alttp" to "items",
        "zelda-alttp" to "status",
        "zelda-alttp" to "dungeons"
    )

    /** Each pack's first page. */
    val FIRST_PAGES: List<Pair<String, String>> get() = PAGES.distinctBy { it.first }
}
