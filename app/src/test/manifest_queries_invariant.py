"""Shared manifest invariant: no package-visibility <queries> except the on-device TTS engine.

Read Aloud needs `android.intent.action.TTS_SERVICE` visibility on Android 11+ (otherwise the TTS engine cannot be
bound and speech silently fails). That single intent is the only allowed <queries> entry; it is not a permission and
grants no network access. Any other <queries> content fails the specs that call this helper.
"""
from __future__ import annotations

import xml.etree.ElementTree as ET

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
ALLOWED_QUERY_INTENT_CHILDREN = [("action", "android.intent.action.TTS_SERVICE")]


def assert_only_tts_queries(testcase, manifest) -> None:
    """`manifest` may be the parsed root element or the raw AndroidManifest.xml text."""
    root = ET.fromstring(manifest) if isinstance(manifest, str) else manifest
    queries = root.findall("queries")
    testcase.assertLessEqual(len(queries), 1, "At most one <queries> element is allowed")
    if not queries:
        return
    children = list(queries[0])
    testcase.assertEqual(
        [child.tag for child in children],
        ["intent"],
        "<queries> may only contain the single TTS_SERVICE <intent>",
    )
    testcase.assertEqual(
        [(el.tag, el.attrib.get(f"{ANDROID_NS}name")) for el in children[0]],
        ALLOWED_QUERY_INTENT_CHILDREN,
        "<queries> may only declare android.intent.action.TTS_SERVICE",
    )
