package com.example.aca.security

import com.example.aca.model.AcaEvent
import com.example.aca.model.ClientSessionInfo
import com.example.aca.model.ConfirmationDecision
import com.example.aca.model.PendingConfirmation
import com.example.aca.model.PermissionStatusSnapshot
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

class AutomationStateManager {
  private val _automationEnabled = MutableStateFlow(true)
  val automationEnabled: StateFlow<Boolean> = _automationEnabled.asStateFlow()

  private val _emergencyStopActive = MutableStateFlow(false)
  val emergencyStopActive: StateFlow<Boolean> = _emergencyStopActive.asStateFlow()

  private val _serverRunning = MutableStateFlow(false)
  val serverRunning: StateFlow<Boolean> = _serverRunning.asStateFlow()

  private val _serverPort = MutableStateFlow(8765)
  val serverPort: StateFlow<Int> = _serverPort.asStateFlow()

  private val _permissionStatus = MutableStateFlow(PermissionStatusSnapshot())
  val permissionStatus: StateFlow<PermissionStatusSnapshot> = _permissionStatus.asStateFlow()

  private val clientMap = ConcurrentHashMap<String, ClientSessionInfo>()
  private val _connectedClients = MutableStateFlow<List<ClientSessionInfo>>(emptyList())
  val connectedClients: StateFlow<List<ClientSessionInfo>> = _connectedClients.asStateFlow()

  private val _pendingConfirmations = MutableStateFlow<List<PendingConfirmation>>(emptyList())
  val pendingConfirmations: StateFlow<List<PendingConfirmation>> = _pendingConfirmations.asStateFlow()

  private val _events = MutableSharedFlow<AcaEvent>(extraBufferCapacity = 64)
  val events: SharedFlow<AcaEvent> = _events.asSharedFlow()

  fun setAutomationEnabled(enabled: Boolean) {
    _automationEnabled.value = enabled
    if (enabled) {
      _emergencyStopActive.value = false
    }
    emitEvent(
      "automation_state",
      JSONObject().apply {
        put("automation_enabled", enabled)
        put("emergency_stop", _emergencyStopActive.value)
      },
    )
  }

  fun triggerEmergencyStop(reason: String = "User triggered Emergency Stop") {
    _automationEnabled.value = false
    _emergencyStopActive.value = true
    val updated =
      _pendingConfirmations.value.map {
        if (it.decision == ConfirmationDecision.PENDING) {
          it.copy(decision = ConfirmationDecision.DENIED)
        } else it
      }
    _pendingConfirmations.value = updated
    emitEvent(
      "emergency_stop",
      JSONObject().apply {
        put("reason", reason)
        put("automation_enabled", false)
      },
    )
  }

  fun updateServerState(running: Boolean, port: Int) {
    _serverRunning.value = running
    _serverPort.value = port
    if (!running) {
      clientMap.clear()
      _connectedClients.value = emptyList()
    }
  }

  fun updatePermissionStatus(update: (PermissionStatusSnapshot) -> PermissionStatusSnapshot) {
    _permissionStatus.value = update(_permissionStatus.value)
  }

  fun recordClientActivity(
    clientId: String,
    label: String,
    remoteAddress: String,
    isWebSocket: Boolean,
  ) {
    val now = System.currentTimeMillis()
    clientMap.compute(clientId) { _, existing ->
      if (existing == null) {
        ClientSessionInfo(
          clientId = clientId,
          label = label,
          remoteAddress = remoteAddress,
          isWebSocket = isWebSocket,
          connectedAtMs = now,
          lastSeenMs = now,
          requestCount = 1L,
        )
      } else {
        existing.copy(
          label = label.ifBlank { existing.label },
          isWebSocket = existing.isWebSocket || isWebSocket,
          lastSeenMs = now,
          requestCount = existing.requestCount + 1L,
        )
      }
    }
    pruneAndPublishClients(now)
  }

  fun removeClient(clientId: String) {
    clientMap.remove(clientId)
    pruneAndPublishClients(System.currentTimeMillis())
  }

  fun updatePendingConfirmations(list: List<PendingConfirmation>) {
    _pendingConfirmations.value = list
  }

  fun emitEvent(type: String, payload: JSONObject) {
    _events.tryEmit(AcaEvent(type = type, payload = payload))
  }

  private fun pruneAndPublishClients(nowMs: Long) {
    // Keep WebSocket sessions or HTTP clients active within the last 10 minutes
    val cutoff = nowMs - 10 * 60_000L
    clientMap.entries.removeIf { !it.value.isWebSocket && it.value.lastSeenMs < cutoff }
    _connectedClients.value = clientMap.values.sortedByDescending { it.lastSeenMs }
  }
}
