package com.royenterprise.aibusiness.ui.screens.social

import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import com.royenterprise.aibusiness.data.local.db.entity.ScheduledPostEntity
import com.royenterprise.aibusiness.integrations.whatsapp.WhatsAppSessionManager

@Composable
fun SocialScreen(viewModel: SocialViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    var platform by remember { mutableStateOf("Facebook") }
    var bridgeUrl by remember(state.whatsappState.bridgeUrl) { mutableStateOf(state.whatsappState.bridgeUrl) }
    var hour by remember(state.workspace?.dailyReminderHour) { mutableStateOf((state.workspace?.dailyReminderHour ?: 9).toString()) }
    var minute by remember(state.workspace?.dailyReminderMinute) { mutableStateOf((state.workspace?.dailyReminderMinute ?: 0).toString()) }
    val context = LocalContext.current

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) viewModel.analyzeScreenshot(uri, platform)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Social & Automation", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(state.workspace?.let { "Workspace: ${it.name}" } ?: "No active workspace", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        if (state.message.isNotBlank()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Text(state.message, modifier = Modifier.padding(12.dp))
                }
            }
        }

        item {
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("WhatsApp Session (QR Login)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Mode: ${state.whatsappState.mode} • State: ${state.whatsappState.state}", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = state.whatsappState.mode == WhatsAppSessionManager.SessionMode.WEBVIEW, onClick = { viewModel.setWhatsAppMode(WhatsAppSessionManager.SessionMode.WEBVIEW) }, label = { Text("WebView QR") })
                        FilterChip(selected = state.whatsappState.mode == WhatsAppSessionManager.SessionMode.BRIDGE, onClick = { viewModel.setWhatsAppMode(WhatsAppSessionManager.SessionMode.BRIDGE) }, label = { Text("Bridge") })
                    }
                    if (state.whatsappState.mode == WhatsAppSessionManager.SessionMode.BRIDGE) {
                        OutlinedTextField(bridgeUrl, { bridgeUrl = it }, label = { Text("Bridge URL (e.g. http://10.0.2.2:3000)") }, modifier = Modifier.fillMaxWidth())
                        Button(onClick = { viewModel.setBridgeUrl(bridgeUrl) }) { Text("Save Bridge URL") }
                        Text("Bridge mode expects POST /send with {phone,message,workspaceId}. Use this for Baileys/Node WhatsApp Web sessions.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("Scan the QR code below with WhatsApp > Linked Devices. Session cookies/local storage persist in this WebView.", style = MaterialTheme.typography.bodySmall)
                    if (state.whatsappState.lastError.isNotBlank()) {
                        Text("Error: ${state.whatsappState.lastError}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                        WhatsAppWebViewCard(viewModel.whatsAppSessionManager)
                    }
                }
            }
        }

        item {
            AccountManagerCard(
                accounts = state.connectedAccounts,
                onSave = viewModel::saveConnectedAccount,
                onActive = viewModel::markAccountActive,
                onTest = viewModel::testAccount,
                onNeedsLogin = viewModel::markAccountNeedsLogin,
                onDelete = viewModel::deleteAccount
            )
        }

        item {
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Analytics / Screen Analysis", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Facebook", "Instagram", "YouTube").forEach { p ->
                            FilterChip(selected = platform == p, onClick = { platform = p }, label = { Text(p) })
                        }
                    }
                    Button(onClick = { imagePicker.launch("image/*") }, enabled = !state.isLoading) {
                        Text(if (state.isLoading) "Analyzing..." else "Pick Screenshot & Analyze")
                    }
                    if (state.analysisResult.isNotBlank()) {
                        OutlinedTextField(
                            value = state.analysisResult,
                            onValueChange = {},
                            label = { Text("AI Insights") },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 6,
                            readOnly = true
                        )
                    }
                }
            }
        }

        item {
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Daily Autonomous Scheduler", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Runs daily: pick product, generate content, queue posts, and send morning briefing notification.", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(hour, { hour = it.filter(Char::isDigit).take(2) }, label = { Text("Hour (0-23)") }, modifier = Modifier.weight(1f))
                        OutlinedTextField(minute, { minute = it.filter(Char::isDigit).take(2) }, label = { Text("Minute") }, modifier = Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { viewModel.scheduleDaily(hour.toIntOrNull() ?: 9, minute.toIntOrNull() ?: 0) }) { Text("Save Schedule") }
                        OutlinedButton(onClick = viewModel::runNow) { Text("Run Now") }
                    }
                }
            }
        }

        item { Text("Content Queue", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
        if (state.posts.isEmpty()) {
            item { Text("No scheduled posts yet. Daily scheduler or Studio will create drafts here.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            items(state.posts, key = { it.id }) { post ->
                PostRow(post = post, onApprove = { viewModel.approvePost(post) }, onMarkPosted = { viewModel.markPosted(post) }, onDelete = { viewModel.deletePost(post) })
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun WhatsAppWebViewCard(manager: WhatsAppSessionManager) {
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    val waState by manager.state.collectAsState()
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                when (waState.state) {
                    WhatsAppSessionManager.SessionState.AUTHENTICATED -> "Connected to WhatsApp Web session."
                    WhatsAppSessionManager.SessionState.QR_READY -> "QR ready — scan from Linked Devices."
                    WhatsAppSessionManager.SessionState.LOADING -> "Loading WhatsApp Web..."
                    WhatsAppSessionManager.SessionState.ERROR -> "Connection error. Reload or reset session."
                    WhatsAppSessionManager.SessionState.DISCONNECTED -> "Disconnected."
                },
                style = MaterialTheme.typography.bodySmall
            )
            Text("URL: ${waState.currentUrl.ifBlank { "https://web.whatsapp.com" }}", style = MaterialTheme.typography.bodySmall)
            Text("Progress: ${waState.progress}%", style = MaterialTheme.typography.bodySmall)
            if (waState.lastError.isNotBlank()) {
                Text("Error: ${waState.lastError}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        manager.configureWebView(this)
                        manager.loadWhatsAppWeb(this)
                        webViewRef = this
                    }
                },
                modifier = Modifier.fillMaxWidth().height(420.dp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { webViewRef?.reload() }) { Text("Reload") }
                OutlinedButton(onClick = { webViewRef?.let { manager.clearSession(it); manager.loadWhatsAppWeb(it) } }) { Text("Reset Session") }
            }
            Text("If QR is blank/blocked, use Bridge mode. WhatsApp Web may restrict embedded WebViews on some devices.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun PostRow(
    post: ScheduledPostEntity,
    onApprove: () -> Unit,
    onMarkPosted: () -> Unit,
    onDelete: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(post.title.ifBlank { post.platform }, fontWeight = FontWeight.SemiBold)
            Text("${post.platform} • ${post.status}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Stage: ${post.pipelineStage} • Quality: ${post.qualityStatus}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            if (post.caption.isNotBlank()) Text(post.caption.take(160) + if (post.caption.length > 160) "..." else "", style = MaterialTheme.typography.bodySmall)
            if (post.qualityReport.isNotBlank()) Text(post.qualityReport.take(180), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (post.status == "PENDING_APPROVAL" || post.status == "DRAFT") {
                    Button(onClick = onApprove) { Text("Approve") }
                }
                OutlinedButton(onClick = onMarkPosted) { Text("Mark Posted") }
                TextButton(onClick = onDelete) { Text("Delete") }
            }
        }
    }
}
 

@Composable
private fun AccountManagerCard(
    accounts: List<com.royenterprise.aibusiness.data.local.db.entity.ConnectedAccountEntity>,
    onSave: (existingId: Long?, platform: String, label: String, accountId: String, tokenOrNote: String, sessionMode: String) -> Unit,
    onActive: (com.royenterprise.aibusiness.data.local.db.entity.ConnectedAccountEntity) -> Unit,
    onTest: (com.royenterprise.aibusiness.data.local.db.entity.ConnectedAccountEntity) -> Unit,
    onNeedsLogin: (com.royenterprise.aibusiness.data.local.db.entity.ConnectedAccountEntity) -> Unit,
    onDelete: (com.royenterprise.aibusiness.data.local.db.entity.ConnectedAccountEntity) -> Unit
) {
    var editingId by remember { mutableStateOf<Long?>(null) }
    var platform by remember { mutableStateOf("FACEBOOK_PAGE") }
    var label by remember { mutableStateOf("") }
    var accountId by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf("OAUTH") }
    var loginUrl by remember { mutableStateOf<String?>(null) }
    val platforms = listOf("FACEBOOK_PAGE", "INSTAGRAM", "YOUTUBE", "WHATSAPP")

    if (loginUrl != null) {
        AlertDialog(
            onDismissRequest = { loginUrl = null },
            confirmButton = { TextButton(onClick = { loginUrl = null }) { Text("Done") } },
            title = { Text("Interactive Login") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Sign in, then return and save token/page/channel ID if needed.", style = MaterialTheme.typography.bodySmall)
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.databaseEnabled = true
                                settings.loadsImagesAutomatically = true
                                settings.userAgentString = com.royenterprise.aibusiness.integrations.whatsapp.WhatsAppSessionManager.WEBVIEW_USER_AGENT
                                CookieManager.getInstance().setAcceptCookie(true)
                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                webChromeClient = WebChromeClient()
                                webViewClient = WebViewClient()
                                loadUrl(loginUrl!!)
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(420.dp)
                    )
                }
            }
        )
    }

    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Multi-Account Manager (per workspace)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Add/switch/remove FB Pages, Instagram, YouTube channels, and WhatsApp sessions for the active workspace.", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                platforms.forEach { p ->
                    FilterChip(selected = platform == p, onClick = { platform = p }, label = { Text(p.take(4)) })
                }
            }
            OutlinedTextField(label, { label = it }, label = { Text("Account label (e.g. Roy Enterprise Page 1)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(accountId, { accountId = it }, label = { Text("Page/Account/Channel ID or handle") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(token, { token = it }, label = { Text("Token / session note (optional)") }, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("OAUTH", "WEBVIEW", "MANUAL", "BRIDGE").forEach { m ->
                    FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m.take(4)) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    onSave(editingId, platform, label, accountId, token, mode)
                    editingId = null; label = ""; accountId = ""; token = ""
                }) { Text(if (editingId == null) "Save Account" else "Update Account") }
                if (mode == "OAUTH" || mode == "WEBVIEW") {
                    OutlinedButton(onClick = {
                        loginUrl = when (platform) {
                            "FACEBOOK_PAGE", "INSTAGRAM" -> "https://www.facebook.com/login.php"
                            "YOUTUBE" -> "https://accounts.google.com/ServiceLogin?service=youtube"
                            "WHATSAPP" -> "https://web.whatsapp.com"
                            else -> "https://www.google.com"
                        }
                    }) { Text("Open Login") }
                }
            }

            if (accounts.isEmpty()) {
                Text("No connected accounts yet for this workspace.", style = MaterialTheme.typography.bodySmall)
            } else {
                accounts.forEach { account ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("${account.platform} • ${account.accountLabel}", fontWeight = FontWeight.SemiBold)
                            Text("ID: ${account.accountIdOrHandle.ifBlank { "-" }} • Status: ${account.status} • Mode: ${account.sessionMode}", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { onActive(account) }) { Text("Active") }
                                OutlinedButton(onClick = { onTest(account) }) { Text("Test") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    editingId = account.id
                                    platform = account.platform
                                    label = account.accountLabel
                                    accountId = account.accountIdOrHandle
                                    token = account.accessToken
                                    mode = account.sessionMode.ifBlank { "MANUAL" }
                                }) { Text("Edit") }
                                OutlinedButton(onClick = { onNeedsLogin(account) }) { Text("Needs Login") }
                                TextButton(onClick = { onDelete(account) }) { Text("Delete") }
                            }
                        }
                    }
                }
            }
        }
    }
}
