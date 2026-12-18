package com.example.aca.engine

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.DisplayMetrics
import android.view.Surface
import android.view.WindowManager
import com.example.aca.model.ActionResult
import com.example.aca.model.ActionStatus
import com.example.aca.security.AutomationStateManager
import com.example.aca.service.AcaAccessibilityService
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

class ScreenEngine(
  private val context: Context,
  private val stateManager: AutomationStateManager,
) {
  data class ScreenMetrics(
    val widthPx: Int,
    val heightPx: Int,
    val densityDpi: Int,
    val orientation: String,
    val rotationDegrees: Int,
  ) {
    fun toJson(): JSONObject =
      JSONObject().apply {
        put("width_px", widthPx)
        put("height_px", heightPx)
        put("density_dpi", densityDpi)
        put("orientation", orientation)
        put("rotation_degrees", rotationDegrees)
      }
  }

  private val _mediaProjectionActive = MutableStateFlow(false)
  val mediaProjectionActive: StateFlow<Boolean> = _mediaProjectionActive.asStateFlow()

  private var mediaProjection: MediaProjection? = null
  private var virtualDisplay: VirtualDisplay? = null
  private var imageReader: ImageReader? = null
  private val mainHandler = Handler(Looper.getMainLooper())

  fun getMetrics(): ScreenMetrics {
    val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    val densityDpi = context.resources.displayMetrics.densityDpi
    val (width, height) =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val bounds = windowManager.maximumWindowMetrics.bounds
        bounds.width() to bounds.height()
      } else {
        @Suppress("DEPRECATION")
        val dm = DisplayMetrics().also { windowManager.defaultDisplay.getRealMetrics(it) }
        dm.widthPixels to dm.heightPixels
      }

    val orientation =
      if (context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE || width > height) {
        "landscape"
      } else {
        "portrait"
      }

    val rotationDegrees =
      runCatching {
        val display =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) context.display
          else @Suppress("DEPRECATION") windowManager.defaultDisplay
        when (display?.rotation) {
          Surface.ROTATION_90 -> 90
          Surface.ROTATION_180 -> 180
          Surface.ROTATION_270 -> 270
          else -> 0
        }
      }.getOrDefault(0)

    return ScreenMetrics(
      widthPx = width.coerceAtLeast(1),
      heightPx = height.coerceAtLeast(1),
      densityDpi = densityDpi,
      orientation = orientation,
      rotationDegrees = rotationDegrees,
    )
  }

  fun attachMediaProjection(resultCode: Int, data: Intent) {
    releaseMediaProjection()
    val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    val projection = mgr.getMediaProjection(resultCode, data) ?: return
    val callback =
      object : MediaProjection.Callback() {
        override fun onStop() {
          releaseMediaProjection()
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
          if (width > 0 && height > 0) {
            recreateVirtualDisplay(width, height)
          }
        }
      }
    projection.registerCallback(callback, mainHandler)
    mediaProjection = projection
    val metrics = getMetrics()
    recreateVirtualDisplay(metrics.widthPx, metrics.heightPx)
    _mediaProjectionActive.value = true
    stateManager.updatePermissionStatus { it.copy(mediaProjectionActive = true) }
    stateManager.emitEvent(
      "media_projection_state",
      JSONObject().put("active", true),
    )
  }

  private fun recreateVirtualDisplay(width: Int, height: Int) {
    val projection = mediaProjection ?: return
    virtualDisplay?.release()
    imageReader?.close()

    val metrics = getMetrics()
    val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
    imageReader = reader
    virtualDisplay =
      projection.createVirtualDisplay(
        "ACA_ScreenCapture",
        width,
        height,
        metrics.densityDpi,
        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
        reader.surface,
        null,
        mainHandler,
      )
  }

  fun releaseMediaProjection() {
    virtualDisplay?.release()
    virtualDisplay = null
    imageReader?.close()
    imageReader = null
    mediaProjection?.stop()
    mediaProjection = null
    _mediaProjectionActive.value = false
    stateManager.updatePermissionStatus { it.copy(mediaProjectionActive = false) }
    stateManager.emitEvent(
      "media_projection_state",
      JSONObject().put("active", false),
    )
  }

  suspend fun captureScreenshot(includeBase64: Boolean = true): ActionResult {
    // 1. Prefer explicit MediaProjection session if active
    val reader = imageReader
    if (mediaProjection != null && reader != null) {
      val mpBytes = captureFromImageReader(reader)
      if (mpBytes != null) {
        return buildScreenshotResult(mpBytes, method = "media_projection", includeBase64 = includeBase64)
      }
    }

    // 2. Fallback to Android 11+ AccessibilityService.takeScreenshot if enabled
    val accessibility = AcaAccessibilityService.getInstance()
    if (accessibility != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      val res = accessibility.takeScreenshotPng()
      if (res.isSuccess) {
        return buildScreenshotResult(
          res.getOrThrow(),
          method = "accessibility_service",
          includeBase64 = includeBase64,
        )
      }
    }

    return ActionResult(
      success = false,
      action = "screenshot",
      status = ActionStatus.PERMISSION_UNAVAILABLE,
      message =
        "Screen capture unavailable. Authorize MediaProjection capture in ACA Control or enable Accessibility Service (Android 11+).",
      verified = false,
      errorCode = "screen_capture_unavailable",
    )
  }

  private suspend fun captureFromImageReader(reader: ImageReader): ByteArray? =
    withContext(Dispatchers.IO) {
      var image = reader.acquireLatestImage()
      if (image == null) {
        delay(120L)
        image = reader.acquireLatestImage()
      }
      if (image == null) return@withContext null
      image.use { img ->
        val planes = img.planes
        if (planes.isEmpty()) return@withContext null
        val buffer = planes[0].buffer
        val pixelStride = planes[0].pixelStride
        val rowStride = planes[0].rowStride
        val rowPadding = rowStride - pixelStride * img.width
        val rawBitmap =
          Bitmap.createBitmap(
            img.width + rowPadding / pixelStride,
            img.height,
            Bitmap.Config.ARGB_8888,
          )
        rawBitmap.copyPixelsFromBuffer(buffer)
        val cropped = Bitmap.createBitmap(rawBitmap, 0, 0, img.width, img.height)
        rawBitmap.recycle()
        val out = ByteArrayOutputStream()
        cropped.compress(Bitmap.CompressFormat.PNG, 90, out)
        cropped.recycle()
        out.toByteArray()
      }
    }

  private fun buildScreenshotResult(
    pngBytes: ByteArray,
    method: String,
    includeBase64: Boolean,
  ): ActionResult {
    val metrics = getMetrics()
    val data =
      JSONObject().apply {
        put("format", "png")
        put("capture_method", method)
        put("byte_size", pngBytes.size)
        put("screen", metrics.toJson())
        if (includeBase64) {
          put("image_base64", Base64.encodeToString(pngBytes, Base64.NO_WRAP))
        }
      }
    return ActionResult(
      success = true,
      action = "screenshot",
      status = ActionStatus.VERIFIED,
      message = "Screenshot captured via $method (${pngBytes.size} bytes)",
      verified = true,
      data = data,
    )
  }
}
