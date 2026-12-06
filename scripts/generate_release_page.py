#!/usr/bin/env python3
"""Generate docs/release-data.json and sync fallback metadata into docs/index.html.

Reads version.properties, RELEASE_NOTES.md, and .github/workflows/release-apk.yml
(plus optional SHA256SUMS.txt / APK files) so the GitHub Pages latest-release
landing page stays deterministically in sync with every TRAISms release.
"""

from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import html
import json
import pathlib
import re
import subprocess
import sys
from typing import Any

REPO_OWNER = "ddastoor"
REPO_NAME = "TRAISms"
REPO_URL = f"https://github.com/{REPO_OWNER}/{REPO_NAME}"
PAGES_URL = f"https://{REPO_OWNER}.github.io/{REPO_NAME}/"
PACKAGE_ID = "com.traisms.app"
DEFAULT_PINNED_CERT_SHA256 = (
    "d28e0087a0a1b08f1e5e4ce9eb39f6b8894468c5ba21cb8bdadc1aa02b6484e6"
)

FALLBACK_START_MARKER = "<!-- RELEASE_DATA_START -->"
FALLBACK_END_MARKER = "<!-- RELEASE_DATA_END -->"


def parse_version_properties(path: pathlib.Path) -> tuple[str, int]:
    text = path.read_text(encoding="utf-8")
    name_match = re.search(r"(?m)^VERSION_NAME=([^\s#]+)\s*$", text)
    code_match = re.search(r"(?m)^VERSION_CODE=(\d+)\s*$", text)
    if not name_match or not code_match:
        raise ValueError(f"{path} must define VERSION_NAME and integer VERSION_CODE")
    return name_match.group(1), int(code_match.group(1))


def extract_pinned_cert_sha256(workflow_path: pathlib.Path) -> str:
    if not workflow_path.is_file():
        return DEFAULT_PINNED_CERT_SHA256
    text = workflow_path.read_text(encoding="utf-8")
    match = re.search(r"PINNED_RELEASE_CERT_SHA256:\s*'([0-9a-fA-F]{64})'", text)
    return match.group(1).lower() if match else DEFAULT_PINNED_CERT_SHA256


def format_colon_fingerprint(hex_digest: str) -> str:
    clean = re.sub(r"[^0-9a-fA-F]", "", hex_digest).upper()
    return ":".join(clean[i : i + 2] for i in range(0, len(clean), 2))


def parse_checksums_file(path: pathlib.Path) -> dict[str, str]:
    digests: dict[str, str] = {}
    if not path.is_file():
        return digests
    for raw_line in path.read_text(encoding="utf-8").splitlines():
        line = raw_line.strip()
        if not line:
            continue
        match = re.match(r"^([0-9a-fA-F]{64})\s+\*?(.+)$", line)
        if match:
            digests[pathlib.Path(match.group(2).strip()).name] = match.group(1).lower()
    return digests


