package com.kirbyletsgo.snesduo.library.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        RomFolderEntity::class, GameEntity::class, ScanErrorEntity::class, GameSettingsEntity::class,
        PackConsentEntity::class
    ],
    version = 2,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2)]
)
abstract class LibraryDatabase : RoomDatabase() {
    abstract fun library(): LibraryDao

    abstract fun gameSettings(): GameSettingsDao

    abstract fun packConsent(): PackConsentDao

    companion object {
        /** The app's database. Create once (the app graph holds it). */
        fun create(context: Context): LibraryDatabase =
            Room.databaseBuilder(context.applicationContext, LibraryDatabase::class.java, "library.db").build()
    }
}
