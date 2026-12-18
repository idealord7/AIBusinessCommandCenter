package com.royenterprise.aibusiness.ui.screens.crm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.royenterprise.aibusiness.data.local.db.dao.AuditLogDao
import com.royenterprise.aibusiness.data.local.db.dao.DueCustomerDao
import com.royenterprise.aibusiness.data.local.db.entity.AuditLogEntity
import com.royenterprise.aibusiness.data.local.db.entity.DueCustomerEntity
import com.royenterprise.aibusiness.data.local.db.entity.WorkspaceEntity
import com.royenterprise.aibusiness.data.remote.GoogleSheetsService
import com.royenterprise.aibusiness.data.repository.WorkspaceRepository
import com.royenterprise.aibusiness.integrations.calendar.CalendarIntegration
import com.royenterprise.aibusiness.integrations.contacts.ContactMatcher
import com.royenterprise.aibusiness.integrations.whatsapp.WhatsAppSessionManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

data class CrmUiState(
    val workspace: WorkspaceEntity? = null,
    val dues: List<DueCustomerEntity> = emptyList(),
    val isLoading: Boolean = false,
    val message: String = "",
    val selectedCustomer: DueCustomerEntity? = null,
    val draftMessage: String = "",
    val duplicateMatches: List<ContactMatcher.ContactMatch> = emptyList(),
    val showDuplicateDialog: Boolean = false
)

