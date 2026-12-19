package com.royenterprise.aibusiness.ui.browser

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.royenterprise.aibusiness.data.local.db.dao.AuditLogDao
import com.royenterprise.aibusiness.data.local.db.dao.DueCustomerDao
import com.royenterprise.aibusiness.data.local.db.dao.MainBrainDao
import com.royenterprise.aibusiness.data.local.db.dao.ProductItemDao
import com.royenterprise.aibusiness.data.local.db.dao.ScheduledPostDao
import com.royenterprise.aibusiness.data.local.db.entity.MainBrainEventEntity
import com.royenterprise.aibusiness.data.local.db.entity.SubBrainStatusEntity
import com.royenterprise.aibusiness.data.local.db.entity.WorkspaceEntity
import com.royenterprise.aibusiness.data.remote.GoogleSheetsService
import com.royenterprise.aibusiness.data.repository.WorkspaceRepository
import com.royenterprise.aibusiness.domain.usecase.MainBrainOrchestrator
import com.royenterprise.aibusiness.security.ApiKeyVault
import com.royenterprise.aibusiness.security.AiProviderRouter
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

data class BrowserTab(val id: String, val label: String, val homeUrl: String)

data class BrowserChatMessage(val role: String, val text: String)

data class TerminalLine(val text: String, val type: String = "out") // in/out/error

data class BrowserUiState(
    val workspaces: List<WorkspaceEntity> = emptyList(),
    val activeWorkspace: WorkspaceEntity? = null,
    val tabs: List<BrowserTab> = defaultTabs(),
    val activeTabId: String = "instagram",
    val currentUrl: String = "https://www.instagram.com/",
    val urlInput: String = "https://www.instagram.com/",
    val pageTitle: String = "",
    val pageProgress: Int = 0,
    val brainInput: String = "",
    val brainThinking: Boolean = false,
    val brainMessages: List<BrowserChatMessage> = listOf(
        BrowserChatMessage("brain", "Main Brain ready. Command me in Bangla/English.")
    ),
    val subBrainStatuses: List<SubBrainStatusEntity> = emptyList(),
    val brainHistory: List<MainBrainEventEntity> = emptyList(),
    val showSettings: Boolean = false,
    val showBrainSheet: Boolean = false,
    val showTerminal: Boolean = false,
    val showTabsMenu: Boolean = false,
    val terminalInput: String = "",
    val terminalLines: List<TerminalLine> = listOf(TerminalLine("AI Browser Terminal. Type `help`.", "out")),
    val terminalHistory: List<String> = emptyList(),
    val bridgeUrl: String = "",
    val providerSummaries: Map<String, String> = emptyMap(),
    val statusMessage: String = "",
    val terminalPendingJs: String? = null,
    val terminalRequestWaReload: Boolean = false,
    val pendingOpenUrl: String? = null,
    val detectedGithubRepo: String = "",
    val connectedGithubRepo: String = ""
)

fun defaultTabs() = listOf(
    BrowserTab("instagram", "Instagram", "https://www.instagram.com/"),
    BrowserTab("facebook", "Facebook", "https://www.facebook.com/"),
    BrowserTab("whatsapp", "WhatsApp", "https://web.whatsapp.com/"),
    BrowserTab("youtube", "YouTube", "https://www.youtube.com/"),
    BrowserTab("sheet", "Sheets", "https://docs.google.com/spreadsheets/"),
    BrowserTab("github", "GitHub", "https://github.com/")
)

