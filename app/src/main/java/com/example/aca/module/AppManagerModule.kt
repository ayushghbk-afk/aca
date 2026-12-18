package com.example.aca.module

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.example.aca.engine.AccessibilityEngine
import com.example.aca.model.ActionResult
import com.example.aca.model.ActionStatus
import com.example.aca.model.LaunchableAppInfo
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

class AppManagerModule(
  private val context: Context,
  private val accessibilityEngine: AccessibilityEngine,
) {
  fun listLaunchableApps(includeSystem: Boolean = true): List<LaunchableAppInfo> {
    val pm = context.packageManager
    val launcherIntent =
      Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
    val resolveInfos =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0L))
      } else {
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(launcherIntent, 0)
      }

    val seenPackages = HashSet<String>()
    return resolveInfos
      .mapNotNull { info ->
        val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
        if (!seenPackages.add(pkg)) return@mapNotNull null
        val appInfo = info.activityInfo.applicationInfo
        val isSys = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        if (!includeSystem && isSys) return@mapNotNull null
        val label = info.loadLabel(pm)?.toString().orEmpty().ifBlank { pkg }
        val pkgInfo =
          runCatching {
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0L))
              } else {
                @Suppress("DEPRECATION") pm.getPackageInfo(pkg, 0)
              }
            }
            .getOrNull()
        val versionName = pkgInfo?.versionName.orEmpty()
        val versionCode =
          if (pkgInfo == null) 0L
          else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkgInfo.longVersionCode
          else @Suppress("DEPRECATION") pkgInfo.versionCode.toLong()
        LaunchableAppInfo(
          packageName = pkg,
          appName = label,
          versionName = versionName,
          versionCode = versionCode,
          isSystemApp = isSys,
        )
      }
      .sortedBy { it.appName.lowercase() }
  }

  fun getAppMetadata(packageName: String): ActionResult {
    val pm = context.packageManager
    val pkgInfo =
      runCatching {
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
          } else {
            @Suppress("DEPRECATION") pm.getPackageInfo(packageName, 0)
          }
        }
        .getOrNull()
        ?: return ActionResult(
          success = false,
          action = "app_metadata",
          status = ActionStatus.FAILED,
          message = "Package '$packageName' not found or not visible to ACA",
          errorCode = "package_not_found",
        )

    val appInfo = pkgInfo.applicationInfo
    val label = appInfo?.let { pm.getApplicationLabel(it).toString() } ?: packageName
    val isSys = appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
    val versionCode =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkgInfo.longVersionCode
      else @Suppress("DEPRECATION") pkgInfo.versionCode.toLong()

    val data =
      JSONObject().apply {
        put("package_name", packageName)
        put("app_name", label)
        put("version_name", pkgInfo.versionName.orEmpty())
        put("version_code", versionCode)
        put("is_system_app", isSys)
        put("enabled", appInfo?.enabled ?: true)
        if (appInfo != null) {
          put("target_sdk", appInfo.targetSdkVersion)
          put("min_sdk", if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) appInfo.minSdkVersion else 0)
        }
        put("has_launch_intent", pm.getLaunchIntentForPackage(packageName) != null)
      }
    return ActionResult(
      success = true,
      action = "app_metadata",
      status = ActionStatus.VERIFIED,
      message = "Retrieved metadata for $packageName",
      verified = true,
      data = data,
    )
  }

  suspend fun launchApp(packageName: String): ActionResult {
    val pm = context.packageManager
    val intent =
      pm.getLaunchIntentForPackage(packageName)
        ?: return ActionResult(
          success = false,
          action = "launch_app",
          status = ActionStatus.FAILED,
          message = "No launchable main activity found for '$packageName'",
          errorCode = "not_launchable",
        )

    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    return try {
      context.startActivity(intent)
      var verified = false
      if (accessibilityEngine.isServiceEnabled()) {
        val deadline = System.currentTimeMillis() + 1500L
        while (System.currentTimeMillis() < deadline) {
          delay(150L)
          if (accessibilityEngine.currentForegroundPackage() == packageName) {
            verified = true
            break
          }
        }
      }
      ActionResult(
        success = true,
        action = "launch_app",
        status = if (verified) ActionStatus.VERIFIED else ActionStatus.DISPATCHED,
        message =
          if (verified) "Launched '$packageName' and verified foreground window"
          else "Launch intent dispatched for '$packageName'",
        verified = verified,
        data = JSONObject().put("package_name", packageName),
      )
    } catch (t: Throwable) {
      ActionResult(
        success = false,
        action = "launch_app",
        status = ActionStatus.FAILED,
        message = "Failed to launch '$packageName': ${t.message}",
        errorCode = "launch_failed",
      )
    }
  }

  suspend fun switchApp(packageName: String?): ActionResult {
    if (packageName.isNullOrBlank()) {
      return accessibilityEngine.performSystemNavigation("recents")
    }
    val intent = context.packageManager.getLaunchIntentForPackage(packageName)
    if (intent != null) {
      intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
      return try {
        context.startActivity(intent)
        delay(300L)
        val verified =
          accessibilityEngine.isServiceEnabled() &&
            accessibilityEngine.currentForegroundPackage() == packageName
        ActionResult(
          success = true,
          action = "switch_app",
          status = if (verified) ActionStatus.VERIFIED else ActionStatus.DISPATCHED,
          message = "Switched to '$packageName'",
          verified = verified,
          data = JSONObject().put("package_name", packageName),
        )
      } catch (t: Throwable) {
        ActionResult(
          success = false,
          action = "switch_app",
          status = ActionStatus.FAILED,
          message = "Unable to switch to '$packageName': ${t.message}",
          errorCode = "switch_failed",
        )
      }
    }
    return ActionResult(
      success = false,
      action = "switch_app",
      status = ActionStatus.FAILED,
      message = "No launchable entry for '$packageName'",
      errorCode = "not_launchable",
    )
  }

  fun openSettingsPage(page: String, packageName: String? = null): ActionResult {
    val intent =
      when (page.lowercase()) {
        "settings", "android_settings" -> Intent(Settings.ACTION_SETTINGS)
        "wifi", "wifi_settings" -> Intent(Settings.ACTION_WIFI_SETTINGS)
        "bluetooth", "bluetooth_settings" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
        "accessibility" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        "notification_listener", "notifications_access" ->
          Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        "app_settings", "application_settings" -> {
          val targetPkg = packageName?.takeIf { it.isNotBlank() } ?: context.packageName
          Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", targetPkg, null)
          }
        }
        else ->
          return ActionResult(
            success = false,
            action = "open_settings",
            status = ActionStatus.FAILED,
            message = "Unsupported settings page '$page'",
            errorCode = "unsupported_settings_page",
          )
      }

    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
      context.startActivity(intent)
      ActionResult(
        success = true,
        action = "open_settings",
        status = ActionStatus.DISPATCHED,
        message = "Opened '$page' settings screen",
        verified = false,
        data = JSONObject().put("page", page),
      )
    } catch (t: Throwable) {
      ActionResult(
        success = false,
        action = "open_settings",
        status = ActionStatus.FAILED,
        message = "Failed to open '$page' settings: ${t.message}",
        errorCode = "settings_launch_failed",
      )
    }
  }

  fun listLaunchableAppsJson(includeSystem: Boolean = true): JSONObject {
    val apps = listLaunchableApps(includeSystem)
    val arr = JSONArray()
    apps.forEach { arr.put(it.toJson()) }
    return JSONObject().apply {
      put("count", apps.size)
      put("apps", arr)
    }
  }
}
