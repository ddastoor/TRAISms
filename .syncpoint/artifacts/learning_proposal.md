# Learning Proposal: Automatic Commit, Push & Signed Release for TRAISms

## 1. Classification & Scope Rationale

- **Scope:** Strictly **project-local** to `/home/dastoor/Projects/TRAISms` (zero files added to `~/.gemini/config/`, so other workspaces are unaffected).
- **Existing Workspace State:**
  - `.agents/` already exists (containing `.agents/mcp_config.json`, tracked in git).
  - No `AGENTS.md`, `GEMINI.md`, or `.agents/skills/` exist yet in `/home/dastoor/Projects/TRAISms`.
- **Architecture (Paired Rule + Skill per `agy-customizations`):**
  1. **New Always-On Workspace Rule — `AGENTS.md` (~1.2 KB, well within 24 KB limit):**
     - Enforces the unconditional behavioral trigger: whenever a change is made to `TRAISms` project files (code, UI, resources, manifest, Gradle/workflow config, or docs), the agent must **automatically verify, commit, push, and create a new GitHub Release** using the `traisms-auto-release` skill—even if the user didn't explicitly repeat *"commit, push and make a new release"*.
     - Guardrails: skips APK releases during pure Q&A, `/learn` proposal turns, `/run-workflow-prompt-writer` print-only turns, explicit user opt-out (*"don't commit/release"*), or changes touching only agent customization files (`AGENTS.md`, `.agents/`) unless requested; blocks releases if any test suite fails or any secret/keystore file is staged.
  2. **New Workspace Skill — `.agents/skills/traisms-auto-release/SKILL.md` (Progressive Disclosure):**
     - Loaded on-demand only when releasing so read-only turns carry zero extra runbook overhead.
     - Encodes the exact `TRAISms` build/test/release sequence verified across `v1.0.9`–`v1.0.15`:
       - Monotonic patch bump (`VERSION_NAME`, `VERSION_CODE` + 1) in `version.properties`, `README.md`, and `RELEASE_NOTES.md`.
       - Running `gradle :app:assembleRelease :app:assembleDebug --console=plain` **before** `python3 -m unittest discover -s app/src/test -p "test_*.py" -v` (so `test_apk_upgrade_compatibility_spec.py` verifies the freshly built release APK against `version.properties`), followed by `python3 tools/trai_message_simulator.py --self-test` and `gradle :app:testDebugUnitTest --console=plain`.
       - Safe git staging audit excluding `.workflow/`, keystores, signing properties, and `__pycache__/`.
       - Tagging `v<VERSION_NAME>`, pushing `origin main refs/tags/v<VERSION_NAME>`, watching `.github/workflows/release-apk.yml` via `gh run watch <RUN_ID> --exit-status -i 10` (and fixing/re-releasing monotonically if CI catches a race), and confirming published release assets.

---

## 2. Proposed File Additions

### File 1 (Create): `/home/dastoor/Projects/TRAISms/AGENTS.md`

> Standalone directory rule (no YAML frontmatter per `agy-customizations/docs/rules.md`), always active for `/home/dastoor/Projects/TRAISms`.

