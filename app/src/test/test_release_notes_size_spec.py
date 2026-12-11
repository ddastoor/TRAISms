"""RELEASE_NOTES.md becomes the GitHub release description, which GitHub caps at 125,000 characters.

v1.0.77's first release run failed with "HTTP 422: body is too long" once the file grew past the cap; older sections
now live in docs/RELEASE_HISTORY.md. Keep a wide margin for the table and checksums the workflow appends.
"""

import pathlib
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[3]
GITHUB_RELEASE_BODY_LIMIT = 125_000
WORKFLOW_APPENDIX_ALLOWANCE = 25_000


class ReleaseNotesSizeSpecTest(unittest.TestCase):

    def test_release_notes_fit_in_a_github_release_description(self):
        notes = (ROOT / "RELEASE_NOTES.md").read_text(encoding="utf-8")
        self.assertLess(
            len(notes),
            GITHUB_RELEASE_BODY_LIMIT - WORKFLOW_APPENDIX_ALLOWANCE,
            "RELEASE_NOTES.md is too long for a GitHub release: move older sections to docs/RELEASE_HISTORY.md",
        )

    def test_older_notes_are_archived_and_linked(self):
        notes = (ROOT / "RELEASE_NOTES.md").read_text(encoding="utf-8")
        self.assertIn("docs/RELEASE_HISTORY.md", notes)
        history = (ROOT / "docs/RELEASE_HISTORY.md").read_text(encoding="utf-8")
        self.assertGreaterEqual(history.count("## What's New in v"), 20, "older release sections belong here")


if __name__ == "__main__":
    unittest.main()
