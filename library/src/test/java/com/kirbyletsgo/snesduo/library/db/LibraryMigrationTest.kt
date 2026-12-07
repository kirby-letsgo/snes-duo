package com.kirbyletsgo.snesduo.library.db

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LibraryMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        LibraryDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory()
    )

    @Test fun `v1 to v2 keeps settings and adds packId and pack_consent`() {
        helper.createDatabase(DB, 1).use { db ->
            db.execSQL("INSERT INTO game_settings (crc32, aspect, integerScale) VALUES (42, 'STRETCH', 1)")
        }
        helper.runMigrationsAndValidate(DB, 2, true).use { db ->
            db.query("SELECT aspect, integerScale, packId FROM game_settings WHERE crc32 = 42").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("STRETCH", c.getString(0))
                assertEquals(1, c.getInt(1))
                assertTrue(c.isNull(2))
            }
            db.query("SELECT COUNT(*) FROM pack_consent").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0, c.getInt(0))
            }
        }
    }

    private companion object {
        const val DB = "migration-test.db"
    }
}
