package com.kirbyletsgo.snesduo.ui.library.shelf

import com.kirbyletsgo.snesduo.AppGraph
import com.kirbyletsgo.snesduo.library.db.GameEntity

/** [ShelfData] over the app's database, save folders and installed packs. */
class AppShelfData(private val graph: AppGraph) : ShelfData {
    private val loader by lazy { ShelfDetailsLoader(graph.savesRoot, graph.packs) }

    override suspend fun details(game: GameEntity): ShelfDetails =
        loader.load(game, graph.gameSettings.get(game.crc32)?.packId)
}
