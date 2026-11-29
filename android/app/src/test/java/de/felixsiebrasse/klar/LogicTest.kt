package de.felixsiebrasse.klar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.sin

class LogicTest {
    @Test fun catalog() {
        assertEquals(listOf("large-v3", "large-v3-turbo", "parakeet-tdt-0.6b-v3"), SpeechModels.all.map { it.id })
        assertEquals("large-v3-turbo", SpeechModels.find("small").id)
        assertEquals("574 MB", SpeechModels.largeV3Turbo.sizeLabel)
        assertEquals("1,1 GB", SpeechModels.largeV3.sizeLabel)
        assertEquals(670_576_784L, SpeechModels.parakeetV3.totalBytes)
        assertTrue(SpeechModels.all.flatMap { it.files }.all { Regex("^[0-9a-f]{64}$").matches(it.sha256) })
    }

    @Test fun languages() {
        assertEquals(listOf("de", "en", "ro", "pl", "tr"), SpeechLanguage.all.map { it.code })
        assertFalse(SpeechModels.parakeetV3.supports("tr"))
        listOf("de", "en", "ro", "pl").forEach { assertTrue(SpeechModels.parakeetV3.supports(it)) }
        assertTrue(SpeechModels.largeV3.supports("tr"))
        assertEquals("en-US", SpeechLanguage.find("en-GB").id)
        assertEquals("de-DE", SpeechLanguage.find("fr-FR").id)
    }

    @Test fun paths() {
        val dir = File("/m")
        assertEquals(File("/m/parakeet-tdt-0.6b-v3"), SpeechModels.parakeetV3.location(dir))
        assertEquals(File("/m/parakeet-tdt-0.6b-v3/tokens.txt"), SpeechModels.parakeetV3.fileFor(SpeechModels.parakeetV3.files[3], dir))
        assertEquals(File("/m/ggml-large-v3-turbo-q5_0.bin"), SpeechModels.largeV3Turbo.location(dir))
    }

    @Test fun segmenterSplitsAtPauses() {
        val s = SpeechSegmenter()
        val audio = FloatArray(16000 * 3)
        for (i in 0 until 16000) audio[i] = 0.2f * sin(i * 0.05f)
        for (i in 32000 until 40000) audio[i] = 0.2f * sin(i * 0.05f)
        assertEquals(1, s.append(audio).size)
        assertNotNull(s.flush())
        assertNull(s.flush())
    }

    @Test fun hallucinations() {
        assertEquals("", HallucinationFilter.clean("Vielen Dank fürs Zuschauen!"))
        assertEquals("", HallucinationFilter.clean("Untertitel der Amara.org-Community"))
        assertEquals("Hallo zusammen.", HallucinationFilter.clean("(Musik) Hallo zusammen. *lacht*"))
        assertEquals("Vielen Dank.", HallucinationFilter.clean("Vielen Dank."))
    }

    @Test fun meetingTranscript() {
        val r = MeetingRecord("1", "Meeting", 0, 3725.0, "Parakeet",
            listOf(MeetingLine(5.0, "Hallo zusammen."), MeetingLine(3725.0, "Danke.")))
        assertEquals("[00:05] Hallo zusammen.\n[1:02:05] Danke.", r.transcript)
        assertTrue(r.shareText.startsWith("Meeting\n\n"))
    }
}
