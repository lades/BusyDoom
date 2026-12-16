#!/bin/bash
# Compile le moteur et la plateforme en bibliothèque pour le PC (essais sur la JVM).
set -e
HERE=$(cd "$(dirname "$0")/.." && pwd)
OUT=${1:-$HERE/build-host}
JH=$(dirname "$(dirname "$(readlink -f "$(which javac)")")")
mkdir -p "$OUT/obj"
CFLAGS="-O2 -fPIC -w ${EXTRA_CFLAGS:-} -DNORMALUNIX -DLINUX -D_DEFAULT_SOURCE -DDOOMGENERIC_RESX=320 -DDOOMGENERIC_RESY=200 -I$HERE/app/src/main/cpp/doomgeneric -I$JH/include -I$JH/include/linux"
for f in "$HERE"/app/src/main/cpp/doomgeneric/*.c "$HERE"/app/src/main/cpp/busydoom.c; do
  o="$OUT/obj/$(basename "$f" .c).o"
  gcc $CFLAGS -c "$f" -o "$o" &
  while [ "$(jobs -r | wc -l)" -ge 2 ]; do sleep 0.1; done
done
wait
gcc -shared -o "$OUT/libbusydoom.so" "$OUT"/obj/*.o -lm -lpthread
echo "$OUT/libbusydoom.so"
