#!/usr/bin/env bash
# Runs :androidApp:connectedDebugAndroidTest on the API 26 emulator only.
#
# The AVD is the one stored in ~/.android/avd/Medium_Phone_2.avd. Its registered name (what
# `emulator -avd` takes) differs from the directory name, so it is resolved from the *.ini whose
# path= ends in /Medium_Phone_2.avd. API26_AVD=<name> overrides the lookup, e.g. for an AVD created
# with:
#   sdkmanager "system-images;android-26;google_apis;arm64-v8a"
#   avdmanager create avd -n my_cashback_api26 -k "system-images;android-26;google_apis;arm64-v8a" -d medium_phone
#
# The script boots the AVD, waits for sys.boot_completed, asserts that ro.build.version.sdk is 26 on
# that emulator's serial and only then runs the tests with ANDROID_SERIAL set, so other running
# emulators are never used. It exits non-zero if the AVD is not found, does not boot or reports
# another API level. An emulator it started is shut down on exit.
set -euo pipefail

REQUIRED_SDK=26
AVD_DIR_NAME=Medium_Phone_2.avd
AVD_HOME="${ANDROID_AVD_HOME:-$HOME/.android/avd}"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
ADB="$SDK/platform-tools/adb"
EMULATOR="$SDK/emulator/emulator"
BOOT_TIMEOUT_SECONDS="${BOOT_TIMEOUT_SECONDS:-300}"
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"

fail() {
    echo "connected-api26: $*" >&2
    exit 1
}

[[ -x "$ADB" ]] || fail "adb not found at $ADB (set ANDROID_HOME)"
[[ -x "$EMULATOR" ]] || fail "emulator not found at $EMULATOR (set ANDROID_HOME)"

# --- Resolve the AVD name ---
if [[ -n "${API26_AVD:-}" ]]; then
    avd="$API26_AVD"
    [[ -f "$AVD_HOME/$avd.ini" ]] || fail "API26_AVD=$avd: no $AVD_HOME/$avd.ini"
else
    avd=""
    for ini in "$AVD_HOME"/*.ini; do
        [[ -f "$ini" ]] || continue
        path="$(sed -n 's/^path=//p' "$ini" | head -n 1)"
        if [[ "$path" == */"$AVD_DIR_NAME" ]]; then
            avd="$(basename "$ini" .ini)"
            break
        fi
    done
    [[ -n "$avd" ]] || fail "no AVD in $AVD_HOME whose path ends in /$AVD_DIR_NAME (set API26_AVD)"
fi
echo "connected-api26: AVD $avd"

# --- Find the serial of a running emulator with this AVD name, if any ---
serial_of_avd() {
    local serial name
    for serial in $("$ADB" devices | awk '$1 ~ /^emulator-/ && $2 == "device" { print $1 }'); do
        name="$("$ADB" -s "$serial" emu avd name 2>/dev/null | head -n 1 | tr -d '\r')"
        if [[ "$name" == "$avd" ]]; then
            echo "$serial"
            return 0
        fi
    done
    return 1
}

"$ADB" start-server >/dev/null

started_pid=""
cleanup() {
    if [[ -n "$started_pid" ]]; then
        [[ -n "${serial:-}" ]] && "$ADB" -s "$serial" emu kill >/dev/null 2>&1 || true
        kill "$started_pid" >/dev/null 2>&1 || true
    fi
}
trap cleanup EXIT

serial="$(serial_of_avd || true)"
if [[ -z "$serial" ]]; then
    echo "connected-api26: booting $avd"
    "$EMULATOR" -avd "$avd" -no-window -no-audio -no-snapshot-save >/tmp/connected-api26-emulator.log 2>&1 &
    started_pid=$!
    deadline=$((SECONDS + BOOT_TIMEOUT_SECONDS))
    until serial="$(serial_of_avd)"; do
        kill -0 "$started_pid" 2>/dev/null || fail "the emulator exited; see /tmp/connected-api26-emulator.log"
        ((SECONDS < deadline)) || fail "$avd did not come up within ${BOOT_TIMEOUT_SECONDS}s"
        sleep 2
    done
else
    echo "connected-api26: $avd is already running as $serial"
    deadline=$((SECONDS + BOOT_TIMEOUT_SECONDS))
fi

# --- Wait for the boot to complete ---
"$ADB" -s "$serial" wait-for-device
until [[ "$("$ADB" -s "$serial" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == "1" ]]; do
    ((SECONDS < deadline)) || fail "$avd ($serial) did not finish booting within ${BOOT_TIMEOUT_SECONDS}s"
    sleep 2
done

# --- Assert the API level before running anything ---
sdk="$("$ADB" -s "$serial" shell getprop ro.build.version.sdk | tr -d '\r')"
[[ "$sdk" == "$REQUIRED_SDK" ]] || fail "$avd ($serial) reports API $sdk, expected $REQUIRED_SDK; no tests run"
echo "connected-api26: $serial is booted on API $sdk"

# The keyguard would keep the test Activity from resuming.
"$ADB" -s "$serial" shell input keyevent 82 >/dev/null 2>&1 || true

cd "$ROOT"
ANDROID_SERIAL="$serial" ./gradlew :androidApp:connectedDebugAndroidTest "$@"
