package com.dndchronicle

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dndchronicle.transcribe.VoskTranscriber
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.vosk.Model
import java.io.File

/**
 * On-device check of the real local pipeline (MediaCodec AAC decode -> resample -> Vosk).
 * Precondition (pushed by the verifier via `adb shell run-as`): files/models/vosk-small-en and the two clips in files/testclips/,
 * spoken text: "...wizard bought a magic sword from the old dwarf..."
 */
@RunWith(AndroidJUnit4::class)
class VoskOnDeviceTest {
    @Test
    fun transcribesRecorderFormatAndStereo44k() = runBlocking {
        val files = InstrumentationRegistry.getInstrumentation().targetContext.filesDir
        assumeTrue(File(files, "models/vosk-small-en/am/final.mdl").isFile)
        assumeTrue(File(files, "testclips/clip16k.m4a").isFile && File(files, "testclips/clip44st.m4a").isFile)
        val t = VoskTranscriber(Model(File(files, "models/vosk-small-en").path))
        try {
            for (clip in listOf("clip16k.m4a", "clip44st.m4a")) {
                val text = t.transcribe(File(files, "testclips/$clip")).lowercase()
                android.util.Log.i("VoskOnDeviceTest", "$clip -> $text")
                assertTrue("$clip: $text", listOf("party", "magic", "sword", "dwarf", "golden", "key").count { it in text } >= 4)
            }
        } finally {
            t.close()
        }
    }
}