@HiltViewModel
class CrmViewModel @Inject constructor(
    private val workspaceRepository: WorkspaceRepository,
    private val dueCustomerDao: DueCustomerDao,
    private val sheetsService: GoogleSheetsService,
    private val contactMatcher: ContactMatcher,
    private val calendarIntegration: CalendarIntegration,
    private val whatsAppSessionManager: WhatsAppSessionManager,
    private val auditLogDao: AuditLogDao
) : ViewModel() {

    private val _state = MutableStateFlow(CrmUiState())
    val state: StateFlow<CrmUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            workspaceRepository.observeActive().collectLatest { ws ->
                _state.update { it.copy(workspace = ws, selectedCustomer = null, draftMessage = "", duplicateMatches = emptyList(), showDuplicateDialog = false) }
            }
        }
        viewModelScope.launch {
            workspaceRepository.observeActive().map { it?.id ?: -1L }.distinctUntilChanged().flatMapLatest { id ->
                if (id <= 0L) flowOf(emptyList()) else dueCustomerDao.observeByWorkspace(id)
            }.collect { list ->
                _state.update { it.copy(dues = list) }
            }
        }
    }

    fun syncFromSheet() {
        val ws = _state.value.workspace ?: return
        val config = ws.toSheetConfig()
        if (config.sheetId.isBlank() && config.appsScriptWebhookUrl.isBlank()) {
            _state.update { it.copy(message = "Configure Sheet ID or Apps Script webhook in Settings.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, message = "") }
            when (val result = sheetsService.fetchDueCustomers(config, ws.id)) {
                is GoogleSheetsService.SheetResult.Success -> {
                    val existing = dueCustomerDao.getByWorkspace(ws.id).associateBy { "${it.customerName}|${it.phone}" }
                    val merged = result.data.map { incoming ->
                        val key = "${incoming.customerName}|${incoming.phone}"
                        val old = existing[key]
                        if (old != null) incoming.copy(
                            id = old.id,
                            matchedContactId = old.matchedContactId,
                            matchedContactName = old.matchedContactName,
                            matchedPhone = old.matchedPhone,
                            needsContactConfirmation = old.needsContactConfirmation,
                            notes = if (incoming.notes.isBlank()) old.notes else incoming.notes
                        ) else incoming
                    }
                    dueCustomerDao.upsertAll(merged)
                    auditLogDao.insert(AuditLogEntity(workspaceId = ws.id, type = "SHEET_SYNC", message = "Synced ${merged.size} due rows", status = "SUCCESS"))
                    _state.update { it.copy(isLoading = false, message = "Synced ${merged.size} customers from sheet.") }
                }
                is GoogleSheetsService.SheetResult.Error -> {
                    _state.update { it.copy(isLoading = false, message = result.message) }
                }
            }
        }
    }

    fun selectCustomer(customer: DueCustomerEntity) {
        val ws = _state.value.workspace
        val draft = ws?.let { whatsAppSessionManager.buildReminderMessage(customer, it.primaryLanguage, it.name).message } ?: ""
        _state.update { it.copy(selectedCustomer = customer, draftMessage = draft, message = "") }
    }

    fun updateDraftMessage(text: String) {
        _state.update { it.copy(draftMessage = text) }
    }

    fun matchContact(customer: DueCustomerEntity) {
        viewModelScope.launch {
            when (val result = contactMatcher.matchByName(customer.customerName)) {
                is ContactMatcher.MatchResult.ExactOne -> {
                    val updated = customer.copy(
                        matchedContactId = result.match.contactId,
                        matchedContactName = result.match.displayName,
                        matchedPhone = result.match.phoneNumber,
                        needsContactConfirmation = false,
                        phone = customer.phone.ifBlank { result.match.phoneNumber }
                    )
                    dueCustomerDao.upsert(updated)
                    _state.update { it.copy(message = "Matched ${customer.customerName} to ${result.match.displayName} (${result.match.phoneNumber})", selectedCustomer = updated) }
                }
                is ContactMatcher.MatchResult.Multiple -> {
                    _state.update {
                        it.copy(
                            selectedCustomer = customer,
                            duplicateMatches = result.matches,
                            showDuplicateDialog = true,
                            message = "Multiple contacts found for ${customer.customerName}. Please confirm."
                        )
                    }
                }
                is ContactMatcher.MatchResult.NotFound -> _state.update { it.copy(message = "No contact match found for ${customer.customerName}.") }
                is ContactMatcher.MatchResult.PermissionMissing -> _state.update { it.copy(message = result.message) }
            }
        }
    }

    fun confirmMatchedContact(match: ContactMatcher.ContactMatch) {
        val customer = _state.value.selectedCustomer ?: return
        viewModelScope.launch {
            val updated = customer.copy(
                matchedContactId = match.contactId,
                matchedContactName = match.displayName,
                matchedPhone = match.phoneNumber,
                needsContactConfirmation = false,
                phone = customer.phone.ifBlank { match.phoneNumber }
            )
            dueCustomerDao.upsert(updated)
            _state.update { it.copy(selectedCustomer = updated, duplicateMatches = emptyList(), showDuplicateDialog = false, message = "Contact confirmed: ${match.displayName}") }
        }
    }

    fun dismissDuplicateDialog() {
        _state.update { it.copy(showDuplicateDialog = false) }
    }

    fun applyPartialPayment(paidNowText: String) {
        val customer = _state.value.selectedCustomer ?: return
        val ws = _state.value.workspace ?: return
        val paidNow = paidNowText.toDoubleOrNull() ?: run {
            _state.update { it.copy(message = "Enter a valid payment amount.") }
            return
        }
        viewModelScope.launch {
            val updated = whatsAppSessionManager.applyPartialPayment(customer, paidNow)
            dueCustomerDao.upsert(updated)
            // Write back to sheet
            val config = ws.toSheetConfig()
            if (config.sheetId.isNotBlank() || config.appsScriptWebhookUrl.isNotBlank()) {
                sheetsService.updateDueCustomer(config, updated)
            }
            val receipt = whatsAppSessionManager.buildReceiptMessage(updated, paidNow, updated.remainingAmount, ws.primaryLanguage, ws.name)
            auditLogDao.insert(AuditLogEntity(workspaceId = ws.id, type = "PAYMENT_UPDATE", message = "Partial payment for ${updated.customerName}: $paidNow", status = "SUCCESS"))
            _state.update { it.copy(selectedCustomer = updated, draftMessage = receipt, message = "Payment updated. Remaining: ৳${formatAmount(updated.remainingAmount)}") }
        }
    }

    fun markReminderPrepared() {
        val customer = _state.value.selectedCustomer ?: return
        val ws = _state.value.workspace ?: return
        viewModelScope.launch {
            val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val updated = customer.copy(lastReminderDate = today, updatedAt = System.currentTimeMillis())
            dueCustomerDao.upsert(updated)
            val config = ws.toSheetConfig()
            if (config.sheetId.isNotBlank() || config.appsScriptWebhookUrl.isNotBlank()) {
                sheetsService.updateDueCustomer(config, updated)
            }
            auditLogDao.insert(AuditLogEntity(workspaceId = ws.id, type = "REMINDER_PREPARED", message = "Reminder prepared for ${customer.customerName}", status = "SUCCESS"))
            _state.update { it.copy(selectedCustomer = updated, message = "Reminder marked as prepared/sent for ${customer.customerName}.") }
        }
    }

    fun createCalendarFollowUp() {
        val customer = _state.value.selectedCustomer ?: return
        val result = calendarIntegration.createFollowUpEvent(
            title = "Payment follow-up: ${customer.customerName}",
            description = "Due ৳${formatAmount(customer.remainingAmount)} for ${customer.workDescription}. Phone: ${customer.matchedPhone.ifBlank { customer.phone }}",
            dueDate = customer.dueDate.ifBlank { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) }
        )
        _state.update { it.copy(message = result.message) }
        viewModelScope.launch {
            auditLogDao.insert(
                AuditLogEntity(
                    workspaceId = customer.workspaceId,
                    type = "CALENDAR",
                    message = result.message,
                    status = if (result.success) "SUCCESS" else "ERROR"
                )
            )
        }
    }

    fun buildWhatsAppIntentMessage(): Pair<String, String>? {
        val customer = _state.value.selectedCustomer ?: return null
        val phone = customer.matchedPhone.ifBlank { customer.phone }
        if (phone.isBlank()) {
            _state.update { it.copy(message = "No phone number available. Match contact or enter phone in sheet.") }
            return null
        }
        val waNumber = contactMatcher.toWhatsAppNumber(phone)
        return waNumber to _state.value.draftMessage
    }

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

    private fun formatAmount(value: Double): String =
        if (value % 1.0 == 0.0) value.toLong().toString() else String.format(Locale.US, "%.2f", value)
}
