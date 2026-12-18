package com.example.aca.server

import com.example.aca.data.AuditRepository
import com.example.aca.data.SettingsRepository
import com.example.aca.engine.AccessibilityEngine
import com.example.aca.engine.ScreenEngine
import com.example.aca.engine.TouchEngine
import com.example.aca.model.ActionResult
import com.example.aca.model.ActionStatus
import com.example.aca.model.ConfirmationDecision
import com.example.aca.module.AppManagerModule
import com.example.aca.module.DeviceInfoModule
import com.example.aca.module.FilesModule
import com.example.aca.module.NotificationModule
import com.example.aca.security.AutomationStateManager
import com.example.aca.security.SensitiveActionGuard
import org.json.JSONObject

/**
 * Central request router and policy enforcer for all ACA automation actions. Shared by both the
 * localhost HTTP server and the in-app Test Action Panel.
 */
class ActionDispatcher(
  private val settingsRepository: SettingsRepository,
  private val stateManager: AutomationStateManager,
  private val auditRepository: AuditRepository,
  private val sensitiveActionGuard: SensitiveActionGuard,
  private val accessibilityEngine: AccessibilityEngine,
  private val touchEngine: TouchEngine,
  private val screenEngine: ScreenEngine,
  private val appManagerModule: AppManagerModule,
  private val notificationModule: NotificationModule,
  private val deviceInfoModule: DeviceInfoModule,
  private val filesModule: FilesModule,
  private val onConfirmationRequested: ((String, String, String) -> Unit)? = null,
) {
  data class DispatchResponse(
    val httpCode: Int,
    val result: ActionResult,
  )

  suspend fun dispatch(
    method: String,
    path: String,
    queryParams: Map<String, String>,
    body: JSONObject,
    source: String = "api",
  ): DispatchResponse {
    val startNs = System.nanoTime()
    val cleanPath = path.trimEnd('/').ifEmpty { "/" }

    val response =
      when {
        method == "GET" && cleanPath == "/api/v1/status" -> handleStatus()
        method == "GET" && cleanPath == "/api/v1/device/info" -> handleDeviceInfo()
        method == "GET" && cleanPath == "/api/v1/screen/dump" -> handleScreenDump()
        method == "POST" && cleanPath == "/api/v1/screen/find" -> handleScreenFind(body)
        method == "GET" && cleanPath == "/api/v1/screen/screenshot" ->
          handleScreenshot(queryParams["include_base64"]?.toBooleanStrictOrNull() ?: true)
        method == "POST" && cleanPath == "/api/v1/touch/tap" -> handleTap(body)
        method == "POST" && cleanPath == "/api/v1/touch/long_press" -> handleLongPress(body)
        method == "POST" && cleanPath == "/api/v1/touch/swipe" -> handleSwipe(body)
        method == "POST" && cleanPath == "/api/v1/touch/scroll" -> handleScroll(body)
        method == "POST" && cleanPath == "/api/v1/ui/click" -> handleUiClick(body)
        method == "POST" && cleanPath == "/api/v1/ui/type" -> handleUiType(body)
        method == "POST" && cleanPath == "/api/v1/system/action" -> handleSystemAction(body)
        method == "GET" && cleanPath == "/api/v1/apps" ->
          handleListApps(queryParams["include_system"]?.toBooleanStrictOrNull() ?: true)
        method == "GET" && cleanPath == "/api/v1/apps/metadata" ->
          handleAppMetadata(queryParams["package_name"].orEmpty())
        method == "POST" && cleanPath == "/api/v1/apps/launch" -> handleLaunchApp(body)
        method == "POST" && cleanPath == "/api/v1/apps/switch" -> handleSwitchApp(body)
        method == "GET" && cleanPath == "/api/v1/notifications" -> handleListNotifications()
        method == "POST" && cleanPath == "/api/v1/notifications/dismiss" ->
          handleDismissNotification(body)
        method == "POST" && cleanPath == "/api/v1/notifications/open" ->
          handleOpenNotification(body)
        method == "GET" && cleanPath == "/api/v1/files/folders" -> handleListFolders()
        method == "POST" && cleanPath == "/api/v1/files/list" -> handleListFiles(body)
        method == "POST" && cleanPath == "/api/v1/files/read" -> handleReadFile(body)
        method == "POST" && cleanPath == "/api/v1/files/write" -> handleWriteFile(body)
        method == "POST" && cleanPath == "/api/v1/files/mkdir" -> handleMkdir(body)
        method == "POST" && cleanPath == "/api/v1/files/delete" -> handleDeleteFile(body)
        method == "GET" && cleanPath.startsWith("/api/v1/confirmations/") ->
          handleGetConfirmation(cleanPath.removePrefix("/api/v1/confirmations/"))
        method == "POST" && cleanPath == "/api/v1/emergency_stop" -> handleEmergencyStop(body)
        else ->
          DispatchResponse(
            404,
            ActionResult(
              success = false,
              action = "unknown",
              status = ActionStatus.FAILED,
              message = "Endpoint not found: $method $cleanPath",
              errorCode = "endpoint_not_found",
            ),
          )
      }

    val durationMs = (System.nanoTime() - startNs) / 1_000_000L
    if (cleanPath != "/api/v1/status" && !cleanPath.startsWith("/api/v1/confirmations/")) {
      auditRepository.recordAsync(
        source = source,
        action = response.result.action,
        endpoint = "$method $cleanPath",
        targetSummary = summarizeTarget(body, queryParams),
        status = response.result.status,
        verified = response.result.verified,
        message = response.result.message,
        durationMs = durationMs,
      )
    }
    return response
  }

  private suspend fun handleStatus(): DispatchResponse {
    val settings = settingsRepository.getCurrentSettings()
    val folders = settingsRepository.getCurrentSafFolders()
    val metrics = screenEngine.getMetrics()
    val data =
      JSONObject().apply {
        put("automation_enabled", stateManager.automationEnabled.value)
        put("emergency_stop_active", stateManager.emergencyStopActive.value)
        put("server_running", stateManager.serverRunning.value)
        put("port", stateManager.serverPort.value)
        put("accessibility_connected", accessibilityEngine.isServiceEnabled())
        put("notification_listener_connected", notificationModule.isListenerEnabled())
        put("media_projection_active", screenEngine.mediaProjectionActive.value)
        put("authorized_saf_folders", folders.size)
        put("foreground_package", accessibilityEngine.currentForegroundPackage())
        put("screen", metrics.toJson())
        put(
          "modules",
          JSONObject().apply {
            put("accessibility", settings.moduleAccessibilityEnabled)
            put("notifications", settings.moduleNotificationsEnabled)
            put("screen_capture", settings.moduleScreenCaptureEnabled)
            put("files", settings.moduleFilesEnabled)
            put("apps", settings.moduleAppsEnabled)
          },
        )
      }
    return DispatchResponse(
      200,
      ActionResult(
        success = true,
        action = "status",
        status = ActionStatus.VERIFIED,
        message = "ACA status retrieved",
        verified = true,
        data = data,
      ),
    )
  }

  private fun handleDeviceInfo(): DispatchResponse {
    val info = deviceInfoModule.collectDeviceInfo()
    return DispatchResponse(
      200,
      ActionResult(
        success = true,
        action = "device_info",
        status = ActionStatus.VERIFIED,
        message = "Device information retrieved",
        verified = true,
        data = info,
      ),
    )
  }

  private suspend fun handleScreenDump(): DispatchResponse {
    checkModuleEnabled("accessibility", "screen_dump")?.let { return it }
    val res = accessibilityEngine.captureScreenDump()
    return DispatchResponse(mapHttpCode(res), res)
  }

  private suspend fun handleScreenFind(body: JSONObject): DispatchResponse {
    checkModuleEnabled("accessibility", "find_elements")?.let { return it }
    val query = body.optString("query", "")
    val by = body.optString("by", "any")
    val exact = body.optBoolean("exact", false)
    if (query.isBlank() && by != "clickable" && by != "editable") {
      return badRequest("find_elements", "Field 'query' is required")
    }
    val res = accessibilityEngine.findElements(query, by, exact)
    return DispatchResponse(mapHttpCode(res), res)
  }

  private suspend fun handleScreenshot(includeBase64: Boolean): DispatchResponse {
    checkModuleEnabled("screen", "screenshot")?.let { return it }
    val res = screenEngine.captureScreenshot(includeBase64)
    return DispatchResponse(mapHttpCode(res), res)
  }

  private suspend fun handleTap(body: JSONObject): DispatchResponse {
    checkAutomationGate("tap")?.let { return it }
    checkModuleEnabled("accessibility", "tap")?.let { return it }
    if (!body.has("x") || !body.has("y")) {
      return badRequest("tap", "Numeric 'x' and 'y' coordinates are required")
    }
    val x = body.optInt("x", -1)
    val y = body.optInt("y", -1)
    gateSensitiveIfNeeded("tap", "Tap at ($x, $y)", body)?.let { return it }
    val res = touchEngine.tap(x, y)
    return DispatchResponse(mapHttpCode(res), res)
  }

  private suspend fun handleLongPress(body: JSONObject): DispatchResponse {
    checkAutomationGate("long_press")?.let { return it }
    checkModuleEnabled("accessibility", "long_press")?.let { return it }
    if (!body.has("x") || !body.has("y")) {
      return badRequest("long_press", "Numeric 'x' and 'y' coordinates are required")
    }
    val x = body.optInt("x", -1)
    val y = body.optInt("y", -1)
    val durationMs = body.optLong("duration_ms", 650L)
    gateSensitiveIfNeeded("long_press", "Long press at ($x, $y)", body)?.let { return it }
    val res = touchEngine.longPress(x, y, durationMs)
    return DispatchResponse(mapHttpCode(res), res)
  }

  private suspend fun handleSwipe(body: JSONObject): DispatchResponse {
    checkAutomationGate("swipe")?.let { return it }
    checkModuleEnabled("accessibility", "swipe")?.let { return it }
    if (!body.has("x1") || !body.has("y1") || !body.has("x2") || !body.has("y2")) {
      return badRequest("swipe", "Numeric 'x1', 'y1', 'x2', and 'y2' coordinates are required")
    }
    val res =
      touchEngine.swipe(
        body.optInt("x1", -1),
        body.optInt("y1", -1),
        body.optInt("x2", -1),
        body.optInt("y2", -1),
        body.optLong("duration_ms", 320L),
      )
    return DispatchResponse(mapHttpCode(res), res)
  }

  private suspend fun handleScroll(body: JSONObject): DispatchResponse {
    checkAutomationGate("scroll")?.let { return it }
    checkModuleEnabled("accessibility", "scroll")?.let { return it }
    val direction = body.optString("direction", "down")
    val identifier = body.optString("identifier", "").ifBlank { null }
    val mode = body.optString("mode", "auto")
    val res =
      if (mode.equals("gesture", ignoreCase = true)) {
        touchEngine.scrollByGesture(direction)
      } else {
        val semantic = accessibilityEngine.scrollContainer(direction, identifier)
        if (!semantic.success && mode == "auto" && identifier == null && semantic.errorCode == "no_scrollable_container") {
          touchEngine.scrollByGesture(direction)
        } else {
          semantic
        }
      }
    return DispatchResponse(mapHttpCode(res), res)
  }

  private suspend fun handleUiClick(body: JSONObject): DispatchResponse {
    checkAutomationGate("click_element")?.let { return it }
    checkModuleEnabled("accessibility", "click_element")?.let { return it }
    val identifier = body.optString("identifier", "")
    if (identifier.isBlank()) {
      return badRequest("click_element", "Field 'identifier' is required")
    }
    val by = body.optString("by", "any")
    val longPress = body.optBoolean("long_press", false)
    gateSensitiveIfNeeded("click_element", "Click '$identifier'", body)?.let { return it }
    val res = accessibilityEngine.clickElement(identifier, by, longPress)
    return DispatchResponse(mapHttpCode(res), res)
  }

  private suspend fun handleUiType(body: JSONObject): DispatchResponse {
    checkAutomationGate("type_text")?.let { return it }
    checkModuleEnabled("accessibility", "type_text")?.let { return it }
    if (!body.has("text")) {
      return badRequest("type_text", "Field 'text' is required")
    }
    val text = body.optString("text", "")
    val identifier = body.optString("identifier", "").ifBlank { null }
    val by = body.optString("by", "any")
    gateSensitiveIfNeeded("type_text", "Type text (${text.length} chars) into ${identifier ?: "focused"}", body)?.let {
      return it
    }
    val res = accessibilityEngine.typeText(text, identifier, by)
    return DispatchResponse(mapHttpCode(res), res)
  }

  private suspend fun handleSystemAction(body: JSONObject): DispatchResponse {
    checkAutomationGate("system_action")?.let { return it }
    val action = body.optString("action", "").lowercase()
    if (action.isBlank()) return badRequest("system_action", "Field 'action' is required")

    val res =
      when (action) {
        "back", "home", "recents", "notifications", "quick_settings" -> {
          checkModuleEnabled("accessibility", action)?.let { return it }
          accessibilityEngine.performSystemNavigation(action)
        }
        "settings", "wifi_settings", "bluetooth_settings", "app_settings", "accessibility", "notification_listener" -> {
          appManagerModule.openSettingsPage(action, body.optString("package_name", "").ifBlank { null })
        }
        else ->
          ActionResult(
            success = false,
            action = action,
            status = ActionStatus.FAILED,
            message = "Unsupported system action '$action'",
            errorCode = "unsupported_action",
          )
      }
    return DispatchResponse(mapHttpCode(res), res)
  }

  private suspend fun handleListApps(includeSystem: Boolean): DispatchResponse {
    checkModuleEnabled("apps", "list_apps")?.let { return it }
    val data = appManagerModule.listLaunchableAppsJson(includeSystem)
    return DispatchResponse(
      200,
      ActionResult(
        success = true,
        action = "list_apps",
        status = ActionStatus.VERIFIED,
        message = "Listed ${data.optInt("count")} launchable apps",
        verified = true,
        data = data,
      ),
    )
  }

  private suspend fun handleAppMetadata(packageName: String): DispatchResponse {
    checkModuleEnabled("apps", "app_metadata")?.let { return it }
    if (packageName.isBlank()) return badRequest("app_metadata", "Query parameter 'package_name' is required")
    val res = appManagerModule.getAppMetadata(packageName)
    return DispatchResponse(mapHttpCode(res), res)
  }

  private suspend fun handleLaunchApp(body: JSONObject): DispatchResponse {
    checkAutomationGate("launch_app")?.let { return it }
    checkModuleEnabled("apps", "launch_app")?.let { return it }
    val pkg = body.optString("package_name", "")
    if (pkg.isBlank()) return badRequest("launch_app", "Field 'package_name' is required")
    val res = appManagerModule.launchApp(pkg)
    return DispatchResponse(mapHttpCode(res), res)
  }

  private suspend fun handleSwitchApp(body: JSONObject): DispatchResponse {
    checkAutomationGate("switch_app")?.let { return it }
    checkModuleEnabled("apps", "switch_app")?.let { return it }
    val pkg = body.optString("package_name", "").ifBlank { null }
    val res = appManagerModule.switchApp(pkg)
    return DispatchResponse(mapHttpCode(res), res)
  }

  private suspend fun handleListNotifications(): DispatchResponse {
    checkModuleEnabled("notifications", "list_notifications")?.let { return it }
    val res = notificationModule.listNotifications()
    return DispatchResponse(mapHttpCode(res), res)
  }

  private suspend fun handleDismissNotification(body: JSONObject): DispatchResponse {
    checkAutomationGate("dismiss_notification")?.let { return it }
    checkModuleEnabled("notifications", "dismiss_notification")?.let { return it }
    val key = body.optString("key", "")
    if (key.isBlank()) return badRequest("dismiss_notification", "Field 'key' is required")
    val res = notificationModule.dismissNotification(key)
    return DispatchResponse(mapHttpCode(res), res)
  }

  private suspend fun handleOpenNotification(body: JSONObject): DispatchResponse {
    checkAutomationGate("open_notification")?.let { return it }
    checkModuleEnabled("notifications", "open_notification")?.let { return it }
    val key = body.optString("key", "")
    if (key.isBlank()) return badRequest("open_notification", "Field 'key' is required")
    val res = notificationModule.openNotification(key)
    return DispatchResponse(mapHttpCode(res), res)
  }

  private suspend fun handleListFolders(): DispatchResponse {
    checkModuleEnabled("files", "files_list_folders")?.let { return it }
    val res = filesModule.listAuthorizedFolders()
    return DispatchResponse(mapHttpCode(res), res)
  }

  private suspend fun handleListFiles(body: JSONObject): DispatchResponse {
    checkModuleEnabled("files", "files_list")?.let { return it }
    val treeUri = body.optString("tree_uri", "")
    if (treeUri.isBlank()) return badRequest("files_list", "Field 'tree_uri' is required")
    val res = filesModule.listFiles(treeUri, body.optString("path", ""))
    return DispatchResponse(mapHttpCode(res), res)
  }

  private suspend fun handleReadFile(body: JSONObject): DispatchResponse {
    checkModuleEnabled("files", "files_read")?.let { return it }
    val treeUri = body.optString("tree_uri", "")
    val path = body.optString("path", "")
    if (treeUri.isBlank() || path.isBlank()) {
      return badRequest("files_read", "Fields 'tree_uri' and 'path' are required")
    }
    val res = filesModule.readFile(treeUri, path, body.optString("encoding", "utf8"))
    return DispatchResponse(mapHttpCode(res), res)
  }

  private suspend fun handleWriteFile(body: JSONObject): DispatchResponse {
    checkAutomationGate("files_write")?.let { return it }
    checkModuleEnabled("files", "files_write")?.let { return it }
    val treeUri = body.optString("tree_uri", "")
    val path = body.optString("path", "")
    if (treeUri.isBlank() || path.isBlank() || !body.has("content")) {
      return badRequest("files_write", "Fields 'tree_uri', 'path', and 'content' are required")
    }
    val res =
      filesModule.writeFile(
        treeUri,
        path,
        body.optString("content", ""),
        body.optString("mime_type", "text/plain"),
        body.optString("encoding", "utf8"),
      )
    return DispatchResponse(mapHttpCode(res), res)
  }

  private suspend fun handleMkdir(body: JSONObject): DispatchResponse {
    checkAutomationGate("files_mkdir")?.let { return it }
    checkModuleEnabled("files", "files_mkdir")?.let { return it }
    val treeUri = body.optString("tree_uri", "")
    val path = body.optString("path", "")
    if (treeUri.isBlank() || path.isBlank()) {
      return badRequest("files_mkdir", "Fields 'tree_uri' and 'path' are required")
    }
    val res = filesModule.createFolder(treeUri, path)
    return DispatchResponse(mapHttpCode(res), res)
  }

  private suspend fun handleDeleteFile(body: JSONObject): DispatchResponse {
    checkAutomationGate("file_delete")?.let { return it }
    checkModuleEnabled("files", "file_delete")?.let { return it }
    val treeUri = body.optString("tree_uri", "")
    val path = body.optString("path", "")
    if (treeUri.isBlank() || path.isBlank()) {
      return badRequest("file_delete", "Fields 'tree_uri' and 'path' are required")
    }
    // Always enforce sensitive confirmation if enabled
    gateSensitiveIfNeeded("file_delete", "Delete SAF file '$path'", body)?.let { return it }
    val res = filesModule.deleteFile(treeUri, path)
    return DispatchResponse(mapHttpCode(res), res)
  }

  private fun handleGetConfirmation(id: String): DispatchResponse {
    val rec =
      sensitiveActionGuard.getConfirmation(id)
        ?: return DispatchResponse(
          404,
          ActionResult(
            success = false,
            action = "confirmation_status",
            status = ActionStatus.FAILED,
            message = "Confirmation '$id' not found",
            errorCode = "confirmation_not_found",
          ),
        )
    return DispatchResponse(
      200,
      ActionResult(
        success = true,
        action = "confirmation_status",
        status = ActionStatus.VERIFIED,
        message = "Confirmation status: ${rec.decision.name.lowercase()}",
        verified = true,
        data = rec.toJson(),
      ),
    )
  }

  private fun handleEmergencyStop(body: JSONObject): DispatchResponse {
    val reason = body.optString("reason", "API Emergency Stop requested")
    stateManager.triggerEmergencyStop(reason)
    sensitiveActionGuard.denyAllPending()
    return DispatchResponse(
      200,
      ActionResult(
        success = true,
        action = "emergency_stop",
        status = ActionStatus.VERIFIED,
        message = "Emergency Stop activated. All automation halted.",
        verified = true,
      ),
    )
  }

  private fun checkAutomationGate(action: String): DispatchResponse? {
    if (!stateManager.automationEnabled.value || stateManager.emergencyStopActive.value) {
      return DispatchResponse(
        423,
        ActionResult(
          success = false,
          action = action,
          status = ActionStatus.AUTOMATION_DISABLED,
          message = "Automation is paused or Emergency Stop is active. Re-enable automation in ACA Control.",
          errorCode = "automation_disabled",
        ),
      )
    }
    return null
  }

  private suspend fun checkModuleEnabled(module: String, action: String): DispatchResponse? {
    val s = settingsRepository.getCurrentSettings()
    val enabled =
      when (module) {
        "accessibility" -> s.moduleAccessibilityEnabled
        "notifications" -> s.moduleNotificationsEnabled
        "screen" -> s.moduleScreenCaptureEnabled
        "files" -> s.moduleFilesEnabled
        "apps" -> s.moduleAppsEnabled
        else -> true
      }
    if (!enabled) {
      return DispatchResponse(
        403,
        ActionResult(
          success = false,
          action = action,
          status = ActionStatus.PERMISSION_UNAVAILABLE,
          message = "Module '$module' is disabled in ACA Control settings",
          errorCode = "module_disabled",
        ),
      )
    }
    return null
  }

  private suspend fun gateSensitiveIfNeeded(
    action: String,
    summary: String,
    body: JSONObject,
  ): DispatchResponse? {
    val settings = settingsRepository.getCurrentSettings()
    if (!settings.requireSensitiveConfirmation) return null

    val explicitSensitive = body.optBoolean("sensitive", false)
    val assessment = sensitiveActionGuard.assessAction(action, summary, explicitSensitive)
    if (!assessment.isSensitive) return null

    val confirmation = sensitiveActionGuard.createPending(action, summary, assessment.reason)
    onConfirmationRequested?.invoke(confirmation.id, action, summary)

    val waitForApproval = body.optBoolean("wait_for_confirmation", false)
    if (!waitForApproval) {
      return DispatchResponse(
        202,
        ActionResult(
          success = false,
          action = action,
          status = ActionStatus.CONFIRMATION_REQUIRED,
          message =
            "Sensitive action requires explicit user approval in ACA Control (${assessment.reason})",
          verified = false,
          errorCode = "confirmation_required",
          confirmationId = confirmation.id,
          data = confirmation.toJson(),
        ),
      )
    }

    val decision = sensitiveActionGuard.awaitDecision(confirmation.id, timeoutMs = 30_000L)
    if (decision == ConfirmationDecision.APPROVED) {
      return null
    }
    return DispatchResponse(
      403,
      ActionResult(
        success = false,
        action = action,
        status = ActionStatus.FAILED,
        message = "Sensitive action was ${decision.name.lowercase()} by user",
        verified = false,
        errorCode = "confirmation_${decision.name.lowercase()}",
        confirmationId = confirmation.id,
      ),
    )
  }

  private fun badRequest(action: String, msg: String) =
    DispatchResponse(
      400,
      ActionResult(
        success = false,
        action = action,
        status = ActionStatus.FAILED,
        message = msg,
        errorCode = "bad_request",
      ),
    )

  private fun mapHttpCode(res: ActionResult): Int =
    when {
      res.success -> 200
      res.status == ActionStatus.CONFIRMATION_REQUIRED -> 202
      res.status == ActionStatus.AUTOMATION_DISABLED -> 423
      res.status == ActionStatus.PERMISSION_UNAVAILABLE -> 403
      res.status == ActionStatus.SERVICE_DISCONNECTED -> 503
      res.errorCode == "element_not_found" || res.errorCode == "package_not_found" || res.errorCode == "file_not_found" -> 404
      else -> 400
    }

  private fun summarizeTarget(body: JSONObject, query: Map<String, String>): String {
    val keys = listOf("identifier", "package_name", "path", "action", "direction", "query", "key")
    for (k in keys) {
      val v = body.optString(k, "").ifBlank { query[k].orEmpty() }
      if (v.isNotBlank()) return "$k=$v"
    }
    if (body.has("x") && body.has("y")) {
      return "(${body.optInt("x")}, ${body.optInt("y")})"
    }
    return "-"
  }
}
