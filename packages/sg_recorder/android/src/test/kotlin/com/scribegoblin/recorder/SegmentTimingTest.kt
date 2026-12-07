package com.scribegoblin.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentTimingTest {
    @Test fun rotatesAtTenMinutes() {
        assertFalse(SegmentTiming.rotationDue(SegmentTiming.MAX_DURATION_MS - 1L))
        assertTrue(SegmentTiming.rotationDue(SegmentTiming.MAX_DURATION_MS.toLong()))
    }

    @Test fun offsetsContinueAcrossRotationAndPause() {
        assertEquals(0L, SegmentTiming.startOffsetMs(0, 0))
        assertEquals(600_000L, SegmentTiming.startOffsetMs(0, 600_000))
        assertEquals(601_250L, SegmentTiming.startOffsetMs(600_000, 1_250))
    }
}
