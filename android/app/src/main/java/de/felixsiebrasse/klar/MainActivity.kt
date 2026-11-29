package de.felixsiebrasse.klar

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { KlarScreen() }
    }

    override fun onResume() {
        super.onResume()
        // Während einer Aufnahme den Bildschirm nicht abdunkeln (beim Meeting läuft es aber auch bei ausgeschaltetem Bildschirm weiter).
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onStop() {
        super.onStop()
        // Ein Diktat endet, wenn die App in den Hintergrund geht; ein Meeting läuft weiter.
        Dictation.stop()
    }
}

// MARK: Stil – nur Schwarz und Weiß, Textbuttons, Haarlinien, keine Icons

private data class Palette(val paper: Color, val ink: Color) {
    val muted get() = ink.copy(alpha = 0.45f)
    val faint get() = ink.copy(alpha = 0.2f)
    val line get() = ink.copy(alpha = 0.1f)
}

private val LocalPalette = staticCompositionLocalOf { Palette(Color.White, Color.Black) }

@Composable private fun p() = LocalPalette.current
private fun style(size: Int, weight: FontWeight = FontWeight.Normal, color: Color) =
    TextStyle(fontSize = size.sp, fontWeight = weight, color = color, fontFamily = FontFamily.Default, lineHeight = (size * 1.4).sp)

@Composable private fun TextButton(title: String, prominent: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Text(title, style = style(16, color = if (prominent && enabled) p().ink else p().muted),
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick).padding(vertical = 8.dp))
}

@Composable private fun SectionLabel(text: String) =
    Text(text.uppercase(), style = style(11, FontWeight.Medium, p().muted).copy(letterSpacing = 1.6.sp), modifier = Modifier.padding(bottom = 10.dp))

@Composable private fun Hairline() = Box(Modifier.fillMaxWidth().height(1.dp).background(p().line))

@Composable private fun ChoiceRow(title: String, detail: String = "", selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text((if (selected) "●  " else "○  ") + title, style = style(16, color = if (selected) p().ink else p().muted), modifier = Modifier.weight(1f))
        Text(detail, style = style(13, color = p().muted))
    }
}

@Composable private fun BigButton(title: String, enabled: Boolean, level: Float, active: Boolean, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(64.dp).background(p().ink.copy(alpha = if (enabled) 1f else 0.5f))
        .clickable(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(title, style = style(22, color = p().paper))
        if (active) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp)
            .width((240 * minOf(1f, level * 12)).dp).height(2.dp).background(p().paper.copy(alpha = 0.6f)))
    }
}

// MARK: Hauptbildschirm

private enum class Screen { MAIN, SETTINGS, HISTORY, MEETINGS }

@Composable
fun KlarScreen() {
    val dark = isSystemInDarkTheme()
    val palette = if (dark) Palette(Color.Black, Color.White) else Palette(Color.White, Color.Black)
    var screen by remember { mutableStateOf(Screen.MAIN) }
    var meetingMode by rememberSaveable { mutableStateOf(false) }
    var openMeeting by remember { mutableStateOf<String?>(null) }
    val dictation by Dictation.state.collectAsState()
    val meeting by Meeting.state.collectAsState()

    val ctx = LocalContext.current
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    LaunchedEffect(Unit) {
        val wanted = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.POST_NOTIFICATIONS
        permissions.launch(wanted.toTypedArray())
    }

    CompositionLocalProvider(LocalPalette provides palette) {
        Box(Modifier.fillMaxSize().background(palette.paper).systemBarsPadding().padding(horizontal = 28.dp)) {
            BackHandler(enabled = screen != Screen.MAIN || openMeeting != null) {
                if (openMeeting != null) openMeeting = null else screen = Screen.MAIN
            }
            when {
                openMeeting != null -> MeetingDetailScreen(openMeeting!!) { openMeeting = null }
                screen == Screen.SETTINGS -> SettingsScreen { screen = Screen.MAIN }
                screen == Screen.HISTORY -> HistoryScreen { screen = Screen.MAIN }
                screen == Screen.MEETINGS -> MeetingListScreen(onOpen = { openMeeting = it }) { screen = Screen.MAIN }
                else -> Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.Bottom) {
                        Text("Klar", style = style(30, FontWeight.Light, palette.ink), modifier = Modifier.weight(1f))
                        TextButton("Einstellungen") { screen = Screen.SETTINGS }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                        TextButton("Diktat", prominent = !meetingMode, enabled = !Meeting.isActive) { meetingMode = false }
                        TextButton("Meeting", prominent = meetingMode, enabled = !Dictation.isActive) { meetingMode = true }
                        Spacer(Modifier.weight(1f))
                        TextButton(if (meetingMode) "Alle Meetings" else "Verlauf") {
                            screen = if (meetingMode) Screen.MEETINGS else Screen.HISTORY
                        }
                    }
                    Spacer(Modifier.height(12.dp)); Hairline()
                    if (meetingMode) MeetingPane(meeting, ctx) else DictationPane(dictation, ctx)
                }
            }
        }
    }
}

