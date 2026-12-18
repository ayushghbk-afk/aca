package com.example.aca.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [AuditLogEntity::class], version = 1, exportSchema = false)
abstract class AcaDatabase : RoomDatabase() {
  abstract fun auditLogDao(): AuditLogDao

  companion object {
    @Volatile private var instance: AcaDatabase? = null

    fun getInstance(context: Context): AcaDatabase {
      return instance
        ?: synchronized(this) {
          instance
            ?: Room.databaseBuilder(
                context.applicationContext,
                AcaDatabase::class.java,
                "aca_control.db",
              )
              .fallbackToDestructiveMigration(dropAllTables = true)
              .build()
              .also { instance = it }
        }
    }
  }
}
