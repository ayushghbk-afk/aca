package com.example.aca.module

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import com.example.aca.model.ActionResult
import com.example.aca.model.ActionStatus
import com.example.aca.service.AcaNotificationListenerService
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

class NotificationModule(private val context: Context) {
  fun isListenerEnabled(): Boolean {
    if (AcaNotificationListenerService.getInstance() != null) return true
    val flat = ComponentName(context, AcaNotificationListenerService::class.java).flattenToString()
    val enabled =
      Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        ?: return false
    return enabled.split(':').any { it.equals(flat, ignoreCase = true) }
  }

  fun listNotifications(): ActionResult {
    val service =
      AcaNotificationListenerService.getInstance()
        ?: return ActionResult(
          success = false,
          action = "list_notifications",
          status = ActionStatus.PERMISSION_UNAVAILABLE,
          message =
            "Notification access is not enabled or service disconnected. Grant Notification Access to ACA Notification Bridge.",
          errorCode = "notification_listener_disconnected",
        )
    val items = service.refreshSnapshot()
    val arr = JSONArray()
    items.forEach { arr.put(it.toJson()) }
    return ActionResult(
      success = true,
      action = "list_notifications",
      status = ActionStatus.VERIFIED,
      message = "Retrieved ${items.size} active notification(s)",
      verified = true,
      data =
        JSONObject().apply {
          put("count", items.size)
          put("notifications", arr)
        },
    )
  }

  suspend fun dismissNotification(key: String): ActionResult {
    val service =
      AcaNotificationListenerService.getInstance()
        ?: return ActionResult(
          success = false,
          action = "dismiss_notification",
          status = ActionStatus.PERMISSION_UNAVAILABLE,
          message = "Notification listener service is not connected",
          errorCode = "notification_listener_disconnected",
        )
    val target =
      service.findStatusBarNotification(key)
        ?: return ActionResult(
          success = false,
          action = "dismiss_notification",
          status = ActionStatus.FAILED,
          message = "Notification '$key' not found",
          errorCode = "notification_not_found",
        )
    if (!target.isClearable) {
      return ActionResult(
        success = false,
        action = "dismiss_notification",
        status = ActionStatus.FAILED,
        message = "Notification '$key' is ongoing or not clearable by user apps",
        errorCode = "notification_not_clearable",
      )
    }

    service.cancelNotification(key)
    delay(220L)
    val stillPresent = service.refreshSnapshot().any { it.key == key }
    return ActionResult(
      success = !stillPresent,
      action = "dismiss_notification",
      status = if (!stillPresent) ActionStatus.VERIFIED else ActionStatus.DISPATCHED,
      message =
        if (!stillPresent) "Notification dismissed and removal verified"
        else "Dismiss requested; notification still present",
      verified = !stillPresent,
      data = JSONObject().put("key", key),
    )
  }

  fun openNotification(key: String): ActionResult {
    val service =
      AcaNotificationListenerService.getInstance()
        ?: return ActionResult(
          success = false,
          action = "open_notification",
          status = ActionStatus.PERMISSION_UNAVAILABLE,
          message = "Notification listener service is not connected",
          errorCode = "notification_listener_disconnected",
        )
    val opened = service.openNotificationContent(key)
    return if (opened) {
      ActionResult(
        success = true,
        action = "open_notification",
        status = ActionStatus.DISPATCHED,
        message = "Opened notification content intent",
        verified = false,
        data = JSONObject().put("key", key),
      )
    } else {
      ActionResult(
        success = false,
        action = "open_notification",
        status = ActionStatus.FAILED,
        message = "Notification '$key' has no actionable content intent or could not be opened",
        errorCode = "notification_open_failed",
      )
    }
  }
}
