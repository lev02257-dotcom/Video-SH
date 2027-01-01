package com.videosho.app.video

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class DecodedAudio(
    val wavPath: String,
    val sampleRate: Int,
    val channels: Int,
    val durationSec: Double,
    val bpm: Double?,
    val beats: List<Double>
)

/**
 * Декодирует приложенную музыку в WAV (PCM16) через MediaCodec и примерно
 * оценивает темп и биты. WAV потом встраивается в MP4 как аудиодорожка,
 * а биты подсказываются нейросети, чтобы анимация пульсировала в ритм.
 */
object AudioAnalyzer {

    private const val HOP = 512

    fun decodeAndAnalyze(context: Context, source: File): DecodedAudio? {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        val rawPcm = File(MediaUtils.cacheDir(context), "decoded_${UUID.randomUUID()}.raw")
        val outWav = File(MediaUtils.cacheDir(context), "decoded_${UUID.randomUUID()}.wav")
        var sampleRate = 44100
        var channels = 2
        var isFloat = false
        var totalFrames = 0L // сэмплов на канал

        val pending = FloatArray(HOP)
        var pendingCount = 0
        val envelope = mutableListOf<Float>()

        fun pushMono(value: Float) {
            pending[pendingCount++] = value
            if (pendingCount == HOP) {
                var sum = 0.0
                for (v in pending) sum += (v * v).toDouble()
                envelope += sqrt(sum / HOP).toFloat()
                pendingCount = 0
            }
        }

        return try {
            extractor.setDataSource(source.absolutePath)
            var trackIndex = -1
            var trackFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    trackFormat = f
                    break
                }
            }
            if (trackIndex < 0 || trackFormat == null) return null
            extractor.selectTrack(trackIndex)
            sampleRate = trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            channels = trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)

            val mime = trackFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            val codec = MediaCodec.createDecoderByType(mime)
            decoder = codec
            codec.configure(trackFormat, null, null, 0)
            codec.start()

            val rawOut = FileOutputStream(rawPcm)
            var inputDone = false
            var outputDone = false
            val info = MediaCodec.BufferInfo()

            while (!outputDone) {
                if (!inputDone) {
                    val inputIndex = codec.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex)!!
                        val sampleSize = extractor.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inputIndex, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outputIndex = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = codec.outputFormat
                        if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
                        }
                        isFloat = try {
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        } catch (_: Exception) {
                            false
                        }
                    }
                    outputIndex >= 0 -> {
                        val buffer = codec.getOutputBuffer(outputIndex)
                        if (buffer != null && info.size > 0) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            if (isFloat) {
                                val fb = buffer.duplicate().order(ByteOrder.nativeOrder())
                                val frames = info.size / (4 * channels)
                                totalFrames += frames
                                val pcm = ByteArray(frames * channels * 2)
                                val pcmBuf = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
                                for (fr in 0 until frames) {
                                    var mono = 0f
                                    for (ch in 0 until channels) {
                                        val sample = fb.float
                                        mono += sample
                                        val clamped = sample.coerceIn(-1f, 1f)
                                        pcmBuf.putShort((clamped * 32767f).roundToInt().toShort())
                                    }
                                    pushMono(mono / channels)
                                }
                                rawOut.write(pcm)
                            } else {
                                val bytes = ByteArray(info.size)
                                buffer.duplicate().get(bytes)
                                rawOut.write(bytes)
                                val frames = info.size / (2 * channels)
                                totalFrames += frames
                                val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                                for (fr in 0 until frames) {
                                    var sum = 0
                                    for (ch in 0 until channels) {
                                        sum += bb.short.toInt()
                                    }
                                    pushMono(sum.toFloat() / (32768f * channels))
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outputIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                        }
                    }
                    outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (inputDone) {
                            // Кодек молчит после EOS — выходим, чтобы не висеть вечно.
                            outputDone = true
                        }
                    }
                }
            }
            rawOut.flush()
            rawOut.close()

            val durationSec = if (sampleRate > 0) totalFrames.toDouble() / sampleRate else 0.0
            writeWav(rawPcm, outWav, sampleRate, channels)
            rawPcm.delete()

            val (bpm, beats) = estimateBeats(envelope, sampleRate, durationSec)
            DecodedAudio(
                wavPath = outWav.absolutePath,
                sampleRate = sampleRate,
                channels = channels,
                durationSec = durationSec,
                bpm = bpm,
                beats = beats
            )
        } catch (_: Exception) {
            try { rawPcm.delete() } catch (_: Exception) {}
            null
        } finally {
            try { decoder?.stop() } catch (_: Exception) {}
            try { decoder?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    private fun writeWav(rawPcm: File, outWav: File, sampleRate: Int, channels: Int) {
        val dataSize = rawPcm.length()
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt((36 + dataSize).toInt())
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16) // PCM chunk size
        header.putShort(1) // PCM
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(sampleRate * channels * 2) // byte rate
        header.putShort((channels * 2).toShort()) // block align
        header.putShort(16) // bits per sample
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataSize.toInt())
        FileOutputStream(outWav).use { out ->
            out.write(header.array())
            rawPcm.inputStream().use { it.copyTo(out) }
        }
    }

    /**
     * Грубая оценка темпа: автокорреляция функции новизны (прирост энергии).
     * Возвращает (bpm, сетку битов в секундах). Это эвристика, не точный анализ.
     */
    fun estimateBeats(rms: List<Float>, sampleRate: Int, durationSec: Double): Pair<Double?, List<Double>> {
        if (rms.size < 32 || sampleRate <= 0 || durationSec <= 0) return null to emptyList()
        val frameDur = HOP.toDouble() / sampleRate
        val novelty = FloatArray(rms.size)
        for (i in 1 until rms.size) {
            novelty[i] = max(0f, rms[i] - rms[i - 1])
        }
        var bestBpm: Double? = null
        var bestScore = -1.0
        var bpmOption = 60.0
        while (bpmOption <= 180.0) {
            val lag = (60.0 / bpmOption / frameDur).roundToInt()
            if (lag >= 2) {
                var score = 0.0
                var count = 0
                var i = lag
                while (i < novelty.size) {
                    score += novelty[i].toDouble() * novelty[i - lag].toDouble()
                    count++
                    i++
                }
                if (count > 0) score /= count
                // Небольшой штраф за экстремальные значения, чтобы не уезжать в октаву.
                val adjusted = score * (1.0 - kotlin.math.abs(bpmOption - 110.0) / 400.0)
                if (adjusted > bestScore) {
                    bestScore = adjusted
                    bestBpm = bpmOption
                }
            }
            bpmOption += 1.0
        }
        val bpm = bestBpm ?: return null to emptyList()
        if (bestScore <= 0.0) return bpm to emptyList()

        // Первый сильный пик новизны в первые 3 секунды — старт сетки.
        val searchFrames = min(novelty.size, max(8, (3.0 / frameDur).toInt()))
        var firstPeak = 0
        var peakVal = -1f
        for (i in 0 until searchFrames) {
            if (novelty[i] > peakVal) {
                peakVal = novelty[i]
                firstPeak = i
            }
        }
        var t = firstPeak * frameDur
        val period = 60.0 / bpm
        val beats = mutableListOf<Double>()
        while (t < durationSec && beats.size < 256) {
            beats += (t * 1000).roundToInt() / 1000.0
            t += period
        }
        return bpm to beats
    }
}
