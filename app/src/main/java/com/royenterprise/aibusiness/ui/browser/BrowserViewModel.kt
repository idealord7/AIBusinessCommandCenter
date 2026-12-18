package com.royenterprise.aibusiness.ui.browser

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.royenterprise.aibusiness.data.local.db.dao.MainBrainDao
import com.royenterprise.aibusiness.data.local.db.entity.MainBrainEventEntity
import com.royenterprise.aibusiness.data.local.db.entity.SubBrainStatusEntity
import com.royenterprise.aibusiness.data.local.db.entity.WorkspaceEntity
import com.royenterprise.aibusiness.data.repository.WorkspaceRepository
import com.royenterprise.aibusiness.domain.usecase.MainBrainOrchestrator
import com.royenterprise.aibusiness.security.ApiKeyVault
import com.royenterprise.aibusiness.security.AiProviderRouter
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import javax.inject.Inject

data class BrowserTab(val id: String, val label: String, val homeUrl: String)

data class BrowserChatMessage(val role: String, val text: String)

data class BrowserUiState(
    val workspaces: List<WorkspaceEntity> = emptyList(),
    val activeWorkspace: WorkspaceEntity? = null,
    val tabs: List<BrowserTab> = defaultTabs(),
    val activeTabId: String = "instagram",
    val currentUrl: String = "https://www.instagram.com/",
    val pageTitle: String = "",
    val pageProgress: Int = 0,
    val brainInput: String = "",
    val brainThinking: Boolean = false,
    val brainMessages: List<BrowserChatMessage> = listOf(
        BrowserChatMessage("brain", "Main Brain ready. আমি browser-এর উপরে command নেব। আপনি শুধু আমাকে বলুন।")
    ),
    val subBrainStatuses: List<SubBrainStatusEntity> = emptyList(),
    val brainHistory: List<MainBrainEventEntity> = emptyList(),
    val showSettings: Boolean = false,
    val showBrainSheet: Boolean = true,
    val providerSummaries: Map<String, String> = emptyMap(),
    val statusMessage: String = ""
)

fun defaultTabs() = listOf(
    BrowserTab("instagram", "Instagram", "https://www.instagram.com/"),
    BrowserTab("facebook", "Facebook", "https://www.facebook.com/"),
    BrowserTab("whatsapp", "WhatsApp", "https://web.whatsapp.com/"),
    BrowserTab("youtube", "YouTube", "https://www.youtube.com/"),
    BrowserTab("sheet", "Sheet", "https://docs.google.com/spreadsheets/")
)

@HiltViewModel
class BrowserViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val workspaceRepository: WorkspaceRepository,
    private val mainBrainDao: MainBrainDao,
    private val mainBrainOrchestrator: MainBrainOrchestrator,
    private val aiProviderRouter: AiProviderRouter,
    private val vault: ApiKeyVault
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
                _state.update {
                    it.copy(
                        activeWorkspace = ws,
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
        _state.update { it.copy(activeTabId = tabId, currentUrl = tab.homeUrl) }
    }

    fun addCustomTab(url: String) {
        val clean = if (url.startsWith("http")) url else "https://$url"
        val tab = BrowserTab(id = "custom_${System.currentTimeMillis()}", label = "Custom", homeUrl = clean)
        _state.update { it.copy(tabs = it.tabs + tab, activeTabId = tab.id, currentUrl = clean) }
    }

    fun updateUrl(url: String) { _state.update { it.copy(currentUrl = url) } }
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
}
