package com.videosho.app.data

import java.util.UUID

enum class Role { USER, ASSISTANT }

enum class AttachmentKind { VIDEO, AUDIO, IMAGE }

/** Вложенный файл пользователя: пример видео, музыка или картинка. Файл уже скопирован в память приложения. */
data class Attachment(
    val id: String = UUID.randomUUID().toString(),
    val kind: AttachmentKind,
    val filePath: String,
    val fileName: String,
    val durationMs: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
    /** Локальный JPEG-превью (первый кадр видео / уменьшенная картинка), может быть null. */
    val thumbnailPath: String? = null,
    /** Для аудио: путь к декодированному WAV (PCM), который потом встраивается в MP4. */
    val wavPath: String? = null,
    val sampleRate: Int = 0,
    val channels: Int = 0,
    val bpm: Double? = null,
    val beats: List<Double> = emptyList()
)

/** Настройки генерируемого видео: размер кадра, длительность и частота кадров. */
data class VideoSettings(
    val durationSec: Float = 5f,
    val width: Int = 720,
    val height: Int = 1280,
    val fps: Int = 30
) {
    companion object {
        val PRESETS = listOf(
            VideoSettings(5f, 720, 1280, 30),
            VideoSettings(5f, 1280, 720, 30),
            VideoSettings(5f, 960, 960, 30)
        )

        /** Человекочитаемое название соотношения сторон. */
        fun aspectLabel(w: Int, h: Int): String = when {
            w == h -> "1:1"
            w < h -> "9:16"
            else -> "16:9"
        }
    }
}

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: Role,
    /** Текст без блока видео-кода (код лежит в [codeJs]). */
    val text: String = "",
    /** JavaScript код анимации (только для ответов ассистента в видео-режиме). */
    val codeJs: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val attachments: List<Attachment> = emptyList(),
    /** Музыка из сообщения пользователя, под которую собран этот ролик (для превью и рендера). */
    val sourceAudio: Attachment? = null,
    /** Готовый MP4 после рендера на устройстве. */
    val renderedVideoPath: String? = null,
    val videoWidth: Int = 720,
    val videoHeight: Int = 1280,
    val videoDurationSec: Float = 5f,
    val videoFps: Int = 30,
    val modelId: String? = null,
    val isError: Boolean = false
)

data class Chat(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "Новый чат",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val messages: List<ChatMessage> = emptyList(),
    val modelId: String = "arena-auto",
    val videoSettings: VideoSettings = VideoSettings(),
    val videoMode: Boolean = true
)

/** Модель из GET https://api.arena.ai/v1/models */
data class ArenaModel(
    val id: String,
    val ownedBy: String? = null
)
