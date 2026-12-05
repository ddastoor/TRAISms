#!/usr/bin/env bash
set -euo pipefail

# Complete headless KVM E2E regression suite for TRAISms.
# Usage:
#   ./scripts/run-e2e-regression.sh [path/to/app.apk]

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
cd "$REPO_ROOT"

export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-amd64}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-$ANDROID_HOME}"
export PATH="$HOME/.maestro/bin:$HOME/.local/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$ANDROID_HOME/build-tools/37.0.0:$ANDROID_HOME/cmdline-tools/latest/bin:$JAVA_HOME/bin:$PATH"
export MAESTRO_CLI_NO_ANALYTICS=1
export MAESTRO_CLI_ANALYSIS_NOTIFICATION_DISABLED=true

APK_PATH="${1:-$REPO_ROOT/app/build/outputs/apk/release/app-release.apk}"

if [[ "${ANDROID_E2E_INSIDE_RUNNER:-0}" != "1" ]]; then
  if [[ ! -f "$APK_PATH" ]]; then
    echo "==> Signed release APK not found at $APK_PATH; building :app:assembleRelease first..."
    if [[ -x "$REPO_ROOT/gradlew" ]]; then
      "$REPO_ROOT/gradlew" :app:assembleRelease --console=plain
    else
      gradle :app:assembleRelease --console=plain
    fi
  fi
  # Release Gradle daemon memory before booting the KVM emulator
  command -v gradle >/dev/null 2>&1 && gradle --stop >/dev/null 2>&1 || true
  exec "$SCRIPT_DIR/android-headless-runner.sh" -- "$0" "$APK_PATH"
fi

if [[ -z "${ANDROID_SERIAL:-}" ]]; then
  ANDROID_SERIAL="$(adb devices | awk 'NR>1 && $1 ~ /^emulator-/ && $2 == "device" { print $1; exit }')"
fi
if [[ -z "${ANDROID_SERIAL:-}" ]]; then
  echo "ERROR: ANDROID_SERIAL is not set and no booted emulator device was found." >&2
  exit 1
fi
if [[ ! -f "$APK_PATH" ]]; then
  echo "ERROR: APK does not exist at $APK_PATH" >&2
  exit 1
fi

REPORT_DIR="$REPO_ROOT/build/reports/maestro"
mkdir -p "$REPORT_DIR"

echo "==> Preparing clean app state & installing APK ($APK_PATH) onto $ANDROID_SERIAL..."
adb -s "$ANDROID_SERIAL" shell pm clear com.traisms.app >/dev/null 2>&1 || true
adb -s "$ANDROID_SERIAL" install -r -g "$APK_PATH"

echo "==> Granting SMS Role & Restricted Settings AppOps on $ANDROID_SERIAL..."
adb -s "$ANDROID_SERIAL" shell appops set com.traisms.app ACCESS_RESTRICTED_SETTINGS allow || true
adb -s "$ANDROID_SERIAL" shell cmd role add-role-holder --user 0 android.app.role.SMS com.traisms.app
ROLE_HOLDERS="$(adb -s "$ANDROID_SERIAL" shell cmd role get-role-holders android.app.role.SMS | tr -d '\r')"
echo "    ROLE_SMS holders: $ROLE_HOLDERS"
if [[ "$ROLE_HOLDERS" != *"com.traisms.app"* ]]; then
  echo "ERROR: com.traisms.app is not active ROLE_SMS holder!" >&2
  exit 1
fi

adb -s "$ANDROID_SERIAL" logcat -c

echo "==> Warming initial app session so initialSyncCompleted=true..."
if ! adb -s "$ANDROID_SERIAL" shell am start -W -n com.traisms.app/com.example.MainActivity; then
  echo "ERROR: am start failed! Crash log:" >&2
  adb -s "$ANDROID_SERIAL" logcat -d -b crash >&2 || true
  exit 1
fi
sleep 4

echo "==> Injecting 6 real 3GPP GSM SMS-DELIVER PDUs via trai_message_simulator.py..."
for scenario in \
  trai_underscore_t \
  trai_underscore_s \
  trai_underscore_p \
  trai_underscore_g \
  trai_p_with_otp \
  unsaved_phone_plain
do
  python3 "$REPO_ROOT/tools/trai_message_simulator.py" \
    --send-adb \
    --serial "$ANDROID_SERIAL" \
    --scenario "$scenario"
  sleep 2
done
sleep 3

echo "==> Verifying OS notifications via dumpsys notification..."
FOUND_NOTIF=0
NOTIF_DUMP=""
for _ in $(seq 1 5); do
  NOTIF_DUMP="$(adb -s "$ANDROID_SERIAL" shell dumpsys notification --noredact | tr -d '\r')"
  if grep -q "pkg=com.traisms.app" <<<"$NOTIF_DUMP"; then
    FOUND_NOTIF=1
    break
  fi
  sleep 1
done
if [[ "$FOUND_NOTIF" -ne 1 ]]; then
  echo "ERROR: Expected live OS notification for com.traisms.app after incoming SMS PDUs, but none found in dumpsys notification!" >&2
  grep -E "NotificationRecord|pkg=" <<<"$NOTIF_DUMP" | head -n 30 >&2 || true
  exit 1
fi
echo "    OS notification confirmed for com.traisms.app."

echo "==> Refreshing app foreground & capturing live inbox screenshot..."
adb -s "$ANDROID_SERIAL" shell am start -W -n com.traisms.app/com.example.MainActivity || true
sleep 2
adb -s "$ANDROID_SERIAL" exec-out screencap -p > "$REPORT_DIR/live_emulator_inbox.png"

echo "==> Running Maestro E2E UI regression flows..."
maestro --device "$ANDROID_SERIAL" test \
  --format=JUNIT \
  --output="$REPORT_DIR/junit.xml" \
  --no-ansi \
  "$REPO_ROOT/.maestro/"

echo "==> Testing OS ACTION_SEND text/plain Share Target integration..."
adb -s "$ANDROID_SERIAL" shell am start -W \
  -a android.intent.action.SEND \
  -t text/plain \
  --es android.intent.extra.TEXT "'Shared offline note from Android OS'" \
  -n com.traisms.app/com.example.MainActivity
sleep 2
adb -s "$ANDROID_SERIAL" exec-out screencap -p > "$REPORT_DIR/live_emulator_share_target.png"
adb -s "$ANDROID_SERIAL" shell uiautomator dump /data/local/tmp/traisms_share_dump.xml
SHARE_XML="$(adb -s "$ANDROID_SERIAL" shell cat /data/local/tmp/traisms_share_dump.xml | tr -d '\r')"
adb -s "$ANDROID_SERIAL" shell rm -f /data/local/tmp/traisms_share_dump.xml >/dev/null 2>&1 || true
if ! grep -q "Shared offline note from Android OS" <<<"$SHARE_XML"; then
  echo "ERROR: Share Target UI did not populate Shared offline note from Android OS!" >&2
  exit 1
fi
echo "    Live ACTION_SEND Share Target verified cleanly."

echo "==> Checking adb logcat crash buffer (zero-crash gate)..."
CRASH_LOG="$(adb -s "$ANDROID_SERIAL" logcat -d -b crash | grep -vE '^-+ beginning of crash' | sed '/^[[:space:]]*$/d' || true)"
if [[ -n "$CRASH_LOG" ]]; then
  echo "ERROR: Crash detected in adb logcat -b crash:" >&2
  echo "$CRASH_LOG" >&2
  exit 1
fi

echo "==> Headless E2E regression suite PASSED cleanly on $ANDROID_SERIAL!"
