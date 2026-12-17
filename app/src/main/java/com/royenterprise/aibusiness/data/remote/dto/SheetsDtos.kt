package com.royenterprise.aibusiness.data.remote.dto

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class SheetValuesResponse(
    @Json(name = "range") val range: String? = null,
    @Json(name = "majorDimension") val majorDimension: String? = null,
    @Json(name = "values") val values: List<List<String>>? = null
)

@JsonClass(generateAdapter = true)
data class SheetBatchUpdateRequest(
    @Json(name = "valueInputOption") val valueInputOption: String = "USER_ENTERED",
    @Json(name = "data") val data: List<SheetValueRange>
)

@JsonClass(generateAdapter = true)
data class SheetValueRange(
    @Json(name = "range") val range: String,
    @Json(name = "values") val values: List<List<String>>
)

@JsonClass(generateAdapter = true)
data class SheetAppendResponse(
    @Json(name = "updates") val updates: SheetUpdateSummary? = null
)

@JsonClass(generateAdapter = true)
data class SheetUpdateSummary(
    @Json(name = "updatedRows") val updatedRows: Int? = null,
    @Json(name = "updatedColumns") val updatedColumns: Int? = null,
    @Json(name = "updatedCells") val updatedCells: Int? = null
)

@JsonClass(generateAdapter = true)
data class WebhookRequest(
    @Json(name = "action") val action: String,
    @Json(name = "sheetId") val sheetId: String,
    @Json(name = "tab") val tab: String,
    @Json(name = "rowNumber") val rowNumber: Int? = null,
    @Json(name = "values") val values: Map<String, String>? = null,
    @Json(name = "rows") val rows: List<Map<String, String>>? = null
)

@JsonClass(generateAdapter = true)
data class WebhookResponse(
    @Json(name = "ok") val ok: Boolean = false,
    @Json(name = "message") val message: String? = null,
    @Json(name = "rows") val rows: List<Map<String, String>>? = null
)
