package com.royenterprise.aibusiness.ui.screens.studio

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.royenterprise.aibusiness.data.local.db.dao.AuditLogDao
import com.royenterprise.aibusiness.data.local.db.dao.ProductItemDao
import com.royenterprise.aibusiness.data.local.db.dao.ScheduledPostDao
import com.royenterprise.aibusiness.data.local.db.entity.AuditLogEntity
import com.royenterprise.aibusiness.data.local.db.entity.ProductItemEntity
import com.royenterprise.aibusiness.data.local.db.entity.ScheduledPostEntity
import com.royenterprise.aibusiness.data.local.db.entity.WorkspaceEntity
import com.royenterprise.aibusiness.data.remote.GoogleSheetsService
import com.royenterprise.aibusiness.data.repository.WorkspaceRepository
import com.royenterprise.aibusiness.domain.usecase.QualityController
import com.royenterprise.aibusiness.security.AiProviderRouter
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

data class StudioUiState(
    val workspace: WorkspaceEntity? = null,
    val products: List<ProductItemEntity> = emptyList(),
    val selectedProduct: ProductItemEntity? = null,
    val isLoading: Boolean = false,
    val message: String = "",
    val generatedCaption: String = "",
    val generatedImagePath: String = "",
    val generatedVoicePath: String = ""
)

