package com.kirbyletsgo.snesduo.ui.library

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.library.db.ScanErrorEntity
import com.kirbyletsgo.snesduo.player.RunningGame
import com.kirbyletsgo.snesduo.player.menu.MenuLabels
import com.kirbyletsgo.snesduo.secondscreen.rememberHasSecondScreen
import com.kirbyletsgo.snesduo.ui.ButtonHint
import com.kirbyletsgo.snesduo.ui.ControllerDialog
import com.kirbyletsgo.snesduo.ui.DialogButton
import com.kirbyletsgo.snesduo.ui.FocusRingWidth
import com.kirbyletsgo.snesduo.ui.NavButton
import com.kirbyletsgo.snesduo.ui.cover.CardCoverSize
import com.kirbyletsgo.snesduo.ui.cover.CoverTexts
import com.kirbyletsgo.snesduo.ui.cover.rememberCover
import com.kirbyletsgo.snesduo.ui.settings.ScrapingTexts
import kotlinx.coroutines.flow.Flow

private const val CARTRIDGE_ASPECT = 1.4f

/** Inset of a cartridge's title and region line from its edges. */
private val LabelPadding = 14.dp

/** The slot in a cartridge's top-right corner for the ⋮ menu (its touch target) or the ! badge, and its inset. */
private val CornerSlot = 48.dp
private val CornerInset = 4.dp

/** Inset of a cover from the card's edge, so the focus ring stays clear of the art. */
private val CoverInset = 6.dp

/** Opacity of the disc behind the ⋮ on a cover. */
private const val MENU_SCRIM_ALPHA = 0.6f

/** A game's ⋮ menu (and X): its companion pack, settings and cover pages. Unreadable files have none. */
private class GameMenu(val onGameSettings: () -> Unit, val onCompanionPack: () -> Unit, val onCover: () -> Unit)

/** The library and its folders page. [busy] is true while a game is being prepared. */
@Composable
fun LibraryApp(
    state: LibraryUiState,
    messages: Flow<String>,
    busy: Boolean,
    actions: LibraryActions,
    tapMode: TapMode = TapMode()
) {
    var showFolders by rememberSaveable { mutableStateOf(false) }
    if (showFolders) {
        LaunchedEffect(Unit) { actions.onFolders() }
        BackHandler { showFolders = false }
        FoldersScreen(
            folders = state.folders,
            onAdd = actions.onAddFolder,
            onRemove = actions.onRemoveFolder,
            onBack = { showFolders = false },
            broken = state.brokenFolders
        )
    } else {
        LibraryScreen(state, messages, busy, actions, tapMode, onShowFolders = { showFolders = true })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibraryScreen(
    state: LibraryUiState,
    messages: Flow<String>,
    busy: Boolean,
    actions: LibraryActions,
    tapMode: TapMode,
    onShowFolders: () -> Unit
) {
    // Saved by key, so an open dialog survives recreation and closes if its game leaves the library.
    var infoCrc by rememberSaveable { mutableStateOf<Long?>(null) }
    var problemUri by rememberSaveable { mutableStateOf<String?>(null) }
    var hasFocus by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(messages, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { messages.collect { snackbar.showSnackbar(it) } }
    }
    Scaffold(
        modifier = Modifier.onFocusChanged { hasFocus = it.hasFocus },
        topBar = {
            TopAppBar(
                title = { Text("SNES Duo") },
                actions = {
                    // Stays enabled while scanning (disabling it would drop its focus); the view model queues it.
                    NavButton("Rescan", actions.onRescan)
                    NavButton("Folders", onShowFolders)
                    NavButton("Settings", actions.onSettings)
                }
            )
        },
        bottomBar = { if (state.items.isNotEmpty()) HintBar(companionHint = rememberHasSecondScreen()) },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            LibraryContent(
                state,
                actions,
                tapMode,
                onInfo = { infoCrc = it.crc32 },
                onProblem = { problemUri = it.fileUri },
                screenHasFocus = { hasFocus }
            )
            if (state.scanning || busy || !state.loaded) {
                LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
            }
        }
    }
    infoCrc?.let { crc -> state.items.gameWithCrc(crc) }?.let {
        GameInfoDialog(it, actions.onGameSettings) { infoCrc = null }
    }
    problemUri?.let { uri -> state.items.errorForFile(uri) }?.let { ProblemDialog(it) { problemUri = null } }
}

private fun List<LibraryItem>.gameWithCrc(crc: Long): GameEntity? =
    firstNotNullOfOrNull { (it as? LibraryItem.Game)?.game?.takeIf { game -> game.crc32 == crc } }

private fun List<LibraryItem>.errorForFile(uri: String): ScanErrorEntity? =
    firstNotNullOfOrNull { (it as? LibraryItem.Unreadable)?.error?.takeIf { error -> error.fileUri == uri } }

/** The controller hints. Companion packs need a second screen, so X's hint only shows with one ([companionHint]). */
@Composable
private fun HintBar(companionHint: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(32.dp)
    ) {
        ButtonHint("A", "Play")
        ButtonHint("Y", "Game info and settings")
        if (companionHint) ButtonHint("X", "Companion pack")
    }
}

