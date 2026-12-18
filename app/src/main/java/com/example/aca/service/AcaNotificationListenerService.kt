package com.example.aca.service

import android.app.ActivityOptions
import android.app.Notification
import android.content.Intent
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.example.aca.aca.AcaContainer
import com.example.aca.model.NotificationItem
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

class AcaNotificationListenerService : NotificationListenerService() {
  override fun onListenerConnected() {
    super.onListenerConnected()
    instanceRef.set(this)
    refreshSnapshot()
    AcaContainer.getIfInitialized()?.stateManager?.updatePermissionStatus {
      it.copy(notificationListenerEnabled = true)
    }
    AcaContainer.getIfInitialized()?.stateManager?.emitEvent(
      "service_connected",
      JSONObject().put("service", "notification_listener"),
    )
  }

  override fun onListenerDisconnected() {
    instanceRef.compareAndSet(this, null)
    AcaContainer.getIfInitialized()?.stateManager?.updatePermissionStatus {
      it.copy(notificationListenerEnabled = false)
    }
    super.onListenerDisconnected()
  }

  override fun onNotificationPosted(sbn: StatusBarNotification?) {
    refreshSnapshot()
    if (sbn != null) {
      val item = toItem(sbn)
      AcaContainer.getIfInitialized()?.stateManager?.emitEvent(
        "notification_posted",
        item.toJson(),
      )
    }
  }

  override fun onNotificationRemoved(sbn: StatusBarNotification?) {
    refreshSnapshot()
    if (sbn != null) {
      AcaContainer.getIfInitialized()?.stateManager?.emitEvent(
        "notification_removed",
        JSONObject().apply {
          put("key", sbn.key)
          put("package_name", sbn.packageName.orEmpty())
        },
      )
    }
  }

  fun refreshSnapshot(): List<NotificationItem> {
    val active = runCatching { activeNotifications?.toList().orEmpty() }.getOrDefault(emptyList())
    val items = active.map { toItem(it) }.sortedByDescending { it.postTimeMs }
    _notifications.value = items
    return items
  }

  fun findStatusBarNotification(key: String): StatusBarNotification? {
    val active = runCatching { activeNotifications?.toList().orEmpty() }.getOrDefault(emptyList())
    return active.firstOrNull { it.key == key }
  }

  fun openNotificationContent(key: String): Boolean {
    val sbn = findStatusBarNotification(key) ?: return false
    val pendingIntent = sbn.notification.contentIntent ?: return false
    return runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        val opts =
          ActivityOptions.makeBasic()
            .setPendingIntentBackgroundActivityStartMode(
              ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            )
            .toBundle()
        pendingIntent.send(this, 0, Intent(), null, null, null, opts)
      } else {
        pendingIntent.send()
      }
      true
    }.getOrDefault(false)
  }

  private fun toItem(sbn: StatusBarNotification): NotificationItem {
    val extras = sbn.notification.extras
    val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
    val bigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
    val text =
      bigText.ifBlank { extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty() }
    val subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
    return NotificationItem(
      key = sbn.key,
      packageName = sbn.packageName.orEmpty(),
      title = title.take(200),
      text = text.take(500),
      subText = subText?.take(150),
      postTimeMs = sbn.postTime,
      isOngoing = sbn.isOngoing,
      isClearable = sbn.isClearable,
      category = sbn.notification.category,
    )
  }

  companion object {
    private val instanceRef = AtomicReference<AcaNotificationListenerService?>(null)
    private val _notifications = MutableStateFlow<List<NotificationItem>>(emptyList())
    val notifications: StateFlow<List<NotificationItem>> = _notifications.asStateFlow()

    fun getInstance(): AcaNotificationListenerService? = instanceRef.get()
  }
}
