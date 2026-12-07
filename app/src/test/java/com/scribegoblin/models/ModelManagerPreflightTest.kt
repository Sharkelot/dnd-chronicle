package com.scribegoblin.models

import android.content.ContextWrapper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.security.MessageDigest

class ModelManagerPreflightTest {
    private class TestContext(dir: File) : ContextWrapper(null) {
        private val testDir = dir
        override fun getFilesDir() = testDir
    }

    @Test fun cancelledPreflightCannotPublishReady() = runBlocking {
        val root = kotlin.io.path.createTempDirectory().toFile()
        try {
            val entered = CompletableDeferred<Unit>()
            val never = CompletableDeferred<Boolean>()
            val finished = CompletableDeferred<Unit>()
            val preflight: suspend () -> Boolean = {
                entered.complete(Unit)
                withContext(NonCancellable) { never.await() }
                finished.complete(Unit)
                true
            }
            val manager = ModelManager(TestContext(root), OkHttpClient(), CoroutineScope(SupervisorJob() + Dispatchers.IO), preflight)
            val file = File(root, "models/llm.gguf").apply { parentFile!!.mkdirs(); writeText("model") }
            manager.retryLlmPreflight()
            entered.await()
            manager.cancelLlmDownload()
            never.complete(true)
            finished.await()
            assertFalse(manager.llmReady)
            assertFalse(manager.llmState.value.done)
            assertTrue(file.isFile)
        } finally { root.deleteRecursively() }
    }

    @Test fun eagerInitPreflightSeesAssignedJob() = runBlocking {
        val root = kotlin.io.path.createTempDirectory().toFile()
        try {
            File(root, "models/llm.gguf").apply { parentFile!!.mkdirs(); writeText("model") }
            val manager = ModelManager(
                TestContext(root),
                OkHttpClient(),
                CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                llmPreflight = { true },
                preflightDispatcher = Dispatchers.Unconfined,
            )
            assertTrue(manager.llmState.value.done)
            assertFalse(manager.llmState.value.checking)
        } finally { root.deleteRecursively() }
    }

    @Test fun downloadedModelRunsPreflightInOwningJobAndBecomesReady() = runBlocking {
        val root = kotlin.io.path.createTempDirectory().toFile()
        val bytes = "valid test model".toByteArray()
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        ServerSocket(0).use { server ->
            try {
                val serving = Thread {
                    server.accept().use { socket ->
                        val reader = socket.getInputStream().bufferedReader()
                        while (reader.readLine()?.isNotEmpty() == true) { }
                        socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        socket.getOutputStream().write(bytes)
                    }
                }.apply { start() }
                val manager = ModelManager(
                    TestContext(root), OkHttpClient(), CoroutineScope(SupervisorJob() + Dispatchers.IO),
                    llmPreflight = { true }, llmUrl = "http://127.0.0.1:${server.localPort}/model", llmSha256 = hash,
                )
                manager.startLlmDownload()
                withTimeout(5_000) { while (!manager.llmState.value.done && manager.llmState.value.error == null) delay(10) }
                serving.join()
                assertTrue(manager.llmState.value.done)
                assertTrue(manager.llmReady)
            } finally { root.deleteRecursively() }
        }
    }

    @Test fun wipeWaitsForPreflightBeforeDeletingModel() = runBlocking {
        val root = kotlin.io.path.createTempDirectory().toFile()
        try {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val manager = ModelManager(
                TestContext(root), OkHttpClient(), CoroutineScope(SupervisorJob() + Dispatchers.IO),
                llmPreflight = { entered.complete(Unit); withContext(NonCancellable) { release.await() }; true },
            )
            val file = File(root, "models/llm.gguf").apply { parentFile!!.mkdirs(); writeText("model") }
            manager.retryLlmPreflight()
            entered.await()
            manager.wipe()
            assertTrue(file.exists())
            release.complete(Unit)
            withTimeout(5_000) { while (file.exists()) delay(10) }
            assertFalse(file.exists())
        } finally { root.deleteRecursively() }
    }
}
