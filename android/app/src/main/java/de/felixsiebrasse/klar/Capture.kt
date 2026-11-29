package de.felixsiebrasse.klar

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

/** Gemeinsame Schnittstelle für die lokalen Modelle und die Android-Spracherkennung. Rückrufe auf dem Hauptthread. */
interface Backend {
    var onPartial: (String) -> Unit
    var onCommitted: (String) -> Unit
    var onLevel: (Float) -> Unit
    /** Startet Mikrofon und Erkennung. Wirft bei Fehlern. */
    fun start()
    /** Beendet die Aufnahme; `done` kommt, wenn alles erkannt ist. */
    fun finish(done: () -> Unit)
}

class RecognitionProblem(message: String) : Exception(message)

object Recognition {
    fun hasMicrophone() = ContextCompat.checkSelfPermission(Klar.context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Wählt die Erkennung nach den Einstellungen und lädt bei Bedarf das Modell. Gemeinsam für Diktat und Meeting. */
    suspend fun makeBackend(status: (String) -> Unit): Backend {
        val settings = Klar.settings
        val language = settings.language
        val model = settings.localModel
        if (model != null) {
            if (!model.supports(language.code)) throw RecognitionProblem("${model.label} kennt kein ${language.name}. Bitte ein Whisper-Modell wählen.")
            if (model.kind == ModelKind.WHISPER && !WhisperSupport.supported) {
                throw RecognitionProblem("Für Whisper ist der Prozessor dieses Telefons zu alt. Bitte Parakeet oder Android wählen.")
            }
            val store = Klar.models
            if (!store.isDownloaded(model)) {
                status("Sprachmodell wird geladen …")
                val watch = CoroutineScope(Dispatchers.Main).launch {
                    store.state.collect { if (it.activeId == model.id) status("Sprachmodell wird geladen … ${(it.progress * 100).toInt()} %") }
                }
                val ok = store.ensure(model)
                watch.cancel()
                if (!ok) throw RecognitionProblem(store.state.value.error ?: "Sprachmodell konnte nicht geladen werden.")
            }
            return LocalBackend(store.path(model), language.code)
        }
        if (!SpeechRecognizer.isRecognitionAvailable(Klar.context)) {
            throw RecognitionProblem("Auf diesem Gerät gibt es keine Android-Spracherkennung. Bitte ein lokales Modell wählen.")
        }
        return SystemBackend(language.id)
    }
}

/** Lokales Modell: Mikrofon mit 16 kHz Mono, Abschnitte an Sprechpausen, Erkennung je Abschnitt. */
class LocalBackend(private val modelPath: String, private val language: String) : Backend {
    override var onPartial: (String) -> Unit = {}
    override var onCommitted: (String) -> Unit = {}
    override var onLevel: (Float) -> Unit = {}

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var record: AudioRecord? = null
    private var reader: Thread? = null
    @Volatile private var running = false
    private val segmenter = SpeechSegmenter()
    private val lock = Any()
    private var lastAudio = System.nanoTime()
    private var pending = 0
    private var finishing: (() -> Unit)? = null
    private var idleWatch: Job? = null
    /** Erkennung der Reihe nach, damit die Abschnitte in der richtigen Reihenfolge ankommen. */
    private var chain: Job? = null

    @SuppressLint("MissingPermission")
    override fun start() {
        if (!Recognition.hasMicrophone()) throw RecognitionProblem("Kein Mikrofonzugriff.")
        Recognizer.warmUp(modelPath)
        val rate = SpeechSegmenter.RATE
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val r = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_FLOAT, maxOf(min, rate / 2 * 4))
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); throw RecognitionProblem("Mikrofon lässt sich nicht öffnen.") }
        r.startRecording()
        record = r
        running = true
        lastAudio = System.nanoTime()
        reader = Thread({
            val buffer = FloatArray(1600) // 100 ms
            while (running) {
                val n = r.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                if (n <= 0) continue
                var sum = 0f
                for (i in 0 until n) sum += buffer[i] * buffer[i]
                val level = sqrt(sum / n)
                val done = synchronized(lock) { lastAudio = System.nanoTime(); segmenter.append(buffer, n) }
                scope.launch { onLevel(level); done.forEach { recognize(it) } }
            }
        }, "klar-audio").apply { start() }
        idleWatch = scope.launch {
            while (isActive) {
                delay(250)
                val seg = synchronized(lock) { segmenter.closeIfIdle((System.nanoTime() - lastAudio) / 1e9) }
                seg?.let { recognize(it) }
            }
        }
    }

    private fun recognize(segment: FloatArray) {
        pending++
        onPartial("…")
        val previous = chain
        chain = scope.launch {
            previous?.join()
            val text = Recognizer.transcribe(modelPath, segment, language)
            pending--
            val cleaned = HallucinationFilter.clean(text ?: "")
            if (cleaned.isNotEmpty()) onCommitted(cleaned)
            onPartial(if (text == null) "Erkennung fehlgeschlagen" else if (pending == 0) "" else "…")
            if (pending == 0) finishing?.let { finishing = null; it() }
        }
    }

    override fun finish(done: () -> Unit) {
        idleWatch?.cancel()
        running = false
        reader?.join(1000)
        record?.run { try { stop() } catch (_: Exception) {}; release() }
        record = null
        onLevel(0f)
        val last = synchronized(lock) { segmenter.flush() }
        last?.let { recognize(it) }
        if (pending == 0) done() else finishing = done
    }
}

