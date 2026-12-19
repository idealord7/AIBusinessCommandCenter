package com.royenterprise.aibusiness.ui.browser

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    viewModel: BrowserViewModel = hiltViewModel(),
    onOpenSettings: () -> Unit = {},
    onOpenAiChat: (url: String, title: String, pageContext: String) -> Unit = { _, _, _ -> }
) {
    val state by viewModel.state.collectAsState()
    val webViews = remember { mutableMapOf<String, WebView>() }
    var pageContext by remember { mutableStateOf("") }

    val activeWorkspaceId = state.activeWorkspace?.id ?: -1L
    val activeTab = state.tabs.firstOrNull { it.id == state.activeTabId } ?: state.tabs.first()
    val webViewKey = "${activeWorkspaceId}_${activeTab.id}"
    val activeWebView = webViews[webViewKey]

    // Handle terminal-requested actions
    LaunchedEffect(state.terminalRequestWaReload) {
        if (state.terminalRequestWaReload) {
            activeWebView?.reload()
            viewModel.consumeWaReload()
        }
    }
    LaunchedEffect(state.terminalPendingJs) {
        val js = state.terminalPendingJs ?: return@LaunchedEffect
        activeWebView?.evaluateJavascript(js) { result ->
            viewModel.appendTerminalLine("JS result: ${result ?: "null"}")
        } ?: viewModel.appendTerminalLine("No active WebView for JS.", "error")
        viewModel.consumeTerminalJs()
    }

    if (state.showTabsMenu) {
        ModalBottomSheet(onDismissRequest = { viewModel.toggleTabsMenu(false) }) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Social / Tabs", fontWeight = FontWeight.Bold)
                state.tabs.forEach { tab ->
                    OutlinedButton(onClick = { viewModel.selectTab(tab.id) }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (tab.id == state.activeTabId) "✓ ${tab.label}" else tab.label)
                    }
                }
                OutlinedButton(onClick = { viewModel.toggleTabsMenu(false); viewModel.toggleTerminal(true) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Add, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("New tab / command")
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (state.showTerminal) {
        TerminalSheet(state = state, viewModel = viewModel, onDismiss = { viewModel.toggleTerminal(false) })
    }

    Scaffold(
        topBar = {
            Surface(tonalElevation = 2.dp) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        WorkspacePill(
                            workspaces = state.workspaces.map { it.id to it.name },
                            activeId = state.activeWorkspace?.id,
                            onSelect = viewModel::switchWorkspace
                        )
                        OutlinedTextField(
                            value = state.urlInput,
                            onValueChange = viewModel::setUrlInput,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            singleLine = true,
                            placeholder = { Text("Search or URL", maxLines = 1) },
                            trailingIcon = {
                                IconButton(onClick = { viewModel.openUrlOrSearch(state.urlInput) }) {
                                    Icon(Icons.Default.Search, contentDescription = "Go")
                                }
                            }
                        )
                        IconButton(onClick = { viewModel.toggleTabsMenu(true) }) { Icon(Icons.Default.Language, contentDescription = "Social tabs") }
                        IconButton(onClick = { viewModel.toggleTerminal(true) }) { Icon(Icons.Default.Terminal, contentDescription = "Terminal") }
                        FilledTonalButton(onClick = { onOpenAiChat(state.currentUrl, state.pageTitle, pageContext) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp), modifier = Modifier.height(34.dp)) {
                            Icon(Icons.Default.SmartToy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("AI")
                        }
                        IconButton(onClick = onOpenSettings) { Icon(Icons.Default.Settings, contentDescription = "Settings") }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(activeTab.label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                        state.workspaces.take(2).forEach { ws ->
                            val active = ws.id == state.activeWorkspace?.id
                            Text("${ws.name.take(10)}:${if (active) "Active" else ws.lastBackgroundStatus}", style = MaterialTheme.typography.labelSmall, color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { activeWebView?.reload() }, modifier = Modifier.size(28.dp)) { Icon(Icons.Default.Refresh, contentDescription = "Reload", modifier = Modifier.size(18.dp)) }
                        IconButton(onClick = {
                            val wv = activeWebView ?: return@IconButton
                            captureAndAnalyze(wv, state.currentUrl, state.pageTitle, viewModel) { pageContext = it }
                        }, modifier = Modifier.size(28.dp)) { Icon(Icons.Default.Visibility, contentDescription = "Analyze", modifier = Modifier.size(18.dp)) }
                    }
                    if (state.detectedGithubRepo.isNotBlank() && state.detectedGithubRepo != state.connectedGithubRepo) {
                        AssistChip(onClick = { viewModel.connectDetectedGithubRepo() }, label = { Text("Connect GitHub to AI: ${state.detectedGithubRepo}") })
                    } else if (state.connectedGithubRepo.isNotBlank()) {
                        Text("GitHub connected: ${state.connectedGithubRepo}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        },
        floatingActionButton = {
            if (!state.showBrainSheet) {
                SmallFloatingActionButton(onClick = { viewModel.toggleBrainSheet(true) }) {
                    Icon(Icons.Default.SmartToy, contentDescription = "Open Main Brain")
                }
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            AgentControlBar(
                state = state,
                onStartPublish = { viewModel.startPublishAssistPlan() },
                onStartEngage = { viewModel.startEngageSeoPlan(); viewModel.toggleEngageSeoMode(true) },
                onStop = { viewModel.stopAgent() },
                onTakeControl = { viewModel.pauseAgentForManualControl() },
                onResume = { viewModel.resumeAgent() }
            )
            if (state.pageProgress in 1..99) {
                LinearProgressIndicator(progress = { state.pageProgress / 100f }, modifier = Modifier.fillMaxWidth())
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                key(webViewKey) {
                    BrowserWebView(
                        webViewKey = webViewKey,
                        homeUrl = activeTab.homeUrl,
                        requestedUrl = state.pendingOpenUrl,
                        webViews = webViews,
                        onRequestedUrlConsumed = { viewModel.consumePendingOpenUrl() },
                        onUrlChanged = { viewModel.updateUrl(it) },
                        onTitleChanged = { viewModel.updateTitle(it) },
                        onProgressChanged = { viewModel.updateProgress(it) },
                        onPageContext = { pageContext = it }
                    )
                }
            }
            if (state.showBrainSheet) {
                MainBrainPanel(
                    state = state,
                    onInputChange = viewModel::setBrainInput,
                    onSend = {
                        val ctx = "URL: ${state.currentUrl}\nTitle: ${state.pageTitle}\nConnectedGitHub: ${state.connectedGithubRepo}\nPage text: ${pageContext.take(1200)}"
                        viewModel.sendBrainCommand(ctx)
                    },
                    onClose = { viewModel.toggleBrainSheet(false) }
                )
            }
        }
    }
}

private fun normalizeForGo(input: String): String {
    val trimmed = input.trim()
    if (trimmed.isBlank()) return "https://www.google.com/"
    val looksLikeUrl = trimmed.startsWith("http://") || trimmed.startsWith("https://") || (trimmed.contains(".") && !trimmed.contains(" "))
    return if (looksLikeUrl) (if (trimmed.startsWith("http")) trimmed else "https://$trimmed")
    else "https://www.google.com/search?q=${android.net.Uri.encode(trimmed)}"
}

@Composable
private fun WorkspacePill(workspaces: List<Pair<Long, String>>, activeId: Long?, onSelect: (Long) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        AssistChip(onClick = { expanded = true }, label = { Text(workspaces.firstOrNull { it.first == activeId }?.second?.take(10) ?: "Workspace") })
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
    webViewKey: String,
    homeUrl: String,
    requestedUrl: String?,
    webViews: MutableMap<String, WebView>,
    onRequestedUrlConsumed: () -> Unit,
    onUrlChanged: (String) -> Unit,
    onTitleChanged: (String) -> Unit,
    onProgressChanged: (Int) -> Unit,
    onPageContext: (String) -> Unit
) {
    AndroidView(
        factory = { context ->
            webViews.getOrPut(webViewKey) {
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
                    settings.userAgentString = if (webViewKey.contains("_whatsapp") || homeUrl.contains("web.whatsapp.com"))
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
                    else "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) { onProgressChanged(newProgress) }
                        override fun onReceivedTitle(view: WebView?, title: String?) { onTitleChanged(title.orEmpty()) }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                            onUrlChanged(loadedUrl.orEmpty())
                            view?.evaluateJavascript("(function(){try{return JSON.stringify({title:document.title,url:location.href,text:document.body?document.body.innerText.slice(0,2500):''});}catch(e){return '{}';}})()") { raw ->
                                onPageContext(raw?.trim('"')?.replace("\\n", "\n")?.replace("\\\"", "\"") ?: "")
                            }
                        }
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false
                    }
                    loadUrl(homeUrl)
                }
            }
        },
        update = { webView ->
            webViews[webViewKey] = webView
            if (webView.url.isNullOrBlank()) webView.loadUrl(homeUrl)
            if (!requestedUrl.isNullOrBlank() && webView.url != requestedUrl) {
                webView.loadUrl(requestedUrl)
                onRequestedUrlConsumed()
            }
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
    } catch (_: Throwable) { }
}

@Composable
private fun MainBrainPanel(state: BrowserUiState, onInputChange: (String) -> Unit, onSend: () -> Unit, onClose: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp), shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Main Brain", fontWeight = FontWeight.SemiBold)
                IconButton(onClick = onClose, modifier = Modifier.size(28.dp)) { Icon(Icons.Default.Close, contentDescription = "Close") }
            }
            LazyColumn(modifier = Modifier.weight(1f, fill = false).heightIn(max = 110.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(state.brainMessages.takeLast(4)) { msg ->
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
private fun AgentControlBar(
    state: BrowserUiState,
    onStartPublish: () -> Unit,
    onStartEngage: () -> Unit,
    onStop: () -> Unit,
    onTakeControl: () -> Unit,
    onResume: () -> Unit
) {
    Surface(tonalElevation = 1.dp, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val status = when {
                state.agentRunning && state.agentPaused -> "Paused: ${state.agentStep}"
                state.agentRunning -> "Working: ${state.agentStep}"
                state.engageSeoMode -> "Idle • Engage & SEO ready"
                else -> "Idle"
            }
            Column(Modifier.weight(1f)) {
                Text(status, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                if (state.agentPlanName.isNotBlank()) {
                    Text(state.agentPlanName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
            if (!state.agentRunning) {
                TextButton(onClick = onStartPublish, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Publish", style = MaterialTheme.typography.labelSmall) }
                TextButton(onClick = onStartEngage, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Engage", style = MaterialTheme.typography.labelSmall) }
            } else {
                if (state.agentPaused) {
                    FilledTonalButton(onClick = onResume, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.height(30.dp)) { Text("Resume AI", style = MaterialTheme.typography.labelSmall) }
                } else {
                    OutlinedButton(onClick = onTakeControl, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.height(30.dp)) { Text("Take control", style = MaterialTheme.typography.labelSmall) }
                }
                TextButton(onClick = onStop, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Stop", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TerminalSheet(state: BrowserUiState, viewModel: BrowserViewModel, onDismiss: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Terminal (${state.activeWorkspace?.name ?: "workspace"})", fontWeight = FontWeight.Bold)
                Row {
                    TextButton(onClick = {
                        val text = state.terminalLines.joinToString("\n") { it.text }
                        clipboard.setText(AnnotatedString(text))
                        viewModel.appendTerminalLine("Terminal output copied.", "out")
                    }) { Text("Copy") }
                    TextButton(onClick = { viewModel.clearTerminal() }) { Text("Clear") }
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
            }
            Text("Commands: help, brain, github connect/status, open, sync sheets/catalog, status, logs, wa status/reload, js, bridge", style = MaterialTheme.typography.labelSmall)
            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 260.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(state.terminalLines.takeLast(100)) { line ->
                    val color = when (line.type) { "error" -> MaterialTheme.colorScheme.error; "in" -> MaterialTheme.colorScheme.primary; else -> MaterialTheme.colorScheme.onSurface }
                    Text(line.text, style = MaterialTheme.typography.bodySmall, color = color)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = state.terminalInput, onValueChange = viewModel::setTerminalInput, modifier = Modifier.weight(1f), label = { Text("Terminal command") }, singleLine = true)
                Button(onClick = { viewModel.runTerminalCommand() }) { Text("Run") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = state.bridgeUrl, onValueChange = viewModel::setBridgeUrl, modifier = Modifier.weight(1f), label = { Text("Bridge /exec URL (optional)") }, singleLine = true)
            }
            Text("Safety: API keys/tokens are redacted in terminal output. JS/bridge actions are explicit commands.", style = MaterialTheme.typography.labelSmall)
            Spacer(Modifier.height(12.dp))
        }
    }
}
