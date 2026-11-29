#!/bin/sh
# Lädt die fertige Android-Bibliothek von sherpa-onnx (für Parakeet) nach app/libs/ und prüft die Prüfsumme.
# whisper.cpp wird beim Bauen aus den Quellen übersetzt (app/src/main/cpp/CMakeLists.txt, ebenfalls mit Prüfsumme).
set -e
cd "$(dirname "$0")"
AAR=app/libs/sherpa-onnx-2.0.3.aar
SHA=4c766e2e74c9d33d595338c21fe3b305c73ba45d47e96a235675c33142a2ec50
if [ -f "$AAR" ] && [ "$(shasum -a 256 "$AAR" | cut -d' ' -f1)" = "$SHA" ]; then exit 0; fi
mkdir -p app/libs
curl -fL --retry 3 --silent --show-error -o "$AAR.part" \
  https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.3/sherpa-onnx-2.0.3.aar
if [ "$(shasum -a 256 "$AAR.part" | cut -d' ' -f1)" != "$SHA" ]; then
  echo "Prüfsumme von sherpa-onnx stimmt nicht – Abbruch." >&2; rm -f "$AAR.part"; exit 1
fi
mv "$AAR.part" "$AAR"
echo "sherpa-onnx bereit: $AAR"
