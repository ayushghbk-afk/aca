package com.example.aca.aca

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AcaApplication : Application() {
  private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  override fun onCreate() {
    super.onCreate()
    val container = AcaContainer.getInstance(this)
    appScope.launch {
      container.tokenManager.ensureInitialized()
      val folders = container.settingsRepository.getCurrentSafFolders()
      container.stateManager.updatePermissionStatus {
        it.copy(authorizedFolderCount = folders.size)
      }
    }
  }
}
