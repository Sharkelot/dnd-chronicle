package com.dndchronicle.models

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipFile

data class DownloadState(
    val active: Boolean = false,
    val done: Boolean = false,
    val bytesDownloaded: Long = 0,
    val totalBytes: Long = 0,
    val error: String? = null,
)

/**
 * Downloads and unpacks the on-device models:
 *  - Vosk small English model (~40 MB zip) -> filesDir/models/vosk-small-en/
 *  - MediaPipe LLM .task file (~1.6 GB)    -> filesDir/models/llm.task
 * Downloads resume via HTTP Range when a .part file exists.
 */
class ModelManager(
    private val context: Context,
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
) {
    val modelsDir = File(context.filesDir, "models")
    val voskDir = File(modelsDir, "vosk-small-en")
    val llmFile = File(modelsDir, "llm.task")

    private val _voskState = MutableStateFlow(DownloadState())
    val voskState: StateFlow<DownloadState> = _voskState.asStateFlow()

    private val _llmState = MutableStateFlow(DownloadState())
    val llmState: StateFlow<DownloadState> = _llmState.asStateFlow()

    private var voskJob: Job? = null
    private var llmJob: Job? = null

    val voskReady: Boolean
        get() = File(voskDir, "am").isDirectory && File(voskDir, "conf").isDirectory

    val llmReady: Boolean
        get() = llmFile.isFile && llmFile.length() > 0

    fun startVoskDownload() {
        if (voskJob?.isActive == true) return
        voskJob = scope.launch {
            download(
                VOSK_URL,
                File(modelsDir, "vosk-model.zip.part"),
                _voskState,
            ) { zip ->
                extractVosk(zip)
                zip.delete()
            }
        }
    }

    fun startLlmDownload() {
        if (llmJob?.isActive == true) return
        llmJob = scope.launch {
            download(LLM_URL, File(modelsDir, "llm.task.part"), _llmState) { }
        }
    }

    fun cancelVoskDownload() {
        voskJob?.cancel()
        voskJob = null
        File(modelsDir, "vosk-model.zip.part").delete()
        _voskState.value = DownloadState()
    }

    fun cancelLlmDownload() {
        llmJob?.cancel()
        llmJob = null
        File(modelsDir, "llm.task.part").delete()
        _llmState.value = DownloadState()
    }

    fun wipe() {
        modelsDir.deleteRecursively()
        _voskState.value = DownloadState()
        _llmState.value = DownloadState()
    }

    private suspend fun download(
        url: String,
        part: File,
        state: MutableStateFlow<DownloadState>,
        postProcess: (File) -> Unit,
    ) = withContext(Dispatchers.IO) {
        modelsDir.mkdirs()
        state.value = DownloadState(active = true)
        try {
            val existing = if (part.isFile) part.length() else 0L
            val request = Request.Builder().url(url).apply {
                if (existing > 0) header("Range", "bytes=$existing-")
            }.build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful && response.code != 206) {
                    error("HTTP ${response.code} for $url")
                }
                val body = response.body ?: error("empty response body")
                val total = if (response.code == 206) existing + body.contentLength() else body.contentLength()
                RandomAccessFile(part, "rw").use { raf ->
                    raf.seek(existing)
                    val buffer = ByteArray(64 * 1024)
                    val input = body.byteStream()
                    var written = existing
                    var lastReport = 0L
                    while (coroutineContext.isActive) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        raf.write(buffer, 0, read)
                        written += read
                        if (written - lastReport >= 512 * 1024) {
                            lastReport = written
                            state.value = DownloadState(active = true, bytesDownloaded = written, totalBytes = total)
                        }
                    }
                }
            }
            if (!coroutineContext.isActive) return@withContext
            val target = when {
                url == LLM_URL -> llmFile
                else -> File(modelsDir, "vosk-model.zip")
            }
            if (!part.renameTo(target)) error("could not finalize download")
            postProcess(target)
            state.value = DownloadState(done = true, bytesDownloaded = target.length(), totalBytes = target.length())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "download failed", e)
            state.value = DownloadState(error = e.message ?: "download failed")
        }
    }

    /** Unzip the Vosk model, stripping the single top-level folder and rejecting zip-slip entries. */
    private fun extractVosk(zip: File) {
        val dir = voskDir
        dir.mkdirs()
        ZipFile(zip).use { zipFile ->
            val entries = zipFile.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val name = entry.name
                val rel = name.substringAfter('/', "")
                if (rel.isBlank()) continue
                val target = File(dir, rel)
                if (!target.canonicalPath.startsWith(dir.canonicalPath + File.separator)) {
                    Log.w(TAG, "skipping zip entry outside target dir: $name")
                    continue
                }
                if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    zipFile.getInputStream(entry).use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "ModelManager"
        const val VOSK_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
        const val LLM_URL =
            "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/" +
                "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.task"
    }
}