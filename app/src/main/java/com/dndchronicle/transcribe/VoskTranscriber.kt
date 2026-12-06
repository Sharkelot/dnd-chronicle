package com.dndchronicle.transcribe

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.AudioFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.vosk.Model
import org.vosk.Recognizer
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.min

/**
 * On-device transcription with Vosk. Decodes the m4a segment to 16-bit PCM with
 * MediaCodec, downmixes to mono and resamples to 16 kHz if needed, then feeds the
 * recognizer in 1-second chunks.
 */
class VoskTranscriber(private val model: Model) : Transcriber {

    fun close() {
        runCatching { model.close() }
    }

    override suspend fun transcribe(segment: File): String = withContext(Dispatchers.IO) {
        val pcm = decodeToPcm16Mono(segment)
        if (pcm.isEmpty()) return@withContext ""
        val recognizer = Recognizer(model, 16000f)
        val text = StringBuilder()
        val chunkSize = 32000 // 1 s of 16 kHz mono 16-bit
        var offset = 0
        while (offset < pcm.size) {
            val len = min(chunkSize, pcm.size - offset)
            val chunk = if (offset == 0 && len == pcm.size) pcm else pcm.copyOfRange(offset, offset + len)
            if (recognizer.acceptWaveForm(chunk, len)) {
                appendResultText(recognizer.result, text)
            }
            offset += len
        }
        // Flush the tail (equivalent of an endpoint).
        appendResultText(recognizer.finalResult, text)
        recognizer.close()
        text.toString().trim()
    }

    private fun appendResultText(resultJson: String?, out: StringBuilder) {
        if (resultJson.isNullOrBlank()) return
        val text = runCatching {
            Json.parseToJsonElement(resultJson).jsonObject["text"]?.jsonPrimitive?.content
        }.getOrNull()
        if (!text.isNullOrBlank()) {
            if (out.isNotEmpty()) out.append(' ')
            out.append(text.trim())
        }
    }

    companion object {
        private const val TARGET_RATE = 16000

        /** Decode [file] to 16-bit PCM mono 16 kHz (simple linear-interpolation resample). */
        fun decodeToPcm16Mono(file: File): ByteArray {
            val extractor = MediaExtractor()
            extractor.setDataSource(file.absolutePath)
            var trackIndex = -1
            var trackFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    trackIndex = i
                    trackFormat = f
                    break
                }
            }
            if (trackIndex < 0 || trackFormat == null) {
                extractor.release()
                return ByteArray(0)
            }
            extractor.selectTrack(trackIndex)
            val codec = MediaCodec.createDecoderByType(trackFormat.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(trackFormat, null, null, 0)
            codec.start()

            val out = ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            var outFormat: MediaFormat? = null
            var inputDone = false
            var outputDone = false
            val timeoutUs = 10_000L
            while (!outputDone) {
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(timeoutUs)
                    if (inIndex >= 0) {
                        val buf = codec.getInputBuffer(inIndex)
                        if (buf != null) {
                            val sampleSize = extractor.readSampleData(buf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(
                                    inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                )
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(
                                    inIndex, 0, sampleSize, extractor.sampleTime, 0,
                                )
                                extractor.advance()
                            }
                        }
                    }
                }
                val outIndex = codec.dequeueOutputBuffer(info, timeoutUs)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        outFormat = codec.outputFormat
                    }
                    outIndex >= 0 -> {
                        val buf = codec.getOutputBuffer(outIndex)
                        if (info.size > 0) {
                            checkNotNull(buf) { "Decoder returned no output buffer" }
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            val bytes = ByteArray(info.size)
                            buf.get(bytes)
                            out.write(bytes)
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            runCatching { codec.stop() }
            codec.release()
            extractor.release()

            val fmt = outFormat ?: trackFormat
            check(fmt.getOrNull(MediaFormat.KEY_PCM_ENCODING) in listOf(null, AudioFormat.ENCODING_PCM_16BIT)) {
                "Decoder output is not 16-bit PCM"
            }
            val sampleRate = fmt.getOrNull(MediaFormat.KEY_SAMPLE_RATE) ?: TARGET_RATE
            val channels = fmt.getOrNull(MediaFormat.KEY_CHANNEL_COUNT) ?: 1
            val pcm16 = if (channels > 1) downmixToMono(out.toByteArray(), channels) else out.toByteArray()
            return if (sampleRate != TARGET_RATE) {
                resampleLinear(pcm16, sampleRate, TARGET_RATE)
            } else {
                pcm16
            }
        }

        private fun MediaFormat.getOrNull(key: String): Int? =
            if (containsKey(key)) getInteger(key) else null

        /** Interleaved 16-bit LE multi-channel -> mono average. */
        private fun downmixToMono(raw: ByteArray, channels: Int): ByteArray {
            val frames = raw.size / (2 * channels)
            val out = ByteArray(frames * 2)
            for (f in 0 until frames) {
                var sum = 0
                for (c in 0 until channels) {
                    val idx = (f * channels + c) * 2
                    val v = (raw[idx].toInt() and 0xFF) or (raw[idx + 1].toInt() shl 8)
                    sum += if (v >= 0x8000) v - 0x10000 else v
                }
                val avg = (sum / channels).coerceIn(-32768, 32767).toShort().toInt()
                out[f * 2] = (avg and 0xFF).toByte()
                out[f * 2 + 1] = ((avg shr 8) and 0xFF).toByte()
            }
            return out
        }

        private fun resampleLinear(pcm: ByteArray, fromRate: Int, toRate: Int): ByteArray {
            val inFrames = pcm.size / 2
            if (inFrames < 2) return pcm
            val outFrames = (inFrames.toLong() * toRate / fromRate).toInt()
            val out = ByteArray(outFrames * 2)
            val ratio = fromRate.toDouble() / toRate
            for (i in 0 until outFrames) {
                val pos = i * ratio
                val idx = pos.toInt().coerceAtMost(inFrames - 2)
                val frac = (pos - idx).toFloat()
                val s0 = leShort(pcm, idx * 2).toInt()
                val s1 = leShort(pcm, (idx + 1) * 2).toInt()
                val v = (s0 + (s1 - s0) * frac).toInt().coerceIn(-32768, 32767).toShort().toInt()
                out[i * 2] = (v and 0xFF).toByte()
                out[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
            }
            return out
        }

        private fun leShort(b: ByteArray, offset: Int): Short =
            ((b[offset].toInt() and 0xFF) or (b[offset + 1].toInt() shl 8)).toShort()
    }
}
