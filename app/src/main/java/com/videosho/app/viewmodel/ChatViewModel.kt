package com.videosho.app.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.videosho.app.data.ApiKeyStore
import com.videosho.app.data.ArenaApi
import com.videosho.app.data.Attachment
import com.videosho.app.data.AttachmentKind
import com.videosho.app.data.ArenaModel
import com.videosho.app.data.Chat
import com.videosho.app.data.ChatMessage
import com.videosho.app.data.ChatStore
import com.videosho.app.data.Role
import com.videosho.app.data.VideoSettings
import com.videosho.app.video.AudioAnalyzer
import com.videosho.app.video.CodeExtractor
import com.videosho.app.video.MediaUtils
import com.videosho.app.video.PromptBuilder
import com.videosho.app.video.VideoRenderer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class ChatViewModel(application: Application) : AndroidViewModel(application) {

    sealed interface KeyCheckState {
        data object Idle : KeyCheckState
        data object Checking : KeyCheckState
        data object Success : KeyCheckState
        data class Error(val message: String, val isNetwork: Boolean = false) : KeyCheckState
    }

    private val keyStore = ApiKeyStore(application)
    private val chatStore = ChatStore(application)
    private val api = ArenaApi()
    private val renderer = VideoRenderer(application)

    val apiKeyState = MutableStateFlow<String?>(keyStore.load())
    val chatsState = MutableStateFlow<List<Chat>>(emptyList())
    val activeChatIdState = MutableStateFlow<String?>(null)
    val modelsState = MutableStateFlow<List<ArenaModel>>(listOf(ArenaModel("arena-auto", "Arena (автовыбор)")))
    val modelsLoadingState = MutableStateFlow(false)
    val modelsErrorState = MutableStateFlow<String?>(null)
    val pendingAttachmentsState = MutableStateFlow<List<Attachment>>(emptyList())
    val attachingState = MutableStateFlow(false)
    val attachingTextState = MutableStateFlow("")
    val generatingState = MutableStateFlow(false)
    val keyCheckState = MutableStateFlow<KeyCheckState>(KeyCheckState.Idle)
    val renderProgressState = MutableStateFlow<Map<String, Float>>(emptyMap())
    val renderErrorState = MutableStateFlow<Map<String, String>>(emptyMap())
    val noticeState = MutableStateFlow<String?>(null)

    private var generationJob: Job? = null

    init {
        val loaded = chatStore.loadAll()
        if (loaded.isEmpty()) {
            val first = Chat()
            chatsState.value = listOf(first)
            activeChatIdState.value = first.id
            chatStore.saveAll(chatsState.value)
        } else {
            chatsState.value = loaded
            activeChatIdState.value = loaded.first().id
        }
        if (apiKeyState.value != null) {
            fetchModels()
        }
    }

    fun activeChat(): Chat? = chatsState.value.firstOrNull { it.id == activeChatIdState.value }
        ?: chatsState.value.firstOrNull()

    fun maskedCurrentKey(): String = apiKeyState.value?.let { keyStore.masked(it) } ?: "—"

    fun clearNotice() {
        noticeState.value = null
    }

    fun showNotice(message: String) {
        noticeState.value = message
    }

    // ---------- API-ключ ----------

    fun checkKey(key: String) {
        val trimmed = key.trim()
        if (!ApiKeyStore.isPlausibleFormat(trimmed)) {
            keyCheckState.value = KeyCheckState.Error(
                "Это не похоже на ключ Arena. Ключ начинается с sk-arena и выглядит так: sk-arena-xxxx... " +
                    "Создайте его на странице https://platform.arena.ai/dashboard/keys"
            )
            return
        }
        viewModelScope.launch {
            keyCheckState.value = KeyCheckState.Checking
            try {
                val models = api.fetchModels(trimmed)
                keyStore.save(trimmed)
                apiKeyState.value = trimmed
                modelsState.value = models
                modelsErrorState.value = null
                keyCheckState.value = KeyCheckState.Success
            } catch (e: ArenaApi.ApiException) {
                keyCheckState.value = KeyCheckState.Error(e.message ?: "Ошибка проверки ключа", isNetwork = e.isNetwork)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                keyCheckState.value = KeyCheckState.Error(
                    "Не удалось проверить ключ: ${e.message ?: e.javaClass.simpleName}. " +
                        "Можно продолжить без проверки — ключ проверится при первом сообщении.",
                    isNetwork = true
                )
            }
        }
    }

    fun saveKeyWithoutCheck(key: String) {
        val trimmed = key.trim()
        if (!ApiKeyStore.isPlausibleFormat(trimmed)) {
            keyCheckState.value = KeyCheckState.Error(
                "Это не похоже на ключ Arena: ключ начинается с sk-arena."
            )
            return
        }
        keyStore.save(trimmed)
        apiKeyState.value = trimmed
        keyCheckState.value = KeyCheckState.Idle
        fetchModels()
    }

    fun replaceKey(key: String) {
        // Тот же путь, что и первичная проверка; при успехе apiKeyState обновится.
        checkKey(key)
    }

    fun clearKey() {
        stopGeneration()
        keyStore.clear()
        apiKeyState.value = null
        keyCheckState.value = KeyCheckState.Idle
        modelsState.value = listOf(ArenaModel("arena-auto", "Arena (автовыбор)"))
    }

    // ---------- Модели ----------

    fun fetchModels() {
        val key = apiKeyState.value ?: return
        viewModelScope.launch {
            modelsLoadingState.value = true
            try {
                modelsState.value = api.fetchModels(key)
                modelsErrorState.value = null
            } catch (e: ArenaApi.ApiException) {
                modelsErrorState.value = e.message
                if (e.httpCode == 401 || e.httpCode == 403) {
                    noticeState.value = e.message
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                modelsErrorState.value = "Не удалось загрузить список моделей: ${e.message}"
            } finally {
                modelsLoadingState.value = false
            }
        }
    }

    fun setModel(modelId: String) {
        val chat = activeChat() ?: return
        mutateChat(chat.id, save = true) { it.copy(modelId = modelId) }
    }

    fun setCustomModel(modelId: String) {
        val id = modelId.trim()
        if (id.isBlank()) return
        if (modelsState.value.none { it.id == id }) {
            modelsState.value = modelsState.value + ArenaModel(id, "Введён вручную")
        }
        setModel(id)
    }

    // ---------- Чаты ----------

    private fun mutateChat(chatId: String, save: Boolean = true, transform: (Chat) -> Chat) {
        val updated = chatsState.value.map { chat ->
            if (chat.id == chatId) transform(chat).copy(updatedAt = System.currentTimeMillis()) else chat
        }.sortedByDescending { it.updatedAt }
        chatsState.value = updated
        if (save) chatStore.saveAll(updated)
    }

    fun newChat() {
        stopGeneration()
        clearPendingAttachments(deleteFiles = true)
        val chat = Chat()
        chatsState.value = listOf(chat) + chatsState.value
        activeChatIdState.value = chat.id
        chatStore.saveAll(chatsState.value)
    }

    fun selectChat(chatId: String) {
        if (generationJob?.isActive == true && chatId != activeChatIdState.value) {
            stopGeneration()
        }
        clearPendingAttachments(deleteFiles = true)
        activeChatIdState.value = chatId
    }

    fun deleteChat(chatId: String) {
        val chat = chatsState.value.firstOrNull { it.id == chatId } ?: return
        if (chatId == activeChatIdState.value) stopGeneration()
        viewModelScope.launch(Dispatchers.IO) {
            chat.messages.forEach { msg ->
                msg.attachments.forEach { deleteAttachmentFiles(it) }
                msg.sourceAudio?.let { deleteAttachmentFiles(it) }
                msg.renderedVideoPath?.let { path ->
                    val rendered = File(path)
                    if (rendered.exists()) rendered.delete()
                }
            }
        }
        val remaining = chatsState.value.filter { it.id != chatId }
        if (remaining.isEmpty()) {
            val fresh = Chat()
            chatsState.value = listOf(fresh)
            activeChatIdState.value = fresh.id
        } else {
            chatsState.value = remaining
            if (activeChatIdState.value == chatId) {
                activeChatIdState.value = remaining.first().id
            }
        }
        chatStore.saveAll(chatsState.value)
    }

    fun setVideoMode(enabled: Boolean) {
        val chat = activeChat() ?: return
        mutateChat(chat.id, save = true) { it.copy(videoMode = enabled) }
    }

    fun setVideoSettings(settings: VideoSettings) {
        val chat = activeChat() ?: return
        mutateChat(chat.id, save = true) { it.copy(videoSettings = settings) }
    }

    // ---------- Вложения ----------

    fun addAttachment(kind: AttachmentKind, uri: Uri) {
        viewModelScope.launch {
            attachingState.value = true
            attachingTextState.value = "Копирую файл…"
            try {
                val app = getApplication<Application>()
                val attachment = withContext(Dispatchers.IO) {
                    val fallbackExt = when (kind) {
                        AttachmentKind.VIDEO -> "mp4"
                        AttachmentKind.AUDIO -> "mp3"
                        AttachmentKind.IMAGE -> "jpg"
                    }
                    val ext = MediaUtils.extensionFor(app, uri, fallbackExt)
                    val file = MediaUtils.copyUriToFile(app, uri, MediaUtils.attachmentsDir(app), ext)
                    val displayName = MediaUtils.queryFileName(app, uri)
                    val probe = MediaUtils.probe(file)
                    val thumb = when (kind) {
                        AttachmentKind.VIDEO -> MediaUtils.makeThumbnail(app, file, isVideo = true)
                        AttachmentKind.IMAGE -> MediaUtils.makeThumbnail(app, file, isVideo = false)
                        AttachmentKind.AUDIO -> null
                    }
                    Attachment(
                        kind = kind,
                        filePath = file.absolutePath,
                        fileName = displayName,
                        durationMs = probe.durationMs,
                        width = probe.width,
                        height = probe.height,
                        thumbnailPath = thumb?.absolutePath
                    )
                }
                val ready = if (kind == AttachmentKind.AUDIO) {
                    attachingTextState.value = "Анализирую музыку: ищу биты…"
                    val decoded = withContext(Dispatchers.IO) {
                        AudioAnalyzer.decodeAndAnalyze(getApplication(), File(attachment.filePath))
                    }
                    if (decoded != null) {
                        attachment.copy(
                            wavPath = decoded.wavPath,
                            sampleRate = decoded.sampleRate,
                            channels = decoded.channels,
                            bpm = decoded.bpm,
                            beats = decoded.beats
                        )
                    } else {
                        noticeState.value = "Не удалось разобрать аудиофайл (${attachment.fileName}). Музыка не будет добавлена в ролик, но сведения о файле переданы нейросети."
                        attachment
                    }
                } else {
                    attachment
                }
                pendingAttachmentsState.value = pendingAttachmentsState.value + ready
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                noticeState.value = "Не удалось прикрепить файл: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                attachingState.value = false
                attachingTextState.value = ""
            }
        }
    }

    fun removePendingAttachment(attachmentId: String) {
        val att = pendingAttachmentsState.value.firstOrNull { it.id == attachmentId }
        pendingAttachmentsState.value = pendingAttachmentsState.value.filter { it.id != attachmentId }
        if (att != null) {
            viewModelScope.launch(Dispatchers.IO) { deleteAttachmentFiles(att) }
        }
    }

    private fun clearPendingAttachments(deleteFiles: Boolean) {
        val pending = pendingAttachmentsState.value
        pendingAttachmentsState.value = emptyList()
        if (deleteFiles && pending.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) { pending.forEach { deleteAttachmentFiles(it) } }
        }
    }

    private fun deleteAttachmentFiles(att: Attachment) {
        listOfNotNull(att.filePath, att.thumbnailPath, att.wavPath).forEach { path ->
            try {
                val f = File(path)
                if (f.exists()) f.delete()
            } catch (_: Exception) {}
        }
    }

    // ---------- Отправка и стриминг ----------

    fun send(text: String) {
        val chat = activeChat() ?: return
        val trimmed = text.trim()
        val attachments = pendingAttachmentsState.value
        if (trimmed.isBlank() && attachments.isEmpty()) return
        if (generationJob?.isActive == true) return
        val displayText = trimmed.ifBlank {
            when {
                attachments.any { it.kind == AttachmentKind.VIDEO } -> "Сделай видео в стиле примера"
                attachments.any { it.kind == AttachmentKind.AUDIO } -> "Сделай видео под эту музыку"
                attachments.any { it.kind == AttachmentKind.IMAGE } -> "Сделай видео по этой картинке"
                else -> "Сделай видео"
            }
        }
        pendingAttachmentsState.value = emptyList()
        val userMsg = ChatMessage(role = Role.USER, text = displayText, attachments = attachments)
        appendUserAndAssistantPlaceholder(chat, userMsg, apiTextOverride = null, sourceAudioOverride = null)
    }

    /** Кнопка «Исправить код» на карточке видео: шлёт ошибку превью обратно нейросети. */
    fun fixCode(messageId: String, errorText: String) {
        val chat = activeChat() ?: return
        val msg = chat.messages.firstOrNull { it.id == messageId } ?: return
        val code = msg.codeJs ?: return
        if (generationJob?.isActive == true) return
        val settings = VideoSettings(msg.videoDurationSec, msg.videoWidth, msg.videoHeight, msg.videoFps)
        val fixText = PromptBuilder.fixCodeRequest(code, errorText, settings)
        val display = "Исправь код видео. Ошибка превью: $errorText"
        val userMsg = ChatMessage(role = Role.USER, text = display)
        appendUserAndAssistantPlaceholder(
            chat = chat,
            userMsg = userMsg,
            apiTextOverride = fixText,
            sourceAudioOverride = msg.sourceAudio,
            settingsOverride = settings
        )
    }

    /** Повтор последней генерации после ошибки (без дублирования сообщения пользователя). */
    fun regenerateLast() {
        val chat = activeChat() ?: return
        if (generationJob?.isActive == true) return
        val lastUserIndex = chat.messages.indexOfLast { it.role == Role.USER }
        if (lastUserIndex < 0) return
        val trimmedMessages = chat.messages.subList(0, lastUserIndex + 1)
        val lastUser = trimmedMessages.last()
        val settings = chat.videoSettings
        val sourceAudio = lastUser.attachments.firstOrNull { it.kind == AttachmentKind.AUDIO }
        val assistantMsg = ChatMessage(
            role = Role.ASSISTANT,
            text = "",
            modelId = chat.modelId,
            sourceAudio = sourceAudio,
            videoWidth = settings.width,
            videoHeight = settings.height,
            videoDurationSec = settings.durationSec,
            videoFps = settings.fps
        )
        mutateChat(chat.id, save = true) { c ->
            c.copy(messages = trimmedMessages + assistantMsg)
        }
        viewModelScope.launch {
            val apiMessages = buildApiMessages(chat.id, settings, chat.videoMode, apiTextOverride = null)
            launchGeneration(chat.id, assistantMsg.id, chat.modelId, chat.videoMode, settings, apiMessages)
        }
    }

    private fun appendUserAndAssistantPlaceholder(
        chat: Chat,
        userMsg: ChatMessage,
        apiTextOverride: String?,
        sourceAudioOverride: Attachment?,
        settingsOverride: VideoSettings? = null
    ) {
        val settings = settingsOverride ?: chat.videoSettings
        val sourceAudio = sourceAudioOverride
            ?: userMsg.attachments.firstOrNull { it.kind == AttachmentKind.AUDIO }
        val assistantMsg = ChatMessage(
            role = Role.ASSISTANT,
            text = "",
            modelId = chat.modelId,
            sourceAudio = sourceAudio,
            videoWidth = settings.width,
            videoHeight = settings.height,
            videoDurationSec = settings.durationSec,
            videoFps = settings.fps
        )
        val isFirstUserMessage = chat.messages.none { it.role == Role.USER }
        val newTitle = if (isFirstUserMessage) {
            userMsg.text.lineSequence().firstOrNull()?.trim()?.take(42)?.ifBlank { null }
                ?: chat.title
        } else {
            chat.title
        }
        mutateChat(chat.id, save = true) { c ->
            c.copy(
                title = newTitle,
                messages = c.messages + userMsg + assistantMsg
            )
        }
        viewModelScope.launch {
            val apiMessages = buildApiMessages(chat.id, settings, chat.videoMode, apiTextOverride)
            launchGeneration(chat.id, assistantMsg.id, chat.modelId, chat.videoMode, settings, apiMessages)
        }
    }

    private suspend fun buildApiMessages(
        chatId: String,
        settings: VideoSettings,
        videoMode: Boolean,
        apiTextOverride: String?
    ): List<ArenaApi.ApiMessage> = withContext(Dispatchers.IO) {
        val chat = chatsState.value.firstOrNull { it.id == chatId } ?: return@withContext emptyList()
        val history = chat.messages.filter { !(it.role == Role.ASSISTANT && it.text.isBlank() && it.codeJs == null) }
        val lastUserIndex = history.indexOfLast { it.role == Role.USER }
        val messages = mutableListOf<ArenaApi.ApiMessage>()
        messages += ArenaApi.ApiMessage(role = "system", text = PromptBuilder.systemPrompt(videoMode))
        // Не отправляем в API всю переписку целиком на длинных чатах — последние 14 сообщений достаточно.
        val window = history.takeLast(14)
        for (msg in window) {
            when (msg.role) {
                Role.USER -> {
                    val isLastUser = msg === history.getOrNull(lastUserIndex)
                    val images = if (isLastUser) {
                        val urls = mutableListOf<String>()
                        for (att in msg.attachments) {
                            when (att.kind) {
                                AttachmentKind.VIDEO -> urls += MediaUtils.extractReferenceFrames(File(att.filePath), 5)
                                AttachmentKind.IMAGE -> MediaUtils.imageFileToDataUrl(File(att.filePath))?.let { urls += it }
                                AttachmentKind.AUDIO -> Unit
                            }
                        }
                        urls
                    } else {
                        emptyList()
                    }
                    val text = if (isLastUser) {
                        apiTextOverride ?: PromptBuilder.userText(msg.text, msg.attachments, settings, videoMode)
                    } else {
                        msg.text
                    }
                    messages += ArenaApi.ApiMessage(role = "user", text = text, imageDataUrls = images)
                }
                Role.ASSISTANT -> {
                    val text = buildString {
                        append(msg.text)
                        msg.codeJs?.let { append("\n```video\n").append(it).append("\n```") }
                    }
                    messages += ArenaApi.ApiMessage(role = "assistant", text = text)
                }
            }
        }
        messages
    }

    private fun launchGeneration(
        chatId: String,
        assistantId: String,
        model: String,
        videoMode: Boolean,
        settings: VideoSettings,
        apiMessages: List<ArenaApi.ApiMessage>
    ) {
        val key = apiKeyState.value
        if (key == null) {
            noticeState.value = "Сначала введите API-ключ Arena."
            mutateChat(chatId, save = true) { c ->
                c.copy(messages = c.messages.map { m ->
                    if (m.id == assistantId) m.copy(text = "Нет API-ключа. Введите ключ на экране входа.", isError = true) else m
                })
            }
            return
        }
        generatingState.value = true
        generationJob = viewModelScope.launch {
            val raw = StringBuilder()
            try {
                val full = api.chat(key, model.ifBlank { "arena-auto" }, apiMessages) { delta ->
                    raw.append(delta)
                    val snapshot = raw.toString()
                    mutateChat(chatId, save = false) { c ->
                        c.copy(messages = c.messages.map { m ->
                            if (m.id == assistantId) m.copy(text = snapshot) else m
                        })
                    }
                }
                val extracted = CodeExtractor.extract(full)
                var width = settings.width
                var height = settings.height
                var duration = settings.durationSec
                if (videoMode && extracted.code != null) {
                    CodeExtractor.extractCanvasSize(extracted.code)?.let { (cw, ch) ->
                        width = cw; height = ch
                    }
                    duration = CodeExtractor.extractDurationSec(extracted.code, settings.durationSec)
                }
                val finalText = when {
                    extracted.textWithoutCode.isNotBlank() -> extracted.textWithoutCode
                    extracted.code != null -> "Видео готово: посмотрите превью ниже или нажмите «Собрать MP4»."
                    else -> extracted.textWithoutCode
                }
                mutateChat(chatId, save = true) { c ->
                    c.copy(messages = c.messages.map { m ->
                        if (m.id == assistantId) {
                            m.copy(
                                text = finalText,
                                codeJs = if (videoMode) extracted.code else null,
                                videoWidth = width,
                                videoHeight = height,
                                videoDurationSec = duration,
                                videoFps = settings.fps,
                                isError = false
                            )
                        } else m
                    })
                }
            } catch (e: CancellationException) {
                val current = raw.toString().ifBlank { "Генерация остановлена." }
                mutateChat(chatId, save = true) { c ->
                    c.copy(messages = c.messages.map { m ->
                        if (m.id == assistantId) {
                            val extracted = CodeExtractor.extract(current)
                            m.copy(
                                text = extracted.textWithoutCode.ifBlank { current },
                                codeJs = if (videoMode) extracted.code else null,
                                isError = extracted.code == null
                            )
                        } else m
                    })
                }
            } catch (e: ArenaApi.ApiException) {
                mutateChat(chatId, save = true) { c ->
                    c.copy(messages = c.messages.map { m ->
                        if (m.id == assistantId) m.copy(text = e.message ?: "Ошибка API", isError = true) else m
                    })
                }
            } catch (e: Exception) {
                mutateChat(chatId, save = true) { c ->
                    c.copy(messages = c.messages.map { m ->
                        if (m.id == assistantId) m.copy(
                            text = "Что-то пошло не так: ${e.message ?: e.javaClass.simpleName}",
                            isError = true
                        ) else m
                    })
                }
            } finally {
                generatingState.value = false
            }
        }
    }

    fun stopGeneration() {
        generationJob?.cancel()
        generationJob = null
        generatingState.value = false
    }

    // ---------- Рендер видео ----------

    fun renderVideo(messageId: String) {
        val chat = activeChat() ?: return
        val msg = chat.messages.firstOrNull { it.id == messageId } ?: return
        val code = msg.codeJs ?: return
        if (renderProgressState.value.containsKey(messageId)) return
        viewModelScope.launch {
            renderProgressState.value = renderProgressState.value + (messageId to 0f)
            renderErrorState.value = renderErrorState.value - messageId
            try {
                val audio = msg.sourceAudio
                val file = renderer.render(
                    rawCode = code,
                    widthIn = msg.videoWidth,
                    heightIn = msg.videoHeight,
                    fps = msg.videoFps,
                    durationSec = msg.videoDurationSec,
                    beats = audio?.beats.orEmpty(),
                    audioWavPath = audio?.wavPath,
                    audioSampleRate = audio?.sampleRate ?: 0,
                    audioChannels = audio?.channels ?: 0,
                    onProgress = { progress ->
                        renderProgressState.value = renderProgressState.value + (messageId to progress)
                    }
                )
                mutateChat(chat.id, save = true) { c ->
                    c.copy(messages = c.messages.map { m ->
                        if (m.id == messageId) m.copy(renderedVideoPath = file.absolutePath) else m
                    })
                }
                noticeState.value = "MP4 готов (${"%.1f".format(file.length() / 1_000_000.0)} МБ). Его можно открыть, поделиться или сохранить в галерею."
            } catch (e: CancellationException) {
                renderErrorState.value = renderErrorState.value + (messageId to "Отменено")
                throw e
            } catch (e: Exception) {
                renderErrorState.value = renderErrorState.value +
                    (messageId to (e.message ?: "Не удалось собрать MP4"))
            } finally {
                renderProgressState.value = renderProgressState.value - messageId
            }
        }
    }

    fun clearRenderError(messageId: String) {
        renderErrorState.value = renderErrorState.value - messageId
    }
}
