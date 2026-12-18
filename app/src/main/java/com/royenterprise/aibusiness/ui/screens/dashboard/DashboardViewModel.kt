package com.royenterprise.aibusiness.ui.screens.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.royenterprise.aibusiness.data.local.db.dao.DueCustomerDao
import com.royenterprise.aibusiness.data.local.db.dao.MainBrainDao
import com.royenterprise.aibusiness.data.local.db.dao.ProductItemDao
import com.royenterprise.aibusiness.data.local.db.dao.ScheduledPostDao
import com.royenterprise.aibusiness.data.local.db.entity.DueCustomerEntity
import com.royenterprise.aibusiness.data.local.db.entity.MainBrainEventEntity
import com.royenterprise.aibusiness.data.local.db.entity.ScheduledPostEntity
import com.royenterprise.aibusiness.data.local.db.entity.SubBrainStatusEntity
import com.royenterprise.aibusiness.data.local.db.entity.WorkspaceEntity
import com.royenterprise.aibusiness.data.repository.WorkspaceRepository
import com.royenterprise.aibusiness.domain.usecase.MainBrainOrchestrator
import com.royenterprise.aibusiness.workers.WorkerScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import android.content.Context
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class BrainChatMessage(
    val role: String, // user / brain
    val text: String
)

data class DashboardUiState(
    val activeWorkspace: WorkspaceEntity? = null,
    val workspaces: List<WorkspaceEntity> = emptyList(),
    val outstandingCount: Int = 0,
    val outstandingTotal: Double = 0.0,
    val productCount: Int = 0,
    val pendingPosts: Int = 0,
    val topDues: List<DueCustomerEntity> = emptyList(),
    val recentPosts: List<ScheduledPostEntity> = emptyList(),
    val briefing: String = "Loading morning briefing...",
    val brainInput: String = "",
    val brainIsThinking: Boolean = false,
    val brainMessages: List<BrainChatMessage> = listOf(
        BrainChatMessage("brain", "আমি Main Brain। আপনি Bengali বা English-এ কমান্ড দিন। আমি CRM, Product Studio, Social Growth, এবং Quality/Safety sub-brains-এ কাজ ভাগ করে দেব।")
    ),
    val subBrainStatuses: List<SubBrainStatusEntity> = emptyList(),
    val brainHistory: List<MainBrainEventEntity> = emptyList()
)

