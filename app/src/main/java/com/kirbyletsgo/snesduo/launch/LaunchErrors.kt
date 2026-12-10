package com.kirbyletsgo.snesduo.launch

import java.io.FileNotFoundException

/** What the library says when a game can't be started. Pure; the raw exception goes to the log, never the player. */
object LaunchErrors {
    /** [error] came from [GameLauncher.prepare] for the game called [title]. */
    fun prepareFailed(title: String, error: Throwable): String = when {
        error.causes().any { it is SecurityException } ->
            "Couldn't open $title: SNES Duo lost access to its folder. In Folders, remove the folder and add it again."
        error is IllegalArgumentException ->
            "Couldn't open $title: it isn't a SNES ROM (.sfc or .smc, or a .zip with one inside)."
        error is FileNotFoundException ->
            "Couldn't open $title: the file is gone. Rescan, or add its folder again in Folders."
        else -> "Couldn't open $title. Check the file is still in its ROM folder, then Rescan."
    }

    const val PLAYER_FAILED = "Couldn't start the player. Try again, or restart SNES Duo."

    private fun Throwable.causes(): Sequence<Throwable> = generateSequence(this) { it.cause }.take(MAX_CAUSES)

    private const val MAX_CAUSES = 8
}
