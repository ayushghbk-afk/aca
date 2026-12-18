package com.example.aca.data

import com.example.aca.data.db.AuditLogDao
import com.example.aca.data.db.AuditLogEntity
import com.example.aca.model.ActionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

class AuditRepository(private val dao: AuditLogDao) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val maxEntries = 500

  fun observeRecent(limit: Int = 200): Flow<List<AuditLogEntity>> = dao.observeRecent(limit)

  fun recordAsync(
    source: String,
    action: String,
    endpoint: String,
    targetSummary: String,
    status: ActionStatus,
    verified: Boolean,
    message: String,
    durationMs: Long,
  ) {
    scope.launch {
      record(
        source = source,
        action = action,
        endpoint = endpoint,
        targetSummary = targetSummary,
        status = status,
        verified = verified,
        message = message,
        durationMs = durationMs,
      )
    }
  }

  suspend fun record(
    source: String,
    action: String,
    endpoint: String,
    targetSummary: String,
    status: ActionStatus,
    verified: Boolean,
    message: String,
    durationMs: Long,
  ) {
    dao.insert(
      AuditLogEntity(
        timestampMs = System.currentTimeMillis(),
        source = source,
        action = action,
        endpoint = endpoint,
        targetSummary = targetSummary.take(160),
        status = status.wireValue,
        verified = verified,
        message = message.take(240),
        durationMs = durationMs.coerceAtLeast(0L),
      )
    )
    dao.pruneToMax(maxEntries)
  }

  suspend fun clearAll() {
    dao.clearAll()
  }
}
