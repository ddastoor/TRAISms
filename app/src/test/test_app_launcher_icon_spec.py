import math
import pathlib
import re
import unittest
import xml.etree.ElementTree as ET
from PIL import Image


REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]
APP_DIR = REPO_ROOT / "app"
MAIN_DIR = APP_DIR / "src" / "main"
RES_DIR = MAIN_DIR / "res"

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
AAPT_NS = "{http://schemas.android.com/aapt}"
TOOLS_NS = "{http://schemas.android.com/tools}"

PATH_TOKEN_RE = re.compile(r"[A-Za-z]|[-+]?(?:\d*\.\d+|\d+)(?:[eE][-+]?\d+)?")


def normalize_hex_color(value: str | None) -> str:
    if not value:
        return ""
    s = value.strip().upper()
    if len(s) == 9 and s.startswith("#FF"):
        return "#" + s[3:]
    return s


def _arc_endpoint_to_center_samples(
    x1: float,
    y1: float,
    rx: float,
    ry: float,
    phi_deg: float,
    large_arc: int,
    sweep: int,
    x2: float,
    y2: float,
    samples: int = 12,
) -> list[tuple[float, float]]:
    """Sample points along an SVG elliptical arc (W3C SVG F.6.5/F.6.6 parameterization)."""
    if (x1 == x2 and y1 == y2) or rx == 0.0 or ry == 0.0:
        return [(x2, y2)]

    rx = abs(rx)
    ry = abs(ry)
    phi = math.radians(phi_deg % 360.0)
    cos_phi = math.cos(phi)
    sin_phi = math.sin(phi)

    dx2 = (x1 - x2) / 2.0
    dy2 = (y1 - y2) / 2.0
    x1p = cos_phi * dx2 + sin_phi * dy2
    y1p = -sin_phi * dx2 + cos_phi * dy2

    lam = (x1p * x1p) / (rx * rx) + (y1p * y1p) / (ry * ry)
    if lam > 1.0:
        scale = math.sqrt(lam)
        rx *= scale
        ry *= scale

    num = max(0.0, (rx * rx * ry * ry) - (rx * rx * y1p * y1p) - (ry * ry * x1p * x1p))
    den = (rx * rx * y1p * y1p) + (ry * ry * x1p * x1p)
    factor = math.sqrt(num / den) if den > 0 else 0.0
    if large_arc == sweep:
        factor = -factor

    cxp = factor * (rx * y1p) / ry
    cyp = factor * -(ry * x1p) / rx

    cx = cos_phi * cxp - sin_phi * cyp + (x1 + x2) / 2.0
    cy = sin_phi * cxp + cos_phi * cyp + (y1 + y2) / 2.0

    def vec_angle(ux: float, uy: float, vx: float, vy: float) -> float:
        dot = ux * vx + uy * vy
        mag = math.hypot(ux, uy) * math.hypot(vx, vy)
        cos_v = max(-1.0, min(1.0, dot / mag)) if mag > 0 else 1.0
        ang = math.acos(cos_v)
        if ux * vy - uy * vx < 0:
            ang = -ang
        return ang

    theta1 = vec_angle(1.0, 0.0, (x1p - cxp) / rx, (y1p - cyp) / ry)
    dtheta = vec_angle((x1p - cxp) / rx, (y1p - cyp) / ry, (-x1p - cxp) / rx, (-y1p - cyp) / ry)
    if sweep == 0 and dtheta > 0:
        dtheta -= 2.0 * math.pi
    elif sweep == 1 and dtheta < 0:
        dtheta += 2.0 * math.pi

    pts: list[tuple[float, float]] = []
    for i in range(1, samples + 1):
        t = theta1 + dtheta * (i / samples)
        ct = rx * math.cos(t)
        st = ry * math.sin(t)
        px = cos_phi * ct - sin_phi * st + cx
        py = sin_phi * ct + cos_phi * st + cy
        pts.append((px, py))
    return pts


