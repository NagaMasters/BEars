#!/bin/sh
# Motore di riconoscimento sherpa-onnx (Apache 2.0), non incluso nei sorgenti per le dimensioni.
# Scarica l'AAR originale e ne ricava la versione "leggera": senza librerie native,
# che l'app scarica da sola quando si sceglie la trascrizione sul telefono.
set -e
cd "$(dirname "$0")"
mkdir -p app/libs build/tools
curl -L -o build/tools/sherpa-onnx.aar https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar
curl -L -o build/tools/asm.jar https://repo1.maven.org/maven2/org/ow2/asm/asm/9.7/asm-9.7.jar
javac -cp build/tools/asm.jar -d build/tools tools/PatchAar.java
java -cp build/tools/asm.jar:build/tools PatchAar build/tools/sherpa-onnx.aar app/libs/sherpa-onnx-lite.aar
