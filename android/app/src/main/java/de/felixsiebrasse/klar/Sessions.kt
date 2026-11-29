package de.felixsiebrasse.klar

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class Phase { IDLE, PREPARING, ACTIVE, FINISHING, DONE, FAILED }

fun copyToClipboard(text: String) {
    val cm = Klar.context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("Klar", text))
}

/** Diktat: antippen, sprechen, Text wird kopiert. */
object Dictation {
    data class State(
        val phase: Phase = Phase.IDLE, val text: String = "", val partial: String = "",
        val status: String = "", val error: String? = null, val level: Float = 0f,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var backend: Backend? = null
    private var engineLabel = ""

    val isActive get() = _state.value.phase in setOf(Phase.PREPARING, Phase.ACTIVE, Phase.FINISHING)

    fun toggle() {
        when (_state.value.phase) {
            Phase.ACTIVE -> stop()
            Phase.PREPARING, Phase.FINISHING -> {}
            else -> start()
        }
    }

    private fun start() {
        if (isActive || Meeting.isActive) return
        _state.value = State(phase = Phase.PREPARING)
        scope.launch {
            engineLabel = Klar.settings.engineLabel
            val b = try {
                Recognition.makeBackend { s -> _state.value = _state.value.copy(status = s) }
            } catch (e: Exception) {
                _state.value = State(phase = Phase.FAILED, error = e.message); return@launch
            }
            b.onCommitted = { t -> val cur = _state.value.text; _state.value = _state.value.copy(text = if (cur.isEmpty()) t else "$cur $t") }
            b.onPartial = { p -> _state.value = _state.value.copy(partial = p) }
            b.onLevel = { l -> _state.value = _state.value.copy(level = l) }
            try { b.start() } catch (e: Exception) {
                _state.value = State(phase = Phase.FAILED, error = e.message ?: "Mikrofon lässt sich nicht starten."); return@launch
            }
            backend = b
            _state.value = _state.value.copy(phase = Phase.ACTIVE, status = "")
        }
    }

    fun stop() {
        val b = backend ?: return
        if (_state.value.phase != Phase.ACTIVE) return
        _state.value = _state.value.copy(phase = Phase.FINISHING)
        b.finish {
            backend = null
            val text = _state.value.text.trim()
            var status = "Nichts erkannt."
            if (text.isNotEmpty()) {
                Klar.history.add(text, engineLabel)
                status = ""
                if (Klar.settings.values.value.copyAfterDictation) { copyToClipboard(text); status = "Kopiert." }
            }
            _state.value = _state.value.copy(phase = Phase.DONE, partial = "", level = 0f, status = status)
        }
    }

    fun clear() { if (!isActive) _state.value = State() }
}

/** Meeting: Gespräch über das Mikrofon fortlaufend transkribieren. Läuft als Vordergrunddienst weiter, wenn der
 *  Bildschirm aus ist. Den Ton anderer Apps (Zoom, Teams, Telefon) gibt Android nicht frei. */
object Meeting {
    data class State(
        val phase: Phase = Phase.IDLE, val record: MeetingRecord? = null, val partial: String = "",
        val status: String = "", val error: String? = null, val elapsed: Double = 0.0, val level: Float = 0f,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var backend: Backend? = null
    private var started = 0L
    private var ticker: Job? = null
    private var saver: Job? = null

    val isActive get() = _state.value.phase in setOf(Phase.PREPARING, Phase.ACTIVE, Phase.FINISHING)

    private val titleFormat = SimpleDateFormat("d. MMM, HH:mm", Locale.GERMANY)

    fun toggle() { if (_state.value.phase == Phase.ACTIVE) stop() else if (!isActive) start() }

    private fun start() {
        if (Dictation.isActive) return
        _state.value = State(phase = Phase.PREPARING)
        scope.launch {
            val b = try {
                Recognition.makeBackend { s -> _state.value = _state.value.copy(status = s) }
            } catch (e: Exception) {
                _state.value = State(phase = Phase.FAILED, error = e.message); return@launch
            }
            val now = System.currentTimeMillis()
            started = System.nanoTime()
            val record = MeetingRecord(UUID.randomUUID().toString(), "Meeting " + titleFormat.format(Date(now)), now, 0.0,
                Klar.settings.engineLabel, emptyList())
            _state.value = _state.value.copy(record = record, status = "")
            b.onCommitted = { t -> append(t) }
            b.onPartial = { p -> _state.value = _state.value.copy(partial = p) }
            b.onLevel = { l -> _state.value = _state.value.copy(level = l) }
            // Erst den Dienst starten, dann das Mikrofon: so darf die Aufnahme bei ausgeschaltetem Bildschirm weiterlaufen.
            MeetingService.start(Klar.context)
            try { b.start() } catch (e: Exception) {
                MeetingService.stop(Klar.context)
                _state.value = State(phase = Phase.FAILED, error = e.message ?: "Mikrofon lässt sich nicht starten."); return@launch
            }
            backend = b
            Recognizer.keepLoaded = true
            _state.value = _state.value.copy(phase = Phase.ACTIVE)
            ticker = scope.launch { while (isActive) { delay(500); _state.value = _state.value.copy(elapsed = elapsedSeconds()) } }
            // Zwischenstände sichern, damit bei einem Absturz nichts verloren geht.
            saver = scope.launch {
                while (isActive) {
                    delay(30_000)
                    _state.value.record?.let { if (it.lines.isNotEmpty()) Klar.meetings.upsert(it.copy(duration = elapsedSeconds())) }
                }
            }
        }
    }

    private fun elapsedSeconds() = (System.nanoTime() - started) / 1e9

    private fun append(text: String) {
        val r = _state.value.record ?: return
        _state.value = _state.value.copy(record = r.copy(lines = r.lines + MeetingLine(elapsedSeconds(), text.trim())))
    }

    fun stop() {
        val b = backend ?: return
        if (_state.value.phase != Phase.ACTIVE) return
        _state.value = _state.value.copy(phase = Phase.FINISHING)
        ticker?.cancel()
        saver?.cancel()
        val duration = elapsedSeconds()
        b.finish {
            backend = null
            Recognizer.keepLoaded = false
            MeetingService.stop(Klar.context)
            val r = _state.value.record?.copy(duration = duration)
            if (r == null || r.lines.isEmpty()) {
                r?.let { Klar.meetings.remove(it.id) }
                _state.value = State(status = "Nichts erkannt.")
            } else {
                Klar.meetings.upsert(r)
                _state.value = _state.value.copy(phase = Phase.DONE, record = r, partial = "", level = 0f)
            }
        }
    }

    fun dismiss() { if (!isActive) _state.value = State() }
}

/** Hält die App am Leben, solange ein Meeting läuft, und zeigt das in einer Mitteilung an. */
class MeetingService : Service() {
    companion object {
        const val CHANNEL = "meeting"
        fun start(ctx: Context) = ctx.startForegroundService(Intent(ctx, MeetingService::class.java))
        fun stop(ctx: Context) = ctx.stopService(Intent(ctx, MeetingService::class.java))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setContentTitle("Klar schreibt mit")
            .setContentText("Meeting läuft. Antippen zum Öffnen.")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        ServiceCompat.startForeground(this, 1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
