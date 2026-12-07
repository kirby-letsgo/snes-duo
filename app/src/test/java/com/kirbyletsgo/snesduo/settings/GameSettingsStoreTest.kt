package com.kirbyletsgo.snesduo.settings

import com.kirbyletsgo.snesduo.library.db.GameSettingsDao
import com.kirbyletsgo.snesduo.library.db.GameSettingsEntity
import com.kirbyletsgo.snesduo.player.AspectMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GameSettingsStoreTest {
    private class FakeDao : GameSettingsDao {
        val rows = MutableStateFlow<Map<Long, GameSettingsEntity>>(emptyMap())

        override suspend fun get(crc32: Long): GameSettingsEntity? {
            val row = rows.value[crc32]
            yield() // let a concurrent writer in between a read and its write
            return row
        }

        override fun observe(crc32: Long): Flow<GameSettingsEntity?> = rows.map { it[crc32] }

        override suspend fun upsert(settings: GameSettingsEntity) {
            rows.value = rows.value + (settings.crc32 to settings)
        }
    }

    private val dao = FakeDao()
    private val store = GameSettingsStore(dao)

    @Test fun `overrides are set one field at a time`() = runTest {
        store.setAspect(7, AspectMode.STRETCH)
        store.setIntegerScale(7, true)
        assertEquals(GameSettingsEntity(7, "STRETCH", true), store.get(7))
        store.setAspect(7, null)
        assertEquals(GameSettingsEntity(7, null, true), store.observe(7).first())
    }

    @Test fun `no row means no overrides`() = runTest {
        assertNull(store.get(1))
    }

    @Test fun `video settings use overrides when present`() {
        val global = GlobalSettings(aspect = AspectMode.FOUR_THREE, integerScale = false)
        assertEquals(VideoSettings(AspectMode.FOUR_THREE, false), VideoSettings.resolve(global, null))
        assertEquals(
            VideoSettings(AspectMode.PIXEL_PERFECT, false),
            VideoSettings.resolve(global, GameSettingsEntity(1, aspect = "PIXEL_PERFECT"))
        )
        assertEquals(
            VideoSettings(AspectMode.FOUR_THREE, true),
            VideoSettings.resolve(global, GameSettingsEntity(1, aspect = "JUNK", integerScale = true))
        )
    }

    @Test fun `concurrent changes to different fields both survive`() = runTest {
        launch { store.setAspect(5, AspectMode.STRETCH) }
        launch { store.setIntegerScale(5, true) }
        testScheduler.advanceUntilIdle()
        assertEquals(GameSettingsEntity(5, "STRETCH", true), store.get(5))
    }

    @Test fun `the chosen pack is stored without touching video overrides`() = runTest {
        store.setAspect(9, AspectMode.STRETCH)
        store.setPackId(9, "demo-pack")
        assertEquals(GameSettingsEntity(9, "STRETCH", null, "demo-pack"), store.get(9))
        store.setPackId(9, null)
        assertNull(store.get(9)?.packId)
    }
}
