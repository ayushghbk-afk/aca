package com.example.aca.model

import org.json.JSONArray
import org.json.JSONObject

enum class ActionStatus(val wireValue: String) {
  ACCEPTED("accepted"),
  DISPATCHED("dispatched"),
  VERIFIED("verified"),
  FAILED("failed"),
  PERMISSION_UNAVAILABLE("permission_unavailable"),
  SERVICE_DISCONNECTED("service_disconnected"),
  CONFIRMATION_REQUIRED("confirmation_required"),
  AUTOMATION_DISABLED("automation_disabled"),
}

data class ActionResult(
  val success: Boolean,
  val action: String,
  val status: ActionStatus,
  val message: String,
  val verified: Boolean = false,
  val data: JSONObject? = null,
  val errorCode: String? = null,
  val confirmationId: String? = null,
  val timestampMs: Long = System.currentTimeMillis(),
) {
  fun toJson(): JSONObject =
    JSONObject().apply {
      put("success", success)
      put("action", action)
      put("status", status.wireValue)
      put("message", message)
      put("verified", verified)
      put("timestamp_ms", timestampMs)
      if (data != null) put("data", data)
      if (errorCode != null) put("error_code", errorCode)
      if (confirmationId != null) put("confirmation_id", confirmationId)
    }
}

data class RectBounds(
  val left: Int,
  val top: Int,
  val right: Int,
  val bottom: Int,
) {
  val centerX: Int
    get() = (left + right) / 2

  val centerY: Int
    get() = (top + bottom) / 2

  val width: Int
    get() = (right - left).coerceAtLeast(0)

  val height: Int
    get() = (bottom - top).coerceAtLeast(0)

  fun toJson(): JSONObject =
    JSONObject().apply {
      put("left", left)
      put("top", top)
      put("right", right)
      put("bottom", bottom)
      put("center_x", centerX)
      put("center_y", centerY)
      put("width", width)
      put("height", height)
    }
}

data class UiNodeSnapshot(
  val nodeId: String,
  val className: String,
  val packageName: String,
  val text: String?,
  val contentDescription: String?,
  val resourceId: String?,
  val bounds: RectBounds,
  val clickable: Boolean,
  val longClickable: Boolean,
  val editable: Boolean,
  val scrollable: Boolean,
  val checkable: Boolean,
  val checked: Boolean,
  val focused: Boolean,
  val enabled: Boolean,
  val visibleToUser: Boolean,
  val passwordRedacted: Boolean,
  val children: List<UiNodeSnapshot> = emptyList(),
) {
  fun toJson(includeChildren: Boolean = true): JSONObject =
    JSONObject().apply {
      put("node_id", nodeId)
      put("class_name", className)
      put("package_name", packageName)
      if (text != null) put("text", text) else put("text", JSONObject.NULL)
      if (contentDescription != null) put("content_description", contentDescription)
      else put("content_description", JSONObject.NULL)
      if (resourceId != null) put("resource_id", resourceId)
      else put("resource_id", JSONObject.NULL)
      put("bounds", bounds.toJson())
      put("clickable", clickable)
      put("long_clickable", longClickable)
      put("editable", editable)
      put("scrollable", scrollable)
      put("checkable", checkable)
      put("checked", checked)
      put("focused", focused)
      put("enabled", enabled)
      put("visible_to_user", visibleToUser)
      put("password_redacted", passwordRedacted)
      if (includeChildren) {
        val arr = JSONArray()
        children.forEach { arr.put(it.toJson(includeChildren = true)) }
        put("children", arr)
      }
    }
}

data class ScreenDump(
  val timestampMs: Long,
  val packageName: String,
  val windowClassName: String,
  val widthPx: Int,
  val heightPx: Int,
  val orientation: String,
  val hierarchyHash: String,
  val totalNodes: Int,
  val root: UiNodeSnapshot?,
  val interactiveNodes: List<UiNodeSnapshot>,
) {
  fun toJson(includeFullTree: Boolean = true): JSONObject =
    JSONObject().apply {
      put("timestamp_ms", timestampMs)
      put("package_name", packageName)
      put("window_class", windowClassName)
      put("width_px", widthPx)
      put("height_px", heightPx)
      put("orientation", orientation)
      put("hierarchy_hash", hierarchyHash)
      put("total_nodes", totalNodes)
      if (includeFullTree && root != null) {
        put("tree", root.toJson(includeChildren = true))
      }
      val interactiveArr = JSONArray()
      interactiveNodes.forEach { interactiveArr.put(it.toJson(includeChildren = false)) }
      put("interactive_elements", interactiveArr)
    }
}