@Composable
private fun LibraryContent(
    state: LibraryUiState,
    actions: LibraryActions,
    tapMode: TapMode,
    onInfo: (GameEntity) -> Unit,
    onProblem: (ScanErrorEntity) -> Unit,
    screenHasFocus: () -> Boolean
) {
    val showsGrid = state.loaded && state.folders.isNotEmpty() && state.items.isNotEmpty()
    if (!showsGrid) LaunchedEffect(Unit) { actions.onSelect(null) }
    val empty = state.loaded && state.items.isEmpty() && (state.folders.isEmpty() || !state.scanning)
    LaunchedEffect(empty) { actions.onLibraryEmpty(empty) }
    when {
        !state.loaded -> Unit
        state.folders.isEmpty() -> EmptyLibrary(
            text = "Add a folder with your SNES games (.sfc, .smc or .zip).",
            button = "Add ROM folder",
            onClick = actions.onAddFolder
        )
        state.items.isEmpty() && state.scanning -> EmptyLibrary(text = "Looking for games…", button = null) {}
        state.items.isEmpty() -> EmptyLibrary(
            text = "No SNES games found in your folders.",
            button = "Rescan",
            onClick = actions.onRescan
        )
        else -> CartridgeGrid(state.items, actions, tapMode, onInfo, onProblem, screenHasFocus)
    }
}

@Composable
private fun EmptyLibrary(text: String, button: String?, onClick: () -> Unit) {
    val focus = remember { FocusRequester() }
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (button != null) {
            Spacer(Modifier.height(24.dp))
            NavButton(button, onClick, Modifier.focusRequester(focus), filled = true)
            LaunchedEffect(button) { focus.requestFocus() }
        }
    }
}

@Composable
private fun CartridgeGrid(
    items: List<LibraryItem>,
    actions: LibraryActions,
    tapMode: TapMode,
    onInfo: (GameEntity) -> Unit,
    onProblem: (ScanErrorEntity) -> Unit,
    screenHasFocus: () -> Boolean
) {
    val first = remember { FocusRequester() }
    val grid = remember { FocusRequester() }
    val gridState = rememberLazyGridState()
    // Give the grid focus when it appears, so the D-pad works without touching the screen first. The grid composes its
    // cartridges while it lays out, so wait a frame for the first one to exist.
    LaunchedEffect(Unit) {
        withFrameNanos {}
        first.requestFocus()
    }
    // Coming back from the player can leave nothing focused: put focus back on the first visible cartridge.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (!screenHasFocus()) {
            runCatching { if (gridState.firstVisibleItemIndex == 0) first.requestFocus() else grid.requestFocus() }
        }
    }
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(minSize = 168.dp),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        // A focus group, so requesting focus on the grid enters its first visible cartridge.
        modifier = Modifier.fillMaxSize().focusRequester(grid).focusGroup()
    ) {
        itemsIndexed(items, key = { _, item -> item.key }) { index, item ->
            val modifier = if (index == 0) Modifier.focusRequester(first) else Modifier
            GridCartridge(item, actions, tapMode, onInfo, onProblem, modifier)
        }
    }
}

