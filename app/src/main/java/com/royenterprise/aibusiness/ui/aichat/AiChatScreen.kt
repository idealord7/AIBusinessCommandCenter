package com.royenterprise.aibusiness.ui.aichat

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiChatScreen(
    browserUrl: String = "",
    browserTitle: String = "",
    browserPageContext: String = "",
    onBack: () -> Unit,
    viewModel: AiChatViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val listState = rememberLazyListState()

    LaunchedEffect(browserUrl, browserTitle, browserPageContext) { viewModel.setBrowserContext(browserUrl, browserTitle, browserPageContext) }

    // TTS
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    DisposableEffect(Unit) {
        val engine = TextToSpeech(context) { /* init */ }
        tts = engine
        onDispose { engine.stop(); engine.shutdown() }
    }
    LaunchedEffect(state.lastBrainReply, state.speakReplies) {
        val reply = state.lastBrainReply
        if (state.speakReplies && reply.isNotBlank()) {
            tts?.speak(reply.take(1500), TextToSpeech.QUEUE_FLUSH, null, "brain_reply")
        }
    }

    // Speech to text
    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (spoken.isNotBlank()) {
                val existing = state.input
                viewModel.setInput(if (existing.isBlank()) spoken else "$existing $spoken")
            }
        }
    }
    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "bn-BD")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak command (Bangla/English)...")
            }
            try {
                speechLauncher.launch(intent)
            } catch (_: Exception) {
                viewModel.setStatus("Voice input unavailable on this device.")
            }
        } else {
            viewModel.setStatus("Microphone permission is required for voice input.")
        }
    }

    // File picker
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            viewModel.addAttachment(uri)
        }
    }

    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) listState.animateScrollToItem(state.messages.lastIndex.coerceAtLeast(0))
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("AI Chat / Main Brain", fontWeight = FontWeight.SemiBold)
                        Text(state.workspace?.name ?: "No workspace", style = MaterialTheme.typography.labelSmall)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "Back") } },
                actions = {
                    WorkspacePill(
                        workspaces = state.workspaces.map { it.id to it.name },
                        activeId = state.workspace?.id,
                        onSelect = viewModel::switchWorkspace
                    )
                    IconButton(onClick = { viewModel.toggleSpeakReplies(!state.speakReplies) }) {
                        Icon(Icons.Default.VolumeUp, contentDescription = "TTS", tint = if (state.speakReplies) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { viewModel.clearChat() }) { Text("New chat") }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // Context / status strip
            Surface(tonalElevation = 1.dp, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Live context: ${state.currentBrowserTitle.ifBlank { "Browser" }}", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    Text(state.currentBrowserUrl.ifBlank { "No browser URL" }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    Text("GitHub: ${state.connectedGithubRepo.ifBlank { "(not connected)" }} | Sub-brains: ${state.subBrains.size}", style = MaterialTheme.typography.labelSmall)
                    if (state.subBrains.isNotEmpty()) {
                        Text(state.subBrains.joinToString { "${it.subBrainName.substringBefore(" Sub")}=${it.status}" }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 2)
                    }
                }
            }

            LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
                if (state.messages.isEmpty()) {
                    item {
                        AssistChip(onClick = {}, label = { Text("Ask about status, errors, GitHub, dues, posts, or attach a file/image.") })
                    }
                }
                items(state.messages, key = { it.id }) { msg ->
                    MessageBubble(msg = msg, onCopy = { clipboard.setText(AnnotatedString(msg.text)) })
                }
                if (state.isSending) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Main Brain thinking / delegating...", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            if (state.attachments.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    state.attachments.take(4).forEach { att ->
                        val sizeLabel = if (att.size > 0) " ${(att.size / 1024).coerceAtLeast(1)}KB" else ""
                        AssistChip(
                            onClick = { viewModel.removeAttachment(att.uri) },
                            label = { Text("${att.name.take(16)}$sizeLabel", maxLines = 1) },
                            trailingIcon = { Icon(Icons.Default.Delete, contentDescription = "Remove", modifier = Modifier.size(14.dp)) }
                        )
                    }
                }
            }

            Surface(tonalElevation = 2.dp) {
                Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        IconButton(onClick = { filePicker.launch(arrayOf("*/*")) }) { Icon(Icons.Default.AttachFile, contentDescription = "Attach file") }
                        IconButton(onClick = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }) { Icon(Icons.Default.Mic, contentDescription = "Voice input") }
                        OutlinedTextField(
                            value = state.input,
                            onValueChange = viewModel::setInput,
                            modifier = Modifier.weight(1f),
                            placeholder = { Text("Ask Main Brain (Bangla/English)...") },
                            maxLines = 4
                        )
                        FilledIconButton(onClick = { viewModel.send() }, enabled = !state.isSending) {
                            Icon(Icons.Default.Send, contentDescription = "Send")
                        }
                    }
                    if (state.statusText.isNotBlank()) {
                        Text(state.statusText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Text("Voice: mic dictates to input. TTS: speaker toggle reads replies. Attachments are saved per workspace chat.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(msg: com.royenterprise.aibusiness.data.local.db.entity.AiChatMessageEntity, onCopy: () -> Unit) {
    val isUser = msg.role == "user"
    val bg = if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    val align = if (isUser) Alignment.End else Alignment.Start
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val attachments = remember(msg.attachmentsJson) { AiChatViewModel.parseAttachments(msg.attachmentsJson) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = align) {
        Card(colors = CardDefaults.cardColors(containerColor = bg), shape = RoundedCornerShape(14.dp), modifier = Modifier.widthIn(max = 320.dp)) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(if (isUser) Icons.Default.SmartToy else Icons.Default.SmartToy, contentDescription = null, modifier = Modifier.size(14.dp))
                    Text(if (isUser) "You" else "Main Brain", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Text(fmt.format(Date(msg.createdAt)), style = MaterialTheme.typography.labelSmall)
                }
                if (msg.delegatedTo.isNotBlank()) {
                    AssistChip(onClick = {}, label = { Text("Delegated: ${msg.delegatedTo}", maxLines = 1) })
                }
                if (attachments.isNotEmpty()) {
                    attachments.forEach { a ->
                        val sizeLabel = if (a.size > 0) " • ${(a.size / 1024).coerceAtLeast(1)}KB" else ""
                        Text("📎 ${a.name} (${a.mime}$sizeLabel)", style = MaterialTheme.typography.labelSmall)
                    }
                }
                Text(msg.text, style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    IconButton(onClick = onCopy, modifier = Modifier.size(28.dp)) { Icon(Icons.Default.ContentCopy, contentDescription = "Copy", modifier = Modifier.size(14.dp)) }
                }
            }
        }
    }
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
