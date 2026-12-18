package com.royenterprise.aibusiness.ui.browser

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(viewModel: BrowserViewModel = hiltViewModel(), onOpenSettings: () -> Unit = {}) {
    val state by viewModel.state.collectAsState()
    val webViews = remember { mutableMapOf<String, WebView>() }
    var pageContext by remember { mutableStateOf("") }
    var customUrl by remember { mutableStateOf("") }
    var showCustomUrlDialog by remember { mutableStateOf(false) }

    val activeWorkspaceId = state.activeWorkspace?.id ?: -1L
    val activeTab = state.tabs.firstOrNull { it.id == state.activeTabId } ?: state.tabs.first()
    val webViewKey = "${activeWorkspaceId}_${activeTab.id}"

    if (state.showSettings) {
        SettingsVaultSheet(
            onDismiss = { viewModel.toggleSettings(false) },
            providerSummaries = state.providerSummaries
        )
    }

    if (showCustomUrlDialog) {
        AlertDialog(
            onDismissRequest = { showCustomUrlDialog = false },
            title = { Text("Open URL / Sheet tab") },
            text = {
                OutlinedTextField(
                    value = customUrl,
                    onValueChange = { customUrl = it },
                    label = { Text("https://... or Google Sheet URL") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (customUrl.isNotBlank()) {
                        viewModel.addCustomTab(customUrl.trim())
                        customUrl = ""
                        showCustomUrlDialog = false
                    }
                }) { Text("Open") }
            },
            dismissButton = { TextButton(onClick = { showCustomUrlDialog = false }) { Text("Cancel") } }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("AI Browser", fontWeight = FontWeight.Bold)
                        Text(
                            state.activeWorkspace?.name ?: "No workspace selected",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                },
                actions = {
                    WorkspaceSwitcherAction(
                        workspaces = state.workspaces.map { it.id to it.name },
                        activeId = state.activeWorkspace?.id,
                        onSelect = viewModel::switchWorkspace
                    )
                    IconButton(onClick = { viewModel.toggleBrainSheet(!state.showBrainSheet) }) {
                        Icon(Icons.Default.SmartToy, contentDescription = "Main Brain")
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            ScrollableTabRow(selectedTabIndex = state.tabs.indexOfFirst { it.id == state.activeTabId }.coerceAtLeast(0), edgePadding = 8.dp) {
                state.tabs.forEach { tab ->
                    Tab(
                        selected = tab.id == state.activeTabId,
                        onClick = { viewModel.selectTab(tab.id) },
                        text = { Text(tab.label, maxLines = 1) }
                    )
                }
                Tab(selected = false, onClick = { showCustomUrlDialog = true }, text = { Text("+") }, icon = { Icon(Icons.Default.Add, contentDescription = "Add tab") })
            }

            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                state.workspaces.take(3).forEach { ws ->
                    val active = ws.id == state.activeWorkspace?.id
                    Text(
                        "${ws.name.take(12)}:${if (active) "Active" else ws.lastBackgroundStatus}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(state.currentUrl.take(60), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 1)
                IconButton(onClick = { webViews[webViewKey]?.reload() }) { Icon(Icons.Default.Refresh, contentDescription = "Reload") }
                IconButton(onClick = {
                    val wv = webViews[webViewKey] ?: return@IconButton
                    captureAndAnalyze(wv, state.currentUrl, state.pageTitle, viewModel) { pageContext = it }
                }) { Icon(Icons.Default.Visibility, contentDescription = "Analyze screen") }
            }
            if (state.pageProgress in 1..99) {
                LinearProgressIndicator(progress = { state.pageProgress / 100f }, modifier = Modifier.fillMaxWidth())
            }

            Box(Modifier.fillMaxWidth().weight(1f)) {
                BrowserWebView(
                    key = webViewKey,
                    url = activeTab.homeUrl,
                    webViews = webViews,
                    onUrlChanged = { viewModel.updateUrl(it) },
                    onTitleChanged = { viewModel.updateTitle(it) },
                    onProgressChanged = { viewModel.updateProgress(it) },
                    onPageContext = { pageContext = it }
                )
            }

            if (state.showBrainSheet) {
                MainBrainPanel(
                    state = state,
                    onInputChange = viewModel::setBrainInput,
                    onSend = {
                        val ctx = "URL: ${state.currentUrl}\nTitle: ${state.pageTitle}\nPage text: ${pageContext.take(1500)}"
                        viewModel.sendBrainCommand(ctx)
                    },
                    onClose = { viewModel.toggleBrainSheet(false) }
                )
            }
        }
    }
}

@Composable
private fun WorkspaceSwitcherAction(workspaces: List<Pair<Long, String>>, activeId: Long?, onSelect: (Long) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }) { Text(workspaces.firstOrNull { it.first == activeId }?.second?.take(14) ?: "Workspace") }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            workspaces.forEach { (id, name) ->
                DropdownMenuItem(text = { Text(if (id == activeId) "✓ $name" else name) }, onClick = { expanded = false; onSelect(id) })
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun BrowserWebView(
    key: String,
    url: String,
    webViews: MutableMap<String, WebView>,
    onUrlChanged: (String) -> Unit,
    onTitleChanged: (String) -> Unit,
    onProgressChanged: (Int) -> Unit,
    onPageContext: (String) -> Unit
) {
    AndroidView(
        factory = { context ->
            webViews.getOrPut(key) {
                WebView(context).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    settings.loadsImagesAutomatically = true
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.setSupportZoom(true)
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.userAgentString = "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
                    // WhatsApp web needs desktop UA; tab-specific override handled by load.
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) { onProgressChanged(newProgress) }
                        override fun onReceivedTitle(view: WebView?, title: String?) { onTitleChanged(title.orEmpty()) }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                            onUrlChanged(loadedUrl.orEmpty())
                            view?.evaluateJavascript("(function(){try{return JSON.stringify({title:document.title,url:location.href,text:document.body?document.body.innerText.slice(0,3000):''});}catch(e){return '{}';}})()") { raw ->
                                onPageContext(raw?.trim('"')?.replace("\\n", "\n")?.replace("\\\"", "\"") ?: "")
                            }
                        }
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false
                    }
                    // Use desktop UA for WhatsApp web tab key
                    if (key.endsWith("_whatsapp") || url.contains("web.whatsapp.com")) {
                        settings.userAgentString = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
                    }
                    loadUrl(url)
                }
            }
        },
        update = { webView ->
            webViews[key] = webView
            if (webView.url.isNullOrBlank()) webView.loadUrl(url)
        },
        modifier = Modifier.fillMaxSize()
    )
}