def sample_path_points(path_data: str) -> list[tuple[float, float]]:
    """Parse Android VectorDrawable / SVG pathData and return sampled (x, y) coordinates."""
    tokens = PATH_TOKEN_RE.findall(path_data)
    points: list[tuple[float, float]] = []
    idx = 0
    cmd = ""
    cx, cy = 0.0, 0.0
    sx, sy = 0.0, 0.0

    def is_num(pos: int) -> bool:
        return pos < len(tokens) and not tokens[pos].isalpha()

    while idx < len(tokens):
        if tokens[idx].isalpha():
            cmd = tokens[idx]
            idx += 1
            if cmd in ("Z", "z"):
                cx, cy = sx, sy
                points.append((cx, cy))
                continue
        if not cmd:
            raise AssertionError(f"Unexpected token {tokens[idx]} before command in pathData: {path_data}")

        if cmd in ("M", "m"):
            first = True
            while is_num(idx):
                nx = float(tokens[idx])
                ny = float(tokens[idx + 1])
                idx += 2
                if cmd == "m":
                    cx += nx
                    cy += ny
                else:
                    cx, cy = nx, ny
                if first:
                    sx, sy = cx, cy
                    first = False
                points.append((cx, cy))
                cmd = "l" if cmd == "m" else "L"
        elif cmd in ("L", "l", "T", "t"):
            while is_num(idx):
                nx = float(tokens[idx])
                ny = float(tokens[idx + 1])
                idx += 2
                if cmd in ("l", "t"):
                    cx += nx
                    cy += ny
                else:
                    cx, cy = nx, ny
                points.append((cx, cy))
        elif cmd in ("H", "h"):
            while is_num(idx):
                nx = float(tokens[idx])
                idx += 1
                cx = cx + nx if cmd == "h" else nx
                points.append((cx, cy))
        elif cmd in ("V", "v"):
            while is_num(idx):
                ny = float(tokens[idx])
                idx += 1
                cy = cy + ny if cmd == "v" else ny
                points.append((cx, cy))
        elif cmd in ("A", "a"):
            while is_num(idx):
                rx = float(tokens[idx])
                ry = float(tokens[idx + 1])
                x_rot = float(tokens[idx + 2])
                large_arc = int(float(tokens[idx + 3]))
                sweep = int(float(tokens[idx + 4]))
                nx = float(tokens[idx + 5])
                ny = float(tokens[idx + 6])
                idx += 7
                ex = cx + nx if cmd == "a" else nx
                ey = cy + ny if cmd == "a" else ny
                points.extend(
                    _arc_endpoint_to_center_samples(cx, cy, rx, ry, x_rot, large_arc, sweep, ex, ey)
                )
                cx, cy = ex, ey
        elif cmd in ("C", "c"):
            while is_num(idx):
                pts = [float(tokens[idx + k]) for k in range(6)]
                idx += 6
                if cmd == "c":
                    for k in range(0, 6, 2):
                        points.append((cx + pts[k], cy + pts[k + 1]))
                    cx += pts[4]
                    cy += pts[5]
                else:
                    for k in range(0, 6, 2):
                        points.append((pts[k], pts[k + 1]))
                    cx, cy = pts[4], pts[5]
        elif cmd in ("S", "s", "Q", "q"):
            while is_num(idx):
                pts = [float(tokens[idx + k]) for k in range(4)]
                idx += 4
                if cmd in ("s", "q"):
                    for k in range(0, 4, 2):
                        points.append((cx + pts[k], cy + pts[k + 1]))
                    cx += pts[2]
                    cy += pts[3]
                else:
                    for k in range(0, 4, 2):
                        points.append((pts[k], pts[k + 1]))
                    cx, cy = pts[2], pts[3]
        else:
            raise AssertionError(f"Unsupported path command {cmd} in pathData: {path_data}")

    return points


def path_bbox(points: list[tuple[float, float]]) -> tuple[float, float, float, float]:
    xs = [p[0] for p in points]
    ys = [p[1] for p in points]
    return min(xs), min(ys), max(xs), max(ys)


