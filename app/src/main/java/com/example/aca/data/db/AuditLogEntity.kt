package com.example.aca.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "audit_logs")
data class AuditLogEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val timestampMs: Long,
  val source: String,
  val action: String,
  val endpoint: String,
  val targetSummary: String,
  val status: String,
  val verified: Boolean,
  val message: String,
  val durationMs: Long,
)
