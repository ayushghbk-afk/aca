package com.example.aca.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.aca.model.AcaSettings
import com.example.aca.model.SafFolderEntry
import com.example.aca.model.ThemeMode
import com.example.aca.ui.components.BubbleCard
import com.example.aca.ui.components.MonoCodeBox
import com.example.aca.ui.components.PillButton
import com.example.aca.ui.components.PillOutlinedButton
import com.example.aca.ui.components.SectionHeader
import com.example.ui.theme.JetBrainsMonoFamily

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
  settings: AcaSettings,
  apiToken: String,
  safFolders: List<SafFolderEntry>,
  onCopyToken: () -> Unit,
  onRotateToken: () -> Unit,
  onSavePort: (Int) -> Unit,
  onSaveRateLimit: (Int) -> Unit,
  onToggleSensitiveConfirmation: (Boolean) -> Unit,
  onToggleModule: (String, Boolean) -> Unit,
  onPickSafFolder: () -> Unit,
  onRevokeSafFolder: (String) -> Unit,
  onSelectThemeMode: (ThemeMode) -> Unit,
  onReopenOnboarding: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var revealToken by remember { mutableStateOf(false) }
  var portText by remember(settings.port) { mutableStateOf(settings.port.toString()) }
  var rateText by remember(settings.rateLimitPerMinute) { mutableStateOf(settings.rateLimitPerMinute.toString()) }

  val maskedToken =
    if (apiToken.length > 12) "${apiToken.take(8)}••••••••••••••••${apiToken.takeLast(4)}"
    else "••••••••"

  Column(
    modifier =
      modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    // Section 1: API Token & Security Controls
    BubbleCard {
      SectionHeader(
        title = "API Token & Security",
        subtitle = "Keystore-encrypted Bearer credential for 127.0.0.1",
        icon = Icons.Rounded.Key,
      )

      MonoCodeBox(text = if (revealToken) apiToken else maskedToken)

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(
          onClick = { revealToken = !revealToken },
          modifier = Modifier.testTag("toggle_reveal_token_button"),
        ) {
          Icon(
            imageVector = if (revealToken) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
            contentDescription = if (revealToken) "Hide token" else "Reveal token",
          )
        }
        PillOutlinedButton(
          text = "Copy",
          icon = Icons.Rounded.ContentCopy,
          onClick = onCopyToken,
          modifier = Modifier.weight(1f).testTag("copy_token_button"),
        )
        PillButton(
          text = "Rotate",
          icon = Icons.Rounded.Refresh,
          onClick = onRotateToken,
          modifier = Modifier.weight(1f).testTag("rotate_token_button"),
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Confirm Sensitive Actions", style = MaterialTheme.typography.titleSmall)
          Text(
            text = "Require explicit approval before purchases, messages, account edits, or file deletions",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Switch(
          checked = settings.requireSensitiveConfirmation,
          onCheckedChange = onToggleSensitiveConfirmation,
          modifier = Modifier.testTag("sensitive_confirmation_switch"),
        )
      }

      Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        OutlinedTextField(
          value = portText,
          onValueChange = { portText = it.filter { ch -> ch.isDigit() } },
          label = { Text("Port") },
          singleLine = true,
          modifier = Modifier.weight(1f).testTag("port_input"),
        )
        OutlinedTextField(
          value = rateText,
          onValueChange = { rateText = it.filter { ch -> ch.isDigit() } },
          label = { Text("Req / min") },
          singleLine = true,
          modifier = Modifier.weight(1f).testTag("rate_limit_input"),
        )
        PillOutlinedButton(
          text = "Apply",
          onClick = {
            portText.toIntOrNull()?.let(onSavePort)
            rateText.toIntOrNull()?.let(onSaveRateLimit)
          },
          modifier = Modifier.testTag("apply_server_settings_button"),
        )
      }
    }

    // Section 2: Module Toggles & SAF Folders
    BubbleCard {
      SectionHeader(
        title = "Modules & Scoped Files",
        subtitle = "Enable capabilities and manage SAF folders",
        icon = Icons.Rounded.Tune,
      )

      ModuleSwitchRow("Accessibility Engine", settings.moduleAccessibilityEnabled) {
        onToggleModule("accessibility", it)
      }
      ModuleSwitchRow("Notification Listener", settings.moduleNotificationsEnabled) {
        onToggleModule("notifications", it)
      }
      ModuleSwitchRow("Screen Capture", settings.moduleScreenCaptureEnabled) {
        onToggleModule("screen", it)
      }
      ModuleSwitchRow("SAF Files Module", settings.moduleFilesEnabled) {
        onToggleModule("files", it)
      }
      ModuleSwitchRow("App Manager", settings.moduleAppsEnabled) {
        onToggleModule("apps", it)
      }

      PillOutlinedButton(
        text = "Authorize Folder via SAF",
        icon = Icons.Rounded.FolderOpen,
        onClick = onPickSafFolder,
        modifier = Modifier.fillMaxWidth().testTag("settings_add_saf_button"),
      )

      safFolders.forEach { folder ->
        Surface(
          shape = RoundedCornerShape(14.dp),
          color = MaterialTheme.colorScheme.surfaceVariant,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(folder.displayName, style = MaterialTheme.typography.titleSmall)
              Text(
                text = folder.uriString,
                fontFamily = JetBrainsMonoFamily,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            PillOutlinedButton(
              text = "Revoke",
              onClick = { onRevokeSafFolder(folder.uriString) },
            )
          }
        }
      }
    }

    // Section 3: Theme & Onboarding
    BubbleCard {
      SectionHeader(
        title = "Appearance & Setup",
        subtitle = "Clean light/dark theme and onboarding guide",
        icon = Icons.Rounded.Palette,
      )

      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ThemeMode.entries.forEach { mode ->
          FilterChip(
            selected = settings.themeMode == mode,
            onClick = { onSelectThemeMode(mode) },
            label = {
              Text(
                when (mode) {
                  ThemeMode.LIGHT -> "Light"
                  ThemeMode.DARK -> "Dark"
                  ThemeMode.SYSTEM -> "System"
                }
              )
            },
            modifier = Modifier.testTag("theme_${mode.name.lowercase()}_chip"),
          )
        }
      }

      PillOutlinedButton(
        text = "Open Permission Onboarding Guide",
        onClick = onReopenOnboarding,
        modifier = Modifier.fillMaxWidth().testTag("reopen_onboarding_button"),
      )
    }

    Spacer(Modifier.height(8.dp))
  }
}

@Composable
private fun ModuleSwitchRow(
  title: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(title, style = MaterialTheme.typography.bodyLarge)
    Switch(checked = checked, onCheckedChange = onCheckedChange)
  }
}
