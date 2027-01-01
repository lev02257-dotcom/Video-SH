package com.videosho.app.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.videosho.app.data.ApiKeyStore
import com.videosho.app.data.ArenaApi
import com.videosho.app.data.AttachmentKind
import com.videosho.app.data.VideoSettings
import com.videosho.app.video.MediaUtils
import com.videosho.app.viewmodel.ChatViewModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(viewModel: ChatViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val chats by viewModel.chatsState.collectAsState()
    val activeChatId by viewModel.activeChatIdState.collectAsState()
    val activeChat = chats.firstOrNull { it.id == activeChatId } ?: chats.firstOrNull()
    val models by viewModel.modelsState.collectAsState()
    val modelsLoading by viewModel.modelsLoadingState.collectAsState()
    val modelsError by viewModel.modelsErrorState.collectAsState()
    val pendingAttachments by viewModel.pendingAttachmentsState.collectAsState()
    val attaching by viewModel.attachingState.collectAsState()
    val attachingText by viewModel.attachingTextState.collectAsState()
    val generating by viewModel.generatingState.collectAsState()
    val renderProgress by viewModel.renderProgressState.collectAsState()
    val renderErrors by viewModel.renderErrorState.collectAsState()
    val notice by viewModel.noticeState.collectAsState()

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val snackbarHostState = remember { SnackbarHostState() }
    var showModelPicker by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showAttachMenu by remember { mutableStateOf(false) }
    var inputText by remember(activeChatId) { mutableStateOf("") }

    LaunchedEffect(notice) {
        val msg = notice
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearNotice()
        }
    }

    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) viewModel.addAttachment(AttachmentKind.VIDEO, uri)
    }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) viewModel.addAttachment(AttachmentKind.AUDIO, uri)
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) viewModel.addAttachment(AttachmentKind.IMAGE, uri)
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            Surface(
                modifier = Modifier.fillMaxSize().padding(end = 70.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(16.dp)
                ) {
                    Text("Чаты", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            viewModel.newChat()
                            scope.launch { drawerState.close() }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("＋  Новый чат")
                    }
                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider()
                    if (chats.isEmpty()) {
                        Text(
                            "Чатов пока нет",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 12.dp)
                        )
                    }
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(chats, key = { it.id }) { chat ->
                            val isActive = chat.id == activeChat?.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (isActive) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.surface
                                    )
                                    .clickable {
                                        viewModel.selectChat(chat.id)
                                        scope.launch { drawerState.close() }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        chat.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1
                                    )
                                    Text(
                                        SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(chat.updatedAt)) +
                                            " · " + chat.messages.size + " сообщ.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(onClick = { viewModel.deleteChat(chat.id) }) {
                                    Text("×", style = MaterialTheme.typography.titleLarge)
                                }
                            }
                        }
                    }
                    HorizontalDivider()
                    TextButton(
                        onClick = { showSettings = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Настройки и API-ключ")
                    }
                }
            }
        }
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            containerColor = MaterialTheme.colorScheme.background
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                // Верхняя панель
                Row(
                    modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { scope.launch { drawerState.open() } }) {
                        Text("☰", style = MaterialTheme.typography.titleMedium)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            activeChat?.title ?: "Новый чат",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        Text(
                            activeChat?.modelId ?: "arena-auto",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable { showModelPicker = true }.padding(vertical = 2.dp)
                        )
                    }
                    IconButton(onClick = { showModelPicker = true }) {
                        Text("▾", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                    }
                    IconButton(onClick = {
                        viewModel.newChat()
                    }) {
                        Text("＋", style = MaterialTheme.typography.titleLarge)
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Text("⚙", style = MaterialTheme.typography.titleMedium)
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))

                // Сообщения
                val messages = activeChat?.messages.orEmpty()
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (messages.isEmpty()) {
                        EmptyChatState(
                            onSuggestion = { inputText = it },
                            hasQuestions = generating
                        )
                    } else {
                        val listState = rememberLazyListState()
                        val lastMessage = messages.lastOrNull()
                        LaunchedEffect(messages.size, lastMessage?.text?.length, lastMessage?.codeJs?.length, lastMessage?.renderedVideoPath) {
                            if (messages.isNotEmpty()) {
                                try {
                                    listState.animateScrollToItem(messages.lastIndex)
                                } catch (_: Exception) {}
                            }
                        }
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            items(messages, key = { it.id }) { message ->
                                MessageBubble(
                                    message = message,
                                    onRenderVideo = { viewModel.renderVideo(it) },
                                    onFixCode = { id, err -> viewModel.fixCode(id, err) },
                                    onRegenerate = { viewModel.regenerateLast() },
                                    onNotice = { viewModel.showNotice(it) },
                                    renderProgress = renderProgress[message.id],
                                    renderError = renderErrors[message.id],
                                    onClearRenderError = { viewModel.clearRenderError(it) }
                                )
                            }
                            item {
                                Spacer(Modifier.height(4.dp))
                            }
                        }
                    }
                }

                // Панель ввода
                Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .imePadding()
                            .navigationBarsPadding()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (attaching) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    attachingText.ifBlank { "Обрабатываю файл…" },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (pendingAttachments.isNotEmpty()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                for (att in pendingAttachments) {
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(end = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            if (att.kind == AttachmentKind.AUDIO) {
                                                Box(
                                                    modifier = Modifier.padding(start = 10.dp, end = 6.dp).size(40.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text("♪", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                                                }
                                            } else {
                                                AttachmentThumbnail(att, modifier = Modifier.padding(6.dp).size(52.dp))
                                            }
                                            Column(Modifier.padding(vertical = 6.dp)) {
                                                Text(
                                                    att.fileName,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1
                                                )
                                                val info = buildString {
                                                    if (att.durationMs > 0) {
                                                        append(MediaUtils.formatDurationMs(att.durationMs))
                                                    }
                                                    if (att.kind == AttachmentKind.AUDIO) {
                                                        att.bpm?.let { append(" · ~").append(String.format(Locale.US, "%.0f", it)).append(" BPM") }
                                                        if (att.beats.isNotEmpty()) append(" · ").append(att.beats.size).append(" битов")
                                                        if (att.wavPath == null) append(" · без аудио в MP4")
                                                    }
                                                    if (att.kind == AttachmentKind.VIDEO && att.width > 0) {
                                                        append(" · ").append(att.width).append("×").append(att.height)
                                                    }
                                                }
                                                if (info.isNotBlank()) {
                                                    Text(
                                                        info,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                                Text(
                                                    when (att.kind) {
                                                        AttachmentKind.VIDEO -> "пример видео — кадры уйдут нейросети"
                                                        AttachmentKind.AUDIO -> "музыка — биты попадут в код, звук — в MP4"
                                                        AttachmentKind.IMAGE -> "картинка-референс"
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            IconButton(onClick = { viewModel.removePendingAttachment(att.id) }) {
                                                Text("×", style = MaterialTheme.typography.titleLarge)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Настройки видео
                        val settings = activeChat?.videoSettings ?: VideoSettings()
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilterChip(
                                selected = activeChat?.videoMode == true,
                                onClick = { viewModel.setVideoMode(activeChat?.videoMode != true) },
                                label = { Text("Видео кодом") }
                            )
                            Text("Длительность:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            for (sec in listOf(3f, 5f, 10f)) {
                                FilterChip(
                                    selected = settings.durationSec == sec,
                                    onClick = { viewModel.setVideoSettings(settings.copy(durationSec = sec)) },
                                    label = { Text("${sec.toInt()} с") }
                                )
                            }
                            Text("Формат:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            for (preset in VideoSettings.PRESETS) {
                                val label = VideoSettings.aspectLabel(preset.width, preset.height) +
                                    " ${preset.width}×${preset.height}"
                                FilterChip(
                                    selected = settings.width == preset.width && settings.height == preset.height,
                                    onClick = {
                                        viewModel.setVideoSettings(
                                            settings.copy(width = preset.width, height = preset.height)
                                        )
                                    },
                                    label = { Text(label) }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            IconButton(
                                onClick = { showAttachMenu = true },
                                modifier = Modifier.clip(CircleShape)
                            ) {
                                Text("＋", style = MaterialTheme.typography.titleLarge)
                            }
                            OutlinedTextField(
                                value = inputText,
                                onValueChange = { inputText = it },
                                placeholder = {
                                    Text(
                                        if (activeChat?.videoMode == true) {
                                            "Опишите видео… Например: неоновый город под дождём"
                                        } else {
                                            "Напишите сообщение…"
                                        }
                                    )
                                },
                                modifier = Modifier.weight(1f),
                                maxLines = 5,
                                shape = RoundedCornerShape(22.dp)
                            )
                            if (generating) {
                                FilledIconButton(onClick = { viewModel.stopGeneration() }) {
                                    Text("■", color = MaterialTheme.colorScheme.onPrimary)
                                }
                            } else {
                                FilledIconButton(
                                    onClick = {
                                        val text = inputText
                                        inputText = ""
                                        viewModel.send(text)
                                    },
                                    enabled = inputText.isNotBlank() || pendingAttachments.isNotEmpty()
                                ) {
                                    Text("↑", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary)
                                }
                            }
                        }
                        if (generating) {
                            Text(
                                "Генерация… ■ — остановить",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAttachMenu) {
        AlertDialog(
            onDismissRequest = { showAttachMenu = false },
            title = { Text("Прикрепить файл") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AttachOption(
                        title = "▶  Пример видео",
                        subtitle = "Кадры видео отправятся нейросети — она повторит стиль и движение"
                    ) {
                        showAttachMenu = false
                        videoPicker.launch("video/*")
                    }
                    AttachOption(
                        title = "♪  Музыка",
                        subtitle = "Приложение найдёт биты и темп, передаст их в код и добавит звук в MP4"
                    ) {
                        showAttachMenu = false
                        audioPicker.launch("audio/*")
                    }
                    AttachOption(
                        title = "▦  Картинка",
                        subtitle = "Референс по цвету и стилю"
                    ) {
                        showAttachMenu = false
                        imagePicker.launch("image/*")
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showAttachMenu = false }) { Text("Отмена") }
            }
        )
    }

    if (showModelPicker) {
        ModelPickerDialog(
            currentModel = activeChat?.modelId ?: "arena-auto",
            models = models,
            loading = modelsLoading,
            errorText = modelsError,
            onDismiss = { showModelPicker = false },
            onSelect = { modelId ->
                viewModel.setModel(modelId)
                showModelPicker = false
            },
            onRefresh = { viewModel.fetchModels() },
            onCustomId = { modelId ->
                viewModel.setCustomModel(modelId)
                showModelPicker = false
            }
        )
    }

    if (showSettings) {
        ApiKeySettingsDialog(
            viewModel = viewModel,
            onDismiss = { showSettings = false }
        )
    }
}

@Composable
private fun AttachOption(title: String, subtitle: String, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun EmptyChatState(onSuggestion: (String) -> Unit, hasQuestions: Boolean) {
    val suggestions = listOf(
        "Сделай видео: неоновый город под дождём, камера летит между домами, 5 секунд",
        "Летающие частицы, звёзды и крупный текст «Привет!» по центру",
        "Ракета взлетает, из-под неё дым и искры, вертикальный формат",
        "Волна из кругов пульсирует в ритм — музыку я приложу отдельно"
    )
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            "Новый чат",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            "Напишите, какое видео нужно. Выбранная нейросеть напишет JavaScript-код анимации, " +
                "приложение покажет превью и соберёт MP4 прямо на телефоне. Кнопка ＋ прикрепляет " +
                "пример видео или музыку.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text("Идеи:", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        for (s in suggestions) {
            Card(
                modifier = Modifier.fillMaxWidth().clickable { onSuggestion(s) },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Text(s, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (hasQuestions) {
            Text(
                "Нейросеть думает…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ApiKeySettingsDialog(viewModel: ChatViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var newKey by remember { mutableStateOf("") }
    val checkState by viewModel.keyCheckState.collectAsState()
    val checking = checkState is ChatViewModel.KeyCheckState.Checking
    val error = checkState as? ChatViewModel.KeyCheckState.Error

    LaunchedEffect(checkState) {
        if (checkState is ChatViewModel.KeyCheckState.Success && newKey.isNotBlank()) {
            viewModel.showNotice("Ключ обновлён и проверен")
            onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("API-ключ Arena") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Текущий ключ: ${viewModel.maskedCurrentKey()}",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    "Ключ шифруется Android Keystore и хранится только на этом устройстве. " +
                        "Запросы к моделям оплачиваются с баланса аккаунта Arena.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = newKey,
                    onValueChange = { newKey = it },
                    label = { Text("Новый ключ (sk-arena-…)") },
                    singleLine = true,
                    enabled = !checking,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                if (error != null) {
                    Text(error.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (checking) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Проверяю ключ…", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(ArenaApi.DASHBOARD_KEYS_URL))
                            context.startActivity(intent)
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Страница ключей", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { viewModel.fetchModels() },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Обновить модели", maxLines = 1)
                    }
                }
                TextButton(
                    onClick = {
                        viewModel.clearKey()
                        onDismiss()
                    }
                ) {
                    Text("Удалить ключ и выйти", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { viewModel.replaceKey(newKey) },
                enabled = !checking && ApiKeyStore.isPlausibleFormat(newKey)
            ) {
                Text("Заменить и проверить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Закрыть") }
        }
    )
}
