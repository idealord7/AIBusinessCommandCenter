package com.royenterprise.aibusiness.ui.browser

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.ui.text.style.TextOverflow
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
    val activeTab = state.tabs.firstOrNull { it.id == state.activeTabId } ?: state.tabs.firstOrNull()
    val webViewKey = "${activeWorkspaceId}_${activeTab?.id ?: "none"}"
    val activeWebView = webViews[webViewKey]
    val activeMode = state.tabAiModes[state.activeTabId] ?: TabAiMode.TAPPED_IN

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
        TabsSheet(
            state = state,
            activeMode = activeMode,
            onDismiss = { viewModel.toggleTabsMenu(false) },
            onSelect = { viewModel.selectTab(it) },
            onAdd = { name, url, save -> viewModel.addCustomTab(name, url, save) },
            onDelete = { viewModel.deleteCustomTab(it) },
            onSetMode = { tabId, mode -> viewModel.setTabAiMode(tabId, mode) }
        )
    }

    if (state.showTerminal) {
        TerminalSheet(state = state, viewModel = viewModel, onDismiss = { viewModel.toggleTerminal(false) })
    }

    Scaffold(
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            Surface(tonalElevation = 2.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WorkspacePill(
                        workspaces = state.workspaces.map { it.id to it.name },
                        activeId = state.activeWorkspace?.id,
                        onSelect = viewModel::switchWorkspace
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = activeTab?.label ?: "No tab",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (activeMode == TabAiMode.AI_ACTIVE) "AI Active" else "Tapped-In Only",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (activeMode == TabAiMode.AI_ACTIVE) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    FilledTonalButton(onClick = { viewModel.toggleTabsMenu(true) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp), modifier = Modifier.height(32.dp)) {
                        Text("[${state.tabs.size}]")
                    }
                    IconButton(onClick = { viewModel.toggleTerminal(true) }, modifier = Modifier.size(34.dp)) { Icon(Icons.Default.Terminal, contentDescription = "Terminal") }
                    FilledTonalButton(onClick = { onOpenAiChat(state.currentUrl, state.pageTitle, pageContext) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp), modifier = Modifier.height(32.dp)) {
                        Icon(Icons.Default.SmartToy, contentDescription = null, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(4.dp)); Text("AI")
                    }
                    IconButton(onClick = onOpenSettings, modifier = Modifier.size(34.dp)) { Icon(Icons.Default.Settings, contentDescription = "Settings") }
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
                activeMode = activeMode,
                onTakeControl = { viewModel.toggleActiveTabAiControl() },
                onStop = { viewModel.stopAgent() },
                onResume = { if (state.agentRunning) viewModel.resumeAgent() else { viewModel.setTabAiMode(state.activeTabId, TabAiMode.AI_ACTIVE); viewModel.startPublishAssistPlan() } }
            )
            if (state.pageProgress in 1..99) {
                LinearProgressIndicator(progress = { state.pageProgress / 100f }, modifier = Modifier.fillMaxWidth())
            }
            if (state.detectedGithubRepo.isNotBlank() && state.detectedGithubRepo != state.connectedGithubRepo) {
                AssistChip(onClick = { viewModel.connectDetectedGithubRepo() }, label = { Text("Connect GitHub to AI: ${state.detectedGithubRepo}") }, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                if (activeTab != null) {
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
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("No tab open. Use Tabs to add one.")
                    }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TabsSheet(
    state: BrowserUiState,
    activeMode: TabAiMode,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    onAdd: (name: String, url: String, save: Boolean) -> Unit,
    onDelete: (String) -> Unit,
    onSetMode: (String, TabAiMode) -> Unit
) {
    var showAdd by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var save by remember { mutableStateOf(true) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Tab Group (${state.tabs.size})", fontWeight = FontWeight.Bold)
                TextButton(onClick = { showAdd = !showAdd }) { Icon(Icons.Default.Add, contentDescription = null); Spacer(Modifier.width(4.dp)); Text("New Tab") }
            }
            LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.tabs, key = { it.id }) { tab ->
                    val mode = state.tabAiModes[tab.id] ?: TabAiMode.TAPPED_IN
                    val selected = tab.id == state.activeTabId
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { onSelect(tab.id) },
                        colors = CardDefaults.cardColors(containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(tab.label, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                if (tab.isCustom) {
                                    IconButton(onClick = { onDelete(tab.id) }, modifier = Modifier.size(24.dp)) { Icon(Icons.Default.Close, contentDescription = "Close tab", modifier = Modifier.size(16.dp)) }
                                }
                            }
                            Text(tab.homeUrl.removePrefix("https://").removePrefix("http://").take(28), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                AssistChip(
                                    onClick = { onSetMode(tab.id, if (mode == TabAiMode.AI_ACTIVE) TabAiMode.TAPPED_IN else TabAiMode.AI_ACTIVE) },
                                    label = { Text(if (mode == TabAiMode.AI_ACTIVE) "AI Active" else "Manual", maxLines = 1) }
                                )
                            }
                        }
                    }
                }
            }
            if (showAdd) {
                Card {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(name, { name = it }, label = { Text("Platform / Tab Name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(url, { url = it }, label = { Text("Custom URL or Search Query") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = save, onCheckedChange = { save = it })
                            Text("Save as workspace platform tab", style = MaterialTheme.typography.bodySmall)
                        }
                        Button(onClick = {
                            if (url.isNotBlank()) {
                                onAdd(name, url, save)
                                name = ""; url = ""; showAdd = false
                            }
                        }) { Text("Open / Save") }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun WorkspacePill(workspaces: List<Pair<Long, String>>, activeId: Long?, onSelect: (Long) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        AssistChip(onClick = { expanded = true }, label = { Text(workspaces.firstOrNull { it.first == activeId }?.second?.take(14) ?: "Workspace", maxLines = 1) })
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
    activeMode: TabAiMode,
    onTakeControl: () -> Unit,
    onStop: () -> Unit,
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
                activeMode == TabAiMode.AI_ACTIVE -> "AI Active for this tab"
                else -> "Tapped-in only (manual)"
            }
            Column(Modifier.weight(1f)) {
                Text(status, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (state.agentPlanName.isNotBlank()) {
                    Text(state.agentPlanName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
            if (state.agentRunning && !state.agentPaused) {
                OutlinedButton(onClick = onTakeControl, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.height(30.dp)) { Text("Take control", style = MaterialTheme.typography.labelSmall) }
                TextButton(onClick = onStop, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Stop", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
            } else if (state.agentRunning && state.agentPaused) {
                FilledTonalButton(onClick = onResume, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.height(30.dp)) { Text("Resume AI", style = MaterialTheme.typography.labelSmall) }
                TextButton(onClick = onStop, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Stop", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
            } else {
                FilledTonalButton(onClick = onResume, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.height(30.dp)) { Text("Take AI Control", style = MaterialTheme.typography.labelSmall) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TerminalSheet(state: BrowserUiState, viewModel: BrowserViewModel, onDismiss: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
            Text("Commands: help, brain, github connect/status, open, sync sheets/catalog, status, logs, wa status/reload, js, agent publish/engage/pause/resume/stop, bridge", style = MaterialTheme.typography.labelSmall)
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
            Spacer(Modifier.height(8.dp))
        }
    }
}