private fun share(ctx: android.content.Context, text: String) {
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable private fun Footer() {
    val settings by Klar.settings.values.collectAsState()
    Text("${SpeechLanguage.find(settings.localeId).name} · ${Klar.settings.engineLabel}", style = style(13, color = p().muted))
}

@Composable
private fun ColumnScope.DictationPane(s: Dictation.State, ctx: android.content.Context) {
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 28.dp)) {
        val shown = listOf(s.text, s.partial).filter { it.isNotEmpty() }.joinToString(" ")
        if (shown.isEmpty()) {
            val placeholder = when (s.phase) {
                Phase.PREPARING -> s.status.ifEmpty { "Einen Moment …" }
                Phase.ACTIVE -> "Sprich jetzt."
                else -> "Antippen und sprechen."
            }
            Text(placeholder, style = style(20, FontWeight.Light, p().faint))
        } else SelectionContainer {
            Column {
                if (s.text.isNotEmpty()) Text(s.text, style = style(20, FontWeight.Light, p().ink))
                if (s.partial.isNotEmpty()) Text(s.partial, style = style(20, FontWeight.Light, p().muted))
            }
        }
        s.error?.let { Text(it, style = style(13, color = p().ink), modifier = Modifier.padding(top = 16.dp)) }
    }
    Hairline()
    Column(Modifier.padding(vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row { Footer(); Spacer(Modifier.weight(1f)); if (s.phase == Phase.DONE) Text(s.status, style = style(13, color = p().muted)) }
        BigButton(
            when (s.phase) { Phase.ACTIVE -> "Fertig"; Phase.PREPARING -> "Startet …"; Phase.FINISHING -> "Wird erkannt …"; else -> "Diktieren" },
            enabled = s.phase != Phase.PREPARING && s.phase != Phase.FINISHING, level = s.level, active = s.phase == Phase.ACTIVE,
        ) { Dictation.toggle() }
        val has = s.text.isNotEmpty() && !Dictation.isActive
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            TextButton("Kopieren", prominent = has, enabled = has) { copyToClipboard(s.text) }
            TextButton("Teilen", prominent = has, enabled = has) { share(ctx, s.text) }
            Spacer(Modifier.weight(1f))
            TextButton("Leeren", enabled = has) { Dictation.clear() }
        }
    }
}

@Composable
private fun ColumnScope.MeetingPane(s: Meeting.State, ctx: android.content.Context) {
    val list = rememberLazyListState()
    val lines = s.record?.lines.orEmpty()
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) list.animateScrollToItem(lines.size - 1) }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (s.phase == Phase.DONE && s.record != null) item {
            Text(s.record.title, style = style(20, FontWeight.Light, p().ink))
            Text("${clock(s.record.duration)} · ${s.record.engine}", style = style(13, color = p().muted))
        }
        if (lines.isEmpty()) item {
            val placeholder = when (s.phase) {
                Phase.PREPARING -> s.status.ifEmpty { "Einen Moment …" }
                Phase.ACTIVE -> "Hört zu. Der Text erscheint nach jeder Sprechpause."
                else -> "Legt das Telefon auf den Tisch und startet das Meeting. Klar schreibt mit – auch bei ausgeschaltetem Bildschirm."
            }
            Text(placeholder, style = style(20, FontWeight.Light, p().faint))
        }
        items(lines) { LineRow(it) }
        if (s.partial.isNotEmpty()) item { Text(s.partial, style = style(16, color = p().muted)) }
        s.error?.let { item { Text(it, style = style(13, color = p().ink)) } }
    }
    Hairline()
    Column(Modifier.padding(vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row {
            Footer(); Spacer(Modifier.weight(1f))
            if (s.phase == Phase.ACTIVE || s.phase == Phase.FINISHING) Text(clock(s.elapsed), style = style(13, color = p().ink))
            else if (s.status.isNotEmpty() && s.phase != Phase.PREPARING) Text(s.status, style = style(13, color = p().muted))
        }
        BigButton(
            when (s.phase) { Phase.ACTIVE -> "Meeting beenden"; Phase.PREPARING -> "Startet …"; Phase.FINISHING -> "Wird abgeschlossen …"; else -> "Meeting starten" },
            enabled = s.phase != Phase.PREPARING && s.phase != Phase.FINISHING, level = s.level, active = s.phase == Phase.ACTIVE,
        ) { Meeting.toggle() }
        if (s.phase == Phase.DONE && s.record != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                TextButton("Teilen", prominent = true) { share(ctx, s.record.shareText) }
                TextButton("Kopieren", prominent = true) { copyToClipboard(s.record.shareText) }
                Spacer(Modifier.weight(1f))
                TextButton("Schließen") { Meeting.dismiss() }
            }
        } else {
            Text("Aufgenommen wird, was das Mikrofon hört. Den Ton von Zoom, Teams oder Telefonaten gibt Android anderen Apps nicht frei – dafür auf Lautsprecher stellen.",
                style = style(13, color = p().muted))
        }
    }
}

