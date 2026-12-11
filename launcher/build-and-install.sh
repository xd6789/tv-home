#!/usr/bin/env bash
# Build the launcher with Gradle, including LibVLC. Requires JDK 17, Gradle 8.13 and Android SDK 36.
# --build (default): build only. --install: optional install, without changing factory Home.
set -euo pipefail
cd "$(dirname "$0")"
gradle --no-daemon assembleDebug
shopt -s nullglob
apks=(build/outputs/apk/debug/*.apk)
if [ "${#apks[@]}" -ne 1 ]; then echo "Expected exactly one debug APK" >&2; exit 1; fi
cp "${apks[0]}" build/tvhome.apk
echo "built build/tvhome.apk ($(wc -c < build/tvhome.apk) bytes)"
[ "${1:-}" = "--install" ] || exit 0
PY=../tools/venv/bin/python
"$PY" -I ../tools/tv.py --push-b64 build/tvhome.apk /data/local/tmp/tvhome.apk
printf '%s\n' \
  "pm install -r /data/local/tmp/tvhome.apk" \
  "rm -f /data/local/tmp/tvhome.apk" \
  "am start -n com.mihir.tvhome/.MainActivity" \
  | "$PY" -I ../tools/tv.py --batch
echo "Installed and launched. The factory Home remains enabled and unchanged."
