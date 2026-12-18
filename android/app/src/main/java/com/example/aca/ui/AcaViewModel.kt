package com.example.aca.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.aca.aca.AcaContainer
import com.example.aca.data.db.AuditLogEntity
import com.example.aca.engine.AccessibilityEngine
import com.example.aca.model.AcaSettings
import com.example.aca.model.ClientSessionInfo
import com.example.aca.model.ConfirmationDecision
import com.example.aca.model.LaunchableAppInfo
import com.example.aca.model.NotificationItem
import com.example.aca.model.PendingConfirmation
import com.example.aca.model.PermissionStatusSnapshot
import com.example.aca.model.SafFolderEntry
import com.example.aca.model.ScreenDump
import com.example.aca.model.ThemeMode
import com.example.aca.service.AcaNotificationListenerService
import com.example.aca.service.ControlForegroundService
import com.example.aca.service.ScreenCaptureService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONObject

class AcaViewModel(application: Application) : AndroidViewModel(application) {
  private val container = AcaContainer.getInstance(application)

  val settings: StateFlow<AcaSettings> =
    container.settingsRepository.settingsFlow.stateIn(
      viewModelScope,
      SharingStarted.WhileSubscribed(5000),
      AcaSettings(),
    )

  val safFolders: StateFlow<List<SafFolderEntry>> =
    container.settingsRepository.safFoldersFlow.stateIn(
      viewModelScope,
      SharingStarted.WhileSubscribed(5000),
      emptyList(),
    )

  val auditLogs: StateFlow<List<AuditLogEntity>> =
    container.auditRepository
      .observeRecent(200)
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val automationEnabled: StateFlow<Boolean> = container.stateManager.automationEnabled
  val emergencyStopActive: StateFlow<Boolean> = container.stateManager.emergencyStopActive
  val serverRunning: StateFlow<Boolean> = container.stateManager.serverRunning
  val serverPort: StateFlow<Int> = container.stateManager.serverPort
  val permissionStatus: StateFlow<PermissionStatusSnapshot> = container.stateManager.permissionStatus
  val connectedClients: StateFlow<List<ClientSessionInfo>> = container.stateManager.connectedClients
  val pendingConfirmations: StateFlow<List<PendingConfirmation>> =
    container.stateManager.pendingConfirmations
  val apiToken: StateFlow<String> = container.tokenManager.tokenFlow
  val latestDump: StateFlow<ScreenDump?> = AccessibilityEngine.latestDump
  val liveNotifications: StateFlow<List<NotificationItem>> = AcaNotificationListenerService.notifications

  private val _testActionOutput = MutableStateFlow<String?>(null)
  val testActionOutput: StateFlow<String?> = _testActionOutput.asStateFlow()

  private val _lastScreenshotBytes = MutableStateFlow<ByteArray?>(null)
  val lastScreenshotBytes: StateFlow<ByteArray?> = _lastScreenshotBytes.asStateFlow()

  private val _launchableApps = MutableStateFlow<List<LaunchableAppInfo>>(emptyList())
  val launchableApps: StateFlow<List<LaunchableAppInfo>> = _launchableApps.asStateFlow()

  private val _deviceInfoSummary = MutableStateFlow<JSONObject?>(null)
  val deviceInfoSummary: StateFlow<JSONObject?> = _deviceInfoSummary.asStateFlow()

  private val _snackbarMessage = MutableStateFlow<String?>(null)
  val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

  init {
    viewModelScope.launch(Dispatchers.IO) {
      container.tokenManager.ensureInitialized()
      _launchableApps.value = container.appManagerModule.listLaunchableApps(includeSystem = false)
      _deviceInfoSummary.value = container.deviceInfoModule.collectDeviceInfo()
    }
  }

  fun refreshStatus(hasPostNotifications: Boolean) {
    container.refreshPermissionStatuses(hasPostNotifications)
    viewModelScope.launch(Dispatchers.IO) {
      val folders = container.settingsRepository.getCurrentSafFolders()
      container.stateManager.updatePermissionStatus {
        it.copy(authorizedFolderCount = folders.size)
      }
      _deviceInfoSummary.value = container.deviceInfoModule.collectDeviceInfo()
    }
  }

  fun toggleServer(start: Boolean) {
    val ctx = getApplication<Application>()
    if (start) {
      ControlForegroundService.start(ctx)
      showMessage("Starting localhost API server")
    } else {
      ControlForegroundService.stop(ctx)
      showMessage("Localhost API server stopped")
    }
  }

  fun setAutomationEnabled(enabled: Boolean) {
    container.stateManager.setAutomationEnabled(enabled)
    showMessage(if (enabled) "Automation resumed" else "Automation paused")
  }

  fun triggerEmergencyStop() {
    container.stateManager.triggerEmergencyStop("Emergency Stop pressed in Control UI")
    container.sensitiveActionGuard.denyAllPending()
    showMessage("Emergency Stop activated — all automation halted")
  }

