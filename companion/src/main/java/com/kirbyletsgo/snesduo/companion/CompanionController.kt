// Adapted from gba-duo v1.0.5 (https://github.com/khumam/gba-duo), GPL-3.0-or-later.
package com.kirbyletsgo.snesduo.companion

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.kirbyletsgo.snesduo.companion.android.AndroidCompanionPlatform
import com.kirbyletsgo.snesduo.companion.style.Stylesheet
import com.kirbyletsgo.snesduo.companion.tree.CompanionTree
import com.kirbyletsgo.snesduo.companion.ui.CompanionScreen

/**
 * What the companion screen shows, whichever window hosts it: a pack, a message, or a problem card, plus a
 * script-failure card over a pack. Taps that change UI state go to [onUiChange], script calls to [onCall], Retry to
 * [onRetry]; the emulation thread passes them to the pack's Lua. Main thread only.
 */
class CompanionController(private val builtIn: Stylesheet) {
    sealed interface Content {
        data class Message(val title: String, val body: String) : Content

        class Pack(val pack: LoadedPack, val tree: CompanionTree, val platform: AndroidCompanionPlatform) : Content

        data class Problem(val packName: String, val problem: PackProblem) : Content

        /** The host's own screen (e.g. the game's details when it has no pack); it draws everything itself. */
        class Host(val content: @Composable () -> Unit) : Content
    }

    var content: Content by mutableStateOf(Content.Message("No companion pack", "Pick one in the game's ⋮ menu."))
        private set

    var scriptFailure: ScriptFailure? by mutableStateOf(null)
        private set

    /** A note over the pack (e.g. it was made for another version of the game), until the player taps OK. */
    var notice: String? by mutableStateOf(null)
        private set

    fun showNotice(text: String?) {
        notice = text
    }

    var onUiChange: (Map<String, Any?>) -> Unit = {}
    var onCall: (name: String, args: List<Any?>) -> Unit = { _, _ -> }
    var onRetry: () -> Unit = {}
    var onTextFocus: (Boolean) -> Unit = {}

    /** One of the pack's text fields is being edited (the game must not take focus back meanwhile). */
    var isEditingText: Boolean by mutableStateOf(false)
        private set

    /** A text field gained (true) or lost (false) focus: recorded, then passed to the host's [onTextFocus]. */
    fun textFocusChanged(editing: Boolean) {
        isEditingText = editing
        onTextFocus(editing)
    }

    /** A host window going away releases its [onTextFocus] [hook] (only if it's still the installed one). */
    fun releaseTextFocus(hook: (Boolean) -> Unit) {
        if (onTextFocus === hook) {
            onTextFocus = {}
            isEditingText = false
        }
    }

    /** The shown pack's tree, or null. */
    val tree: CompanionTree? get() = (content as? Content.Pack)?.tree

    /** The current UI state (`ui` in Lua), or empty without a pack. */
    val uiState: Map<String, Any?> get() = tree?.ui ?: emptyMap()

    fun showMessage(title: String, body: String) {
        isEditingText = false
        notice = null
        scriptFailure = null
        content = Content.Message(title, body)
    }

    /** Shows the host's own [content] instead of a pack or message. */
    fun showHost(content: @Composable () -> Unit) {
        isEditingText = false
        notice = null
        scriptFailure = null
        this.content = Content.Host(content)
    }

    fun showProblem(packName: String, problem: PackProblem) {
        isEditingText = false
        notice = null
        scriptFailure = null
        content = Content.Problem(packName, problem)
    }

    fun showPack(pack: LoadedPack) {
        isEditingText = false
        notice = null
        logWarnings(pack.manifest.id, pack.warnings)
        val platform = AndroidCompanionPlatform(
            pack.dir,
            (listOf(builtIn) + pack.styles).flatMap { it.fontFaces },
            pack.atlases
        )
        val tree = CompanionTree(pack.layout, listOf(builtIn), pack.styles, platform::loadImage, platform::rasterize)
        tree.onUiChange = { onUiChange(it) }
        tree.onCall = { name, args -> onCall(name, args) }
        logWarnings(pack.manifest.id, tree.warnings)
        scriptFailure = null
        content = Content.Pack(pack, tree, platform)
    }

    /**
     * A snapshot from the pack's `update()`; its `ui` entry switches pages (politely, see CompanionTree). Page switches
     * use gba-duo's action form, `ui = { navigate = "battle" }` (or `back = true`), not a separate `page` key.
     */
    fun update(values: Map<String, Any?>) {
        val tree = tree ?: return
        val warnings = mutableListOf<String>()
        tree.updateFromScript(values, warnings)
        logWarnings("update() ui", warnings)
    }

    /** What an `actions.*` call returned: the same shape as an `onClick`, minus `call`. */
    fun applyScriptResult(result: Any?) {
        val tree = tree ?: return
        val warnings = mutableListOf<String>()
        tree.perform(Actions.parseScriptResult(result, warnings))
        logWarnings("action result", warnings)
    }

    fun showScriptFailure(failure: ScriptFailure?) {
        scriptFailure = failure
    }

    @Composable
    fun Content() {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val cardModifier = Modifier.padding(16.dp)
            when (val c = content) {
                is Content.Pack -> {
                    CompanionScreen(
                        c.tree,
                        c.platform,
                        onTextFocus = ::textFocusChanged,
                        screen = c.pack.manifest.screen
                    )
                    notice?.let {
                        CompanionCard(
                            c.pack.manifest.name,
                            listOf(it),
                            Modifier.align(Alignment.TopCenter).then(cardModifier),
                            button = "OK" to { notice = null }
                        )
                    }
                    scriptFailure?.let {
                        ScriptFailureCard(it, onRetry, Modifier.align(Alignment.BottomCenter).then(cardModifier))
                    }
                }
                is Content.Problem ->
                    PackProblemCard(c.packName, c.problem, Modifier.align(Alignment.Center).then(cardModifier))
                is Content.Message ->
                    CompanionCard(c.title, listOf(c.body), Modifier.align(Alignment.Center).then(cardModifier))
                is Content.Host -> c.content()
            }
        }
    }

    private fun logWarnings(source: String, warnings: Collection<Any>) {
        // Log is a no-op stub in JVM unit tests (isReturnDefaultValues); runCatching keeps logging from ever throwing.
        for (w in warnings) runCatching { Log.w(TAG, "$source: $w") }
    }

    private companion object {
        const val TAG = "Companion"
    }
}
