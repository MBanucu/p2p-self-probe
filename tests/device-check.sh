#!/bin/sh
# Run the installed probe with the transcript pane's checks and print the
# evidence. It never installs, grants a permission or changes a device setting;
# it starts the app, whose probe creates and removes its own P2P group.
#
#   tests/device-check.sh [serial] [extra am start arguments...]
#
# Extra arguments go to `am start`; for example, pass the real p2p0 MAC:
#   tests/device-check.sh "$serial" --es address d2:05:65:2e:5e:38
set -eu

pkg=org.phonelink.p2pprobe
adb=${ADB:-adb}

if [ "$#" -gt 0 ] && [ "${1#-}" = "$1" ]; then
    adb="$adb -s $1"
    shift
fi

out=${TMPDIR:-/tmp}/p2p-self-probe-device
mkdir -p "$out"

$adb logcat -c
$adb shell am force-stop "$pkg"
$adb shell am start -W -n "$pkg/.MainActivity" --ez check true "$@"

# Discovery is 8 s plus settle/connect waits; give a slow device 120 s.
i=0
while [ "$i" -lt 120 ]; do
    if $adb logcat -d -s P2PSelfTest:I | grep -q 'CHECK RESULT'; then
        break
    fi
    sleep 1
    i=$((i + 1))
done

$adb logcat -d -s P2PSelfTest:I >"$out/logcat.txt"
if ! grep -q 'CHECK RESULT' "$out/logcat.txt"; then
    echo "device-check: no CHECK RESULT after ${i}s; see $out/logcat.txt" >&2
    exit 1
fi

grep 'CHECK ' "$out/logcat.txt"
$adb pull "/sdcard/Android/data/$pkg/files/result.txt" "$out/result.txt" \
    >/dev/null 2>&1 || true
$adb pull "/sdcard/Android/data/$pkg/files/checks.txt" "$out/checks.txt" \
    >/dev/null 2>&1 || true
printf 'device-check: evidence in %s\n' "$out"
