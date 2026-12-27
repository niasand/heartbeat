package com.heartratemonitor.data.pref

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Encrypted storage for API keys, sync tokens, and the stable device id.
 * Migrates legacy plaintext DataStore values on first read.
 */
@Singleton
class SecureCredentialStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val prefs: SharedPreferences = createPrefs(context)

    private val _deepSeekApiKey = MutableStateFlow(prefs.getString(KEY_DEEPSEEK, null))
    val deepSeekApiKeyFlow: Flow<String?> = _deepSeekApiKey.asStateFlow()

    private val _syncToken = MutableStateFlow(prefs.getString(KEY_SYNC_TOKEN, null))
    val syncTokenFlow: Flow<String?> = _syncToken.asStateFlow()

    fun getDeepSeekApiKey(): String? = prefs.getString(KEY_DEEPSEEK, null)

    fun getSyncToken(): String? = prefs.getString(KEY_SYNC_TOKEN, null)

    fun hasLegacySiliconFlowApiKey(): Boolean {
        return !prefs.getString(KEY_SILICONFLOW, null).isNullOrBlank()
    }

    fun getOrCreateDeviceId(): String {
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_ID, created).apply()
        return created
    }

    fun saveDeepSeekApiKey(value: String) {
        val trimmed = value.trim()
        prefs.edit().putString(KEY_DEEPSEEK, trimmed).apply()
        _deepSeekApiKey.value = trimmed.ifBlank { null }
    }

    fun saveSyncToken(value: String) {
        val trimmed = value.trim()
        prefs.edit().putString(KEY_SYNC_TOKEN, trimmed).apply()
        _syncToken.value = trimmed.ifBlank { null }
    }

    fun migrateLegacySiliconFlowApiKey(legacy: String?) {
        if (legacy.isNullOrBlank()) return
        if (prefs.getString(KEY_SILICONFLOW, null).isNullOrBlank()) {
            prefs.edit().putString(KEY_SILICONFLOW, legacy.trim()).apply()
        }
    }

    companion object {
        private const val PREFS_NAME = "secure_credentials"
        private const val KEY_DEEPSEEK = "deepseek_api_key"
        private const val KEY_SILICONFLOW = "siliconflow_api_key"
        private const val KEY_SYNC_TOKEN = "sync_api_token"
        private const val KEY_DEVICE_ID = "sync_device_id"

        private fun createPrefs(context: Context): SharedPreferences {
            return try {
                val masterKeyAlias = MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC)
                EncryptedSharedPreferences.create(
                    PREFS_NAME,
                    masterKeyAlias,
                    context,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            } catch (_: Exception) {
                context.getSharedPreferences("${PREFS_NAME}_fallback", Context.MODE_PRIVATE)
            }
        }
    }
}
