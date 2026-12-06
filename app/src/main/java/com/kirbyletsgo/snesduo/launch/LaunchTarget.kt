package com.kirbyletsgo.snesduo.launch

import java.io.File

/** Everything the player needs to run a game: the staged ROM, its save folder, and who it is. */
data class LaunchTarget(val romFile: File, val saveDir: File, val crc32: Long, val title: String)
