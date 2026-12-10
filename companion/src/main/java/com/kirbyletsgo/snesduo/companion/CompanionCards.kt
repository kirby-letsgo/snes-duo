package com.kirbyletsgo.snesduo.companion

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val CardBackground = Color(0xFF1E2230)
private val CardBorder = Color(0xFFE5A54B)
private val CardText = Color(0xFFF1F1F1)
private val CardMuted = Color(0xFFB8BCC8)

/** A readable card on the companion screen: [title], [lines], and an optional touch [button]. */
@Composable
fun CompanionCard(
    title: String,
    lines: List<String>,
    modifier: Modifier = Modifier,
    button: Pair<String, () -> Unit>? = null
) {
    Column(
        modifier
            .widthIn(max = 480.dp)
            .fillMaxWidth()
            .background(CardBackground, RoundedCornerShape(12.dp))
            .border(2.dp, CardBorder, RoundedCornerShape(12.dp))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        BasicText(title, style = TextStyle(color = CardText, fontSize = 20.sp, fontWeight = FontWeight.Bold))
        lines.forEach { BasicText(it, style = TextStyle(color = CardMuted, fontSize = 16.sp)) }
        button?.let { (label, onClick) ->
            Box(
                Modifier
                    .background(CardBorder, RoundedCornerShape(8.dp))
                    .clickable(onClick = onClick)
                    .padding(horizontal = 24.dp, vertical = 14.dp)
            ) {
                BasicText(label, style = TextStyle(color = Color.Black, fontSize = 18.sp, fontWeight = FontWeight.Bold))
            }
        }
    }
}

/** The card for a pack that couldn't be loaded. */
@Composable
fun PackProblemCard(packName: String, problem: PackProblem, modifier: Modifier = Modifier) =
    CompanionCard("$packName can't be shown", listOf("${problem.file}: ${problem.message}"), modifier)

/** The card over a running pack whose script failed. A [ScriptFailure.switchedOff] one has no Retry. */
@Composable
fun ScriptFailureCard(failure: ScriptFailure, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    if (failure.switchedOff) {
        CompanionCard("Companion stopped", listOf(failure.message, "Restart the game to try again."), modifier)
        return
    }
    val why = if (failure.paused) listOf("It failed three times in a row.") else emptyList()
    CompanionCard(
        title = if (failure.paused) "Companion script stopped" else "Companion script error",
        lines = listOf(failure.message) + why,
        modifier = modifier,
        button = if (failure.paused) "Retry" to onRetry else null
    )
}