@Composable private fun LineRow(line: MeetingLine) {
    Row(verticalAlignment = Alignment.Top) {
        Text(clock(line.offset), style = style(13, color = p().muted), modifier = Modifier.width(56.dp).padding(top = 2.dp))
        Text(line.text, style = style(16, color = p().ink))
    }
}

// MARK: Unterseiten

@Composable private fun PageHeader(title: String, done: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 28.dp), verticalAlignment = Alignment.Bottom) {
        Text(title, style = style(30, FontWeight.Light, p().ink), modifier = Modifier.weight(1f))
        TextButton("Fertig", prominent = true, onClick = done)
    }
}

@Composable
private fun SettingsScreen(done: () -> Unit) {
    val values by Klar.settings.values.collectAsState()
    val store by Klar.models.state.collectAsState()
    val scope = rememberCoroutineScope()
    val language = SpeechLanguage.find(values.localeId)
    val model = Klar.settings.localModel
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageHeader("Einstellungen", done)
        SectionLabel("Sprache")
        SpeechLanguage.all.forEach { l -> ChoiceRow(l.name, selected = values.localeId == l.id) { Klar.settings.setLocale(l.id) } }
        Spacer(Modifier.height(36.dp))

        SectionLabel("Erkennung")
        ChoiceRow("Android", "im System", selected = model == null) { Klar.settings.setEngine(AppSettings.SYSTEM) }
        SpeechModels.all.forEach { m ->
            store.tick // neu zeichnen, wenn sich Downloads ändern
            val detail = when {
                store.activeId == m.id -> "${(store.progress * 100).toInt()} %"
                Klar.models.isDownloaded(m) -> m.sizeLabel + " · geladen"
                else -> m.sizeLabel
            }
            ChoiceRow(m.label, detail, selected = values.engine == m.id) { Klar.settings.setEngine(m.id) }
        }
        val note = when {
            model == null -> "Die Spracherkennung von Android (falls vorhanden, auf dem Gerät). Der Text erscheint schon beim Sprechen."
            !model.supports(language.code) -> "${model.label} kennt kein ${language.name}. Für ${language.name} bitte ein Whisper-Modell wählen."
            model.kind == ModelKind.WHISPER && !WhisperSupport.supported -> "Für Whisper ist der Prozessor dieses Telefons zu alt. Bitte Parakeet oder Android wählen."
            model.id == SpeechModels.largeV3.id -> "Das genaueste Modell, auf dem Telefon aber langsam: der Text kann pro Satz deutlich länger als das Gesprochene brauchen. Empfohlen nur für neuere Telefone mit mindestens 8 GB, z. B. für Türkisch."
            model.id == SpeechModels.parakeetV3.id -> "Sehr schnell, mit Satzzeichen. Erkennt 25 europäische Sprachen von selbst, aber kein Türkisch."
            else -> "Genau und kann Türkisch, auf dem Telefon aber langsam: der Text kann pro Satz einige Sekunden bis deutlich länger brauchen. Für Deutsch, Englisch, Rumänisch und Polnisch ist Parakeet schneller."
        }
        Text(note, style = style(13, color = p().muted), modifier = Modifier.padding(top = 10.dp))
        if (model != null && model.supports(language.code)) {
            when {
                store.activeId == model.id -> Text("Wird geladen … ${(store.progress * 100).toInt()} %", style = style(16, color = p().ink), modifier = Modifier.padding(vertical = 8.dp))
                Klar.models.isDownloaded(model) -> TextButton("Modell löschen") { Klar.models.remove(model) }
                else -> TextButton("Modell laden (${model.sizeLabel})", prominent = true) { scope.launch { Klar.models.ensure(model) } }
            }
        }
        store.error?.let { Text(it, style = style(13, color = p().ink)) }
        Spacer(Modifier.height(36.dp))

        SectionLabel("Nach dem Diktat")
        ChoiceRow("Text automatisch kopieren", selected = values.copyAfterDictation) { Klar.settings.setCopyAfterDictation(!values.copyAfterDictation) }
        Spacer(Modifier.height(36.dp))
        Text("Die lokalen Modelle laufen auf dem Telefon; der Ton verlässt das Gerät nicht. Nur beim ersten Mal wird das gewählte Modell von Hugging Face geladen (WLAN empfohlen).",
            style = style(13, color = p().muted))
        Text("Version ${BuildConfigVersion.name}", style = style(13, color = p().faint), modifier = Modifier.padding(top = 12.dp, bottom = 40.dp))
    }
}

