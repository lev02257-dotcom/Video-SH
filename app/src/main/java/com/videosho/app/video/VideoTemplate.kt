package com.videosho.app.video

import java.util.Locale

/**
 * Оборачивает JavaScript пользователя в полноценную HTML-страницу с canvas.
 *
 * Контракт кода от нейросети:
 *   function draw(ctx, t, w, h) { ... }
 * где t — секунды от начала ролика, w/h — размер холста.
 * Один и тот же t всегда даёт одну и ту же картинку, поэтому приложение
 * может рендерить видео покадрово: для каждого кадра вызвать __drawAt(t),
 * снять canvas и отдать кадр в видео-кодер.
 */
object VideoTemplate {

    fun buildHtml(
        rawUserCode: String,
        width: Int,
        height: Int,
        durationSec: Float,
        beats: List<Double> = emptyList(),
        audioDurationSec: Float = 0f
    ): String {
        val userCode = escapeForHtmlScript(normalize(rawUserCode))
        val beatsJson = beats.joinToString(separator = ",", prefix = "[", postfix = "]") { v ->
            String.format(Locale.US, "%.3f", v)
        }
        return TEMPLATE
            .replace("__VIDEO_WIDTH__", width.toString())
            .replace("__VIDEO_HEIGHT__", height.toString())
            .replace("__VIDEO_DURATION__", String.format(Locale.US, "%.3f", durationSec))
            .replace("__VIDEO_AUDIO_DURATION__", String.format(Locale.US, "%.3f", audioDurationSec))
            .replace("__VIDEO_BEATS__", beatsJson)
            .replace("__USER_CODE__", userCode)
    }

    /**
     * Приводит код от модели к чистому JS:
     * - если пришёл полный HTML-документ, вытаскиваем тела всех <script>;
     * - убираем `export` у функций (ES-модули в WebView без type=module не заработают).
     */
    fun normalize(raw: String): String {
        var code = raw.trim()
        if (code.contains("<script", ignoreCase = true)) {
            val scripts = SCRIPT_REGEX.findAll(code).map { it.groupValues[1] }.filter { it.isNotBlank() }.toList()
            if (scripts.isNotEmpty()) code = scripts.joinToString("\n;\n")
        }
        code = code.replace(EXPORT_REGEX, "$1")
        return code.trim()
    }

    private val SCRIPT_REGEX = Regex("<script[^>]*>(.*?)</script\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val EXPORT_REGEX = Regex("(?m)^([ \\t]*)export\\s+(?=(?:default\\s+)?(?:function|const|let|var|class))")

    private fun escapeForHtmlScript(code: String): String =
        code.replace("</script", "<\\/script", ignoreCase = true)

    private val TEMPLATE = """<!doctype html>
<html lang="ru">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>
  html, body { margin:0; padding:0; background:#000; overflow:hidden; width:100%; height:100%; }
  canvas { display:block; width:100vw; height:100vh; }
</style>
</head>
<body>
<canvas id="c" width="__VIDEO_WIDTH__" height="__VIDEO_HEIGHT__"></canvas>
<script>
window.__duration = __VIDEO_DURATION__;
window.__audioDuration = __VIDEO_AUDIO_DURATION__;
window.__beats = __VIDEO_BEATS__;
window.__errors = [];
window.__t = 0;
window.__paused = false;
window.addEventListener('error', function(e){
  try { window.__errors.push(String(e.message || e.error || 'Ошибка в коде видео')); } catch(_){}
  if (window.__errors.length > 20) window.__errors.shift();
});
(function(){
  var oe = console.error;
  console.error = function(){ try { window.__errors.push(Array.prototype.map.call(arguments, function(a){ return String(a); }).join(' ')); } catch(_){} oe.apply(console, arguments); };
})();
// --- Вспомогательные функции, доступные коду нейросети ---
var TAU = Math.PI * 2;
function clamp(v, a, b){ return Math.max(a, Math.min(b, v)); }
function lerp(a, b, t){ return a + (b - a) * t; }
function invLerp(a, b, x){ return b === a ? 0 : (x - a) / (b - a); }
function smoothstep(a, b, x){ var t = clamp((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t); }
function easeInOut(t){ t = clamp(t, 0, 1); return t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2; }
function easeOut(t){ t = clamp(t, 0, 1); return 1 - Math.pow(1 - t, 3); }
function fract(x){ return x - Math.floor(x); }
function pingpong(t, d){ if (d <= 0) return 0; var c = t % (2 * d); return c < d ? c / d : 1 - (c - d) / d; }
function rand(seed){ var x = Math.sin(seed * 127.1 + 311.7) * 43758.5453; return x - Math.floor(x); }
function mulberry(seed){
  var a = seed >>> 0;
  return function(){
    a = (a + 0x6D2B79F5) | 0;
    var t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}
</script>
<script>
__USER_CODE__
</script>
<script>
// --- Альтернативные имена главной функции (если модель назвала её не draw) ---
if (typeof draw === 'undefined') {
  if (typeof frame === 'function') { window.draw = function(ctx, t, w, h){ frame(t); }; }
  else if (typeof render === 'function') { window.draw = function(ctx, t, w, h){ render(t); }; }
  else if (typeof animate === 'function') { window.draw = function(ctx, t, w, h){ animate(t); }; }
  else if (typeof update === 'function') { window.draw = function(ctx, t, w, h){ update(t); }; }
}
(function(){
  var cv = document.getElementById('c');
  var ctx = cv.getContext('2d');
  window.__drawAt = function(t){
    try {
      ctx.clearRect(0, 0, cv.width, cv.height);
      draw(ctx, t, cv.width, cv.height);
    } catch (e) {
      var msg = String((e && e.message) || e);
      if (window.__errors.indexOf(msg) === -1) window.__errors.push(msg);
    }
  };
  window.__capture = function(t){
    window.__drawAt(t);
    return cv.toDataURL('image/png');
  };
  window.__setPaused = function(p){ window.__paused = !!p; };
  window.__setTime = function(t){
    var d = window.__duration > 0 ? window.__duration : 1;
    window.__t = ((t % d) + d) % d;
    window.__drawAt(window.__t);
  };
  window.__probe = function(){
    return JSON.stringify({
      ready: true,
      hasDraw: typeof draw === 'function',
      errors: window.__errors.slice(0, 5),
      t: window.__t
    });
  };
  var last = performance.now();
  function loop(now){
    var dt = Math.min(0.1, (now - last) / 1000);
    last = now;
    if (!window.__paused) {
      var d = window.__duration > 0 ? window.__duration : 1;
      window.__t = (window.__t + dt) % d;
    }
    window.__drawAt(window.__t);
    requestAnimationFrame(loop);
  }
  window.__drawAt(0);
  requestAnimationFrame(loop);
})();
</script>
</body>
</html>"""
}
