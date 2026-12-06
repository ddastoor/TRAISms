#!/usr/bin/env bash
set -euo pipefail

# Unattended parallel-capable headless Android emulator runner for TRAISms AI/CI workflows.
# Supports concurrent isolated KVM instances across separate projects (ports 5554, 5556, ...)
# using -read-only snapshot overlays, per-slot flock locking, and host RAM guardrails.
#
# Usage:
#   ./scripts/android-headless-runner.sh [--avd <name> | --atd | --compact] [--max-slots <N>] -- <command...>

export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-amd64}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-$ANDROID_HOME}"
export PATH="$HOME/.maestro/bin:$HOME/.local/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$ANDROID_HOME/build-tools/37.0.0:$ANDROID_HOME/cmdline-tools/latest/bin:$JAVA_HOME/bin:$PATH"
export MAESTRO_CLI_NO_ANALYTICS=1
export MAESTRO_CLI_ANALYSIS_NOTIFICATION_DISABLED=true

AVD="agent_phone"
MAX_SLOTS="${ANDROID_HEADLESS_MAX_SLOTS:-2}"
MIN_RAM_EXTRA_SLOT_MIB="${ANDROID_HEADLESS_MIN_RAM_MIB:-3200}"
LOCK_TIMEOUT_SEC="${ANDROID_HEADLESS_LOCK_TIMEOUT_SEC:-600}"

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
    --max-slots)
      MAX_SLOTS="${2:?Missing slot count after --max-slots}"
      shift 2
      ;;
    --)
      shift
      break
      ;;
    -h|--help)
      echo "Usage: android-headless-runner.sh [--avd <name> | --atd | --compact] [--max-slots <N>] -- <command...>"
      exit 0
      ;;
    *)
      break
      ;;
  esac
done

