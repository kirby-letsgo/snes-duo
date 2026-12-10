package com.kirbyletsgo.snesduo.ui.library.shelf

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import com.kirbyletsgo.snesduo.companion.PackChoices
import com.kirbyletsgo.snesduo.companion.PackManifest
import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.testing.Screenshots
import com.kirbyletsgo.snesduo.testing.renderToBitmap
import com.kirbyletsgo.snesduo.ui.library.LibraryItem
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Locale
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The shelf at the RP Duo's second screen (640×480 dp, measured) and the Thor's bottom screen (about 472×411 dp,
 * estimated), mdpi so the references stay small. Its own SDK sandbox (34), like the other Compose-rule tests.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34])
class ShelfScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val screenshots = Screenshots()
    private val now = ZonedDateTime.of(2026, 12, 7, 14, 32, 0, 0, ZoneOffset.UTC)
    private val clock = ShelfClock(
        now.toInstant().toEpochMilli(),
        ZoneOffset.UTC,
        is24Hour = true,
        locale = Locale.UK,
        batteryPercent = 87
    )
    private val rpg = LibraryItem.Game(
        GameEntity(
            crc32 = 0x1B8A9625, title = "Super Mario RPG - Legend of the Seven Stars (USA)",
            headerTitle = "Super Mario RPG", country = "USA", video = "NTSC", mapMode = "SA1", chip = "SA-1",
            sramBytes = 8192, battery = true, fileUri = "content://roms/rpg", fileName = "rpg.sfc",
            folderUri = "content://roms", sizeBytes = 4L * 1024 * 1024, lastModified = 0
        )
    )
    private val details = ShelfDetails(
        batterySavedAt = now.minusDays(1).withHour(21).withMinute(5).toInstant().toEpochMilli(),
        newestState = NewestState(3, now.minusMinutes(40).toInstant().toEpochMilli()),
        pack = PackStatus.Automatic("Super Mario RPG")
    )
    private val noTaps = ShelfActions(onPackStatus = {})

    private fun render(content: @Composable () -> Unit): Bitmap =
        compose.renderToBitmap { MaterialTheme(colorScheme = darkColorScheme()) { content() } }

    @Test
    @Config(qualifiers = "w640dp-h480dp-mdpi")
    fun gameOnTheDuo() = screenshots.verify("shelf-game-640x480", render { ShelfScreen(rpg, details, clock, noTaps) })

    @Test
    @Config(qualifiers = "w472dp-h411dp-mdpi")
    fun gameOnTheThor() = screenshots.verify("shelf-game-472x411", render { ShelfScreen(rpg, details, clock, noTaps) })

    @Test
    @Config(qualifiers = "w472dp-h411dp-mdpi")
    fun detailsStillLoading() =
        screenshots.verify("shelf-loading-472x411", render { ShelfScreen(rpg, null, clock, noTaps) })

    @Test
    @Config(qualifiers = "w472dp-h411dp-mdpi")
    fun nothingSelected() = screenshots.verify("shelf-empty-472x411", render { ShelfScreen(null, null, clock, noTaps) })

    @Test
    @Config(qualifiers = "w472dp-h411dp-mdpi")
    fun emptyLibrary() = screenshots.verify(
        "shelf-empty-library-472x411",
        render { ShelfScreen(null, null, clock, noTaps, emptyLibrary = true) }
    )

    /** A running game without a companion pack: the same panel, with a note instead of the pack line. */
    @Test
    @Config(qualifiers = "w472dp-h411dp-mdpi")
    fun gameWithoutPack() = screenshots.verify(
        "shelf-no-pack-472x411",
        render { ShelfScreen(rpg, details, clock, noTaps, packNote = ShelfTexts.NO_PACK_IN_GAME) }
    )

    private val rpgPack = PackManifest.parse(
        """{"id":"smrpg","name":"Super Mario RPG","version":"1.2","formatVersion":3,"match":{"crc32":["1B8A9625"]}}"""
    )
    private val zeldaPack = PackManifest.parse(
        """{"id":"alttp","name":"A Link to the Past","version":"1.0","formatVersion":3,""" +
            """"match":{"crc32":["777AAC2F"]}}"""
    )
    private val chooser = ShelfChooser.loaded(
        ChooserState(rpg.game.crc32, rpg.title),
        PackChoices(listOf(rpgPack), emptyList(), listOf(zeldaPack)),
        packId = null
    ).copy(highlight = 2)

    @Test
    @Config(qualifiers = "w640dp-h480dp-mdpi")
    fun chooserOnTheDuo() =
        screenshots.verify("shelf-chooser-640x480", render { ShelfScreen(rpg, details, clock, noTaps, chooser) })

    @Test
    @Config(qualifiers = "w472dp-h411dp-mdpi")
    fun chooserOnTheThor() =
        screenshots.verify("shelf-chooser-472x411", render { ShelfScreen(rpg, details, clock, noTaps, chooser) })

    @Test
    @Config(qualifiers = "w472dp-h411dp-mdpi")
    fun deleteConfirmOnTheThor() = screenshots.verify(
        "shelf-delete-472x411",
        render {
            val row = (chooser.items!![2] as ChooserItem.Choice).row
            ShelfScreen(rpg, details, clock, noTaps, chooser.copy(confirmDelete = row))
        }
    )

    /** Opened on a game whose stored pack is the last line: that line is highlighted and fully visible at once. */
    @Test
    @Config(qualifiers = "w472dp-h411dp-mdpi")
    fun chooserOpenedOnTheLastPackOnTheThor() = screenshots.verify(
        "shelf-chooser-last-472x411",
        render {
            val onLast = ShelfChooser.loaded(
                ChooserState(rpg.game.crc32, rpg.title),
                PackChoices(listOf(rpgPack), emptyList(), listOf(zeldaPack)),
                packId = zeldaPack.id
            )
            ShelfScreen(rpg, details, clock, noTaps, onLast)
        }
    )

    /** The widest hint row: 12-hour time and the Y hint (the highlight is on a pack that can be deleted). */
    @Test
    @Config(qualifiers = "w472dp-h411dp-mdpi")
    fun chooserWithTwelveHourClockOnTheThor() = screenshots.verify(
        "shelf-chooser-12h-472x411",
        render {
            val twelveHour = clock.copy(is24Hour = false, locale = Locale.US)
            ShelfScreen(rpg, details, twelveHour, noTaps, chooser)
        }
    )
}