@HiltViewModel
class StudioViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val workspaceRepository: WorkspaceRepository,
    private val productItemDao: ProductItemDao,
    private val scheduledPostDao: ScheduledPostDao,
    private val sheetsService: GoogleSheetsService,
    private val aiProviderRouter: AiProviderRouter,
    private val qualityController: QualityController,
    private val auditLogDao: AuditLogDao
) : ViewModel() {

    private val _state = MutableStateFlow(StudioUiState())
    val state: StateFlow<StudioUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            workspaceRepository.observeActive().collectLatest { ws ->
                _state.update { it.copy(workspace = ws, selectedProduct = null, generatedCaption = "", generatedImagePath = "", generatedVoicePath = "") }
            }
        }
        viewModelScope.launch {
            workspaceRepository.observeActive().map { it?.id ?: -1L }.distinctUntilChanged().flatMapLatest { id ->
                if (id <= 0L) flowOf(emptyList()) else productItemDao.observeByWorkspace(id)
            }.collect { products ->
                _state.update { it.copy(products = products) }
            }
        }
    }

    fun selectProduct(product: ProductItemEntity) {
        _state.update {
            it.copy(
                selectedProduct = product,
                generatedCaption = product.lastGeneratedCaption,
                generatedImagePath = product.lastGeneratedAssetPath,
                message = ""
            )
        }
    }

    fun syncProducts() {
        val ws = _state.value.workspace ?: return
        val config = GoogleSheetsService.SheetConfig(
            sheetId = ws.googleSheetId.ifBlank { extractSheetId(ws.googleSheetUrl) },
            dueLedgerTab = ws.dueLedgerTab,
            productCatalogTab = ws.productCatalogTab,
            accessToken = ws.googleAccessToken,
            appsScriptWebhookUrl = ws.appsScriptWebhookUrl
        )
        if (config.sheetId.isBlank() && config.appsScriptWebhookUrl.isBlank()) {
            _state.update { it.copy(message = "Configure Sheet ID or Apps Script webhook in Settings.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, message = "") }
            when (val result = sheetsService.fetchProducts(config, ws.id)) {
                is GoogleSheetsService.SheetResult.Success -> {
                    val existing = productItemDao.getByWorkspace(ws.id).associateBy { "${it.productName}|${it.productId}" }
                    val merged = result.data.map { incoming ->
                        val old = existing["${incoming.productName}|${incoming.productId}"]
                        if (old != null) incoming.copy(id = old.id, lastGeneratedAssetPath = old.lastGeneratedAssetPath, lastGeneratedCaption = old.lastGeneratedCaption) else incoming
                    }
                    productItemDao.upsertAll(merged)
                    auditLogDao.insert(AuditLogEntity(workspaceId = ws.id, type = "SHEET_SYNC", message = "Synced ${merged.size} products", status = "SUCCESS"))
                    _state.update { it.copy(isLoading = false, message = "Synced ${merged.size} products from catalog.") }
                }
                is GoogleSheetsService.SheetResult.Error -> _state.update { it.copy(isLoading = false, message = result.message) }
            }
        }
    }

    fun generateCaptionAndScript() {
        val ws = _state.value.workspace ?: return
        val product = _state.value.selectedProduct ?: return
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, message = "Generating caption & voiceover script...") }
            val prompt = buildString {
                appendLine("Create sales content for a local business product.")
                appendLine(ws.brainPromptBlock())
                appendLine("Product: ${product.productName}")
                appendLine("Category: ${product.category}")
                appendLine("Price: ${product.price}")
                appendLine("Stock: ${product.stockStatus}")
                appendLine("Description: ${product.description}")
                appendLine("Keywords: ${product.keywords}")
                appendLine("Reference image: ${product.referenceImageUrl}")
                appendLine()
                appendLine("Output sections:")
                appendLine("1) Bengali/English caption")
                appendLine("2) Hashtags")
                appendLine("3) Short voiceover script (30-45 sec)")
                appendLine("4) WhatsApp Status text")
                appendLine("5) Suggested image/banner prompt using reference product photo")
            }
            when (val result = aiProviderRouter.generateText(prompt, AiProviderRouter.TaskType.CAPTION_WRITING)) {
                is AiProviderRouter.AiResult.Success -> {
                    val updated = product.copy(lastGeneratedCaption = result.data, updatedAt = System.currentTimeMillis())
                    productItemDao.upsert(updated)
                    _state.update { it.copy(isLoading = false, selectedProduct = updated, generatedCaption = result.data, message = "Caption/script generated.") }
                }
                is AiProviderRouter.AiResult.Error -> _state.update { it.copy(isLoading = false, message = result.message) }
            }
        }
    }

    fun generatePromoImage() {
        val ws = _state.value.workspace ?: return
        val product = _state.value.selectedProduct ?: return
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, message = "Generating promotional image...") }
            val prompt = "Professional product promotional photo for ${product.productName}. Category: ${product.category}. " +
                "Business: ${ws.name}. Brand tone: ${ws.brandTone}. Target audience: ${ws.targetAudience}. " +
                "Style: clean, high-conversion social media ad, premium lighting, realistic, Bangladesh local-business friendly. " +
                "Include space for offer text. Product description: ${product.description}. " +
                "Use the reference product photo as the product identity/source. Do not invent unverified claims."
            when (val result = aiProviderRouter.generateImage(prompt = prompt, referenceImageUrl = product.referenceImageUrl)) {
                is AiProviderRouter.AiResult.Success -> {
                    val file = aiProviderRouter.saveBytesToCache(result.data.bytes, "promo_${product.id}", "png", context.cacheDir)
                    val updated = product.copy(lastGeneratedAssetPath = file.absolutePath, updatedAt = System.currentTimeMillis())
                    productItemDao.upsert(updated)
                    auditLogDao.insert(AuditLogEntity(workspaceId = ws.id, type = "IMAGE_GENERATION", message = "Generated image for ${product.productName}: ${file.name}", status = "SUCCESS", provider = result.provider.name))
                    _state.update { it.copy(isLoading = false, selectedProduct = updated, generatedImagePath = file.absolutePath, message = "Image generated: ${file.name}") }
                }
                is AiProviderRouter.AiResult.Error -> _state.update { it.copy(isLoading = false, message = result.message) }
            }
        }
    }

    fun generateVoiceover() {
        val ws = _state.value.workspace ?: return
        val product = _state.value.selectedProduct ?: return
        val text = _state.value.generatedCaption.ifBlank { "${product.productName}. ${product.description}" }
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, message = "Generating voiceover...") }
            when (val result = aiProviderRouter.generateVoice(text.take(1200))) {
                is AiProviderRouter.AiResult.Success -> {
                    val file = File(context.cacheDir, "voice_${product.id}_${System.currentTimeMillis()}.mp3")
                    file.writeBytes(result.data.bytes)
                    auditLogDao.insert(AuditLogEntity(workspaceId = ws.id, type = "VOICE_GENERATION", message = "Generated voiceover for ${product.productName}", status = "SUCCESS", provider = result.provider.name))
                    _state.update { it.copy(isLoading = false, generatedVoicePath = file.absolutePath, message = "Voiceover generated: ${file.name}") }
                }
                is AiProviderRouter.AiResult.Error -> _state.update { it.copy(isLoading = false, message = result.message) }
            }
        }
    }

    fun addManualProduct(name: String, price: String, description: String, imageUrl: String) {
        val ws = _state.value.workspace ?: return
        if (name.isBlank()) {
            _state.update { it.copy(message = "Product name is required.") }
            return
        }
        viewModelScope.launch {
            val product = ProductItemEntity(
                workspaceId = ws.id,
                productId = "LOCAL-${System.currentTimeMillis()}",
                productName = name.trim(),
                price = price.toDoubleOrNull() ?: 0.0,
                description = description.trim(),
                referenceImageUrl = imageUrl.trim(),
                stockStatus = "IN_STOCK"
            )
            productItemDao.upsert(product)
            _state.update { it.copy(message = "Product added locally. You can sync/push to sheet.") }
        }
    }

    fun queueGeneratedPost(platform: String) {
        val ws = _state.value.workspace ?: return
        val product = _state.value.selectedProduct ?: return
        val caption = _state.value.generatedCaption.ifBlank { "${product.productName} - ${product.description}" }
        viewModelScope.launch {
            val base = ScheduledPostEntity(
                workspaceId = ws.id,
                productId = product.id,
                platform = platform,
                title = "${product.productName} ${platform.lowercase()} post",
                caption = caption,
                hashtags = product.keywords,
                mediaLocalPath = _state.value.generatedImagePath,
                mediaUrl = product.referenceImageUrl,
                voiceLocalPath = _state.value.generatedVoicePath,
                scheduledAt = System.currentTimeMillis() + 60 * 60 * 1000,
                status = "DRAFT",
                pipelineStage = "DRAFT_ASSET_READY",
                qualityStatus = "NOT_CHECKED",
                approvalRequired = ws.approvalBeforeSendEnabled,
                autoPost = ws.autoPostEnabled
            )
            val quality = qualityController.checkPost(base, ws)
            val finalStatus = when {
                quality.status == "REJECTED" -> "DRAFT"
                quality.status == "NEEDS_REVIEW" -> "PENDING_APPROVAL"
                ws.autoPostEnabled && !ws.approvalBeforeSendEnabled -> "SCHEDULED"
                else -> "PENDING_APPROVAL"
            }
            val finalStage = when (finalStatus) {
                "SCHEDULED" -> "SCHEDULED"
                "PENDING_APPROVAL" -> "QUALITY_CHECKED"
                else -> "DRAFT_ASSET_READY"
            }
            scheduledPostDao.upsert(
                base.copy(
                    caption = quality.normalizedCaption,
                    status = finalStatus,
                    pipelineStage = finalStage,
                    qualityStatus = quality.status,
                    qualityReport = quality.report
                )
            )
            auditLogDao.insert(
                AuditLogEntity(
                    workspaceId = ws.id,
                    type = "QUALITY_GATE",
                    message = "Post queued for $platform with quality=${quality.status}",
                    status = if (quality.status == "REJECTED") "ERROR" else "SUCCESS"
                )
            )
            _state.update { it.copy(message = "Queued for $platform. Quality: ${quality.status}. Stage: $finalStage") }
        }
    }

    private fun extractSheetId(url: String): String {
        val marker = "/spreadsheets/d/"
        if (!url.contains(marker)) return url.trim()
        return url.substringAfter(marker).substringBefore("/").trim()
    }
}
