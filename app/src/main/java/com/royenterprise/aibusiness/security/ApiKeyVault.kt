package com.royenterprise.aibusiness.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Secure local vault for BYOK (Bring Your Own Key) API credentials.
 * Uses EncryptedSharedPreferences backed by Android Keystore.
 *
 * Keys are stored per provider slot so the router can pick the right credential per task.
 * The vault also stores optional custom base URLs/models for OpenAI-compatible endpoints.
 */
@Singleton
class ApiKeyVault @Inject constructor(
    @ApplicationContext private val context: Context
) {

    enum class Provider(val displayName: String, val defaultBaseUrl: String) {
        GEMINI("Gemini (Google AI)", "https://generativelanguage.googleapis.com"),
        OPENAI("OpenAI / OpenAI-Compatible", "https://api.openai.com/v1"),
        OPENAI_COMPATIBLE("Custom OpenAI-Compatible Endpoint", ""),
        IMAGE_GENERATION("Image Generation API", "https://api.openai.com/v1"),
        VIDEO_GENERATION("Video Generation API", ""),
        ELEVENLABS("ElevenLabs Voice", "https://api.elevenlabs.io"),
        GOOGLE_SHEETS("Google Sheets Access Token", "https://sheets.googleapis.com/v4/spreadsheets"),
        GOOGLE_APPS_SCRIPT("Apps Script Webhook (Fallback)", ""),
        WHATSAPP_BRIDGE("WhatsApp Bridge URL", "");

        companion object {
            fun fromName(name: String): Provider? = entries.firstOrNull { it.name == name }
        }
    }

    data class ProviderConfig(
        val provider: Provider,
        val apiKey: String,
        val baseUrl: String = provider.defaultBaseUrl,
        val model: String = "",
        val enabled: Boolean = true,
        val extra: Map<String, String> = emptyMap()
    ) {
        fun maskedKey(): String = when {
            apiKey.length <= 8 -> if (apiKey.isEmpty()) "" else "••••••"
            else -> apiKey.take(4) + "••••••" + apiKey.takeLast(4)
        }
    }

    private val masterKey: MasterKey by lazy {
        MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
    }

    private val prefs: SharedPreferences by lazy {
        EncryptedSharedPreferences.create(
            context,
            PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun saveConfig(config: ProviderConfig) {
        val json = JSONObject().apply {
            put("provider", config.provider.name)
            put("apiKey", config.apiKey)
            put("baseUrl", config.baseUrl)
            put("model", config.model)
            put("enabled", config.enabled)
            put("extra", JSONObject(config.extra))
            put("updatedAt", System.currentTimeMillis())
        }
        prefs.edit().putString(keyFor(config.provider), json.toString()).apply()
    }

    fun saveApiKey(provider: Provider, apiKey: String) {
        val existing = getConfig(provider)
        saveConfig(
            (existing ?: ProviderConfig(provider = provider, apiKey = apiKey)).copy(
                apiKey = apiKey,
                enabled = apiKey.isNotBlank()
            )
        )
    }

    fun getConfig(provider: Provider): ProviderConfig? {
        val raw = prefs.getString(keyFor(provider), null) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            val extraJson = json.optJSONObject("extra") ?: JSONObject()
            val extra = mutableMapOf<String, String>()
            extraJson.keys().forEach { k -> extra[k] = extraJson.optString(k, "") }
            ProviderConfig(
                provider = Provider.fromName(json.optString("provider", provider.name)) ?: provider,
                apiKey = json.optString("apiKey", ""),
                baseUrl = json.optString("baseUrl", provider.defaultBaseUrl),
                model = json.optString("model", ""),
                enabled = json.optBoolean("enabled", true),
                extra = extra
            )
        }.getOrNull()
    }

    fun getApiKey(provider: Provider): String? = getConfig(provider)?.apiKey?.takeIf { it.isNotBlank() }

    fun hasKey(provider: Provider): Boolean = !getApiKey(provider).isNullOrBlank()

    fun remove(provider: Provider) {
        prefs.edit().remove(keyFor(provider)).apply()
    }

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    fun getAllConfigs(): List<ProviderConfig> = Provider.entries.mapNotNull { getConfig(it) }

    fun getConfiguredProviders(): List<Provider> = Provider.entries.filter { hasKey(it) }

    fun exportMaskedSummary(): Map<String, String> {
        return Provider.entries.associate { provider ->
            val cfg = getConfig(provider)
            provider.displayName to when {
                cfg == null || cfg.apiKey.isBlank() -> "Not configured"
                !cfg.enabled -> "Disabled (${cfg.maskedKey()})"
                else -> "Configured (${cfg.maskedKey()})"
            }
        }
    }

    /**
     * Usage/quota tracking (basic local counters). This is not provider-authoritative;
     * it helps the router avoid obviously exhausted keys and gives the user visibility.
     */
    fun recordUsage(provider: Provider, units: Int = 1, success: Boolean = true) {
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .format(java.util.Date())
        val usageKey = "usage_${provider.name}_$day"
        val errKey = "errors_${provider.name}_$day"
        val current = prefs.getInt(usageKey, 0)
        val errors = prefs.getInt(errKey, 0)
        prefs.edit()
            .putInt(usageKey, current + units)
            .putInt(errKey, if (success) errors else errors + 1)
            .putLong("usage_last_${provider.name}", System.currentTimeMillis())
            .apply()
    }

    fun getUsageToday(provider: Provider): Pair<Int, Int> {
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .format(java.util.Date())
        return prefs.getInt("usage_${provider.name}_$day", 0) to
            prefs.getInt("errors_${provider.name}_$day", 0)
    }

    private fun keyFor(provider: Provider): String = "provider_${provider.name}"

    companion object {
        private const val PREFS_NAME = "secure_api_vault"
    }
}
