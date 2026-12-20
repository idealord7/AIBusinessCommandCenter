package com.royenterprise.aibusiness.ui.aichat

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.royenterprise.aibusiness.data.local.db.dao.*
import com.royenterprise.aibusiness.data.local.db.entity.AiChatMessageEntity
import com.royenterprise.aibusiness.data.local.db.entity.SubBrainStatusEntity
import com.royenterprise.aibusiness.data.local.db.entity.WorkspaceEntity
import com.royenterprise.aibusiness.data.repository.WorkspaceRepository
import com.royenterprise.aibusiness.domain.usecase.MainBrainOrchestrator
import com.royenterprise.aibusiness.security.AiProviderRouter
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

data class ChatAttachment(
    val name: String,
    val uri: String,
    val mime: String,
    val size: Long,
    val localPath: String = ""
)

data class AiChatUiState(
    val workspace: WorkspaceEntity? = null,
    val workspaces: List<WorkspaceEntity> = emptyList(),
    val messages: List<AiChatMessageEntity> = emptyList(),
    val input: String = "",
    val isSending: Boolean = false,
    val attachments: List<ChatAttachment> = emptyList(),
    val speakReplies: Boolean = false,
    val lastBrainReply: String = "",
    val statusText: String = "",
    val subBrains: List<SubBrainStatusEntity> = emptyList(),
    val connectedGithubRepo: String = "",
    val currentBrowserUrl: String = "",
    val currentBrowserTitle: String = "",
    val currentBrowserPageContext: String = ""
)

