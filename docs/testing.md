# TRAISms Testing Strategy & Commands

TRAISms uses a layered, 100% offline-friendly testing and static-analysis stack combining fast JVM/Robolectric unit, Flow (Turbine), WorkManager, and Compose UI tests, native Roborazzi visual regression goldens, Detekt + Jetpack Compose Rules static analysis, Android Lint, JaCoCo local code coverage, exported Room JSON schemas + on-device instrumented SQLite/UI Automator tests, debug-only LeakCanary + StrictMode, Python static/APK security specs, and Maestro E2E flows.

---

## Testing & Quality Architecture Overview

| Layer | Framework / Tool | Location | Purpose |
| :--- | :--- | :--- | :--- |
| **Local Unit, Flow, Worker & Behavior UI** | JUnit 4 + Robolectric `4.16.1` + Compose Test (`ui-test-junit4`) + `kotlinx-coroutines-test` + **Turbine `1.2.1`** + **WorkManager Testing `2.10.0`** | `app/src/test/java/com/example/` | Business logic, ViewModels, `SmsRepository`, `StateFlow` emission sequences (Turbine), `WorkManager` periodic workers (`TestListenableWorkerBuilder`), Room DAOs & migrations (`v1→v10`), notifications, `AlarmManager` reminders, Money/Bills/Subscriptions, Needs Reply, Expense Pack & Split, In-Thread Search & Multi-Select, Vault/Blocklist/Quiet Hours, Trash, `.trai` backups, Compose UI flows, and Navigation/Deep-Links |
| **Static Analysis & Lint** | **Detekt `2.0.0-alpha.6`** + **Jetpack Compose Rules `0.6.8`** + **Android Lint** | `config/detekt/detekt.yml`, `config/detekt/baseline.xml`, `app/build.gradle.kts` | Catches Kotlin/coroutine bugs, Compose stability/modifier mistakes, `NewApi`/permission/resource issues; enforced in CI (`release-apk.yml`) |
| **Visual Regression (Screenshots)** | Roborazzi `1.81.0` (`@GraphicsMode(NATIVE)`) | `app/src/test/java/com/example/VisualRegressionScreenshotTest.kt` | `46` deterministic PNG goldens in `app/src/test/screenshots/` (every screen, including Archive, Backup and the database-recovery screen) across compact (`360×640`), tall (`411×914`), mid a11y (`384×854` at `1.3×` & `411×914` at `1.5×` font scale), and tablet `NavigationRail` (`610×900`, `900×1000`) viewports in Light, Dark, and AMOLED themes |
| **Large-Text Layout Audits** | Robolectric + `UiLayoutAudit` | `app/src/test/java/com/example/UiStressLayoutAuditTests.kt`, `AllDialogsLayoutAuditTest.kt`, `app/src/test/test_dialog_window_sizing_spec.py` | Every screen scenario re-run on a Pixel 7 at `1.3×` font (the owner's setting), a `320×568` phone at Android's largest `2×` font, and a short landscape window; every dialog and bottom sheet opened in the same three profiles. Fails on clipped, cut-off or squeezed text and controls, and on any dialog taller or wider than the screen; renders for review land in `app/build/reports/ui-stress-renders/` and `app/build/reports/dialog-audit/`. The spec forbids `usePlatformDefaultWidth = false` (on Android 15+ it ran tall dialogs off the bottom of the screen) and raw `AlertDialog`s: every dialog goes through `ui/common/SafeDialogWindow.kt` |
| **On-Device SMS Intent Model** | Pure-Python trainer + LiteRT + Robolectric parity | `scripts/train_sms_intent_litert.py`, `scripts/sms_intent_training_data.py`, `LiteRtSmsIntentParityRobolectricTest.kt`, `BillModelOverruleAndNotABillRobolectricTest.kt`, `app/src/test/test_sms_intent_classifier_spec.py`, `app/src/androidTest/.../LiteRtIntentClassifierInstrumentedTest.kt` | Retrain with `python3 -I scripts/train_sms_intent_litert.py --validate` (deterministic, stdlib only; refuses to export a model that would hide a held-out real bill). The parity fixture checks the Kotlin features and probabilities match the script's; the Robolectric suite checks the model never hides a bill the rules find; the spec keeps labels, cut-off and regexes in step and the held-out messages out of training; the instrumented test checks LiteRT and the Kotlin copy agree on a device |
| **Code Coverage** | JaCoCo `0.8.12` | `app/build.gradle.kts` (`jacocoTestDebugUnitTestReport`) | Local HTML & XML line/branch coverage reports for all JVM + Robolectric tests |
| **Room Schemas & On-Device Instrumented Tests** | AndroidX Test (`AndroidJUnit4`) + **Room Testing `2.7.0`** (exported KSP schemas in `app/schemas/`) + **UI Automator `2.4.1`** | `app/src/androidTest/java/com/example/RoomDatabaseInstrumentedTest.kt`, `SystemUiAutomatorSmokeTest.kt` | Real device SQLite verification for all 15 entities/14 DAOs, `v1→v10` migrations, schema JSON verification, and real OS SystemUI interoperability |
| **Runtime Leak & Main-Thread I/O Detection (Debug Only)** | **LeakCanary `2.14`** (`debugImplementation`) + **Debug `StrictMode`** (`TraiSmsApp.kt`) | `app/build.gradle.kts`, `app/src/main/java/com/example/TraiSmsApp.kt` | Automatically detects memory/Activity/TTS/cursor leaks and main-thread disk I/O in debug builds (`0` bytes in release APKs; auto-disabled under Robolectric) |
| **Static, Security & APK Contracts** | Python `unittest` + `aapt2` + `apksigner` | `app/src/test/test_*.py` | `176+` specs enforcing 0 `INTERNET`/`ACCESS_NETWORK_STATE`, no `<queries>` except the single on-device TTS engine (`TTS_SERVICE`) intent, 0 `FLAG_SECURE`, single `<activity>`, permanent signing certificate SHA-256, ProGuard/serialization contracts, and GitHub Pages metadata; enforced in CI |
| **Headless E2E Flows** | Maestro YAML + KVM runner | `.maestro/01_*.yaml`–`.maestro/07_*.yaml`, `scripts/run-e2e-regression.sh` | End-to-end user journeys + 12/12 Google Suite OS intent checks on headless Android 16 emulators (`agent_phone`) |

---

## Common Commands

Ensure `JAVA_HOME` (JDK 21), `ANDROID_HOME`, and `gradle` are on `PATH`:

```bash
export JAVA_HOME="/usr/lib/jvm/java-21-openjdk-amd64"
export ANDROID_HOME="$HOME/Android/Sdk"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export PATH="$HOME/.maestro/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$ANDROID_HOME/build-tools/37.0.0:$ANDROID_HOME/cmdline-tools/latest/bin:$HOME/.local/bin:$JAVA_HOME/bin:$PATH"
```

### 1. Run Static Analysis (Detekt + Compose Rules) & Android Lint
```bash
gradle :app:detekt :app:lintDebug --console=plain
```

### 2. Run Targeted Unit / Flow (Turbine) / WorkManager / Robolectric Tests
```bash
gradle :app:testDebugUnitTest --tests "com.example.FlowAndWorkerTestingHarnessRobolectricTest" --console=plain
gradle :app:testDebugUnitTest --tests "com.example.NavigationAndDeepLinksRobolectricTest" --console=plain
```

### 3. Run Full Local JVM + Robolectric + Roborazzi Regression Suite
```bash
gradle :app:testDebugUnitTest --console=plain
```

### 4. Generate JaCoCo Local Code Coverage Report
```bash
gradle :app:jacocoTestDebugUnitTestReport --console=plain
```
- HTML report: `app/build/reports/jacoco/jacocoTestDebugUnitTestReport/html/index.html`
- XML report: `app/build/reports/jacoco/jacocoTestDebugUnitTestReport/jacocoTestDebugUnitTestReport.xml`

### 5. Record or Verify Roborazzi Screenshot Goldens
- **Verify all goldens** (runs automatically during `:app:testDebugUnitTest`):
  ```bash
  gradle :app:testDebugUnitTest --tests "com.example.VisualRegressionScreenshotTest" --console=plain
  ```
- **Record/update specific goldens** (always visually inspect newly recorded PNGs under `app/src/test/screenshots/`):
  ```bash
  gradle :app:testDebugUnitTest -Proborazzi.test.record=true -Proborazzi.test.verify=false \
    --tests "com.example.VisualRegressionScreenshotTest.38*" --console=plain
  ```

### 6. Run Python Static, Security & APK Upgrade Spec Suite
```bash
python3 -m unittest discover -s app/src/test -p "test_*.py" -v
```

### 7. Compile or Run On-Device Instrumented Tests (`androidTest`: Room SQLite + UI Automator)
- Compile check (no device required):
  ```bash
  gradle :app:compileDebugAndroidTestKotlin --console=plain
  ```
- Execute on a connected device or emulator:
  ```bash
  gradle :app:connectedDebugAndroidTest --console=plain
  ```

### 8. Headless Emulator Maestro E2E Regression Suite (Optional / High-Risk Changes)
```bash
./scripts/run-e2e-regression.sh
```

---

## Test Integrity Rules
- Write tests against **user requirements and `SPEC.md`** rather than mirroring implementation bugs.
- Never weaken, delete, or relax assertions to make failing app code pass; fix the underlying code instead.
- Prefer real in-memory Room databases, Turbine `Flow` assertions, WorkManager `TestListenableWorkerBuilder`, Robolectric shadows, and fakes over mocking frameworks.
- Keep all screenshot goldens deterministic (fixed timestamps, explicit locale/timezone, `dynamicColor = false`).
- Always include `createComposeSnapshotSyncRule()` (`@get:Rule(order = 0)`) before `createAndroidComposeRule<ComponentActivity>()` (`@get:Rule(order = 1)`) in new Compose Robolectric test classes.