  fun resolveConfirmation(id: String, approved: Boolean) {
    val decision = if (approved) ConfirmationDecision.APPROVED else ConfirmationDecision.DENIED
    container.sensitiveActionGuard.resolve(id, decision)
    showMessage(if (approved) "Sensitive action approved" else "Sensitive action denied")
  }

  fun rotateToken() {
    viewModelScope.launch(Dispatchers.IO) {
      container.tokenManager.rotateToken()
      showMessage("API token rotated. Update Termux configuration.")
    }
  }

  fun copyToClipboard(label: String, value: String) {
    val cm = getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, value))
    showMessage("$label copied to clipboard")
  }

  fun updatePort(port: Int) {
    viewModelScope.launch(Dispatchers.IO) {
      container.settingsRepository.updatePort(port)
      if (serverRunning.value) {
        container.localApiServer.start(port.coerceIn(1024, 65535))
      }
      showMessage("Server port saved (${port.coerceIn(1024, 65535)})")
    }
  }

  fun updateRateLimit(limit: Int) {
    viewModelScope.launch(Dispatchers.IO) {
      container.settingsRepository.updateRateLimit(limit)
      showMessage("Rate limit updated to ${limit.coerceIn(10, 600)} req/min")
    }
  }

  fun updateRequireSensitiveConfirmation(required: Boolean) {
    viewModelScope.launch(Dispatchers.IO) {
      container.settingsRepository.updateRequireSensitiveConfirmation(required)
    }
  }

  fun updateThemeMode(mode: ThemeMode) {
    viewModelScope.launch(Dispatchers.IO) {
      container.settingsRepository.updateThemeMode(mode)
    }
  }

  fun updateModuleEnabled(module: String, enabled: Boolean) {
    viewModelScope.launch(Dispatchers.IO) {
      container.settingsRepository.updateModuleEnabled(module, enabled)
    }
  }

  fun completeOnboarding() {
    viewModelScope.launch(Dispatchers.IO) {
      container.settingsRepository.setOnboardingCompleted(true)
    }
  }

  fun reopenOnboarding() {
    viewModelScope.launch(Dispatchers.IO) {
      container.settingsRepository.setOnboardingCompleted(false)
    }
  }

  fun authorizeSafFolder(uri: Uri) {
    viewModelScope.launch(Dispatchers.IO) {
      val entry = container.filesModule.authorizeTreeUri(uri)
      val count = container.settingsRepository.getCurrentSafFolders().size
      container.stateManager.updatePermissionStatus { it.copy(authorizedFolderCount = count) }
      showMessage("Authorized folder: ${entry.displayName}")
    }
  }

  fun revokeSafFolder(uriString: String) {
    viewModelScope.launch(Dispatchers.IO) {
      container.filesModule.revokeFolder(uriString)
      val count = container.settingsRepository.getCurrentSafFolders().size
      container.stateManager.updatePermissionStatus { it.copy(authorizedFolderCount = count) }
      showMessage("Folder access revoked")
    }
  }

  fun stopMediaProjection() {
    ScreenCaptureService.stop(getApplication())
    showMessage("Screen capture stopped")
  }

  fun clearAuditLogs() {
    viewModelScope.launch(Dispatchers.IO) {
      container.auditRepository.clearAll()
      showMessage("Audit history cleared")
    }
  }

  fun refreshUiDump() {
    viewModelScope.launch(Dispatchers.IO) {
      val resp =
        container.actionDispatcher.dispatch(
          method = "GET",
          path = "/api/v1/screen/dump",
          queryParams = emptyMap(),
          body = JSONObject(),
          source = "ui",
        )
      _testActionOutput.value = resp.result.toJson().toString(2)
    }
  }

  fun captureTestScreenshot() {
    viewModelScope.launch(Dispatchers.IO) {
      val resp =
        container.actionDispatcher.dispatch(
          method = "GET",
          path = "/api/v1/screen/screenshot",
          queryParams = mapOf("include_base64" to "true"),
          body = JSONObject(),
          source = "ui",
        )
      val b64 = resp.result.data?.optString("image_base64", "")
      if (!b64.isNullOrBlank()) {
        runCatching { Base64.decode(b64, Base64.DEFAULT) }
          .onSuccess { _lastScreenshotBytes.value = it }
      }
      val displayJson = resp.result.toJson().apply {
        optJSONObject("data")?.let { d ->
          if (d.has("image_base64")) d.put("image_base64", "<${b64?.length ?: 0} base64 chars>")
        }
      }
      _testActionOutput.value = displayJson.toString(2)
    }
  }

  fun runTestAction(method: String, path: String, body: JSONObject = JSONObject()) {
    viewModelScope.launch(Dispatchers.IO) {
      val resp =
        container.actionDispatcher.dispatch(
          method = method,
          path = path,
          queryParams = emptyMap(),
          body = body,
          source = "ui",
        )
      _testActionOutput.value = resp.result.toJson().toString(2)
    }
  }

  fun openSystemSettingsPage(page: String) {
    container.appManagerModule.openSettingsPage(page)
  }

  fun clearMessage() {
    _snackbarMessage.value = null
  }

  private fun showMessage(msg: String) {
    _snackbarMessage.value = msg
  }
}
