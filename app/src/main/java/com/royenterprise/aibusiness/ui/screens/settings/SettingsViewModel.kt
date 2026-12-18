package com.royenterprise.aibusiness.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.royenterprise.aibusiness.data.local.db.dao.AuditLogDao
import com.royenterprise.aibusiness.data.local.db.entity.AuditLogEntity
import com.royenterprise.aibusiness.data.local.db.entity.WorkspaceEntity
import com.royenterprise.aibusiness.data.repository.WorkspaceRepository
import com.royenterprise.aibusiness.security.ApiKeyVault
import com.royenterprise.aibusiness.workers.WorkerScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import android.content.Context
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsUiState(
    val workspaces: List<WorkspaceEntity> = emptyList(),
    val activeWorkspace: WorkspaceEntity? = null,
    val providerSummaries: Map<String, String> = emptyMap(),
    val logs: List<AuditLogEntity> = emptyList(),
    val message: String = ""
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val workspaceRepository: WorkspaceRepository,
    private val vault: ApiKeyVault,
    private val auditLogDao: AuditLogDao
) : ViewModel() {

    private val _state = MutableStateFlow(SettingsUiState())
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    init {
        refreshVault()
        observe()
    }

    private fun observe() {
        viewModelScope.launch {
            workspaceRepository.observeAll().collect { list ->
                _state.update { it.copy(workspaces = list) }
            }
        }
        viewModelScope.launch {
            workspaceRepository.observeActive().collect { ws ->
                _state.update { it.copy(activeWorkspace = ws) }
            }
        }
        viewModelScope.launch {
            workspaceRepository.observeActive().map { it?.id ?: -1L }.distinctUntilChanged().flatMapLatest { id ->
                if (id <= 0L) flowOf(emptyList()) else auditLogDao.observeRecent(id, 100)
            }.collect { logs ->
                _state.update { it.copy(logs = logs) }
            }
        }
    }

    fun refreshVault() {
        _state.update { it.copy(providerSummaries = vault.exportMaskedSummary()) }
    }

    fun saveApiKey(provider: ApiKeyVault.Provider, key: String, baseUrl: String, model: String, extra: Map<String, String> = emptyMap()) {
        vault.saveConfig(
            ApiKeyVault.ProviderConfig(
                provider = provider,
                apiKey = key.trim(),
                baseUrl = baseUrl.trim().ifBlank { provider.defaultBaseUrl },
                model = model.trim(),
                enabled = key.isNotBlank(),
                extra = extra
            )
        )
        refreshVault()
        _state.update { it.copy(message = "${provider.displayName} saved.") }
    }

    fun clearApiKey(provider: ApiKeyVault.Provider) {
        vault.remove(provider)
        refreshVault()
        _state.update { it.copy(message = "${provider.displayName} removed.") }
    }

    fun saveWorkspace(workspace: WorkspaceEntity) {
        viewModelScope.launch {
            val id = workspaceRepository.save(workspace)
            if (workspace.isActive || _state.value.activeWorkspace == null) {
                workspaceRepository.setActive(if (workspace.id == 0L) id else workspace.id)
            }
            WorkerScheduler.scheduleDailyBriefing(context, workspace.dailyReminderHour, workspace.dailyReminderMinute)
            _state.update { it.copy(message = "Workspace saved: ${workspace.name}") }
        }
    }

    fun setActiveWorkspace(id: Long) {
        context.getSharedPreferences("workspace_session", Context.MODE_PRIVATE).edit().putLong("active_workspace_id", id).apply()
        viewModelScope.launch {
            workspaceRepository.setActive(id)
            _state.update { it.copy(message = "Active workspace switched. Full WebView storage isolation applies on next app launch.") }
        }
    }

    fun createNewWorkspace() {
        viewModelScope.launch {
            val ws = WorkspaceEntity(
                name = "New Workspace",
                type = "BUSINESS",
                primaryLanguage = "bn",
                secondaryLanguage = "en",
                dueLedgerTab = "Due Ledger",
                productCatalogTab = "Product Catalog"
            )
            val id = workspaceRepository.save(ws)
            workspaceRepository.setActive(id)
            _state.update { it.copy(message = "New workspace created. Edit its details below.") }
        }
    }

    fun deleteWorkspace(workspace: WorkspaceEntity) {
        viewModelScope.launch {
            workspaceRepository.delete(workspace)
            _state.update { it.copy(message = "Workspace deleted: ${workspace.name}") }
        }
    }
}
