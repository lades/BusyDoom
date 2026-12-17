#!/usr/bin/env bash
# Compile le firmware officiel de la BUSY Bar avec Doom dedans, puis en fait un paquet de
# mise à jour (.tgz) à envoyer à la barre par USB.
#
#   firmware/build.sh [version du firmware officiel]          (par défaut 1.6.2)
#
# Variables utiles :
#   INTERCOM_VERSION  la valeur « intercom_version » de votre barre, si elle n'est pas le
#                     hash de la version compilée (voir firmware/README.md)
#   STOCK=1           compile aussi le même firmware sans Doom (le paquet de retour)
#   WORK, OUT         dossiers de travail et de sortie (firmware/.build, firmware/dist)
#   FW_DIR            un clone de busybar-firmware déjà prêt, à utiliser tel quel
#   JOBS              compilations en parallèle (par défaut : nombre de processeurs)
#
# Il faut : git, curl, Python 3.11 ou 3.12 (fbt refuse 3.13), pngquant.
# Le compilateur ARM (xPack GCC 12.3.1) est téléchargé dans WORK au premier passage.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
FW_TAG=${1:-${FW_TAG:-1.6.2}}
WORK=${WORK:-$here/.build}
OUT=${OUT:-$here/dist}
FW_DIR=${FW_DIR:-$WORK/busybar-firmware-$FW_TAG}
INTERCOM_VERSION=${INTERCOM_VERSION:-}
JOBS=${JOBS:-$(getconf _NPROCESSORS_ONLN 2>/dev/null || echo 2)}
XPACK=12.3.1-1.2

say() { printf '\n== %s\n' "$*"; }
die() { printf 'Erreur : %s\n' "$*" >&2; exit 1; }
for tool in git curl pngquant; do
  command -v "$tool" >/dev/null || die "il manque $tool"
done
mkdir -p "$WORK" "$OUT"

# --- Python pour fbt ---------------------------------------------------------------
PYTHON=${PYTHON:-}
if [ -z "$PYTHON" ]; then
  for p in python3.11 python3.12 python3; do
    if command -v "$p" >/dev/null && "$p" -c 'import sys; sys.exit(not ((3, 11) <= sys.version_info[:2] < (3, 13)))'; then
      PYTHON=$p; break
    fi
  done
fi
[ -n "$PYTHON" ] || die "il faut Python 3.11 ou 3.12 (fbt ne marche pas avec 3.13)"
if [ ! -x "$WORK/venv/bin/python" ]; then
  say "Environnement Python ($($PYTHON --version))"
  "$PYTHON" -m venv "$WORK/venv"
  "$WORK/venv/bin/pip" install -q --upgrade pip
  "$WORK/venv/bin/pip" install -q -r "$here/requirements.txt"
fi

# --- Compilateur ARM ---------------------------------------------------------------
if [ -z "${ARM_GCC_DIR:-}" ]; then
  case "$(uname -s)-$(uname -m)" in
    Linux-x86_64) plat=linux-x64 ;;
    Linux-aarch64) plat=linux-arm64 ;;
    Darwin-arm64) plat=darwin-arm64 ;;
    Darwin-x86_64) plat=darwin-x64 ;;
    *) die "système non prévu : donnez le dossier bin d'un arm-none-eabi-gcc 12 dans ARM_GCC_DIR" ;;
  esac
  ARM_GCC_DIR=$WORK/xpack-arm-none-eabi-gcc-$XPACK/bin
  if [ ! -x "$ARM_GCC_DIR/arm-none-eabi-gcc" ]; then
    say "Compilateur ARM (xPack GCC $XPACK)"
    curl -fsSL "https://github.com/xpack-dev-tools/arm-none-eabi-gcc-xpack/releases/download/v$XPACK/xpack-arm-none-eabi-gcc-$XPACK-$plat.tar.gz" \
      | tar xz -C "$WORK"
  fi
fi