```markdown
# TRAISms Project Rules

## Automatic Commit, Push & GitHub Release After Changes

Whenever you complete any code, UI, resource, manifest, build, workflow, or user-facing documentation change in `/home/dastoor/Projects/TRAISms`:

1. **Automatically run the full release pipeline** using the `traisms-auto-release` skill (`[traisms-auto-release](.agents/skills/traisms-auto-release/SKILL.md)`): bump the app version, run the full build + test matrix, commit to `main`, push with the new version tag, watch GitHub Actions to `success`, and confirm the GitHub Release assets are published.
2. **Exceptions (do NOT auto-release when):**
   - The user explicitly asks not to commit, push, or release.
   - No repository files were modified (e.g., pure Q&A, read-only inspection, `/learn` proposals, or `/run-workflow-prompt-writer` print-only turns).
   - Only agent customization files (`AGENTS.md`, `GEMINI.md`, `.agents/**`) were edited, unless the user explicitly asks to release.
3. **Never release on red builds/tests or with sensitive files:**
   - Never commit, push, or tag if `:app:assembleRelease`, `:app:assembleDebug`, Python specs, simulator self-tests, or `:app:testDebugUnitTest` fail.
   - Never stage or commit `.workflow/`, `local.properties`, `keystore.properties`, `my-upload-key.jks`, `debug.keystore`, `*.jks`, `*.keystore`, `*.p12`, `*.pfx`, `*.pem`, `*.der`, or `__pycache__/`.
   - Preserve permanent release signing (`d28e0087a0a1b08f1e5e4ce9eb39f6b8894468c5ba21cb8bdadc1aa02b6484e6`), `0` `INTERNET` / `ACCESS_NETWORK_STATE` permissions, and `0` `FLAG_SECURE`.
```

---

### File 2 (Create): `/home/dastoor/Projects/TRAISms/.agents/skills/traisms-auto-release/SKILL.md`

```markdown
---
name: traisms-auto-release
description: >-
  Runbook for automatically bumping the TRAISms version, running the full APK build and verification
  suites, committing cleanly, pushing main and the release tag, and verifying the GitHub Actions
  APK release completes with published assets. Activate automatically whenever changes are completed
  in /home/dastoor/Projects/TRAISms.
---

# TRAISms Auto-Release Runbook

Use this workflow after completing any verifiable change in `/home/dastoor/Projects/TRAISms` (unless exempt under `AGENTS.md`).

## Environment Setup

```bash
export JAVA_HOME="/usr/lib/jvm/java-21-openjdk-amd64"
export ANDROID_HOME="$HOME/Android/Sdk"
export ANDROID_SDK_ROOT="$HOME/Android/Sdk"
export PATH="$HOME/.maestro/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$ANDROID_HOME/build-tools/37.0.0:$ANDROID_HOME/cmdline-tools/latest/bin:$HOME/.local/bin:$JAVA_HOME/bin:$PATH"
```

## Steps

1. **Bump Version Metadata (Monotonic Patch Bump by Default)**
   - Read `version.properties` and increment patch `VERSION_NAME` (`X.Y.Z` -> `X.Y.(Z+1)`) and integer `VERSION_CODE` (`N` -> `N+1`). Do not bump early inside intermediate `/run-workflow` code phases; bump only once code/test changes are ready for release.
   - Update:
     - `version.properties`: `VERSION_NAME` and `VERSION_CODE`.
     - `README.md`: update `v<old>` latest release text and APK filename example to `v<new>`.
     - `RELEASE_NOTES.md`: update header + `TRAISms-v<new>-release.apk` download link, add `## What's New in v<new>`, and roll the previous release highlights under `### Previous Highlights`.

2. **Build Signed APKs First, Then Run Full Verification Suites**
   - Always assemble APKs **before** running Python tests so `test_apk_upgrade_compatibility_spec.py` validates the newly built signed release APK against `version.properties`:
     ```bash
     gradle :app:assembleRelease :app:assembleDebug --console=plain
     python3 -m unittest discover -s app/src/test -p "test_*.py" -v
     python3 tools/trai_message_simulator.py --self-test
     gradle :app:testDebugUnitTest --console=plain
     ```
   - Verify every suite reports `0` failures and `0` errors before staging. Check JUnit XML counts in `app/build/test-results/testDebugUnitTest/TEST-*.xml`.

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
   - If working inside `/run-workflow` and `git diff --cached` includes updated test files, ensure all security invariants (`0` `INTERNET`/`ACCESS_NETWORK_STATE`, `0` `FLAG_SECURE`, permanent signing certificate SHA-256) passed Step 2.

4. **Monitor GitHub Actions Release Workflow & Verify Published Assets**
   - Locate the tag run and watch it to completion (use `schedule` instead of shell `sleep` if GitHub has not queued the run yet):
     ```bash
     gh run list --workflow=release-apk.yml --limit 5 --json databaseId,displayTitle,headBranch,status,conclusion,url
     gh run watch <RUN_ID> --exit-status -i 10
     ```
   - If CI catches a race or test failure before publishing the release, fix it cleanly, re-verify locally, and bump to the next monotonic patch tag (`v<X.Y.(Z+2)>`) rather than rewriting git history or deleting remote tags.
   - Once `gh run watch` exits `0`, confirm all release assets are live:
     ```bash
     gh release view "v<VERSION_NAME>" --json url,assets
     ```
     Expected assets:
     - `TRAISms-v<VERSION_NAME>-release.apk`
     - `TRAISms-v<VERSION_NAME>-debug.apk`
     - `SHA256SUMS.txt`
   - Include the commit SHA, observed test counts, and GitHub Release download URLs in the final response.
```

---

## 3. Confirmations Requested Before Applying

1. **Version Increment Default:** Keep **patch increment** (`1.0.N -> 1.0.(N+1)`, `VERSION_CODE + 1`) as the automatic default whenever creating a release?
2. **Tracking in Git:** Commit & push `AGENTS.md` and `.agents/skills/traisms-auto-release/SKILL.md` to `main` (without creating a redundant APK release for adding those rule files alone), or keep them local-only via `.gitignore`?
