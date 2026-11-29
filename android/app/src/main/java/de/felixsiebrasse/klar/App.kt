package de.felixsiebrasse.klar

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class KlarApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Klar.init(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(MeetingService.CHANNEL, "Meeting-Aufnahme", NotificationManager.IMPORTANCE_LOW)
                .apply { description = "Zeigt an, dass Klar ein Meeting mitschreibt." })
    }
}

/** Gemeinsamer Zustand der App. */
object Klar {
    lateinit var context: Context
        private set
    lateinit var settings: AppSettings
        private set
    lateinit var models: ModelStore
        private set
    lateinit var history: History
        private set
    lateinit var meetings: MeetingStore
        private set

    fun init(app: Context) {
        if (::context.isInitialized) return
        context = app.applicationContext
        settings = AppSettings(context.getSharedPreferences("klar", Context.MODE_PRIVATE))
        // Modelle im app-eigenen Speicher; werden nicht gesichert (siehe backup_rules.xml).
        models = ModelStore(File(context.filesDir, "models"))
        history = History(File(context.filesDir, "dictations.json"))
        meetings = MeetingStore(File(context.filesDir, "meetings.json"))
    }
}

class AppSettings(private val prefs: SharedPreferences) {
    companion object { const val SYSTEM = "system" }

    data class Values(val engine: String, val localeId: String, val copyAfterDictation: Boolean)

    private val _values = MutableStateFlow(
        Values(
            // Auf Android ist Parakeet Standard: auf dem Telefon um ein Vielfaches schneller als Whisper.
            engine = prefs.getString("engine", SpeechModels.parakeetV3.id)!!.let { if (it == SYSTEM) it else SpeechModels.find(it).id },
            localeId = SpeechLanguage.find(prefs.getString("locale", java.util.Locale.getDefault().toLanguageTag())).id,
            copyAfterDictation = prefs.getBoolean("copyAfterDictation", true),
        )
    )
    val values: StateFlow<Values> = _values

    val language get() = SpeechLanguage.find(_values.value.localeId)
    /** Das gewählte lokale Modell, oder null für die Android-Spracherkennung. */
    val localModel get() = _values.value.engine.takeIf { it != SYSTEM }?.let { SpeechModels.find(it) }
    val engineLabel get() = localModel?.label ?: "Android"

    fun setEngine(id: String) = update(_values.value.copy(engine = id))
    fun setLocale(id: String) = update(_values.value.copy(localeId = id))
    fun setCopyAfterDictation(on: Boolean) = update(_values.value.copy(copyAfterDictation = on))

    private fun update(v: Values) {
        _values.value = v
        prefs.edit().putString("engine", v.engine).putString("locale", v.localeId)
            .putBoolean("copyAfterDictation", v.copyAfterDictation).apply()
    }
}

data class DictationRecord(val id: String, val date: Long, val text: String, val engine: String)

/** Die letzten 200 Diktate. */
class History(private val file: File) {
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<DictationRecord>> = _items

    fun add(text: String, engine: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        _items.value = (listOf(DictationRecord(UUID.randomUUID().toString(), System.currentTimeMillis(), t, engine)) + _items.value).take(200)
        save()
    }

    fun remove(id: String) { _items.value = _items.value.filter { it.id != id }; save() }
    fun clear() { _items.value = emptyList(); save() }

    private fun load(): List<DictationRecord> = try {
        val a = JSONArray(file.readText())
        (0 until a.length()).map { a.getJSONObject(it) }.map {
            DictationRecord(it.getString("id"), it.getLong("date"), it.getString("text"), it.optString("engine"))
        }
    } catch (e: Exception) { emptyList() }

    private fun save() {
        val a = JSONArray()
        _items.value.forEach { a.put(JSONObject().put("id", it.id).put("date", it.date).put("text", it.text).put("engine", it.engine)) }
        writeAtomically(file, a.toString())
    }
}

data class MeetingLine(val offset: Double, val text: String)

data class MeetingRecord(
    val id: String,
    val title: String,
    val date: Long,
    val duration: Double,
    val engine: String,
    val lines: List<MeetingLine>,
) {
    /** Transkript mit Zeitmarken, z. B. zum Teilen. */
    val transcript: String get() = lines.joinToString("\n") { "[${clock(it.offset)}] ${it.text}" }
    val shareText: String get() = "$title\n\n$transcript"
}

fun clock(seconds: Double): String {
    val s = seconds.toInt()
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
}

/** Gespeicherte Meetings. */
class MeetingStore(private val file: File) {
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<MeetingRecord>> = _items

    fun upsert(r: MeetingRecord) {
        val list = _items.value.toMutableList()
        val i = list.indexOfFirst { it.id == r.id }
        if (i >= 0) list[i] = r else list.add(0, r)
        _items.value = list
        save()
    }

    fun remove(id: String) { _items.value = _items.value.filter { it.id != id }; save() }
    fun find(id: String) = _items.value.firstOrNull { it.id == id }

    private fun load(): List<MeetingRecord> = try {
        val a = JSONArray(file.readText())
        (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            val lines = o.getJSONArray("lines")
            MeetingRecord(
                o.getString("id"), o.getString("title"), o.getLong("date"), o.getDouble("duration"), o.optString("engine"),
                (0 until lines.length()).map { lines.getJSONObject(it) }.map { MeetingLine(it.getDouble("offset"), it.getString("text")) },
            )
        }
    } catch (e: Exception) { emptyList() }

    private fun save() {
        val a = JSONArray()
        _items.value.forEach { r ->
            val lines = JSONArray()
            r.lines.forEach { lines.put(JSONObject().put("offset", it.offset).put("text", it.text)) }
            a.put(JSONObject().put("id", r.id).put("title", r.title).put("date", r.date).put("duration", r.duration)
                .put("engine", r.engine).put("lines", lines))
        }
        writeAtomically(file, a.toString())
    }
}

private fun writeAtomically(file: File, text: String) {
    val tmp = File(file.path + ".tmp")
    tmp.writeText(text)
    tmp.renameTo(file)
}
