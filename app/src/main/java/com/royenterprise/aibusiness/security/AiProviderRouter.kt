package com.royenterprise.aibusiness.security

import android.util.Base64
import com.royenterprise.aibusiness.data.local.db.dao.AuditLogDao
import com.royenterprise.aibusiness.data.local.db.entity.AuditLogEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Routes AI tasks to the configured BYOK provider.
 * Supports fallback, basic usage tracking, and audit logging.
 */
@Singleton
class AiProviderRouter @Inject constructor(
    private val vault: ApiKeyVault,
    private val auditLogDao: AuditLogDao
) {

    enum class TaskType {
        RESEARCH,
        CAPTION_WRITING,
        TEXT_GENERATION,
        VISION_ANALYSIS,
        IMAGE_GENERATION,
        IMAGE_TO_IMAGE,
        VIDEO_GENERATION,
        VOICE_GENERATION
    }

    sealed class AiResult<out T> {
        data class Success<T>(val data: T, val provider: ApiKeyVault.Provider) : AiResult<T>()
        data class Error(
            val message: String,
            val provider: ApiKeyVault.Provider? = null,
            val cause: Throwable? = null
        ) : AiResult<Nothing>()
    }

    data class GeneratedImage(
        val bytes: ByteArray,
        val mimeType: String = "image/png",
        val prompt: String,
        val provider: ApiKeyVault.Provider
    )

    data class GeneratedAudio(
        val bytes: ByteArray,
        val mimeType: String = "audio/mpeg",
        val provider: ApiKeyVault.Provider
    )

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    suspend fun generateText(
        prompt: String,
        taskType: TaskType = TaskType.TEXT_GENERATION,
        systemPrompt: String? = null,
        temperature: Double = 0.7
    ): AiResult<String> = withContext(Dispatchers.IO) {
        val providers = preferredTextProviders(taskType).toMutableList()
        var lastError: AiResult.Error? = null
        val attempted = mutableSetOf<ApiKeyVault.Provider>()
        var i = 0
        while (i < providers.size) {
            val provider = providers[i]; i++
            if (!attempted.add(provider)) continue
            val config = vault.getConfig(provider) ?: continue
            if (!config.enabled || config.apiKey.isBlank()) continue
            val result = runCatching {
                when (provider) {
                    ApiKeyVault.Provider.GEMINI -> callGeminiText(config, prompt, systemPrompt, temperature)
                    ApiKeyVault.Provider.OPENAI,
                    ApiKeyVault.Provider.OPENAI_COMPATIBLE -> callOpenAiCompatibleText(config, prompt, systemPrompt, temperature)
                    else -> error("Provider $provider does not support text generation")
                }
            }
            result.onSuccess { text ->
                vault.recordUsage(provider, success = true)
                log(taskType, provider, true, "Answered by ${provider.name} (${text.length} chars)")
                return@withContext AiResult.Success(text, provider)
            }.onFailure { e ->
                vault.recordUsage(provider, success = false)
                val msg = e.message ?: "Unknown error"
                log(taskType, provider, false, msg)
                lastError = AiResult.Error(msg, provider, e)
                val isGeminiRetryable = provider == ApiKeyVault.Provider.GEMINI && (msg.contains(" 404") || msg.contains(" 429") || msg.contains("error 404", true) || msg.contains("error 429", true))
                if (isGeminiRetryable) {
                    val fallbacks = listOf(ApiKeyVault.Provider.OPENAI, ApiKeyVault.Provider.OPENAI_COMPATIBLE)
                        .filter { fb -> fb !in attempted && vault.getConfig(fb)?.let { it.enabled && it.apiKey.isNotBlank() } == true }
                    if (fallbacks.isNotEmpty()) {
                        log(taskType, provider, false, "Gemini ${if (msg.contains("429")) "429" else "404"}; retrying with ${fallbacks.joinToString { it.name }}")
                        providers.addAll(i, fallbacks)
                    }
                }
            }
        }
        lastError ?: AiResult.Error("No configured text provider. Add Gemini or OpenAI-compatible key in Settings.")
    }

    suspend fun analyzeImage(
        imageBytes: ByteArray,
        prompt: String,
        mimeType: String = "image/jpeg",
        systemPrompt: String? = null
    ): AiResult<String> = withContext(Dispatchers.IO) {
        val providers = mutableListOf(ApiKeyVault.Provider.GEMINI, ApiKeyVault.Provider.OPENAI, ApiKeyVault.Provider.OPENAI_COMPATIBLE)
        var lastError: AiResult.Error? = null
        val attempted = mutableSetOf<ApiKeyVault.Provider>()
        var i = 0
        while (i < providers.size) {
            val provider = providers[i]; i++
            if (!attempted.add(provider)) continue
            val config = vault.getConfig(provider) ?: continue
            if (!config.enabled || config.apiKey.isBlank()) continue
            val result = runCatching {
                when (provider) {
                    ApiKeyVault.Provider.GEMINI -> callGeminiVision(config, imageBytes, mimeType, prompt, systemPrompt)
                    else -> callOpenAiVision(config, imageBytes, mimeType, prompt, systemPrompt)
                }
            }
            result.onSuccess { text ->
                vault.recordUsage(provider, success = true)
                log(TaskType.VISION_ANALYSIS, provider, true, "Answered by ${provider.name} (vision)")
                return@withContext AiResult.Success(text, provider)
            }.onFailure { e ->
                vault.recordUsage(provider, success = false)
                val msg = e.message ?: "Vision error"
                log(TaskType.VISION_ANALYSIS, provider, false, msg)
                lastError = AiResult.Error(msg, provider, e)
                val isGeminiRetryable = provider == ApiKeyVault.Provider.GEMINI && (msg.contains(" 404") || msg.contains(" 429") || msg.contains("error 404", true) || msg.contains("error 429", true))
                if (isGeminiRetryable) {
                    val fallbacks = listOf(ApiKeyVault.Provider.OPENAI, ApiKeyVault.Provider.OPENAI_COMPATIBLE)
                        .filter { fb -> fb !in attempted && vault.getConfig(fb)?.let { it.enabled && it.apiKey.isNotBlank() } == true }
                    if (fallbacks.isNotEmpty()) {
                        log(TaskType.VISION_ANALYSIS, provider, false, "Gemini ${if (msg.contains("429")) "429" else "404"}; retrying with ${fallbacks.joinToString { it.name }}")
                        providers.addAll(i, fallbacks)
                    }
                }
            }
        }
        lastError ?: AiResult.Error("No configured vision-capable provider. Add Gemini or OpenAI key in Settings.")
    }

    suspend fun generateImage(
        prompt: String,
        referenceImageUrl: String? = null,
        size: String = "1024x1024"
    ): AiResult<GeneratedImage> = withContext(Dispatchers.IO) {
        val providers = listOf(ApiKeyVault.Provider.IMAGE_GENERATION, ApiKeyVault.Provider.OPENAI, ApiKeyVault.Provider.OPENAI_COMPATIBLE)
        var lastError: AiResult.Error? = null
        for (provider in providers) {
            val config = vault.getConfig(provider) ?: continue
            if (!config.enabled || config.apiKey.isBlank()) continue
            val result = runCatching {
                callOpenAiImageGeneration(config, prompt, referenceImageUrl, size)
            }
            result.onSuccess { img ->
                vault.recordUsage(provider, success = true)
                log(TaskType.IMAGE_GENERATION, provider, true, "Image generated")
                return@withContext AiResult.Success(img.copy(provider = provider), provider)
            }.onFailure { e ->
                vault.recordUsage(provider, success = false)
                log(TaskType.IMAGE_GENERATION, provider, false, e.message ?: "Image generation error")
                lastError = AiResult.Error(e.message ?: "Image generation failed", provider, e)
            }
        }
        lastError ?: AiResult.Error("No configured image generation provider. Add an image API key in Settings.")
    }

    suspend fun generateVoice(
        text: String,
        voiceId: String = "21m00Tcm4TlvDq8ikWAM", // Rachel (ElevenLabs default sample)
        modelId: String = "eleven_multilingual_v2"
    ): AiResult<GeneratedAudio> = withContext(Dispatchers.IO) {
        val config = vault.getConfig(ApiKeyVault.Provider.ELEVENLABS)
            ?: return@withContext AiResult.Error("ElevenLabs is not configured. Add API key in Settings.")
        if (!config.enabled || config.apiKey.isBlank()) {
            return@withContext AiResult.Error("ElevenLabs key is missing or disabled.")
        }
        val result = runCatching { callElevenLabsTts(config, text, voiceId, modelId) }
        result.fold(
            onSuccess = {
                vault.recordUsage(ApiKeyVault.Provider.ELEVENLABS, success = true)
                log(TaskType.VOICE_GENERATION, ApiKeyVault.Provider.ELEVENLABS, true, "Voice generated (${text.length} chars)")
                AiResult.Success(it, ApiKeyVault.Provider.ELEVENLABS)
            },
            onFailure = { e ->
                vault.recordUsage(ApiKeyVault.Provider.ELEVENLABS, success = false)
                log(TaskType.VOICE_GENERATION, ApiKeyVault.Provider.ELEVENLABS, false, e.message ?: "TTS error")
                AiResult.Error(e.message ?: "Voice generation failed", ApiKeyVault.Provider.ELEVENLABS, e)
            }
        )
    }

    suspend fun generateVideo(
        prompt: String,
        referenceImageUrl: String? = null
    ): AiResult<String> = withContext(Dispatchers.IO) {
        val config = vault.getConfig(ApiKeyVault.Provider.VIDEO_GENERATION)
            ?: return@withContext AiResult.Error("Video generation provider not configured.")
        if (!config.enabled || config.apiKey.isBlank() || config.baseUrl.isBlank()) {
            return@withContext AiResult.Error("Video generation API key/base URL missing.")
        }
        // Generic video generation request contract. Many providers are async; we store/return the raw job response.
        val body = JSONObject().apply {
            put("prompt", prompt)
            put("model", config.model.ifBlank { "video-generation" })
            if (!referenceImageUrl.isNullOrBlank()) put("reference_image_url", referenceImageUrl)
        }
        val req = Request.Builder()
            .url(config.baseUrl.trimEnd('/'))
            .addHeader("Authorization", "Bearer ${config.apiKey}")
            .addHeader("Content-Type", "application/json")
            .post(body.toString().toRequestBody(jsonMedia))
            .build()
        val result = runCatching {
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Video API error ${resp.code}: ${raw.take(500)}")
                raw
            }
        }
        result.fold(
            onSuccess = {
                vault.recordUsage(ApiKeyVault.Provider.VIDEO_GENERATION, success = true)
                log(TaskType.VIDEO_GENERATION, ApiKeyVault.Provider.VIDEO_GENERATION, true, "Video request submitted")
                AiResult.Success(it, ApiKeyVault.Provider.VIDEO_GENERATION)
            },
            onFailure = { e ->
                vault.recordUsage(ApiKeyVault.Provider.VIDEO_GENERATION, success = false)
                log(TaskType.VIDEO_GENERATION, ApiKeyVault.Provider.VIDEO_GENERATION, false, e.message ?: "Video error")
                AiResult.Error(e.message ?: "Video generation failed", ApiKeyVault.Provider.VIDEO_GENERATION, e)
            }
        )
    }

    fun saveBytesToCache(bytes: ByteArray, prefix: String, ext: String, cacheDir: File): File {
        val file = File(cacheDir, "${prefix}_${System.currentTimeMillis()}.$ext")
        FileOutputStream(file).use { it.write(bytes) }
        return file
    }

    private fun preferredTextProviders(taskType: TaskType): List<ApiKeyVault.Provider> {
        return when (taskType) {
            TaskType.RESEARCH, TaskType.CAPTION_WRITING, TaskType.TEXT_GENERATION ->
                listOf(ApiKeyVault.Provider.OPENAI, ApiKeyVault.Provider.OPENAI_COMPATIBLE, ApiKeyVault.Provider.GEMINI)
            else -> listOf(ApiKeyVault.Provider.OPENAI, ApiKeyVault.Provider.OPENAI_COMPATIBLE, ApiKeyVault.Provider.GEMINI)
        }
    }

    private fun callOpenAiCompatibleText(
        config: ApiKeyVault.ProviderConfig,
        prompt: String,
        systemPrompt: String?,
        temperature: Double
    ): String {
        val base = config.baseUrl.ifBlank { "https://api.openai.com/v1" }.trimEnd('/')
        val model = config.model.ifBlank { "gpt-4o-mini" }
        val messages = JSONArray().apply {
            if (!systemPrompt.isNullOrBlank()) {
                put(JSONObject().put("role", "system").put("content", systemPrompt))
            }
            put(JSONObject().put("role", "user").put("content", prompt))
        }
        val body = JSONObject().apply {
            put("model", model)
            put("messages", messages)
            put("temperature", temperature)
        }
        val req = Request.Builder()
            .url("$base/chat/completions")
            .addHeader("Authorization", "Bearer ${config.apiKey}")
            .addHeader("Content-Type", "application/json")
            .post(body.toString().toRequestBody(jsonMedia))
            .build()
        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("LLM error ${resp.code}: ${raw.take(500)}")
            val json = JSONObject(raw)
            return json.getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
                .trim()
        }
    }

    @Volatile private var cachedGeminiModel: String? = null

    private fun geminiModelCandidates(config: ApiKeyVault.ProviderConfig): List<String> {
        val user = config.model.trim()
        val discovered = cachedGeminiModel
        return buildList {
            if (user.isNotBlank()) add(user)
            if (!discovered.isNullOrBlank()) add(discovered)
            add("gemini-3.5-flash-lite")
            add("gemini-2.0-flash-lite")
            add("gemini-1.5-flash-latest")
            add("gemini-flash-latest")
        }.distinct()
    }

    private fun fetchGeminiModels(config: ApiKeyVault.ProviderConfig): List<String> {
        val base = config.baseUrl.ifBlank { "https://generativelanguage.googleapis.com" }.trimEnd('/')
        val url = "$base/v1beta/models?key=${config.apiKey}"
        val req = Request.Builder().url(url).get().build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) return@runCatching emptyList<String>()
                val models = JSONObject(raw).optJSONArray("models") ?: return@runCatching emptyList<String>()
                val out = mutableListOf<String>()
                for (i in 0 until models.length()) {
                    val m = models.optJSONObject(i) ?: continue
                    val name = m.optString("name").removePrefix("models/")
                    val methods = m.optJSONArray("supportedGenerationMethods")
                    val supportsGenerate = (0 until (methods?.length() ?: 0)).any { methods?.optString(it) == "generateContent" }
                    if (supportsGenerate && name.contains("flash", true)) out.add(name)
                }
                out
            }
        }.getOrDefault(emptyList())
    }

    private fun callGeminiText(
        config: ApiKeyVault.ProviderConfig,
        prompt: String,
        systemPrompt: String?,
        temperature: Double
    ): String {
        val base = config.baseUrl.ifBlank { "https://generativelanguage.googleapis.com" }.trimEnd('/')
        val body = JSONObject().apply {
            if (!systemPrompt.isNullOrBlank()) {
                put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
            }
            put("contents", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("parts", JSONArray().put(JSONObject().put("text", prompt)))
            }))
            put("generationConfig", JSONObject().put("temperature", temperature))
        }
        val candidates = geminiModelCandidates(config).toMutableList()
        var lastErr: String? = null
        var triedListModels = false
        var idx = 0
        while (idx < candidates.size) {
            val model = candidates[idx++]
            val url = "$base/v1beta/models/$model:generateContent?key=${config.apiKey}"
            val req = Request.Builder().url(url).post(body.toString().toRequestBody(jsonMedia)).build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    val json = JSONObject(raw)
                    cachedGeminiModel = model
                    return json.getJSONArray("candidates")
                        .getJSONObject(0)
                        .getJSONObject("content")
                        .getJSONArray("parts")
                        .getJSONObject(0)
                        .getString("text")
                        .trim()
                }
                lastErr = "Gemini error ${resp.code} (model=$model): ${raw.take(300)}"
                if ((resp.code == 404 || resp.code == 429) && !triedListModels) {
                    triedListModels = true
                    val discovered = fetchGeminiModels(config).filter { it !in candidates }
                    if (discovered.isNotEmpty()) candidates.addAll(1, discovered)
                }
                if (resp.code != 404 && resp.code != 429) error(lastErr ?: "Gemini error")
            }
        }
        error((lastErr ?: "Gemini failed") + " [tried models: ${candidates.joinToString()}]")
    }

    private fun callOpenAiVision(
        config: ApiKeyVault.ProviderConfig,
        imageBytes: ByteArray,
        mimeType: String,
        prompt: String,
        systemPrompt: String?
    ): String {
        val base = config.baseUrl.ifBlank { "https://api.openai.com/v1" }.trimEnd('/')
        val model = config.model.ifBlank { "gpt-4o-mini" }
        val dataUrl = "data:$mimeType;base64," + Base64.encodeToString(imageBytes, Base64.NO_WRAP)
        val content = JSONArray().apply {
            put(JSONObject().put("type", "text").put("text", prompt))
            put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", dataUrl)))
        }
        val messages = JSONArray().apply {
            if (!systemPrompt.isNullOrBlank()) {
                put(JSONObject().put("role", "system").put("content", systemPrompt))
            }
            put(JSONObject().put("role", "user").put("content", content))
        }
        val body = JSONObject().apply {
            put("model", model)
            put("messages", messages)
            put("temperature", 0.2)
        }
        val req = Request.Builder()
            .url("$base/chat/completions")
            .addHeader("Authorization", "Bearer ${config.apiKey}")
            .addHeader("Content-Type", "application/json")
            .post(body.toString().toRequestBody(jsonMedia))
            .build()
        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("Vision error ${resp.code}: ${raw.take(500)}")
            val json = JSONObject(raw)
            return json.getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
                .trim()
        }
    }

    private fun callGeminiVision(
        config: ApiKeyVault.ProviderConfig,
        imageBytes: ByteArray,
        mimeType: String,
        prompt: String,
        systemPrompt: String?
    ): String {
        val base = config.baseUrl.ifBlank { "https://generativelanguage.googleapis.com" }.trimEnd('/')
        val body = JSONObject().apply {
            if (!systemPrompt.isNullOrBlank()) {
                put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
            }
            put("contents", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("parts", JSONArray().apply {
                    put(JSONObject().put("text", prompt))
                    put(JSONObject().put("inline_data", JSONObject().apply {
                        put("mime_type", mimeType)
                        put("data", Base64.encodeToString(imageBytes, Base64.NO_WRAP))
                    }))
                })
            }))
        }
        val candidates = geminiModelCandidates(config).toMutableList()
        var lastErr: String? = null
        var triedListModels = false
        var idx = 0
        while (idx < candidates.size) {
            val model = candidates[idx++]
            val url = "$base/v1beta/models/$model:generateContent?key=${config.apiKey}"
            val req = Request.Builder().url(url).post(body.toString().toRequestBody(jsonMedia)).build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    val json = JSONObject(raw)
                    cachedGeminiModel = model
                    return json.getJSONArray("candidates")
                        .getJSONObject(0)
                        .getJSONObject("content")
                        .getJSONArray("parts")
                        .getJSONObject(0)
                        .getString("text")
                        .trim()
                }
                lastErr = "Gemini vision error ${resp.code} (model=$model): ${raw.take(300)}"
                if ((resp.code == 404 || resp.code == 429) && !triedListModels) {
                    triedListModels = true
                    val discovered = fetchGeminiModels(config).filter { it !in candidates }
                    if (discovered.isNotEmpty()) candidates.addAll(1, discovered)
                }
                if (resp.code != 404 && resp.code != 429) error(lastErr ?: "Gemini vision error")
            }
        }
        error((lastErr ?: "Gemini vision failed") + " [tried models: ${candidates.joinToString()}]")
    }

    private fun callOpenAiImageGeneration(
        config: ApiKeyVault.ProviderConfig,
        prompt: String,
        referenceImageUrl: String?,
        size: String
    ): GeneratedImage {
        val base = config.baseUrl.ifBlank { "https://api.openai.com/v1" }.trimEnd('/')
        val model = config.model.ifBlank { "gpt-image-1" }
        // Use Images Generations API. If a reference image URL is provided, we include it in the prompt
        // and also pass it as image reference when using compatible endpoints that support it.
        val fullPrompt = if (!referenceImageUrl.isNullOrBlank()) {
            "$prompt\n\nReference product image URL: $referenceImageUrl. Preserve product identity, logo, packaging details, and proportions while improving background, lighting, and promotional appeal."
        } else prompt

        val body = JSONObject().apply {
            put("model", model)
            put("prompt", fullPrompt)
            put("size", size)
            // Some providers return b64_json; request it when supported.
            put("response_format", "b64_json")
        }
        val req = Request.Builder()
            .url("$base/images/generations")
            .addHeader("Authorization", "Bearer ${config.apiKey}")
            .addHeader("Content-Type", "application/json")
            .post(body.toString().toRequestBody(jsonMedia))
            .build()
        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("Image API error ${resp.code}: ${raw.take(500)}")
            val json = JSONObject(raw)
            val data = json.getJSONArray("data").getJSONObject(0)
            val bytes = when {
                data.has("b64_json") -> Base64.decode(data.getString("b64_json"), Base64.DEFAULT)
                data.has("url") -> downloadBytes(data.getString("url"))
                else -> error("Image API response missing image data")
            }
            return GeneratedImage(bytes = bytes, prompt = prompt, provider = config.provider)
        }
    }

    private fun callElevenLabsTts(
        config: ApiKeyVault.ProviderConfig,
        text: String,
        voiceId: String,
        modelId: String
    ): GeneratedAudio {
        val base = config.baseUrl.ifBlank { "https://api.elevenlabs.io" }.trimEnd('/')
        val resolvedVoice = config.extra["voiceId"]?.takeIf { it.isNotBlank() } ?: voiceId
        val resolvedModel = config.model.ifBlank { modelId }
        val url = "$base/v1/text-to-speech/$resolvedVoice"
        val body = JSONObject().apply {
            put("text", text)
            put("model_id", resolvedModel)
            put("voice_settings", JSONObject().apply {
                put("stability", 0.45)
                put("similarity_boost", 0.75)
            })
        }
        val req = Request.Builder()
            .url(url)
            .addHeader("xi-api-key", config.apiKey)
            .addHeader("Accept", "audio/mpeg")
            .addHeader("Content-Type", "application/json")
            .post(body.toString().toRequestBody(jsonMedia))
            .build()
        client.newCall(req).execute().use { resp ->
            val bytes = resp.body?.bytes() ?: ByteArray(0)
            if (!resp.isSuccessful) error("ElevenLabs error ${resp.code}: ${bytes.toString(Charsets.UTF_8).take(500)}")
            if (bytes.isEmpty()) error("ElevenLabs returned empty audio")
            return GeneratedAudio(bytes = bytes, provider = ApiKeyVault.Provider.ELEVENLABS)
        }
    }

    private fun downloadBytes(url: String): ByteArray {
        val req = Request.Builder().url(url).get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Failed to download image: HTTP ${resp.code}")
            return resp.body?.bytes() ?: error("Empty image download")
        }
    }

    private suspend fun log(taskType: TaskType, provider: ApiKeyVault.Provider, success: Boolean, message: String) {
        runCatching {
            auditLogDao.insert(
                AuditLogEntity(
                    type = "AI_${taskType.name}",
                    workspaceId = null,
                    message = message,
                    status = if (success) "SUCCESS" else "ERROR",
                    provider = provider.name
                )
            )
        }
    }
}
