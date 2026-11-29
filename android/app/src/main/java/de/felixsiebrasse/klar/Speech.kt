package de.felixsiebrasse.klar

import java.io.File
import java.util.Locale

// Modelle, Sprachen, Abschnitte und Nachbearbeitung – dieselben Angaben wie in Sources/KlarSpeech (Mac, iPhone)
// und windows/src/Klar.Core/Speech.cs.

enum class ModelKind { WHISPER, PARAKEET }

data class ModelFile(val name: String, val bytes: Long, val sha256: String)

data class SpeechModel(
    val id: String,
    val label: String,
    val kind: ModelKind,
    val baseUrl: String,
    val files: List<ModelFile>,
    /** Sprachcodes, die das Modell kennt. null = alle (Whisper). */
    val languages: Set<String>?,
) {
    val totalBytes: Long get() = files.sumOf { it.bytes }

    /** „574 MB“, „1,1 GB“. */
    val sizeLabel: String
        get() {
            val mb = totalBytes / 1_000_000.0
            return if (mb < 1000) "${Math.round(mb)} MB"
            else String.format(Locale.GERMANY, "%.1f GB", mb / 1000)
        }

    fun supports(languageCode: String) = languages?.contains(languageCode) ?: true

    /** Datei (Whisper) oder Ordner (Parakeet). */
    fun location(dir: File): File = if (kind == ModelKind.WHISPER) File(dir, files[0].name) else File(dir, id)

    fun fileFor(file: ModelFile, dir: File): File =
        if (kind == ModelKind.WHISPER) File(dir, file.name) else File(location(dir), file.name)

    fun url(file: ModelFile) = baseUrl + file.name

    fun isDownloaded(dir: File) = files.all { fileFor(it, dir).length() == it.bytes }
}

object SpeechModels {
    private const val WHISPER =
        "https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/"
    private const val PARAKEET =
        "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/ed5d745623472f97cfc2e6c2916ee248798fc5a8/"

    /** Die 25 europäischen Sprachen von Parakeet TDT 0.6B v3. Türkisch gehört nicht dazu. */
    val parakeetLanguages = setOf(
        "bg", "hr", "cs", "da", "nl", "en", "et", "fi", "fr", "de", "el", "hu", "it", "lv", "lt", "mt",
        "pl", "pt", "ro", "sk", "sl", "es", "sv", "ru", "uk",
    )

    val largeV3 = SpeechModel(
        "large-v3", "Whisper Large-v3", ModelKind.WHISPER, WHISPER,
        listOf(ModelFile("ggml-large-v3-q5_0.bin", 1_081_140_203, "d75795ecff3f83b5faa89d1900604ad8c780abd5739fae406de19f23ecd98ad1")),
        null,
    )
    val largeV3Turbo = SpeechModel(
        "large-v3-turbo", "Whisper Large-v3 Turbo", ModelKind.WHISPER, WHISPER,
        listOf(ModelFile("ggml-large-v3-turbo-q5_0.bin", 574_041_195, "394221709cd5ad1f40c46e6031ca61bce88931e6e088c188294c6d5a55ffa7e2")),
        null,
    )
    val parakeetV3 = SpeechModel(
        "parakeet-tdt-0.6b-v3", "Parakeet TDT 0.6B v3", ModelKind.PARAKEET, PARAKEET,
        listOf(
            ModelFile("encoder.int8.onnx", 652_282_294, "1afbe69c1ffdabee94755f42e4daf1d93549131a3da11356bda84fcef0f2c479"),
            ModelFile("decoder.int8.onnx", 11_845_274, "0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5"),
            ModelFile("joiner.int8.onnx", 6_355_277, "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98"),
            ModelFile("tokens.txt", 93_939, "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d"),
        ),
        parakeetLanguages,
    )

    val all = listOf(largeV3, largeV3Turbo, parakeetV3)
    val standard = largeV3Turbo

    fun find(id: String?) = all.firstOrNull { it.id == id } ?: standard
}

data class SpeechLanguage(val id: String, val name: String) {
    val code: String get() = id.substringBefore('-').lowercase()

    companion object {
        val all = listOf(
            SpeechLanguage("de-DE", "Deutsch"),
            SpeechLanguage("en-US", "Englisch"),
            SpeechLanguage("ro-RO", "Rumänisch"),
            SpeechLanguage("pl-PL", "Polnisch"),
            SpeechLanguage("tr-TR", "Türkisch"),
        )

        fun find(id: String?): SpeechLanguage {
            all.firstOrNull { it.id == id }?.let { return it }
            val code = (id ?: "").substringBefore('-').lowercase()
            return all.firstOrNull { it.code == code } ?: all[0]
        }
    }
}

/** Teilt einen 16-kHz-Mono-Strom an Sprechpausen in Abschnitte. Nicht threadsicher. */
class SpeechSegmenter {
    companion object {
        const val RATE = 16000
        private const val FRAME = 320 // 20 ms
        private const val FRAME_SECONDS = FRAME.toDouble() / RATE
    }

    var pauseSeconds = 0.7
    var softLimitSeconds = 18.0
    var softPauseSeconds = 0.3
    /** Whisper verarbeitet 30-Sekunden-Fenster; spätestens hier wird getrennt. */
    var hardLimitSeconds = 28.0
    var minSpeechSeconds = 0.24
    var preRollSeconds = 0.3
    var keepTrailingSeconds = 0.2
    var minThreshold = 0.006f

