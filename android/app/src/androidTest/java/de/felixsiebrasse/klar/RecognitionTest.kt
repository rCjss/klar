package de.felixsiebrasse.klar

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.URL

/** Echte Erkennung auf dem Gerät bzw. im Emulator: lädt die Modelle wie die App (mit Prüfsumme) und erkennt die
 *  Testaufnahmen aus dem Parakeet-Repository. Nur mit Instrumentation-Argument `klarModels=true` (der Workflow setzt es),
 *  damit ein lokaler Testlauf nicht ungefragt 1,2 GB lädt. */
@RunWith(AndroidJUnit4::class)
class RecognitionTest {
    private val wavs = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/ed5d745623472f97cfc2e6c2916ee248798fc5a8/test_wavs/"

    private fun enabled() = androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("klarModels") == "true"

    private fun check(model: SpeechModel, language: String) = runBlocking {
        assumeTrue(enabled())
        assertTrue("Download fehlgeschlagen: ${Klar.models.state.value.error}", Klar.models.ensure(model))
        val samples = Wav.read16k(URL("$wavs$language.wav").readBytes())
        assertTrue(samples.size > 16000)
        // Erst laden (einmalig je Modell), dann die eigentliche Erkennung messen.
        val loading = System.nanoTime()
        Recognizer.transcribe(Klar.models.path(model), FloatArray(16000), language)
        val started = System.nanoTime()
        val text = Recognizer.transcribe(Klar.models.path(model), samples, language)
        val seconds = samples.size / 16000.0
        println("KLARTEST ${model.label} $language: Laden ${"%.1f".format((started - loading) / 1e9)} s, " +
            "${"%.1f".format(seconds)} s Ton in ${"%.1f".format((System.nanoTime() - started) / 1e9)} s erkannt: $text")
        assertTrue("${model.label} $language: „$text“", (text ?: "").split(' ').count { it.isNotBlank() } >= 3)
    }

    @Test fun parakeetGerman() = check(SpeechModels.parakeetV3, "de")
    @Test fun parakeetEnglish() = check(SpeechModels.parakeetV3, "en")
    @Test fun whisperTurboGerman() = check(SpeechModels.largeV3Turbo, "de")
    @Test fun whisperTurboEnglish() = check(SpeechModels.largeV3Turbo, "en")
}
