package com.royenterprise.aibusiness.data.remote

import com.royenterprise.aibusiness.data.local.db.entity.DueCustomerEntity
import com.royenterprise.aibusiness.data.local.db.entity.ProductItemEntity
import com.royenterprise.aibusiness.data.remote.dto.SheetValueRange
import com.royenterprise.aibusiness.data.remote.dto.SheetValuesResponse
import com.royenterprise.aibusiness.data.remote.dto.WebhookRequest
import com.royenterprise.aibusiness.data.remote.dto.WebhookResponse
import com.squareup.moshi.Moshi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Google Sheets integration with two modes:
 * 1. Direct Google Sheets API v4 (OAuth2 access token)
 * 2. Apps Script webhook fallback (POST JSON actions)
 *
 * Supports the two required tabs:
 * - Due Ledger
 * - Product Catalog
 */
@Singleton
class GoogleSheetsService @Inject constructor(
    private val moshi: Moshi
) {
    enum class Mode { API, WEBHOOK }

    data class SheetConfig(
        val sheetId: String,
        val dueLedgerTab: String = "Due Ledger",
        val productCatalogTab: String = "Product Catalog",
        val accessToken: String = "",
        val appsScriptWebhookUrl: String = "",
        val mode: Mode = if (appsScriptWebhookUrl.isNotBlank() && accessToken.isBlank()) Mode.WEBHOOK else Mode.API
    )

    sealed class SheetResult<out T> {
        data class Success<T>(val data: T) : SheetResult<T>()
        data class Error(val message: String, val cause: Throwable? = null) : SheetResult<Nothing>()
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val valuesAdapter = moshi.adapter(SheetValuesResponse::class.java)
    private val webhookResponseAdapter = moshi.adapter(WebhookResponse::class.java)

    suspend fun fetchDueCustomers(config: SheetConfig, workspaceId: Long): SheetResult<List<DueCustomerEntity>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val rows = readTabRows(config, config.dueLedgerTab)
                rows.mapNotNull { (rowNum, row) -> parseDueRow(workspaceId, rowNum, row) }
            }.fold(
                onSuccess = { SheetResult.Success(it) },
                onFailure = { SheetResult.Error(it.message ?: "Failed to fetch due ledger", it) }
            )
        }

    suspend fun fetchProducts(config: SheetConfig, workspaceId: Long): SheetResult<List<ProductItemEntity>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val rows = readTabRows(config, config.productCatalogTab)
                rows.mapNotNull { (rowNum, row) -> parseProductRow(workspaceId, rowNum, row) }
            }.fold(
                onSuccess = { SheetResult.Success(it) },
                onFailure = { SheetResult.Error(it.message ?: "Failed to fetch product catalog", it) }
            )
        }

    suspend fun updateDueCustomer(config: SheetConfig, customer: DueCustomerEntity): SheetResult<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (config.mode == Mode.WEBHOOK) {
                    postWebhook(
                        config,
                        WebhookRequest(
                            action = "updateDue",
                            sheetId = config.sheetId,
                            tab = config.dueLedgerTab,
                            rowNumber = customer.sheetRowNumber,
                            values = dueToMap(customer)
                        )
                    )
                } else {
                    val rowNum = customer.sheetRowNumber ?: findRowNumberByName(config, config.dueLedgerTab, customer.customerName)
                        ?: error("Cannot update due row: missing row number for ${customer.customerName}")
                    val range = "'${config.dueLedgerTab}'!A$rowNum:I$rowNum"
                    updateRange(config, range, listOf(dueToRowValues(customer)))
                }
            }.fold(
                onSuccess = { SheetResult.Success(Unit) },
                onFailure = { SheetResult.Error(it.message ?: "Failed to update due customer", it) }
            )
        }

    suspend fun appendDueCustomer(config: SheetConfig, customer: DueCustomerEntity): SheetResult<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (config.mode == Mode.WEBHOOK) {
                    postWebhook(
                        config,
                        WebhookRequest(
                            action = "appendDue",
                            sheetId = config.sheetId,
                            tab = config.dueLedgerTab,
                            values = dueToMap(customer)
                        )
                    )
                } else {
                    appendRow(config, config.dueLedgerTab, dueToRowValues(customer))
                }
            }.fold(
                onSuccess = { SheetResult.Success(Unit) },
                onFailure = { SheetResult.Error(it.message ?: "Failed to append due customer", it) }
            )
        }

    suspend fun upsertProduct(config: SheetConfig, product: ProductItemEntity): SheetResult<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (config.mode == Mode.WEBHOOK) {
                    postWebhook(
                        config,
                        WebhookRequest(
                            action = if (product.sheetRowNumber != null) "updateProduct" else "appendProduct",
                            sheetId = config.sheetId,
                            tab = config.productCatalogTab,
                            rowNumber = product.sheetRowNumber,
                            values = productToMap(product)
                        )
                    )
                } else {
                    val rowNum = product.sheetRowNumber
                    val values = productToRowValues(product)
                    if (rowNum != null) {
                        updateRange(config, "'${config.productCatalogTab}'!A$rowNum:I$rowNum", listOf(values))
                    } else {
                        appendRow(config, config.productCatalogTab, values)
                    }
                }
            }.fold(
                onSuccess = { SheetResult.Success(Unit) },
                onFailure = { SheetResult.Error(it.message ?: "Failed to upsert product", it) }
            )
        }

    /**
     * Reads a tab and returns (rowNumber, header->value map) for each data row.
     * Row numbers are 1-based sheet rows; header is assumed on row 1.
     */
    private fun readTabRows(config: SheetConfig, tab: String): List<Pair<Int, Map<String, String>>> {
        if (config.mode == Mode.WEBHOOK) {
            val response = postWebhook(
                config,
                WebhookRequest(action = "list", sheetId = config.sheetId, tab = tab)
            )
            return response.rows.orEmpty().mapIndexed { index, row -> (index + 2) to row }
        }

        val encodedTab = URLEncoder.encode(tab, Charsets.UTF_8.name()).replace("+", "%20")
        val url = "https://sheets.googleapis.com/v4/spreadsheets/${config.sheetId}/values/$encodedTab!A1:Z1000"
        val req = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer ${config.accessToken}")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("Sheets API ${resp.code}: ${body.take(400)}")
            val parsed = valuesAdapter.fromJson(body) ?: error("Empty Sheets response")
            val values = parsed.values.orEmpty()
            if (values.isEmpty()) return emptyList()
            val headers = values.first().map { normalizeHeader(it) }
            return values.drop(1).mapIndexedNotNull { idx, row ->
                if (row.all { it.isBlank() }) return@mapIndexedNotNull null
                val map = headers.mapIndexed { i, h -> h to row.getOrNull(i).orEmpty().trim() }.toMap()
                (idx + 2) to map
            }
        }
    }

    private fun updateRange(config: SheetConfig, range: String, values: List<List<String>>) {
        val url = "https://sheets.googleapis.com/v4/spreadsheets/${config.sheetId}/values/${URLEncoder.encode(range, Charsets.UTF_8.name()).replace("+", "%20")}?valueInputOption=USER_ENTERED"
        val payload = JSONObject().apply {
            put("range", range)
            put("majorDimension", "ROWS")
            put("values", JSONArray(values.map { row -> JSONArray(row) }))
        }
        val req = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer ${config.accessToken}")
            .addHeader("Content-Type", "application/json")
            .put(payload.toString().toRequestBody(jsonMedia))
            .build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("Sheets update failed ${resp.code}: ${body.take(400)}")
        }
    }

    private fun appendRow(config: SheetConfig, tab: String, values: List<String>) {
        val encodedTab = URLEncoder.encode(tab, Charsets.UTF_8.name()).replace("+", "%20")
        val url = "https://sheets.googleapis.com/v4/spreadsheets/${config.sheetId}/values/$encodedTab!A:Z:append?valueInputOption=USER_ENTERED&insertDataOption=INSERT_ROWS"
        val payload = JSONObject().apply {
            put("majorDimension", "ROWS")
            put("values", JSONArray().put(JSONArray(values)))
        }
        val req = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer ${config.accessToken}")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("Sheets append failed ${resp.code}: ${body.take(400)}")
        }
    }

    private fun findRowNumberByName(config: SheetConfig, tab: String, name: String): Int? {
        val rows = readTabRows(config, tab)
        return rows.firstOrNull { (_, row) ->
            row["customer name"].equals(name, ignoreCase = true) || row["name"].equals(name, ignoreCase = true)
        }?.first
    }

    private fun postWebhook(config: SheetConfig, request: WebhookRequest): WebhookResponse {
        val url = config.appsScriptWebhookUrl
        require(url.isNotBlank()) { "Apps Script webhook URL is not configured" }
        val adapter = moshi.adapter(WebhookRequest::class.java)
        val req = Request.Builder()
            .url(url)
            .addHeader("Content-Type", "application/json")
            .post(adapter.toJson(request).toRequestBody(jsonMedia))
            .build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("Webhook error ${resp.code}: ${body.take(400)}")
            return webhookResponseAdapter.fromJson(body) ?: WebhookResponse(ok = true)
        }
    }

    private fun parseDueRow(workspaceId: Long, rowNum: Int, row: Map<String, String>): DueCustomerEntity? {
        val name = row["customer name"] ?: row["name"] ?: row["customer"] ?: return null
        if (name.isBlank()) return null
        val due = parseAmount(row["due amount"] ?: row["due"] ?: row["amount"] ?: "0")
        val paid = parseAmount(row["paid amount"] ?: row["paid"] ?: "0")
        val remaining = parseAmount(row["remaining amount"] ?: row["remaining"] ?: "").let { if (it == 0.0 && (due > 0 || paid > 0)) (due - paid).coerceAtLeast(0.0) else it }
        val dueDate = row["due date"] ?: row["date"] ?: ""
        val statusRaw = (row["status"] ?: "").trim()
        val status = when {
            statusRaw.isNotBlank() -> statusRaw.uppercase(Locale.US).replace(' ', '_')
            remaining <= 0.0 && due > 0.0 -> "PAID"
            isOverdue(dueDate) && remaining > 0.0 -> "OVERDUE"
            paid > 0.0 && remaining > 0.0 -> "PARTIAL"
            else -> "DUE"
        }
        return DueCustomerEntity(
            workspaceId = workspaceId,
            sheetRowNumber = rowNum,
            customerName = name,
            phone = row["phone"] ?: row["phone/optional"] ?: row["mobile"] ?: "",
            dueAmount = due,
            paidAmount = paid,
            remainingAmount = remaining,
            workDescription = row["work/product description"] ?: row["description"] ?: row["work description"] ?: "",
            dueDate = dueDate,
            lastReminderDate = row["last reminder date"] ?: "",
            status = status,
            notes = row["notes"] ?: "",
            lastSyncedAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis()
        )
    }

    private fun parseProductRow(workspaceId: Long, rowNum: Int, row: Map<String, String>): ProductItemEntity? {
        val name = row["product name"] ?: row["name"] ?: return null
        if (name.isBlank()) return null
        return ProductItemEntity(
            workspaceId = workspaceId,
            sheetRowNumber = rowNum,
            productId = row["product id"] ?: row["id"] ?: "",
            productName = name,
            category = row["category"] ?: "",
            price = parseAmount(row["price"] ?: "0"),
            stockStatus = (row["stock status"] ?: row["stock"] ?: "IN_STOCK").uppercase(Locale.US).replace(' ', '_'),
            description = row["description"] ?: "",
            referenceImageUrl = row["reference image url / drive link"] ?: row["reference image url"] ?: row["image url"] ?: row["image"] ?: "",
            keywords = row["hashtags/keywords"] ?: row["keywords"] ?: row["hashtags"] ?: "",
            lastSyncedAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis()
        )
    }

    private fun dueToRowValues(c: DueCustomerEntity): List<String> = listOf(
        c.customerName,
        c.phone,
        formatAmount(c.dueAmount),
        c.workDescription,
        c.dueDate,
        c.lastReminderDate,
        c.status,
        c.notes,
        formatAmount(c.remainingAmount)
    )

    private fun dueToMap(c: DueCustomerEntity): Map<String, String> = mapOf(
        "Customer Name" to c.customerName,
        "Phone/Optional" to c.phone,
        "Due Amount" to formatAmount(c.dueAmount),
        "Work/Product Description" to c.workDescription,
        "Due Date" to c.dueDate,
        "Last Reminder Date" to c.lastReminderDate,
        "Status" to c.status,
        "Notes" to c.notes,
        "Remaining Amount" to formatAmount(c.remainingAmount),
        "Paid Amount" to formatAmount(c.paidAmount)
    )

    private fun productToRowValues(p: ProductItemEntity): List<String> = listOf(
        p.productId,
        p.productName,
        p.category,
        formatAmount(p.price),
        p.stockStatus,
        p.description,
        p.referenceImageUrl,
        p.keywords,
        "" // reserved
    )

    private fun productToMap(p: ProductItemEntity): Map<String, String> = mapOf(
        "Product ID" to p.productId,
        "Product Name" to p.productName,
        "Category" to p.category,
        "Price" to formatAmount(p.price),
        "Stock Status" to p.stockStatus,
        "Description" to p.description,
        "Reference Image URL / Drive Link" to p.referenceImageUrl,
        "Hashtags/Keywords" to p.keywords
    )

    private fun normalizeHeader(header: String): String =
        header.trim().lowercase(Locale.US).replace("_", " ").replace(Regex("\\s+"), " ")

    private fun parseAmount(raw: String): Double {
        val cleaned = raw.replace(",", "").replace("৳", "").replace("$", "").trim()
        return cleaned.toDoubleOrNull() ?: 0.0
    }

    private fun formatAmount(value: Double): String =
        if (value % 1.0 == 0.0) value.toLong().toString() else String.format(Locale.US, "%.2f", value)

    private fun isOverdue(dueDate: String): Boolean {
        if (dueDate.isBlank()) return false
        val formats = listOf("yyyy-MM-dd", "dd/MM/yyyy", "MM/dd/yyyy", "dd-MM-yyyy")
        val today = Date()
        for (fmt in formats) {
            val parsed = runCatching {
                SimpleDateFormat(fmt, Locale.US).apply { isLenient = false }.parse(dueDate.trim())
            }.getOrNull()
            if (parsed != null) return parsed.before(stripTime(today))
        }
        return false
    }

    private fun stripTime(date: Date): Date {
        val cal = java.util.Calendar.getInstance().apply {
            time = date
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        return cal.time
    }
}
