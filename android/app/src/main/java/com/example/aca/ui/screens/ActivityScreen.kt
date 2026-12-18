package com.example.aca.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.aca.data.db.AuditLogEntity
import com.example.aca.model.ClientSessionInfo
import com.example.aca.ui.components.BubbleCard
import com.example.aca.ui.components.PillOutlinedButton
import com.example.aca.ui.components.PillTone
import com.example.aca.ui.components.SectionHeader
import com.example.aca.ui.components.StatusPill
import com.example.ui.theme.JetBrainsMonoFamily
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ActivityScreen(
  auditLogs: List<AuditLogEntity>,
  connectedClients: List<ClientSessionInfo>,
  onClearLogs: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var filter by remember { mutableIntStateOf(0) } // 0=All, 1=Verified, 2=Blocked/Failed
  val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

  val filteredLogs =
    remember(auditLogs, filter) {
      when (filter) {
        1 -> auditLogs.filter { it.verified }
        2 ->
          auditLogs.filter {
            it.status == "failed" ||
              it.status == "automation_disabled" ||
              it.status == "permission_unavailable" ||
              it.status == "service_disconnected"
          }
        else -> auditLogs
      }
    }

  Column(
    modifier =
      modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    // Section 1: Summary & Filter Controls
    BubbleCard {
      SectionHeader(
        title = "Audit & Action History",
        subtitle = "Bounded local history (up to 500 recent actions)",
        icon = Icons.Rounded.History,
        trailing = {
          StatusPill("${auditLogs.size} total", PillTone.PRIMARY)
        },
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        FilterChip(
          selected = filter == 0,
          onClick = { filter = 0 },
          label = { Text("All") },
        )
        FilterChip(
          selected = filter == 1,
          onClick = { filter = 1 },
          label = { Text("Verified") },
        )
        FilterChip(
          selected = filter == 2,
          onClick = { filter = 2 },
          label = { Text("Blocked") },
        )
      }

      PillOutlinedButton(
        text = "Clear Audit History",
        icon = Icons.Rounded.DeleteSweep,
        onClick = onClearLogs,
        enabled = auditLogs.isNotEmpty(),
        modifier = Modifier.fillMaxWidth().testTag("clear_audit_button"),
      )
    }

    // Section 2: Action History List
    BubbleCard {
      SectionHeader(
        title = "Recent Events",
        subtitle = "Every API and test-panel request is recorded",
      )
      if (filteredLogs.isEmpty()) {
        Text(
          text = "No matching audit entries yet. Actions from Termux or the Test Panel appear here.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          filteredLogs.take(40).forEach { entry ->
            val tone =
              when (entry.status) {
                "verified" -> PillTone.SUCCESS
                "dispatched", "accepted", "confirmation_required" -> PillTone.WARNING
                else -> PillTone.DANGER
              }
            Surface(
              shape = RoundedCornerShape(16.dp),
              color = MaterialTheme.colorScheme.surfaceVariant,
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Text(
                    text = "${entry.action} (${entry.source})",
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  StatusPill(entry.status, tone)
                }
                Text(
                  text = entry.message,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text =
                    "${timeFormat.format(Date(entry.timestampMs))} • ${entry.endpoint} • ${entry.targetSummary} • ${entry.durationMs}ms",
                  fontFamily = JetBrainsMonoFamily,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }
        }
      }
    }

    // Section 3: Connected Localhost Clients
    BubbleCard {
      SectionHeader(
        title = "Connected Clients",
        subtitle = "Active HTTP and WebSocket sessions on 127.0.0.1",
        icon = Icons.Rounded.Hub,
      )
      if (connectedClients.isEmpty()) {
        Text(
          text = "No active localhost clients right now. Start the server and run the Termux client to connect.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      } else {
        connectedClients.forEach { client ->
          Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.padding(12.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(client.label, style = MaterialTheme.typography.titleSmall)
                Text(
                  text = "${client.clientId} • ${client.requestCount} reqs • last ${timeFormat.format(Date(client.lastSeenMs))}",
                  fontFamily = JetBrainsMonoFamily,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              StatusPill(
                label = if (client.isWebSocket) "WebSocket" else "HTTP",
                tone = PillTone.PRIMARY,
              )
            }
          }
        }
      }
    }

    Spacer(Modifier.height(8.dp))
  }
}
