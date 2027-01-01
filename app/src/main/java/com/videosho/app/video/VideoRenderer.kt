package com.videosho.app.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import android.util.Base64
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Покадровый рендер видео на устройстве:
 * 1) код нейросети выполняется в (невидимом) WebView;
 * 2) для каждого кадра вызывается draw(ctx, t) и снимается PNG с canvas;
 * 3) кадры конвертируются в YUV420 и кодируются MediaCodec в H.264;
 * 4) если приложена музыка (декодированный WAV), она кодируется в AAC
 *    и кладётся второй дорожкой в тот же MP4 через MediaMuxer.
 */
class VideoRenderer(private val context: Context) {

    class RenderException(message: String) : Exception(message)

    suspend fun render(
        rawCode: String,
        widthIn: Int,
        heightIn: Int,
        fps: Int,
        durationSec: Float,
        beats: List<Double> = emptyList(),
        audioWavPath: String? = null,
        audioSampleRate: Int = 0,
        audioChannels: Int = 0,
        onProgress: (Float) -> Unit = {}
    ): File = withContext(Dispatchers.IO) {
        // H.264 любит размеры, кратные 16 (выравнивание страйдов у аппаратных кодеров).
        val width = alignDown(widthIn.coerceAtLeast(64), 16)
        val height = alignDown(heightIn.coerceAtLeast(64), 16)
        val frameRate = fps.coerceIn(10, 60)
        val totalFrames = maxOf(1, (durationSec * frameRate).roundToInt())
        val audioDurationSec = if (audioWavPath != null && audioSampleRate > 0) {
            val f = File(audioWavPath)
            if (f.exists() && audioChannels > 0) {
                val frames = (f.length() - 44).coerceAtLeast(0) / (2L * audioChannels)
                (frames.toDouble() / audioSampleRate).toFloat()
            } else 0f
        } else 0f

        val html = VideoTemplate.buildHtml(
            rawUserCode = rawCode,
            width = width,
            height = height,
            durationSec = durationSec,
            beats = beats,
            audioDurationSec = audioDurationSec
        )

        val outputFile = File(
            MediaUtils.rendersDir(context),
            "video_${System.currentTimeMillis()}.mp4"
        )

        val capture = withContext(Dispatchers.Main) { FrameCapture(context.applicationContext, width, height) }
        var videoEncoder: MediaCodec? = null
        var audioEncoder: MediaCodec? = null
        var muxer: Muxer? = null
        var audioThread: Thread? = null
        try {
            withContext(Dispatchers.Main) { capture.loadAndWait(html) }
            val probe = withContext(Dispatchers.Main) { capture.probe() }
            if (probe == null || !probe.optBoolean("hasDraw", false)) {
                val errors = probe?.optJSONArray("errors")
                val firstError = errors?.optString(0).orEmpty()
                throw RenderException(
                    "В коде нет функции draw(ctx, t, w, h), поэтому ролик собрать не получилось." +
                        if (firstError.isNotBlank()) " Ошибка превью: $firstError" else ""
                )
            }

            // --- Видео-энкодер ---
            val colorFormat = chooseColorFormat()
            val usePlanar = colorFormat != COLOR_NV12
            val bitrate = (width.toLong() * height * frameRate * 0.15).toInt().coerceIn(1_500_000, 14_000_000)
            val videoFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, colorFormat)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val vEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            videoEncoder = vEncoder
            vEncoder.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            vEncoder.start()

            // --- Аудио-энкодер (если есть музыка) ---
            val wavFile = audioWavPath?.let { File(it) }
            val hasAudioSource = wavFile != null && wavFile.exists() && wavFile.length() > 44 &&
                audioSampleRate > 0 && audioChannels in 1..2
            var aEncoder: MediaCodec? = null
            if (hasAudioSource) {
                try {
                    val audioFormat = MediaFormat.createAudioFormat(
                        MediaFormat.MIMETYPE_AUDIO_AAC, audioSampleRate, audioChannels
                    ).apply {
                        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                        setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                    }
                    aEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                    audioEncoder = aEncoder
                    aEncoder.configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    aEncoder.start()
                } catch (e: Exception) {
                    // Музыка не закодировалась — собираем видео без звука, а не падаем целиком.
                    aEncoder = null
                    audioEncoder = null
                }
            }

            val outMuxer = Muxer(outputFile, wantsAudio = aEncoder != null)
            muxer = outMuxer

            // Дожидаемся форматов энкодеров, чтобы muxer мог стартовать со всеми дорожками.
            awaitVideoFormat(vEncoder, outMuxer, timeoutMs = 2_000)
            if (aEncoder != null) {
                val ok = awaitAudioFormat(aEncoder, outMuxer, timeoutMs = 1_500)
                if (!ok) {
                    try { aEncoder.stop() } catch (_: Exception) {}
                    try { aEncoder.release() } catch (_: Exception) {}
                    aEncoder = null
                    audioEncoder = null
                    outMuxer.disableAudio()
                }
            } else {
                outMuxer.disableAudio()
            }

            // Аудио кодируем отдельным потоком параллельно с видео.
            val startedAudioEncoder = aEncoder
            if (startedAudioEncoder != null && wavFile != null) {
                val maxBytes = (durationSec * audioSampleRate * audioChannels * 2).toLong()
                audioThread = Thread {
                    encodeAudioToMuxer(startedAudioEncoder, wavFile, audioSampleRate, audioChannels, maxBytes, outMuxer)
                }.apply { isDaemon = true; start() }
            }

            // --- Покадровый рендер ---
            val converter = YuvConverter(width, height, usePlanar)
            val bufferInfo = MediaCodec.BufferInfo()
            var frame = 0
            while (frame < totalFrames) {
                val t = frame.toFloat() / frameRate
                val bitmap = withContext(Dispatchers.Main) { capture.captureAt(t) }
                    ?: throw RenderException("Не удалось снять кадр ${frame + 1} из canvas")
                try {
                    converter.convert(bitmap)
                    var inputIndex = vEncoder.dequeueInputBuffer(10_000)
                    var waitedMs = 0
                    while (inputIndex < 0 && waitedMs < 5_000) {
                        drainVideo(vEncoder, outMuxer, bufferInfo, waitUs = 10_000)
                        inputIndex = vEncoder.dequeueInputBuffer(0)
                        waitedMs += 10
                    }
                    if (inputIndex < 0) throw RenderException("Видео-кодер не принимает кадры (устройство перегружено?)")
                    val inputBuffer = vEncoder.getInputBuffer(inputIndex)!!
                    inputBuffer.clear()
                    inputBuffer.put(converter.data, 0, min(converter.data.size, inputBuffer.capacity()))
                    val ptsUs = (frame.toLong() * 1_000_000L / frameRate)
                    vEncoder.queueInputBuffer(inputIndex, 0, converter.data.size, ptsUs, 0)
                } finally {
                    bitmap.recycle()
                }
                drainVideo(vEncoder, outMuxer, bufferInfo, waitUs = 0)
                frame++
                onProgress(frame.toFloat() / totalFrames)
            }

            // EOS для видео.
            var eosIndex = vEncoder.dequeueInputBuffer(10_000)
            var eosWait = 0
            while (eosIndex < 0 && eosWait < 5_000) {
                drainVideo(vEncoder, outMuxer, bufferInfo, waitUs = 10_000)
                eosIndex = vEncoder.dequeueInputBuffer(0)
                eosWait += 10
            }
            if (eosIndex >= 0) {
                vEncoder.queueInputBuffer(eosIndex, 0, 0, totalFrames * 1_000_000L / frameRate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }
            var drained = false
            var guard = 0
            while (!drained && guard < 1000) {
                drained = drainVideo(vEncoder, outMuxer, bufferInfo, waitUs = 20_000)
                guard++
            }

            audioThread?.join(15_000)
            outputFile
        } catch (e: RenderException) {
            try { outputFile.delete() } catch (_: Exception) {}
            throw e
        } catch (e: Exception) {
            try { outputFile.delete() } catch (_: Exception) {}
            if (e is kotlinx.coroutines.CancellationException) throw e
            throw RenderException("Не удалось собрать MP4: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            try { videoEncoder?.stop() } catch (_: Exception) {}
            try { videoEncoder?.release() } catch (_: Exception) {}
            try { audioEncoder?.stop() } catch (_: Exception) {}
            try { audioEncoder?.release() } catch (_: Exception) {}
            try { muxer?.stopAndRelease() } catch (_: Exception) {}
            withContext(Dispatchers.Main) { capture.destroy() }
        }
    }

    private fun alignDown(value: Int, align: Int): Int {
        val v = (value / align) * align
        return if (v >= 64) v else value.coerceAtLeast(align)
    }

    // ---------- Энкодеры / muxer ----------

    private fun chooseColorFormat(): Int {
        val wanted = listOf(
            COLOR_PLANAR,
            COLOR_NV12,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
        )
        try {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            for (info in list.codecInfos) {
                if (!info.isEncoder) continue
                val caps = try { info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC) } catch (_: Exception) { continue }
                for (w in wanted) {
                    if (caps.colorFormats.contains(w)) return w
                }
            }
        } catch (_: Exception) {
            // Упадём в значение по умолчанию ниже.
        }
        return COLOR_PLANAR
    }

