package com.videosho.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.webkit.WebView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import com.videosho.app.data.Attachment
import com.videosho.app.data.AttachmentKind
import com.videosho.app.data.ChatMessage
import com.videosho.app.data.Role
import com.videosho.app.video.MediaUtils
import com.videosho.app.video.VideoTemplate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.util.Locale

@Composable
fun AttachmentThumbnail(attachment: Attachment, modifier: Modifier = Modifier) {
    val path = attachment.thumbnailPath ?: attachment.filePath
    val bitmap by produceState<Bitmap?>(initialValue = null, path) {
        value = withContext(Dispatchers.IO) {
            try {
                val options = BitmapFactory.Options().apply { inSampleSize = 4 }
                val bmp = BitmapFactory.decodeFile(path, options)
                if (bmp != null && bmp.width > 640) {
                    MediaUtils.scaleToMax(bmp, 640)
                } else bmp
            } catch (_: Exception) {
                null
            }
        }
    }
    val bmp = bitmap
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = attachment.fileName,
            contentScale = ContentScale.Crop,
            modifier = modifier.clip(RoundedCornerShape(10.dp))
        )
    } else {
        Box(
            modifier = modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = when (attachment.kind) {
                    AttachmentKind.AUDIO -> "♪"
                    AttachmentKind.VIDEO -> "▶"
                    AttachmentKind.IMAGE -> "▦"
                },
                style = MaterialTheme.typography.titleLarge
            )
        }
    }
}

@Composable
fun MessageBubble(
    message: ChatMessage,
    onRenderVideo: (String) -> Unit,
    onFixCode: (String, String) -> Unit,
    onRegenerate: () -> Unit,
    onNotice: (String) -> Unit,
    renderProgress: Float?,
    renderError: String?,
    onClearRenderError: (String) -> Unit
) {
    if (message.role == Role.USER) {
        UserBubble(message)
    } else {
        AssistantBubble(
            message = message,
            onRenderVideo = onRenderVideo,
            onFixCode = onFixCode,
            onRegenerate = onRegenerate,
            onNotice = onNotice,
            renderProgress = renderProgress,
            renderError = renderError,
            onClearRenderError = onClearRenderError
        )
    }
}

