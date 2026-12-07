package com.scribegoblin.models

import android.content.Context
import android.util.Log
import com.scribegoblin.notes.LocalLlmClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipFile

data class DownloadState(
    val active: Boolean = false,
    val checking: Boolean = false,
    val done: Boolean = false,
    val bytesDownloaded: Long = 0,
    val totalBytes: Long = 0,
    val error: String? = null,
)

internal fun DownloadState.checking() = copy(active = true, checking = true, done = false, error = null)
internal fun DownloadState.preflightResult(ready: Boolean, bytes: Long) =
    if (ready) DownloadState(done = true, bytesDownloaded = bytes, totalBytes = bytes)
    else DownloadState(error = error ?: ModelManager.LLM_ERROR)

/**
 * Downloads and unpacks the on-device models:
 *  - Vosk small English model (~40 MB zip) -> filesDir/models/vosk-small-en/
 *  - llama.cpp GGUF notes model (~1.1 GB)  -> filesDir/models/llm.gguf
 * Downloads resume via HTTP Range when a .part file exists.
 */
class ModelManager(
    private val context: Context,
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
    private val llmPreflight: (suspend () -> Boolean)? = null,
    private val preflightDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val llmUrl: String = LLM_URL,
    private val llmSha256: String = LLM_SHA256,
) {
    val modelsDir = File(context.filesDir, "models")
    val voskDir = File(modelsDir, "vosk-small-en")
    val llmFile = File(modelsDir, "llm.gguf")
    val llmFileExists: Boolean
        get() = llmFile.isFile

    private val _voskState = MutableStateFlow(DownloadState())
    val voskState: StateFlow<DownloadState> = _voskState.asStateFlow()

    private val _llmState = MutableStateFlow(DownloadState())
    val llmState: StateFlow<DownloadState> = _llmState.asStateFlow()

    private var voskJob: Job? = null
    @Volatile private var llmJob: Job? = null

    val voskReady: Boolean
        get() = File(voskDir, "am").isDirectory && File(voskDir, "conf").isDirectory

    val llmReady: Boolean
        get() = llmFile.isFile && llmState.value.done

    init {
        File(modelsDir, "llm.task").delete()
        File(modelsDir, "llm.task.part").delete()
        if (llmFile.isFile && llmFile.length() > 0) {
            _llmState.value = DownloadState(bytesDownloaded = llmFile.length(), totalBytes = llmFile.length()).checking()
            startLlmPreflight()
        }
    }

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
        val old = llmJob
        val job = scope.launch(start = CoroutineStart.LAZY) {
            old?.cancelAndJoin()
            if (llmJob !== coroutineContext[Job]) return@launch
            if (!llmReady) llmFile.delete()
            val owner = coroutineContext[Job] ?: return@launch
            download(llmUrl, File(modelsDir, "llm.gguf.part"), _llmState, llmSha256) {
                check(runLlmPreflight(owner)) { LLM_ERROR }
            }
        }
        llmJob = job
        old?.cancel()
        job.start()
    }

    fun retryLlmPreflight() {
        if (llmJob?.isActive == true || !llmFile.isFile) return
        val old = llmJob
        _llmState.value = DownloadState(bytesDownloaded = llmFile.length(), totalBytes = llmFile.length()).checking()
        val job = scope.launch(preflightDispatcher, start = CoroutineStart.LAZY) {
            old?.cancelAndJoin()
            if (llmJob === coroutineContext[Job]) runLlmPreflight()
        }
        llmJob = job
        old?.cancel()
        job.start()
    }

    private fun startLlmPreflight() {
        val job = scope.launch(preflightDispatcher, start = CoroutineStart.LAZY) { runLlmPreflight() }
        llmJob = job
        job.start()
    }

    private suspend fun runLlmPreflight(owner: Job? = null): Boolean {
        val job = owner ?: currentCoroutineContext()[Job] ?: return false
        if (job !== llmJob || !job.isActive) return false
        _llmState.value = _llmState.value.checking()
        val ready = llmPreflight?.invoke() ?: preflightLlm()
        if (job === llmJob && job.isActive) _llmState.value = _llmState.value.preflightResult(ready, llmFile.length())
        return ready
    }

    fun cancelVoskDownload() {
        voskJob?.cancel()
        voskJob = null
        File(modelsDir, "vosk-model.zip.part").delete()
        _voskState.value = DownloadState()
    }

    fun cancelLlmDownload() {
        val old = llmJob
        _llmState.value = DownloadState()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            old?.cancelAndJoin()
            File(modelsDir, "llm.gguf.part").delete()
        }
        llmJob = job
        old?.cancel()
        job.start()
    }

    fun wipe() {
        val old = llmJob
        _voskState.value = DownloadState()
        _llmState.value = DownloadState()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            old?.cancelAndJoin()
            modelsDir.deleteRecursively()
        }
        llmJob = job
        old?.cancel()
        job.start()
    }

    private suspend fun download(
        url: String,
        part: File,
        state: MutableStateFlow<DownloadState>,
        expectedHash: String = if (state === _llmState) LLM_SHA256 else VOSK_SHA256,
        postProcess: suspend (File) -> Unit,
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
                    // Server ignored the Range header (200): start over instead of appending a second copy.
                    if (response.code != 206) raf.setLength(0)
                    raf.seek(if (response.code == 206) existing else 0L)
                    val buffer = ByteArray(64 * 1024)
                    val input = body.byteStream()
                    var written = if (response.code == 206) existing else 0L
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
            if (sha256(part) != expectedHash) {
                part.delete()
                error("checksum mismatch, download discarded — please retry")
            }
            val target = when {
                state === _llmState -> llmFile
                else -> File(modelsDir, "vosk-model.zip")
            }
            if (!part.renameTo(target)) error("could not finalize download")
            postProcess(target)
            state.value = DownloadState(done = true, bytesDownloaded = target.length(), totalBytes = target.length())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "download failed", e)
            state.value = DownloadState(
                error = if (state === _llmState) LLM_ERROR else e.message ?: "download failed",
            )
        }
    }

    private suspend fun preflightLlm(): Boolean {
        try {
            val client = LocalLlmClient(context, llmFile.absolutePath)
            try { client.preflight() } finally { withContext(NonCancellable) { client.closeAndAwait() } }
            return true
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w(TAG, "notes model preflight failed", e)
            return false
        } catch (e: LinkageError) {
            Log.w(TAG, "notes model runtime unavailable", e)
            return false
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

    private fun sha256(file: File): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 20)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TAG = "ModelManager"
        const val LLM_ERROR = "The notes model could not start. Retry, download it again, or switch Notes to Cloud in Settings."
        // Pinned hashes: the app loads these files into native code, so only accept the exact bytes we tested.
        const val VOSK_SHA256 = "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498"
        const val LLM_SHA256 = "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e"
        const val LLM_SIZE = 1_117_320_736L
        const val VOSK_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
        const val LLM_URL =
            "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/91cad51170dc346986eccefdc2dd33a9da36ead9/" +
                "qwen2.5-1.5b-instruct-q4_k_m.gguf"
    }
}
