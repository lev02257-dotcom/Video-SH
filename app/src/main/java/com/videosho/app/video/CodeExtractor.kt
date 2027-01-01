package com.videosho.app.video

/**
 * Достаёт код видео из ответа нейросети.
 *
 * Нейросеть по системному промпту присылает один блок ```video ... ```
 * (допустимы также ```html, ```javascript, ```js или блок без языка,
 * если внутри есть функция draw). Первый подходящий блок считается
 * кодом анимации, остальные блоки остаются в тексте как обычный код.
 */
object CodeExtractor {

    data class Extracted(
        val textWithoutCode: String,
        val code: String?,
        val lang: String?
    )

    private val fenceRegex = Regex("```([A-Za-z0-9_\\-+#.]*)[ \\t]*\\n(.*?)```", RegexOption.DOT_MATCHES_ALL)

    private val videoLangs = setOf("video", "html", "htm", "javascript", "js", "typescript", "ts", "canvas")

    fun extract(raw: String): Extracted {
        val matches = fenceRegex.findAll(raw).toList()
        if (matches.isEmpty()) {
            // Иногда модель присылает код без оградительных блоков — примем целиком,
            // если находится функция draw.
            val trimmed = raw.trim()
            return if (looksLikeDrawCode(trimmed)) {
                Extracted(textWithoutCode = "", code = trimmed, lang = "video")
            } else {
                Extracted(textWithoutCode = raw, code = null, lang = null)
            }
        }

        var chosen: MatchResult? = null
        var chosenLang = ""
        for (m in matches) {
            val lang = m.groupValues[1].lowercase()
            val body = m.groupValues[2]
            if (lang in videoLangs || looksLikeDrawCode(body) || body.contains("<html", ignoreCase = true)) {
                chosen = m
                chosenLang = lang.ifBlank { "video" }
                break
            }
        }
        if (chosen == null) {
            return Extracted(textWithoutCode = raw, code = null, lang = null)
        }

        val code = chosen.groupValues[2].trim()
        val text = raw.removeRange(chosen.range).trim()
        // В начале легитимного ответа модель иногда пишет <!doctype ...> без блока —
        // это уже ловится в VideoTemplate.normalize.
        return Extracted(textWithoutCode = text, code = code, lang = chosenLang)
    }

    fun looksLikeDrawCode(code: String): Boolean {
        return DRAW_REGEX.containsMatchIn(code) ||
            code.contains("requestAnimationFrame") && code.contains("getContext(") ||
            code.contains("<canvas", ignoreCase = true) && code.contains("<script", ignoreCase = true)
    }

    private val DRAW_REGEX = Regex(
        "(?:function\\s+draw\\s*\\(|(?:const|let|var)\\s+draw\\s*=|draw\\s*=\\s*(?:function|\\())"
    )

    /**
     * Если код сам задаёт длительность (const DURATION = 7.5), уважаем её,
     * но ограничиваем диапазоном 1..30 секунд. Иначе — длительность из настроек чата.
     */
    fun extractDurationSec(code: String?, fallback: Float): Float {
        if (code.isNullOrBlank()) return fallback
        val m = DURATION_REGEX.find(code) ?: return fallback
        val v = m.groupValues[1].toFloatOrNull() ?: return fallback
        return v.coerceIn(1f, 30f)
    }

    private val DURATION_REGEX = Regex(
        "(?:DURATION|__duration)\\s*=\\s*([0-9]+(?:\\.[0-9]+)?)"
    )

    /** Размер canvas, если код сам его задал в HTML (<canvas width=.. height=..>). */
    fun extractCanvasSize(code: String?): Pair<Int, Int>? {
        if (code.isNullOrBlank()) return null
        val m = CANVAS_REGEX.find(code) ?: return null
        val w = m.groupValues[1].toIntOrNull() ?: return null
        val h = m.groupValues[2].toIntOrNull() ?: return null
        if (w < 16 || h < 16 || w > 3840 || h > 3840) return null
        return w to h
    }

    private val CANVAS_REGEX = Regex(
        "width=[\"']?(\\d+)[\"']?[^>]*height=[\"']?(\\d+)",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
}
