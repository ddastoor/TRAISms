import json
import os
import pathlib
import re
import shutil
import subprocess
import unittest
import xml.etree.ElementTree as ET


REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]
APP_DIR = REPO_ROOT / "app"
MAIN_DIR = APP_DIR / "src" / "main"
RES_DIR = MAIN_DIR / "res"

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
TOOLS_NS = "{http://schemas.android.com/tools}"

REQUIRED_GH_SECRETS = frozenset(
    {
        "RELEASE_KEYSTORE_BASE64",
        "RELEASE_KEYSTORE_PASSWORD",
        "RELEASE_KEY_ALIAS",
        "RELEASE_KEY_PASSWORD",
        "DEBUG_KEYSTORE_BASE64",
    }
)


def strip_kotlin_comments(source: str) -> str:
    """Remove Kotlin block and line comments while preserving string literals."""
    pattern = re.compile(
        r'"(?:\\.|[^"\\])*"'
        r"|/\*[\s\S]*?\*/"
        r"|//[^\n]*"
    )
    return pattern.sub(lambda m: m.group(0) if m.group(0).startswith('"') else "", source)


def read_text(rel_path: str) -> str:
    path = REPO_ROOT / rel_path
    if not path.is_file():
        raise AssertionError(f"Expected file does not exist: {rel_path}")
    return path.read_text(encoding="utf-8")


def extract_braced_block(source: str, anchor_pattern: str) -> str:
    """Extract the balanced {...} block immediately following anchor_pattern."""
    match = re.search(anchor_pattern, source)
    if not match:
        raise AssertionError(f"Could not find block matching: {anchor_pattern}")
    brace_start = source.find("{", match.end() - 1)
    if brace_start < 0:
        raise AssertionError(f"Missing opening brace for: {anchor_pattern}")
    depth = 0
    in_string = False
    escaped = False
    for idx in range(brace_start, len(source)):
        ch = source[idx]
        if in_string:
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == '"':
                in_string = False
            continue
        if ch == '"':
            in_string = True
        elif ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return source[brace_start : idx + 1]
    raise AssertionError(f"Unbalanced braces for: {anchor_pattern}")


def parse_version_properties() -> tuple[str, int]:
    """Parse VERSION_NAME and positive integer VERSION_CODE from version.properties."""
    props_text = read_text("version.properties")
    name_match = re.search(r"(?m)^VERSION_NAME=([^\s#]+)\s*$", props_text)
    code_match = re.search(r"(?m)^VERSION_CODE=(\d+)\s*$", props_text)
    if not name_match or not code_match:
        raise AssertionError("version.properties must define VERSION_NAME and integer VERSION_CODE")
    return name_match.group(1), int(code_match.group(1))


def extract_pinned_cert_sha256(workflow_text: str) -> str:
    """Extract the pinned 64-hex lowercase release certificate SHA-256 from release-apk.yml."""
    pin_match = re.search(r"PINNED_RELEASE_CERT_SHA256:\s*'([0-9a-f]{64})'", workflow_text)
    if not pin_match:
        raise AssertionError("PINNED_RELEASE_CERT_SHA256 must be pinned as 64 lowercase hex chars")
    return pin_match.group(1)


def find_build_tool(tool_name: str) -> str | None:
    """Locate an Android SDK build-tool binary on PATH or under ANDROID_HOME/Sdk/build-tools."""
    on_path = shutil.which(tool_name)
    if on_path:
        return on_path

    candidate_roots = []
    for env_var in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        val = os.environ.get(env_var)
        if val:
            candidate_roots.append(pathlib.Path(val))
    candidate_roots.append(pathlib.Path.home() / "Android" / "Sdk")

    for sdk_root in candidate_roots:
        bt_dir = sdk_root / "build-tools"
        if not bt_dir.is_dir():
            continue
        versions = sorted(
            (p for p in bt_dir.iterdir() if p.is_dir()),
            key=lambda p: [int(part) if part.isdigit() else part for part in re.split(r"[.-]", p.name)],
            reverse=True,
        )
        for ver_dir in versions:
            candidate = ver_dir / tool_name
            if candidate.is_file() and os.access(candidate, os.X_OK):
                return str(candidate)
    return None