data class NotificationItem(
  val key: String,
  val packageName: String,
  val title: String,
  val text: String,
  val subText: String?,
  val postTimeMs: Long,
  val isOngoing: Boolean,
  val isClearable: Boolean,
  val category: String?,
) {
  fun toJson(): JSONObject =
    JSONObject().apply {
      put("key", key)
      put("package_name", packageName)
      put("title", title)
      put("text", text)
      if (subText != null) put("sub_text", subText)
      put("post_time_ms", postTimeMs)
      put("is_ongoing", isOngoing)
      put("is_clearable", isClearable)
      if (category != null) put("category", category)
    }
}

data class LaunchableAppInfo(
  val packageName: String,
  val appName: String,
  val versionName: String,
  val versionCode: Long,
  val isSystemApp: Boolean,
) {
  fun toJson(): JSONObject =
    JSONObject().apply {
      put("package_name", packageName)
      put("app_name", appName)
      put("version_name", versionName)
      put("version_code", versionCode)
      put("is_system_app", isSystemApp)
    }
}

data class SafFolderEntry(
  val uriString: String,
  val displayName: String,
  val addedAtMs: Long,
) {
  fun toJson(): JSONObject =
    JSONObject().apply {
      put("uri", uriString)
      put("display_name", displayName)
      put("added_at_ms", addedAtMs)
    }
}

data class SafFileItem(
  val name: String,
  val uriString: String,
  val isDirectory: Boolean,
  val sizeBytes: Long,
  val mimeType: String,
  val lastModifiedMs: Long,
) {
  fun toJson(): JSONObject =
    JSONObject().apply {
      put("name", name)
      put("uri", uriString)
      put("is_directory", isDirectory)
      put("size_bytes", sizeBytes)
      put("mime_type", mimeType)
      put("last_modified_ms", lastModifiedMs)
    }
}

enum class ConfirmationDecision {
  PENDING,
  APPROVED,
  DENIED,
  EXPIRED,
}

data class PendingConfirmation(
  val id: String,
  val action: String,
  val summary: String,
  val riskReason: String,
  val createdAtMs: Long,
  val expiresAtMs: Long,
  val decision: ConfirmationDecision = ConfirmationDecision.PENDING,
) {
  fun toJson(): JSONObject =
    JSONObject().apply {
      put("id", id)
      put("action", action)
      put("summary", summary)
      put("risk_reason", riskReason)
      put("created_at_ms", createdAtMs)
      put("expires_at_ms", expiresAtMs)
      put("status", decision.name.lowercase())
    }
}

data class ClientSessionInfo(
  val clientId: String,
  val label: String,
  val remoteAddress: String,
  val isWebSocket: Boolean,
  val connectedAtMs: Long,
  val lastSeenMs: Long,
  val requestCount: Long,
)

enum class ThemeMode {
  LIGHT,
  DARK,
  SYSTEM,
}

data class AcaSettings(
  val port: Int = 8765,
  val rateLimitPerMinute: Int = 120,
  val requireSensitiveConfirmation: Boolean = true,
  val themeMode: ThemeMode = ThemeMode.LIGHT,
  val moduleAccessibilityEnabled: Boolean = true,
  val moduleNotificationsEnabled: Boolean = true,
  val moduleScreenCaptureEnabled: Boolean = true,
  val moduleFilesEnabled: Boolean = true,
  val moduleAppsEnabled: Boolean = true,
  val onboardingCompleted: Boolean = false,
)

data class AcaEvent(
  val type: String,
  val payload: JSONObject,
  val timestampMs: Long = System.currentTimeMillis(),
) {
  fun toJson(): JSONObject =
    JSONObject().apply {
      put("event", type)
      put("timestamp_ms", timestampMs)
      put("data", payload)
    }
}

data class PermissionStatusSnapshot(
  val accessibilityEnabled: Boolean = false,
  val notificationListenerEnabled: Boolean = false,
  val postNotificationsGranted: Boolean = false,
  val mediaProjectionActive: Boolean = false,
  val authorizedFolderCount: Int = 0,
)
