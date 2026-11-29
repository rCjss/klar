# Changelog

Alle nennenswerten Änderungen an Klar. Format angelehnt an [Keep a Changelog](https://keepachangelog.com/de/).

## 0.5.0 – 2026-11-29

### Neu
- **Android-App** unter `android/` (Kotlin, Compose): Diktat und Meetings wie auf dem iPhone, Erkennung über
  Parakeet (Standard), Whisper Large-v3, Whisper Large-v3 Turbo oder die Android-Spracherkennung, fünf Sprachen.
  Meetings laufen als Vordergrunddienst bei ausgeschaltetem Bildschirm weiter. Whisper läuft über whisper.cpp und
  ist auf dem Telefon deutlich langsamer als Parakeet; auf Prozessoren älter als etwa 2019 ist es gesperrt.
  Installation per APK aus dem Release. Gebaut und mit echter Erkennung im Emulator geprüft per GitHub-Workflow.

## 0.4.0 – 2026-11-28

### Neu
- **Meetings auf dem iPhone**: Umschalter „Diktat · Meeting“. Das Meeting wird über das Mikrofon fortlaufend
  transkribiert (Apple, Whisper oder Parakeet), mit Zeitmarken, und läuft bei gesperrtem Bildschirm weiter.
  Gespeicherte Meetings lassen sich öffnen, teilen, kopieren und löschen. Danach entsteht eine Zusammenfassung
  über Apple Intelligence auf dem Gerät (iOS 26, ab iPhone 15 Pro). Den Ton anderer Apps (Zoom, Teams, Telefon)
  gibt iOS nicht frei – aufgenommen wird, was das Mikrofon hört.

## 0.3.0 – 2026-11-26

### Neu
- **Modellauswahl** auf Mac, Windows und iPhone: Whisper Large-v3, Whisper Large-v3 Turbo und NVIDIA Parakeet
  TDT 0.6B v3 (auf Mac und iPhone zusätzlich Apples Erkennung). Parakeet läuft über sherpa-onnx, ist sehr schnell,
  setzt Satzzeichen und erkennt die Sprache selbst. Modelle werden per Größe und SHA-256 geprüft. Die bisherigen
  Modelle „Schnell“ und „Ausgewogen“ entfallen; wer sie gewählt hatte, bekommt Large-v3 Turbo.
- **Sprachen**: Deutsch, Englisch, Rumänisch, Polnisch, Türkisch. Parakeet kennt kein Türkisch – Klar weist
  darauf hin, statt still falsch zu erkennen.
- **Feststelltaste hält Tasten gedrückt** (Mac und Windows, in den Einstellungen einschaltbar): Feststelltaste an
  + Taste (z. B. W) = Taste bleibt gedrückt, bis man sie erneut drückt oder die Feststelltaste ausschaltet.
- **iPhone-App** unter `ios/` (SwiftUI): Diktieren antippen, sprechen, Text wird kopiert; Teilen, Verlauf,
  Modell- und Sprachwahl. Alle Modelle laufen lokal auf dem iPhone. Gebaut und im Simulator geprüft per
  GitHub-Workflow, der eine unsignierte `.ipa` liefert – siehe `ios/README.md`.

### Aus der Vorversion (bisher unveröffentlicht)
- **Whisper als zweite Spracherkennung auf dem Mac**: Unter „Einstellungen → Sprache“ lässt sich zwischen Apples
  Erkennung und Whisper wählen. Gilt für Diktat und Meetings, läuft lokal. Whisper rechnet
  in einem eigenen Hilfsprozess ohne Zugriff auf Klars Freigaben; die Hardened Runtime der App bleibt unverändert.
  Selbsttest: `Klar --whisper-selftest aufnahme.wav`.
- Sprachbefehle werden toleranter erkannt („Ein Fügen-Signatur“ zählt als „einfügen Signatur“).
- **Windows-Fassung** unter `windows/` (C#, .NET 10, WPF) mit gleichem Funktionsumfang. Spracherkennung dort lokal
  über Whisper, Bildschirmaufnahme als `.mp4`. Per GitHub-Workflow unter Windows geprüft; Mikrofon, Systemton und
  Bildschirmaufnahme sind noch auf keinem echten PC erprobt – siehe `windows/README.md`.
- Im Fenster „Zwischenablage“ kopiert ein Klick auf die Zeile sofort; kurze Rückmeldung „Kopiert“.

## 0.2.0 – 2026-10-17

### Neu
- **Cocaine**: Mac und Bildschirm wach halten – 15 Minuten bis 8 Stunden oder unbegrenzt, per Menüleiste,
  Fenster oder Hotkey (⌥⇧⌘W). Während Meeting-Transkriptionen und Bildschirmaufnahmen automatisch aktiv.
- **Deckel-Modus**: zugeklappt weiterlaufen ohne externen Bildschirm (Systemeinstellung, fragt nach Admin-Passwort;
  wird beim Beenden der Sitzung, nach Ablauf der Zeit und beim Beenden der App zurückgesetzt).
- **Zusammenfassung über Claude Code**: Meeting-Zusammenfassungen laufen über die installierte Claude-Code-Kommandozeile
  und damit über ein Claude-Abo, ohne API-Schlüssel. Auswahl in den Einstellungen: Automatisch, Claude Code,
  Claude-API, Apple Intelligence.
- **GIF-Reiter** im Zwischenablage-Panel mit Giphy-Suche (eigener API-Schlüssel), animierte Vorschauen,
  Einfügen als Datei.
- **Stecknadel** in jeder Panel-Zeile zum Anpinnen; Klick auf einen Eintrag fügt ihn ein und rückt ihn nach oben.
- Autorenzeile in der Seitenleiste; Versionsnummer kommt aus der Info.plist.

### Sicherheit
- Hardened Runtime mit Entitlements – keine Code-Injektion in eine App, die Bedienungshilfen, Mikrofon und
  Bildschirmaufnahme besitzt.
- Skript-Steuerung per DistributedNotification nur noch im Debug-Build.
- Datendateien mit Rechten 0600 in Ordnern mit 0700.
- Kopien aus Passwortmanagern und der Schlüsselbundverwaltung werden nie aufgezeichnet.
- Abschnitt „Sicherheit und Datenabflüsse“ im README.

### Geändert
- Signatur mit lokalem Zertifikat „Klar Dev“ (`sign-setup.sh`), damit Systemfreigaben Neubauten überleben.
- Berechtigungsanzeige in den Einstellungen aktualisiert sich von selbst.
- Standard-Textbaustein „Signatur“ nutzt den Namen des angemeldeten Benutzers.
- `build.sh --dist` erzeugt ein ad hoc signiertes Release-Archiv.

## 0.1.0 – 2026-10-15

Erste öffentliche Version: Zwischenablage-Verlauf mit Suche und Pins, Diktat mit Sprachbefehlen und
Push-to-Talk, Meeting-Transkription (Systemton und Mikrofon getrennt) mit Zusammenfassung,
Bildschirmaufnahme mit Systemton.
