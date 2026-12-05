#!/usr/bin/env bash
set -euo pipefail

# Unattended headless Android emulator runner for TRAISms AI/CI workflows.
# Usage:
#   ./scripts/android-headless-runner.sh [--avd <name> | --atd | --compact] -- <command...>

export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-amd64}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-$ANDROID_HOME}"
export PATH="$HOME/.maestro/bin:$HOME/.local/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$ANDROID_HOME/build-tools/37.0.0:$ANDROID_HOME/cmdline-tools/latest/bin:$JAVA_HOME/bin:$PATH"
export MAESTRO_CLI_NO_ANALYTICS=1
export MAESTRO_CLI_ANALYSIS_NOTIFICATION_DISABLED=true

AVD="agent_phone"
while [[ $# -gt 0 ]]; do
  case "$1" in
    --avd)
      AVD="${2:?Missing AVD name after --avd}"
      shift 2
      ;;
    --atd)
      AVD="agent_atd_phone"
      shift
      ;;
    --compact)
      AVD="agent_small_phone"
      shift
      ;;
    --)
      shift
      break
      ;;
    -h|--help)
      echo "Usage: android-headless-runner.sh [--avd <name> | --atd | --compact] -- <command...>"
      exit 0
      ;;
    *)
      break
      ;;
  esac
done

if [[ $# -eq 0 ]]; then
  echo "ERROR: Missing command to run. Usage: android-headless-runner.sh [--avd <name> | --atd | --compact] -- <command...>" >&2
  exit 2
fi

STARTED_EMULATOR=0
EMU_PID=""
SERIAL=""

cleanup() {
  local exit_code=$?
  if [[ "$STARTED_EMULATOR" -eq 1 ]]; then
    if [[ -n "$SERIAL" ]]; then
      adb -s "$SERIAL" emu kill >/dev/null 2>&1 || true
    fi
    if [[ -n "$EMU_PID" ]] && kill -0 "$EMU_PID" >/dev/null 2>&1; then
      for _ in $(seq 1 10); do
        if ! kill -0 "$EMU_PID" >/dev/null 2>&1; then
          break
        fi
        sleep 1
      done
      if kill -0 "$EMU_PID" >/dev/null 2>&1; then
        kill "$EMU_PID" >/dev/null 2>&1 || true
      fi
    fi
  fi
  exit "$exit_code"
}
trap cleanup EXIT INT TERM

EXISTING_SERIAL="$(adb devices | awk 'NR>1 && $1 ~ /^emulator-/ && $2 == "device" { print $1; exit }')"
if [[ -n "$EXISTING_SERIAL" ]]; then
  SERIAL="$EXISTING_SERIAL"
  echo "==> Reusing running emulator: $SERIAL"
else
  MEM_AVAIL_MIB="$(awk '/^MemAvailable:/ { printf "%d", $2 / 1024 }' /proc/meminfo 2>/dev/null || echo 0)"
  if [[ "$MEM_AVAIL_MIB" -lt 5000 ]]; then
    echo "==> Available RAM is ${MEM_AVAIL_MIB} MiB (< 5000 MiB); stopping idle Gradle daemons..."
    if [[ -x ./gradlew ]]; then
      ./gradlew --stop >/dev/null 2>&1 || true
    fi
    command -v gradle >/dev/null 2>&1 && gradle --stop >/dev/null 2>&1 || true
    pkill -f 'org.gradle.launcher.daemon.bootstrap.GradleDaemon' >/dev/null 2>&1 || true
    sleep 2
  fi

  LOG_FILE="/tmp/emulator-${AVD}.log"
  echo "==> Starting headless emulator '$AVD' (log: $LOG_FILE)..."
  emulator -avd "$AVD" \
    -no-window \
    -no-audio \
    -no-boot-anim \
    -no-snapshot-save \
    -gpu swiftshader_indirect \
    -memory 2048 \
    >"$LOG_FILE" 2>&1 &
  EMU_PID=$!
  STARTED_EMULATOR=1

  DEADLINE=$((SECONDS + 150))
  while [[ $SECONDS -lt $DEADLINE ]]; do
    if ! kill -0 "$EMU_PID" >/dev/null 2>&1; then
      echo "ERROR: Emulator process exited prematurely. Last log lines:" >&2
      tail -n 40 "$LOG_FILE" >&2 || true
      exit 1
    fi

    if [[ -z "$SERIAL" ]]; then
      SERIAL="$(adb devices | awk 'NR>1 && $1 ~ /^emulator-/ && $2 == "device" { print $1; exit }')"
    fi

    if [[ -n "$SERIAL" ]]; then
      BOOT_COMPLETED="$(adb -s "$SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r\n' || true)"
      if [[ "$BOOT_COMPLETED" == "1" ]] && adb -s "$SERIAL" shell settings list system >/dev/null 2>&1; then
        break
      fi
    fi
    sleep 2
  done

  if [[ -z "$SERIAL" ]]; then
    echo "ERROR: Timed out waiting for emulator ADB serial ($AVD)." >&2
    tail -n 40 "$LOG_FILE" >&2 || true
    exit 1
  fi

  BOOT_COMPLETED="$(adb -s "$SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r\n' || true)"
  if [[ "$BOOT_COMPLETED" != "1" ]]; then
    echo "ERROR: Timed out waiting for sys.boot_completed=1 on $SERIAL." >&2
    tail -n 40 "$LOG_FILE" >&2 || true
    exit 1
  fi
fi

adb -s "$SERIAL" shell wm dismiss-keyguard >/dev/null 2>&1 || true
adb -s "$SERIAL" shell settings put global window_animation_scale 0 >/dev/null 2>&1 || true
adb -s "$SERIAL" shell settings put global transition_animation_scale 0 >/dev/null 2>&1 || true
adb -s "$SERIAL" shell settings put global animator_duration_scale 0 >/dev/null 2>&1 || true
adb -s "$SERIAL" shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true

if adb -s "$SERIAL" shell dumpsys window windows 2>/dev/null | grep -qiE "Application Not Responding|isn't responding|keeps stopping"; then
  adb -s "$SERIAL" shell input keyevent KEYCODE_ENTER >/dev/null 2>&1 || true
  adb -s "$SERIAL" shell input keyevent KEYCODE_BACK >/dev/null 2>&1 || true
fi

export ANDROID_SERIAL="$SERIAL"
export ANDROID_E2E_INSIDE_RUNNER=1

echo "==> Running command on $SERIAL ($AVD)..."
"$@"