/**
 * One grid cell. A tap that selects (two screens, [TapMode]) also moves focus here, so the focus ring, the second
 * screen and what A plays always agree. A touch click doesn't move focus by itself, and a clickable only takes focus
 * in keyboard mode, so the grid switches to keyboard mode first.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun GridCartridge(
    item: LibraryItem,
    actions: LibraryActions,
    tapMode: TapMode,
    onInfo: (GameEntity) -> Unit,
    onProblem: (ScanErrorEntity) -> Unit,
    modifier: Modifier
) {
    val requester = remember(item.key) { FocusRequester() }
    val inputMode = LocalInputModeManager.current
    fun select() {
        actions.onSelect(item)
        inputMode.requestInputMode(InputMode.Keyboard)
        runCatching { requester.requestFocus() }
    }
    val tap: (Boolean, () -> Unit) -> Unit = { focused, play ->
        if (tapMode.plays(item.key, focused)) play() else select()
    }
    val cell = modifier.focusRequester(requester)
    when (item) {
        is LibraryItem.Game -> Cartridge(
            item,
            onTap = { focused -> tap(focused) { actions.onPlay(item.game) } },
            onInfo = { onInfo(item.game) },
            menu = GameMenu(
                onGameSettings = { actions.onGameSettings(item.game) },
                onCompanionPack = { actions.onCompanionPack(item.game) },
                onCover = { actions.onCover(item.game) }
            ),
            onSelected = { actions.onSelect(item) },
            modifier = cell
        )
        is LibraryItem.Unreadable -> {
            val show = { onProblem(item.error) }
            Cartridge(
                item,
                onTap = { focused -> tap(focused, show) },
                onInfo = show,
                menu = null,
                onSelected = { actions.onSelect(item) },
                modifier = cell
            )
        }
    }
}

/**
 * A cartridge label: title and region. A plays; a tap plays too, or on two screens first selects ([onTap] decides);
 * Y, or the ⋮ menu on touch, shows details; X opens the companion pack. The focused cartridge is the library's
 * selection ([onSelected]) and gets a thick ring. Unreadable files get a ! badge and explain themselves instead.
 * With a cover the art fills the label ([CartridgeFace]).
 */
@Composable
private fun Cartridge(
    item: LibraryItem,
    onTap: (focused: Boolean) -> Unit,
    onInfo: () -> Unit,
    menu: GameMenu?,
    onSelected: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val select by rememberUpdatedState(onSelected)
    LaunchedEffect(focused, item) { if (focused) select() }
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = { onTap(focused) },
        shape = MaterialTheme.shapes.medium,
        color = if (focused) colors.surfaceContainerHighest else colors.surfaceContainer,
        border = if (focused) BorderStroke(FocusRingWidth, colors.onSurface) else null,
        interactionSource = interaction,
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(CARTRIDGE_ASPECT)
            .onPreviewKeyEvent { event -> cartridgeKey(event.nativeKeyEvent, onInfo, menu?.onCompanionPack) }
    ) {
        CartridgeFace(item, onInfo, menu)
    }
}

/** The cover when the game has one (decoded off the main thread), else the text label. */
@Composable
private fun CartridgeFace(item: LibraryItem, onInfo: () -> Unit, menu: GameMenu?) {
    val image = rememberCover((item as? LibraryItem.Game)?.game?.coverPath, CardCoverSize)
    if (image != null) CoverFace(item, image, onInfo, menu) else TextFace(item, onInfo, menu)
}

/** The box art fills the label; the ⋮ sits in a dark disc in the corner. The title is the image's description. */
@Composable
private fun CoverFace(item: LibraryItem, image: ImageBitmap, onInfo: () -> Unit, menu: GameMenu?) {
    Box(Modifier.fillMaxSize()) {
        Image(
            image,
            contentDescription = item.title,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().padding(CoverInset)
        )
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.scrim.copy(alpha = MENU_SCRIM_ALPHA),
            modifier = Modifier.align(Alignment.TopEnd).padding(CornerInset).size(CornerSlot)
        ) {
            InfoMenu(onInfo, menu)
        }
    }
}

@Composable
private fun TextFace(item: LibraryItem, onInfo: () -> Unit, menu: GameMenu?) {
    val error = item is LibraryItem.Unreadable
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().padding(start = LabelPadding, bottom = LabelPadding)) {
        // The title and the corner slot share a row, so a long title wraps short of the ⋮ instead of running
        // under it, and every title starts at the same height.
        Row(Modifier.fillMaxWidth().weight(1f)) {
            Text(
                item.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(top = LabelPadding).testTag(CartridgeTags.TITLE)
            )
            Box(
                Modifier.padding(top = CornerInset, end = CornerInset).size(CornerSlot),
                contentAlignment = Alignment.Center
            ) {
                if (error) {
                    Text(
                        "!",
                        color = colors.error,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                } else {
                    InfoMenu(onInfo, menu)
                }
            }
        }
        // The region line spans the full width along the bottom.
        Text(
            item.subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = if (error) colors.error else colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp, end = LabelPadding).testTag(CartridgeTags.SUBTITLE)
        )
    }
}

