package com.royenterprise.aibusiness.ui.screens.social

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.royenterprise.aibusiness.data.local.db.dao.AuditLogDao
import com.royenterprise.aibusiness.data.local.db.dao.ConnectedAccountDao
import com.royenterprise.aibusiness.data.local.db.dao.ScheduledPostDao
import com.royenterprise.aibusiness.data.local.db.entity.AuditLogEntity
import com.royenterprise.aibusiness.data.local.db.entity.ConnectedAccountEntity
import com.royenterprise.aibusiness.data.local.db.entity.ScheduledPostEntity
import com.royenterprise.aibusiness.data.local.db.entity.WorkspaceEntity
import com.royenterprise.aibusiness.data.repository.WorkspaceRepository
import com.royenterprise.aibusiness.integrations.whatsapp.WhatsAppSessionManager
import com.royenterprise.aibusiness.security.AiProviderRouter
import com.royenterprise.aibusiness.workers.WorkerScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SocialUiState(
    val workspace: WorkspaceEntity? = null,
    val posts: List<ScheduledPostEntity> = emptyList(),
    val connectedAccounts: List<ConnectedAccountEntity> = emptyList(),
    val isLoading: Boolean = false,
    val message: String = "",
    val analysisResult: String = "",
    val whatsappState: WhatsAppSessionManager.WhatsAppSessionUiState = WhatsAppSessionManager.WhatsAppSessionUiState()
)

