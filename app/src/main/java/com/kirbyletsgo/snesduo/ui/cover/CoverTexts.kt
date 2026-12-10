package com.kirbyletsgo.snesduo.ui.cover

import com.kirbyletsgo.snesduo.artwork.CoverOutcome
import com.kirbyletsgo.snesduo.library.artwork.ScreenScraperRegions
import com.kirbyletsgo.snesduo.library.artwork.SsGame
import com.kirbyletsgo.snesduo.library.db.CoverState
import com.kirbyletsgo.snesduo.library.db.GameEntity

/** Where covers can come from in this setup. */
data class CoverOptions(val folder: Boolean, val screenScraper: Boolean)

/** The Cover page's actions, in order. */
enum class CoverRow(val label: String) {
    FOLDER("Use the artwork folder"),
    SCREENSCRAPER("Find on ScreenScraper"),
    SEARCH("Search ScreenScraper by name…"),
    REMOVE("Remove cover"),
    RESET("Reset (Scrape library looks again)")
}

object CoverTexts {
    const val NO_SOURCE = "No cover. Choose an artwork folder in Settings › Cover art."
    const val NOT_YET = "No cover yet. Find one here, or for every game with Settings › Cover art › Scrape library."
    const val REMOVED = "Cover removed. Scrape library leaves this game alone until you reset it."
    const val UNKNOWN =
        "ScreenScraper has no cover for this ROM. Scrape library checks only your artwork folder until you reset it."
    const val SAVED = "Cover saved on this device."
    const val NO_FOLDER_MATCH = "No matching image in the artwork folder"
    const val NO_SS_MATCH = "ScreenScraper has no box art for this ROM"
    const val NO_RESULTS = "No games found. Try a shorter name."
    const val SKIPPED = "Cover left as it is"
    const val SCRAPE_RUNNING = "Scrape library is running, so ScreenScraper lookups here take turns with it."

    /** Asked once, after the first scan that adds games (covers are never looked for unasked). */
    fun offerTitle(games: Int): String = "Find cover art for $games ${if (games == 1) "game" else "games"}?"

    const val OFFER_LATER = "You can do this any time in Settings › Cover art › Scrape library."
    const val OFFER_STARTED = "Looking for covers. Settings › Cover art shows how it's going."

    fun rows(game: GameEntity, options: CoverOptions): List<CoverRow> = buildList {
        if (options.folder) add(CoverRow.FOLDER)
        if (options.screenScraper) {
            add(CoverRow.SCREENSCRAPER)
            add(CoverRow.SEARCH)
        }
        if (game.coverPath != null) add(CoverRow.REMOVE)
        if (game.coverState != CoverState.NONE) add(CoverRow.RESET)
    }

    fun state(game: GameEntity, options: CoverOptions): String = when (game.coverState) {
        CoverState.SET -> SAVED
        CoverState.REMOVED -> REMOVED
        CoverState.NOT_FOUND -> UNKNOWN
        else -> if (options.folder || options.screenScraper) NOT_YET else NO_SOURCE
    }

    fun outcome(outcome: CoverOutcome): String = when (outcome) {
        CoverOutcome.Found -> "Cover saved"
        is CoverOutcome.NotFound -> if (outcome.byScreenScraper) NO_SS_MATCH else NO_FOLDER_MATCH
        is CoverOutcome.Failed -> outcome.reason
        CoverOutcome.Skipped -> SKIPPED
    }

    /** A search result: its name in the game's region order, noting when it has no box art. */
    fun resultLabel(game: SsGame, chain: List<String>): String {
        val name = ScreenScraperRegions.name(game, chain)
        return if (ScreenScraperRegions.pickBox(game.medias, chain) == null) "$name (no box art)" else name
    }
}
