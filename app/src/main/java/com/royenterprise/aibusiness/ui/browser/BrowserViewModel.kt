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
import com.royenterprise.aibusiness.data.local.db.dao.WorkspaceTabDao
import com.royenterprise.aibusiness.data.local.db.entity.MainBrainEventEntity
import com.royenterprise.aibusiness.data.local.db.entity.SubBrainStatusEntity
import com.royenterprise.aibusiness.data.local.db.entity.WorkspaceEntity
import com.royenterprise.aibusiness.data.local.db.entity.WorkspaceTabEntity
import com.royenterprise.aibusiness.data.remote.GoogleSheetsService
import com.royenterprise.aibusiness.data.repository.WorkspaceRepository
import com.royenterprise.aibusiness.domain.usecase.MainBrainOrchestrator
import com.royenterprise.aibusiness.security.ApiKeyVault
import com.royenterprise.aibusiness.security.AiProviderRouter
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

data class BrowserTab(val id: String, val label: String, val homeUrl: String, val isCustom: Boolean = false)

data class BrowserChatMessage(val role: String, val text: String)

data class TerminalLine(val text: String, val type: String = "out") // in/out/error

data class AgentPlanStep(val title: String, val detail: String = "", val status: String = "PENDING")

enum class TabAiMode { AI_ACTIVE, TAPPED_IN, PAUSED }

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
    val connectedGithubRepo: String = "",
    val agentRunning: Boolean = false,
    val agentPaused: Boolean = false,
    val agentStep: String = "Idle",
    val agentPlanName: String = "",
    val agentSteps: List<AgentPlanStep> = emptyList(),
    val engageSeoMode: Boolean = false,
    val tabAiModes: Map<String, TabAiMode> = emptyMap()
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
    private val workspaceTabDao: WorkspaceTabDao,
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
                val custom = if (ws == null) emptyList() else workspaceTabDao.getByWorkspace(ws.id).map { BrowserTab(it.tabId, it.label, it.homeUrl, it.isCustom) }
                val tabs = defaultTabs() + custom
                val active = tabs.firstOrNull { it.id == _state.value.activeTabId } ?: tabs.first()
                val modes = if (ws == null) emptyMap() else loadTabAiModes(ws.id, tabs)
                _state.update {
                    it.copy(
                        activeWorkspace = ws,
                        connectedGithubRepo = repo,
                        tabs = tabs,
                        activeTabId = active.id,
                        currentUrl = active.homeUrl,
                        urlInput = active.homeUrl,
                        tabAiModes = modes,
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
        _state.update { it.copy(activeTabId = tabId, currentUrl = tab.homeUrl, urlInput = tab.homeUrl, detectedGithubRepo = detectGithubRepo(tab.homeUrl), showTabsMenu = false, pendingOpenUrl = tab.homeUrl) }
    }

    fun addCustomTab(name: String, url: String, save: Boolean = true) {
        val clean = normalizeUrlOrSearch(url)
        val label = name.trim().ifBlank {
            when {
                clean.contains("github.com") -> "GitHub"
                clean.contains("google.com/search") -> "Search"
                else -> "Custom"
            }
        }
        val tab = BrowserTab(id = "custom_${System.currentTimeMillis()}", label = label, homeUrl = clean, isCustom = true)
        val wsId = _state.value.activeWorkspace?.id
        _state.update { it.copy(tabs = it.tabs + tab, activeTabId = tab.id, currentUrl = clean, urlInput = clean, detectedGithubRepo = detectGithubRepo(clean), showTabsMenu = false, pendingOpenUrl = clean, tabAiModes = it.tabAiModes + (tab.id to TabAiMode.TAPPED_IN)) }
        if (wsId != null) {
            context.getSharedPreferences("workspace_session", Context.MODE_PRIVATE).edit().putString(modeKey(wsId, tab.id), TabAiMode.TAPPED_IN.name).apply()
        }
        if (save && wsId != null) {
            viewModelScope.launch {
                workspaceTabDao.upsert(WorkspaceTabEntity(workspaceId = wsId, tabId = tab.id, label = label, homeUrl = clean, isCustom = true, sortOrder = (_state.value.tabs.size)))
            }
        }
    }

    fun deleteCustomTab(tabId: String) {
        val tab = _state.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (!tab.isCustom) return
        val wsId = _state.value.activeWorkspace?.id
        _state.update { s ->
            val remaining = s.tabs.filterNot { it.id == tabId }.ifEmpty { defaultTabs() }
            val newActive = if (s.activeTabId == tabId) remaining.first() else remaining.firstOrNull { it.id == s.activeTabId } ?: remaining.first()
            s.copy(tabs = remaining, activeTabId = newActive.id, currentUrl = newActive.homeUrl, urlInput = newActive.homeUrl, pendingOpenUrl = newActive.homeUrl, tabAiModes = s.tabAiModes - tabId)
        }
        if (wsId != null) {
            context.getSharedPreferences("workspace_session", Context.MODE_PRIVATE).edit().remove(modeKey(wsId, tabId)).apply()
            viewModelScope.launch { workspaceTabDao.deleteByTabId(wsId, tabId) }
        }
    }

    fun openUrlOrSearch(input: String) {
        val clean = normalizeUrlOrSearch(input)
        _state.update { it.copy(currentUrl = clean, urlInput = clean, pendingOpenUrl = clean, detectedGithubRepo = detectGithubRepo(clean)) }
    }

    fun consumePendingOpenUrl() { _state.update { it.copy(pendingOpenUrl = null) } }

    fun updateUrl(url: String) { _state.update { it.copy(currentUrl = url, urlInput = url, detectedGithubRepo = detectGithubRepo(url)) } }
    fun setUrlInput(v: String) { _state.update { it.copy(urlInput = v) } }
    fun toggleTabsMenu(show: Boolean) { _state.update { it.copy(showTabsMenu = show) } }

    private fun modeKey(workspaceId: Long, tabId: String) = "ai_mode_${workspaceId}_${tabId}"

    private fun loadTabAiModes(workspaceId: Long, tabs: List<BrowserTab>): Map<String, TabAiMode> {
        val prefs = context.getSharedPreferences("workspace_session", Context.MODE_PRIVATE)
        return tabs.associate { tab ->
            val raw = prefs.getString(modeKey(workspaceId, tab.id), TabAiMode.TAPPED_IN.name) ?: TabAiMode.TAPPED_IN.name
            tab.id to runCatching { TabAiMode.valueOf(raw) }.getOrDefault(TabAiMode.TAPPED_IN)
        }
    }

    fun getActiveTabAiMode(): TabAiMode = _state.value.tabAiModes[_state.value.activeTabId] ?: TabAiMode.TAPPED_IN

    fun setTabAiMode(tabId: String, mode: TabAiMode) {
        val wsId = _state.value.activeWorkspace?.id ?: return
        context.getSharedPreferences("workspace_session", Context.MODE_PRIVATE).edit().putString(modeKey(wsId, tabId), mode.name).apply()
        _state.update { it.copy(tabAiModes = it.tabAiModes + (tabId to mode)) }
        if (tabId == _state.value.activeTabId) {
            when (mode) {
                TabAiMode.AI_ACTIVE -> if (_state.value.agentRunning && _state.value.agentPaused) resumeAgent() else _state.update { s -> s.copy(agentPaused = false) }
                TabAiMode.TAPPED_IN, TabAiMode.PAUSED -> if (_state.value.agentRunning) pauseAgentForManualControl()
            }
        }
    }

    fun toggleActiveTabAiControl() {
        val tabId = _state.value.activeTabId
        val current = getActiveTabAiMode()
        val next = if (current == TabAiMode.AI_ACTIVE) TabAiMode.TAPPED_IN else TabAiMode.AI_ACTIVE
        setTabAiMode(tabId, next)
        if (next == TabAiMode.AI_ACTIVE) {
            _state.update { it.copy(statusMessage = "AI control active for this tab") }
        } else {
            _state.update { it.copy(statusMessage = "Tapped-in only (manual control)") }
        }
    }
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
                    cmd.equals("help", true) -> "Commands: help | brain <prompt> | github connect <owner/repo|url> | github status | open <url or search> | sync sheets | sync catalog | status | logs [n] | wa status | wa reload | js <code> | agent publish | agent engage | agent pause | agent resume | agent stop | bridge <url> | bridge exec <cmd>"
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
                    cmd.equals("agent publish", true) -> { startPublishAssistPlan(); "Started Publish Assist plan (workspace-scoped)." }
                    cmd.equals("agent engage", true) -> { toggleEngageSeoMode(true); startEngageSeoPlan(); "Started Engage & SEO mode (approval-safe suggestions)." }
                    cmd.equals("agent pause", true) -> { pauseAgentForManualControl(); "Agent paused. Manual control is yours." }
                    cmd.equals("agent resume", true) -> { resumeAgent(); "Agent resumed." }
                    cmd.equals("agent stop", true) -> { stopAgent(); "Agent stopped." }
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

    // ===== Agent runner (workspace-scoped) =====
    private var agentJob: Job? = null

    fun toggleEngageSeoMode(enabled: Boolean) {
        _state.update { it.copy(engageSeoMode = enabled, statusMessage = if (enabled) "Engage & SEO mode enabled" else "Engage & SEO mode disabled") }
    }

    fun startPublishAssistPlan() = startAgentPlan("Publish Assist")
    fun startEngageSeoPlan() = startAgentPlan("Engage & SEO")

    fun stopAgent() {
        agentJob?.cancel()
        agentJob = null
        val ws = _state.value.activeWorkspace
        val tabId = _state.value.activeTabId
        _state.update { it.copy(agentRunning = false, agentPaused = false, agentStep = "Idle (stopped)", statusMessage = "Agent stopped", tabAiModes = it.tabAiModes + (tabId to TabAiMode.PAUSED)) }
        if (ws != null) context.getSharedPreferences("workspace_session", Context.MODE_PRIVATE).edit().putString(modeKey(ws.id, tabId), TabAiMode.PAUSED.name).apply()
        viewModelScope.launch {
            if (ws != null) {
                mainBrainDao.upsertSubBrainStatus(SubBrainStatusEntity(ws.id, "Browser Agent Sub-Brain", "Stopped by user", System.currentTimeMillis(), "IDLE", "", "Manual stop"))
                mainBrainDao.insertEvent(MainBrainEventEntity(workspaceId = ws.id, userCommand = "agent.stop", decisionSummary = "Agent stopped", delegatedSubBrains = "Browser Agent", resultSummary = "Stopped by user", status = "OK"))
            }
        }
    }

    fun pauseAgentForManualControl() {
        val tabId = _state.value.activeTabId
        val ws = _state.value.activeWorkspace
        _state.update { it.copy(agentPaused = true, agentStep = "Paused — manual control", statusMessage = "Take control: AI paused", tabAiModes = it.tabAiModes + (tabId to TabAiMode.TAPPED_IN)) }
        if (ws != null) context.getSharedPreferences("workspace_session", Context.MODE_PRIVATE).edit().putString(modeKey(ws.id, tabId), TabAiMode.TAPPED_IN.name).apply()
        if (ws == null) return
        viewModelScope.launch {
            mainBrainDao.upsertSubBrainStatus(SubBrainStatusEntity(ws.id, "Browser Agent Sub-Brain", "Paused for manual control", System.currentTimeMillis(), "IDLE", "", "User took control"))
        }
    }

    fun resumeAgent() {
        if (!_state.value.agentRunning) return
        val tabId = _state.value.activeTabId
        val ws = _state.value.activeWorkspace
        _state.update { it.copy(agentPaused = false, agentStep = "Resuming...", statusMessage = "AI resumed", tabAiModes = it.tabAiModes + (tabId to TabAiMode.AI_ACTIVE)) }
        if (ws != null) context.getSharedPreferences("workspace_session", Context.MODE_PRIVATE).edit().putString(modeKey(ws.id, tabId), TabAiMode.AI_ACTIVE.name).apply()
    }

    fun startAgentPlan(planName: String) {
        val ws = _state.value.activeWorkspace ?: return
        if (_state.value.agentRunning) {
            _state.update { it.copy(statusMessage = "Agent already running. Stop or resume first.") }
            return
        }
        val steps = when (planName) {
            "Engage & SEO" -> listOf(
                AgentPlanStep("Check active tab & context"),
                AgentPlanStep("Scan page for engagement/SEO signals"),
                AgentPlanStep("Draft reply/SEO suggestions"),
                AgentPlanStep("Log suggestions (approval-safe)")
            )
            else -> listOf(
                AgentPlanStep("Research / extract page context"),
                AgentPlanStep("Draft title/description/tags (BYOK LLM)"),
                AgentPlanStep("Fill fields via safe JS (if possible)"),
                AgentPlanStep("Manual step: file picker/publish confirmation"),
                AgentPlanStep("Verify & log result")
            )
        }
        val activeTabId = _state.value.activeTabId
        context.getSharedPreferences("workspace_session", Context.MODE_PRIVATE).edit().putString(modeKey(ws.id, activeTabId), TabAiMode.AI_ACTIVE.name).apply()
        _state.update { it.copy(agentRunning = true, agentPaused = false, agentPlanName = planName, agentSteps = steps, agentStep = "Starting $planName...", tabAiModes = it.tabAiModes + (activeTabId to TabAiMode.AI_ACTIVE)) }
        agentJob = viewModelScope.launch {
            mainBrainDao.upsertSubBrainStatus(SubBrainStatusEntity(ws.id, "Browser Agent Sub-Brain", "Starting $planName", System.currentTimeMillis(), "RUNNING", "", "Workspace ${ws.name}"))
            try {
                for ((index, step) in steps.withIndex()) {
                    waitWhilePausedOrStop()
                    updateAgentStep(index, "RUNNING", "Working: ${step.title}")
                    when (planName) {
                        "Engage & SEO" -> runEngageSeoStep(index, step.title, ws)
                        else -> runPublishAssistStep(index, step.title, ws)
                    }
                    markAgentStep(index, "DONE")
                }
                _state.update { it.copy(agentRunning = false, agentPaused = false, agentStep = "Idle — plan complete", statusMessage = "$planName complete") }
                mainBrainDao.upsertSubBrainStatus(SubBrainStatusEntity(ws.id, "Browser Agent Sub-Brain", "$planName complete", System.currentTimeMillis(), "OK", "", "Completed"))
                mainBrainDao.insertEvent(MainBrainEventEntity(workspaceId = ws.id, userCommand = "agent.$planName", decisionSummary = "$planName completed", delegatedSubBrains = "Browser Agent", resultSummary = "Steps=${steps.size}", status = "OK"))
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _state.update { it.copy(agentRunning = false, agentPaused = false, agentStep = "Error: ${e.message}", statusMessage = "Agent error") }
                mainBrainDao.upsertSubBrainStatus(SubBrainStatusEntity(ws.id, "Browser Agent Sub-Brain", "Error", System.currentTimeMillis(), "ERROR", e.message ?: "error", "Agent failed"))
                mainBrainDao.insertEvent(MainBrainEventEntity(workspaceId = ws.id, userCommand = "agent.$planName", decisionSummary = "$planName failed", delegatedSubBrains = "Browser Agent", resultSummary = e.message ?: "error", status = "ERROR"))
            } finally {
                agentJob = null
            }
        }
    }

    private suspend fun waitWhilePausedOrStop() {
        while (_state.value.agentPaused) {
            delay(400)
        }
    }

    private fun updateAgentStep(index: Int, status: String, label: String) {
        _state.update { s ->
            val updated = s.agentSteps.toMutableList()
            if (index in updated.indices) updated[index] = updated[index].copy(status = status)
            s.copy(agentSteps = updated, agentStep = label)
        }
    }

    private fun markAgentStep(index: Int, status: String) {
        _state.update { s ->
            val updated = s.agentSteps.toMutableList()
            if (index in updated.indices) updated[index] = updated[index].copy(status = status)
            s.copy(agentSteps = updated)
        }
    }

    private suspend fun runPublishAssistStep(index: Int, title: String, ws: WorkspaceEntity) {
        when (index) {
            0 -> { // Research / extract
                appendTerminalLine("[Agent] Extracting page context for ${ws.name}...", "out")
                delay(500)
                _state.update { it.copy(terminalPendingJs = "(function(){try{return JSON.stringify({title:document.title,url:location.href,text:(document.body?document.body.innerText:'').slice(0,1500)});}catch(e){return JSON.stringify({error:String(e)});}})();") }
                delay(800)
            }
            1 -> { // Draft
                appendTerminalLine("[Agent] Drafting title/description/tags...", "out")
                val prompt = "Create a YouTube/social publish draft for workspace ${ws.name}.\nCurrent URL: ${_state.value.currentUrl}\nPage title: ${_state.value.pageTitle}\n${ws.brainPromptBlock()}\nReturn: Title, Description, Tags, and a short SEO note."
                val draft = when (val r = aiProviderRouter.generateText(prompt, systemPrompt = "You are a social media publishing assistant. Be practical and safe.")) {
                    is AiProviderRouter.AiResult.Success -> r.data
                    is AiProviderRouter.AiResult.Error -> "Draft unavailable (LLM not configured/error): ${r.message}\n\nManual draft checklist:\n- Title with main keyword\n- 2-3 line description\n- 8-12 tags\n- CTA"
                }
                appendTerminalLine("[Agent Draft]\n${draft.take(1800)}", "out")
            }
            2 -> { // Guided fill
                appendTerminalLine("[Agent] Attempting safe JS fill/scroll (no auto-publish).", "out")
                val js = """
                    (function(){
                      try{
                        const t = document.querySelector('input[name="title"], textarea[name="title"], #title-textarea, [aria-label*="title" i]');
                        if(t){ t.focus(); t.style.outline='3px solid #00A3FF'; }
                        window.scrollBy(0, 400);
                        return 'highlighted:' + (t ? 'title-field' : 'no-title-field');
                      }catch(e){return 'js-error:'+e;}
                    })();
                """.trimIndent()
                _state.update { it.copy(terminalPendingJs = js) }
                delay(700)
            }
            3 -> { // Manual step
                appendTerminalLine("[Agent] Manual step required: select file / confirm publish in browser (browser security blocks automated file-picker/publish click).", "out")
                _state.update { it.copy(agentPaused = true, agentStep = "Paused — take control for file picker/publish") }
                mainBrainDao.upsertSubBrainStatus(SubBrainStatusEntity(ws.id, "Browser Agent Sub-Brain", "Waiting for manual publish step", System.currentTimeMillis(), "RUNNING", "", "Take control / confirm publish"))
                while (_state.value.agentPaused && _state.value.agentRunning) delay(400)
            }
            4 -> { // Verify/log
                appendTerminalLine("[Agent] Verifying: reload/log current URL state.", "out")
                delay(400)
                mainBrainDao.insertEvent(MainBrainEventEntity(workspaceId = ws.id, userCommand = "agent.publish_assist", decisionSummary = "Publish assist verification", delegatedSubBrains = "Browser Agent", resultSummary = "URL=${_state.value.currentUrl} title=${_state.value.pageTitle}", status = "OK"))
            }
        }
    }

    private suspend fun runEngageSeoStep(index: Int, title: String, ws: WorkspaceEntity) {
        when (index) {
            0 -> { appendTerminalLine("[Engage&SEO] Checking active tab/context for ${ws.name}...", "out"); delay(400) }
            1 -> {
                _state.update { it.copy(terminalPendingJs = "(function(){return (document.body?document.body.innerText:'').slice(0,1200);})()") }
                delay(700)
            }
            2 -> {
                if (!ws.backgroundAutomationEnabled && !_state.value.engageSeoMode) {
                    appendTerminalLine("[Engage&SEO] Skipped: mode disabled.", "out")
                    return
                }
                val prompt = "Based on this workspace and current page, suggest 3 safe comment replies and 3 SEO improvements. No spam, respect platform rules.\nWorkspace: ${ws.name}\nURL: ${_state.value.currentUrl}\nTitle: ${_state.value.pageTitle}\n${ws.brainPromptBlock()}"
                val out = when (val r = aiProviderRouter.generateText(prompt, systemPrompt = "You are a cautious social engagement and SEO assistant.")) {
                    is AiProviderRouter.AiResult.Success -> r.data
                    is AiProviderRouter.AiResult.Error -> "LLM unavailable (${r.message}). Manual checklist: reply politely, answer question, add CTA, improve title keywords, add tags, pin helpful comment."
                }
                appendTerminalLine("[Engage&SEO Suggestions]\n${out.take(1800)}", "out")
            }
            3 -> {
                mainBrainDao.insertEvent(MainBrainEventEntity(workspaceId = ws.id, userCommand = "agent.engage_seo", decisionSummary = "Engage & SEO suggestions generated", delegatedSubBrains = "Browser Agent, Growth", resultSummary = "URL=${_state.value.currentUrl}", status = "OK"))
                appendTerminalLine("[Engage&SEO] Logged suggestions (approval-safe, no auto-post).", "out")
            }
        }
    }
}