private fun captureAndAnalyze(webView: WebView, url: String, title: String, viewModel: BrowserViewModel, onContext: (String) -> Unit) {
    try {
        val bitmap = Bitmap.createBitmap(webView.width.coerceAtLeast(1), webView.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        webView.draw(canvas)
        val context = "URL: $url\nTitle: $title"
        onContext(context)
        viewModel.analyzePageScreenshot(bitmap, context)
    } catch (_: Throwable) {
        // ignore capture failures
    }
}

@Composable
private fun MainBrainPanel(
    state: BrowserUiState,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onClose: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Main Brain (controls sub-brains)", fontWeight = FontWeight.SemiBold)
                TextButton(onClick = onClose) { Text("Hide") }
            }
            LazyColumn(modifier = Modifier.weight(1f, fill = false).heightIn(max = 140.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(state.brainMessages.takeLast(6)) { msg ->
                    Text(if (msg.role == "user") "You: ${msg.text}" else msg.text, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (state.subBrainStatuses.isNotEmpty()) {
                Text("Sub-brains: " + state.subBrainStatuses.joinToString { "${it.subBrainName.substringBefore(" Sub")}=${it.status}" }, style = MaterialTheme.typography.labelSmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = state.brainInput, onValueChange = onInputChange, modifier = Modifier.weight(1f), label = { Text("Command Main Brain...") }, maxLines = 2)
                Button(onClick = onSend, enabled = !state.brainThinking) { Text(if (state.brainThinking) "..." else "Send") }
            }
        }
    }
}

@Composable
private fun SettingsVaultSheet(onDismiss: () -> Unit, providerSummaries: Map<String, String>) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text("Settings / Vault (compact)") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Text("BYOK API / integrations status", fontWeight = FontWeight.SemiBold) }
                if (providerSummaries.isEmpty()) {
                    item { Text("No provider status available. Open full Settings screen in previous build or configure via vault.") }
                } else {
                    items(providerSummaries.entries.toList()) { (k, v) -> Text("$k: $v", style = MaterialTheme.typography.bodySmall) }
                }
                item { Text("Full workspace/sheet/brain-rules editing remains available in codebase settings modules and can be reopened as a drawer in next iteration.", style = MaterialTheme.typography.bodySmall) }
            }
        }
    )
}
