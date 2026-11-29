# Klar für Android

Diktieren und Meetings mitschreiben, mit Modellauswahl – wie die iPhone-App. Alles läuft lokal auf dem Telefon.

## Funktionen

- **Diktat** – „Diktieren“ antippen, sprechen, „Fertig“: der Text wird kopiert und lässt sich teilen
- **Meeting** – Telefon auf den Tisch legen, „Meeting starten“: fortlaufendes Transkript mit Zeitmarken, läuft
  bei ausgeschaltetem Bildschirm weiter (Mitteilung „Klar schreibt mit“). Danach teilen oder kopieren.
  Aufgenommen wird, was das Mikrofon hört – den Ton von Zoom, Teams oder Telefonaten gibt Android nicht frei.
- **Erkennung**: Android (Spracherkennung des Systems), Whisper Large-v3 (1,1 GB), Whisper Large-v3 Turbo (574 MB),
  Parakeet TDT 0.6B v3 (671 MB)
- **Sprachen**: Deutsch, Englisch, Rumänisch, Polnisch, Türkisch (Parakeet ohne Türkisch)
- **Verlauf** der letzten 200 Diktate, gespeicherte Meetings

Eine Zusammenfassung nach dem Meeting gibt es auf Android (noch) nicht: Googles Zusammenfassung auf dem Gerät
kann derzeit kein Deutsch.

## Installieren

1. Im [Release](https://github.com/rCjss/klar/releases/latest) `Klar-<Version>-android.apk` auf dem Telefon laden.
2. Antippen. Android fragt einmal, ob der Browser bzw. die Dateien-App Apps installieren darf – erlauben.
3. Klar öffnen, Mikrofon und Mitteilungen erlauben, unter „Einstellungen“ Sprache und Modell wählen.
   Standard ist Parakeet (schnell, 671 MB); das Modell wird beim ersten Mal geladen (WLAN empfohlen).
   Whisper kann zusätzlich Türkisch, ist auf dem Telefon aber deutlich langsamer.

Updates lassen sich einfach drüberinstallieren. Voraussetzung: Android 10 oder neuer, 64 Bit.

## Bauen

Voraussetzung: JDK 17+, Android-SDK mit NDK 27.2 und CMake 3.22.1.

```
./fetch-libs.sh                 # sherpa-onnx (Parakeet), per SHA-256 geprüft
./gradlew testDebugUnitTest assembleRelease
```

whisper.cpp (v1.9.5) wird beim Bauen aus den Quellen übersetzt; CMake prüft das Archiv per SHA-256.
Die Release-APK wird mit `~/.android/klar-release.jks` signiert, falls vorhanden (Passwort in
`~/.android/klar-release.password`), sonst mit dem Debug-Schlüssel. Der Schlüssel liegt nie im Repository;
geht er verloren, lassen sich Updates nur nach Deinstallation einspielen.

Der Workflow `.github/workflows/android.yml` baut, testet und lässt die echte Erkennung (Parakeet und
Whisper Turbo, Deutsch und Englisch) in einem Android-Emulator laufen.
