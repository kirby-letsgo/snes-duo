package com.kirbyletsgo.snesduo.ui.settings

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.kirbyletsgo.snesduo.BuildConfig
import com.kirbyletsgo.snesduo.ui.ControllerNav
import com.kirbyletsgo.snesduo.ui.library.shelf.HostsShelf
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Settings › About › Credits & licenses (spec §2). The license texts are in `assets/licenses/`. */
class CreditsActivity :
    ComponentActivity(),
    HostsShelf {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val actions = CreditsActions(
            loadLicense = { file ->
                withContext(Dispatchers.IO) {
                    assets.open("${Credits.LICENSES_DIR}/$file").bufferedReader().use { it.readText() }
                }
            },
            onBack = ::finish
        )
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) { CreditsScreen(BuildConfig.VERSION_NAME, actions) }
        }
    }

    // androidx marks ComponentActivity.dispatchKeyEvent @RestrictTo, but overriding it is the intended way.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        ControllerNav.dispatch(event) { super.dispatchKeyEvent(it) }
}

/** [loadLicense] reads `assets/licenses/<file>` off the main thread; [onBack] leaves the page. */
class CreditsActions(val loadLicense: suspend (String) -> String, val onBack: () -> Unit)

/**
 * The version, the source-code offer, every component with its license, and thanks. A on a software row opens its
 * full license; B closes it and focus returns to that row.
 */
@Composable
fun CreditsScreen(versionName: String, actions: CreditsActions) {
    var openName by rememberSaveable { mutableStateOf<String?>(null) }
    var lastName by rememberSaveable { mutableStateOf<String?>(null) }
    // Hoisted, so the list comes back scrolled where it was and the opened row is still on screen.
    val listState = rememberLazyListState()
    val open = Credits.software.firstOrNull { it.name == openName }
    if (open == null) {
        CreditsList(versionName, listState, lastName ?: Credits.software.first().name, actions.onBack) {
            lastName = it.name
            openName = it.name
        }
    } else {
        BackHandler { openName = null }
        LicensePage(open, actions.loadLicense) { openName = null }
    }
}

@Composable
private fun CreditsList(
    versionName: String,
    listState: LazyListState,
    focusName: String,
    onBack: () -> Unit,
    onOpen: (Credit) -> Unit
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos {} // first layout, so the list knows which rows are on screen
        val index = FIRST_SOFTWARE_ITEM + Credits.software.indexOfFirst { it.name == focusName }.coerceAtLeast(0)
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) listState.scrollToItem(index)
        withFrameNanos {} // the row is composed now, so its requester is attached
        focus.requestFocus()
    }
    SettingsScaffold("Credits & licenses", onBack) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), state = listState) {
            item { TopNotes(versionName) }
            item { SectionHeader("Software") }
            items(Credits.software) { credit ->
                val modifier = if (credit.name == focusName) Modifier.focusRequester(focus) else Modifier
                CreditRow(credit, modifier) { onOpen(credit) }
            }
            item { SectionHeader("Thanks") }
            items(Credits.thanks) { CreditRow(it) }
            item { SectionHeader("Research behind the bundled packs") }
            items(Credits.research) { CreditRow(it) }
        }
    }
}

/** The top notes and the "Software" header come before the first software row. */
private const val FIRST_SOFTWARE_ITEM = 2

/**
 * The version, the source-code offer and the no-games note. They take focus as one block, so D-pad up from the
 * first software row scrolls them back on screen.
 */
@Composable
private fun TopNotes(versionName: String) {
    val interaction = remember { MutableInteractionSource() }
    val style = MaterialTheme.typography.bodyMedium
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .focusRing(interaction)
            .focusable(interactionSource = interaction)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(CreditsTexts.about(versionName), Modifier.padding(vertical = 4.dp), style = style, color = color)
        Text(CreditsTexts.NO_GAMES, Modifier.padding(vertical = 4.dp), style = style, color = color)
    }
}

/**
 * A credit: its name and license on top, what it is and its address below. Without [onClick] the row only takes
 * focus, so the D-pad can scroll through the thanks.
 */
@Composable
private fun CreditRow(credit: Credit, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val interaction = remember { MutableInteractionSource() }
    val action = if (onClick == null) {
        Modifier.focusable(interactionSource = interaction)
    } else {
        Modifier.clickable(
            interactionSource = interaction,
            indication = LocalIndication.current,
            role = Role.Button,
            onClick = onClick
        )
    }
    val body = MaterialTheme.typography.bodyMedium
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .focusRing(interaction)
            .then(action)
            .padding(horizontal = 8.dp, vertical = 10.dp)
    ) {
        Row {
            Text(credit.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            credit.license?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        }
        Text(credit.note, style = body, color = dim)
        Text(credit.url, style = body, color = dim)
    }
}

@Composable
private fun LicensePage(credit: Credit, load: suspend (String) -> String, onClose: () -> Unit) {
    val file = checkNotNull(credit.licenseFile) { "${credit.name} has no license file" }
    // remember + LaunchedEffect rather than produceState: lint's ProduceStateDoesNotAssignValue misfires on it (as in
    // CoverBitmaps.rememberCover).
    var paragraphs by remember(file) { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(file) {
        paragraphs = try {
            // The component's own notice (blargg's LGPL modules) comes before the generic license text.
            listOfNotNull(credit.noticeFile, file).flatMap { LicenseText.paragraphs(load(it)) }
        } catch (ignored: IOException) {
            listOf(CreditsTexts.UNREADABLE)
        }
    }
    val first = remember { FocusRequester() }
    LaunchedEffect(paragraphs != null) {
        if (paragraphs != null) {
            withFrameNanos {} // the first paragraph is laid out first
            first.requestFocus()
        }
    }
    SettingsScaffold(credit.name, onClose) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item { NoteText("${credit.license} · ${credit.url}") }
            val loaded = paragraphs
            if (loaded == null) {
                item { NoteText(CreditsTexts.LOADING) }
            } else {
                itemsIndexed(loaded) { index, text ->
                    LicenseParagraph(text, if (index == 0) Modifier.focusRequester(first) else Modifier)
                }
            }
        }
    }
}

/** One paragraph. It takes focus, so the D-pad scrolls the text a paragraph at a time. */
@Composable
private fun LicenseParagraph(text: String, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .focusRing(interaction)
            .focusable(interactionSource = interaction)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    )
}
