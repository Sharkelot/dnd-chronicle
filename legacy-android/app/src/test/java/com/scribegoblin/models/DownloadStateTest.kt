package com.scribegoblin.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadStateTest {
    @Test
    fun preflightMovesCheckingToReadyOrFailureAndCanRetry() {
        val checking = DownloadState(bytesDownloaded = 12, totalBytes = 12).checking()
        assertTrue(checking.checking)
        assertFalse(checking.done)

        val failed = checking.preflightResult(ready = false, bytes = 12)
        assertEquals(ModelManager.LLM_ERROR, failed.error)
        assertFalse(failed.done)

        val retrying = failed.checking()
        assertTrue(retrying.checking)
        assertEquals(null, retrying.error)

        val ready = retrying.preflightResult(ready = true, bytes = 12)
        assertTrue(ready.done)
        assertFalse(ready.checking)
        assertEquals(12L, ready.bytesDownloaded)
    }
}