# --- Sources du firmware officiel ---------------------------------------------------
if [ ! -d "$FW_DIR/.git" ]; then
  say "Firmware officiel $FW_TAG"
  git clone -q --depth 1 --branch "$FW_TAG" https://github.com/busy-app/busybar-firmware.git "$FW_DIR"
  # Ce qu'il faut pour le processeur principal (STM32U5) ; pas les SDK du co-processeur
  # Wi-Fi ni Matter, qui ne sont pas recompilés : le paquet ne les touche pas.
  skip=" documentation/doxygen/doxygen-awesome-css lib/matter_ext lib/matter_zap lib/simplicity_sdk lib/wiseconnect "
  mods=()
  while read -r _ path; do
    case "$skip" in *" $path "*) ;; *) mods+=("$path") ;; esac
  done < <(git -C "$FW_DIR" config -f .gitmodules --get-regexp '\.path$')
  git -C "$FW_DIR" submodule update -q --init --depth 1 --jobs 4 "${mods[@]}"
  for layer in fbt_layers/core_libs fbt_layers/freertos; do
    git -C "$FW_DIR/$layer" submodule update -q --init --recursive --depth 1
  done
fi
commit=$(git -C "$FW_DIR" rev-parse --short=8 HEAD)
INTERCOM=${INTERCOM_VERSION:-$commit}

# --- Moteur et appli Doom -----------------------------------------------------------
say "Moteur Doom"
"$WORK/venv/bin/python" "$here/engine/prepare_engine.py" >/dev/null
rm -rf "$FW_DIR/applications_user/busydoom"
mkdir -p "$FW_DIR/applications_user/busydoom"
cp -R "$here/app/." "$FW_DIR/applications_user/busydoom/"

fbt() {
  ( cd "$FW_DIR" && PATH="$ARM_GCC_DIR:$WORK/venv/bin:$PATH" FBT_NOENV=1 FBT_NO_SYNC=1 \
      ./fbt -j "$JOBS" TARGET_HW=22 DEBUG=0 COMPACT=1 "$@" firmware_dfu updater_bin )
}

bundle() {  # bundle <nom du .tgz>
  local build=$FW_DIR/fbt_layers/fbtng/build
  ( cd "$FW_DIR" && "$WORK/venv/bin/python" scripts/update_bundle.py --target 22 \
      --output-tgz "$OUT/$1" \
      --stage "$build/f22-updater-C/updater.bin" \
      --dfu "$build/f22-firmware-C/firmware.dfu" \
      --version-json "$build/f22-firmware-C/version/version.json" \
      --security-flags 3 ) >/dev/null
}

describe() {  # describe <nom du .tgz> <avec Doom : true|false>
  local f=$OUT/$1 sum
  sum=$( (sha256sum "$f" 2>/dev/null || shasum -a 256 "$f") | cut -d' ' -f1)
  cat > "$f.json" <<EOF
{
  "file": "$1",
  "doom": $2,
  "firmware_tag": "$FW_TAG",
  "firmware_commit": "$commit",
  "intercom_version": "$INTERCOM",
  "sha256": "$sum"
}
EOF
}

intercom_args=()
[ -n "$INTERCOM_VERSION" ] && intercom_args=("INTERCOM_FORCE_VERSION=$INTERCOM_VERSION")

say "Firmware $FW_TAG + Doom (intercom : $INTERCOM)"
fbt FIRMWARE_ORIGIN=BusyDoom ${intercom_args[@]+"${intercom_args[@]}"} --extra-int-apps=busydoom
name=busydoom-firmware-$FW_TAG.tgz
bundle "$name"
describe "$name" true
elf=$FW_DIR/fbt_layers/fbtng/build/f22-firmware-C/firmware.elf
"$ARM_GCC_DIR/arm-none-eabi-nm" "$elf" | grep -c " busydoom_app$" >/dev/null || die "l'appli Doom n'est pas dans le firmware"
"$ARM_GCC_DIR/arm-none-eabi-size" -A "$elf" | awk '$1==".data"||$1==".bss"||$1=="._user_heap_stack"||$1==".heap"{printf "   %-18s %8.0f Ko\n", $1, $2/1024}'

if [ "${STOCK:-0}" = 1 ]; then
  say "Le même firmware, sans Doom (paquet de retour)"
  rm -rf "$FW_DIR/applications_user/busydoom"
  fbt ${intercom_args[@]+"${intercom_args[@]}"}
  bundle "retour-firmware-$FW_TAG.tgz"
  describe "retour-firmware-$FW_TAG.tgz" false
fi

say "Prêt"
ls -l "$OUT"
