# TRAISms Project Rules

## Automatic Commit, Push & GitHub Release After Changes

Whenever you complete any code, UI, resource, manifest, build, workflow, or user-facing documentation change in `/home/dastoor/Projects/TRAISms`:

1. **Automatically run the release pipeline** using the [traisms-auto-release](.agents/skills/traisms-auto-release/SKILL.md) skill: bump the version in `version.properties` (patch increment + `VERSION_CODE + 1` by default unless specified), update `README.md` and `RELEASE_NOTES.md`, assemble release + debug APKs, run targeted tests for touched changes + `test_apk_upgrade_compatibility_spec.py` (running the **full** Python/Gradle/headless E2E regression suites only at your discretion when risk warrants it, not on every single change), commit to `main`, push `main` and the new `v<VERSION_NAME>` tag, watch `.github/workflows/release-apk.yml` to `success`, and confirm all GitHub Release assets are published.
2. **Exceptions (do NOT publish a new APK release when):**
   - The user explicitly asks not to commit, push, or release.
   - No repository files were modified (e.g., pure Q&A, read-only inspection, `/learn` proposals, or `/run-workflow-prompt-writer` print-only turns).
   - Only agent customization files (`AGENTS.md`, `GEMINI.md`, `.agents/**`) were modified — commit and push those changes with `[skip ci]` in the commit message so `.github/workflows/release-apk.yml` does not clobber the active APK release, unless the user explicitly asks for a new APK release.
3. **Never release on red builds/tests or with sensitive files:**
   - Never commit, push, or tag if `:app:assembleRelease`, `:app:assembleDebug`, `test_apk_upgrade_compatibility_spec.py`, or any executed targeted/full regression suite fails.
   - Never stage or commit `.workflow/`, `local.properties`, `keystore.properties`, `my-upload-key.jks`, `debug.keystore`, `*.jks`, `*.keystore`, `*.p12`, `*.pfx`, `*.pem`, `*.der`, or `__pycache__/`.
   - Always preserve the permanent release signing certificate SHA-256 (`d28e0087a0a1b08f1e5e4ce9eb39f6b8894468c5ba21cb8bdadc1aa02b6484e6`), `0` `INTERNET` / `ACCESS_NETWORK_STATE` permissions, and `0` `FLAG_SECURE` flags.

## Testing Strategy & Verification Commands

See [docs/testing.md](docs/testing.md) for the complete testing strategy, golden screenshot catalog (`app/src/test/screenshots/`), and runnable commands across:
- **Static analysis & Android Lint (enforced in CI):** `gradle :app:detekt :app:lintDebug --console=plain` (Detekt `2.0.0-alpha.6` + Jetpack Compose Rules `0.6.8`, `config/detekt/detekt.yml` + `baseline.xml`).
- **Local unit, Flow (Turbine), WorkManager, Compose UI & Navigation tests:** `gradle :app:testDebugUnitTest --console=plain` (includes `FlowAndWorkerTestingHarnessRobolectricTest`, `NavigationAndDeepLinksRobolectricTest`, `SmsReminderRobolectricTest`, `TrashSystemRobolectricTest`, and 45+ feature suites).
- **Local code coverage (JaCoCo):** `gradle :app:jacocoTestDebugUnitTestReport --console=plain` → HTML/XML reports in `app/build/reports/jacoco/jacocoTestDebugUnitTestReport/`.
- **Native Roborazzi visual goldens (`39` PNGs):** `gradle :app:testDebugUnitTest --tests "com.example.VisualRegressionScreenshotTest"` (record via `-Proborazzi.test.record=true -Proborazzi.test.verify=false`).
- **Room schemas & on-device instrumented tests (Room SQLite + UI Automator):** exported schemas in `app/schemas/`, `RoomDatabaseInstrumentedTest.kt`, and `SystemUiAutomatorSmokeTest.kt` (`gradle :app:compileDebugAndroidTestKotlin` / `:app:connectedDebugAndroidTest`).
- **Runtime debug diagnostics:** LeakCanary `2.14` (`debugImplementation`, 0 bytes in release) + debug `StrictMode` (log-only, auto-disabled under Robolectric).
- **Python static, security & APK upgrade specs (enforced in CI):** `python3 -m unittest discover -s app/src/test -p "test_*.py" -v`.
- **Maestro E2E flows:** `.maestro/01_*.yaml`–`.maestro/07_*.yaml` via `./scripts/run-e2e-regression.sh`.
