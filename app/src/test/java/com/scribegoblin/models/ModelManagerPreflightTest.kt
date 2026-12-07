package com.scribegoblin.models

import android.content.ContextWrapper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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
}