@Composable
private fun UserBubble(message: ChatMessage) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 56.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        horizontalAlignment = Alignment.End
    ) {
        if (message.attachments.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.End) {
                for (att in message.attachments) {
                    when (att.kind) {
                        AttachmentKind.AUDIO -> {
                            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("♪", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(8.dp))
                                    Column {
                                        Text(att.fileName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                        val info = buildString {
                                            if (att.durationMs > 0) append(MediaUtils.formatDurationMs(att.durationMs))
                                            att.bpm?.let { append(" · ~").append(String.format(Locale.US, "%.0f", it)).append(" BPM") }
                                            if (att.beats.isNotEmpty()) append(" · биты: ").append(att.beats.size)
                                        }
                                        if (info.isNotBlank()) {
                                            Text(info, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                        else -> {
                            AttachmentThumbnail(
                                attachment = att,
                                modifier = Modifier.size(width = 190.dp, height = 140.dp)
                            )
                            Text(
                                att.fileName + if (att.durationMs > 0) " · " + MediaUtils.formatDurationMs(att.durationMs) else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
        if (message.text.isNotBlank()) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                shape = RoundedCornerShape(18.dp)
            ) {
                SelectionContainer {
                    Text(
                        text = message.text,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }
    }
}

@Composable
private fun AssistantBubble(
    message: ChatMessage,
    onRenderVideo: (String) -> Unit,
    onFixCode: (String, String) -> Unit,
    onRegenerate: () -> Unit,
    onNotice: (String) -> Unit,
    renderProgress: Float?,
    renderError: String?,
    onClearRenderError: (String) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 40.dp, top = 6.dp, bottom = 6.dp),
        horizontalAlignment = Alignment.Start
    ) {
        message.modelId?.let { model ->
            Text(
                text = model,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 3.dp, start = 4.dp)
            )
        }

        val isTypingPlaceholder = message.text.isBlank() && message.codeJs == null && !message.isError
        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (message.isError) MaterialTheme.colorScheme.errorContainer
                else MaterialTheme.colorScheme.surfaceVariant
            ),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                if (isTypingPlaceholder) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "Нейросеть пишет ответ…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else if (message.text.isNotBlank()) {
                    RichText(message.text)
                }
                if (message.codeJs != null) {
                    if (message.text.isNotBlank()) Spacer(Modifier.height(10.dp))
                    VideoCard(
                        message = message,
                        onRenderVideo = onRenderVideo,
                        onFixCode = onFixCode,
                        onNotice = onNotice,
                        renderProgress = renderProgress,
                        renderError = renderError,
                        onClearRenderError = onClearRenderError
                    )
                }
            }
        }

        if (message.isError) {
            TextButton(onClick = onRegenerate) {
                Text("↻  Повторить генерацию")
            }
        }
    }
}

/** Текст с простыми блоками кода: обычные ```-блоки рисуем карточкой с копированием. */
@Composable
private fun RichText(text: String) {
    val fence = Regex("```([A-Za-z0-9_\\-+#.]*)[ \\t]*\\n(.*?)```", RegexOption.DOT_MATCHES_ALL)
    val segments = mutableListOf<Pair<Boolean, String>>() // code?.to
    var lastIndex = 0
    for (m in fence.findAll(text)) {
        if (m.range.first > lastIndex) {
            segments += false to text.substring(lastIndex, m.range.first)
        }
        val lang = m.groupValues[1].ifBlank { "code" }
        segments += true to (lang + "\n" + m.groupValues[2])
        lastIndex = m.range.last + 1
    }
    if (lastIndex < text.length) {
        segments += false to text.substring(lastIndex)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((isCode, content) in segments) {
            if (!isCode) {
                if (content.isBlank()) continue
                SelectionContainer {
                    Text(content.trim(), style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                val newline = content.indexOf('\n')
                val lang = if (newline >= 0) content.substring(0, newline) else "code"
                val code = if (newline >= 0) content.substring(newline + 1) else content
                CodeBlockCard(lang = lang, code = code)
            }
        }
    }
}

@Composable
private fun CodeBlockCard(lang: String, code: String) {
    val clipboard = LocalClipboardManager.current
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF10101A)), shape = RoundedCornerShape(10.dp)) {
        Column(Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(lang, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                TextButton(onClick = { clipboard.setText(AnnotatedString(code)) }) {
                    Text("Копировать")
                }
            }
            Box(
                Modifier.fillMaxWidth().heightIn(max = 220.dp)
                    .verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())
            ) {
                SelectionContainer {
                    Text(
                        code.trim(),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                    )
                }
            }
        }
    }
}

@Composable
private fun VideoCard(
    message: ChatMessage,
    onRenderVideo: (String) -> Unit,
    onFixCode: (String, String) -> Unit,
    onNotice: (String) -> Unit,
    renderProgress: Float?,
    renderError: String?,
    onClearRenderError: (String) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val code = message.codeJs.orEmpty()
    val width = message.videoWidth.coerceAtLeast(16)
    val height = message.videoHeight.coerceAtLeast(16)
    val duration = message.videoDurationSec.coerceIn(0.5f, 30f)
    val audioAtt = message.sourceAudio
    val html = remember(code, width, height, duration, audioAtt?.beats) {
        VideoTemplate.buildHtml(
            rawUserCode = code,
            width = width,
            height = height,
            durationSec = duration,
            beats = audioAtt?.beats.orEmpty(),
            audioDurationSec = if (audioAtt != null && audioAtt.durationMs > 0) {
                (audioAtt.durationMs / 1000f)
            } else 0f
        )
    }

    val webView = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = false
            settings.mediaPlaybackRequiresUserGesture = false
            setBackgroundColor(android.graphics.Color.BLACK)
            isHorizontalScrollBarEnabled = false
            isVerticalScrollBarEnabled = false
        }
    }
    DisposableEffect(webView) {
        onDispose {
            try { webView.destroy() } catch (_: Exception) {}
        }
    }
    LaunchedEffect(html) {
        webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
    }

    var playing by remember(message.id, html) { mutableStateOf(true) }
    var sliderFraction by remember(message.id) { mutableFloatStateOf(0f) }
    var showCode by remember(message.id) { mutableStateOf(false) }
    var previewError by remember(message.id, html) { mutableStateOf<String?>(null) }

    // Музыка на превью (если ролик собирается под аудиофайл из чата).
    val mediaPlayer = remember { MediaPlayer() }
    var playerPrepared by remember { mutableStateOf(false) }
    DisposableEffect(mediaPlayer) {
        onDispose {
            try { mediaPlayer.release() } catch (_: Exception) {}
        }
    }
    LaunchedEffect(playing, audioAtt?.filePath) {
        webView.evaluateJavascript("window.__setPaused && window.__setPaused(${!playing})", null)
        val audioPath = audioAtt?.filePath ?: audioAtt?.wavPath
        try {
            if (playing && audioPath != null && File(audioPath).exists()) {
                if (!playerPrepared) {
                    mediaPlayer.reset()
                    mediaPlayer.setDataSource(audioPath)
                    mediaPlayer.prepare()
                    mediaPlayer.isLooping = true
                    playerPrepared = true
                }
                if (!mediaPlayer.isPlaying) mediaPlayer.start()
            } else if (mediaPlayer.isPlaying) {
                mediaPlayer.pause()
            }
        } catch (_: Exception) {
            // Превью без звука лучше, чем упавшее превью.
        }
    }

    // Позиция ползунка во время воспроизведения.
    LaunchedEffect(playing, html) {
        if (!playing) return@LaunchedEffect
        while (true) {
            delay(150)
            try {
                webView.evaluateJavascript("window.__duration ? (window.__t / window.__duration) : 0") { value ->
                    val fraction = value?.trim()?.toFloatOrNull()
                    if (fraction != null && fraction.isFinite()) {
                        sliderFraction = fraction.coerceIn(0f, 1f)
                    }
                }
            } catch (_: Exception) {
                break
            }
        }
    }

    // Проверяем ошибки JS-кода после загрузки страницы.
    LaunchedEffect(html) {
        delay(900)
        repeat(4) {
            try {
                webView.evaluateJavascript("window.__probe ? window.__probe() : null") { value ->
                    val text = unwrapJs(value)
                    if (text != null) {
                        try {
                            val obj = JSONObject(text)
                            val errors = obj.optJSONArray("errors")
                            val first = errors?.optString(0)?.takeIf { s -> s.isNotBlank() }
                            if (first != null) {
                                previewError = first
                            } else if (!obj.optBoolean("hasDraw", false)) {
                                // draw ещё может не определиться на раннем кадре — оставим повтор ниже.
                            }
                        } catch (_: Exception) {}
                    }
                }
            } catch (_: Exception) {}
            delay(500)
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF0A0A12)),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(10.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio((width.toFloat() / height.toFloat()).coerceIn(0.25f, 4f))
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black)
            ) {
                AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize())
            }

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                TextButton(
                    onClick = { playing = !playing },
                    modifier = Modifier.width(56.dp)
                ) {
                    Text(
                        text = if (playing) "❚❚" else "▶",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = sliderFraction,
                    onValueChange = { fraction ->
                        sliderFraction = fraction
                        if (playing) playing = false
                        val seconds = String.format(Locale.US, "%.3f", fraction * duration)
                        try {
                            webView.evaluateJavascript("window.__setTime && window.__setTime($seconds)", null)
                        } catch (_: Exception) {}
                    },
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = String.format(Locale.US, "%.1f с", duration),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (audioAtt != null) {
                Text(
                    text = "♪ с музыкой: ${audioAtt.fileName}" +
                        (audioAtt.bpm?.let { " (~${String.format(Locale.US, "%.0f", it)} BPM)" } ?: ""),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = "$width×$height · ${message.videoFps} к/с · код JavaScript (canvas)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            previewError?.let { errorText ->
                Spacer(Modifier.height(8.dp))
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(10.dp)) {
                        Text(
                            "Ошибка в коде видео: $errorText",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        TextButton(onClick = { onFixCode(message.id, errorText) }) {
                            Text("Исправить через нейросеть")
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            val renderedPath = message.renderedVideoPath
            val renderedFile = renderedPath?.let { File(it) }
            if (renderedFile != null && renderedFile.exists()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Готовый MP4: ${renderedFile.name} (${"%.1f".format(renderedFile.length() / 1_000_000.0)} МБ)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(onClick = { openVideoFile(context, renderedFile) }, modifier = Modifier.weight(1f)) {
                            Text("Открыть")
                        }
                        OutlinedButton(
                            onClick = {
                                scope.launch(Dispatchers.IO) {
                                    val ok = MediaUtils.saveToGallery(
                                        context, renderedFile,
                                        "VideoSH_${System.currentTimeMillis()}.mp4"
                                    )
                                    withContext(Dispatchers.Main) {
                                        onNotice(if (ok) "Видео сохранено в галерею (Movies/Video-SH)" else "Не удалось сохранить в галерею")
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("В галерею")
                        }
                        OutlinedButton(
                            onClick = { shareVideoFile(context, renderedFile) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Поделиться")
                        }
                    }
                    OutlinedButton(
                        onClick = { onRenderVideo(message.id) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Пересобрать MP4")
                    }
                }
            } else if (renderProgress != null) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LinearProgressIndicator(
                        progress = { renderProgress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "Рендерю видео кодом по кадрам… ${(renderProgress * 100).toInt()}%" +
                            if (audioAtt != null) " + добавляю музыку" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Button(
                    onClick = { onRenderVideo(message.id) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (audioAtt != null) "Собрать MP4 с музыкой" else "Собрать MP4")
                }
                renderError?.let { errorText ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        errorText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    Row {
                        TextButton(onClick = {
                            onClearRenderError(message.id)
                            onRenderVideo(message.id)
                        }) {
                            Text("Попробовать ещё раз")
                        }
                        TextButton(onClick = { onFixCode(message.id, errorText.take(300)) }) {
                            Text("Исправить код через нейросеть")
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { showCode = !showCode }) {
                    Text(if (showCode) "Скрыть код" else "Показать код")
                }
                TextButton(onClick = { clipboard.setText(AnnotatedString(code)) }) {
                    Text("Копировать код")
                }
            }
            if (showCode) {
                Box(
                    Modifier.fillMaxWidth().heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())
                ) {
                    SelectionContainer {
                        Text(
                            code,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                        )
                    }
                }
            }
        }
    }
}

private fun unwrapJs(raw: String?): String? {
    val trimmed = raw?.trim() ?: return null
    if (trimmed == "null") return null
    return try {
        JSONTokener(trimmed).nextValue() as? String
    } catch (_: Exception) {
        trimmed.removeSurrounding("\"")
    }
}

private fun videoUri(context: Context, file: File) =
    FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)

private fun openVideoFile(context: Context, file: File) {
    try {
        val uri = videoUri(context, file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "video/mp4")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Открыть видео"))
    } catch (_: Exception) {
        // Нет приложения для просмотра — просто молчим, поделиться всё равно можно.
    }
}

private fun shareVideoFile(context: Context, file: File) {
    try {
        val uri = videoUri(context, file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Поделиться видео"))
    } catch (_: Exception) {}
}
