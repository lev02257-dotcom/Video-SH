package com.videosho.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Сохранение чатов в filesDir/chats.json (org.json из Android SDK, без внешних зависимостей).
 * Вложенные файлы (видео/музыка) лежат рядом в attachments/ и переживают перезапуск,
 * потому что мы копируем их из временных URI пикера при выборе.
 */
class ChatStore(context: Context) {

    private val file: File = File(context.applicationContext.filesDir, "chats.json")
    private val lock = Any()

    fun loadAll(): List<Chat> = synchronized(lock) {
        try {
            if (!file.exists()) return emptyList()
            val root = JSONObject(file.readText())
            val arr = root.optJSONArray("chats") ?: return emptyList()
            val result = mutableListOf<Chat>()
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { result += chatFromJson(it) }
            }
            result.sortedByDescending { it.updatedAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveAll(chats: List<Chat>) {
        synchronized(lock) {
            try {
                val arr = JSONArray()
                chats.forEach { arr.put(chatToJson(it)) }
                val root = JSONObject().put("version", 1).put("chats", arr)
                val tmp = File(file.parentFile, "chats.json.tmp")
                tmp.writeText(root.toString())
                if (!tmp.renameTo(file)) {
                    file.writeText(root.toString())
                    tmp.delete()
                }
            } catch (_: Exception) {
                // Сохранение не критично для текущего экрана; молча пропускаем.
            }
        }
    }

    private fun chatToJson(chat: Chat): JSONObject {
        val msgs = JSONArray()
        chat.messages.forEach { msgs.put(messageToJson(it)) }
        val vs = JSONObject()
            .put("durationSec", chat.videoSettings.durationSec.toDouble())
            .put("width", chat.videoSettings.width)
            .put("height", chat.videoSettings.height)
            .put("fps", chat.videoSettings.fps)
        return JSONObject()
            .put("id", chat.id)
            .put("title", chat.title)
            .put("createdAt", chat.createdAt)
            .put("updatedAt", chat.updatedAt)
            .put("modelId", chat.modelId)
            .put("videoMode", chat.videoMode)
            .put("videoSettings", vs)
            .put("messages", msgs)
    }

    private fun chatFromJson(o: JSONObject): Chat {
        val vsObj = o.optJSONObject("videoSettings")
        val vs = if (vsObj != null) {
            VideoSettings(
                durationSec = vsObj.optDouble("durationSec", 5.0).toFloat(),
                width = vsObj.optInt("width", 720),
                height = vsObj.optInt("height", 1280),
                fps = vsObj.optInt("fps", 30)
            )
        } else VideoSettings()
        val msgs = mutableListOf<ChatMessage>()
        val arr = o.optJSONArray("messages")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { msgs += messageFromJson(it) }
            }
        }
        return Chat(
            id = o.optString("id"),
            title = o.optString("title", "Новый чат"),
            createdAt = o.optLong("createdAt", System.currentTimeMillis()),
            updatedAt = o.optLong("updatedAt", System.currentTimeMillis()),
            messages = msgs,
            modelId = o.optString("modelId", "arena-auto").ifBlank { "arena-auto" },
            videoSettings = vs,
            videoMode = o.optBoolean("videoMode", true)
        )
    }

    private fun messageToJson(m: ChatMessage): JSONObject {
        val atts = JSONArray()
        m.attachments.forEach { atts.put(attachmentToJson(it)) }
        val o = JSONObject()
            .put("id", m.id)
            .put("role", m.role.name)
            .put("text", m.text)
            .put("createdAt", m.createdAt)
            .put("attachments", atts)
            .put("videoWidth", m.videoWidth)
            .put("videoHeight", m.videoHeight)
            .put("videoDurationSec", m.videoDurationSec.toDouble())
            .put("videoFps", m.videoFps)
            .put("isError", m.isError)
        m.codeJs?.let { o.put("codeJs", it) }
        m.sourceAudio?.let { o.put("sourceAudio", attachmentToJson(it)) }
        m.renderedVideoPath?.let { o.put("renderedVideoPath", it) }
        m.modelId?.let { o.put("modelId", it) }
        return o
    }

    private fun messageFromJson(o: JSONObject): ChatMessage {
        val atts = mutableListOf<Attachment>()
        val arr = o.optJSONArray("attachments")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { atts += attachmentFromJson(it) }
            }
        }
        return ChatMessage(
            id = o.optString("id"),
            role = try { Role.valueOf(o.optString("role", "USER")) } catch (_: Exception) { Role.USER },
            text = o.optString("text"),
            codeJs = o.optString("codeJs").ifBlank { null },
            createdAt = o.optLong("createdAt"),
            attachments = atts,
            sourceAudio = o.optJSONObject("sourceAudio")?.let { attachmentFromJson(it) },
            renderedVideoPath = o.optString("renderedVideoPath").ifBlank { null },
            videoWidth = o.optInt("videoWidth", 720),
            videoHeight = o.optInt("videoHeight", 1280),
            videoDurationSec = o.optDouble("videoDurationSec", 5.0).toFloat(),
            videoFps = o.optInt("videoFps", 30),
            modelId = o.optString("modelId").ifBlank { null },
            isError = o.optBoolean("isError", false)
        )
    }

    private fun attachmentToJson(a: Attachment): JSONObject {
        val beats = JSONArray()
        a.beats.forEach { beats.put(it) }
        val o = JSONObject()
            .put("id", a.id)
            .put("kind", a.kind.name)
            .put("filePath", a.filePath)
            .put("fileName", a.fileName)
            .put("durationMs", a.durationMs)
            .put("width", a.width)
            .put("height", a.height)
            .put("sampleRate", a.sampleRate)
            .put("channels", a.channels)
            .put("beats", beats)
        a.thumbnailPath?.let { o.put("thumbnailPath", it) }
        a.wavPath?.let { o.put("wavPath", it) }
        a.bpm?.let { o.put("bpm", it) }
        return o
    }

    private fun attachmentFromJson(o: JSONObject): Attachment {
        val beats = mutableListOf<Double>()
        val arr = o.optJSONArray("beats")
        if (arr != null) {
            for (i in 0 until arr.length()) beats += arr.optDouble(i)
        }
        return Attachment(
            id = o.optString("id"),
            kind = try { AttachmentKind.valueOf(o.optString("kind", "IMAGE")) } catch (_: Exception) { AttachmentKind.IMAGE },
            filePath = o.optString("filePath"),
            fileName = o.optString("fileName"),
            durationMs = o.optLong("durationMs"),
            width = o.optInt("width"),
            height = o.optInt("height"),
            thumbnailPath = o.optString("thumbnailPath").ifBlank { null },
            wavPath = o.optString("wavPath").ifBlank { null },
            sampleRate = o.optInt("sampleRate"),
            channels = o.optInt("channels"),
            bpm = if (o.has("bpm") && !o.isNull("bpm")) o.optDouble("bpm") else null,
            beats = beats
        )
    }
}
