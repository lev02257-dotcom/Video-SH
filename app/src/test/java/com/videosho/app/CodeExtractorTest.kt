package com.videosho.app

import com.videosho.app.video.CodeExtractor
import com.videosho.app.video.PromptBuilder
import com.videosho.app.video.VideoTemplate
import com.videosho.app.data.VideoSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeExtractorTest {

    @Test
    fun extractsVideoBlockAndRemovesItFromText() {
        val raw = """
            Готово, вот ваше видео!
            ```video
            function draw(ctx, t, w, h) { ctx.fillRect(0, 0, w, h); }
            ```
            """.trimIndent()
        val extracted = CodeExtractor.extract(raw)
        assertEquals("Готово, вот ваше видео!", extracted.textWithoutCode)
        assertNotNull(extracted.code)
        assertTrue(extracted.code!!.contains("function draw"))
    }

    @Test
    fun extractsJsBlockWithDrawFunction() {
        val raw = "Смотрите:\n```javascript\nfunction draw(ctx,t,w,h){}\n```"
        val extracted = CodeExtractor.extract(raw)
        assertNotNull(extracted.code)
        assertEquals("Смотрите:", extracted.textWithoutCode)
    }

    @Test
    fun plainTextWithoutCodeStaysText() {
        val extracted = CodeExtractor.extract("Просто ответ без кода.")
        assertNull(extracted.code)
        assertEquals("Просто ответ без кода.", extracted.textWithoutCode)
    }

    @Test
    fun htmlDocumentIsTreatedAsVideoCode() {
        val raw = "```html\n<html><body><canvas id=\"c\" width=\"720\" height=\"1280\"></canvas><script>function draw(ctx,t,w,h){}</script></body></html>\n```"
        val extracted = CodeExtractor.extract(raw)
        assertNotNull(extracted.code)
        val template = VideoTemplate.buildHtml(extracted.code!!, 720, 1280, 5f)
        assertTrue(template.contains("function draw(ctx,t,w,h){}"))
        assertEquals(720 to 1280, CodeExtractor.extractCanvasSize(extracted.code))
    }

    @Test
    fun durationFromCodeIsRespectedAndClamped() {
        assertEquals(7.5f, CodeExtractor.extractDurationSec("const DURATION = 7.5;", 5f))
        assertEquals(30f, CodeExtractor.extractDurationSec("const DURATION = 99;", 5f))
        assertEquals(5f, CodeExtractor.extractDurationSec("function draw(){}", 5f))
    }

    @Test
    fun templateInjectsSizeDurationAndBeats() {
        val html = VideoTemplate.buildHtml(
            rawUserCode = "function draw(ctx,t,w,h){}",
            width = 720,
            height = 1280,
            durationSec = 5f,
            beats = listOf(0.5, 1.0, 1.5),
            audioDurationSec = 12f
        )
        assertTrue(html.contains("width=\"720\""))
        assertTrue(html.contains("height=\"1280\""))
        assertTrue(html.contains("window.__duration = 5.000"))
        assertTrue(html.contains("window.__beats = [0.500,1.000,1.500]"))
        assertTrue(html.contains("window.__audioDuration = 12.000"))
        assertTrue(html.contains("window.__capture"))
    }

    @Test
    fun systemPromptContainsDrawContract() {
        val prompt = PromptBuilder.systemPrompt(videoMode = true)
        assertTrue(prompt.contains("function draw(ctx, t, w, h)"))
        assertTrue(prompt.contains("```video"))
        assertTrue(prompt.contains("Math.random()"))
    }

    @Test
    fun userTextMentionsVideoParametersAndBeats() {
        val settings = VideoSettings(durationSec = 5f, width = 720, height = 1280, fps = 30)
        val text = PromptBuilder.userText("Сделай ролик про море", emptyList(), settings, videoMode = true)
        assertTrue(text.contains("720x1280"))
        assertTrue(text.contains("9:16"))
        assertTrue(text.contains("30 к/с"))
    }
}