@HiltViewModel
class DashboardViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val workspaceRepository: WorkspaceRepository,
    private val dueCustomerDao: DueCustomerDao,
    private val productItemDao: ProductItemDao,
    private val scheduledPostDao: ScheduledPostDao,
    private val mainBrainDao: MainBrainDao,
    private val mainBrainOrchestrator: MainBrainOrchestrator
) : ViewModel() {

    private val _state = MutableStateFlow(DashboardUiState())
    val state: StateFlow<DashboardUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            ensureDefaultWorkspaces()
            workspaceRepository.ensureActiveWorkspace()
        }
        observe()
    }

    private fun observe() {
        viewModelScope.launch {
            workspaceRepository.observeAll().collect { list ->
                _state.update { it.copy(workspaces = list) }
            }
        }

        viewModelScope.launch {
            workspaceRepository.observeActive().collectLatest { active ->
                _state.update {
                    it.copy(
                        activeWorkspace = active,
                        brainMessages = listOf(
                            BrainChatMessage("brain", "Main Brain active for ${active?.name ?: "no workspace"}. Commands are scoped to this workspace only.")
                        )
                    )
                }
            }
        }

        val activeIdFlow = workspaceRepository.observeActive().map { it?.id ?: -1L }.distinctUntilChanged()

        viewModelScope.launch {
            activeIdFlow.flatMapLatest { id ->
                if (id <= 0L) flowOf(emptyList()) else dueCustomerDao.observeOutstanding(id)
            }.collect { dues ->
                val total = dues.sumOf { if (it.remainingAmount > 0) it.remainingAmount else (it.dueAmount - it.paidAmount).coerceAtLeast(0.0) }
                _state.update {
                    it.copy(
                        outstandingCount = dues.size,
                        outstandingTotal = total,
                        topDues = dues.take(5),
                        briefing = buildBriefing(it.activeWorkspace?.name ?: "Workspace", dues.size, total, it.pendingPosts)
                    )
                }
            }
        }

        viewModelScope.launch {
            activeIdFlow.flatMapLatest { id ->
                if (id <= 0L) flowOf(0) else productItemDao.observeCount(id)
            }.collect { count -> _state.update { it.copy(productCount = count) } }
        }

        viewModelScope.launch {
            activeIdFlow.flatMapLatest { id ->
                if (id <= 0L) flowOf(emptyList()) else scheduledPostDao.observePending(id)
            }.collect { posts ->
                _state.update {
                    it.copy(
                        pendingPosts = posts.size,
                        recentPosts = posts.take(5),
                        briefing = buildBriefing(it.activeWorkspace?.name ?: "Workspace", it.outstandingCount, it.outstandingTotal, posts.size)
                    )
                }
            }
        }

        viewModelScope.launch {
            activeIdFlow.flatMapLatest { id ->
                if (id <= 0L) flowOf(emptyList()) else mainBrainDao.observeSubBrainStatuses(id)
            }.collect { statuses -> _state.update { it.copy(subBrainStatuses = statuses) } }
        }

        viewModelScope.launch {
            activeIdFlow.flatMapLatest { id ->
                if (id <= 0L) flowOf(emptyList()) else mainBrainDao.observeEvents(id, 20)
            }.collect { events -> _state.update { it.copy(brainHistory = events) } }
        }
    }

    fun switchWorkspace(id: Long) {
        context.getSharedPreferences("workspace_session", Context.MODE_PRIVATE).edit().putLong("active_workspace_id", id).apply()
        viewModelScope.launch { workspaceRepository.setActive(id) }
    }

    fun runDailySchedulerNow() {
        WorkerScheduler.runNow(context)
    }

    fun scheduleDailyAutomation() {
        val ws = _state.value.activeWorkspace ?: return
        WorkerScheduler.scheduleDailyBriefing(context, ws.dailyReminderHour, ws.dailyReminderMinute)
    }

    fun updateBrainInput(value: String) {
        _state.update { it.copy(brainInput = value) }
    }

    fun sendBrainCommand() {
        val text = _state.value.brainInput.trim()
        if (text.isBlank()) return
        val userMsg = BrainChatMessage("user", text)
        _state.update { it.copy(brainInput = "", brainIsThinking = true, brainMessages = it.brainMessages + userMsg) }
        viewModelScope.launch {
            val reply = runCatching { mainBrainOrchestrator.handleCommand(text) }
                .getOrElse { MainBrainOrchestrator.BrainReply("Main Brain", "Error: ${it.message}") }
            val brainMsg = BrainChatMessage(
                role = "brain",
                text = buildString {
                    appendLine("[${reply.title}]")
                    if (reply.delegatedTo.isNotEmpty()) appendLine("Delegated to: ${reply.delegatedTo.joinToString()}")
                    appendLine()
                    append(reply.message)
                    if (reply.actionsSuggested.isNotEmpty()) {
                        appendLine()
                        appendLine()
                        append("Suggested actions: ${reply.actionsSuggested.joinToString(" • ")}")
                    }
                }.trim()
            )
            _state.update { it.copy(brainIsThinking = false, brainMessages = it.brainMessages + brainMsg) }
        }
    }

    private suspend fun ensureDefaultWorkspaces() {
        val existing = workspaceRepository.observeAll().first()
        if (existing.isEmpty()) {
            val roy = WorkspaceEntity(
                name = "Roy Enterprise",
                type = "BUSINESS",
                brandTone = "Professional, helpful, trustworthy. Bengali + English.",
                primaryLanguage = "bn",
                secondaryLanguage = "en",
                brandIdentity = "Roy Enterprise - local trusted business focused on quality products and honest service.",
                targetAudience = "Local customers in Bangladesh, Facebook/WhatsApp buyers, repeat customers.",
                keyProductsAndOffers = "Promote in-stock products, seasonal offers, and clear pricing.",
                allowedTopics = "Product benefits, offers, stock updates, service reminders, payment reminders.",
                forbiddenTopics = "Fake guarantees, unverified medical claims, political content, abusive language.",
                competitorNotes = "Focus on trust, fast response, clear Bengali/English communication, and real product photos.",
                dueLedgerTab = "Due Ledger",
                productCatalogTab = "Product Catalog",
                isActive = true
            )
            val nirmal = WorkspaceEntity(
                name = "Nirmal Roy",
                type = "PERSONAL",
                brandTone = "Friendly, authentic, clear.",
                primaryLanguage = "bn",
                secondaryLanguage = "en",
                brandIdentity = "Nirmal Roy personal brand - helpful, authentic, and community-focused.",
                targetAudience = "Friends, followers, local community, and personal network.",
                allowedTopics = "Personal updates, useful tips, promotions approved by workspace owner.",
                forbiddenTopics = "Misinformation, offensive content, unverified claims.",
                dueLedgerTab = "Due Ledger",
                productCatalogTab = "Product Catalog",
                isActive = false
            )
            workspaceRepository.save(roy)
            workspaceRepository.save(nirmal)
        }
    }

    private fun buildBriefing(name: String, dues: Int, total: Double, pending: Int): String {
        return "Good day! $name has $dues outstanding due(s) totaling ৳${formatAmount(total)}. " +
            "$pending post(s) are waiting in the queue. Review reminders, approve content, and keep your business moving."
    }

    private fun formatAmount(value: Double): String =
        if (value % 1.0 == 0.0) value.toLong().toString() else String.format("%.2f", value)
}
