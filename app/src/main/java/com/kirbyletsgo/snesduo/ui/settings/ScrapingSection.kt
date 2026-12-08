package com.kirbyletsgo.snesduo.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kirbyletsgo.snesduo.artwork.ScrapeProgress
import com.kirbyletsgo.snesduo.settings.GlobalSettings

/** What Settings › Cover art shows. [screenScraper] false (no dev credentials) hides every ScreenScraper row. */
class ScrapingUi(
    val screenScraper: Boolean,
    val account: String?,
    val progress: ScrapeProgress,
    val actions: ScrapingActions,
    /** Why the last folder picked couldn't be used, shown under the Artwork folder row; null when fine. */
    val folderError: String? = null
)

class ScrapingActions(
    val onPickFolder: () -> Unit,
    val onClearFolder: () -> Unit,
    val onAccount: () -> Unit,
    val onLogOut: () -> Unit,
    val onScrape: () -> Unit,
    val onStop: () -> Unit
)

object ScrapingTexts {
    const val NOTHING_TO_SCRAPE = "Choose an artwork folder to look for covers."
    const val NOTHING_LEFT = "No games are waiting for a cover. Reset one on its Cover page to look again."
    const val FOLDER_NOT_GRANTED =
        "SNES Duo couldn't keep access to that folder. Pick it again, or choose another folder."
    const val LOGIN_NOT_SAVED = "Couldn't store the login on this device. Try again"
    const val ACCOUNT_NOTE =
        "Optional. A free ScreenScraper account gives a bigger daily quota. Its password is stored encrypted on " +
            "this device."
    private const val FOLDER_NOTE =
        "Covers come from your artwork folder (RetroArch thumbnails, ES-DE media, or images named after your ROMs)"

    fun privacy(screenScraper: Boolean): String = if (screenScraper) {
        "$FOLDER_NOTE, then ScreenScraper. Nothing goes online until you scrape; ScreenScraper is sent each " +
            "game's checksums, ROM file name and size."
    } else {
        "$FOLDER_NOTE."
    }

    fun stopLabel(p: ScrapeProgress): String = "Stop scraping (${p.done} of ${p.total})"

    fun summary(p: ScrapeProgress): String? = when {
        !p.ran -> null
        p.total == 0 && p.stopReason != null -> "Stopped: ${p.stopReason}."
        p.total == 0 && !p.running -> NOTHING_LEFT
        else -> buildList {
            add("Found ${p.found} of ${p.total}")
            if (p.notFound > 0) add("${p.notFound} not found")
            if (p.failed > 0) add("${p.failed} failed")
            if (p.stopReason != null) add("Stopped: ${p.stopReason}")
            if (p.cancelled) add("Stopped. Scrape library again to continue")
        }.joinToString(". ") + "."
    }
}

/** The Cover art section of the Settings list. */
fun LazyListScope.scrapingSection(settings: GlobalSettings, ui: ScrapingUi) {
    item { SectionHeader("Cover art") }
    item { NoteText(ScrapingTexts.privacy(ui.screenScraper)) }
    item {
        ValueRow(
            "Artwork folder",
            settings.artworkFolderName ?: "None",
            onClear = ui.actions.onClearFolder.takeIf { settings.artworkFolder != null },
            onClick = ui.actions.onPickFolder
        )
    }
    ui.folderError?.let { text -> item { ErrorText(text) } }
    if (ui.screenScraper) {
        item {
            ValueRow(
                "ScreenScraper account",
                ui.account ?: "Not logged in",
                onClear = ui.actions.onLogOut.takeIf { ui.account != null },
                onClick = ui.actions.onAccount
            )
        }
        item { NoteText(ScrapingTexts.ACCOUNT_NOTE) }
    }
    val canScrape = settings.artworkFolder != null || ui.screenScraper
    item {
        when {
            ui.progress.running -> LinkRow(ScrapingTexts.stopLabel(ui.progress), onClick = ui.actions.onStop)
            canScrape -> LinkRow("Scrape library", onClick = ui.actions.onScrape)
            else -> NoteText(ScrapingTexts.NOTHING_TO_SCRAPE)
        }
    }
    ScrapingTexts.summary(ui.progress)?.let { text -> item { NoteText(text) } }
}

/** Like [NoteText], in the error colour. */
@Composable
private fun ErrorText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
    )
}
