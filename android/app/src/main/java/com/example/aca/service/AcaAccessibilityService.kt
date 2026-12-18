package com.example.aca.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.aca.aca.AcaContainer
import com.example.aca.engine.AccessibilityEngine
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

class AcaAccessibilityService : AccessibilityService() {
  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var debounceJob: Job? = null
  private var lastPackage: String = ""

  override fun onServiceConnected() {
    super.onServiceConnected()
    instanceRef.set(this)
    val container = AcaContainer.getIfInitialized()
    container?.stateManager?.updatePermissionStatus { it.copy(accessibilityEnabled = true) }
    container?.stateManager?.emitEvent(
      "service_connected",
      JSONObject().put("service", "accessibility"),
    )
    AccessibilityEngine.notifyServiceStateChanged(true)
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    if (event == null) return
    val pkg = event.packageName?.toString().orEmpty()
    if (pkg.isNotEmpty() && pkg != lastPackage && event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
      lastPackage = pkg
      AccessibilityEngine.updateForegroundPackage(pkg, event.className?.toString().orEmpty())
      AcaContainer.getIfInitialized()?.stateManager?.emitEvent(
        "window_changed",
        JSONObject().apply {
          put("package_name", pkg)
          put("class_name", event.className?.toString().orEmpty())
        },
      )
    }
    if (
      event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
        event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
        event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED
    ) {
      debounceJob?.cancel()
      debounceJob =
        serviceScope.launch {
          delay(250L)
          AccessibilityEngine.onUiMutated(this@AcaAccessibilityService)
        }
    }
  }

  override fun onInterrupt() {
    AccessibilityEngine.notifyServiceStateChanged(false)
  }

  override fun onUnbind(intent: Intent?): Boolean {
    instanceRef.compareAndSet(this, null)
    AcaContainer.getIfInitialized()?.stateManager?.updatePermissionStatus {
      it.copy(accessibilityEnabled = false)
    }
    AccessibilityEngine.notifyServiceStateChanged(false)
    serviceScope.cancel()
    return super.onUnbind(intent)
  }

  fun getActiveRootNode(): AccessibilityNodeInfo? {
    rootInActiveWindow?.let { return it }
    val allWindows = windows ?: return null
    return allWindows.firstOrNull { it.isActive && it.root != null }?.root
      ?: allWindows.firstOrNull { it.root != null }?.root
  }

  suspend fun dispatchGestureSuspend(gesture: GestureDescription, timeoutMs: Long = 5_000L): Boolean {
    val deferred = CompletableDeferred<Boolean>()
    val accepted =
      dispatchGesture(
        gesture,
        object : GestureResultCallback() {
          override fun onCompleted(gestureDescription: GestureDescription?) {
            deferred.complete(true)
          }

          override fun onCancelled(gestureDescription: GestureDescription?) {
            deferred.complete(false)
          }
        },
        null,
      )
    if (!accepted) return false
    return withTimeoutOrNull(timeoutMs) { deferred.await() } ?: false
  }

  suspend fun takeScreenshotPng(timeoutMs: Long = 5_000L): Result<ByteArray> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
      return Result.failure(UnsupportedOperationException("Accessibility takeScreenshot requires Android 11+"))
    }
    val deferred = CompletableDeferred<Result<ByteArray>>()
    takeScreenshot(
      Display.DEFAULT_DISPLAY,
      mainExecutor,
      object : TakeScreenshotCallback {
        override fun onSuccess(screenshot: ScreenshotResult) {
          val hardwareBuffer = screenshot.hardwareBuffer
          val colorSpace = screenshot.colorSpace
          try {
            val wrapped = Bitmap.wrapHardwareBuffer(hardwareBuffer, colorSpace)
            if (wrapped == null) {
              deferred.complete(Result.failure(IllegalStateException("Failed to wrap screenshot buffer")))
              return
            }
            val software = wrapped.copy(Bitmap.Config.ARGB_8888, false)
            wrapped.recycle()
            val out = ByteArrayOutputStream()
            software.compress(Bitmap.CompressFormat.PNG, 95, out)
            software.recycle()
            deferred.complete(Result.success(out.toByteArray()))
          } catch (t: Throwable) {
            deferred.complete(Result.failure(t))
          } finally {
            hardwareBuffer.close()
          }
        }

        override fun onFailure(errorCode: Int) {
          deferred.complete(Result.failure(IllegalStateException("Accessibility screenshot failed with code $errorCode")))
        }
      },
    )
    return withTimeoutOrNull(timeoutMs) { deferred.await() }
      ?: Result.failure(IllegalStateException("Accessibility screenshot timed out"))
  }

  companion object {
    private val instanceRef = AtomicReference<AcaAccessibilityService?>(null)

    fun getInstance(): AcaAccessibilityService? = instanceRef.get()
  }
}
