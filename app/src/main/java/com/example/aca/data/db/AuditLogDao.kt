package com.example.aca.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AuditLogDao {
  @Query("SELECT * FROM audit_logs ORDER BY timestampMs DESC, id DESC LIMIT :limit")
  fun observeRecent(limit: Int): Flow<List<AuditLogEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entry: AuditLogEntity): Long

  @Query(
    "DELETE FROM audit_logs WHERE id NOT IN (SELECT id FROM audit_logs ORDER BY timestampMs DESC, id DESC LIMIT :keepCount)"
  )
  suspend fun pruneToMax(keepCount: Int)

  @Query("DELETE FROM audit_logs")
  suspend fun clearAll()

  @Query("SELECT COUNT(*) FROM audit_logs")
  suspend fun count(): Int
}
