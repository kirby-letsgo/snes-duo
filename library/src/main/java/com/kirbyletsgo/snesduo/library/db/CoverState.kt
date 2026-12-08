package com.kirbyletsgo.snesduo.library.db

/** Values of `game.coverState`. Rows from before Plan 7 hold 0, [NONE]. */
object CoverState {
    /** No cover yet: Scrape library looks for one. */
    const val NONE = 0

    /** A cover is cached at `coverPath`. */
    const val SET = 1

    /** The player removed the cover: Scrape library leaves the game alone until it's reset. */
    const val REMOVED = 2

    /** ScreenScraper has nothing usable: Scrape library checks only the artwork folder for it until it's reset. */
    const val NOT_FOUND = 3
}