private object BuildConfigVersion {
    val name: String get() = try {
        Klar.context.packageManager.getPackageInfo(Klar.context.packageName, 0).versionName ?: ""
    } catch (e: Exception) { "" }
}

private val dateFormat = SimpleDateFormat("d. MMM yyyy, HH:mm", Locale.GERMANY)

@Composable
private fun HistoryScreen(done: () -> Unit) {
    val items by Klar.history.items.collectAsState()
    var copied by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize()) {
        PageHeader("Verlauf", done)
        if (items.isEmpty()) Text("Noch keine Diktate.", style = style(16, color = p().muted))
        LazyColumn(Modifier.weight(1f)) {
            items(items, key = { it.id }) { item ->
                Column(Modifier.fillMaxWidth().clickable { copyToClipboard(item.text); copied = item.id }.padding(vertical = 12.dp)) {
                    Text(item.text, style = style(16, color = p().ink), maxLines = 6)
                    Row {
                        Text(if (copied == item.id) "Kopiert." else dateFormat.format(Date(item.date)) + " · " + item.engine,
                            style = style(13, color = p().muted), modifier = Modifier.weight(1f))
                        TextButton("Löschen") { Klar.history.remove(item.id) }
                    }
                }
                Hairline()
            }
        }
        if (items.isNotEmpty()) Row(Modifier.padding(vertical = 10.dp)) {
            Text("Antippen kopiert.", style = style(13, color = p().muted), modifier = Modifier.weight(1f).align(Alignment.CenterVertically))
            TextButton("Alle löschen") { Klar.history.clear() }
        }
    }
}

@Composable
private fun MeetingListScreen(onOpen: (String) -> Unit, done: () -> Unit) {
    val items by Klar.meetings.items.collectAsState()
    Column(Modifier.fillMaxSize()) {
        PageHeader("Meetings", done)
        if (items.isEmpty()) Text("Noch keine Meetings.", style = style(16, color = p().muted))
        LazyColumn(Modifier.weight(1f)) {
            items(items, key = { it.id }) { item ->
                Column(Modifier.fillMaxWidth().clickable { onOpen(item.id) }.padding(vertical = 12.dp)) {
                    Text(item.title, style = style(16, color = p().ink))
                    Text("${clock(item.duration)} · ${item.lines.size} Abschnitte · ${item.engine}", style = style(13, color = p().muted))
                }
                Hairline()
            }
        }
    }
}

@Composable
private fun MeetingDetailScreen(id: String, back: () -> Unit) {
    val items by Klar.meetings.items.collectAsState()
    val record = items.firstOrNull { it.id == id }
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            TextButton("Zurück", onClick = back)
            Spacer(Modifier.weight(1f))
            if (record != null) {
                TextButton("Teilen", prominent = true) { share(ctx, record.shareText) }
                TextButton("Löschen") { Klar.meetings.remove(record.id); back() }
            }
        }
        if (record == null) { Text("Meeting nicht gefunden.", style = style(16, color = p().muted)); return@Column }
        Text(record.title, style = style(30, FontWeight.Light, p().ink))
        Text("${clock(record.duration)} · ${record.engine}", style = style(13, color = p().muted), modifier = Modifier.padding(bottom = 24.dp))
        SectionLabel("Transkript")
        SelectionContainer {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp)) { items(record.lines) { LineRow(it) } }
        }
    }
}
