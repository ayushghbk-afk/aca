package com.example.aca.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.ScreenshotMonitor
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.aca.model.PermissionStatusSnapshot
import com.example.aca.ui.components.BubbleCard
import com.example.aca.ui.components.PillButton
import com.example.aca.ui.components.PillOutlinedButton
import com.example.aca.ui.components.PillTone
import com.example.aca.ui.components.SectionHeader
import com.example.aca.ui.components.StatusPill

@Composable
fun OnboardingScreen(
  permissions: PermissionStatusSnapshot,
  onRequestNotifications: () -> Unit,
  onOpenAccessibilitySettings: () -> Unit,
  onOpenNotificationListenerSettings: () -> Unit,
  onRequestMediaProjection: () -> Unit,
  onPickSafFolder: () -> Unit,
  onFinishOnboarding: () -> Unit,
  modifier: Modifier = Modifier,
) {
  BackHandler { onFinishOnboarding() }

  Column(
    modifier =
      modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    // Section 1: Security & Localhost Promise
    BubbleCard {
      SectionHeader(
        title = "Android Control API",
        subtitle = "Localhost-only automation bridge for Termux",
        icon = Icons.Rounded.Security,
      )
      Text(
        text =
          "ACA binds strictly to 127.0.0.1 and requires a Bearer token for every action. It never requires root, never opens external ports, and never extracts password fields.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        StatusPill("127.0.0.1 Only", PillTone.PRIMARY)
        StatusPill("Token Auth", PillTone.SUCCESS)
      }
    }

    // Section 2: Explicit Permission Onboarding
    BubbleCard {
      SectionHeader(
        title = "Grant Required Capabilities",
        subtitle = "Enable only the modules your workflow needs",
        icon = Icons.Rounded.VerifiedUser,
      )

      OnboardingPermissionRow(
        icon = Icons.Rounded.AccessibilityNew,
        title = "Accessibility Engine",
        description = "Inspect UI elements, dispatch taps, swipes, and text input.",
        granted = permissions.accessibilityEnabled,
        buttonLabel = "Open Settings",
        testTag = "onboard_accessibility_btn",
        onClick = onOpenAccessibilitySettings,
      )

      OnboardingPermissionRow(
        icon = Icons.Rounded.NotificationsActive,
        title = "Notification Bridge",
        description = "Read and manage permitted notifications.",
        granted = permissions.notificationListenerEnabled,
        buttonLabel = "Grant Access",
        testTag = "onboard_notification_listener_btn",
        onClick = onOpenNotificationListenerSettings,
      )

      OnboardingPermissionRow(
        icon = Icons.Rounded.NotificationsActive,
        title = "Status & Approval Alerts",
        description = "Show persistent bridge status and sensitive-action prompts.",
        granted = permissions.postNotificationsGranted,
        buttonLabel = "Allow Alerts",
        testTag = "onboard_post_notif_btn",
        onClick = onRequestNotifications,
      )

      OnboardingPermissionRow(
        icon = Icons.Rounded.ScreenshotMonitor,
        title = "Screen Capture (Optional)",
        description = "MediaProjection pixel screenshots with live status chip.",
        granted = permissions.mediaProjectionActive,
        buttonLabel = "Authorize",
        testTag = "onboard_media_projection_btn",
        onClick = onRequestMediaProjection,
      )

      OnboardingPermissionRow(
        icon = Icons.Rounded.FolderOpen,
        title = "Authorized Folders (SAF)",
        description = "Grant scoped read/write access to specific folders.",
        granted = permissions.authorizedFolderCount > 0,
        buttonLabel = "Pick Folder",
        testTag = "onboard_saf_btn",
        onClick = onPickSafFolder,
      )
    }

    // Section 3: Finish Setup
    BubbleCard {
      Text(
        text = "You can adjust permissions, rotate your API token, or trigger Emergency Stop anytime from the Control dashboard.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      PillButton(
        text = "Continue to Control Dashboard",
        icon = Icons.Rounded.CheckCircle,
        onClick = onFinishOnboarding,
        modifier = Modifier.fillMaxWidth().testTag("finish_onboarding_button"),
      )
    }

    Spacer(Modifier.height(12.dp))
  }
}

@Composable
private fun OnboardingPermissionRow(
  icon: ImageVector,
  title: String,
  description: String,
  granted: Boolean,
  buttonLabel: String,
  testTag: String,
  onClick: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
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
          label = if (granted) "Ready" else "Needed",
          tone = if (granted) PillTone.SUCCESS else PillTone.WARNING,
        )
      }
      Text(
        text = description,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    PillOutlinedButton(
      text = if (granted) "Manage" else buttonLabel,
      icon = icon,
      onClick = onClick,
      modifier = Modifier.testTag(testTag),
    )
  }
}
