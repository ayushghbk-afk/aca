package com.example.aca.aca

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.aca.data.AuditRepository
import com.example.aca.data.SettingsRepository
import com.example.aca.data.db.AcaDatabase
import com.example.aca.engine.AccessibilityEngine
import com.example.aca.engine.ScreenEngine
import com.example.aca.engine.TouchEngine
import com.example.aca.module.AppManagerModule
import com.example.aca.module.DeviceInfoModule
import com.example.aca.module.FilesModule
import com.example.aca.module.NotificationModule
import com.example.aca.security.AutomationStateManager
import com.example.aca.security.RateLimiter
import com.example.aca.security.SensitiveActionGuard
import com.example.aca.security.TokenManager
import com.example.aca.server.ActionDispatcher
import com.example.aca.server.LocalApiServer
import com.example.aca.service.ControlForegroundService

class AcaContainer private constructor(context: Context) {
  private val appContext = context.applicationContext

  val settingsRepository = SettingsRepository(appContext)
  val database = AcaDatabase.getInstance(appContext)
  val auditRepository = AuditRepository(database.auditLogDao())
  val tokenManager = TokenManager(appContext)
  val rateLimiter = RateLimiter()
  val stateManager = AutomationStateManager()
  val sensitiveActionGuard = SensitiveActionGuard(stateManager)

  val screenEngine = ScreenEngine(appContext, stateManager)
  val accessibilityEngine = AccessibilityEngine(appContext, screenEngine)
  val touchEngine = TouchEngine(screenEngine, accessibilityEngine)
  val appManagerModule = AppManagerModule(appContext, accessibilityEngine)
  val notificationModule = NotificationModule(appContext)
  val deviceInfoModule = DeviceInfoModule(appContext, screenEngine)
  val filesModule = FilesModule(appContext, settingsRepository)

  val actionDispatcher =
    ActionDispatcher(
      settingsRepository = settingsRepository,
      stateManager = stateManager,
      auditRepository = auditRepository,
      sensitiveActionGuard = sensitiveActionGuard,
      accessibilityEngine = accessibilityEngine,
      touchEngine = touchEngine,
      screenEngine = screenEngine,
      appManagerModule = appManagerModule,
      notificationModule = notificationModule,
      deviceInfoModule = deviceInfoModule,
      filesModule = filesModule,
      onConfirmationRequested = { id, action, summary ->
        postConfirmationNotification(id, action, summary)
      },
    )

  val localApiServer =
    LocalApiServer(
      tokenManager = tokenManager,
      rateLimiter = rateLimiter,
      stateManager = stateManager,
      dispatcher = actionDispatcher,
      rateLimitProvider = { settingsRepository.getCurrentSettings().rateLimitPerMinute },
    )

  fun refreshPermissionStatuses(hasPostNotifications: Boolean) {
    stateManager.updatePermissionStatus { current ->
      current.copy(
        accessibilityEnabled = accessibilityEngine.isServiceEnabled(),
        notificationListenerEnabled = notificationModule.isListenerEnabled(),
        postNotificationsGranted = hasPostNotifications,
        mediaProjectionActive = screenEngine.mediaProjectionActive.value,
      )
    }
  }

  private fun postConfirmationNotification(id: String, action: String, summary: String) {
    runCatching {
      val mgr = appContext.getSystemService(NotificationManager::class.java) ?: return
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val channel =
          NotificationChannel(
            CONFIRM_CHANNEL_ID,
            appContext.getString(R.string.notif_channel_confirm_name),
            NotificationManager.IMPORTANCE_HIGH,
          ).apply {
            description = appContext.getString(R.string.notif_channel_confirm_desc)
          }
        mgr.createNotificationChannel(channel)
      }

      val openIntent =
        PendingIntent.getActivity(
          appContext,
          id.hashCode(),
          Intent(appContext, MainActivity::class.java),
          PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
      val approveIntent =
        PendingIntent.getService(
          appContext,
          id.hashCode() + 1,
          Intent(appContext, ControlForegroundService::class.java).apply {
            this.action = ControlForegroundService.ACTION_APPROVE_CONFIRM
            putExtra(ControlForegroundService.EXTRA_CONFIRM_ID, id)
          },
          PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
      val denyIntent =
        PendingIntent.getService(
          appContext,
          id.hashCode() + 2,
          Intent(appContext, ControlForegroundService::class.java).apply {
            this.action = ControlForegroundService.ACTION_DENY_CONFIRM
            putExtra(ControlForegroundService.EXTRA_CONFIRM_ID, id)
          },
          PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

      val notif =
        NotificationCompat.Builder(appContext, CONFIRM_CHANNEL_ID)
          .setSmallIcon(R.drawable.ic_launcher_foreground)
          .setContentTitle("ACA Approval Needed: $action")
          .setContentText(summary)
          .setPriority(NotificationCompat.PRIORITY_HIGH)
          .setAutoCancel(true)
          .setContentIntent(openIntent)
          .addAction(0, "Approve", approveIntent)
          .addAction(0, "Deny", denyIntent)
          .build()
      mgr.notify(id.hashCode(), notif)
    }
  }

  companion object {
    private const val CONFIRM_CHANNEL_ID = "aca_confirmations"
    @Volatile private var instance: AcaContainer? = null

    fun getInstance(context: Context): AcaContainer {
      return instance
        ?: synchronized(this) {
          instance ?: AcaContainer(context).also { instance = it }
        }
    }

    fun getIfInitialized(): AcaContainer? = instance
  }
}
