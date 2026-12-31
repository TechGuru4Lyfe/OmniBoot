#!/usr/bin/env bash
# Turns a phone maker's full firmware (Samsung tar, Xiaomi/Oppo/vivo OTA zip with payload.bin,
# super.img ...) into one image that OmniBoot can add. Runs on Linux; uses MysticGSI.
#   tools/rom2gsi.sh <firmware file or URL> [name] [type]
# type: hyperos, oneui, coloros, ... (left out: detected)
set -euo pipefail
[ $# -ge 1 ] || { sed -n '2,5p' "$0" | cut -c3-; exit 2; }
fw=$1; name=${2:-myrom}; type=${3:-auto}
[[ $name =~ ^[A-Za-z0-9_]+$ ]] || { echo "name: letters, digits and _ only" >&2; exit 2; }
[[ $fw == http*://* ]] || fw=$(realpath -e -- "$fw")
work=${OMNIBOOT_WORK:-$HOME/omniboot-roms}
mkdir -p "$work"; cd "$work"
free=$(df -Pk . | awk 'NR==2 {print int($4/1048576)}')
[ "$free" -ge 50 ] || echo "Warning: only ${free} GB free here; 50 GB is a safe amount." >&2
[ -d mysticgsi ] || git clone --depth 1 https://github.com/MysticGSI/mysticgsi
cd mysticgsi
[ -x .venv/bin/python ] || ./setup_host.py
touch .omniboot-start
.venv/bin/python cli.py build "$name" "$fw" --type "$type"
img=$(find . -path ./.venv -prune -o -type f -name '*MysticGSI*.img' -newer .omniboot-start -printf '%s %p\n' | sort -rn | head -1 | cut -d' ' -f2-)
[ -n "$img" ] || { echo "MysticGSI finished without an image." >&2; exit 1; }
out="$work/$(basename "${img%.img}").img.gz"
echo "Packing..."
gzip -1 -c "$img" > "$out"
echo "Ready: $out"
echo "Send it to the phone:  adb push \"$out\" /sdcard/Download/"
echo "Then in OmniBoot:      My ROMs > Add a file"
