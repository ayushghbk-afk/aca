package com.example.aca.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.aca.model.AcaSettings
import com.example.aca.model.SafFolderEntry
import com.example.aca.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.acaSettingsDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "aca_settings")

class SettingsRepository(private val context: Context) {
  private object Keys {
    val PORT = intPreferencesKey("server_port")
    val RATE_LIMIT = intPreferencesKey("rate_limit_per_min")
    val REQUIRE_CONFIRM = booleanPreferencesKey("require_sensitive_confirmation")
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val MOD_ACCESSIBILITY = booleanPreferencesKey("mod_accessibility")
    val MOD_NOTIFICATIONS = booleanPreferencesKey("mod_notifications")
    val MOD_SCREEN = booleanPreferencesKey("mod_screen_capture")
    val MOD_FILES = booleanPreferencesKey("mod_files")
    val MOD_APPS = booleanPreferencesKey("mod_apps")
    val ONBOARDING_DONE = booleanPreferencesKey("onboarding_completed")
    val SAF_FOLDERS = stringPreferencesKey("saf_folders_json")
  }

  val settingsFlow: Flow<AcaSettings> =
    context.acaSettingsDataStore.data.map { prefs ->
      AcaSettings(
        port = (prefs[Keys.PORT] ?: 8765).coerceIn(1024, 65535),
        rateLimitPerMinute = (prefs[Keys.RATE_LIMIT] ?: 120).coerceIn(10, 600),
        requireSensitiveConfirmation = prefs[Keys.REQUIRE_CONFIRM] ?: true,
        themeMode =
          runCatching { ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.LIGHT.name) }
            .getOrDefault(ThemeMode.LIGHT),
        moduleAccessibilityEnabled = prefs[Keys.MOD_ACCESSIBILITY] ?: true,
        moduleNotificationsEnabled = prefs[Keys.MOD_NOTIFICATIONS] ?: true,
        moduleScreenCaptureEnabled = prefs[Keys.MOD_SCREEN] ?: true,
        moduleFilesEnabled = prefs[Keys.MOD_FILES] ?: true,
        moduleAppsEnabled = prefs[Keys.MOD_APPS] ?: true,
        onboardingCompleted = prefs[Keys.ONBOARDING_DONE] ?: false,
      )
    }

  val safFoldersFlow: Flow<List<SafFolderEntry>> =
    context.acaSettingsDataStore.data.map { prefs ->
      parseSafFolders(prefs[Keys.SAF_FOLDERS] ?: "[]")
    }

  suspend fun getCurrentSettings(): AcaSettings = settingsFlow.first()

  suspend fun getCurrentSafFolders(): List<SafFolderEntry> = safFoldersFlow.first()

  suspend fun updatePort(port: Int) {
    val sanitized = port.coerceIn(1024, 65535)
    context.acaSettingsDataStore.edit { it[Keys.PORT] = sanitized }
  }

  suspend fun updateRateLimit(limitPerMin: Int) {
    val sanitized = limitPerMin.coerceIn(10, 600)
    context.acaSettingsDataStore.edit { it[Keys.RATE_LIMIT] = sanitized }
  }

  suspend fun updateRequireSensitiveConfirmation(required: Boolean) {
    context.acaSettingsDataStore.edit { it[Keys.REQUIRE_CONFIRM] = required }
  }

  suspend fun updateThemeMode(mode: ThemeMode) {
    context.acaSettingsDataStore.edit { it[Keys.THEME_MODE] = mode.name }
  }

  suspend fun updateModuleEnabled(module: String, enabled: Boolean) {
    context.acaSettingsDataStore.edit { prefs ->
      when (module) {
        "accessibility" -> prefs[Keys.MOD_ACCESSIBILITY] = enabled
        "notifications" -> prefs[Keys.MOD_NOTIFICATIONS] = enabled
        "screen" -> prefs[Keys.MOD_SCREEN] = enabled
        "files" -> prefs[Keys.MOD_FILES] = enabled
        "apps" -> prefs[Keys.MOD_APPS] = enabled
      }
    }
  }

  suspend fun setOnboardingCompleted(completed: Boolean) {
    context.acaSettingsDataStore.edit { it[Keys.ONBOARDING_DONE] = completed }
  }

  suspend fun addSafFolder(entry: SafFolderEntry) {
    context.acaSettingsDataStore.edit { prefs ->
      val existing = parseSafFolders(prefs[Keys.SAF_FOLDERS] ?: "[]").toMutableList()
      existing.removeAll { it.uriString == entry.uriString }
      existing.add(0, entry)
      prefs[Keys.SAF_FOLDERS] = serializeSafFolders(existing)
    }
  }

  suspend fun removeSafFolder(uriString: String) {
    context.acaSettingsDataStore.edit { prefs ->
      val existing =
        parseSafFolders(prefs[Keys.SAF_FOLDERS] ?: "[]").filterNot { it.uriString == uriString }
      prefs[Keys.SAF_FOLDERS] = serializeSafFolders(existing)
    }
  }

  private fun parseSafFolders(raw: String): List<SafFolderEntry> {
    return runCatching {
        val arr = JSONArray(raw)
        buildList {
          for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            add(
              SafFolderEntry(
                uriString = obj.getString("uri"),
                displayName = obj.optString("display_name", "Folder"),
                addedAtMs = obj.optLong("added_at_ms", 0L),
              )
            )
          }
        }
      }
      .getOrDefault(emptyList())
  }

  private fun serializeSafFolders(list: List<SafFolderEntry>): String {
    val arr = JSONArray()
    list.forEach { arr.put(JSONObject().apply {
      put("uri", it.uriString)
      put("display_name", it.displayName)
      put("added_at_ms", it.addedAtMs)
    }) }
    return arr.toString()
  }
}
