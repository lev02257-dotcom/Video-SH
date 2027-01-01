package com.videosho.app.data

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Клиент Arena API (OpenAI-совместимый формат).
 *
 * Документация: https://platform.arena.ai/docs/api
 * - Base URL: https://api.arena.ai/v1
 * - Заголовок: Authorization: Bearer <ключ sk-arena-...>
 * - GET  /models           — список моделей, доступных ключу
 * - POST /chat/completions — чат (stream: true, формат SSE)
 */
class ArenaApi {

    class ApiException(
        val httpCode: Int?,
        message: String,
        val retryAfterSec: Long? = null,
        val isNetwork: Boolean = false
    ) : Exception(message)

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /** Сообщение для API: текст + опциональные картинки (data: URL — кадры из видео-примера). */
    data class ApiMessage(
        val role: String,
        val text: String,
        val imageDataUrls: List<String> = emptyList()
    )

    suspend fun fetchModels(apiKey: String): List<ArenaModel> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$BASE_URL/models")
            .get()
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "application/json")
            .build()
        val response = try {
            client.newCall(request).execute()
        } catch (e: IOException) {
            throw ApiException(null, networkMessage(e), isNetwork = true)
        }
        response.use { resp ->
            if (!resp.isSuccessful) {
                throw mapHttpError(resp.code, readBodyQuietly(resp), resp.header("Retry-After"))
            }
            val body = resp.body?.string().orEmpty()
            val json = JSONObject(body)
            val data = json.optJSONArray("data") ?: return@use emptyList()
            val models = mutableListOf<ArenaModel>()
            // arena-auto всегда доступен и рекомендуется для кода — ставим первым.
            models += ArenaModel(id = "arena-auto", ownedBy = "Arena (автовыбор)")
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val id = item.optString("id").trim()
                if (id.isBlank() || id == "arena-auto") continue
                models += ArenaModel(id = id, ownedBy = item.optString("owned_by").ifBlank { null })
            }
            models
        }
    }

    /**
     * Стриминговая генерация. Каждый кусочек текста отдаётся в [onDelta],
     * в конце возвращается полный текст ответа. Отмена корутины отменяет HTTP-вызов.
     */
    suspend fun chat(
        apiKey: String,
        model: String,
        messages: List<ApiMessage>,
        onDelta: (String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val collected = StringBuilder()
        val collectDelta: (String) -> Unit = { delta ->
            collected.append(delta)
            onDelta(delta)
        }
        val payload = buildPayload(model, messages, stream = true)
        val request = Request.Builder()
            .url("$BASE_URL/chat/completions")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream, application/json")
            .build()

        val call = client.newCall(request)
        suspendCancellableCoroutine { cont: CancellableContinuation<Unit> ->
            cont.invokeOnCancellation { try { call.cancel() } catch (_: Exception) {} }
            Thread {
                try {
                    call.execute().use { resp ->
                        if (!resp.isSuccessful) {
                            cont.resumeWithException(
                                mapHttpError(resp.code, readBodyQuietly(resp), resp.header("Retry-After"))
                            )
                            return@Thread
                        }
                        val contentType = resp.header("Content-Type").orEmpty()
                        if (contentType.contains("text/event-stream") || contentType.contains("ndjson")) {
                            val source = resp.body?.source()
                            var line: String?
                            while ((source?.readUtf8Line().also { line = it }) != null) {
                                val l = line!!.trim()
                                if (!l.startsWith("data:")) continue
                                val data = l.removePrefix("data:").trim()
                                if (data == "[DONE]") break
                                val delta = parseDelta(data)
                                if (delta.isNotEmpty()) collectDelta(delta)
                            }
                        } else {
                            // Сервер вернул обычный JSON (без стрима) — choices[0].message.content.
                            val body = resp.body?.string().orEmpty()
                            val text = parseFullContent(body)
                            if (text.isNotEmpty()) collectDelta(text)
                        }
                        if (!cont.isCompleted) cont.resume(Unit)
                    }
                } catch (e: Exception) {
                    if (!cont.isCompleted) {
                        cont.resumeWithException(
                            if (e is ApiException) e
                            else if (e is IOException) ApiException(null, networkMessage(e), isNetwork = true)
                            else e
                        )
                    }
                }
            }.start()
        }
        collected.toString()
    }

    private fun buildPayload(model: String, messages: List<ApiMessage>, stream: Boolean): JSONObject {
        val arr = JSONArray()
        for (msg in messages) {
            val obj = JSONObject()
            obj.put("role", msg.role)
            if (msg.imageDataUrls.isEmpty()) {
                obj.put("content", msg.text)
            } else {
                val parts = JSONArray()
                parts.put(JSONObject().put("type", "text").put("text", msg.text))
                for (url in msg.imageDataUrls) {
                    parts.put(
                        JSONObject()
                            .put("type", "image_url")
                            .put("image_url", JSONObject().put("url", url))
                    )
                }
                obj.put("content", parts)
            }
            arr.put(obj)
        }
        return JSONObject()
            .put("model", model)
            .put("messages", arr)
            .put("stream", stream)
    }

    private fun parseDelta(data: String): String {
        return try {
            val json = JSONObject(data)
            val choices = json.optJSONArray("choices") ?: return ""
            if (choices.length() == 0) return ""
            val choice = choices.optJSONObject(0) ?: return ""
            val delta = choice.optJSONObject("delta")
            if (delta != null) {
                val c = delta.optString("content")
                if (c.isNotEmpty()) return c
            }
            val message = choice.optJSONObject("message")
            if (message != null) return contentToText(message.opt("content"))
            val text = choice.optString("text")
            if (text.isNotEmpty()) text else ""
        } catch (_: Exception) {
            ""
        }
    }

    private fun parseFullContent(body: String): String {
        return try {
            val json = JSONObject(body)
            val choices = json.optJSONArray("choices") ?: return ""
            if (choices.length() == 0) return ""
            val choice = choices.optJSONObject(0) ?: return ""
            val message = choice.optJSONObject("message")
            if (message != null) return contentToText(message.opt("content"))
            choice.optString("text")
        } catch (_: Exception) {
            ""
        }
    }

    private fun contentToText(content: Any?): String {
        return when (content) {
            is String -> content
            is JSONArray -> {
                val sb = StringBuilder()
                for (i in 0 until content.length()) {
                    val part = content.optJSONObject(i) ?: continue
                    val t = part.optString("text")
                    if (t.isNotEmpty()) sb.append(t)
                }
                sb.toString()
            }
            else -> ""
        }
    }

    private fun readBodyQuietly(resp: okhttp3.Response): String {
        return try {
            resp.body?.string().orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    private fun mapHttpError(code: Int, body: String, retryAfter: String?): ApiException {
        val serverMsg = try {
            val json = JSONObject(body)
            val err = json.optJSONObject("error")
            err?.optString("message")?.ifBlank { null } ?: json.optString("message").ifBlank { null }
        } catch (_: Exception) {
            null
        }
        val retrySec = retryAfter?.toLongOrNull()
        val message = when (code) {
            401 -> "Ключ не работает (401). Проверьте, что ключ скопирован целиком и начинается с sk-arena, либо создайте новый на platform.arena.ai/dashboard/keys."
            402, 403 -> "Модель недоступна для этого ключа (код $code): возможно, нет средств на балансе или модель требует оплаты. Попробуйте arena-auto или другую модель.${serverMsg?.let { " Сервер: $it" } ?: ""}"
            404 -> "Модель не найдена (404). Выберите другую модель в списке сверху${serverMsg?.let { ": $it" } ?: ""}."
            429 -> "Слишком много запросов (429). Подождите${retrySec?.let { " примерно $it сек." } ?: ""} и попробуйте ещё раз."
            in 500..599 -> "Сервер Arena временно недоступен ($code). Попробуйте чуть позже.${serverMsg?.let { " $it" } ?: ""}"
            else -> "Ошибка API ($code)${serverMsg?.let { ": $it" } ?: ""}"
        }
        return ApiException(httpCode = code, message = message, retryAfterSec = retrySec)
    }

    private fun networkMessage(e: Exception): String =
        "Нет соединения с api.arena.ai. Проверьте интернет (если приложение не открывается — попробуйте отключить VPN): ${e.message ?: e.javaClass.simpleName}"

    companion object {
        const val BASE_URL = "https://api.arena.ai/v1"
        const val DASHBOARD_KEYS_URL = "https://platform.arena.ai/dashboard/keys"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
