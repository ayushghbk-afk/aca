package com.example.aca.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.aca.aca.AcaContainer
import com.example.aca.model.ConfirmationDecision
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class ControlForegroundService : Service() {
  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val container = AcaContainer.getInstance(this)
    when (intent?.action) {
      ACTION_STOP -> {
        container.localApiServer.stop()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        return START_NOT_STICKY
      }
      ACTION_EMERGENCY_STOP -> {
        container.stateManager.triggerEmergencyStop("Emergency Stop tapped in notification")
        container.sensitiveActionGuard.denyAllPending()
        updateNotification(container)
        return START_STICKY
      }
      ACTION_APPROVE_CONFIRM -> {
        val id = intent.getStringExtra(EXTRA_CONFIRM_ID).orEmpty()
        if (id.isNotEmpty()) {
          container.sensitiveActionGuard.resolve(id, ConfirmationDecision.APPROVED)
          getSystemService(NotificationManager::class.java)?.cancel(id.hashCode())
        }
        return START_STICKY
      }
      ACTION_DENY_CONFIRM -> {
        val id = intent.getStringExtra(EXTRA_CONFIRM_ID).orEmpty()
        if (id.isNotEmpty()) {
          container.sensitiveActionGuard.resolve(id, ConfirmationDecision.DENIED)
          getSystemService(NotificationManager::class.java)?.cancel(id.hashCode())
        }
        return START_STICKY
      }
      else -> {
        ensureChannel()
        val notification = buildNotification(container)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
          startForeground(
            NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
          )
        } else {
          startForeground(NOTIFICATION_ID, notification)
        }

        serviceScope.launch {
          container.tokenManager.ensureInitialized()
          val port = container.settingsRepository.getCurrentSettings().port
          if (!container.stateManager.serverRunning.value || container.localApiServer.boundPort != port) {
            runCatching { container.localApiServer.start(port) }
          }
          updateNotification(container)
        }
      }
    }
    return START_STICKY
  }

  override fun onDestroy() {
    AcaContainer.getIfInitialized()?.localApiServer?.stop()
    serviceScope.cancel()
    super.onDestroy()
  }

  private fun ensureChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val mgr = getSystemService(NotificationManager::class.java)
      val channel =
        NotificationChannel(
          CHANNEL_ID,
          getString(R.string.notif_channel_bridge_name),
          NotificationManager.IMPORTANCE_LOW,
        ).apply {
          description = getString(R.string.notif_channel_bridge_desc)
        }
      mgr.createNotificationChannel(channel)
    }
  }

  private fun updateNotification(container: AcaContainer) {
    getSystemService(NotificationManager::class.java)
      ?.notify(NOTIFICATION_ID, buildNotification(container))
  }

  private fun buildNotification(container: AcaContainer): Notification {
    val openIntent =
      PendingIntent.getActivity(
        this,
        10,
        Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE,
      )
    val emergencyIntent =
      PendingIntent.getService(
        this,
        11,
        Intent(this, ControlForegroundService::class.java).apply { action = ACTION_EMERGENCY_STOP },
        PendingIntent.FLAG_IMMUTABLE,
      )
    val stopIntent =
      PendingIntent.getService(
        this,
        12,
        Intent(this, ControlForegroundService::class.java).apply { action = ACTION_STOP },
        PendingIntent.FLAG_IMMUTABLE,
      )

    val port = container.stateManager.serverPort.value.takeIf { it > 0 } ?: 8765
    val autoEnabled = container.stateManager.automationEnabled.value
    val title =
      if (autoEnabled) "ACA Localhost Bridge • 127.0.0.1:$port"
      else "ACA Paused (Emergency Stop)"
    val text =
      if (autoEnabled) "Listening on localhost only. Tap Emergency Stop to halt actions."
      else "All mutating automation actions are blocked."

    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_launcher_foreground)
      .setContentTitle(title)
      .setContentText(text)
      .setContentIntent(openIntent)
      .addAction(0, "Emergency Stop", emergencyIntent)
      .addAction(0, "Stop Server", stopIntent)
      .setOngoing(true)
      .build()
  }

  companion object {
    private const val CHANNEL_ID = "aca_local_bridge"
    private const val NOTIFICATION_ID = 2001
    const val ACTION_START = "com.example.aca.action.START_BRIDGE"
    const val ACTION_STOP = "com.example.aca.action.STOP_BRIDGE"
    const val ACTION_EMERGENCY_STOP = "com.example.aca.action.EMERGENCY_STOP"
    const val ACTION_APPROVE_CONFIRM = "com.example.aca.action.APPROVE_CONFIRM"
    const val ACTION_DENY_CONFIRM = "com.example.aca.action.DENY_CONFIRM"
    const val EXTRA_CONFIRM_ID = "confirm_id"

    fun start(context: Context) {
      val intent = Intent(context, ControlForegroundService::class.java).apply { action = ACTION_START }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(intent)
      } else {
        context.startService(intent)
      }
    }

    fun stop(context: Context) {
      context.startService(
        Intent(context, ControlForegroundService::class.java).apply { action = ACTION_STOP }
      )
    }
  }
}
