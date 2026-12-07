package com.scribegoblin.recorder

internal object SegmentTiming {
    const val MAX_DURATION_MS = 600_000
    fun rotationDue(elapsedMs: Long) = elapsedMs >= MAX_DURATION_MS
    fun startOffsetMs(completedMs: Long, activeBlockMs: Long) = completedMs + activeBlockMs
}
