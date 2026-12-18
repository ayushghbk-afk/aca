package com.example.aca.module

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import com.example.aca.engine.ScreenEngine
import org.json.JSONArray
import org.json.JSONObject

class DeviceInfoModule(
  private val context: Context,
  private val screenEngine: ScreenEngine,
) {
  fun collectDeviceInfo(): JSONObject {
    val battery = readBatteryInfo()
    val storage = readStorageInfo()
    val network = readNetworkInfo()
    val sensors = readSensors()
    val screen = screenEngine.getMetrics()

    return JSONObject().apply {
      put("manufacturer", Build.MANUFACTURER)
      put("brand", Build.BRAND)
      put("model", Build.MODEL)
      put("device", Build.DEVICE)
      put("android_version", Build.VERSION.RELEASE)
      put("sdk_int", Build.VERSION.SDK_INT)
      put("security_patch", if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) Build.VERSION.SECURITY_PATCH else "")
      put("supported_abis", JSONArray(Build.SUPPORTED_ABIS.toList()))
      put("battery", battery)
      put("screen", screen.toJson())
      put("storage", storage)
      put("network", network)
      put("sensors", sensors)
    }
  }

  private fun readBatteryInfo(): JSONObject {
    val intent =
      context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
    val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
    val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
    val isCharging =
      status == BatteryManager.BATTERY_STATUS_CHARGING ||
        status == BatteryManager.BATTERY_STATUS_FULL
    val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
    val plugType =
      when (plugged) {
        BatteryManager.BATTERY_PLUGGED_AC -> "ac"
        BatteryManager.BATTERY_PLUGGED_USB -> "usb"
        BatteryManager.BATTERY_PLUGGED_WIRELESS -> "wireless"
        else -> "none"
      }
    val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0

    return JSONObject().apply {
      put("level_pct", pct)
      put("is_charging", isCharging)
      put("plug_type", plugType)
      put("temperature_c", tempTenths / 10.0)
    }
  }

  private fun readStorageInfo(): JSONObject {
    return runCatching {
        val stat = StatFs(Environment.getDataDirectory().path)
        JSONObject().apply {
          put("total_bytes", stat.totalBytes)
          put("available_bytes", stat.availableBytes)
        }
      }
      .getOrElse {
        JSONObject().apply {
          put("total_bytes", 0L)
          put("available_bytes", 0L)
        }
      }
  }

  private fun readNetworkInfo(): JSONObject {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val active = cm.activeNetwork
    val caps = active?.let { cm.getNetworkCapabilities(it) }
    val transports = JSONArray()
    if (caps != null) {
      if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) transports.put("wifi")
      if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) transports.put("cellular")
      if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) transports.put("ethernet")
      if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) transports.put("vpn")
    }
    return JSONObject().apply {
      put("connected", caps != null)
      put(
        "validated",
        caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ?: false,
      )
      put("transports", transports)
    }
  }

  private fun readSensors(): JSONArray {
    val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    val arr = JSONArray()
    sm.getSensorList(Sensor.TYPE_ALL).forEach { sensor ->
      arr.put(
        JSONObject().apply {
          put("name", sensor.name)
          put("type", sensor.stringType)
          put("vendor", sensor.vendor)
          put("max_range", sensor.maximumRange.toDouble())
          put("power_ma", sensor.power.toDouble())
        }
      )
    }
    return arr
  }
}
