package com.scribegoblin.stt

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.AudioFormat
import android.os.Handler
import android.os.Looper
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.floor
import kotlin.math.roundToInt

class SgSttPlugin : FlutterPlugin, MethodChannel.MethodCallHandler {
    private lateinit var channel: MethodChannel
    private val queue = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var lastDecodedSampleCount = 0

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel = MethodChannel(binding.binaryMessenger, "sg_stt/methods")
        channel.setMethodCallHandler(this)
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel.setMethodCallHandler(null)
        queue.shutdown()
        try { queue.awaitTermination(60, TimeUnit.SECONDS) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
    }

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        if (call.method == "qaDecodedSampleCount") {
            result.success(lastDecodedSampleCount)
            return
        }
        if (call.method == "qaDecodeAudio") {
            val audioPath = call.argument<String>("audioPath")
            val wavPath = call.argument<String>("wavPath")
            if (audioPath.isNullOrBlank() || wavPath.isNullOrBlank() || !File(audioPath).isFile) {
                result.error("arguments", "QA audio or WAV path is missing", null)
                return
            }
            queue.execute {
                try {
                    val pcm = decodeToPcm16Mono16k(audioPath)
                    lastDecodedSampleCount = pcm.size
                    writeWav(File(wavPath), pcm)
                    main.post { result.success(pcm.size) }
                } catch (error: Throwable) {
                    main.post { result.error("whisper", error.message, null) }
                }
            }
            return
        }
        if (call.method == "closeAndAwait") {
            try { queue.submit { }.get(60, TimeUnit.SECONDS); result.success(null) }
            catch (error: Throwable) { result.error("whisper-close", error.message, null) }
            return
        }
        if (call.method != "transcribe") { result.notImplemented(); return }
        val path = call.argument<String>("path")
        val audioPath = call.argument<String>("audioPath")
        val debugWavPath = call.argument<String>("debugWavPath")
        if (path.isNullOrBlank() || audioPath.isNullOrBlank() || !File(path).isFile || !File(audioPath).isFile) {
            result.error("arguments", "Model or audio file is missing", null)
            return
        }
        queue.execute {
            try {
                val pcm = decodeToPcm16Mono16k(audioPath)
                lastDecodedSampleCount = pcm.size
                if (!debugWavPath.isNullOrBlank()) writeWav(File(debugWavPath), pcm)
                val transcript = transcribePcm(path, pcm)
                main.post { if (transcript == null) result.error("whisper", "whisper.cpp could not transcribe this segment", null) else result.success(transcript) }
            } catch (error: Throwable) {
                main.post { result.error("whisper", error.message, null) }
            }
        }
    }

    private fun writeWav(file: File, pcm: ShortArray) {
        file.parentFile?.mkdirs()
        file.outputStream().use { output ->
            val dataSize = pcm.size * 2
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray()).putInt(36 + dataSize).put("WAVEfmt ".toByteArray())
            header.putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000)
            header.putShort(2).putShort(16).put("data".toByteArray()).putInt(dataSize)
            output.write(header.array())
            val samples = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
            pcm.forEach(samples::putShort)
            output.write(samples.array())
        }
    }

    private fun decodeToPcm16Mono16k(path: String): ShortArray {
        val extractor = MediaExtractor()
        extractor.setDataSource(path)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: error("Audio track not found")
        extractor.selectTrack(track)
        val inputFormat = extractor.getTrackFormat(track)
        val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: error("Audio format unavailable")
        var sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
        val decoder = MediaCodec.createDecoderByType(mime)
        decoder.configure(inputFormat, null, null, 0)
        decoder.start()
        val bytes = ByteArrayOutputStream()
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        try {
            while (!outputDone) {
                if (!inputDone) {
                    val index = decoder.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        val buffer = decoder.getInputBuffer(index)!!
                        buffer.clear()
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                when (val index = decoder.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val format = decoder.outputFormat
                        sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        // KEY_PCM_ENCODING is optional (absent = 16-bit); getInteger(key, default) needs API 29.
                        pcmEncoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    else -> if (index >= 0) {
                        val buffer = decoder.getOutputBuffer(index)!!
                        if (info.size > 0) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val chunk = ByteArray(info.size)
                            buffer.get(chunk)
                            bytes.write(chunk)
                        }
                        outputDone = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        decoder.releaseOutputBuffer(index, false)
                    }
                }
            }
        } finally {
            decoder.stop(); decoder.release(); extractor.release()
        }
        val data = when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> bytes.toByteArray().orderFloats().toShorts()
            AudioFormat.ENCODING_PCM_16BIT -> bytes.toByteArray().orderShorts()
            else -> error("Unsupported decoded PCM encoding: $pcmEncoding")
        }
        require(sampleRate > 0 && channels > 0 && data.size % channels == 0) { "Invalid decoded PCM format" }
        val frames = data.size / channels
        val outputFrames = (frames * 16000.0 / sampleRate).roundToInt()
        return ShortArray(outputFrames) { out ->
            val position = out.toDouble() * sampleRate / 16000.0
            val firstFrame = floor(position).toInt().coerceIn(0, frames - 1)
            val secondFrame = (firstFrame + 1).coerceAtMost(frames - 1)
            val fraction = position - firstFrame
            val first = (0 until channels).sumOf { data[firstFrame * channels + it].toInt() } / channels
            val second = (0 until channels).sumOf { data[secondFrame * channels + it].toInt() } / channels
            (first + (second - first) * fraction).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    private fun ByteArray.orderShorts(): ShortArray = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().let { buffer ->
        ShortArray(buffer.remaining()).also(buffer::get)
    }

    private fun ByteArray.orderFloats(): FloatArray = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { buffer ->
        FloatArray(buffer.remaining()).also(buffer::get)
    }

    private fun FloatArray.toShorts() = ShortArray(size) { index ->
        (this[index].coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
    }

    private external fun transcribePcm(path: String, pcm: ShortArray): String?

    companion object {
        init { System.loadLibrary("scribegoblin_whisper") }
    }
}