    /** Дренит выход видео-энкодера; возвращает true при EOS. */
    private fun drainVideo(
        encoder: MediaCodec,
        muxer: Muxer,
        info: MediaCodec.BufferInfo,
        waitUs: Long
    ): Boolean {
        var eos = false
        var index = encoder.dequeueOutputBuffer(info, waitUs)
        while (index >= 0) {
            val buffer = encoder.getOutputBuffer(index)
            if (buffer != null && info.size > 0) {
                buffer.position(info.offset)
                buffer.limit(info.offset + info.size)
                muxer.writeVideo(buffer, info)
            }
            encoder.releaseOutputBuffer(index, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) eos = true
            if (waitUs == 0L) break
            index = encoder.dequeueOutputBuffer(info, 0)
        }
        if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            muxer.setVideoFormat(encoder.outputFormat)
        }
        return eos
    }

    private fun awaitVideoFormat(encoder: MediaCodec, muxer: Muxer, timeoutMs: Long): Boolean {
        val info = MediaCodec.BufferInfo()
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            val index = encoder.dequeueOutputBuffer(info, 10_000)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                muxer.setVideoFormat(encoder.outputFormat)
                return muxer.videoTrack >= 0
            } else if (index >= 0) {
                // Буфер до старта muxer писать некуда — просто освобождаем.
                encoder.releaseOutputBuffer(index, false)
            }
        }
        return muxer.videoTrack >= 0
    }

    private fun awaitAudioFormat(encoder: MediaCodec, muxer: Muxer, timeoutMs: Long): Boolean {
        val info = MediaCodec.BufferInfo()
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            val index = encoder.dequeueOutputBuffer(info, 10_000)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                muxer.setAudioFormat(encoder.outputFormat)
                return muxer.audioTrack >= 0
            } else if (index >= 0) {
                encoder.releaseOutputBuffer(index, false)
            }
        }
        return muxer.audioTrack >= 0
    }

    private fun encodeAudioToMuxer(
        encoder: MediaCodec,
        wavFile: File,
        sampleRate: Int,
        channels: Int,
        maxBytes: Long,
        muxer: Muxer
    ) {
        // Не начинаем раньше времени: muxer ещё может не стартовать (ждём формат видео).
        var waitTries = 0
        while (!muxer.isStarted && waitTries < 500) {
            try { Thread.sleep(10) } catch (_: InterruptedException) { break }
            waitTries++
        }
        if (!muxer.isStarted) return
        val info = MediaCodec.BufferInfo()
        var eosQueued = false
        try {
            RandomAccessFile(wavFile, "r").use { raf ->
                raf.seek(44) // заголовок WAV, который пишем мы сами в AudioAnalyzer
                val bytesPerSecond = sampleRate * channels * 2
                var sentBytes = 0L
                val chunk = 8192
                var outputDone = false
                while (!outputDone) {
                    if (!eosQueued) {
                        val inputIndex = encoder.dequeueInputBuffer(10_000)
                        if (inputIndex >= 0) {
                            val inputBuffer = encoder.getInputBuffer(inputIndex)!!
                            val toRead = min(
                                min(chunk, inputBuffer.capacity()).toLong(),
                                min(maxBytes - sentBytes, raf.length() - raf.filePointer).coerceAtLeast(0)
                            )
                            if (toRead <= 0) {
                                encoder.queueInputBuffer(inputIndex, 0, 0, sentBytes * 1_000_000L / bytesPerSecond, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                eosQueued = true
                            } else {
                                val bytes = ByteArray(toRead.toInt())
                                raf.readFully(bytes)
                                inputBuffer.clear()
                                inputBuffer.put(bytes)
                                encoder.queueInputBuffer(inputIndex, 0, bytes.size, sentBytes * 1_000_000L / bytesPerSecond, 0)
                                sentBytes += bytes.size
                            }
                        }
                    }
                    var outIndex = encoder.dequeueOutputBuffer(info, 10_000)
                    while (outIndex >= 0) {
                        val buffer = encoder.getOutputBuffer(outIndex)
                        if (buffer != null && info.size > 0) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            muxer.writeAudio(buffer, info)
                        }
                        encoder.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        outIndex = encoder.dequeueOutputBuffer(info, 0)
                    }
                    if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        muxer.setAudioFormat(encoder.outputFormat)
                    }
                    if (!eosQueued && outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        // Продолжаем кормить энкодер на следующей итерации.
                        continue
                    }
                    if (eosQueued && info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM == 0 && outIndex < 0) {
                        // Ждём финальный буфер; следующий dequeue его принесёт.
                        continue
                    }
                }
            }
        } catch (_: Exception) {
            // Аудио — вторично: видео уже может быть готово. Пропускаем тихо.
        }
    }

    // ---------- MediaMuxer с двумя дорожками ----------

    private class Muxer(outputFile: File, @Volatile var wantsAudio: Boolean) {
        private val muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        private val lock = Any()

        @Volatile var videoTrack: Int = -1
            private set
        @Volatile var audioTrack: Int = -1
            private set
        @Volatile private var started: Boolean = false

        val isStarted: Boolean get() = started

        fun setVideoFormat(format: MediaFormat) {
            synchronized(lock) {
                if (videoTrack < 0) videoTrack = muxer.addTrack(format)
                maybeStartLocked()
            }
        }

        fun setAudioFormat(format: MediaFormat) {
            synchronized(lock) {
                if (audioTrack < 0 && wantsAudio) audioTrack = muxer.addTrack(format)
                maybeStartLocked()
            }
        }

        fun disableAudio() {
            synchronized(lock) {
                wantsAudio = false
                maybeStartLocked()
            }
        }

        private fun maybeStartLocked() {
            if (!started && videoTrack >= 0 && (!wantsAudio || audioTrack >= 0)) {
                muxer.start()
                started = true
            }
        }

        fun writeVideo(buffer: java.nio.ByteBuffer, info: MediaCodec.BufferInfo) {
            synchronized(lock) {
                if (started && videoTrack >= 0 && info.size > 0) {
                    muxer.writeSampleData(videoTrack, buffer, info)
                }
            }
        }

        fun writeAudio(buffer: java.nio.ByteBuffer, info: MediaCodec.BufferInfo) {
            synchronized(lock) {
                if (started && audioTrack >= 0 && info.size > 0) {
                    muxer.writeSampleData(audioTrack, buffer, info)
                }
            }
        }

        fun stopAndRelease() {
            synchronized(lock) {
                try { if (started) muxer.stop() } catch (_: Exception) {}
                started = false
            }
            try { muxer.release() } catch (_: Exception) {}
        }
    }

    // ---------- Конвертер ARGB -> YUV420 ----------

    private class YuvConverter(
        private val width: Int,
        private val height: Int,
        private val planar: Boolean
    ) {
        val data = ByteArray(width * height * 3 / 2)
        private val pixels = IntArray(width * height)

        fun convert(bitmap: Bitmap) {
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            val ySize = width * height
            val uvRowStride = if (planar) width / 2 else width // в NV12 строка UV = width байт
            val uPlaneOffset = ySize
            val vPlaneOffset = ySize + (width * height / 4)
            var idx = 0
            for (y in 0 until height) {
                val evenRow = (y % 2 == 0)
                for (x in 0 until width) {
                    val argb = pixels[idx]
                    val r = (argb shr 16) and 0xFF
                    val g = (argb shr 8) and 0xFF
                    val b = argb and 0xFF
                    val yy = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                    data[idx] = yy.coerceIn(0, 255).toByte()
                    if (evenRow && x % 2 == 0) {
                        val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                        val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                        val uu = u.coerceIn(0, 255).toByte()
                        val vv = v.coerceIn(0, 255).toByte()
                        if (planar) {
                            val uvIdx = (y / 2) * uvRowStride + (x / 2)
                            data[uPlaneOffset + uvIdx] = uu
                            data[vPlaneOffset + uvIdx] = vv
                        } else {
                            val uvIdx = uPlaneOffset + (y / 2) * uvRowStride + x
                            data[uvIdx] = uu
                            data[uvIdx + 1] = vv
                        }
                    }
                    idx++
                }
            }
        }
    }

    // ---------- Захват кадров из WebView ----------

    private class FrameCapture(context: Context, width: Int, height: Int) {
        private val webView = WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = false
            settings.mediaPlaybackRequiresUserGesture = false
            setBackgroundColor(Color.BLACK)
            layoutParams = ViewGroup.LayoutParams(width, height)
            val wSpec = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY)
            val hSpec = MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)
            measure(wSpec, hSpec)
            layout(0, 0, width, height)
            resumeTimers()
        }

        suspend fun loadAndWait(html: String) {
            var finished = false
            webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    finished = true
                }
            }
            webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            val deadline = SystemClock.uptimeMillis() + 15_000
            while (!finished && SystemClock.uptimeMillis() < deadline) {
                delay(100)
            }
            // Ждём, пока JS выставит готовность и функцию draw.
            val readyDeadline = SystemClock.uptimeMillis() + 10_000
            while (SystemClock.uptimeMillis() < readyDeadline) {
                val p = probe()
                if (p != null && p.optBoolean("ready", false)) break
                delay(100)
            }
        }

        suspend fun probe(): JSONObject? {
            val raw = evaluate("window.__probe ? window.__probe() : null") ?: return null
            val text = unwrapJsString(raw) ?: return null
            return try { JSONObject(text) } catch (_: Exception) { null }
        }

        suspend fun captureAt(t: Float): Bitmap? {
            val tStr = String.format(Locale.US, "%.3f", t)
            val raw = evaluate("window.__capture($tStr)") ?: return null
            val dataUrl = unwrapJsString(raw) ?: return null
            val comma = dataUrl.indexOf(',')
            if (comma < 0) return null
            val pngBytes = try {
                Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT)
            } catch (_: Exception) {
                return null
            }
            return BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size)
        }

        private suspend fun evaluate(js: String): String? = suspendCancellableCoroutine { cont: CancellableContinuation<String?> ->
            cont.invokeOnCancellation { }
            try {
                webView.evaluateJavascript(js) { value ->
                    if (cont.isActive) cont.resume(value)
                }
            } catch (e: Exception) {
                if (cont.isActive) cont.resumeWithException(e)
            }
        }

        fun destroy() {
            try { webView.stopLoading() } catch (_: Exception) {}
            try { webView.destroy() } catch (_: Exception) {}
        }

        private fun unwrapJsString(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed == "null") return null
            return try {
                JSONTokener(trimmed).nextValue() as? String
            } catch (_: Exception) {
                trimmed.removeSurrounding("\"")
            }
        }
    }

    companion object {
        private const val COLOR_PLANAR = 19 // MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar
        private const val COLOR_NV12 = 21 // MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar (NV12)
    }
}