    private val frame = FloatArray(FRAME)
    private var frameFill = 0
    private val preRoll = ArrayDeque<FloatArray>()
    private var segment: FloatList? = null
    private var speechFrames = 0
    private var silenceRun = 0
    private var onsetRun = 0
    private var noise = 0.002f
    private val recent = FloatArray(200)
    private var recentIndex = 0
    private var recentCount = 0

    /** Nimmt Samples entgegen und liefert die dabei abgeschlossenen Abschnitte. */
    fun append(samples: FloatArray, count: Int = samples.size): List<FloatArray> {
        val done = mutableListOf<FloatArray>()
        var offset = 0
        while (offset < count) {
            val take = minOf(FRAME - frameFill, count - offset)
            System.arraycopy(samples, offset, frame, frameFill, take)
            frameFill += take
            offset += take
            if (frameFill < FRAME) break
            process(frame.copyOf())?.let { done.add(it) }
            frameFill = 0
        }
        return done
    }

    private fun process(f: FloatArray): FloatArray? {
        var sum = 0f
        for (v in f) sum += v * v
        val rms = kotlin.math.sqrt(sum / f.size)

        recent[recentIndex] = rms
        recentIndex = (recentIndex + 1) % recent.size
        if (recentCount < recent.size) recentCount++
        var windowMin = 0f
        if (recentCount >= 50) windowMin = recent.copyOfRange(0, recentCount).min()
        val floor = maxOf(noise, windowMin).coerceIn(0.0003f, 0.05f)
        val threshold = maxOf(minThreshold, floor * 3)
        val speech = rms > threshold
        if (!speech) {
            noise = if (rms < noise) noise * 0.7f + rms * 0.3f else noise * 0.995f + rms * 0.005f
            noise = noise.coerceIn(0.0003f, 0.03f)
        }

        val seg = segment
        if (seg == null) {
            preRoll.addLast(f)
            val keep = maxOf(2, Math.round(preRollSeconds / FRAME_SECONDS).toInt())
            while (preRoll.size > keep) preRoll.removeFirst()
            onsetRun = if (speech) onsetRun + 1 else 0
            if (onsetRun < 2) return null
            val start = FloatList(RATE * 8)
            preRoll.forEach { start.addAll(it) }
            segment = start
            preRoll.clear()
            speechFrames = onsetRun
            silenceRun = 0
            onsetRun = 0
            return null
        }

        seg.addAll(f)
        if (speech) { speechFrames++; silenceRun = 0 } else silenceRun++
        val length = seg.size.toDouble() / RATE
        val silence = silenceRun * FRAME_SECONDS
        return if (silence >= pauseSeconds || (length >= softLimitSeconds && silence >= softPauseSeconds) ||
            length >= hardLimitSeconds) close() else null
    }

    /** Kommt kein Ton mehr, endet der laufende Abschnitt. */
    fun closeIfIdle(idleSeconds: Double): FloatArray? =
        if (segment != null && idleSeconds >= pauseSeconds) close() else null

    /** Am Ende der Aufnahme: den offenen Abschnitt abschließen. */
    fun flush(): FloatArray? {
        frameFill = 0
        onsetRun = 0
        preRoll.clear()
        return if (segment != null) close() else null
    }

    private fun close(): FloatArray? {
        val seg = segment ?: return null
        val speech = speechFrames * FRAME_SECONDS
        val trailing = silenceRun * FRAME
        segment = null
        speechFrames = 0
        silenceRun = 0
        if (speech < minSpeechSeconds) return null
        val cut = maxOf(0, trailing - (keepTrailingSeconds * RATE).toInt())
        return seg.toArray(maxOf(0, seg.size - cut))
    }
}

/** Wachsendes Float-Feld ohne Boxing. */
class FloatList(capacity: Int) {
    private var data = FloatArray(capacity)
    var size = 0
        private set

    fun addAll(values: FloatArray) {
        if (size + values.size > data.size) data = data.copyOf(maxOf(data.size * 2, size + values.size))
        System.arraycopy(values, 0, data, size, values.size)
        size += values.size
    }

    fun toArray(length: Int = size): FloatArray = data.copyOf(length)
}

/** Whisper erfindet bei Stille gern Abspänne. Solche Ausgaben werden verworfen. */
object HallucinationFilter {
    private val annotation = Regex(
        """\[[^\]]{0,40}\]|\*[^*]{0,40}\*|\((?:musik|music|applaus|applause|lachen|laughter|laughs|stille|silence|räuspern|husten)[^)]{0,20}\)|♪+""",
        RegexOption.IGNORE_CASE,
    )
    private val spaces = Regex("[ \t]{2,}")
    private val phrases = setOf(
        "vielen dank fürs zuschauen", "vielen dank für s zuschauen", "danke fürs zuschauen",
        "thanks for watching", "thank you for watching", "bis zum nächsten mal",
        "sous titres réalisés para la communauté d amara org", "sous titres réalisés par la communauté d amara org",
        "sottotitoli creati dalla comunità amara org", "subtítulos realizados por la comunidad de amara org",
        "subtitles by the amara org community",
    )

    fun clean(text: String): String {
        var t = annotation.replace(text, " ")
        t = spaces.replace(t, " ").trim()
        if (t.isEmpty()) return ""
        val spaced = t.map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("")
        val n = normalize(spaced)
        if (n.isEmpty()) return ""
        if (n.length < 90 && (n.startsWith("untertitel") || n.contains("amara org"))) return ""
        if (n in phrases) return ""
        return t
    }

    fun normalize(s: String): String =
        s.lowercase().filter { it.isLetterOrDigit() || it == ' ' }.split(' ').filter { it.isNotEmpty() }.joinToString(" ")
}
