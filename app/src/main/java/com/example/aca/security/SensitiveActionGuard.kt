package com.example.aca.security

import com.example.aca.model.ConfirmationDecision
import com.example.aca.model.PendingConfirmation
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Evaluates whether an automation request touches sensitive operations (sending messages,
 * purchases, deleting files/content, account/security changes) and manages user approval gates.
 */
class SensitiveActionGuard(private val stateManager: AutomationStateManager) {
  private val decisions = ConcurrentHashMap<String, CompletableDeferred<ConfirmationDecision>>()
  private val records = ConcurrentHashMap<String, PendingConfirmation>()

  data class Assessment(
    val isSensitive: Boolean,
    val reason: String = "",
  )

  fun assessAction(
    action: String,
    targetSummary: String,
    explicitSensitive: Boolean = false,
  ): Assessment {
    if (explicitSensitive) {
      return Assessment(true, "Caller marked action as sensitive")
    }
    if (action == "file_delete") {
      return Assessment(true, "File deletion requires explicit user confirmation")
    }
    val combined = "$action $targetSummary".lowercase()
    val matchedKeyword = SENSITIVE_KEYWORDS.firstOrNull { combined.contains(it) }
    if (matchedKeyword != null) {
      return Assessment(true, "Matched sensitive operation keyword: '$matchedKeyword'")
    }
    return Assessment(false)
  }

  fun createPending(
    action: String,
    summary: String,
    reason: String,
    ttlMs: Long = 60_000L,
  ): PendingConfirmation {
    val now = System.currentTimeMillis()
    val id = UUID.randomUUID().toString().take(12)
    val record =
      PendingConfirmation(
        id = id,
        action = action,
        summary = summary.take(180),
        riskReason = reason,
        createdAtMs = now,
        expiresAtMs = now + ttlMs,
        decision = ConfirmationDecision.PENDING,
      )
    records[id] = record
    decisions[id] = CompletableDeferred()
    publishAll()
    stateManager.emitEvent(
      "confirmation_required",
      record.toJson(),
    )
    return record
  }

  suspend fun awaitDecision(id: String, timeoutMs: Long = 45_000L): ConfirmationDecision {
    val deferred = decisions[id] ?: return records[id]?.decision ?: ConfirmationDecision.EXPIRED
    val result = withTimeoutOrNull(timeoutMs) { deferred.await() }
    if (result == null) {
      resolve(id, ConfirmationDecision.EXPIRED)
      return ConfirmationDecision.EXPIRED
    }
    return result
  }

  fun resolve(id: String, decision: ConfirmationDecision): PendingConfirmation? {
    val existing = records[id] ?: return null
    val updated = existing.copy(decision = decision)
    records[id] = updated
    decisions[id]?.complete(decision)
    publishAll()
    stateManager.emitEvent(
      "confirmation_resolved",
      JSONObject().apply {
        put("id", id)
        put("decision", decision.name.lowercase())
      },
    )
    return updated
  }

  fun getConfirmation(id: String): PendingConfirmation? {
    val record = records[id] ?: return null
    if (record.decision == ConfirmationDecision.PENDING && System.currentTimeMillis() > record.expiresAtMs) {
      return resolve(id, ConfirmationDecision.EXPIRED)
    }
    return record
  }

  fun denyAllPending() {
    records.keys.forEach { id ->
      val current = records[id]
      if (current != null && current.decision == ConfirmationDecision.PENDING) {
        resolve(id, ConfirmationDecision.DENIED)
      }
    }
  }

  private fun publishAll() {
    val now = System.currentTimeMillis()
    // Keep last 20 confirmations, prune expired older than 5 min
    records.entries.removeIf {
      it.value.decision != ConfirmationDecision.PENDING && (now - it.value.createdAtMs) > 300_000L
    }
    stateManager.updatePendingConfirmations(
      records.values.sortedByDescending { it.createdAtMs }.take(20)
    )
  }

  companion object {
    private val SENSITIVE_KEYWORDS =
      listOf(
        "purchase",
        "buy now",
        "pay now",
        "checkout",
        "place order",
        "transfer",
        "send money",
        "delete account",
        "remove account",
        "factory reset",
        "erase all",
        "uninstall",
        "confirm payment",
        "send message",
        "send email",
        "delete file",
      )
  }
}
