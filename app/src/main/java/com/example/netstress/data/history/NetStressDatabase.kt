package com.example.netstress.data.history

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [TestRunEntity::class], version = 1, exportSchema = false)
abstract class NetStressDatabase : RoomDatabase() {
    abstract fun testRunDao(): TestRunDao

    companion object {
        fun create(context: Context): NetStressDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                NetStressDatabase::class.java,
                "netstress_history.db"
            ).build()
        }
    }
}
