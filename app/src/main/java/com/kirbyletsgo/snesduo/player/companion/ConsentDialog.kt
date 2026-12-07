package com.kirbyletsgo.snesduo.player.companion

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kirbyletsgo.snesduo.companion.PackMatch
import com.kirbyletsgo.snesduo.player.menu.MenuLabels
import com.kirbyletsgo.snesduo.ui.ControllerDialog
import com.kirbyletsgo.snesduo.ui.DialogButton

/** The player's reply to "may this pack change this game?". */
enum class ConsentAnswer {
    ALLOW,
    DENY,

    /** Dismissed (B, BACK, a tap outside) or couldn't be asked: refuse this time, ask again next time. */
    NOT_NOW
}

/**
 * What the player is asked. [warning]: the pack wasn't made for this exact game ([ConsentText.warning]);
 * [remembered]: the answer is stored (false when the pack's files couldn't be fingerprinted, so it lasts this game).
 * [answer] must be called exactly once.
 */
data class ConsentRequest(
    val packName: String,
    val gameTitle: String,
    val warning: String?,
    val remembered: Boolean,
    val answer: (ConsentAnswer) -> Unit
)

/** The consent dialog's words. Pure. */
object ConsentText {
    const val ANOTHER_VERSION =
        "This pack was made for another version of this game; its changes may not be accurate."
    const val NOT_FOR_THIS_GAME = "This pack wasn't made for this game; its changes may break it."

    fun title(packName: String, gameTitle: String): String =
        "Let $packName change ${gameTitle.ifBlank { "this game" }}?"

    /**
     * How the pack fits the game: [match] is the running copy's match for this game, [byTitle] that "Automatic"
     * picked it by header title only. Null for a pack made for this exact game.
     */
    fun warning(match: PackMatch, byTitle: Boolean): String? = when {
        byTitle || match == PackMatch.TITLE -> ANOTHER_VERSION
        match == PackMatch.NONE -> NOT_FOR_THIS_GAME
        else -> null
    }

    fun body(packName: String, remembered: Boolean): String =
        "$packName wants to change this game's memory when you tap it (for example, to equip an item). " +
            "A wrong change can crash the game or spoil a save. Before its first change, a safety save state is " +
            "made (Load state › ${MenuLabels.SAFETY_NAME}). " +
            if (remembered) {
                "You can change your answer in this game's settings."
            } else {
                "The pack's files couldn't be checked, so your answer only lasts until you quit."
            }

    const val LATER = "B: decide later (this tap changes nothing)."
}

/**
 * Asks [request] over the game, which is paused meanwhile. "Don't allow" has focus, so mashing A never grants
 * anything; B, BACK and a tap outside mean "not now". Controller keys are ignored for [ARM_DELAY_MS] and keys held
 * from the game never count ([com.kirbyletsgo.snesduo.ui.KeyArming]).
 */
@Composable
fun ConsentDialog(request: ConsentRequest) {
    ControllerDialog(
        title = ConsentText.title(request.packName, request.gameTitle),
        confirm = DialogButton("Allow") { request.answer(ConsentAnswer.ALLOW) },
        dismiss = DialogButton("Don't allow") { request.answer(ConsentAnswer.DENY) },
        focusDismiss = true,
        armDelayMs = ARM_DELAY_MS,
        onDismiss = { request.answer(ConsentAnswer.NOT_NOW) }
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            request.warning?.let {
                Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
            }
            Text(ConsentText.body(request.packName, request.remembered), style = MaterialTheme.typography.bodyLarge)
            Text(
                ConsentText.LATER,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Long enough that a press meant for the game (or the tap that triggered this) can't answer the dialog. */
const val ARM_DELAY_MS = 600L
