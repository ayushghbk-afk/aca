package com.example.aca.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.aca.ui.screens.ActivityScreen
import com.example.aca.ui.screens.DashboardScreen
import com.example.aca.ui.screens.InspectScreen
import com.example.aca.ui.screens.OnboardingScreen
import com.example.aca.ui.screens.SettingsScreen
import com.example.ui.theme.AcaControlTheme
import org.json.JSONObject

private data class AcaNavTab(
  val label: String,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
  val testTag: String,
)

@Composable
fun AcaAppRoot(
  viewModel: AcaViewModel,
  onRequestPostNotifications: () -> Unit,
  onRequestMediaProjection: () -> Unit,
  onPickSafFolder: () -> Unit,
) {
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val safFolders by viewModel.safFolders.collectAsStateWithLifecycle()
  val auditLogs by viewModel.auditLogs.collectAsStateWithLifecycle()
  val automationEnabled by viewModel.automationEnabled.collectAsStateWithLifecycle()
  val emergencyStopActive by viewModel.emergencyStopActive.collectAsStateWithLifecycle()
  val serverRunning by viewModel.serverRunning.collectAsStateWithLifecycle()
  val serverPort by viewModel.serverPort.collectAsStateWithLifecycle()
  val permissions by viewModel.permissionStatus.collectAsStateWithLifecycle()
  val connectedClients by viewModel.connectedClients.collectAsStateWithLifecycle()
  val pendingConfirmations by viewModel.pendingConfirmations.collectAsStateWithLifecycle()
  val apiToken by viewModel.apiToken.collectAsStateWithLifecycle()
  val latestDump by viewModel.latestDump.collectAsStateWithLifecycle()
  val screenshotBytes by viewModel.lastScreenshotBytes.collectAsStateWithLifecycle()
  val testOutput by viewModel.testActionOutput.collectAsStateWithLifecycle()
  val liveNotifications by viewModel.liveNotifications.collectAsStateWithLifecycle()
  val deviceInfo by viewModel.deviceInfoSummary.collectAsStateWithLifecycle()
  val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()

  val snackbarHostState = remember { SnackbarHostState() }
  LaunchedEffect(snackbarMessage) {
    snackbarMessage?.let { msg ->
      snackbarHostState.showSnackbar(msg)
      viewModel.clearMessage()
    }
  }

  val tabs =
    remember {
      listOf(
        AcaNavTab("Control", Icons.Rounded.Dashboard, Icons.Outlined.Dashboard, "nav_control"),
        AcaNavTab("Inspect", Icons.Rounded.Visibility, Icons.Outlined.Visibility, "nav_inspect"),
        AcaNavTab("Activity", Icons.Rounded.History, Icons.Outlined.History, "nav_activity"),
        AcaNavTab("Settings", Icons.Rounded.Settings, Icons.Outlined.Settings, "nav_settings"),
      )
    }
  var selectedTab by remember { mutableIntStateOf(0) }

  if (!settings.onboardingCompleted) {
    AcaControlTheme(themeMode = settings.themeMode) {
      Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
      ) { innerPadding ->
        Box(
          modifier = Modifier.fillMaxSize().padding(innerPadding),
          contentAlignment = Alignment.TopCenter,
        ) {
          OnboardingScreen(
            permissions = permissions,
            onRequestNotifications = onRequestPostNotifications,
            onOpenAccessibilitySettings = { viewModel.openSystemSettingsPage("accessibility") },
            onOpenNotificationListenerSettings = {
              viewModel.openSystemSettingsPage("notification_listener")
            },
            onRequestMediaProjection = onRequestMediaProjection,
            onPickSafFolder = onPickSafFolder,
            onFinishOnboarding = { viewModel.completeOnboarding() },
            modifier = Modifier.widthIn(max = 760.dp),
          )
        }
      }
    }
    return
  }

  if (selectedTab != 0) {
    BackHandler { selectedTab = 0 }
  }

  AcaControlTheme(themeMode = settings.themeMode) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
      val useRail = maxWidth >= 600.dp

      Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
          if (!useRail) {
            NavigationBar(
              containerColor = MaterialTheme.colorScheme.surface,
              windowInsets = WindowInsets.navigationBars,
            ) {
              tabs.forEachIndexed { index, tab ->
                NavigationBarItem(
                  selected = selectedTab == index,
                  onClick = { selectedTab = index },
                  icon = {
                    Icon(
                      imageVector = if (selectedTab == index) tab.selectedIcon else tab.unselectedIcon,
                      contentDescription = tab.label,
                    )
                  },
                  label = { Text(tab.label) },
                  modifier = Modifier.testTag(tab.testTag),
                )
              }
            }
          }
        },
      ) { innerPadding ->
        Row(
          modifier = Modifier.fillMaxSize().padding(innerPadding),
        ) {
          if (useRail) {
            NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
              tabs.forEachIndexed { index, tab ->
                NavigationRailItem(
                  selected = selectedTab == index,
                  onClick = { selectedTab = index },
                  icon = {
                    Icon(
                      imageVector = if (selectedTab == index) tab.selectedIcon else tab.unselectedIcon,
                      contentDescription = tab.label,
                    )
                  },
                  label = { Text(tab.label) },
                  modifier = Modifier.testTag(tab.testTag),
                )
              }
            }
          }

          Box(
            modifier = Modifier.weight(1f).fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
          ) {
            val paneModifier = Modifier.widthIn(max = 760.dp)
            when (selectedTab) {
              0 -> {
                val activePort = if (serverPort > 0) serverPort else settings.port
                DashboardScreen(
                  automationEnabled = automationEnabled,
                  emergencyStopActive = emergencyStopActive,
                  serverRunning = serverRunning,
                  serverPort = serverPort,
                  configuredPort = settings.port,
                  permissions = permissions,
                  connectedClients = connectedClients,
                  pendingConfirmations = pendingConfirmations,
                  apiToken = apiToken,
                  onToggleServer = { viewModel.toggleServer(it) },
                  onToggleAutomation = { viewModel.setAutomationEnabled(it) },
                  onEmergencyStop = { viewModel.triggerEmergencyStop() },
                  onResolveConfirmation = { id, approved -> viewModel.resolveConfirmation(id, approved) },
                  onOpenAccessibilitySettings = { viewModel.openSystemSettingsPage("accessibility") },
                  onOpenNotificationListenerSettings = {
                    viewModel.openSystemSettingsPage("notification_listener")
                  },
                  onRequestMediaProjection = onRequestMediaProjection,
                  onStopMediaProjection = { viewModel.stopMediaProjection() },
                  onPickSafFolder = onPickSafFolder,
                  onCopyTermuxConfig = {
                    viewModel.copyToClipboard(
                      "Termux ACA Config",
                      "export ACA_URL=\"http://127.0.0.1:$activePort\"\nexport ACA_TOKEN=\"$apiToken\"",
                    )
                  },
                  modifier = paneModifier,
                )
              }
              1 -> {
                InspectScreen(
                  latestDump = latestDump,
                  screenshotBytes = screenshotBytes,
                  testOutput = testOutput,
                  liveNotifications = liveNotifications,
                  deviceInfo = deviceInfo,
                  onRefreshDump = { viewModel.refreshUiDump() },
                  onCaptureScreenshot = { viewModel.captureTestScreenshot() },
                  onRunAction = { method, path, body: JSONObject ->
                    viewModel.runTestAction(method, path, body)
                  },
                  modifier = paneModifier,
                )
              }
              2 -> {
                ActivityScreen(
                  auditLogs = auditLogs,
                  connectedClients = connectedClients,
                  onClearLogs = { viewModel.clearAuditLogs() },
                  modifier = paneModifier,
                )
              }
              else -> {
                SettingsScreen(
                  settings = settings,
                  apiToken = apiToken,
                  safFolders = safFolders,
                  onCopyToken = { viewModel.copyToClipboard("ACA API Token", apiToken) },
                  onRotateToken = { viewModel.rotateToken() },
                  onSavePort = { viewModel.updatePort(it) },
                  onSaveRateLimit = { viewModel.updateRateLimit(it) },
                  onToggleSensitiveConfirmation = {
                    viewModel.updateRequireSensitiveConfirmation(it)
                  },
                  onToggleModule = { module, enabled -> viewModel.updateModuleEnabled(module, enabled) },
                  onPickSafFolder = onPickSafFolder,
                  onRevokeSafFolder = { viewModel.revokeSafFolder(it) },
                  onSelectThemeMode = { viewModel.updateThemeMode(it) },
                  onReopenOnboarding = { viewModel.reopenOnboarding() },
                  modifier = paneModifier,
                )
              }
            }
          }
        }
      }
    }
  }
}
