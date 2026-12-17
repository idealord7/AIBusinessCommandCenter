package com.royenterprise.aibusiness.integrations.whatsapp

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import com.royenterprise.aibusiness.data.local.db.entity.DueCustomerEntity
import com.royenterprise.aibusiness.data.local.db.entity.WorkspaceEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.random.Random

/**
 * WhatsApp session manager supporting:
 * - WEBVIEW mode: embedded WhatsApp Web QR login with persistent cookies/local storage.
 * - BRIDGE mode: configurable HTTP bridge endpoint (e.g., Baileys/Node service) for QR/session/send.
 *
 * Also provides due-reminder message generation (Bengali/English), smart aging, partial payment
 * calculation, and safety controls (cap, random delays, approval-before-send).
 */
@Singleton
class WhatsAppSessionManager @Inject constructor(
    @ApplicationContext private val context: Context
) {

    enum class SessionMode { WEBVIEW, BRIDGE }
    enum class SessionState { DISCONNECTED, LOADING, QR_READY, AUTHENTICATED, ERROR }
    enum class ReminderTone { GENTLE, FIRM, URGENT }

    data class WhatsAppSessionUiState(
        val mode: SessionMode = SessionMode.WEBVIEW,
        val state: SessionState = SessionState.DISCONNECTED,
        val accountLabel: String = "",
        val lastError: String = "",
        val lastQrHint: String = "Scan QR code from WhatsApp > Linked Devices",
        val bridgeUrl: String = "",
        val webViewAttached: Boolean = false,
        val currentUrl: String = "",
        val progress: Int = 0
    )

    data class ReminderMessage(
        val customerName: String,
        val phone: String,
        val message: String,
        val tone: ReminderTone,
        val overdueDays: Int,
        val remainingAmount: Double
    )

    data class SendResult(
        val success: Boolean,
        val message: String,
        val usedBridge: Boolean = false
    )

    data class SafetyPolicy(
        val approvalBeforeSend: Boolean = true,
        val dailyMessageCap: Int = 30,
        val minDelaySeconds: Int = 20,
        val maxDelaySeconds: Int = 90
    )

    private val _state = MutableStateFlow(WhatsAppSessionUiState())
    val state: StateFlow<WhatsAppSessionUiState> = _state.asStateFlow()

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private val sentTimestamps = mutableListOf<Long>() // epoch millis for today's sends

    fun configureForWorkspace(workspace: WorkspaceEntity) {
        val mode = runCatching { SessionMode.valueOf(workspace.whatsappSessionMode) }.getOrDefault(SessionMode.WEBVIEW)
        _state.value = _state.value.copy(
            mode = mode,
            accountLabel = workspace.whatsappAccountLabel,
            bridgeUrl = workspace.whatsappBridgeUrl
        )
    }

    fun setMode(mode: SessionMode) {
        _state.value = _state.value.copy(mode = mode, state = SessionState.DISCONNECTED, lastError = "")
    }

    fun setBridgeUrl(url: String) {
        _state.value = _state.value.copy(bridgeUrl = url.trim())
    }

    fun markQrReady() {
        _state.value = _state.value.copy(state = SessionState.QR_READY, lastError = "")
    }

    fun markAuthenticated(label: String = _state.value.accountLabel) {
        _state.value = _state.value.copy(state = SessionState.AUTHENTICATED, accountLabel = label, lastError = "")
    }

    fun markError(message: String) {
        _state.value = _state.value.copy(state = SessionState.ERROR, lastError = message)
    }

    fun markLoading() {
        _state.value = _state.value.copy(state = SessionState.LOADING, lastError = "")
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun configureWebView(webView: WebView, onStateChange: (SessionState) -> Unit = {}) {
        WebView.setWebContentsDebuggingEnabled(true)
        val ws = webView.settings
        ws.javaScriptEnabled = true
        ws.domStorageEnabled = true
        ws.databaseEnabled = true
        ws.loadsImagesAutomatically = true
        ws.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        ws.userAgentString = WEBVIEW_USER_AGENT
        ws.cacheMode = WebSettings.LOAD_DEFAULT
        ws.mediaPlaybackRequiresUserGesture = false
        ws.allowFileAccess = true
        ws.allowContentAccess = true
        ws.setSupportMultipleWindows(false)
        ws.javaScriptCanOpenWindowsAutomatically = true
        ws.useWideViewPort = true
        ws.loadWithOverviewMode = true
        ws.builtInZoomControls = true
        ws.displayZoomControls = false
        ws.setSupportZoom(true)

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                _state.value = _state.value.copy(progress = newProgress, currentUrl = view?.url ?: _state.value.currentUrl)
            }
        }
        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                _state.value = _state.value.copy(state = SessionState.LOADING, lastError = "", currentUrl = url.orEmpty(), progress = 0)
                onStateChange(SessionState.LOADING)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                val currentUrl = url.orEmpty()
                _state.value = _state.value.copy(currentUrl = currentUrl, progress = 100)
                // Heuristic: WhatsApp Web shows QR canvas when not authenticated; chats when authenticated.
                view?.evaluateJavascript(
                    "(function(){try{return JSON.stringify({hasQr: !!document.querySelector('canvas[aria-label*=\"Scan\"], canvas'), hasChat: !!document.querySelector('[data-testid=\"chat-list\"], [aria-label=\"Chat list\"], div[role=\"grid\"], #pane-side'), title: document.title, href: location.href});}catch(e){return JSON.stringify({hasQr:false,hasChat:false,title:document.title,href:location.href});}})()"
                ) { raw ->
                    val text = raw?.trim()?.removeSurrounding("\"")?.replace("\\\"", "\"") ?: ""
                    val hasQr = text.contains("\"hasQr\":true")
                    val hasChat = text.contains("\"hasChat\":true")
                    val next = when {
                        hasChat -> SessionState.AUTHENTICATED
                        hasQr -> SessionState.QR_READY
                        currentUrl.contains("web.whatsapp.com") -> SessionState.QR_READY
                        currentUrl.isBlank() -> SessionState.ERROR
                        else -> SessionState.QR_READY
                    }
                    _state.value = _state.value.copy(state = next, webViewAttached = true, lastError = if (next == SessionState.ERROR) "Unexpected blank page" else "")
                    onStateChange(next)
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: android.webkit.WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    val msg = "WebView error ${error?.errorCode}: ${error?.description ?: "load failed"}"
                    _state.value = _state.value.copy(state = SessionState.ERROR, lastError = msg, currentUrl = request.url?.toString() ?: _state.value.currentUrl)
                    onStateChange(SessionState.ERROR)
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                val host = uri.host.orEmpty()
                return if (host.contains("whatsapp.com") || host.contains("whatsapp.net")) false else true
            }
        }
    }

    fun loadWhatsAppWeb(webView: WebView) {
        markLoading()
        webView.loadUrl("https://web.whatsapp.com/")
    }

    fun clearSession(webView: WebView? = null) {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
        webView?.clearCache(true)
        webView?.clearHistory()
        _state.value = _state.value.copy(state = SessionState.DISCONNECTED, lastError = "")
    }

    // -------------------- Reminder generation --------------------

    fun buildReminderMessage(
        customer: DueCustomerEntity,
        language: String = "bn+en",
        businessName: String = "Roy Enterprise"
    ): ReminderMessage {
        val overdueDays = overdueDays(customer.dueDate)
        val tone = toneFor(overdueDays, customer.remainingAmount)
        val amount = formatMoney(customer.remainingAmount.takeIf { it > 0 } ?: customer.dueAmount)
        val desc = customer.workDescription.ifBlank { "service/product" }
        val dueDate = customer.dueDate.ifBlank { "N/A" }
        val name = customer.customerName.ifBlank { "Customer" }

        val bn = when (tone) {
            ReminderTone.GENTLE ->
                "আসসালামু আলাইকুম $name, আশা করি ভালো আছেন। $businessName থেকে বিনীত অনুরোধ—$desc এর বকেয়া $amount টাকা (শেষ তারিখ: $dueDate) পরিশোধের অনুরোধ রইলো। আগে পরিশোধ করে থাকলে এই বার্তাটি উপেক্ষা করুন। ধন্যবাদ।"
            ReminderTone.FIRM ->
                "আসসালামু আলাইকুম $name, $businessName থেকে জানানো হচ্ছে—$desc এর বকেয়া $amount টাকা (শেষ তারিখ: $dueDate) এখনো পরিশোধ হয়নি। অনুগ্রহ করে দ্রুত পরিশোধ করুন অথবা পেমেন্টের তারিখ জানিয়ে সহায়তা করুন।"
            ReminderTone.URGENT ->
                "আসসালামু আলাইকুম $name, এটি একটি জরুরি রিমাইন্ডার। $businessName থেকে নেওয়া $desc এর বকেয়া $amount টাকা $overdueDays দিন অতিক্রম করেছে (শেষ তারিখ: $dueDate)। আজই পরিশোধ/নিশ্চিত তারিখ জানানো জরুরি। প্রয়োজনে আংশিক পেমেন্টের ব্যবস্থাও করা যাবে।"
        }
        val en = when (tone) {
            ReminderTone.GENTLE ->
                "Hello $name, this is a friendly reminder from $businessName. Your due amount for $desc is $amount (due date: $dueDate). Please let us know once paid. Thank you."
            ReminderTone.FIRM ->
                "Hello $name, this is a reminder from $businessName. Your outstanding amount for $desc is $amount (due date: $dueDate). Please make the payment soon or confirm a payment date."
            ReminderTone.URGENT ->
                "Hello $name, urgent follow-up from $businessName. Your due of $amount for $desc is overdue by $overdueDays day(s) (due date: $dueDate). Please pay today or confirm a commitment time. Partial payment is also acceptable."
        }

        val message = when (language.lowercase(Locale.US)) {
            "bn", "bengali" -> bn
            "en", "english" -> en
            else -> "$bn\n\n$en"
        }
        return ReminderMessage(
            customerName = name,
            phone = customer.matchedPhone.ifBlank { customer.phone },
            message = message,
            tone = tone,
            overdueDays = overdueDays,
            remainingAmount = customer.remainingAmount
        )
    }

    fun buildReceiptMessage(
        customer: DueCustomerEntity,
        paidNow: Double,
        remainingAfterPayment: Double,
        language: String = "bn+en",
        businessName: String = "Roy Enterprise"
    ): String {
        val name = customer.customerName.ifBlank { "Customer" }
        val paid = formatMoney(paidNow)
        val remaining = formatMoney(remainingAfterPayment)
        val bn = "ধন্যবাদ $name। $businessName-এ আপনার $paid টাকা পেমেন্ট পাওয়া গেছে। বর্তমান বাকি: $remaining টাকা।"
        val en = "Thank you $name. We received your payment of $paid at $businessName. Remaining balance: $remaining."
        return when (language.lowercase(Locale.US)) {
            "bn" -> bn
            "en" -> en
            else -> "$bn\n\n$en"
        }
    }

    fun applyPartialPayment(customer: DueCustomerEntity, paidNow: Double): DueCustomerEntity {
        val safePaidNow = paidNow.coerceAtLeast(0.0)
        val newPaid = (customer.paidAmount + safePaidNow).coerceAtMost(max(customer.dueAmount, safePaidNow))
        val remaining = (customer.dueAmount - newPaid).coerceAtLeast(0.0)
        val status = when {
            remaining <= 0.0 -> "PAID"
            newPaid > 0.0 -> "PARTIAL"
            overdueDays(customer.dueDate) > 0 -> "OVERDUE"
            else -> "DUE"
        }
        return customer.copy(
            paidAmount = newPaid,
            remainingAmount = remaining,
            status = status,
            updatedAt = System.currentTimeMillis(),
            notes = appendNote(customer.notes, "Payment ${formatMoney(safePaidNow)} on ${today()}; remaining ${formatMoney(remaining)}")
        )
    }

    fun toneFor(overdueDays: Int, remainingAmount: Double): ReminderTone = when {
        overdueDays >= 7 || remainingAmount >= 50000 -> ReminderTone.URGENT
        overdueDays >= 1 -> ReminderTone.FIRM
        else -> ReminderTone.GENTLE
    }

    fun overdueDays(dueDate: String): Int {
        if (dueDate.isBlank()) return 0
        val formats = listOf("yyyy-MM-dd", "dd/MM/yyyy", "MM/dd/yyyy", "dd-MM-yyyy")
        val due = formats.firstNotNullOfOrNull { fmt ->
            runCatching { SimpleDateFormat(fmt, Locale.US).apply { isLenient = false }.parse(dueDate.trim()) }.getOrNull()
        } ?: return 0
        val diff = stripTime(Date()).time - stripTime(due).time
        val days = (diff / (24 * 60 * 60 * 1000)).toInt()
        return max(0, days)
    }

    // -------------------- Sending / queue safety --------------------

    fun canSendNow(policy: SafetyPolicy): Boolean {
        pruneOldSends()
        return sentTimestamps.size < policy.dailyMessageCap
    }

    fun remainingDailyQuota(policy: SafetyPolicy): Int {
        pruneOldSends()
        return (policy.dailyMessageCap - sentTimestamps.size).coerceAtLeast(0)
    }

    suspend fun awaitHumanLikeDelay(policy: SafetyPolicy) {
        val minMs = (policy.minDelaySeconds.coerceAtLeast(5) * 1000).toLong()
        val maxMs = (policy.maxDelaySeconds.coerceAtLeast(policy.minDelaySeconds) * 1000).toLong()
        val delayMs = if (maxMs <= minMs) minMs else Random.nextLong(minMs, maxMs + 1)
        delay(delayMs)
    }

    /**
     * Sends a message through the configured bridge endpoint.
     * Bridge contract (recommended): POST {bridgeUrl}/send { "phone": "...", "message": "...", "workspaceId": ... }
     * For WEBVIEW mode, use [buildWhatsAppSendIntent] / [buildWaMeUrl] for user-assisted send.
     */
    suspend fun sendViaBridge(bridgeUrl: String, phone: String, message: String, workspaceId: Long): SendResult =
        withContext(Dispatchers.IO) {
            if (bridgeUrl.isBlank()) return@withContext SendResult(false, "WhatsApp bridge URL is not configured")
            val payload = JSONObject().apply {
                put("phone", phone)
                put("message", message)
                put("workspaceId", workspaceId)
            }
            val req = Request.Builder()
                .url(bridgeUrl.trimEnd('/') + "/send")
                .addHeader("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            runCatching {
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) error("Bridge send failed ${resp.code}: ${body.take(300)}")
                    markSent()
                    SendResult(true, "Sent via bridge", usedBridge = true)
                }
            }.getOrElse { e -> SendResult(false, e.message ?: "Bridge send failed", usedBridge = true) }
        }

    fun buildWaMeUrl(phoneDigitsOrIntl: String, message: String): String {
        val phone = phoneDigitsOrIntl.filter { it.isDigit() }
        val encoded = URLEncoder.encode(message, Charsets.UTF_8.name())
        return "https://wa.me/$phone?text=$encoded"
    }

    fun buildWhatsAppSendIntent(phoneDigitsOrIntl: String, message: String): Intent {
        val uri = Uri.parse(buildWaMeUrl(phoneDigitsOrIntl, message))
        return Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage("com.whatsapp")
        }
    }

    fun markSent() {
        pruneOldSends()
        sentTimestamps += System.currentTimeMillis()
    }

    private fun pruneOldSends() {
        val startOfDay = stripTime(Date()).time
        sentTimestamps.removeAll { it < startOfDay }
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

    private fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    private fun formatMoney(amount: Double): String {
        val rounded = if (amount % 1.0 == 0.0) amount.toLong().toString() else String.format(Locale.US, "%.2f", amount)
        return "৳$rounded"
    }

    private fun appendNote(existing: String, note: String): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        val line = "[$stamp] $note"
        return if (existing.isBlank()) line else existing + "\n" + line
    }

    companion object {
        // Desktop Chrome UA helps WhatsApp Web render QR in WebView instead of redirecting to mobile page.
        const val WEBVIEW_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    }
}
