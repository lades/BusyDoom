#!/bin/bash
# Compile le code Java de l'app contre des signatures Android écrites à la main
# (tools/android-stubs) : attrape les fautes de frappe et de types sans SDK Android.
set -e
HERE=$(cd "$(dirname "$0")/.." && pwd)
OUT=$(mktemp -d)
javac -nowarn -d "$OUT/stubs" $(find "$HERE/tools/android-stubs" -name '*.java')
javac -Xlint:all,-deprecation -cp "$OUT/stubs" -d "$OUT/app" "$HERE"/app/src/main/java/com/canett/busydoom/*.java
echo "Java : OK"
