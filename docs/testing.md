# TRAISms Testing Strategy & Commands

TRAISms uses a layered, 100% offline-friendly testing stack combining fast JVM/Robolectric unit & Compose UI tests, native Roborazzi visual regression goldens, JaCoCo local code coverage, on-device instrumented Room SQLite tests, Python static/APK security specs, and Maestro E2E flows.

---

## Testing Architecture Overview

| Layer | Framework / Tool | Location | Purpose |
| :--- | :--- | :--- | :--- |
| **Local Unit & Behavior UI** | JUnit 4 + Robolectric `4.16.1` + Compose Test (`ui-test-junit4`) + `kotlinx-coroutines-test` | `app/src/test/java/com/example/` | Business logic, ViewModels, `SmsRepository`, Room DAOs & migrations (`v1→v9`), notifications, `AlarmManager` reminders, Money & Bill Radar, Trips & Parcels Hub, Home-Screen Widget, Automation Rules & Daily Digest, Trash, `.trai` backups, Compose UI flows, and Navigation/Deep-Link verification (`NavigationAndDeepLinksRobolectricTest`) |
| **Visual Regression (Screenshots)** | Roborazzi `1.81.0` (`@GraphicsMode(NATIVE)`) | `app/src/test/java/com/example/VisualRegressionScreenshotTest.kt` | 31 deterministic PNG goldens in `app/src/test/screenshots/` across compact (`360×640`), tall (`411×914`), mid a11y (`384×854` at `1.3×` & `411×914` at `1.5×` font scale), and tablet `NavigationRail` (`610×900`, `900×1000`) viewports in Light, Dark, and AMOLED themes |
| **Code Coverage** | JaCoCo `0.8.12` | `app/build.gradle.kts` (`jacocoTestDebugUnitTestReport`) | Local HTML & XML line/branch coverage reports for all JVM + Robolectric tests |
| **On-Device Instrumented DB** | AndroidX Test (`AndroidJUnit4`) + Room | `app/src/androidTest/java/com/example/RoomDatabaseInstrumentedTest.kt` | Real device SQLite verification for all 11 DAOs, Trash/reminder queries, and `v1→v9` Room migrations |
| **Static, Security & APK Contracts** | Python `unittest` + `aapt2` + `apksigner` | `app/src/test/test_*.py` | Enforces 0 `INTERNET`/`ACCESS_NETWORK_STATE`, 0 `<queries>`, 0 `FLAG_SECURE`, permanent signing certificate SHA-256, ProGuard/serialization contracts, and GitHub Pages metadata integrity |
| **Headless E2E Flows** | Maestro YAML + KVM runner | `.maestro/*.yaml`, `scripts/run-e2e-regression.sh` | End-to-end user journeys on headless Android emulators (`agent_phone`) |

---

## Common Commands

Ensure `JAVA_HOME` (JDK 21), `ANDROID_HOME`, and `gradle` are on `PATH`:

```bash
export JAVA_HOME="/usr/lib/jvm/java-21-openjdk-amd64"
export ANDROID_HOME="$HOME/Android/Sdk"
export ANDROID_SDK_ROOT="$HOME/Android/Sdk"
export PATH="$HOME/.maestro/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$ANDROID_HOME/build-tools/37.0.0:$ANDROID_HOME/cmdline-tools/latest/bin:$HOME/.local/bin:$JAVA_HOME/bin:$PATH"
```

### 1. Run Targeted Unit / Robolectric / Navigation Tests
```bash
gradle :app:testDebugUnitTest --tests "com.example.SmsReminderRobolectricTest" --console=plain
gradle :app:testDebugUnitTest --tests "com.example.NavigationAndDeepLinksRobolectricTest" --console=plain
```

### 2. Run Full Local JVM + Robolectric + Roborazzi Regression Suite
```bash
gradle :app:testDebugUnitTest --console=plain
```

### 3. Generate JaCoCo Local Code Coverage Report
```bash
gradle :app:jacocoTestDebugUnitTestReport --console=plain
```
- HTML report: `app/build/reports/jacoco/jacocoTestDebugUnitTestReport/html/index.html`
- XML report: `app/build/reports/jacoco/jacocoTestDebugUnitTestReport/jacocoTestDebugUnitTestReport.xml`

### 4. Record or Verify Roborazzi Screenshot Goldens
- **Verify all goldens** (runs automatically during `:app:testDebugUnitTest`):
  ```bash
  gradle :app:testDebugUnitTest --tests "com.example.VisualRegressionScreenshotTest" --console=plain
  ```
- **Record/update specific goldens** (always visually inspect newly recorded PNGs under `app/src/test/screenshots/`):
  ```bash
  gradle :app:testDebugUnitTest -Proborazzi.test.record=true -Proborazzi.test.verify=false \
    --tests "com.example.VisualRegressionScreenshotTest.22*" --console=plain
  ```

### 5. Run Python Static, Security & APK Upgrade Spec Suite
```bash
python3 -m unittest discover -s app/src/test -p "test_*.py" -v
```

### 6. Compile or Run On-Device Instrumented Tests (`androidTest`)
- Compile check (no device required):
  ```bash
  gradle :app:compileDebugAndroidTestKotlin --console=plain
  ```
- Execute on a connected device or emulator:
  ```bash
  gradle :app:connectedDebugAndroidTest --console=plain
  ```

### 7. Headless Emulator Maestro E2E Regression Suite (Optional / High-Risk Changes)
```bash
./scripts/run-e2e-regression.sh
```

---

## Test Integrity Rules
- Write tests against **user requirements and `SPEC.md`** rather than mirroring implementation bugs.
- Never weaken, delete, or relax assertions to make failing app code pass; fix the underlying code instead.
- Prefer real in-memory Room databases, Robolectric shadows, and fakes over mocking frameworks.
- Keep all screenshot goldens deterministic (fixed timestamps, explicit locale/timezone, `dynamicColor = false`).
