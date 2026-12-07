---
name: traisms-auto-release
description: >-
  Runbook for automatically bumping the TRAISms version, running the full APK build and verification
  suites, committing cleanly, pushing main and the release tag, and verifying the GitHub Actions
  APK release completes with published assets. Activate automatically whenever changes are completed
  in /home/dastoor/Projects/TRAISms.
---

# TRAISms Auto-Release Runbook

Use this workflow after completing any verifiable change in `/home/dastoor/Projects/TRAISms` (unless exempt under [AGENTS.md](../../../AGENTS.md)).

## Environment Setup

```bash
export JAVA_HOME="/usr/lib/jvm/java-21-openjdk-amd64"
export ANDROID_HOME="$HOME/Android/Sdk"
export ANDROID_SDK_ROOT="$HOME/Android/Sdk"
export PATH="$HOME/.maestro/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$ANDROID_HOME/build-tools/37.0.0:$ANDROID_HOME/cmdline-tools/latest/bin:$HOME/.local/bin:$JAVA_HOME/bin:$PATH"
```

## Steps

1. **Bump Version Metadata (Monotonic Patch Bump by Default)**
   - Read `version.properties` and increment patch `VERSION_NAME` (`X.Y.Z` -> `X.Y.(Z+1)`) and integer `VERSION_CODE` (`N` -> `N+1`). Do not bump early inside intermediate `/run-workflow` code phases; bump only once code and test edits are ready for release.
   - Update:
     - `version.properties`: `VERSION_NAME` and `VERSION_CODE`.
     - `README.md`: update `v<old>` latest release reference and APK filename example to `v<new>`.
     - `RELEASE_NOTES.md`: update header + `MyPhone-v<new>-release.apk` download link, add `## What's New in v<new>`, and roll the previous release highlights under `### Previous Highlights`.

2. **Build Signed APKs First, Then Run Verification Suites (Full Regression Discretionary)**
   - Always assemble APKs **before** running Python tests so `test_apk_upgrade_compatibility_spec.py` validates the newly built signed release APK against `version.properties`.
   - For routine changes, run targeted tests covering the modified functionality plus upgrade compatibility; run the **full** Python, Gradle, or headless emulator regression suites only at your discretion when high-risk changes warrant it (or when requested):
     ```bash
     gradle :app:assembleRelease :app:assembleDebug --console=plain
     python3 app/src/test/test_apk_upgrade_compatibility_spec.py
     # Run targeted test classes/modules for touched areas, or full discovery when warranted:
     # python3 -m unittest discover -s app/src/test -p "test_*.py" -v
     # python3 tools/trai_message_simulator.py --self-test
     # gradle :app:testDebugUnitTest --console=plain
     ```
   - Verify all executed tests report `0` failures and `0` errors before staging.

3. **Stage, Security-Audit, Commit, Tag & Push**
   - Stage changes while excluding scratch `.workflow/` artifacts, then run the sensitive-file guard before committing:
     ```bash
     git add -A && git reset -q -- .workflow
     if git diff --cached --name-only | grep -qiE '^(\.workflow/|local\.properties$|keystore\.properties$|.*\.jks$|.*\.keystore$|.*\.p12$|.*\.pfx$|.*\.pem$|.*\.der$|.*__pycache__/)'; then
       echo "ERROR: Forbidden file staged!" && exit 1
     fi
     git commit -m "v<VERSION_NAME>: <concise summary of changes>"
     git tag "v<VERSION_NAME>"
     git push origin main "refs/tags/v<VERSION_NAME>"
     ```
   - For agent-customization-only changes (`AGENTS.md`, `.agents/**`), stage only those files and include `[skip ci]` in the commit message without creating a tag or new APK release unless explicitly requested.

4. **Monitor GitHub Actions Release Workflow & Verify Published Assets**
   - Locate the tag run and watch it to completion (use `schedule` rather than shell `sleep` if GitHub has not queued the run yet):
     ```bash
     gh run list --workflow=release-apk.yml --limit 5 --json databaseId,displayTitle,headBranch,status,conclusion,url
     gh run watch <RUN_ID> --exit-status -i 10
     ```
   - If CI catches a test or timing failure before publishing the release, fix it cleanly, re-verify locally, and bump to the next monotonic patch tag (`v<X.Y.(Z+2)>`) rather than rewriting git history or deleting remote tags.
   - Once `gh run watch` exits `0`, confirm all release assets are live:
     ```bash
     gh release view "v<VERSION_NAME>" --json url,assets
     ```
     Expected assets:
     - `MyPhone-v<VERSION_NAME>-release.apk`
     - `MyPhone-v<VERSION_NAME>-debug.apk`
     - `SHA256SUMS.txt`
   - Report the commit SHA, observed test counts, and GitHub Release URLs in the final response.
