package com.kirbyletsgo.snesduo.ui.library.shelf

import com.kirbyletsgo.snesduo.AppGraph
import com.kirbyletsgo.snesduo.library.db.GameEntity
import kotlinx.coroutines.async

/** [ShelfData] over the app's database, save folders and installed packs. */
class AppShelfData(private val graph: AppGraph) : ShelfData {
    private val loader by lazy { ShelfDetailsLoader(graph.savesRoot, graph.packs) }

    override suspend fun details(game: GameEntity): ShelfDetails =
        loader.load(game, graph.gameSettings.get(game.crc32)?.packId)

    override suspend fun packSetup(game: GameEntity): PackSetup = PackSetup(
        graph.packs.choicesFor(game.crc32, game.headerTitle),
        graph.gameSettings.get(game.crc32)?.packId
    )

    // In the app's write scope, so the choice is stored even if the library closes meanwhile.
    override suspend fun choose(crc32: Long, packId: String?) =
        graph.writes.async { graph.gameSettings.setPackId(crc32, packId) }.await()

    override suspend fun delete(packId: String): Boolean = graph.packs.delete(packId)
}
