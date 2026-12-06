package com.dndchronicle.record

import org.junit.Assert.assertEquals
import org.junit.Test

class OrphanSegmentsTest {

    @Test
    fun findsSegmentFilesWithoutDbRows() {
        val files = listOf("seg_000.m4a", "seg_001.m4a", "seg_002.m4a", "seg_010.m4a")
        val db = listOf(
            "/data/user/0/com.dndchronicle/files/sessions/7/seg_000.m4a",
            "/data/user/0/com.dndchronicle/files/sessions/7/seg_002.m4a",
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
}