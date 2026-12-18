package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.example.aca.service.ScreenCaptureService
import com.example.aca.ui.AcaAppRoot
import com.example.aca.ui.AcaViewModel

class MainActivity : ComponentActivity() {
  private val viewModel: AcaViewModel by viewModels()

  private val postNotificationLauncher =
    registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
      refreshPermissions()
    }

  private val mediaProjectionLauncher =
    registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
      val data = result.data
      if (result.resultCode == RESULT_OK && data != null) {
        ScreenCaptureService.start(this, result.resultCode, data)
      }
      refreshPermissions()
    }

  private val safFolderLauncher =
    registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
      if (uri != null) {
        viewModel.authorizeSafFolder(uri)
      }
    }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      AcaAppRoot(
        viewModel = viewModel,
        onRequestPostNotifications = { requestPostNotifications() },
        onRequestMediaProjection = { requestMediaProjection() },
        onPickSafFolder = { safFolderLauncher.launch(null) },
      )
    }
  }

  override fun onResume() {
    super.onResume()
    refreshPermissions()
  }

  private fun refreshPermissions() {
    val hasPostNotif =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
          PackageManager.PERMISSION_GRANTED
      } else {
        true
      }
    viewModel.refreshStatus(hasPostNotif)
  }

  private fun requestPostNotifications() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      postNotificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    } else {
      refreshPermissions()
    }
  }

  private fun requestMediaProjection() {
    val mgr = getSystemService(MediaProjectionManager::class.java) ?: return
    val intent: Intent =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        mgr.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
      } else {
        mgr.createScreenCaptureIntent()
      }
    mediaProjectionLauncher.launch(intent)
  }
}
