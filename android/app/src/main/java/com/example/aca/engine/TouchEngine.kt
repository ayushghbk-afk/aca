package com.example.aca.engine

import android.accessibilityservice.GestureDescription
import android.graphics.Path
import com.example.aca.model.ActionResult
import com.example.aca.model.ActionStatus
import com.example.aca.service.AcaAccessibilityService
import org.json.JSONObject

class TouchEngine(
  private val screenEngine: ScreenEngine,
  private val accessibilityEngine: AccessibilityEngine,
) {
  suspend fun tap(x: Int, y: Int): ActionResult {
    val validationError = validatePoint("tap", x, y)
    if (validationError != null) return validationError

    val service =
      AcaAccessibilityService.getInstance()
        ?: return serviceDisconnected("tap")

    val preRoot = service.getActiveRootNode()
    val preHash = preRoot?.let { AccessibilityEngine.computeHierarchyHash(it) }.orEmpty()
    val prePkg = preRoot?.packageName?.toString().orEmpty()

    val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 65L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()

    val completed = service.dispatchGestureSuspend(gesture)
    if (!completed) {
      return ActionResult(
        success = false,
        action = "tap",
        status = ActionStatus.FAILED,
        message = "Tap gesture at ($x, $y) was rejected or cancelled by Android",
        verified = false,
        errorCode = "gesture_cancelled",
      )
    }

    val verified = accessibilityEngine.awaitUiChange(service, preHash, prePkg, timeoutMs = 420L)
    return ActionResult(
      success = true,
      action = "tap",
      status = if (verified) ActionStatus.VERIFIED else ActionStatus.DISPATCHED,
      message =
        if (verified) "Tap at ($x, $y) dispatched and UI change verified"
        else "Tap at ($x, $y) dispatched; no immediate UI change observed",
      verified = verified,
      data = JSONObject().put("x", x).put("y", y),
    )
  }

  suspend fun longPress(x: Int, y: Int, durationMs: Long = 650L): ActionResult {
    val validationError = validatePoint("long_press", x, y)
    if (validationError != null) return validationError

    val service =
      AcaAccessibilityService.getInstance()
        ?: return serviceDisconnected("long_press")

    val preRoot = service.getActiveRootNode()
    val preHash = preRoot?.let { AccessibilityEngine.computeHierarchyHash(it) }.orEmpty()
    val prePkg = preRoot?.packageName?.toString().orEmpty()

    val clampedDuration = durationMs.coerceIn(450L, 2500L)
    val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
    val stroke = GestureDescription.StrokeDescription(path, 0L, clampedDuration)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()

    val completed = service.dispatchGestureSuspend(gesture, timeoutMs = clampedDuration + 3_000L)
    if (!completed) {
      return ActionResult(
        success = false,
        action = "long_press",
        status = ActionStatus.FAILED,
        message = "Long press at ($x, $y) was cancelled",
        verified = false,
        errorCode = "gesture_cancelled",
      )
    }

    val verified = accessibilityEngine.awaitUiChange(service, preHash, prePkg, timeoutMs = 420L)
    return ActionResult(
      success = true,
      action = "long_press",
      status = if (verified) ActionStatus.VERIFIED else ActionStatus.DISPATCHED,
      message =
        if (verified) "Long press at ($x, $y) dispatched and UI change verified"
        else "Long press at ($x, $y) dispatched",
      verified = verified,
      data = JSONObject().put("x", x).put("y", y).put("duration_ms", clampedDuration),
    )
  }

  suspend fun swipe(
    x1: Int,
    y1: Int,
    x2: Int,
    y2: Int,
    durationMs: Long = 320L,
  ): ActionResult {
    validatePoint("swipe", x1, y1)?.let { return it }
    validatePoint("swipe", x2, y2)?.let { return it }

    val service =
      AcaAccessibilityService.getInstance()
        ?: return serviceDisconnected("swipe")

    val preRoot = service.getActiveRootNode()
    val preHash = preRoot?.let { AccessibilityEngine.computeHierarchyHash(it) }.orEmpty()
    val prePkg = preRoot?.packageName?.toString().orEmpty()

    val clampedDuration = durationMs.coerceIn(80L, 2500L)
    val path =
      Path().apply {
        moveTo(x1.toFloat(), y1.toFloat())
        lineTo(x2.toFloat(), y2.toFloat())
      }
    val stroke = GestureDescription.StrokeDescription(path, 0L, clampedDuration)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()

    val completed = service.dispatchGestureSuspend(gesture, timeoutMs = clampedDuration + 3_000L)
    if (!completed) {
      return ActionResult(
        success = false,
        action = "swipe",
        status = ActionStatus.FAILED,
        message = "Swipe gesture from ($x1,$y1) to ($x2,$y2) was cancelled",
        verified = false,
        errorCode = "gesture_cancelled",
      )
    }

    val verified = accessibilityEngine.awaitUiChange(service, preHash, prePkg, timeoutMs = 450L)
    return ActionResult(
      success = true,
      action = "swipe",
      status = if (verified) ActionStatus.VERIFIED else ActionStatus.DISPATCHED,
      message =
        if (verified) "Swipe gesture dispatched and UI change verified"
        else "Swipe gesture dispatched; no immediate UI change observed",
      verified = verified,
      data =
        JSONObject().apply {
          put("x1", x1)
          put("y1", y1)
          put("x2", x2)
          put("y2", y2)
          put("duration_ms", clampedDuration)
        },
    )
  }

  suspend fun scrollByGesture(direction: String): ActionResult {
    val metrics = screenEngine.getMetrics()
    val cx = metrics.widthPx / 2
    val cy = metrics.heightPx / 2
    val dy = (metrics.heightPx * 0.28f).toInt().coerceAtLeast(100)
    val dx = (metrics.widthPx * 0.28f).toInt().coerceAtLeast(80)
    return when (direction.lowercase()) {
      "down" -> swipe(cx, (cy + dy).coerceAtMost(metrics.heightPx - 10), cx, (cy - dy).coerceAtLeast(10), 350L)
      "up" -> swipe(cx, (cy - dy).coerceAtLeast(10), cx, (cy + dy).coerceAtMost(metrics.heightPx - 10), 350L)
      "left" -> swipe((cx + dx).coerceAtMost(metrics.widthPx - 10), cy, (cx - dx).coerceAtLeast(10), cy, 320L)
      "right" -> swipe((cx - dx).coerceAtLeast(10), cy, (cx + dx).coerceAtMost(metrics.widthPx - 10), cy, 320L)
      else ->
        ActionResult(
          success = false,
          action = "scroll",
          status = ActionStatus.FAILED,
          message = "Invalid scroll direction '$direction'. Use up, down, left, or right.",
          errorCode = "invalid_direction",
        )
    }
  }

  private fun validatePoint(action: String, x: Int, y: Int): ActionResult? {
    val metrics = screenEngine.getMetrics()
    if (x < 0 || x >= metrics.widthPx || y < 0 || y >= metrics.heightPx) {
      return ActionResult(
        success = false,
        action = action,
        status = ActionStatus.FAILED,
        message =
          "Coordinates ($x, $y) are outside display bounds (${metrics.widthPx}x${metrics.heightPx})",
        verified = false,
        errorCode = "coordinates_out_of_bounds",
      )
    }
    return null
  }

  private fun serviceDisconnected(action: String) =
    ActionResult(
      success = false,
      action = action,
      status = ActionStatus.SERVICE_DISCONNECTED,
      message = "Accessibility service is disconnected",
      errorCode = "accessibility_service_disconnected",
    )
}
