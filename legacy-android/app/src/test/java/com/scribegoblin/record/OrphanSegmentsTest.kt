package com.scribegoblin.record

import org.junit.Assert.assertEquals
import org.junit.Test
import com.scribegoblin.data.SegmentEntity

class OrphanSegmentsTest {

    @Test
    fun findsSegmentFilesWithoutDbRows() {
        val files = listOf("seg_000.m4a", "seg_001.m4a", "seg_002.m4a", "seg_010.m4a")
        val db = listOf(
            "/data/user/0/com.scribegoblin/files/sessions/7/seg_000.m4a",
            "/data/user/0/com.scribegoblin/files/sessions/7/seg_002.m4a",
        )
        assertEquals(listOf("seg_001.m4a", "seg_010.m4a"), findOrphanSegmentNames(files, db))
    }

    @Test
    fun noOrphansWhenEveryFileHasARow() {
        val files = listOf("seg_000.m4a", "seg_001.m4a")
        val db = listOf("/x/sessions/1/seg_000.m4a", "/x/sessions/1/seg_001.m4a")
        assertEquals(emptyList<String>(), findOrphanSegmentNames(files, db))
    }

    @Test
    fun ignoresNonSegmentFilesAndEmptyDirectory() {
        assertEquals(
            emptyList<String>(),
            findOrphanSegmentNames(listOf("notes.txt", "seg_.m4a", "seg_x.m4a", "SEG_000.M4A"), emptyList()),
        )
        assertEquals(emptyList<String>(), findOrphanSegmentNames(emptyList(), emptyList()))
    }

    @Test
    fun offsetAdvancesAcrossRowsInsertedDuringReconciliation() {
        val inserted = SegmentEntity(sessionId = 1, index = 1, filePath = "/x/seg_001.m4a", startOffsetMs = 1000, durationMs = 2000)
        assertEquals(3000L, segmentStartOffset(listOf(inserted), 2))
    }
}