@HiltViewModel
class BrowserViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val workspaceRepository: WorkspaceRepository,
    private val mainBrainDao: MainBrainDao,
    private val mainBrainOrchestrator: MainBrainOrchestrator,
    private val aiProviderRouter: AiProviderRouter,
    private val vault: ApiKeyVault,
    private val auditLogDao: AuditLogDao,
    private val dueCustomerDao: DueCustomerDao,
    private val productItemDao: ProductItemDao,
    private val scheduledPostDao: ScheduledPostDao,
    private val sheetsService: GoogleSheetsService
) : ViewModel() {

    private val _state = MutableStateFlow(BrowserUiState())
    val state: StateFlow<BrowserUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch { workspaceRepository.ensureActiveWorkspace() }
        observe()
        refreshVault()
    }

    private fun observe() {
        viewModelScope.launch {
            workspaceRepository.observeAll().collect { list -> _state.update { it.copy(workspaces = list) } }
        }
        viewModelScope.launch {
            workspaceRepository.observeActive().collectLatest { ws ->
                val repo = if (ws == null) "" else context.getSharedPreferences("workspace_session", Context.MODE_PRIVATE).getString("github_repo_${ws.id}", "").orEmpty()
                _state.update {
                    it.copy(
                        activeWorkspace = ws,
                        connectedGithubRepo = repo,
                        brainMessages = listOf(BrowserChatMessage("brain", "Main Brain active for ${ws?.name ?: "no workspace"}. Browser session is workspace-isolated.")),
                        statusMessage = ws?.let { w -> "Active workspace: ${w.name}" } ?: "No workspace selected"
                    )
                }
            }
        }
        val activeIdFlow = workspaceRepository.observeActive().map { it?.id ?: -1L }.distinctUntilChanged()
        viewModelScope.launch {
            activeIdFlow.flatMapLatest { id -> if (id <= 0L) flowOf(emptyList()) else mainBrainDao.observeSubBrainStatuses(id) }
                .collect { statuses -> _state.update { it.copy(subBrainStatuses = statuses) } }
        }
        viewModelScope.launch {
            activeIdFlow.flatMapLatest { id -> if (id <= 0L) flowOf(emptyList()) else mainBrainDao.observeEvents(id, 30) }
                .collect { events -> _state.update { it.copy(brainHistory = events) } }
        }
    }

    fun refreshVault() { _state.update { it.copy(providerSummaries = vault.exportMaskedSummary()) } }

    fun switchWorkspace(id: Long) {
        context.getSharedPreferences("workspace_session", Context.MODE_PRIVATE).edit().putLong("active_workspace_id", id).apply()
        viewModelScope.launch { workspaceRepository.setActive(id) }
    }

    fun selectTab(tabId: String) {
        val tab = _state.value.tabs.firstOrNull { it.id == tabId } ?: return
        _state.update { it.copy(activeTabId = tabId, currentUrl = tab.homeUrl, urlInput = tab.homeUrl, detectedGithubRepo = detectGithubRepo(tab.homeUrl), showTabsMenu = false) }
    }

    fun addCustomTab(url: String) {
        val clean = normalizeUrlOrSearch(url)
        val label = when {
            clean.contains("github.com") -> "GitHub"
            clean.contains("google.com/search") -> "Search"
            else -> "Custom"
        }
        val tab = BrowserTab(id = "custom_${System.currentTimeMillis()}", label = label, homeUrl = clean)
        _state.update { it.copy(tabs = it.tabs + tab, activeTabId = tab.id, currentUrl = clean, urlInput = clean, detectedGithubRepo = detectGithubRepo(clean), showTabsMenu = false) }
    }

    fun openUrlOrSearch(input: String) {
        val clean = normalizeUrlOrSearch(input)
        _state.update { it.copy(currentUrl = clean, urlInput = clean, pendingOpenUrl = clean, detectedGithubRepo = detectGithubRepo(clean)) }
    }

    fun consumePendingOpenUrl() { _state.update { it.copy(pendingOpenUrl = null) } }

    fun updateUrl(url: String) { _state.update { it.copy(currentUrl = url, urlInput = url, detectedGithubRepo = detectGithubRepo(url)) } }
    fun setUrlInput(v: String) { _state.update { it.copy(urlInput = v) } }
    fun toggleTabsMenu(show: Boolean) { _state.update { it.copy(showTabsMenu = show) } }
    fun updateTitle(title: String) { _state.update { it.copy(pageTitle = title) } }
    fun updateProgress(progress: Int) { _state.update { it.copy(pageProgress = progress) } }

    fun setBrainInput(v: String) { _state.update { it.copy(brainInput = v) } }
    fun toggleSettings(show: Boolean) { _state.update { it.copy(showSettings = show) } }
    fun toggleBrainSheet(show: Boolean) { _state.update { it.copy(showBrainSheet = show) } }

    fun sendBrainCommand(pageContext: String = "") {
        val text = _state.value.brainInput.trim()
        if (text.isBlank()) return
        _state.update { it.copy(brainInput = "", brainThinking = true, brainMessages = it.brainMessages + BrowserChatMessage("user", text)) }
        viewModelScope.launch {
            val enriched = if (pageContext.isBlank()) text else "$text\n\n[Browser context]\n${pageContext.take(3000)}"
            val reply = runCatching { mainBrainOrchestrator.handleCommand(enriched) }
                .getOrElse { MainBrainOrchestrator.BrainReply("Main Brain", "Error: ${it.message}") }
            val msg = buildString {
                appendLine("[${reply.title}]")
                if (reply.delegatedTo.isNotEmpty()) appendLine("Delegated: ${reply.delegatedTo.joinToString()}")
                appendLine()
                append(reply.message)
                if (reply.actionsSuggested.isNotEmpty()) append("\n\nActions: ${reply.actionsSuggested.joinToString(" • ")}")
            }.trim()
            _state.update { it.copy(brainThinking = false, brainMessages = it.brainMessages + BrowserChatMessage("brain", msg)) }
        }
    }

    fun analyzePageScreenshot(bitmap: Bitmap, pageContext: String) {
        val ws = _state.value.activeWorkspace ?: return
        viewModelScope.launch {
            _state.update { it.copy(brainThinking = true, statusMessage = "Analyzing browser screen...") }
            val bytes = ByteArrayOutputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out); out.toByteArray() }
            val prompt = "Analyze this browser screenshot for workspace ${ws.name}.\n${ws.brainPromptBlock()}\nBrowser context:\n$pageContext\n\nGive practical insights, next actions, and whether this relates to dues/product posting/social growth/analytics."
            val result = aiProviderRouter.analyzeImage(bytes, prompt, mimeType = "image/jpeg")
            val text = when (result) {
                is AiProviderRouter.AiResult.Success -> result.data
                is AiProviderRouter.AiResult.Error -> "Analysis failed: ${result.message}"
            }
            _state.update { it.copy(brainThinking = false, statusMessage = "Analysis ready", brainMessages = it.brainMessages + BrowserChatMessage("brain", "[Vision Analysis]\n$text")) }
        }
    }

    fun toggleTerminal(show: Boolean) { _state.update { it.copy(showTerminal = show) } }

    fun connectDetectedGithubRepo() {
        val repo = _state.value.detectedGithubRepo
        if (repo.isBlank()) return
        val ws = _state.value.activeWorkspace ?: return
        context.getSharedPreferences("workspace_session", Context.MODE_PRIVATE)
            .edit().putString("github_repo_${ws.id}", repo).apply()
        _state.update { it.copy(connectedGithubRepo = repo, statusMessage = "Connected GitHub repo: $repo") }
        appendTerminalLine("Connected GitHub repo to ${ws.name}: $repo", "out")
    }

    fun loadConnectedGithubRepo() {
        val ws = _state.value.activeWorkspace ?: return
        val repo = context.getSharedPreferences("workspace_session", Context.MODE_PRIVATE).getString("github_repo_${ws.id}", "").orEmpty()
        _state.update { it.copy(connectedGithubRepo = repo) }
    }

    private fun normalizeUrlOrSearch(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isBlank()) return "https://www.google.com/"
        val looksLikeUrl = trimmed.startsWith("http://") || trimmed.startsWith("https://") ||
            (trimmed.contains(".") && !trimmed.contains(" "))
        return if (looksLikeUrl) {
            if (trimmed.startsWith("http")) trimmed else "https://$trimmed"
        } else {
            "https://www.google.com/search?q=" + Uri.encode(trimmed)
        }
    }

    private fun detectGithubRepo(url: String): String {
        val m = Regex("""https?://github\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)""").find(url) ?: return ""
        val owner = m.groupValues[1]
        val repo = m.groupValues[2].removeSuffix(".git")
        if (owner.equals("search", true) || owner.equals("settings", true)) return ""
        return "$owner/$repo"
    }
    fun setTerminalInput(v: String) { _state.update { it.copy(terminalInput = v) } }
    fun setBridgeUrl(v: String) { _state.update { it.copy(bridgeUrl = v) } }
    fun clearTerminal() { _state.update { it.copy(terminalLines = listOf(TerminalLine("Terminal cleared.", "out"))) } }
    fun consumeTerminalJs() { _state.update { it.copy(terminalPendingJs = null) } }
    fun consumeWaReload() { _state.update { it.copy(terminalRequestWaReload = false) } }
    fun appendTerminalLine(text: String, type: String = "out") { _state.update { it.copy(terminalLines = (it.terminalLines + TerminalLine(text, type)).takeLast(200)) } }

    fun runTerminalCommand(raw: String? = null) {
        val cmd = (raw ?: _state.value.terminalInput).trim()
        if (cmd.isBlank()) return
        _state.update { it.copy(terminalInput = "", terminalHistory = (it.terminalHistory + cmd).takeLast(50), terminalLines = (it.terminalLines + TerminalLine("$ $cmd", "in")).takeLast(200)) }
        viewModelScope.launch {
            val ws = _state.value.activeWorkspace
            val out = try {
                when {
                    cmd.equals("help", true) -> "Commands: help | brain <prompt> | github connect <owner/repo|url> | github status | open <url or search> | sync sheets | sync catalog | status | logs [n] | wa status | wa reload | js <code> | bridge <url> | bridge exec <cmd>"
                    cmd.startsWith("brain ", true) -> {
                        val prompt = cmd.removePrefix("brain ").trim()
                        val r = mainBrainOrchestrator.handleCommand(prompt)
                        "[${r.title}] delegated=${r.delegatedTo.joinToString()} \n${r.message}"
                    }
                    cmd.startsWith("github connect ", true) -> {
                        val arg = cmd.removePrefix("github connect ").trim()
                        val repo = detectGithubRepo(arg).ifBlank { arg.removePrefix("https://github.com/").trim().trim('/') }
                        if (ws == null) "Error: no active workspace"
                        else if (repo.isBlank() || !repo.contains("/")) "Error: use github connect owner/repo"
                        else {
                            context.getSharedPreferences("workspace_session", Context.MODE_PRIVATE).edit().putString("github_repo_${ws.id}", repo).apply()
                            _state.update { it.copy(connectedGithubRepo = repo, detectedGithubRepo = repo) }
                            "Connected GitHub repo to ${ws.name}: $repo"
                        }
                    }
                    cmd.equals("github status", true) -> {
                        val repo = _state.value.connectedGithubRepo
                        if (repo.isBlank()) "No GitHub repo connected for ${ws?.name ?: "workspace"}." else "Connected GitHub repo (${ws?.name}): $repo"
                    }
                    cmd.startsWith("open ", true) -> {
                        val target = cmd.removePrefix("open ").trim()
                        val url = normalizeUrlOrSearch(target)
                        _state.update { it.copy(pendingOpenUrl = url, currentUrl = url, urlInput = url, detectedGithubRepo = detectGithubRepo(url)) }
                        "Opening: $url"
                    }
                    cmd.equals("status", true) -> {
                        val wsName = ws?.name ?: "none"
                        val pending = ws?.let { scheduledPostDao.observePending(it.id).first().size } ?: 0
                        val brains = if (ws == null) "no workspace" else mainBrainDao.observeSubBrainStatuses(ws.id).first().joinToString { "${it.subBrainName.substringBefore(" Sub")}=${it.status}" }.ifBlank { "no sub-brain runs yet" }
                        "workspace=$wsName\nurl=${_state.value.currentUrl}\ngithub=${_state.value.connectedGithubRepo.ifBlank { "(none)" }}\npendingQueue=$pending\nsubBrains=$brains\napiKeys=${vault.exportMaskedSummary().entries.joinToString { "${it.key}=${it.value}" }}"
                    }
                    cmd.equals("sync sheets", true) -> syncSheets(ws)
                    cmd.equals("sync catalog", true) -> syncCatalog(ws)
                    cmd.equals("wa status", true) -> "WhatsApp tab is browser-managed. Open WhatsApp tab and use wa reload if needed. Bridge=${_state.value.bridgeUrl.ifBlank { "(not set)" }}"
                    cmd.equals("wa reload", true) -> { _state.update { it.copy(terminalRequestWaReload = true) }; "Requested WhatsApp/browser reload." }
                    cmd.startsWith("js ", true) -> {
                        val js = cmd.removePrefix("js ").trim()
                        _state.update { it.copy(terminalPendingJs = js) }
                        "JS dispatched to active browser tab (user-approved terminal action)."
                    }
                    cmd.startsWith("logs", true) -> {
                        val n = cmd.removePrefix("logs").trim().toIntOrNull() ?: 20
                        val logs = if (ws == null) emptyList() else auditLogDao.observeRecent(ws.id, n).first()
                        if (logs.isEmpty()) "No logs for active workspace." else logs.joinToString("\n") { "${SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(it.createdAt))} [${it.type}] ${it.status} ${maskSecrets(it.message)}" }
                    }
                    cmd.startsWith("bridge ", true) -> {
                        val arg = cmd.removePrefix("bridge ").trim()
                        if (arg.startsWith("exec ")) {
                            val execCmd = arg.removePrefix("exec ").trim()
                            withContext(Dispatchers.IO) { execBridge(execCmd) }
                        } else {
                            _state.update { it.copy(bridgeUrl = arg) }
                            "Bridge URL saved for terminal session: ${maskSecrets(arg)}"
                        }
                    }
                    else -> "Unknown command. Type `help`."
                }
            } catch (e: Exception) {
                "Error: ${maskSecrets(e.message ?: e.toString())}"
            }
            appendTerminalLine(maskSecrets(out), if (out.startsWith("Error:") || out.startsWith("Unknown")) "error" else "out")
        }
    }

    private suspend fun syncSheets(ws: WorkspaceEntity?): String {
        if (ws == null) return "Error: no active workspace"
        val config = ws.toSheetConfig()
        if (config.sheetId.isBlank() && config.appsScriptWebhookUrl.isBlank()) return "Error: Sheet ID/webhook not configured for ${ws.name}"
        return when (val result = sheetsService.fetchDueCustomers(config, ws.id)) {
            is GoogleSheetsService.SheetResult.Success -> {
                val existing = dueCustomerDao.getByWorkspace(ws.id).associateBy { "${it.customerName}|${it.phone}" }
                val merged = result.data.map { incoming ->
                    val old = existing["${incoming.customerName}|${incoming.phone}"]
                    if (old != null) incoming.copy(id = old.id, matchedContactId = old.matchedContactId, matchedContactName = old.matchedContactName, matchedPhone = old.matchedPhone) else incoming
                }
                dueCustomerDao.upsertAll(merged)
                "Synced ${merged.size} due rows for ${ws.name}."
            }
            is GoogleSheetsService.SheetResult.Error -> "Error: ${result.message}"
        }
    }

    private suspend fun syncCatalog(ws: WorkspaceEntity?): String {
        if (ws == null) return "Error: no active workspace"
        val config = ws.toSheetConfig()
        if (config.sheetId.isBlank() && config.appsScriptWebhookUrl.isBlank()) return "Error: Sheet ID/webhook not configured for ${ws.name}"
        return when (val result = sheetsService.fetchProducts(config, ws.id)) {
            is GoogleSheetsService.SheetResult.Success -> {
                val existing = productItemDao.getByWorkspace(ws.id).associateBy { "${it.productName}|${it.productId}" }
                val merged = result.data.map { incoming ->
                    val old = existing["${incoming.productName}|${incoming.productId}"]
                    if (old != null) incoming.copy(id = old.id, lastGeneratedAssetPath = old.lastGeneratedAssetPath, lastGeneratedCaption = old.lastGeneratedCaption) else incoming
                }
                productItemDao.upsertAll(merged)
                "Synced ${merged.size} catalog products for ${ws.name}."
            }
            is GoogleSheetsService.SheetResult.Error -> "Error: ${result.message}"
        }
    }

    private fun execBridge(command: String): String {
        val url = _state.value.bridgeUrl.trim()
        if (url.isBlank()) return "Error: bridge URL not configured. Use `bridge http://host:port/exec`"
        val conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection)
        return try {
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json")
            conn.doOutput = true
            conn.connectTimeout = 10000
            conn.readTimeout = 20000
            val body = """{"command":${jsonString(command)},"workspace":"${_state.value.activeWorkspace?.name ?: ""}"}"""
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val text = stream.bufferedReader().readText().take(4000)
            "Bridge $code: ${maskSecrets(text)}"
        } finally {
            conn.disconnect()
        }
    }

    private fun jsonString(s: String): String = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    private fun WorkspaceEntity.toSheetConfig() = GoogleSheetsService.SheetConfig(
        sheetId = googleSheetId.ifBlank { extractSheetId(googleSheetUrl) },
        dueLedgerTab = dueLedgerTab,
        productCatalogTab = productCatalogTab,
        accessToken = googleAccessToken,
        appsScriptWebhookUrl = appsScriptWebhookUrl
    )

    private fun extractSheetId(url: String): String {
        val marker = "/spreadsheets/d/"
        if (!url.contains(marker)) return url.trim()
        return url.substringAfter(marker).substringBefore("/").trim()
    }

    private fun maskSecrets(text: String): String {
        return text
            .replace(Regex("""(?i)(api[_-]?key|token|authorization|secret)\s*[:=]\s*[^\s,"]+"""), "${'$'}1=[REDACTED]")
            .replace(Regex("""Bearer\s+[A-Za-z0-9._\-]+"""), "Bearer [REDACTED]")
            .replace(Regex("""AIza[0-9A-Za-z\-_]{10,}"""), "[REDACTED_KEY]")
    }
}