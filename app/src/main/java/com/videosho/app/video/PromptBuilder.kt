package com.videosho.app.video

import com.videosho.app.data.Attachment
import com.videosho.app.data.AttachmentKind
import com.videosho.app.data.VideoSettings
import java.util.Locale

/**
 * Собирает системный и пользовательский промпты для генерации видео кодом.
 *
 * Главный контракт: нейросеть возвращает ОДИН блок ```video с функцией
 * draw(ctx, t, w, h). Приложение выполняет этот код в WebView покадрово
 * и кодирует результат в MP4.
 */
object PromptBuilder {

    fun systemPrompt(videoMode: Boolean): String {
        if (!videoMode) {
            return "Ты — полезный ассистент в Android-приложении Video-SH. Отвечай на русском языке, " +
                "если пользователь пишет по-русски. Отвечай кратко и по делу."
        }
        return """
Ты — генератор видео кодом для Android-приложения Video-SH. Приложение выполняет твой JavaScript на устройстве, снимает каждый кадр с canvas и собирает MP4.

Если пользователь просит видео, анимацию, ролик или заставку — ответь так:
1) Одно короткое предложение по-русски, что ты сделал.
2) Затем РОВНО ОДИН блок кода вида:
```video
// твой JS здесь
```

Правила кода (важно!):
- Нужна функция: function draw(ctx, t, w, h) { ... }
  ctx — CanvasRenderingContext2D; t — секунды от начала (0..длительность); w, h — ширина и высота холста в пикселях.
- draw должна быть ЧИСТОЙ функцией времени: одинаковый t — одинаковая картинка. Никакого Math.random() в draw! Для псевдослучайности используй rand(seed) или mulberry(seed) с фиксированным зерном.
- Каждый кадр рисуй фон полностью (ctx.fillRect на весь холст или градиент).
- Запрещено: DOM-элементы, requestAnimationFrame, fetch/сеть, внешние картинки, шрифты и библиотеки, звук, alert.
- Доступные готовые helpers: clamp, lerp, invLerp, smoothstep, easeInOut, easeOut, fract, pingpong, rand(seed), mulberry(seed), константа TAU.
- Текст: ctx.font = 'bold 64px sans-serif'; ctx.fillText('...', x, y). Кириллица поддерживается.
- Длительность НЕ объявляй сама: она уже задана приложением в переменной window.__duration (и в параметрах запроса). Если пользовательская музыка приложена, в window.__beats лежат секунды ударов (битов), в window.__audioDuration — длительность музыки в секундах: синхронизируй вспышки/появления с битами.
- Пиши код самодостаточно: все данные (частицы, звёзды и т.п.) вычисляй из t и фиксированных массивов/генераторов с зерном внутри draw или снаружи константами.
- Код должен работать при любом t от 0 до длительности, без накопления состояния между кадрами.

Пример хорошего кода:
```video
function draw(ctx, t, w, h) {
  var g = ctx.createLinearGradient(0, 0, 0, h);
  g.addColorStop(0, '#0b1026'); g.addColorStop(1, '#3b1d5e');
  ctx.fillStyle = g; ctx.fillRect(0, 0, w, h);
  var rng = mulberry(42);
  for (var i = 0; i < 90; i++) {
    var x = rng() * w, y = rng() * h, r = 1 + rng() * 2.5;
    var tw = 0.5 + 0.5 * Math.sin(t * 2 + i);
    ctx.fillStyle = 'rgba(255,255,255,' + (0.25 + 0.6 * tw).toFixed(3) + ')';
    ctx.beginPath(); ctx.arc(x, y, r, 0, TAU); ctx.fill();
  }
  var p = easeOut(clamp(t / 1.2, 0, 1));
  ctx.fillStyle = '#ffffff';
  ctx.font = 'bold ' + Math.round(h * 0.09) + 'px sans-serif';
  ctx.textAlign = 'center';
  ctx.fillText('Привет!', w / 2, h * 0.55 + (1 - p) * 40);
}
```

Если пользователь просит ИСПРАВИТЬ код (приложена ошибка выполнения) — верни только исправленный блок ```video и одно предложение перед ним.
Если пользователь задаёт обычный вопрос не про видео — ответь текстом без кода.
Язык ответа и текста в видео — русский, если пользователь пишет по-русски.
""".trimIndent()
    }

    /** Текст пользовательского сообщения с параметрами видео и сведениями о вложениях. */
    fun userText(
        rawUserText: String,
        attachments: List<Attachment>,
        settings: VideoSettings,
        videoMode: Boolean
    ): String {
        val sb = StringBuilder(rawUserText.trim())
        if (!videoMode) return sb.toString()

        val aspect = VideoSettings.aspectLabel(settings.width, settings.height)
        sb.append("\n\n[Параметры видео: ")
            .append(settings.width).append("x").append(settings.height)
            .append(" (").append(aspect).append("), длительность ").append(settings.durationSec.toInt())
            .append(" сек., ").append(settings.fps).append(" к/с. w=").append(settings.width)
            .append(", h=").append(settings.height).append(".]")

        for (att in attachments) {
            when (att.kind) {
                AttachmentKind.VIDEO -> {
                    sb.append("\n[Пользователь приложил ПРИМЕР ВИДЕО (кадры приложены к сообщению картинками): ")
                        .append(att.fileName)
                    if (att.durationMs > 0) sb.append(", длительность ").append(formatSeconds(att.durationMs / 1000.0)).append(" сек.")
                    if (att.width > 0) sb.append(", размер ").append(att.width).append("x").append(att.height)
                    sb.append(". Повтори именно стиль, движение, скорость, цвета и композицию этого примера в своём коде draw. Если пользователь не указал длительность дольше примера — сделай ролик длительностью примерно как пример.]")
                }
                AttachmentKind.AUDIO -> {
                    sb.append("\n[Пользователь приложил МУЗЫКУ: ").append(att.fileName)
                    if (att.durationMs > 0) sb.append(", длительность ").append(formatSeconds(att.durationMs / 1000.0)).append(" сек.")
                    att.bpm?.let { sb.append(", примерный темп ").append(String.format(Locale.US, "%.0f", it)).append(" BPM") }
                    if (att.beats.isNotEmpty()) {
                        sb.append(". Биты (секунды): ")
                        sb.append(att.beats.take(96).joinToString(", ") { String.format(Locale.US, "%.2f", it) })
                        sb.append(". Синхронизируй появление элементов, вспышки и пульс с этими битами; сделай длительность ролика равной длительности музыки (window.__audioDuration), если это разумно (до 30 секунд).")
                    }
                    sb.append(" Музыка будет автоматически добавлена в готовый MP4.]")
                }
                AttachmentKind.IMAGE -> {
                    sb.append("\n[Пользователь приложил картинку ").append(att.fileName)
                    sb.append(". Используй её цвета/стиль/композицию как референс (картинка приложена к сообщению).]")
                }
            }
        }
        return sb.toString()
    }

    fun fixCodeRequest(codeJs: String, errorText: String, settings: VideoSettings): String {
        return """
Код видео ниже не выполнился в превью приложения. Ошибка: $errorText

Код:
```video
$codeJs
```

Верни ИСПРАВЛЕННЫЙ код: одно короткое предложение и ровно один блок ```video с функцией draw(ctx, t, w, h). Параметры холста: ${settings.width}x${settings.height}, длительность ${settings.durationSec.toInt()} сек. Не используй Math.random() без зерна, DOM и requestAnimationFrame.
""".trimIndent()
    }

    private fun formatSeconds(sec: Double): String = String.format(Locale.US, "%.1f", sec)
}