/** Y shows the game's info and X its companion pack, both on release like A. Other keys go on. */
private fun cartridgeKey(native: KeyEvent, onInfo: () -> Unit, onCompanionPack: (() -> Unit)?): Boolean {
    val action = when (native.keyCode) {
        KeyEvent.KEYCODE_BUTTON_Y -> onInfo
        KeyEvent.KEYCODE_BUTTON_X -> onCompanionPack ?: {}
        else -> return false
    }
    if (native.action == KeyEvent.ACTION_UP && !native.isCanceled) action()
    return true
}

/** Test tags for the parts of a cartridge, so layout tests can check they don't overlap. */
internal object CartridgeTags {
    const val TITLE = "cartridge-title"
    const val SUBTITLE = "cartridge-subtitle"
    const val MENU = "cartridge-menu"
}

/** The touch-only ⋮ menu, filling the cartridge's corner slot; the D-pad skips it (Y and X open the same choices). */
@Composable
private fun InfoMenu(onInfo: () -> Unit, menu: GameMenu?) {
    var open by remember { mutableStateOf(false) }
    TextButton(
        onClick = { open = true },
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier.fillMaxSize().focusProperties { canFocus = false }.testTag(CartridgeTags.MENU)
    ) { Text("⋮") }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
        val entry: @Composable (String, () -> Unit) -> Unit = { label, action ->
            DropdownMenuItem(text = { Text(label) }, onClick = {
                open = false
                action()
            })
        }
        if (menu != null) {
            entry("Companion pack", menu.onCompanionPack)
            entry("Game settings", menu.onGameSettings)
            entry("Cover", menu.onCover)
        }
        entry("Game info", onInfo)
    }
}

@Composable
private fun GameInfoDialog(game: GameEntity, onGameSettings: (GameEntity) -> Unit, onDismiss: () -> Unit) {
    ControllerDialog(
        title = game.title,
        confirm = DialogButton("Close", onDismiss),
        dismiss = DialogButton("Game settings") {
            onDismiss()
            onGameSettings(game)
        },
        onDismiss = onDismiss
    ) {
        // Eight short rows always fit, so the dialog needs no D-pad scrolling.
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LibraryItems.info(game).forEach { (label, value) ->
                Row {
                    Text(
                        label,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(120.dp)
                    )
                    Text(value, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

@Composable
private fun ProblemDialog(error: ScanErrorEntity, onDismiss: () -> Unit) {
    ControllerDialog(title = error.fileName, confirm = DialogButton("OK", onDismiss), onDismiss = onDismiss) {
        Text("This file can't be played: ${error.message}", style = MaterialTheme.typography.bodyLarge)
    }
}

/**
 * Offered once, after the first scan that added [games] games. "Not now" has focus, so A-mashing never sends anything
 * online; the text says what scraping sends ([screenScraper]: this build has ScreenScraper).
 */
@Composable
fun CoverOfferDialog(games: Int, screenScraper: Boolean, onAnswer: (find: Boolean) -> Unit) {
    ControllerDialog(
        title = CoverTexts.offerTitle(games),
        confirm = DialogButton("Find covers") { onAnswer(true) },
        dismiss = DialogButton("Not now") { onAnswer(false) },
        focusDismiss = true,
        onDismiss = { onAnswer(false) }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(ScrapingTexts.privacy(screenScraper), style = MaterialTheme.typography.bodyLarge)
            Text(
                CoverTexts.OFFER_LATER,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Asked before starting [next] while [current] is still running. "Keep playing" has focus, so A-mashing is safe. */
@Composable
fun SwitchGameDialog(current: RunningGame, next: GameEntity, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ControllerDialog(
        title = "Quit ${current.title}?",
        confirm = DialogButton("Quit and play ${next.title}", onConfirm),
        dismiss = DialogButton("Keep playing", onDismiss),
        focusDismiss = true,
        onDismiss = onDismiss
    ) {
        Text(
            "${current.title} is still running. ${MenuLabels.QUIT_WARNING}",
            style = MaterialTheme.typography.bodyLarge
        )
    }
}
