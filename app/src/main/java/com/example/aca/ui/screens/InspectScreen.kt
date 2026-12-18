package com.example.aca.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.aca.model.NotificationItem
import com.example.aca.model.ScreenDump
import com.example.aca.ui.components.BubbleCard
import com.example.aca.ui.components.MonoCodeBox
import com.example.aca.ui.components.PillButton
import com.example.aca.ui.components.PillOutlinedButton
import com.example.aca.ui.components.PillTone
import com.example.aca.ui.components.SectionHeader
import com.example.aca.ui.components.StatusPill
import com.example.ui.theme.JetBrainsMonoFamily
import org.json.JSONObject

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InspectScreen(
  latestDump: ScreenDump?,
  screenshotBytes: ByteArray?,
  testOutput: String?,
  liveNotifications: List<NotificationItem>,
  deviceInfo: JSONObject?,
  onRefreshDump: () -> Unit,
  onCaptureScreenshot: () -> Unit,
  onRunAction: (method: String, path: String, body: JSONObject) -> Unit,
  modifier: Modifier = Modifier,
) {
  var selectedMode by remember { mutableIntStateOf(0) } // 0=Click/Type, 1=Tap/Swipe, 2=System/App
  var identifierInput by remember { mutableStateOf("") }
  var textInput by remember { mutableStateOf("") }
  var xInput by remember { mutableStateOf("540") }
  var yInput by remember { mutableStateOf("1200") }
  var packageInput by remember { mutableStateOf("com.android.settings") }

  Column(
    modifier =
      modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    // Section 1: Live Screen & UI Hierarchy Inspector
    BubbleCard {
      SectionHeader(
        title = "Live UI Inspector",
        subtitle =
          if (latestDump != null) {
            "${latestDump.packageName.ifBlank { "Unknown" }} • ${latestDump.widthPx}x${latestDump.heightPx} (${latestDump.orientation})"
          } else {
            "Capture active window nodes or screen pixels"
          },
        icon = Icons.Rounded.Visibility,
        trailing = {
          StatusPill(
            label = "${latestDump?.interactiveNodes?.size ?: 0} nodes",
            tone = if (latestDump != null) PillTone.PRIMARY else PillTone.NEUTRAL,
          )
        },
      )

      Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PillButton(
          text = "Inspect UI",
          icon = Icons.Rounded.Refresh,
          onClick = onRefreshDump,
          modifier = Modifier.weight(1f).testTag("inspect_ui_button"),
        )
        PillOutlinedButton(
          text = "Screenshot",
          icon = Icons.Rounded.Screenshot,
          onClick = onCaptureScreenshot,
          modifier = Modifier.weight(1f).testTag("capture_screenshot_button"),
        )
      }

      if (screenshotBytes != null) {
        val bitmap =
          remember(screenshotBytes) {
            BitmapFactory.decodeByteArray(screenshotBytes, 0, screenshotBytes.size)?.asImageBitmap()
          }
        if (bitmap != null) {
          Image(
            bitmap = bitmap,
            contentDescription = "Captured screen preview",
            modifier =
              Modifier.fillMaxWidth()
                .height(180.dp)
                .clip(RoundedCornerShape(16.dp)),
            contentScale = ContentScale.Fit,
          )
        }
      }

      if (latestDump != null && latestDump.interactiveNodes.isNotEmpty()) {
        Text(
          "Tap an element below to prefill the Test Panel:",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          latestDump.interactiveNodes.take(8).forEach { node ->
            val label = node.text ?: node.contentDescription ?: node.resourceId ?: node.className.substringAfterLast('.')
            Surface(
              shape = RoundedCornerShape(14.dp),
              color = MaterialTheme.colorScheme.surfaceVariant,
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
              modifier =
                Modifier.fillMaxWidth().clickable {
                  identifierInput = node.text ?: node.contentDescription ?: node.resourceId ?: node.nodeId
                  xInput = node.bounds.centerX.toString()
                  yInput = node.bounds.centerY.toString()
                },
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  Text(
                    text = "${node.nodeId} • (${node.bounds.centerX}, ${node.bounds.centerY}) • ${node.className.substringAfterLast('.')}",
                    fontFamily = JetBrainsMonoFamily,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
                StatusPill(
                  label = if (node.editable) "Edit" else if (node.clickable) "Tap" else "View",
                  tone = if (node.editable) PillTone.PRIMARY else PillTone.NEUTRAL,
                )
              }
            }
          }
        }
      }
    }

    // Section 2: Interactive Test Action Panel
    BubbleCard {
      SectionHeader(
        title = "Test Action Panel",
        subtitle = "Dispatch verified actions through local dispatcher",
        icon = Icons.Rounded.TouchApp,
      )

      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
          selected = selectedMode == 0,
          onClick = { selectedMode = 0 },
          label = { Text("Click & Type") },
          modifier = Modifier.testTag("mode_semantic_chip"),
        )
        FilterChip(
          selected = selectedMode == 1,
          onClick = { selectedMode = 1 },
          label = { Text("Coordinates & Scroll") },
          modifier = Modifier.testTag("mode_touch_chip"),
        )
        FilterChip(
          selected = selectedMode == 2,
          onClick = { selectedMode = 2 },
          label = { Text("System & Apps") },
          modifier = Modifier.testTag("mode_system_chip"),
        )
      }

      when (selectedMode) {
        0 -> {
          OutlinedTextField(
            value = identifierInput,
            onValueChange = { identifierInput = it },
            label = { Text("Element text, resource ID, or node_id") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("test_identifier_input"),
          )
          OutlinedTextField(
            value = textInput,
            onValueChange = { textInput = it },
            label = { Text("Text to enter (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("test_text_input"),
          )
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton(
              text = "Click Element",
              icon = Icons.Rounded.PlayArrow,
              onClick = {
                onRunAction(
                  "POST",
                  "/api/v1/ui/click",
                  JSONObject().put("identifier", identifierInput),
                )
              },
              modifier = Modifier.weight(1f).testTag("test_click_button"),
            )
            PillOutlinedButton(
              text = "Type Text",
              onClick = {
                onRunAction(
                  "POST",
                  "/api/v1/ui/type",
                  JSONObject().apply {
                    put("text", textInput)
                    if (identifierInput.isNotBlank()) put("identifier", identifierInput)
                  },
                )
              },
              modifier = Modifier.weight(1f).testTag("test_type_button"),
            )
          }
        }
        1 -> {
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
              value = xInput,
              onValueChange = { xInput = it.filter { ch -> ch.isDigit() } },
              label = { Text("X (px)") },
              singleLine = true,
              modifier = Modifier.weight(1f).testTag("test_x_input"),
            )
            OutlinedTextField(
              value = yInput,
              onValueChange = { yInput = it.filter { ch -> ch.isDigit() } },
              label = { Text("Y (px)") },
              singleLine = true,
              modifier = Modifier.weight(1f).testTag("test_y_input"),
            )
          }
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton(
              text = "Tap (x, y)",
              onClick = {
                onRunAction(
                  "POST",
                  "/api/v1/touch/tap",
                  JSONObject()
                    .put("x", xInput.toIntOrNull() ?: -1)
                    .put("y", yInput.toIntOrNull() ?: -1),
                )
              },
              modifier = Modifier.weight(1f).testTag("test_tap_button"),
            )
            PillOutlinedButton(
              text = "Scroll Down",
              onClick = {
                onRunAction(
                  "POST",
                  "/api/v1/touch/scroll",
                  JSONObject().put("direction", "down"),
                )
              },
              modifier = Modifier.weight(1f).testTag("test_scroll_button"),
            )
          }
        }
        else -> {
          OutlinedTextField(
            value = packageInput,
            onValueChange = { packageInput = it },
            label = { Text("Target Package Name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("test_package_input"),
          )
          FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(
              text = "Launch App",
              onClick = {
                onRunAction(
                  "POST",
                  "/api/v1/apps/launch",
                  JSONObject().put("package_name", packageInput.trim()),
                )
              },
              modifier = Modifier.testTag("test_launch_app_button"),
            )
            PillOutlinedButton(
              text = "Back",
              onClick = {
                onRunAction("POST", "/api/v1/system/action", JSONObject().put("action", "back"))
              },
            )
            PillOutlinedButton(
              text = "Recents",
              onClick = {
                onRunAction("POST", "/api/v1/system/action", JSONObject().put("action", "recents"))
              },
            )
            PillOutlinedButton(
              text = "Settings",
              onClick = {
                onRunAction("POST", "/api/v1/system/action", JSONObject().put("action", "settings"))
              },
            )
          }
        }
      }

      if (!testOutput.isNullOrBlank()) {
        MonoCodeBox(text = testOutput.take(1200))
      }
    }

    // Section 3: Device Telemetry & Live Notifications
    BubbleCard {
      SectionHeader(
        title = "Device & Notifications",
        subtitle =
          if (deviceInfo != null) {
            "${deviceInfo.optString("manufacturer")} ${deviceInfo.optString("model")} • Android ${deviceInfo.optString("android_version")}"
          } else {
            "Telemetry & active notifications"
          },
        icon = Icons.Rounded.Notifications,
        trailing = {
          StatusPill(
            label = "${liveNotifications.size} active",
            tone = if (liveNotifications.isNotEmpty()) PillTone.PRIMARY else PillTone.NEUTRAL,
          )
        },
      )

      if (deviceInfo != null) {
        val battery = deviceInfo.optJSONObject("battery")
        val net = deviceInfo.optJSONObject("network")
        MonoCodeBox(
          text =
            "Battery: ${battery?.optInt("level_pct", -1)}% (charging=${battery?.optBoolean("is_charging", false)})\n" +
              "Network: connected=${net?.optBoolean("connected", false)} ${net?.optJSONArray("transports")}",
        )
      }

      if (liveNotifications.isEmpty()) {
        Text(
          text = "No active notifications captured. Ensure Notification Access is enabled if you want ACA to read alerts.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      } else {
        liveNotifications.take(4).forEach { notif ->
          Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(
              modifier = Modifier.padding(12.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Text(
                text = "${notif.title.ifBlank { notif.packageName }} (${notif.packageName})",
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              if (notif.text.isNotBlank()) {
                Text(
                  text = notif.text,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }
        }
      }
    }

    Spacer(Modifier.height(8.dp))
  }
}
