package com.example.aca.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.ScreenshotMonitor
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.aca.model.ClientSessionInfo
import com.example.aca.model.ConfirmationDecision
import com.example.aca.model.PendingConfirmation
import com.example.aca.model.PermissionStatusSnapshot
import com.example.aca.ui.components.BubbleCard
import com.example.aca.ui.components.MonoCodeBox
import com.example.aca.ui.components.PillButton
import com.example.aca.ui.components.PillOutlinedButton
import com.example.aca.ui.components.PillTone
import com.example.aca.ui.components.SectionHeader
import com.example.aca.ui.components.StatusPill
import com.example.ui.theme.StatusDangerFg

@Composable
fun DashboardScreen(
  automationEnabled: Boolean,
  emergencyStopActive: Boolean,
  serverRunning: Boolean,
  serverPort: Int,
  configuredPort: Int,
  permissions: PermissionStatusSnapshot,
  connectedClients: List<ClientSessionInfo>,
  pendingConfirmations: List<PendingConfirmation>,
  apiToken: String,
  onToggleServer: (Boolean) -> Unit,
  onToggleAutomation: (Boolean) -> Unit,
  onEmergencyStop: () -> Unit,
  onResolveConfirmation: (String, Boolean) -> Unit,
  onOpenAccessibilitySettings: () -> Unit,
  onOpenNotificationListenerSettings: () -> Unit,
  onRequestMediaProjection: () -> Unit,
  onStopMediaProjection: () -> Unit,
  onPickSafFolder: () -> Unit,
  onCopyTermuxConfig: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val activePort = if (serverPort > 0) serverPort else configuredPort

  Column(
    modifier =
      modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    // Section 1: Service Status, Automation Gate & Emergency Stop
    BubbleCard {
      SectionHeader(
        title = "Bridge Control",
        subtitle =
          if (serverRunning) "Listening on 127.0.0.1:$activePort"
          else "Localhost server stopped (port $activePort)",
        icon = Icons.Rounded.Lan,
        trailing = {
          StatusPill(
            label =
              when {
                emergencyStopActive -> "Stopped"
                serverRunning && automationEnabled -> "Active"
                serverRunning -> "Paused"
                else -> "Offline"
              },
            tone =
              when {
                emergencyStopActive -> PillTone.DANGER
                serverRunning && automationEnabled -> PillTone.SUCCESS
                serverRunning -> PillTone.WARNING
                else -> PillTone.NEUTRAL
              },
          )
        },
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Allow Automation Actions", style = MaterialTheme.typography.titleSmall)
          Text(
            text =
              if (automationEnabled) "Touch, UI clicks, and app launches permitted"
              else "Read-only inspection only; mutating calls return 423 Locked",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Switch(
          checked = automationEnabled,
          onCheckedChange = onToggleAutomation,
          modifier = Modifier.testTag("automation_toggle_switch"),
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        PillButton(
          text = if (serverRunning) "Stop Server" else "Start Server",
          icon = if (serverRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
          onClick = { onToggleServer(!serverRunning) },
          modifier = Modifier.weight(1f).testTag("server_toggle_button"),
        )
        PillButton(
          text = "Emergency Stop",
          icon = Icons.Rounded.PowerSettingsNew,
          containerColor = StatusDangerFg,
          onClick = onEmergencyStop,
          modifier = Modifier.weight(1f).testTag("emergency_stop_button"),
        )
      }
    }

    // Section 2: Permission & Module Readiness Dashboard
    BubbleCard {
      SectionHeader(
        title = "Permission Status",
        subtitle = "Explicit Android capabilities granted to ACA",
        icon = Icons.Rounded.Security,
      )

      PermissionItemRow(
        icon = Icons.Rounded.AccessibilityNew,
        title = "Accessibility Engine",
        statusText = if (permissions.accessibilityEnabled) "Connected" else "Disabled",
        granted = permissions.accessibilityEnabled,
        actionText = if (permissions.accessibilityEnabled) "Settings" else "Enable",
        testTag = "perm_accessibility_button",
        onClick = onOpenAccessibilitySettings,
      )
      HorizontalDivider(color = MaterialTheme.colorScheme.outline)

      PermissionItemRow(
        icon = Icons.Rounded.NotificationsActive,
        title = "Notification Listener",
        statusText = if (permissions.notificationListenerEnabled) "Connected" else "Disabled",
        granted = permissions.notificationListenerEnabled,
        actionText = if (permissions.notificationListenerEnabled) "Settings" else "Enable",
        testTag = "perm_notification_button",
        onClick = onOpenNotificationListenerSettings,
      )
      HorizontalDivider(color = MaterialTheme.colorScheme.outline)

      PermissionItemRow(
        icon = Icons.Rounded.ScreenshotMonitor,
        title = "MediaProjection Capture",
        statusText =
          if (permissions.mediaProjectionActive) "Active session"
          else "Standby (Accessibility fallback ready on Android 11+)",
        granted = permissions.mediaProjectionActive,
        actionText = if (permissions.mediaProjectionActive) "Stop" else "Authorize",
        testTag = "perm_mediaprojection_button",
        onClick = {
          if (permissions.mediaProjectionActive) onStopMediaProjection()
          else onRequestMediaProjection()
        },
      )
      HorizontalDivider(color = MaterialTheme.colorScheme.outline)

      PermissionItemRow(
        icon = Icons.Rounded.FolderOpen,
        title = "Authorized SAF Folders",
        statusText = "${permissions.authorizedFolderCount} folder(s) accessible",
        granted = permissions.authorizedFolderCount > 0,
        actionText = "Add Folder",
        testTag = "perm_saf_button",
        onClick = onPickSafFolder,
      )
    }

    // Section 3: Pending Approvals or Termux Bridge Quick Connect
    val activePending = pendingConfirmations.filter { it.decision == ConfirmationDecision.PENDING }
    BubbleCard {
      if (activePending.isNotEmpty()) {
        SectionHeader(
          title = "Approval Required (${activePending.size})",
          subtitle = "Confirm or deny sensitive automation requests",
          icon = Icons.Rounded.WarningAmber,
        )
        activePending.forEach { item ->
          Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text("${item.action}: ${item.summary}", style = MaterialTheme.typography.titleSmall)
            Text(
              item.riskReason,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              PillButton(
                text = "Approve",
                onClick = { onResolveConfirmation(item.id, true) },
                modifier = Modifier.weight(1f).testTag("approve_confirm_${item.id}"),
              )
              PillOutlinedButton(
                text = "Deny",
                onClick = { onResolveConfirmation(item.id, false) },
                modifier = Modifier.weight(1f).testTag("deny_confirm_${item.id}"),
              )
            }
          }
        }
      } else {
        SectionHeader(
          title = "Termux & Clients (${connectedClients.size})",
          subtitle = "Connect your Termux client & Rust MCP on localhost",
          icon = Icons.Rounded.Lan,
        )
        MonoCodeBox(
          text =
            "export ACA_URL=\"http://127.0.0.1:$activePort\"\n" +
              "export ACA_TOKEN=\"${if (apiToken.length > 12) apiToken.take(8) + "••••••••" else "generating..."}\"",
        )
        PillOutlinedButton(
          text = "Copy Termux Env Exports",
          icon = Icons.Rounded.ContentCopy,
          onClick = onCopyTermuxConfig,
          modifier = Modifier.fillMaxWidth().testTag("copy_termux_env_button"),
        )
      }
    }

    Spacer(Modifier.height(8.dp))
  }
}

@Composable
private fun PermissionItemRow(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  title: String,
  statusText: String,
  granted: Boolean,
  actionText: String,
  testTag: String,
  onClick: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        StatusPill(
          label = if (granted) "Ready" else "Off",
          tone = if (granted) PillTone.SUCCESS else PillTone.NEUTRAL,
        )
      }
      Text(
        text = statusText,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    PillOutlinedButton(
      text = actionText,
      icon = icon,
      onClick = onClick,
      modifier = Modifier.testTag(testTag),
    )
  }
}
