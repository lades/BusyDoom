#!/bin/bash
# Compile le côté Doom de BusyDoom pour PC (32 bits, comme le Cortex-M33) avec le
# pont d'essai host_bridge.c.  ./build_host.sh [dossier de sortie]
# Il faut gcc avec le support 32 bits (Debian, Ubuntu : paquet gcc-multilib).
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
APP=$HERE/../../app
OUT=${1:-$HERE/build}
[ -d "$APP/doomgeneric" ] || python3 "$HERE/../../engine/prepare_engine.py"
mkdir -p "$OUT/obj"
CF="-m32 -O2 -g -funsigned-char -D_GNU_SOURCE -I$APP"
for f in "$APP"/doomgeneric/*.c "$APP"/busydoom_doom.c "$HERE"/host_probe.c "$HERE"/host_bridge.c; do
  gcc $CF -c "$f" -o "$OUT/obj/$(basename "$f" .c).o" &
  while [ "$(jobs -r | wc -l)" -ge 2 ]; do sleep 0.05; done
done
wait
gcc -m32 -o "$OUT/host_doom" "$OUT"/obj/*.o -lm
echo "$OUT/host_doom"