@HiltViewModel
class AiChatViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val workspaceRepository: WorkspaceRepository,
    private val aiChatDao: AiChatDao,
    private val mainBrainDao: MainBrainDao,
    private val auditLogDao: AuditLogDao,
    private val dueCustomerDao: DueCustomerDao,
    private val scheduledPostDao: ScheduledPostDao,
    private val productItemDao: ProductItemDao,
    private val mainBrainOrchestrator: MainBrainOrchestrator,
    private val aiProviderRouter: AiProviderRouter
) : ViewModel() {

    private val _state = MutableStateFlow(AiChatUiState())
    val state: StateFlow<AiChatUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch { workspaceRepository.observeAll().collect { ws -> _state.update { it.copy(workspaces = ws) } } }
        viewModelScope.launch {
            workspaceRepository.observeActive().collectLatest { ws ->
                _state.update {
                    val repo = if (ws == null) "" else context.getSharedPreferences("workspace_session", Context.MODE_PRIVATE).getString("github_repo_${ws.id}", "").orEmpty()
                    it.copy(workspace = ws, connectedGithubRepo = repo, statusText = ws?.let { w -> "Active: ${w.name}" } ?: "No active workspace")
                }
                if (ws != null) observeWorkspace(ws.id)
            }
        }
    }

    private fun observeWorkspace(workspaceId: Long) {
        viewModelScope.launch { aiChatDao.observeByWorkspace(workspaceId).collect { msgs -> _state.update { it.copy(messages = msgs) } } }
        viewModelScope.launch { mainBrainDao.observeSubBrainStatuses(workspaceId).collect { s -> _state.update { it.copy(subBrains = s) } } }
    }

    fun setInput(v: String) { _state.update { it.copy(input = v) } }
    fun toggleSpeakReplies(v: Boolean) { _state.update { it.copy(speakReplies = v) } }
    fun setStatus(v: String) { _state.update { it.copy(statusText = v) } }
    fun setBrowserContext(url: String, title: String, pageContext: String = "") {
        _state.update { it.copy(currentBrowserUrl = url, currentBrowserTitle = title, currentBrowserPageContext = pageContext.take(1500)) }
    }

    fun switchWorkspace(id: Long) {
        viewModelScope.launch { workspaceRepository.setActive(id) }
    }

    fun addAttachment(uri: Uri) {
        viewModelScope.launch {
            val att = withContext(Dispatchers.IO) { importAttachment(uri) }
            if (att != null) _state.update { it.copy(attachments = it.attachments + att) }
        }
    }

    fun removeAttachment(uri: String) { _state.update { it.copy(attachments = it.attachments.filterNot { a -> a.uri == uri }) } }

    fun clearChat() {
        val ws = _state.value.workspace ?: return
        viewModelScope.launch {
            aiChatDao.clearWorkspace(ws.id)
            _state.update { it.copy(statusText = "New chat thread started for ${ws.name}.", lastBrainReply = "") }
        }
    }

    fun send() {
        val ws = _state.value.workspace ?: return
        val text = _state.value.input.trim()
        val atts = _state.value.attachments
        if (text.isBlank() && atts.isEmpty()) return
        _state.update { it.copy(input = "", attachments = emptyList(), isSending = true) }
        viewModelScope.launch {
            val userMsg = AiChatMessageEntity(
                workspaceId = ws.id,
                role = "user",
                text = text.ifBlank { "(attachment)" },
                attachmentsJson = attachmentsToJson(atts),
                status = "DONE"
            )
            aiChatDao.insert(userMsg)
            try {
                val contextSnapshot = buildContextSnapshot(ws, text, atts)
                val reply = generateReply(ws, text, atts, contextSnapshot)
                aiChatDao.insert(
                    AiChatMessageEntity(
                        workspaceId = ws.id,
                        role = "brain",
                        text = reply.text,
                        attachmentsJson = "[]",
                        delegatedTo = reply.delegatedTo,
                        status = "DONE"
                    )
                )
                _state.update { it.copy(isSending = false, lastBrainReply = reply.text, statusText = "Reply ready") }
            } catch (e: Exception) {
                aiChatDao.insert(
                    AiChatMessageEntity(
                        workspaceId = ws.id,
                        role = "brain",
                        text = "Error: ${e.message ?: e.toString()}",
                        status = "ERROR"
                    )
                )
                _state.update { it.copy(isSending = false, statusText = "Error: ${e.message}") }
            }
        }
    }

    private data class BrainReply(val text: String, val delegatedTo: String = "")

    private suspend fun generateReply(ws: WorkspaceEntity, text: String, atts: List<ChatAttachment>, contextSnapshot: String): BrainReply {
        // Image attachments -> vision analysis (first image) + context
        val image = atts.firstOrNull { it.mime.startsWith("image/") && it.localPath.isNotBlank() }
        if (image != null) {
            val bytes = withContext(Dispatchers.IO) { File(image.localPath).readBytes() }
            val prompt = "You are Main Brain for workspace ${ws.name}. User asked: ${text.ifBlank { "Analyze this attachment." }}\n\n$contextSnapshot"
            val result = aiProviderRouter.analyzeImage(bytes, prompt, mimeType = image.mime.ifBlank { "image/jpeg" })
            return when (result) {
                is AiProviderRouter.AiResult.Success -> BrainReply(result.data, "Vision")
                is AiProviderRouter.AiResult.Error -> BrainReply("Vision analysis failed: ${result.message}. ${fallbackBrain(text)}", "Vision")
            }
        }

        // Text-like attachments: include content inline (bounded)
        val textAttachmentContent = withContext(Dispatchers.IO) { readTextAttachments(atts) }
        val fullPrompt = buildString {
            appendLine("You are Main Brain for workspace ${ws.name}.")
            appendLine("Answer in the same language style as the user (Bangla/English mix is fine).")
            appendLine("Use the live context and attachment content when relevant.")
            appendLine()
            appendLine("USER MESSAGE:")
            appendLine(text.ifBlank { "(no text, attachments only)" })
            if (textAttachmentContent.isNotBlank()) {
                appendLine()
                appendLine("ATTACHMENTS CONTENT:")
                appendLine(textAttachmentContent.take(6000))
            }
            appendLine()
            appendLine("LIVE CONTEXT:")
            appendLine(contextSnapshot)
        }

        // If the message is an action command, use orchestrator for delegation + persistence
        val isAction = listOf("post", "poster", "generate", "due", "remind", "whatsapp", "sync", "analytics", "report").any { text.lowercase().contains(it) }
        if (isAction) {
            val delegated = mainBrainOrchestrator.handleCommand(fullPrompt)
            return BrainReply("[${delegated.title}] ${delegated.message}\n\nDelegated to: ${delegated.delegatedTo.joinToString().ifBlank { "Main Brain" }}", delegated.delegatedTo.joinToString())
        }

        // Status/questions: answer with LLM when configured, else local summary
        return when (val r = aiProviderRouter.generateText(fullPrompt, systemPrompt = "You are the Main Brain of an AI business command center. Be practical, concise, and explicit about workspace status.")) {
            is AiProviderRouter.AiResult.Success -> BrainReply(r.data, "LLM")
            is AiProviderRouter.AiResult.Error -> BrainReply(localStatusAnswer(ws, text, contextSnapshot) + "\n\n(LLM note: ${r.message})", "Main Brain")
        }
    }

    private suspend fun buildContextSnapshot(ws: WorkspaceEntity, userText: String, atts: List<ChatAttachment>): String {
        val dueCount = runCatching { dueCustomerDao.getByWorkspace(ws.id).size }.getOrDefault(0)
        val pending = runCatching { scheduledPostDao.observePending(ws.id).first().size }.getOrDefault(0)
        val products = runCatching { productItemDao.getByWorkspace(ws.id).size }.getOrDefault(0)
        val subBrains = runCatching { mainBrainDao.observeSubBrainStatuses(ws.id).first() }.getOrDefault(emptyList())
        val recentEvents = runCatching { mainBrainDao.observeEvents(ws.id).first().take(5) }.getOrDefault(emptyList())
        val recentAudit = runCatching { auditLogDao.observeRecent(ws.id, 5).first() }.getOrDefault(emptyList())
        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.US)
        return buildString {
            appendLine("Workspace: ${ws.name} (id=${ws.id})")
            appendLine("Brain prompt: ${ws.brainPromptBlock().take(300)}")
            val memorySummary = listOf(ws.brandIdentity, ws.writingStyleRules, ws.targetAudience, ws.allowedTopics, ws.forbiddenTopics, ws.keyProductsAndOffers)
                .filter { it.isNotBlank() }.joinToString(" | ").take(300)
            appendLine("Memory/rules: ${memorySummary.ifBlank { "(none)" }}")
            appendLine("Current browser: ${_state.value.currentBrowserTitle} | ${_state.value.currentBrowserUrl}")
            val pageCtx = _state.value.currentBrowserPageContext.trim()
            if (pageCtx.isNotBlank()) appendLine("Current page context (captured): ${pageCtx.take(1200)}")
            appendLine("Connected GitHub: ${_state.value.connectedGithubRepo.ifBlank { "(none)" }}")
            appendLine("Counts: dues=$dueCount pendingQueue=$pending products=$products attachments=${atts.size}")
            appendLine("Sub-brains:")
            if (subBrains.isEmpty()) appendLine("- none") else subBrains.forEach { sb ->
                val detail = sb.lastAction.ifBlank { sb.healthNote }.ifBlank { sb.lastError }
                appendLine("- ${sb.subBrainName}: ${sb.status} (${detail})")
            }
            appendLine("Recent main-brain events:")
            if (recentEvents.isEmpty()) appendLine("- none") else recentEvents.forEach { ev ->
                appendLine("- ${fmt.format(Date(ev.createdAt))} [${ev.status}] ${ev.decisionSummary}: ${ev.resultSummary.take(120)}")
            }
            appendLine("Recent audit:")
            if (recentAudit.isEmpty()) appendLine("- none") else recentAudit.forEach { log ->
                appendLine("- ${fmt.format(Date(log.createdAt))} [${log.type}/${log.status}] ${log.message.take(120)}")
            }
        }
    }

    private fun localStatusAnswer(ws: WorkspaceEntity, text: String, context: String): String {
        val q = text.lowercase()
        return when {
            q.contains("status") || q.contains("কি অবস্থা") || q.contains("অবস্থা") || q.contains("progress") -> "Live status for ${ws.name}:\n$context"
            q.contains("github") -> "GitHub repo for ${ws.name}: ${_state.value.connectedGithubRepo.ifBlank { "(not connected)" }}\nCurrent URL: ${_state.value.currentBrowserUrl}"
            q.contains("error") || q.contains("সমস্যা") -> "I checked recent workspace state. If an error exists, see recent audit/events below:\n$context"
            q.isBlank() -> "I received your attachments. Live context:\n$context"
            else -> "Main Brain (${ws.name}) received: \"$text\"\n\n$context\n\nTip: configure an LLM key in Settings for richer answers, or use action commands like 'sync sheets', 'generate poster', 'send due reminder'."
        }
    }

    private fun fallbackBrain(text: String): String = "I couldn't analyze the image with Vision right now. Your request: $text"

    private fun importAttachment(uri: Uri): ChatAttachment? {
        return try {
            val cr = context.contentResolver
            var name = "attachment"
            var size = 0L
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (c.moveToFirst()) {
                    if (nameIdx >= 0) name = c.getString(nameIdx) ?: name
                    if (sizeIdx >= 0) size = c.getLong(sizeIdx)
                }
            }
            val mime = cr.getType(uri) ?: guessMime(name)
            val dir = File(context.filesDir, "chat_attachments").apply { mkdirs() }
            val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifBlank { "attachment" }
            val out = File(dir, "${System.currentTimeMillis()}_$safe")
            cr.openInputStream(uri)?.use { input -> out.outputStream().use { output -> input.copyTo(output) } } ?: return null
            ChatAttachment(name = name, uri = uri.toString(), mime = mime, size = if (size > 0) size else out.length(), localPath = out.absolutePath)
        } catch (_: Exception) {
            null
        }
    }

    private fun readTextAttachments(atts: List<ChatAttachment>): String {
        val allowed = listOf("text/", "json", "csv", "xml", "pdf")
        return atts.filter { a -> allowed.any { a.mime.contains(it, true) } || a.name.endsWith(".txt", true) || a.name.endsWith(".md", true) || a.name.endsWith(".csv", true) || a.name.endsWith(".json", true) }
            .take(3)
            .joinToString("\n\n") { a ->
                val content = runCatching {
                    val file = File(a.localPath)
                    if (a.mime.contains("pdf", true) || a.name.endsWith(".pdf", true)) {
                        "[PDF file: ${a.name}, ${a.size} bytes. Text extraction not available on-device; filename/path provided.]"
                    } else {
                        file.readText().take(3000)
                    }
                }.getOrElse { "[Could not read ${a.name}]" }
                "### ${a.name} (${a.mime})\n$content"
            }
    }

    private fun guessMime(name: String): String = when {
        name.endsWith(".png", true) -> "image/png"
        name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) -> "image/jpeg"
        name.endsWith(".pdf", true) -> "application/pdf"
        name.endsWith(".csv", true) -> "text/csv"
        name.endsWith(".json", true) -> "application/json"
        name.endsWith(".txt", true) -> "text/plain"
        name.endsWith(".md", true) -> "text/markdown"
        else -> "application/octet-stream"
    }

    private fun attachmentsToJson(atts: List<ChatAttachment>): String {
        val arr = JSONArray()
        atts.forEach { a ->
            arr.put(JSONObject().apply {
                put("name", a.name); put("uri", a.uri); put("mime", a.mime); put("size", a.size); put("path", a.localPath)
            })
        }
        return arr.toString()
    }

    companion object {
        fun parseAttachments(json: String): List<ChatAttachment> {
            return runCatching {
                val arr = JSONArray(json)
                (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    ChatAttachment(
                        name = o.optString("name"),
                        uri = o.optString("uri"),
                        mime = o.optString("mime"),
                        size = o.optLong("size"),
                        localPath = o.optString("path")
                    )
                }
            }.getOrDefault(emptyList())
        }
    }
}