class AppLauncherIconSpecTest(unittest.TestCase):
    """Spec-anchored checks for TRAISms Smart Stack launcher icon & legacy mipmap rasters."""

    def test_manifest_declares_launcher_and_round_launcher_icons_with_offline_permissions(self) -> None:
        manifest_path = MAIN_DIR / "AndroidManifest.xml"
        self.assertTrue(manifest_path.is_file(), "AndroidManifest.xml is missing")
        root = ET.parse(manifest_path).getroot()

        app = root.find("application")
        self.assertIsNotNone(app, "<application> missing in AndroidManifest.xml")
        assert app is not None
        self.assertEqual(app.attrib.get(f"{ANDROID_NS}icon"), "@mipmap/ic_launcher")
        self.assertEqual(app.attrib.get(f"{ANDROID_NS}roundIcon"), "@mipmap/ic_launcher_round")

        removed_perms = {
            el.attrib.get(f"{ANDROID_NS}name"): el.attrib.get(f"{TOOLS_NS}node")
            for el in root.findall("uses-permission")
        }
        self.assertEqual(removed_perms.get("android.permission.INTERNET"), "remove")
        self.assertEqual(removed_perms.get("android.permission.ACCESS_NETWORK_STATE"), "remove")

    def test_adaptive_icon_xmls_declare_background_foreground_and_monochrome(self) -> None:
        for name in ("ic_launcher.xml", "ic_launcher_round.xml"):
            xml_path = RES_DIR / "mipmap-anydpi-v26" / name
            self.assertTrue(xml_path.is_file(), f"Missing {xml_path}")
            root = ET.parse(xml_path).getroot()
            self.assertEqual(root.tag, "adaptive-icon", f"{name} must use <adaptive-icon>")

            bg = root.find("background")
            fg = root.find("foreground")
            mono = root.find("monochrome")

            self.assertIsNotNone(bg, f"{name} missing <background>")
            self.assertIsNotNone(fg, f"{name} missing <foreground>")
            self.assertIsNotNone(mono, f"{name} missing <monochrome>")
            assert bg is not None and fg is not None and mono is not None

            self.assertEqual(bg.attrib.get(f"{ANDROID_NS}drawable"), "@drawable/ic_launcher_background")
            self.assertEqual(fg.attrib.get(f"{ANDROID_NS}drawable"), "@drawable/ic_launcher_foreground")
            self.assertEqual(mono.attrib.get(f"{ANDROID_NS}drawable"), "@drawable/ic_launcher_monochrome")

    def test_launcher_background_vector_gradient(self) -> None:
        bg_path = RES_DIR / "drawable" / "ic_launcher_background.xml"
        self.assertTrue(bg_path.is_file(), f"Missing {bg_path}")
        root = ET.parse(bg_path).getroot()

        self.assertEqual(root.tag, "vector")
        self.assertEqual(root.attrib.get(f"{ANDROID_NS}width"), "108dp")
        self.assertEqual(root.attrib.get(f"{ANDROID_NS}height"), "108dp")
        self.assertEqual(root.attrib.get(f"{ANDROID_NS}viewportWidth"), "108")
        self.assertEqual(root.attrib.get(f"{ANDROID_NS}viewportHeight"), "108")

        allowed_tags = {"vector", "path", "group", "clip-path", f"{AAPT_NS}attr", "gradient", "item"}
        for elem in root.iter():
            self.assertIn(elem.tag, allowed_tags, f"Disallowed tag <{elem.tag}> in ic_launcher_background.xml")

        gradient = root.find(f".//{AAPT_NS}attr[@name='android:fillColor']/gradient")
        self.assertIsNotNone(gradient, "ic_launcher_background.xml must define aapt <gradient>")
        assert gradient is not None

        self.assertEqual(gradient.attrib.get(f"{ANDROID_NS}type"), "linear")
        self.assertEqual(float(gradient.attrib.get(f"{ANDROID_NS}startX", "-1")), 0.0)
        self.assertEqual(float(gradient.attrib.get(f"{ANDROID_NS}startY", "-1")), 0.0)
        self.assertEqual(float(gradient.attrib.get(f"{ANDROID_NS}endX", "-1")), 108.0)
        self.assertEqual(float(gradient.attrib.get(f"{ANDROID_NS}endY", "-1")), 108.0)

        items = gradient.findall("item")
        self.assertEqual(len(items), 2)
        stops = {
            float(item.attrib.get(f"{ANDROID_NS}offset", "-1")): normalize_hex_color(
                item.attrib.get(f"{ANDROID_NS}color")
            )
            for item in items
        }
        self.assertEqual(stops.get(0.0), "#1E3A8A")
        self.assertEqual(stops.get(1.0), "#4F46E5")

    def test_launcher_foreground_vector_geometry_palette_and_safe_zone(self) -> None:
        fg_path = RES_DIR / "drawable" / "ic_launcher_foreground.xml"
        self.assertTrue(fg_path.is_file(), f"Missing {fg_path}")
        root = ET.parse(fg_path).getroot()

        self.assertEqual(root.tag, "vector")
        self.assertEqual(root.attrib.get(f"{ANDROID_NS}width"), "108dp")
        self.assertEqual(root.attrib.get(f"{ANDROID_NS}height"), "108dp")
        self.assertEqual(root.attrib.get(f"{ANDROID_NS}viewportWidth"), "108")
        self.assertEqual(root.attrib.get(f"{ANDROID_NS}viewportHeight"), "108")

        allowed_tags = {"vector", "path", "group", "clip-path"}
        for elem in root.iter():
            self.assertIn(elem.tag, allowed_tags, f"Invalid VectorDrawable tag <{elem.tag}> in ic_launcher_foreground.xml")

        paths = root.findall(".//path")
        self.assertEqual(len(paths), 7, "Smart Stack foreground must have 7 vector <path> layers")

        for p in paths:
            d = p.attrib.get(f"{ANDROID_NS}pathData", "")
            self.assertTrue(d.strip())
            pts = sample_path_points(d)
            stroke_pad = float(p.attrib.get(f"{ANDROID_NS}strokeWidth", "0") or "0") / 2.0
            for px, py in pts:
                dist = math.hypot(px - 54.0, py - 54.0) + stroke_pad
                self.assertLessEqual(
                    dist,
                    30.0,
                    f"Foreground coordinate ({px:.2f}, {py:.2f}) with stroke pad {stroke_pad} exceeds 30dp safe radius ({dist:.2f})",
                )

        # Layer 1: Bottom pane
        self.assertEqual(normalize_hex_color(paths[0].attrib.get(f"{ANDROID_NS}fillColor")), "#93C5FD")
        self.assertAlmostEqual(float(paths[0].attrib.get(f"{ANDROID_NS}fillAlpha", "0")), 0.45, places=2)
        for got, exp in zip(path_bbox(sample_path_points(paths[0].attrib[f"{ANDROID_NS}pathData"])), (36.7, 60.7, 71.3, 70.0)):
            self.assertAlmostEqual(got, exp, places=2)

        # Layer 2: Middle pane
        self.assertEqual(normalize_hex_color(paths[1].attrib.get(f"{ANDROID_NS}fillColor")), "#BFDBFE")
        self.assertAlmostEqual(float(paths[1].attrib.get(f"{ANDROID_NS}fillAlpha", "0")), 0.75, places=2)
        for got, exp in zip(path_bbox(sample_path_points(paths[1].attrib[f"{ANDROID_NS}pathData"])), (34.7, 49.3, 73.3, 60.0)):
            self.assertAlmostEqual(got, exp, places=2)

        # Layer 3: Top primary message card + speech tail
        self.assertEqual(normalize_hex_color(paths[2].attrib.get(f"{ANDROID_NS}fillColor")), "#FFFFFF")
        top_pts = sample_path_points(paths[2].attrib[f"{ANDROID_NS}pathData"])
        for got, exp in zip(path_bbox(top_pts), (32.7, 35.3, 75.3, 56.0)):
            self.assertAlmostEqual(got, exp, places=2)
        self.assertTrue(any(abs(x - 39.3) < 0.05 and abs(y - 56.0) < 0.05 for x, y in top_pts))

        # Layer 4: Header bar
        self.assertEqual(normalize_hex_color(paths[3].attrib.get(f"{ANDROID_NS}fillColor")), "#1E3A8A")
        for got, exp in zip(path_bbox(sample_path_points(paths[3].attrib[f"{ANDROID_NS}pathData"])), (38.0, 40.7, 56.7, 43.4)):
            self.assertAlmostEqual(got, exp, places=2)

        # Layer 5: Subtitle bar
        self.assertEqual(normalize_hex_color(paths[4].attrib.get(f"{ANDROID_NS}fillColor")), "#6366F1")
        for got, exp in zip(path_bbox(sample_path_points(paths[4].attrib[f"{ANDROID_NS}pathData"])), (38.0, 45.3, 50.0, 47.7)):
            self.assertAlmostEqual(got, exp, places=2)

        # Layer 6: Amber-gold verified/OTP badge circle
        self.assertEqual(normalize_hex_color(paths[5].attrib.get(f"{ANDROID_NS}fillColor")), "#FBBF24")
        for got, exp in zip(path_bbox(sample_path_points(paths[5].attrib[f"{ANDROID_NS}pathData"])), (63.1, 39.1, 71.5, 47.5)):
            self.assertAlmostEqual(got, exp, places=2)

        # Layer 7: Checkmark stroke
        self.assertEqual(normalize_hex_color(paths[6].attrib.get(f"{ANDROID_NS}strokeColor")), "#1E3A8A")
        self.assertAlmostEqual(float(paths[6].attrib.get(f"{ANDROID_NS}strokeWidth", "0")), 1.5, places=2)
        self.assertEqual(paths[6].attrib.get(f"{ANDROID_NS}strokeLineCap"), "round")
        self.assertEqual(paths[6].attrib.get(f"{ANDROID_NS}strokeLineJoin"), "round")
        check_pts = sample_path_points(paths[6].attrib[f"{ANDROID_NS}pathData"])
        self.assertEqual(len(check_pts), 3)
        for (gx, gy), (ex, ey) in zip(check_pts, [(65.6, 43.3), (66.9, 44.7), (69.4, 42.0)]):
            self.assertAlmostEqual(gx, ex, places=2)
            self.assertAlmostEqual(gy, ey, places=2)

    def test_launcher_monochrome_vector_silhouette_and_evenodd_cutouts(self) -> None:
        mono_path = RES_DIR / "drawable" / "ic_launcher_monochrome.xml"
        self.assertTrue(mono_path.is_file(), f"Missing {mono_path}")
        root = ET.parse(mono_path).getroot()

        self.assertEqual(root.tag, "vector")
        self.assertEqual(root.attrib.get(f"{ANDROID_NS}width"), "108dp")
        self.assertEqual(root.attrib.get(f"{ANDROID_NS}height"), "108dp")
        self.assertEqual(root.attrib.get(f"{ANDROID_NS}viewportWidth"), "108")
        self.assertEqual(root.attrib.get(f"{ANDROID_NS}viewportHeight"), "108")

        allowed_tags = {"vector", "path", "group", "clip-path"}
        for elem in root.iter():
            self.assertIn(elem.tag, allowed_tags, f"Invalid VectorDrawable tag <{elem.tag}> in ic_launcher_monochrome.xml")

        paths = root.findall(".//path")
        self.assertEqual(len(paths), 3, "Monochrome icon should have bottom pane, middle pane, and evenOdd top silhouette")

        for p in paths:
            self.assertEqual(normalize_hex_color(p.attrib.get(f"{ANDROID_NS}fillColor")), "#FFFFFF")
            pts = sample_path_points(p.attrib.get(f"{ANDROID_NS}pathData", ""))
            for px, py in pts:
                self.assertLessEqual(math.hypot(px - 54.0, py - 54.0), 30.0)

        self.assertAlmostEqual(float(paths[0].attrib.get(f"{ANDROID_NS}fillAlpha", "0")), 0.45, places=2)
        self.assertAlmostEqual(float(paths[1].attrib.get(f"{ANDROID_NS}fillAlpha", "0")), 0.75, places=2)
        self.assertEqual(paths[2].attrib.get(f"{ANDROID_NS}fillType"), "evenOdd")

        silhouette_data = paths[2].attrib.get(f"{ANDROID_NS}pathData", "")
        self.assertGreaterEqual(silhouette_data.count("M"), 5)
        self.assertGreaterEqual(silhouette_data.count("Z"), 5)

    def test_legacy_mipmap_rasters_and_notification_small_icon_untouched(self) -> None:
        expected_densities = {
            "mdpi": 48,
            "hdpi": 72,
            "xhdpi": 96,
            "xxhdpi": 144,
            "xxxhdpi": 192,
        }

        for density, expected_px in expected_densities.items():
            mipmap_dir = RES_DIR / f"mipmap-{density}"
            self.assertTrue(mipmap_dir.is_dir(), f"Missing {mipmap_dir}")
            files = sorted(p.name for p in mipmap_dir.iterdir() if p.is_file())
            self.assertEqual(
                files,
                ["ic_launcher.png", "ic_launcher_round.png"],
                f"Unexpected files or duplicate extension collisions in {mipmap_dir}: {files}",
            )

            for fname in files:
                img_path = mipmap_dir / fname
                with Image.open(img_path) as im:
                    self.assertEqual(im.format, "PNG", f"{img_path} must be a PNG")
                    self.assertEqual(im.size, (expected_px, expected_px), f"{img_path} size mismatch")
                    self.assertEqual(im.mode, "RGBA", f"{img_path} must be RGBA")
                    self.assertEqual(im.getpixel((0, 0))[3], 0, f"{img_path} corner should be transparent")

                    pixels = list(im.getdata())
                    blue_bg = sum(1 for r, g, b, a in pixels if a > 240 and b > 130 and b > r + 40 and b > g + 40)
                    white_card = sum(1 for r, g, b, a in pixels if a > 240 and r > 240 and g > 240 and b > 240)
                    gold_badge = sum(1 for r, g, b, a in pixels if a > 240 and r > 210 and 155 < g < 220 and b < 80)

                    self.assertGreater(blue_bg, 0, f"{img_path} missing Sapphire/Indigo pixels")
                    self.assertGreater(white_card, 0, f"{img_path} missing white card pixels")
                    self.assertGreater(gold_badge, 0, f"{img_path} missing gold badge pixels")

        # Orphaned legacy launcher JPEG must stay removed
        self.assertFalse(
            (RES_DIR / "drawable" / "img_traisms_icon_1795444372983.jpg").exists(),
            "Legacy orphaned launcher JPEG should remain deleted",
        )

        # Status bar smallIcon ic_stat_traisms must remain untouched 24dp monochrome vector
        stat_icon = RES_DIR / "drawable" / "ic_stat_traisms.xml"
        self.assertTrue(stat_icon.is_file(), "ic_stat_traisms.xml must remain intact")
        stat_root = ET.parse(stat_icon).getroot()
        self.assertEqual(stat_root.tag, "vector")
        self.assertEqual(stat_root.attrib.get(f"{ANDROID_NS}width"), "24dp")
        self.assertEqual(stat_root.attrib.get(f"{ANDROID_NS}height"), "24dp")
        stat_paths = stat_root.findall("path")
        self.assertEqual(len(stat_paths), 1)
        self.assertEqual(stat_paths[0].attrib.get(f"{ANDROID_NS}fillColor"), "#FFFFFFFF")

        notif_helper = (MAIN_DIR / "java" / "com" / "example" / "data" / "sms" / "SmsNotificationHelper.kt").read_text(
            encoding="utf-8"
        )
        self.assertIn(".setSmallIcon(R.drawable.ic_stat_traisms)", notif_helper)


if __name__ == "__main__":
    unittest.main()
