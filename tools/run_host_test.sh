#!/bin/bash
# Essai complet sur PC : moteur compilé pour le PC + code Java de l'app, face à
# la barre simulée. Il faut un JDK, gcc, python3 avec aiohttp (pip install aiohttp),
# et un IWAD (freedoom1.wad). Optionnel : Pillow + ffmpeg pour l'aperçu vidéo.
#   tools/run_host_test.sh chemin/vers/freedoom1.wad [latence_ms]
set -e
HERE=$(cd "$(dirname "$0")/.." && pwd)
WAD=$(readlink -f "$1"); LAT=${2:-40}
B="$HERE/build-host"
"$HERE/tools/build_host.sh" "$B" > /dev/null
mkdir -p "$B/classes" "$B/tools"
javac -nowarn -d "$B/classes" "$HERE"/app/src/main/java/com/canett/busydoom/{DoomEngine,BarImage,Xpm,BarClient,BarInput,Streamer}.java
javac -nowarn -cp "$B/classes" -d "$B/tools" "$HERE/tools/HostRun.java"
python3 "$HERE/tools/mock_bar.py" --port 8099 --password secret --latency "$LAT" > "$B/mock.log" 2>&1 &
MOCK=$!
trap 'kill $MOCK' EXIT
sleep 1.5
rm -rf "$B/work" "$B/frames"
java -Dstdout.encoding=UTF-8 -Djava.awt.headless=true -Dbusydoom.lib="$B/libbusydoom.so" -cp "$B/classes:$B/tools" \
     HostRun "$WAD" "$B/work" http://127.0.0.1:8099 secret "$B/frames"
if python3 -c "import PIL" 2>/dev/null && command -v ffmpeg > /dev/null; then
  python3 "$HERE/tools/preview.py" "$B/frames" "$B/apercu.mp4" "$B/planche.png"
  echo "Aperçu : $B/apercu.mp4"
fi