if [[ $# -eq 0 ]]; then
  echo "ERROR: Missing command to run. Usage: android-headless-runner.sh [--avd <name> | --atd | --compact] [--max-slots <N>] -- <command...>" >&2
  exit 2
fi

if ! [[ "$MAX_SLOTS" =~ ^[1-4]$ ]]; then
  echo "ERROR: --max-slots must be between 1 and 4 (got: $MAX_SLOTS)" >&2
  exit 2
fi

# Ensure ADB server is up BEFORE acquiring flock so the adb daemon never inherits lock FD 9.
adb start-server >/dev/null 2>&1 || true

STARTED_EMULATOR=0
EMU_PID=""
SERIAL=""
SLOT_PORT=""
LOCK_FILE=""
BOOT_AVD="$AVD"

get_mem_avail_mib() {
  awk '/^MemAvailable:/ { printf "%d", $2 / 1024 }' /proc/meminfo 2>/dev/null || echo 0
}

is_port_occupied() {
  local port="$1"
  if adb devices 2>/dev/null | awk 'NR>1 { print $1 }' | grep -qx "emulator-${port}"; then
    return 0
  fi
  if command -v ss >/dev/null 2>&1; then
    if ss -ltn 2>/dev/null | awk '{ print $4 }' | grep -qE "(^|:)${port}$"; then
      return 0
    fi
  fi
  return 1
}

count_active_emulators() {
  adb devices 2>/dev/null | awk 'NR>1 && $1 ~ /^emulator-/ { c++ } END { print c + 0 }'
}

is_avd_rw_locked() {
  local avd="$1"
  local line
  while IFS= read -r line; do
    [[ -z "$line" ]] && continue
    if [[ "$line" == *"-avd ${avd} "* || "$line" == *"-avd ${avd}" || "$line" == *"-avd=${avd} "* || "$line" == *"-avd=${avd}" ]]; then
      if [[ "$line" != *"-read-only"* ]]; then
        return 0
      fi
    fi
  done < <(pgrep -af 'qemu-system' 2>/dev/null || true)
  return 1
}

# Build candidate even console ports: 5554, 5556, 5558, 5560
CANDIDATE_PORTS=()
for ((i = 0; i < MAX_SLOTS; i++)); do
  CANDIDATE_PORTS+=($((5554 + i * 2)))
done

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
        sleep 2
      fi
      if kill -0 "$EMU_PID" >/dev/null 2>&1; then
        kill -9 "$EMU_PID" >/dev/null 2>&1 || true
      fi
    fi
    if [[ -n "$SERIAL" ]]; then
      for _ in $(seq 1 8); do
        if ! adb devices 2>/dev/null | awk 'NR>1 { print $1 }' | grep -qx "$SERIAL"; then
          break
        fi
        sleep 1
      done
    fi
  fi
  exit "$exit_code"
}
trap cleanup EXIT INT TERM

# Acquire an isolated emulator slot (5554, 5556, ...) via non-blocking flock + RAM guardrail.
ACQUIRE_DEADLINE=$((SECONDS + LOCK_TIMEOUT_SEC))
LAST_WAIT_LOG=-100
while [[ $SECONDS -lt $ACQUIRE_DEADLINE ]]; do
  ACTIVE_COUNT="$(count_active_emulators)"
  MEM_AVAIL_MIB="$(get_mem_avail_mib)"

  BOOT_AVD="$AVD"
  if is_avd_rw_locked "$AVD"; then
    if [[ -f "$HOME/.android/avd/${AVD}_2.ini" ]] && ! is_avd_rw_locked "${AVD}_2"; then
      BOOT_AVD="${AVD}_2"
    else
      if (( SECONDS - LAST_WAIT_LOG >= 15 )); then
        echo "==> Waiting for non-read-only emulator instance of '$AVD' to finish..."
        LAST_WAIT_LOG=$SECONDS
      fi
      sleep 3
      continue
    fi
  fi

  for port in "${CANDIDATE_PORTS[@]}"; do
    if is_port_occupied "$port"; then
      continue
    fi

    if [[ "$ACTIVE_COUNT" -ge 1 && "$MEM_AVAIL_MIB" -lt "$MIN_RAM_EXTRA_SLOT_MIB" ]]; then
      continue
    fi

    candidate_lock="/tmp/android-headless-runner-slot-${port}.lock"
    exec 9>"$candidate_lock"
    if command -v flock >/dev/null 2>&1; then
      if flock -n 9; then
        if ! is_port_occupied "$port"; then
          SLOT_PORT="$port"
          LOCK_FILE="$candidate_lock"
          break
        fi
      fi
      exec 9>&-
    else
      SLOT_PORT="$port"
      LOCK_FILE="$candidate_lock"
      break
    fi
  done

  if [[ -n "$SLOT_PORT" ]]; then
    break
  fi

  if (( SECONDS - LAST_WAIT_LOG >= 15 )); then
    echo "==> Waiting for free emulator slot (active=$ACTIVE_COUNT, max_slots=$MAX_SLOTS, free_ram=${MEM_AVAIL_MIB} MiB)..."
    LAST_WAIT_LOG=$SECONDS
  fi
  sleep 3
done

if [[ -z "$SLOT_PORT" ]]; then
  echo "ERROR: Timed out after ${LOCK_TIMEOUT_SEC}s waiting for a free headless emulator slot." >&2
  exit 1
fi

SERIAL="emulator-${SLOT_PORT}"
echo "==> Acquired isolated emulator slot: $SERIAL ($LOCK_FILE)"

# Free ONLY this project's idle Gradle daemon if host RAM is tight (never pkill another project's build).
MEM_AVAIL_MIB="$(get_mem_avail_mib)"
if [[ "$MEM_AVAIL_MIB" -lt 4500 && -x ./gradlew ]]; then
  echo "==> Available RAM is ${MEM_AVAIL_MIB} MiB (< 4500 MiB); stopping local Gradle daemon..."
  ./gradlew --stop 9>&- >/dev/null 2>&1 || true
  sleep 1
fi

LOG_FILE="/tmp/emulator-${BOOT_AVD}-${SLOT_PORT}.log"
echo "==> Starting headless emulator '$BOOT_AVD' on $SERIAL (-read-only, log: $LOG_FILE)..."
emulator -avd "$BOOT_AVD" \
  -port "$SLOT_PORT" \
  -read-only \
  -no-window \
  -no-audio \
  -no-boot-anim \
  -no-snapshot-save \
  -gpu swiftshader_indirect \
  -memory 2048 \
  9>&- >"$LOG_FILE" 2>&1 &
EMU_PID=$!
STARTED_EMULATOR=1

# Wait up to 150s specifically for OUR slot's ADB serial & full Android boot.
DEADLINE=$((SECONDS + 150))
BOOTED=0
while [[ $SECONDS -lt $DEADLINE ]]; do
  if ! kill -0 "$EMU_PID" >/dev/null 2>&1; then
    echo "ERROR: Emulator process on $SERIAL exited prematurely. Last log lines:" >&2
    tail -n 40 "$LOG_FILE" >&2 || true
    exit 1
  fi

  STATE="$(adb -s "$SERIAL" get-state 2>/dev/null | tr -d '\r\n' || true)"
  if [[ "$STATE" == "device" ]]; then
    BOOT_COMPLETED="$(adb -s "$SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r\n' || true)"
    if [[ "$BOOT_COMPLETED" == "1" ]] && adb -s "$SERIAL" shell settings list system >/dev/null 2>&1; then
      BOOTED=1
      break
    fi
  fi
  sleep 2
done

if [[ "$BOOTED" -ne 1 ]]; then
  echo "ERROR: Timed out waiting for $SERIAL ($BOOT_AVD) to finish booting." >&2
  tail -n 40 "$LOG_FILE" >&2 || true
  exit 1
fi

# Configure deterministic zero-flake UI state on THIS emulator only.
adb -s "$SERIAL" shell wm dismiss-keyguard >/dev/null 2>&1 || true
adb -s "$SERIAL" shell settings put global window_animation_scale 0 >/dev/null 2>&1 || true
adb -s "$SERIAL" shell settings put global transition_animation_scale 0 >/dev/null 2>&1 || true
adb -s "$SERIAL" shell settings put global animator_duration_scale 0 >/dev/null 2>&1 || true
adb -s "$SERIAL" shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true

# Clear any lingering ANR/crash system dialog if present.
if adb -s "$SERIAL" shell dumpsys window windows 2>/dev/null | grep -qiE "Application Not Responding|isn't responding|keeps stopping"; then
  adb -s "$SERIAL" shell input keyevent KEYCODE_ENTER >/dev/null 2>&1 || true
  adb -s "$SERIAL" shell input keyevent KEYCODE_BACK >/dev/null 2>&1 || true
fi

export ANDROID_SERIAL="$SERIAL"
export ANDROID_E2E_INSIDE_RUNNER=1

echo "==> Running command on $SERIAL ($BOOT_AVD)..."
# Close lock FD 9 in child process so any background helper spawned by "$@" cannot leak our slot lock.
"$@" 9>&-
