package de.felixsiebrasse.klar

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

// MARK: Modelle laden

/** Lädt Sprachmodelle herunter, prüft Größe und SHA-256 und meldet den Fortschritt. */
class ModelStore(val directory: File) {
    data class State(val activeId: String? = null, val progress: Double = 0.0, val error: String? = null, val tick: Int = 0)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val mutex = Mutex()

    init { directory.mkdirs() }

    fun isDownloaded(model: SpeechModel) = model.isDownloaded(directory)
    fun path(model: SpeechModel): String = model.location(directory).absolutePath

    /** Stellt sicher, dass das Modell vorhanden ist. Downloads laufen nacheinander. */
    suspend fun ensure(model: SpeechModel): Boolean = mutex.withLock {
        if (isDownloaded(model)) return true
        _state.value = State(activeId = model.id, tick = _state.value.tick + 1)
        val ok = withContext(Dispatchers.IO) {
            try {
                download(model)
                true
            } catch (e: Exception) {
                val reason = when (e) {
                    is ChecksumException -> "Die Datei ist beschädigt angekommen."
                    is java.net.SocketTimeoutException -> "Die Verbindung steht still."
                    else -> e.message ?: e.javaClass.simpleName
                }
                _state.value = _state.value.copy(error = "Sprachmodell konnte nicht geladen werden: $reason")
                false
            }
        }
        _state.value = _state.value.copy(activeId = null, progress = if (ok) 1.0 else 0.0, tick = _state.value.tick + 1)
        ok
    }

    fun remove(model: SpeechModel) {
        if (_state.value.activeId == model.id) return
        model.location(directory).deleteRecursively()
        _state.value = _state.value.copy(tick = _state.value.tick + 1)
    }

    private class ChecksumException : IOException("Prüfsumme stimmt nicht")

    private fun download(model: SpeechModel) {
        if (model.kind == ModelKind.PARAKEET) model.location(directory).mkdirs()
        if (directory.usableSpace in 1 until model.totalBytes + 200_000_000) throw IOException("Nicht genug freier Speicher.")
        var before = 0L
        for (file in model.files) {
            val target = model.fileFor(file, directory)
            if (target.length() != file.bytes) {
                val part = File(target.path + ".part")
                try {
                    val conn = URL(model.url(file)).openConnection() as HttpURLConnection
                    conn.connectTimeout = 30_000
                    conn.readTimeout = 60_000
                    conn.instanceFollowRedirects = true
                    if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
                    val digest = MessageDigest.getInstance("SHA-256")
                    var done = 0L
                    var lastStep = -1
                    conn.inputStream.use { input ->
                        part.outputStream().buffered(1 shl 16).use { output ->
                            val buffer = ByteArray(1 shl 16)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                output.write(buffer, 0, n)
                                digest.update(buffer, 0, n)
                                done += n
                                val step = ((before + done) * 100 / model.totalBytes).toInt()
                                if (step != lastStep) {
                                    lastStep = step
                                    _state.value = _state.value.copy(progress = (before + done).toDouble() / model.totalBytes)
                                }
                            }
                        }
                    }
                    if (done != file.bytes) throw IOException("Download unvollständig.")
                    val hex = digest.digest().joinToString("") { "%02x".format(it) }
                    if (hex != file.sha256) throw ChecksumException()
                    if (!part.renameTo(target)) throw IOException("Datei ließ sich nicht ablegen.")
                } finally {
                    part.delete()
                }
            }
            before += file.bytes
        }
    }
}

// MARK: Erkennung

/** Prüft den Prozessor, ohne die Bibliothek zu laden. */
object WhisperSupport {
    /** whisper.cpp ist für arm64 mit Skalarprodukt- und FP16-Befehlen übersetzt (siehe CMakeLists.txt). Fehlen sie
     *  (sehr alte Telefone), darf die Bibliothek nicht geladen werden – sie würde abstürzen. */
    val supported: Boolean by lazy {
        val abi = android.os.Build.SUPPORTED_ABIS.firstOrNull() ?: ""
        if (abi != "arm64-v8a") return@lazy true
        val features = try {
            File("/proc/cpuinfo").readLines().firstOrNull { it.startsWith("Features") } ?: ""
        } catch (e: Exception) { "" }
        features.split(' ', '\t').let { "asimddp" in it && "fphp" in it }
    }

}

/** Brücke zu whisper.cpp (app/src/main/cpp/whisper_jni.c). Erst nach WhisperSupport.supported benutzen. */
object WhisperNative {
    init { System.loadLibrary("klarwhisper") }
    external fun open(path: String): Long
    external fun close(handle: Long)
    external fun transcribe(handle: Long, samples: FloatArray, language: String, prompt: String, threads: Int): String?
}

/** Lokale Erkennung: Whisper (Datei) oder Parakeet (Ordner). Hält ein Modell im Speicher; alle Aufrufe laufen
 *  nacheinander auf einem eigenen Thread. */
object Recognizer {
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "klar-recognizer").apply { priority = Thread.MAX_PRIORITY - 1 } }
    private val dispatcher = thread.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private var loadedPath: String? = null
    private var whisper = 0L
    private var parakeet: OfflineRecognizer? = null
    /** Während eines Meetings nicht freigeben. */
    @Volatile var keepLoaded = false

    /** Telefone haben meist vier schnelle Kerne. */
    private val threads get() = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)

    fun warmUp(path: String) { scope.launch { load(path) } }

    /** null = Modell ließ sich nicht öffnen oder die Erkennung schlug fehl. */
    suspend fun transcribe(path: String, samples: FloatArray, language: String, hint: String = ""): String? =
        withContext(dispatcher) {
            if (!load(path)) return@withContext null
            parakeet?.let { r ->
                // Etwas Stille anhängen, sonst fehlt das letzte Wort gelegentlich.
                val input = samples.copyOf(samples.size + SpeechSegmenter.RATE / 4)
                val stream = r.createStream()
                try {
                    stream.acceptWaveform(input, SpeechSegmenter.RATE)
                    r.decode(stream)
                    return@withContext r.getResult(stream).text.trim()
                } finally {
                    stream.release()
                }
            }
            if (whisper != 0L) WhisperNative.transcribe(whisper, samples, language, hint, threads)?.trim() else null
        }

    fun unload() { scope.launch { release() } }

    private fun load(path: String): Boolean {
        if (loadedPath == path && (whisper != 0L || parakeet != null)) return true
        release()
        val f = File(path)
        if (!f.exists()) return false
        if (f.isDirectory) {
            val files = listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt").map { File(f, it) }
            if (!files.all { it.exists() }) return false
            val config = OfflineRecognizerConfig()
            config.featConfig = FeatureConfig(sampleRate = SpeechSegmenter.RATE, featureDim = 80)
            config.modelConfig = OfflineModelConfig().apply {
                transducer = OfflineTransducerModelConfig(
                    encoder = files[0].absolutePath, decoder = files[1].absolutePath, joiner = files[2].absolutePath)
                tokens = files[3].absolutePath
                modelType = "nemo_transducer"
                numThreads = threads
                provider = "cpu"
                debug = false
            }
            config.decodingMethod = "greedy_search"
            parakeet = try { OfflineRecognizer(null, config) } catch (e: Throwable) { null }
        } else {
            if (!WhisperSupport.supported) return false
            whisper = WhisperNative.open(path)
        }
        if (whisper == 0L && parakeet == null) return false
        loadedPath = path
        return true
    }

    private fun release() {
        parakeet?.release()
        parakeet = null
        if (whisper != 0L) WhisperNative.close(whisper)
        whisper = 0L
        loadedPath = null
    }
}
