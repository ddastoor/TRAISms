import json
import pathlib
import sys
import tempfile
import unittest

REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]
SCRIPTS_DIR = REPO_ROOT / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import generate_release_page as gen  # noqa: E402


class ReleasePageGeneratorTest(unittest.TestCase):
    """Spec-anchored tests for scripts/generate_release_page.py and docs/ release page."""

    def test_parse_release_notes_extracts_current_and_recent_releases(self) -> None:
        sample = """# TRAISms v1.0.99 — Sample Release

## What's New in v1.0.99 (versionCode 100)

- **GitHub Pages Latest Release Site (`docs/index.html`):**
  - Added automated GitHub Pages download page with live GitHub API hydration.
  - Added one-click SHA-256 verification and Android 15/16 Restricted Settings guide.
- **Zero-Network Guarantee:**
  - Confirmed 0 `INTERNET` and `ACCESS_NETWORK_STATE` permissions.

---

## What's New in v1.0.98

- **Quoted Reply Polish (`ThreadDetailScreen`):**
  - Fixed scroll offset calculation.

### Previous Highlights (v1.0.97 & v1.0.96)

- **Send To Popup (`v1.0.97`):**
  - Replaced Tasks/Keep with Send To dialog.
- **Offline Workspace Suite (`v1.0.96`):**
  - Added Sheets and Docs integrations.
"""
        parsed = gen.parse_release_notes(sample, "1.0.99")
        self.assertEqual(parsed["headline"], "TRAISms v1.0.99 — Sample Release")
        self.assertEqual(len(parsed["whatsNew"]), 2)
        self.assertEqual(
            parsed["whatsNew"][0]["heading"],
            "GitHub Pages Latest Release Site (`docs/index.html`)",
        )
        self.assertEqual(len(parsed["whatsNew"][0]["bullets"]), 2)
        self.assertEqual(parsed["whatsNew"][1]["heading"], "Zero-Network Guarantee")

        recent_versions = [item["version"] for item in parsed["recentReleases"]]
        self.assertEqual(recent_versions, ["1.0.98", "1.0.97", "1.0.96"])

    def test_parse_checksums_and_colon_fingerprint(self) -> None:
        cert = gen.DEFAULT_PINNED_CERT_SHA256
        colon = gen.format_colon_fingerprint(cert)
        self.assertEqual(
            colon,
            "D2:8E:00:87:A0:A1:B0:8F:1E:5E:4C:E9:EB:39:F6:B8:89:44:68:C5:BA:21:CB:8B:DA:DC:1A:A0:2B:64:84:E6",
        )

        with tempfile.TemporaryDirectory() as tmp:
            sums = pathlib.Path(tmp) / "SHA256SUMS.txt"
            rel_hash = "a" * 64
            dbg_hash = "b" * 64
            sums.write_text(
                f"{rel_hash}  TRAISms-v1.0.99-release.apk\n"
                f"{dbg_hash}  TRAISms-v1.0.99-debug.apk\n",
                encoding="utf-8",
            )
            parsed = gen.parse_checksums_file(sums)
            self.assertEqual(parsed["TRAISms-v1.0.99-release.apk"], rel_hash)
            self.assertEqual(parsed["TRAISms-v1.0.99-debug.apk"], dbg_hash)

    def test_sync_html_fallback_escapes_script_closing_sequences(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            html_path = pathlib.Path(tmp) / "index.html"
            html_path.write_text(
                "<!doctype html><html><head>"
                "<title>Old</title>"
                '<meta name="description" content="old">'
                "</head><body>"
                f"{gen.FALLBACK_START_MARKER}\n"
                '<script id="release-data-fallback" type="application/json">{}</script>\n'
                f"{gen.FALLBACK_END_MARKER}"
                "</body></html>",
                encoding="utf-8",
            )
            data = {
                "version": "1.0.99",
                "versionCode": 100,
                "headline": "Test </script><script>alert(1)</script>",
            }
            changed = gen.sync_html_fallback(html_path, data)
            self.assertTrue(changed)
            updated = html_path.read_text(encoding="utf-8")
            self.assertIn("TRAISms v1.0.99", updated)
            self.assertNotIn("</script><script>alert(1)", updated)
            self.assertIn("<\\/script>", updated)

    def test_repo_docs_and_release_data_match_version_properties(self) -> None:
        ver, code = gen.parse_version_properties(REPO_ROOT / "version.properties")
        docs_dir = REPO_ROOT / "docs"
        data_path = docs_dir / "release-data.json"
        index_path = docs_dir / "index.html"

        self.assertTrue(data_path.is_file(), "docs/release-data.json must exist")
        self.assertTrue(index_path.is_file(), "docs/index.html must exist")
        self.assertTrue((docs_dir / ".nojekyll").is_file(), "docs/.nojekyll must exist")
        self.assertTrue((docs_dir / "icon.svg").is_file(), "docs/icon.svg must exist")

        data = json.loads(data_path.read_text(encoding="utf-8"))
        self.assertEqual(data["version"], ver)
        self.assertEqual(data["versionCode"], code)
        self.assertEqual(data["tag"], f"v{ver}")
        self.assertEqual(data["packageId"], "com.traisms.app")
        self.assertEqual(data["networkPermissions"], 0)
        self.assertEqual(data["signingCertSha256Hex"], gen.DEFAULT_PINNED_CERT_SHA256)
        self.assertTrue(data["whatsNew"], "whatsNew must not be empty")
        self.assertEqual(
            data["assets"]["releaseApk"]["name"], f"TRAISms-v{ver}-release.apk"
        )
        self.assertEqual(
            data["assets"]["debugApk"]["name"], f"TRAISms-v{ver}-debug.apk"
        )

        html_text = index_path.read_text(encoding="utf-8")
        self.assertIn(f"TRAISms v{ver}", html_text)
        self.assertIn(gen.FALLBACK_START_MARKER, html_text)
        self.assertIn(gen.FALLBACK_END_MARKER, html_text)
        self.assertIn("https://api.github.com/repos/ddastoor/TRAISms/releases/latest", html_text)
        self.assertIn(gen.DEFAULT_PINNED_CERT_SHA256, html_text)


if __name__ == "__main__":
    unittest.main()
