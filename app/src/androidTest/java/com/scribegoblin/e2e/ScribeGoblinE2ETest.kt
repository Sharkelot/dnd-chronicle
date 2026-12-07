package com.scribegoblin.e2e

import android.Manifest
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.isRoot
import androidx.test.rule.GrantPermissionRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.scribegoblin.ScribeGoblinApp
import com.scribegoblin.MainActivity
import com.scribegoblin.data.SegmentEntity
import com.scribegoblin.data.SessionEntity
import com.scribegoblin.data.STATUS_RECORDED
import com.scribegoblin.export.Exporter
import com.scribegoblin.settings.Mode
import com.scribegoblin.transcribe.Transcriber
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName
import org.junit.runners.MethodSorters
import org.junit.FixMethodOrder
import org.junit.runner.RunWith
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.File
import java.io.ByteArrayOutputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipFile

@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class ScribeGoblinE2ETest {
    private val permissions = GrantPermissionRule.grant(
        Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS,
    )
    private val compose = createAndroidComposeRule<MainActivity>()
    private val testName = TestName()
    private var fallbackWipeCompleted = false
    private val failureLogger = object : TestWatcher() {
        override fun failed(e: Throwable, description: Description) {
            android.util.Log.e("E2E-FIRST-FAILURE", description.methodName, e)
        }
    }
    @get:Rule val rules = RuleChain.outerRule(permissions).around(compose).around(testName).around(failureLogger)

    private val app get() = compose.activity.application as ScribeGoblinApp

    @Before fun clean() {
        stopRecordingIfActive()
        runBlocking {
            val c = app.container
            c.transcriberFactory = null
            c.clearAppDataOverride = null
            c.settings.clear()
            c.db.playerNoteDao().deleteAll()
            c.db.segmentDao().deleteAll()
            c.db.sessionDao().deleteAll()
            File(compose.activity.filesDir, "sessions").deleteRecursively()
        }
        goLibrary()
    }

    @After fun cleanup() = runBlocking {
        if (fallbackWipeCompleted) return@runBlocking
        stopRecordingIfActive()
        val c = app.container
        c.transcriberFactory = null
        c.clearAppDataOverride = null
        c.db.playerNoteDao().deleteAll()
        c.db.segmentDao().deleteAll()
        c.db.sessionDao().deleteAll()
        File(compose.activity.filesDir, "sessions").deleteRecursively()
        File(compose.activity.filesDir, "models/vosk-small-en/am").mkdirs()
        File(compose.activity.filesDir, "models/vosk-small-en/conf").mkdirs()
        File(compose.activity.filesDir, "models/llm.task").writeBytes(byteArrayOf(1))
        Unit
    }

    private fun stopRecordingIfActive() {
        val state = com.scribegoblin.record.RecordingService.state.value
        if (state.active) {
            com.scribegoblin.record.RecordingService.sendAction(
                compose.activity,
                com.scribegoblin.record.RecordingService.ACTION_STOP,
            )
            compose.waitUntil(10_000) { !com.scribegoblin.record.RecordingService.state.value.active }
        }
    }

    @Test fun test01LaunchLibrary() {
        compose.onNodeWithText("Scribe Goblin").assertIsDisplayed()
        compose.onNodeWithText("No sessions yet", substring = true).assertIsDisplayed()
        shot("01-launch")
    }

    @Test fun test02CreateRenameDelete() {
        shot("01-library")
        compose.onNodeWithTag("new-session").performClick()
        compose.waitUntil(10_000) {
            runBlocking { app.container.db.sessionDao().count() == 1 } &&
                (compose.onAllNodesWithTag("record-pause-resume").fetchSemanticsNodes().isNotEmpty() ||
                    compose.onAllNodesWithTag("record-start").fetchSemanticsNodes().isNotEmpty())
        }
        val sessionId = runBlocking { app.container.db.sessionDao().getAll().single().id }
        if (compose.onAllNodesWithTag("record-start").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithTag("record-start").performClick()
        }
        compose.waitUntil(15_000) {
            compose.onAllNodesWithTag("record-pause-resume").fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithTag("record-stop").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Recording").assertIsDisplayed()
        shot("02-recording")
        compose.onNodeWithTag("record-pause-resume").performClick()
        compose.onNodeWithText("Paused").assertIsDisplayed()
        compose.onNodeWithTag("record-pause-resume").performClick()
        compose.onNodeWithTag("record-stop").performClick()
        compose.waitUntil(15_000) {
            compose.onAllNodesWithTag("new-session").fetchSemanticsNodes().isNotEmpty() &&
                runBlocking {
                    app.container.db.sessionDao().count() == 1 &&
                        app.container.db.segmentDao().getBySession(sessionId).any { segment ->
                            File(segment.filePath).let { it.isFile && it.length() > 0 }
                        }
                }
        }
        val segments = runBlocking { app.container.db.segmentDao().getBySession(sessionId) }
        assertTrue("Recorded segment file must be non-empty", segments.any { File(it.filePath).isFile && File(it.filePath).length() > 0 })
        compose.waitForIdle()
        compose.onNodeWithText("Session", substring = true).performClick()
        compose.onNodeWithText("Transcript").performClick()
        compose.onNodeWithText("Segment 1", substring = true).assertIsDisplayed()
        shot("03-segment-visible")
        compose.onNodeWithText("Notes").performClick()
        compose.onNodeWithContentDescription("Rename").performClick()
        compose.onNodeWithTag("session-rename-field").performTextClearance()
        compose.onNodeWithTag("session-rename-field").performTextInput("Campaign Night")
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(10_000) { runBlocking { app.container.db.sessionDao().getAll().any { it.title == "Campaign Night" } } }
        shot("04-renamed")
        compose.onNodeWithContentDescription("Delete").performClick()
        compose.onNodeWithText("Delete", useUnmergedTree = true).performClick()
        compose.waitUntil(10_000) { runBlocking { app.container.db.sessionDao().count() == 0 } }
        shot("05-deleted")
        compose.waitForIdle()
    }

    @Test fun test95SuggestionChangesOnlyMatchedTokenAndCanUndo() = runBlocking {
        val id = app.container.db.sessionDao().insert(SessionEntity(title = "Suggestion", createdAt = System.currentTimeMillis()))
        app.container.db.segmentDao().insert(SegmentEntity(
            sessionId = id, index = 0, filePath = "", startOffsetMs = 0, durationMs = 0, transcript = "init initial",
        ))
        compose.onNodeWithText("Suggestion").performClick()
        compose.onNodeWithText("Transcript").performClick()
        compose.onNodeWithText("Find D&D term suggestions").performClick()
        compose.onNodeWithText("Replace ‘init’ with ‘initiative’").performClick()
        compose.onNodeWithText("initiative initial").assertIsDisplayed()
        compose.onNodeWithText("Undo suggestion").performClick()
        compose.onNodeWithText("init initial").assertIsDisplayed()
        Unit
    }

    @Test fun test96SettingsShowsSrdAttribution() {
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithTag("srd-license-notice").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("This work includes material from the System Reference Document 5.2", substring = true)
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("https://creativecommons.org/licenses/by/4.0/legalcode.", substring = true)
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("PolyForm Noncommercial 1.0.0", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test fun test97ExportContent() = runBlocking {
        val c = app.container
        val sessionId = c.db.sessionDao().insert(
            SessionEntity(title = "Export Content", createdAt = System.currentTimeMillis(), notesMarkdown = "## Session notes"),
        )
        val audio = File(compose.activity.cacheDir, "export-segment.m4a").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        c.db.segmentDao().insert(
            SegmentEntity(sessionId = sessionId, index = 0, filePath = audio.path, startOffsetMs = 0, durationMs = 1000, transcript = "The dwarf found a golden key."),
        )
        val sessionZip = File(compose.activity.cacheDir, "e2e-session-export.zip")
        sessionZip.delete()
        Exporter.exportSession(compose.activity, c.db, sessionId, Uri.fromFile(sessionZip), includeAudio = true)
        ZipFile(sessionZip).use { zip ->
            assertTrue("session notes markdown missing", zip.getEntry("notes.md") != null)
            assertTrue("session transcript markdown missing", zip.getEntry("transcript.md") != null)
            assertTrue("session audio segment missing", zip.getEntry("audio/export-segment.m4a") != null)
            assertTrue(zip.getInputStream(zip.getEntry("notes.md")).bufferedReader().readText().contains("Session notes"))
            assertTrue(zip.getInputStream(zip.getEntry("transcript.md")).bufferedReader().readText().contains("golden key"))
        }
        val libraryZip = File(compose.activity.cacheDir, "e2e-library-export.zip")
        libraryZip.delete()
        Exporter.exportLibrary(compose.activity, c.db, Uri.fromFile(libraryZip))
        ZipFile(libraryZip).use { zip ->
            val prefix = "session-$sessionId-Export_Content/"
            assertTrue("library notes markdown missing", zip.getEntry("${prefix}notes.md") != null)
            assertTrue("library transcript markdown missing", zip.getEntry("${prefix}transcript.md") != null)
            assertTrue(zip.getInputStream(zip.getEntry("${prefix}notes.md")).bufferedReader().readText().contains("Session notes"))
            assertTrue(zip.getInputStream(zip.getEntry("${prefix}transcript.md")).bufferedReader().readText().contains("golden key"))
        }
    }

    @Test fun test03TranscribeAndGenerateCloudNotes() {
        val c = app.container
        val sessionId = runBlocking {
            c.settings.cloudBaseUrl = "http://10.0.2.2:${InstrumentationRegistry.getArguments().getString("mockPort")}/v1"
            c.settings.cloudApiKey = "test-key"
            c.settings.transcriptionMode = Mode.CLOUD
            c.settings.notesMode = Mode.CLOUD
            c.transcriberFactory = { object : Transcriber { override suspend fun transcribe(segment: File) = "The party discovered the Moonstone Vault." } }
            val id = c.db.sessionDao().insert(SessionEntity(title = "E2E Session", createdAt = System.currentTimeMillis(), status = STATUS_RECORDED))
            val segment = File(compose.activity.cacheDir, "e2e-audio.m4a").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            c.db.segmentDao().insert(SegmentEntity(sessionId = id, index = 0, filePath = segment.path, startOffsetMs = 0, durationMs = 1000))
            id
        }
        compose.onNodeWithText("E2E Session").performClick()
        compose.onNodeWithTag("transcribe").performClick()
        compose.waitUntil(30_000) { runBlocking { c.db.sessionDao().getById(sessionId)?.status == "DONE" } }
        compose.onNodeWithText("Transcript").performClick()
        compose.onNodeWithText("The party discovered the Moonstone Vault.", substring = true).assertIsDisplayed()
        shot("01-transcribed")
        compose.onNodeWithText("Notes").performClick()
        compose.onNodeWithText("The party found the Moonstone Vault.", substring = true).assertIsDisplayed()
        shot("02-notes")
    }

    private fun goLibrary() {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Models").fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithText("Scribe Goblin").fetchSemanticsNodes().isNotEmpty()
        }
        if (compose.onAllNodesWithContentDescription("Back").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithContentDescription("Back").performClick()
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Scribe Goblin").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun shot(name: String) {
        val root = InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir("e2e-shots")!!
        val path = File(root, "ScribeGoblinE2ETest/${testName.methodName}/$name.png")
        path.parentFile?.mkdirs()
        compose.onAllNodes(isRoot()).get(0).captureToImage().asAndroidBitmap().let { bitmap ->
            val png = ByteArrayOutputStream().also {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }.toByteArray()
            FileOutputStream(path).use { it.write(png) }
            val port = InstrumentationRegistry.getArguments().getString("mockPort") ?: error("missing mockPort")
            val relativePath = path.relativeTo(root).path.replace(File.separatorChar, '/')
            val connection = URL("http://10.0.2.2:$port/e2e/screenshots/$relativePath")
                .openConnection() as HttpURLConnection
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(png.size)
            connection.outputStream.use { it.write(png) }
            check(connection.responseCode == 201) { "Screenshot upload failed: HTTP ${connection.responseCode}" }
            connection.disconnect()
        }
    }

    @Test fun test98ExportIntentLaunch() {
        val c = app.container
        runBlocking { c.db.sessionDao().insert(SessionEntity(title = "Export Session", createdAt = System.currentTimeMillis())) }
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Export library (.zip)").performScrollTo().performClick()
        compose.waitForIdle()
        val activities = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .executeShellCommand("dumpsys activity activities"),
        ).bufferedReader().use { it.readText() }
        assertTrue("Export should launch Android's document picker", activities.contains("com.android.documentsui.picker.PickActivity"))
    }

    @Test fun test99Wipe() {
        val c = app.container
        c.clearAppDataOverride = { false }
        runBlocking { c.db.sessionDao().insert(SessionEntity(title = "Export Session", createdAt = System.currentTimeMillis())) }
        c.settings.cloudBaseUrl = "http://10.0.2.2:1234/v1"
        c.settings.cloudApiKey = "test-key"
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithTag("wipe-all-data").performScrollTo().performClick()
        shot("01-wipe-confirm")
        compose.onNodeWithText("Wipe", useUnmergedTree = true).performClick()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.waitUntil(20_000) {
            !File(context.getDatabasePath("scribe-goblin.db").path).exists() &&
                !File(context.applicationInfo.dataDir, "shared_prefs/scribe-goblin-settings.xml").exists() &&
                !File(context.filesDir, "models").exists() &&
                !File(context.filesDir, "sessions").exists()
        }
        fallbackWipeCompleted = true
    }
}
