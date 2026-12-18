package com.example.aca.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val Context.tokenDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "aca_secure_token")

/**
 * Stores and validates the localhost Bearer token. Uses Android Keystore AES-256-GCM encryption
 * around the persisted token, with a deterministic fallback only if AndroidKeyStore is unavailable
 * in local JVM test environments.
 */
class TokenManager(private val context: Context) {
  private val mutex = Mutex()
  private val secureRandom = SecureRandom()
  private val _tokenFlow = MutableStateFlow("")
  val tokenFlow: StateFlow<String> = _tokenFlow.asStateFlow()

  private object Keys {
    val ENCRYPTED_TOKEN = stringPreferencesKey("encrypted_api_token")
    val TOKEN_IV = stringPreferencesKey("encrypted_api_token_iv")
    val FALLBACK_TOKEN = stringPreferencesKey("fallback_api_token")
  }

  suspend fun ensureInitialized(): String =
    mutex.withLock {
      if (_tokenFlow.value.isNotEmpty()) return@withLock _tokenFlow.value
      val prefs = context.tokenDataStore.data.first()
      val enc = prefs[Keys.ENCRYPTED_TOKEN]
      val iv = prefs[Keys.TOKEN_IV]
      if (!enc.isNullOrBlank() && !iv.isNullOrBlank()) {
        val decrypted = decryptWithKeystore(enc, iv)
        if (!decrypted.isNullOrBlank()) {
          _tokenFlow.value = decrypted
          return@withLock decrypted
        }
      }
      val fallback = prefs[Keys.FALLBACK_TOKEN]
      if (!fallback.isNullOrBlank()) {
        _tokenFlow.value = fallback
        return@withLock fallback
      }
      return@withLock generateAndPersistLocked()
    }

  suspend fun rotateToken(): String = mutex.withLock { generateAndPersistLocked() }

  fun isValidBearer(authHeader: String?): Boolean {
    if (authHeader.isNullOrBlank()) return false
    val expected = _tokenFlow.value
    if (expected.isBlank()) return false
    val prefix = "Bearer "
    if (!authHeader.startsWith(prefix, ignoreCase = true)) return false
    val provided = authHeader.substring(prefix.length).trim()
    if (provided.isEmpty()) return false
    return MessageDigest.isEqual(
      provided.toByteArray(StandardCharsets.UTF_8),
      expected.toByteArray(StandardCharsets.UTF_8),
    )
  }

  fun maskedPreview(): String {
    val tok = _tokenFlow.value
    if (tok.length <= 12) return "••••••••"
    return "${tok.take(8)}••••••••${tok.takeLast(4)}"
  }

  private suspend fun generateAndPersistLocked(): String {
    val bytes = ByteArray(32)
    secureRandom.nextBytes(bytes)
    val token =
      "aca_" + Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    val encrypted = encryptWithKeystore(token)
    context.tokenDataStore.edit { prefs ->
      if (encrypted != null) {
        prefs[Keys.ENCRYPTED_TOKEN] = encrypted.first
        prefs[Keys.TOKEN_IV] = encrypted.second
        prefs.remove(Keys.FALLBACK_TOKEN)
      } else {
        prefs[Keys.FALLBACK_TOKEN] = token
      }
    }
    _tokenFlow.value = token
    return token
  }

  private fun getOrCreateKeystoreKey(): SecretKey? {
    return runCatching {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return@runCatching existing

        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec =
          KeyGenParameterSpec.Builder(
              KEY_ALIAS,
              KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        keyGen.generateKey()
      }
      .getOrNull()
  }

  private fun encryptWithKeystore(plaintext: String): Pair<String, String>? {
    return runCatching {
        val key = getOrCreateKeystoreKey() ?: return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val cipherText = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        val encB64 = Base64.encodeToString(cipherText, Base64.NO_WRAP)
        val ivB64 = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        encB64 to ivB64
      }
      .getOrNull()
  }

  private fun decryptWithKeystore(encB64: String, ivB64: String): String? {
    return runCatching {
        val key = getOrCreateKeystoreKey() ?: return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val iv = Base64.decode(ivB64, Base64.NO_WRAP)
        val enc = Base64.decode(encB64, Base64.NO_WRAP)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        String(cipher.doFinal(enc), StandardCharsets.UTF_8)
      }
      .getOrNull()
  }

  companion object {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "aca_local_api_token_aes_key"
  }
}