@HiltViewModel
class SocialViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val workspaceRepository: WorkspaceRepository,
    private val scheduledPostDao: ScheduledPostDao,
    private val connectedAccountDao: ConnectedAccountDao,
    private val auditLogDao: AuditLogDao,
    private val aiProviderRouter: AiProviderRouter,
    val whatsAppSessionManager: WhatsAppSessionManager
) : ViewModel() {

    private val _state = MutableStateFlow(SocialUiState())
    val state: StateFlow<SocialUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            whatsAppSessionManager.state.collect { wa ->
                _state.update { it.copy(whatsappState = wa) }
            }
        }
        viewModelScope.launch {
            workspaceRepository.observeActive().collectLatest { ws ->
                _state.update { it.copy(workspace = ws) }
                if (ws != null) {
                    whatsAppSessionManager.configureForWorkspace(ws)
                    observePosts(ws.id)
                    observeAccounts(ws.id)
                }
            }
        }
    }

    private fun observeAccounts(workspaceId: Long) {
        viewModelScope.launch {
            connectedAccountDao.observeByWorkspace(workspaceId).collect { accounts ->
                _state.update { it.copy(connectedAccounts = accounts) }
            }
        }
    }

    private fun observePosts(workspaceId: Long) {
        viewModelScope.launch {
            scheduledPostDao.observeByWorkspace(workspaceId).collect { posts ->
                _state.update { it.copy(posts = posts) }
            }
        }
    }

    fun approvePost(post: ScheduledPostEntity) {
        viewModelScope.launch {
            scheduledPostDao.update(
                post.copy(
                    status = "SCHEDULED",
                    pipelineStage = "SCHEDULED",
                    approvalRequired = false,
                    updatedAt = System.currentTimeMillis()
                )
            )
            _state.update { it.copy(message = "Post approved/scheduled: ${post.title}") }
        }
    }

    fun markPosted(post: ScheduledPostEntity) {
        viewModelScope.launch {
            scheduledPostDao.update(post.copy(status = "POSTED", pipelineStage = "POSTED", updatedAt = System.currentTimeMillis()))
            auditLogDao.insert(AuditLogEntity(workspaceId = post.workspaceId, type = "POST_PUBLISHED", message = "Marked posted: ${post.title} (${post.platform})", status = "SUCCESS"))
            _state.update { it.copy(message = "Marked as posted.") }
        }
    }

    fun deletePost(post: ScheduledPostEntity) {
        viewModelScope.launch { scheduledPostDao.delete(post) }
    }

    fun scheduleDaily(hour: Int, minute: Int) {
        val ws = _state.value.workspace ?: return
        viewModelScope.launch {
            workspaceRepository.save(ws.copy(dailyReminderHour = hour, dailyReminderMinute = minute))
            WorkerScheduler.scheduleDailyBriefing(context, hour, minute)
            _state.update { it.copy(message = "Daily scheduler set for %02d:%02d".format(hour, minute)) }
        }
    }

    fun runNow() {
        WorkerScheduler.runNow(context)
        _state.update { it.copy(message = "Daily scheduler triggered now.") }
    }

    fun analyzeScreenshot(uri: Uri, platform: String) {
        val ws = _state.value.workspace ?: return
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, message = "Analyzing $platform screenshot...") }
            val bytes = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            if (bytes == null) {
                _state.update { it.copy(isLoading = false, message = "Could not read selected image.") }
                return@launch
            }
            val prompt = """
                Analyze this $platform analytics/performance screenshot for workspace ${ws.name}.
                ${ws.brainPromptBlock()}
                Provide:
                1) Key metrics summary
                2) What is working
                3) What is underperforming
                4) Viral hooks/formats and content patterns to replicate (ethical, brand-safe)
                5) Competitor/trend angle suggestions for this business
                6) 5 actionable recommendations for a local business in Bangladesh
                7) Best posting time/content ideas for next 7 days
                Keep it practical and concise. Do not invent metrics that are not visible.
            """.trimIndent()
            when (val result = aiProviderRouter.analyzeImage(bytes, prompt, mimeType = "image/jpeg")) {
                is AiProviderRouter.AiResult.Success -> {
                    auditLogDao.insert(AuditLogEntity(workspaceId = ws.id, type = "SCREEN_ANALYSIS", message = "Analyzed $platform screenshot", status = "SUCCESS", provider = result.provider.name))
                    _state.update { it.copy(isLoading = false, analysisResult = result.data, message = "Analysis complete.") }
                }
                is AiProviderRouter.AiResult.Error -> _state.update { it.copy(isLoading = false, message = result.message) }
            }
        }
    }

    fun setWhatsAppMode(mode: WhatsAppSessionManager.SessionMode) {
        whatsAppSessionManager.setMode(mode)
    }

    fun setBridgeUrl(url: String) {
        whatsAppSessionManager.setBridgeUrl(url)
        val ws = _state.value.workspace ?: return
        viewModelScope.launch {
            workspaceRepository.save(ws.copy(whatsappBridgeUrl = url, whatsappSessionMode = "BRIDGE"))
        }
    }

    fun saveConnectedAccount(existingId: Long?, platform: String, label: String, accountId: String, tokenOrNote: String, sessionMode: String) {
        val ws = _state.value.workspace ?: return
        if (label.isBlank()) {
            _state.update { it.copy(message = "Account label is required.") }
            return
        }
        viewModelScope.launch {
            connectedAccountDao.upsert(
                ConnectedAccountEntity(
                    id = existingId ?: 0,
                    workspaceId = ws.id,
                    platform = platform,
                    accountLabel = label.trim(),
                    accountIdOrHandle = accountId.trim(),
                    pageIdOrChannelId = accountId.trim(),
                    accessToken = tokenOrNote.trim(),
                    sessionMode = sessionMode,
                    status = when {
                        tokenOrNote.isNotBlank() -> "TOKEN_SAVED"
                        sessionMode == "WEBVIEW" || sessionMode == "OAUTH" -> "NEEDS_LOGIN"
                        else -> "NEEDS_LOGIN"
                    },
                    notes = "Saved for ${ws.name}",
                    updatedAt = System.currentTimeMillis()
                )
            )
            _state.update { it.copy(message = "$platform account saved for ${ws.name}.") }
        }
    }

    fun markAccountConnected(account: ConnectedAccountEntity) {
        viewModelScope.launch { connectedAccountDao.upsert(account.copy(status = "CONNECTED", updatedAt = System.currentTimeMillis())) }
    }

    fun markAccountActive(account: ConnectedAccountEntity) {
        viewModelScope.launch {
            // Mark selected account as ACTIVE; keep others as-is (simple per-account status).
            connectedAccountDao.upsert(account.copy(status = "ACTIVE", updatedAt = System.currentTimeMillis()))
            _state.update { it.copy(message = "Active account set: ${account.accountLabel}") }
        }
    }

    fun markAccountNeedsLogin(account: ConnectedAccountEntity) {
        viewModelScope.launch { connectedAccountDao.upsert(account.copy(status = "NEEDS_LOGIN", updatedAt = System.currentTimeMillis())) }
    }

    fun deleteAccount(account: ConnectedAccountEntity) {
        viewModelScope.launch { connectedAccountDao.delete(account) }
    }

    fun testAccount(account: ConnectedAccountEntity) {
        val msg = when {
            account.accessToken.isNotBlank() -> "Token/session note present for ${account.accountLabel}. Manual/API verification still required for live publishing."
            account.sessionMode == "OAUTH" || account.sessionMode == "WEBVIEW" -> "${account.accountLabel} needs interactive login. Use Open Login."
            else -> "${account.accountLabel} has no token. Add token or login."
        }
        _state.update { it.copy(message = msg) }
    }
}