def compute_file_sha256(path: pathlib.Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest().lower()


def _parse_bullet_groups(section_lines: list[str]) -> list[dict[str, Any]]:
    """Parse markdown bullet lists with bold category headers into structured items."""
    groups: list[dict[str, Any]] = []
    current: dict[str, Any] | None = None

    for raw_line in section_lines:
        stripped = raw_line.strip()
        if not stripped or stripped == "---":
            continue

        top_bullet = re.match(r"^(?:[-*]|\d+\.)\s+(.*)$", raw_line)
        sub_bullet = re.match(r"^\s{2,}(?:[-*]|\d+\.)\s+(.*)$", raw_line)

        if sub_bullet:
            text = sub_bullet.group(1).strip()
            if current is None:
                current = {"heading": "Highlights", "bullets": []}
                groups.append(current)
            current["bullets"].append(text)
            continue

        if top_bullet:
            content = top_bullet.group(1).strip()
            bold_head = re.match(r"^\*\*(.+?)\*\*:?\s*(.*)$", content)
            if bold_head:
                heading = bold_head.group(1).rstrip(":").strip()
                remainder = bold_head.group(2).strip()
                current = {"heading": heading, "bullets": []}
                if remainder:
                    current["bullets"].append(remainder)
                groups.append(current)
            else:
                if current is None:
                    current = {"heading": "Highlights", "bullets": []}
                    groups.append(current)
                current["bullets"].append(content)
            continue

        # Continuation line for previous bullet
        if current is not None and current["bullets"]:
            current["bullets"][-1] = f"{current['bullets'][-1]} {stripped}"

    return groups


def parse_release_notes(
    release_notes_text: str, version_name: str, max_recent: int = 5
) -> dict[str, Any]:
    """Extract headline, current version What's New groups, and recent release summaries."""
    headline = f"TRAISms v{version_name}"
    h1_match = re.search(r"(?m)^#\s+(.+)$", release_notes_text)
    if h1_match:
        headline = h1_match.group(1).strip()

    # Locate all "## What's New in vX.Y.Z..." sections
    section_pattern = re.compile(
        r"(?m)^##\s+What's New in v([0-9]+\.[0-9]+\.[0-9]+(?:-[A-Za-z0-9.]+)?)(.*)$"
    )
    matches = list(section_pattern.finditer(release_notes_text))

    whats_new: list[dict[str, Any]] = []
    recent_releases: list[dict[str, Any]] = []

    def slice_section(start_idx: int, end_idx: int) -> str:
        block = release_notes_text[start_idx:end_idx]
        # Stop at next horizontal rule or major heading (### Previous Highlights / ## ...)
        cut = re.search(r"(?m)^(?:---|##\s+|###\s+Previous Highlights)", block)
        if cut:
            block = block[: cut.start()]
        return block

    for idx, match in enumerate(matches):
        ver = match.group(1)
        next_start = matches[idx + 1].start() if idx + 1 < len(matches) else len(release_notes_text)
        body = slice_section(match.end(), next_start)
        groups = _parse_bullet_groups(body.splitlines())

        if ver == version_name and not whats_new:
            whats_new = groups
        elif ver != version_name and len(recent_releases) < max_recent:
            first_heading = groups[0]["heading"] if groups else f"TRAISms v{ver}"
            summary_points = [g["heading"] for g in groups[:3]]
            recent_releases.append(
                {
                    "version": ver,
                    "tag": f"v{ver}",
                    "title": first_heading,
                    "highlights": summary_points,
                    "url": f"{REPO_URL}/releases/tag/v{ver}",
                }
            )

    # Also mine top-level versioned entries under "### Previous Highlights" to fill recent_releases
    prev_match = re.search(r"(?m)^###\s+Previous Highlights\b.*$", release_notes_text)
    if prev_match and len(recent_releases) < max_recent:
        prev_block = release_notes_text[prev_match.end() :]
        stop_match = re.search(r"(?m)^##\s+", prev_block)
        if stop_match:
            prev_block = prev_block[: stop_match.start()]

        seen_versions = {version_name} | {r["version"] for r in recent_releases}
        entry_pattern = re.compile(
            r"(?m)^-\s+\*\*(.+?)\s+\(`v([0-9]+\.[0-9]+\.[0-9]+)`\):?\*\*"
        )
        for em in entry_pattern.finditer(prev_block):
            ver = em.group(2)
            if ver in seen_versions:
                continue
            seen_versions.add(ver)
            title = em.group(1).strip().rstrip(":")
            recent_releases.append(
                {
                    "version": ver,
                    "tag": f"v{ver}",
                    "title": title,
                    "highlights": [title],
                    "url": f"{REPO_URL}/releases/tag/v{ver}",
                }
            )
            if len(recent_releases) >= max_recent:
                break

    if not whats_new and matches:
        # Graceful fallback to the top-most What's New section
        first_body = slice_section(
            matches[0].end(),
            matches[1].start() if len(matches) > 1 else len(release_notes_text),
        )
        whats_new = _parse_bullet_groups(first_body.splitlines())

    return {
        "headline": headline,
        "whatsNew": whats_new,
        "recentReleases": recent_releases,
    }


def resolve_git_commit(repo_root: pathlib.Path) -> str:
    try:
        proc = subprocess.run(
            ["git", "rev-parse", "HEAD"],
            cwd=repo_root,
            capture_output=True,
            text=True,
            check=True,
        )
        return proc.stdout.strip()
    except Exception:
        return ""


def build_release_data(
    repo_root: pathlib.Path,
    version_name: str | None = None,
    version_code: int | None = None,
    checksums_path: pathlib.Path | None = None,
    release_apk_path: pathlib.Path | None = None,
    debug_apk_path: pathlib.Path | None = None,
    published_at: str | None = None,
    commit_sha: str | None = None,
) -> dict[str, Any]:
    prop_ver, prop_code = parse_version_properties(repo_root / "version.properties")
    ver = version_name or prop_ver
    code = version_code if version_code is not None else prop_code
    tag = f"v{ver}"

    cert_hex = extract_pinned_cert_sha256(
        repo_root / ".github" / "workflows" / "release-apk.yml"
    )
    cert_colon = format_colon_fingerprint(cert_hex)

    release_apk_name = f"TRAISms-v{ver}-release.apk"
    debug_apk_name = f"TRAISms-v{ver}-debug.apk"
    checksums_name = "SHA256SUMS.txt"

    checksums: dict[str, str] = {}
    if checksums_path and checksums_path.is_file():
        checksums.update(parse_checksums_file(checksums_path))

    release_size: int | None = None
    debug_size: int | None = None

    if release_apk_path and release_apk_path.is_file():
        release_size = release_apk_path.stat().st_size
        if release_apk_name not in checksums:
            checksums[release_apk_name] = compute_file_sha256(release_apk_path)

    if debug_apk_path and debug_apk_path.is_file():
        debug_size = debug_apk_path.stat().st_size
        if debug_apk_name not in checksums:
            checksums[debug_apk_name] = compute_file_sha256(debug_apk_path)

    notes_text = (repo_root / "RELEASE_NOTES.md").read_text(encoding="utf-8")
    parsed_notes = parse_release_notes(notes_text, ver)

    dl_base = f"{REPO_URL}/releases/download/{tag}"
    iso_published = published_at or dt.datetime.now(dt.timezone.utc).strftime(
        "%Y-%m-%dT%H:%M:%SZ"
    )
    resolved_commit = commit_sha if commit_sha is not None else resolve_git_commit(repo_root)

    return {
        "schemaVersion": 1,
        "appName": "TRAISms",
        "packageId": PACKAGE_ID,
        "version": ver,
        "versionCode": code,
        "tag": tag,
        "headline": parsed_notes["headline"],
        "publishedAt": iso_published,
        "commit": resolved_commit,
        "minSdk": "Android 7.0 (API 24)",
        "targetSdk": "Android 16 (API 36)",
        "networkPermissions": 0,
        "signingCertSha256Hex": cert_hex,
        "signingCertSha256Colon": cert_colon,
        "repoOwner": REPO_OWNER,
        "repoName": REPO_NAME,
        "repoUrl": REPO_URL,
        "pagesUrl": PAGES_URL,
        "releaseUrl": f"{REPO_URL}/releases/tag/{tag}",
        "latestReleaseUrl": f"{REPO_URL}/releases/latest",
        "allReleasesUrl": f"{REPO_URL}/releases",
        "assets": {
            "releaseApk": {
                "name": release_apk_name,
                "url": f"{dl_base}/{release_apk_name}",
                "sha256": checksums.get(release_apk_name, ""),
                "sizeBytes": release_size,
            },
            "debugApk": {
                "name": debug_apk_name,
                "url": f"{dl_base}/{debug_apk_name}",
                "sha256": checksums.get(debug_apk_name, ""),
                "sizeBytes": debug_size,
            },
            "checksums": {
                "name": checksums_name,
                "url": f"{dl_base}/{checksums_name}",
            },
        },
        "whatsNew": parsed_notes["whatsNew"],
        "recentReleases": parsed_notes["recentReleases"],
    }


def sync_html_fallback(index_html_path: pathlib.Path, data: dict[str, Any]) -> bool:
    """Update inline fallback JSON and version title/meta tags in docs/index.html."""
    if not index_html_path.is_file():
        return False

    content = index_html_path.read_text(encoding="utf-8")
    if FALLBACK_START_MARKER not in content or FALLBACK_END_MARKER not in content:
        raise ValueError(
            f"{index_html_path} is missing {FALLBACK_START_MARKER} / {FALLBACK_END_MARKER} markers"
        )

    # Escape "</" so closing </script> can never break out of the JSON script tag.
    safe_json = json.dumps(data, indent=2, ensure_ascii=False).replace("</", "<\\/")
    replacement = (
        f"{FALLBACK_START_MARKER}\n"
        f'  <script id="release-data-fallback" type="application/json">\n'
        f"{safe_json}\n"
        f"  </script>\n"
        f"  {FALLBACK_END_MARKER}"
    )

    pattern = re.compile(
        re.escape(FALLBACK_START_MARKER) + r"[\s\S]*?" + re.escape(FALLBACK_END_MARKER)
    )
    updated = pattern.sub(lambda _m: replacement, content, count=1)

    safe_ver = html.escape(data["version"], quote=True)
    updated = re.sub(
        r"<title>.*?</title>",
        f"<title>TRAISms v{safe_ver} — Latest Release &amp; Offline Android APK Download</title>",
        updated,
        count=1,
    )
    updated = re.sub(
        r'(<meta\s+name="description"\s+content=")[^"]*(")',
        rf"\g<1>Download TRAISms v{safe_ver} (versionCode {data['versionCode']}) — 100% offline, zero-network-permission, SQLCipher-encrypted Android SMS organizer APK with verified SHA-256 checksums.\g<2>",
        updated,
        count=1,
    )

    index_html_path.write_text(updated, encoding="utf-8")
    return True


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Generate docs/release-data.json and sync docs/index.html fallback metadata."
    )
    parser.add_argument(
        "--repo-root",
        type=pathlib.Path,
        default=pathlib.Path(__file__).resolve().parents[1],
        help="Repository root directory",
    )
    parser.add_argument("--version-name", default=None, help="Override VERSION_NAME")
    parser.add_argument("--version-code", type=int, default=None, help="Override VERSION_CODE")
    parser.add_argument("--checksums", type=pathlib.Path, default=None, help="Path to SHA256SUMS.txt")
    parser.add_argument("--release-apk", type=pathlib.Path, default=None, help="Path to release APK")
    parser.add_argument("--debug-apk", type=pathlib.Path, default=None, help="Path to debug APK")
    parser.add_argument("--published-at", default=None, help="ISO-8601 UTC publish timestamp")
    parser.add_argument("--commit", default=None, help="Git commit SHA")
    parser.add_argument(
        "--output-dir",
        type=pathlib.Path,
        default=None,
        help="Output docs directory (defaults to <repo-root>/docs)",
    )
    args = parser.parse_args(argv)

    repo_root = args.repo_root.resolve()
    docs_dir = (args.output_dir or (repo_root / "docs")).resolve()
    docs_dir.mkdir(parents=True, exist_ok=True)

    data = build_release_data(
        repo_root=repo_root,
        version_name=args.version_name,
        version_code=args.version_code,
        checksums_path=args.checksums,
        release_apk_path=args.release_apk,
        debug_apk_path=args.debug_apk,
        published_at=args.published_at,
        commit_sha=args.commit,
    )

    json_path = docs_dir / "release-data.json"
    json_path.write_text(
        json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
    )

    index_path = docs_dir / "index.html"
    synced_html = sync_html_fallback(index_path, data)

    print(
        f"Generated {json_path} for {data['tag']} (versionCode {data['versionCode']})"
        + (f" and synced {index_path}" if synced_html else "")
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