/** Android-Spracherkennung (bevorzugt auf dem Gerät). Zeigt den Text schon beim Sprechen. Android beendet eine
 *  Erkennung nach einer Sprechpause; dann geht es nahtlos mit einer neuen weiter. */
class SystemBackend(private val localeId: String) : Backend {
    override var onPartial: (String) -> Unit = {}
    override var onCommitted: (String) -> Unit = {}
    override var onLevel: (Float) -> Unit = {}

    private var recognizer: SpeechRecognizer? = null
    private var active = false
    private var finishing: (() -> Unit)? = null

    override fun start() {
        if (!Recognition.hasMicrophone()) throw RecognitionProblem("Kein Mikrofonzugriff.")
        val ctx = Klar.context
        val r = if (android.os.Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx))
            SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx) else SpeechRecognizer.createSpeechRecognizer(ctx)
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) { onLevel(((rmsdB + 2) / 12f).coerceIn(0f, 1f) / 12f) }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partial: Bundle?) {
                partial?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(onPartial)
            }
            override fun onResults(results: Bundle?) {
                results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { if (it.isNotBlank()) onCommitted(it) }
                next()
            }
            override fun onError(error: Int) { next() }
        })
        recognizer = r
        active = true
        listen()
    }

    private fun listen() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeId)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2500L)
        }
        recognizer?.startListening(intent)
    }

    private fun next() {
        onPartial("")
        finishing?.let { finishing = null; close(); it(); return }
        if (active) listen()
    }

    override fun finish(done: () -> Unit) {
        active = false
        finishing = done
        recognizer?.stopListening()
        // Antwortet Android nicht, trotzdem nach kurzer Zeit abschließen.
        CoroutineScope(Dispatchers.Main).launch {
            delay(4000)
            finishing?.let { finishing = null; close(); it() }
        }
    }

    private fun close() {
        recognizer?.destroy()
        recognizer = null
        onLevel(0f)
    }
}

/** Für Tests: eine Audiodatei (16-Bit-PCM-WAV) als 16 kHz Mono einlesen. */
object Wav {
    suspend fun read16k(bytes: ByteArray): FloatArray = withContext(Dispatchers.Default) {
        var pos = 12
        var rate = 16000
        var channels = 1
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = le32(bytes, pos + 4)
            if (id == "fmt ") { channels = le16(bytes, pos + 10); rate = le32(bytes, pos + 12) }
            if (id == "data") {
                val n = minOf(size, bytes.size - pos - 8) / 2 / channels
                val mono = FloatArray(n) { i ->
                    var s = 0f
                    for (c in 0 until channels) s += le16s(bytes, pos + 8 + (i * channels + c) * 2) / 32768f
                    s / channels
                }
                return@withContext if (rate == 16000) mono else FloatArray((n.toLong() * 16000 / rate).toInt()) { i ->
                    val x = i * rate.toDouble() / 16000
                    val a = x.toInt().coerceAtMost(n - 1)
                    val b = (a + 1).coerceAtMost(n - 1)
                    (mono[a] + (mono[b] - mono[a]) * (x - a)).toFloat()
                }
            }
            pos += 8 + size + (size and 1)
        }
        FloatArray(0)
    }

    private fun le32(b: ByteArray, o: Int) = (b[o].toInt() and 255) or ((b[o + 1].toInt() and 255) shl 8) or
        ((b[o + 2].toInt() and 255) shl 16) or ((b[o + 3].toInt() and 255) shl 24)
    private fun le16(b: ByteArray, o: Int) = (b[o].toInt() and 255) or ((b[o + 1].toInt() and 255) shl 8)
    private fun le16s(b: ByteArray, o: Int) = le16(b, o).toShort().toInt()
}