def git_tracked_files() -> list[str]:
    """Return tracked repository paths relative to REPO_ROOT."""
    if not (REPO_ROOT / ".git").exists():
        return []
    proc = subprocess.run(
        ["git", "ls-files"],
        cwd=REPO_ROOT,
        capture_output=True,
        text=True,
        check=True,
    )
    return [line.strip() for line in proc.stdout.splitlines() if line.strip()]


class ApkUpgradeCompatibilitySpecTest(unittest.TestCase):
    """Spec-anchored tests verifying persistent APK signing and in-place upgrade compatibility."""

    def test_gradle_release_signing_versioning_and_externalized_credentials(self) -> None:
        gradle_code = strip_kotlin_comments(read_text("app/build.gradle.kts"))

        self.assertIn('applicationId = "com.traisms.app"', gradle_code)
        self.assertIn('version.properties', gradle_code)
        self.assertIn("versionCode = appVersionCode", gradle_code)
        self.assertIn("versionName = appVersionName", gradle_code)

        release_signing_block = extract_braced_block(gradle_code, r'create\("release"\)\s*\{')
        debug_signing_block = extract_braced_block(gradle_code, r'create\("debugConfig"\)\s*\{')

        for block_name, block in (("release", release_signing_block), ("debugConfig", debug_signing_block)):
            self.assertRegex(block, r"\benableV1Signing\s*=\s*true\b", f"{block_name} must set enableV1Signing = true")
            self.assertRegex(block, r"\benableV2Signing\s*=\s*true\b", f"{block_name} must set enableV2Signing = true")
            self.assertRegex(block, r"\benableV3Signing\s*=\s*true\b", f"{block_name} must set enableV3Signing = true")
            self.assertRegex(block, r"\benableV4Signing\s*=\s*false\b", f"{block_name} must set enableV4Signing = false")

        # Release signing must resolve relative paths from rootProject and keep credentials externalized
        self.assertIn("rootProject.file(keystorePath)", release_signing_block)
        for token in (
            "releaseKeystorePath",
            "releaseStorePassword",
            "releaseKeyAlias",
            "releaseKeyPassword",
            "KEYSTORE_PATH",
            "STORE_PASSWORD",
            "RELEASE_KEYSTORE_PASSWORD",
            "KEY_ALIAS",
            "RELEASE_KEY_ALIAS",
            "KEY_PASSWORD",
            "RELEASE_KEY_PASSWORD",
            "keystoreProps",
        ):
            self.assertIn(token, release_signing_block)

        self.assertIsNone(
            re.search(r'\b(storePassword|keyPassword)\s*=\s*"[^"]*"', release_signing_block),
            "Release signingConfig must never hardcode storePassword or keyPassword literals",
        )

        build_types_block = extract_braced_block(gradle_code, r"\bbuildTypes\s*\{")
        release_bt_block = extract_braced_block(build_types_block, r"\brelease\s*\{")
        self.assertIn('signingConfig = signingConfigs.getByName("release")', release_bt_block)

        version_name, version_code = parse_version_properties()
        self.assertRegex(version_name, r"^\d+\.\d+\.\d+(-[A-Za-z0-9.]+)?$")
        self.assertGreaterEqual(version_code, 11)

        # Signing passwords must never be added to .env* (secrets-gradle-plugin embeds .env into BuildConfig)
        for env_file in REPO_ROOT.glob(".env*"):
            if env_file.is_file():
                env_text = env_file.read_text(encoding="utf-8")
                for forbidden in (
                    "STORE_PASSWORD",
                    "KEY_PASSWORD",
                    "RELEASE_KEYSTORE_PASSWORD",
                    "RELEASE_KEY_PASSWORD",
                    "RELEASE_KEYSTORE_BASE64",
                    "RELEASE_KEY_ALIAS",
                ):
                    self.assertNotIn(
                        forbidden,
                        env_text,
                        f"{env_file.name} must never contain {forbidden}",
                    )

        # No tracked file may contain hardcoded release keystore password assignments or base64 blobs
        secret_literal_pattern = re.compile(
            r"""(?m)^\s*(?:export\s+)?(?:RELEASE_KEYSTORE_PASSWORD|RELEASE_KEY_PASSWORD|RELEASE_KEYSTORE_BASE64)\s*=\s*['"]?(?!\$\{|\$|MY_)[A-Za-z0-9+/=_-]{8,}"""
        )
        for rel in git_tracked_files():
            path = REPO_ROOT / rel
            if not path.is_file() or path.suffix in {".png", ".jpg", ".ttf", ".tflite", ".jar"}:
                continue
            text = path.read_text(encoding="utf-8", errors="ignore")
            self.assertIsNone(
                secret_literal_pattern.search(text),
                f"Potential hardcoded release signing credential found in tracked file: {rel}",
            )

    def test_release_workflow_fails_hard_without_secrets_and_pins_apksigner_sha256(self) -> None:
        workflow_text = read_text(".github/workflows/release-apk.yml")
        pinned_sha256 = extract_pinned_cert_sha256(workflow_text)

        # Workflow must detect drift between repository variable and pinned SHA-256
        self.assertIn("vars.RELEASE_SIGNING_CERT_SHA256", workflow_text)
        self.assertIn("NORMALIZED_VAR_SHA256", workflow_text)

        # Workflow must fail hard when release secrets are absent and never generate ephemeral release keys
        self.assertNotIn("EPHEMERAL_PASS", workflow_text)
        joined_workflow_lines = re.sub(r"\\\n[ \t]*", " ", workflow_text)
        self.assertIsNone(
            re.search(r"keytool\s+-genkeypair\b[^\n]*my-upload-key\.jks", joined_workflow_lines),
            "release-apk.yml must never fall back to generating an ephemeral release keystore",
        )
        self.assertIn('if [[ -z "$RELEASE_KEYSTORE_BASE64" || -z "$SECRET_STORE_PASSWORD" || -z "$SECRET_KEY_PASSWORD" ]]; then', workflow_text)
        self.assertIn("Refusing to generate an ephemeral release keystore.", workflow_text)
        self.assertIn("::add-mask::${SECRET_STORE_PASSWORD}", workflow_text)
        self.assertIn("::add-mask::${SECRET_KEY_PASSWORD}", workflow_text)

        for required_ref in (
            "secrets.RELEASE_KEYSTORE_BASE64",
            "secrets.RELEASE_KEYSTORE_PASSWORD",
            "secrets.RELEASE_KEY_ALIAS",
            "secrets.RELEASE_KEY_PASSWORD",
            "secrets.DEBUG_KEYSTORE_BASE64",
            "keytool -list -v -keystore my-upload-key.jks",
            "verify --verbose --print-certs",
            "Verified using v2 scheme (APK Signature Scheme v2): true",
            "Verified using v3 scheme (APK Signature Scheme v3): true",
            "Number of signers: 1",
            "certificate SHA-256 digest:",
            "ACTUAL_RELEASE_SHA256",
            "EXPECTED_RELEASE_CERT_SHA256",
        ):
            self.assertIn(required_ref, workflow_text)

        # README.md and RELEASE_NOTES.md must expose the exact pinned fingerprint & migration guide
        for doc_path in ("README.md", "RELEASE_NOTES.md"):
            doc_text = read_text(doc_path)
            self.assertIn(pinned_sha256, doc_text, f"{doc_path} must document pinned release cert SHA-256")
            self.assertIn(".trai", doc_text, f"{doc_path} must document .trai backup migration")
            self.assertIn("INSTALL_FAILED_UPDATE_INCOMPATIBLE", doc_text, f"{doc_path} must document signature mismatch root cause")

    def test_gitignore_and_git_tracked_files_exclude_all_keystores_and_secrets(self) -> None:
        gitignore_lines = {
            line.strip()
            for line in read_text(".gitignore").splitlines()
            if line.strip() and not line.strip().startswith("#")
        }
        for required_pattern in (
            "*.jks",
            "*.keystore",
            "my-upload-key.jks",
            "debug.keystore",
            "keystore.properties",
            ".env",
        ):
            self.assertIn(required_pattern, gitignore_lines, f".gitignore must ignore {required_pattern}")

        forbidden_suffixes = (".jks", ".keystore", ".p12", ".pfx", ".pem", ".der", ".apk")
        forbidden_names = {"keystore.properties", ".env"}

        for tracked in git_tracked_files():
            lower = tracked.lower()
            self.assertFalse(
                lower.endswith(forbidden_suffixes) or pathlib.Path(tracked).name in forbidden_names,
                f"Sensitive keystore/credential/APK artifact must never be tracked in git: {tracked}",
            )

        if (REPO_ROOT / ".git").exists():
            status_proc = subprocess.run(
                ["git", "status", "--porcelain"],
                cwd=REPO_ROOT,
                capture_output=True,
                text=True,
                check=True,
            )
            for line in status_proc.stdout.splitlines():
                if not line.strip():
                    continue
                path_part = line[3:].strip().split(" -> ")[-1]
                lower = path_part.lower()
                self.assertFalse(
                    lower.endswith(forbidden_suffixes) or pathlib.Path(path_part).name in forbidden_names,
                    f"Sensitive keystore/credential/APK artifact must be gitignored, not in git status: {path_part}",
                )

    def test_manifest_uses_application_id_safe_file_provider_and_zero_network_permissions(self) -> None:
        root = ET.parse(MAIN_DIR / "AndroidManifest.xml").getroot()

        self.assertIsNone(
            root.attrib.get(f"{ANDROID_NS}sharedUserId"),
            "AndroidManifest.xml must not declare sharedUserId (blocks/complicates in-place upgrades)",
        )
        self.assertEqual(
            root.findall("permission"),
            [],
            "AndroidManifest.xml must not declare custom un-namespaced top-level permissions",
        )

        removed_perms = {
            elem.attrib.get(f"{ANDROID_NS}name")
            for elem in root.findall("uses-permission")
            if elem.attrib.get(f"{TOOLS_NS}node") == "remove"
        }
        granted_perms = {
            elem.attrib.get(f"{ANDROID_NS}name")
            for elem in root.findall("uses-permission")
            if elem.attrib.get(f"{TOOLS_NS}node") != "remove"
        }
        self.assertIn("android.permission.INTERNET", removed_perms)
        self.assertIn("android.permission.ACCESS_NETWORK_STATE", removed_perms)
        self.assertNotIn("android.permission.INTERNET", granted_perms)
        self.assertNotIn("android.permission.ACCESS_NETWORK_STATE", granted_perms)

        app_elem = root.find("application")
        self.assertIsNotNone(app_elem)
        self.assertEqual(app_elem.attrib.get(f"{ANDROID_NS}name"), ".TraiSmsApp")
        activities = app_elem.findall("activity")
        self.assertEqual(len(activities), 1)
        self.assertEqual(activities[0].attrib.get(f"{ANDROID_NS}name"), ".MainActivity")

        providers = app_elem.findall("provider")
        file_provider = next(
            (p for p in providers if p.attrib.get(f"{ANDROID_NS}name") == "androidx.core.content.FileProvider"),
            None,
        )
        self.assertIsNotNone(file_provider, "FileProvider must be declared in AndroidManifest.xml")
        self.assertEqual(
            file_provider.attrib.get(f"{ANDROID_NS}authorities"),
            "${applicationId}.mmsfileprovider",
        )
        self.assertEqual(file_provider.attrib.get(f"{ANDROID_NS}exported"), "false")
        self.assertEqual(file_provider.attrib.get(f"{ANDROID_NS}grantUriPermissions"), "true")

        fp_meta = file_provider.find("meta-data")
        self.assertIsNotNone(fp_meta)
        self.assertEqual(fp_meta.attrib.get(f"{ANDROID_NS}name"), "android.support.FILE_PROVIDER_PATHS")
        self.assertEqual(fp_meta.attrib.get(f"{ANDROID_NS}resource"), "@xml/mms_file_paths")

        file_paths_xml = read_text("app/src/main/res/xml/mms_file_paths.xml")
        self.assertIn('path="mms_pdu/"', file_paths_xml)
        self.assertIn('path="mms_share/"', file_paths_xml)

    def test_github_repository_persistent_release_signing_secrets_and_variable_configured(self) -> None:
        gh_bin = shutil.which("gh")
        if not gh_bin:
            self.skipTest("gh CLI not installed in this environment")

        secrets_proc = subprocess.run(
            [gh_bin, "secret", "list", "--repo", "ddastoor/TRAISms", "--json", "name"],
            cwd=REPO_ROOT,
            capture_output=True,
            text=True,
            check=False,
        )
        if secrets_proc.returncode != 0:
            err_lower = (secrets_proc.stderr or "").lower()
            unauthenticated_markers = (
                "not logged",
                "gh auth login",
                "authentication",
                "401",
                "403",
                "http 4",
                "token",
                "could not resolve",
                "error connecting",
                "network",
            )
            if any(marker in err_lower for marker in unauthenticated_markers):
                self.skipTest(f"gh CLI unauthenticated or offline: {secrets_proc.stderr.strip()}")
            self.fail(f"gh secret list failed unexpectedly (rc={secrets_proc.returncode}): {secrets_proc.stderr}")

        secret_names = {entry["name"] for entry in json.loads(secrets_proc.stdout)}
        missing_secrets = sorted(REQUIRED_GH_SECRETS - secret_names)
        self.assertEqual(
            missing_secrets,
            [],
            f"Missing persistent GitHub Actions signing secrets on ddastoor/TRAISms: {missing_secrets}",
        )

        vars_proc = subprocess.run(
            [gh_bin, "variable", "list", "--repo", "ddastoor/TRAISms", "--json", "name,value"],
            cwd=REPO_ROOT,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(vars_proc.returncode, 0, vars_proc.stderr)
        variables = {entry["name"]: entry["value"] for entry in json.loads(vars_proc.stdout)}
        pinned_sha256 = extract_pinned_cert_sha256(read_text(".github/workflows/release-apk.yml"))
        self.assertEqual(
            variables.get("RELEASE_SIGNING_CERT_SHA256", "").strip().lower(),
            pinned_sha256,
            "GitHub repo variable RELEASE_SIGNING_CERT_SHA256 must match PINNED_RELEASE_CERT_SHA256",
        )

    def test_built_release_apk_matches_pinned_cert_v2_v3_and_badging_metadata(self) -> None:
        release_apk = REPO_ROOT / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk"
        if not release_apk.is_file():
            self.skipTest("app-release.apk is not built locally")

        apksigner_bin = find_build_tool("apksigner")
        aapt2_bin = find_build_tool("aapt2")
        if not apksigner_bin or not aapt2_bin:
            self.skipTest("Android SDK build-tools (apksigner/aapt2) not available")

        pinned_sha256 = extract_pinned_cert_sha256(read_text(".github/workflows/release-apk.yml"))
        expected_version_name, expected_version_code = parse_version_properties()

        sig_proc = subprocess.run(
            [apksigner_bin, "verify", "--v", "--print-certs", str(release_apk)],
            cwd=REPO_ROOT,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(sig_proc.returncode, 0, f"apksigner verify failed:\n{sig_proc.stderr}\n{sig_proc.stdout}")
        sig_out = sig_proc.stdout
        self.assertIn("Verifies", sig_out)
        self.assertIn("Verified using v2 scheme (APK Signature Scheme v2): true", sig_out)
        self.assertIn("Verified using v3 scheme (APK Signature Scheme v3): true", sig_out)
        self.assertIn("Number of signers: 1", sig_out)

        digest_match = re.search(r"certificate SHA-256 digest:\s*([0-9a-fA-F:]+)", sig_out)
        self.assertIsNotNone(digest_match, f"Could not parse certificate SHA-256 digest from:\n{sig_out}")
        actual_sha256 = digest_match.group(1).replace(":", "").lower()
        self.assertEqual(
            actual_sha256,
            pinned_sha256,
            "Built release APK certificate SHA-256 must match PINNED_RELEASE_CERT_SHA256",
        )

        badging_proc = subprocess.run(
            [aapt2_bin, "dump", "badging", str(release_apk)],
            cwd=REPO_ROOT,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(badging_proc.returncode, 0, badging_proc.stderr)
        badging_out = badging_proc.stdout
        self.assertIn("name='com.traisms.app'", badging_out)
        self.assertIn(f"versionCode='{expected_version_code}'", badging_out)
        self.assertIn(f"versionName='{expected_version_name}'", badging_out)
        self.assertIn("minSdkVersion:'24'", badging_out)

        perms_proc = subprocess.run(
            [aapt2_bin, "dump", "permissions", str(release_apk)],
            cwd=REPO_ROOT,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(perms_proc.returncode, 0, perms_proc.stderr)
        self.assertNotIn("android.permission.INTERNET", perms_proc.stdout)
        self.assertNotIn("android.permission.ACCESS_NETWORK_STATE", perms_proc.stdout)

        # If debug APK is also built, verify it uses a distinct debug certificate (never release key)
        debug_apk = REPO_ROOT / "app" / "build" / "outputs" / "apk" / "debug" / "app-debug.apk"
        if debug_apk.is_file():
            dbg_proc = subprocess.run(
                [apksigner_bin, "verify", "--v", "--print-certs", str(debug_apk)],
                cwd=REPO_ROOT,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(dbg_proc.returncode, 0, dbg_proc.stderr)
            self.assertIn("Verified using v2 scheme (APK Signature Scheme v2): true", dbg_proc.stdout)
            self.assertIn("Verified using v3 scheme (APK Signature Scheme v3): true", dbg_proc.stdout)
            dbg_digest_match = re.search(r"certificate SHA-256 digest:\s*([0-9a-fA-F:]+)", dbg_proc.stdout)
            self.assertIsNotNone(dbg_digest_match)
            self.assertNotEqual(
                dbg_digest_match.group(1).replace(":", "").lower(),
                pinned_sha256,
                "Debug APK must remain signed with debug keystore, distinct from release certificate",
            )

        # Confirm local keystore.properties passwords never leak into generated BuildConfig sources
        ks_props = REPO_ROOT / "keystore.properties"
        build_config_dir = APP_DIR / "build" / "generated" / "source" / "buildConfig"
        if ks_props.is_file() and build_config_dir.is_dir():
            secret_values = []
            for line in ks_props.read_text(encoding="utf-8").splitlines():
                if "=" in line and not line.lstrip().startswith("#"):
                    key, val = line.split("=", 1)
                    if key.strip() in {"storePassword", "keyPassword"} and len(val.strip()) >= 4:
                        secret_values.append(val.strip())
            for java_file in build_config_dir.rglob("*.java"):
                bc_text = java_file.read_text(encoding="utf-8", errors="ignore")
                for secret_val in secret_values:
                    self.assertNotIn(
                        secret_val,
                        bc_text,
                        f"Keystore password leaked into generated BuildConfig: {java_file}",
                    )


if __name__ == "__main__":
    unittest.main()
