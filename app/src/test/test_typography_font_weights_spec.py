"""Typography guard: every FontWeight in Type.kt must load a font file that really has that weight.

v1.0.76 and earlier mapped one Regular .ttf to Normal/Medium/SemiBold/Bold. Compose then believed it had a real
bold face and never synthesised one, so every "Bold" heading in the app rendered Regular. This spec reads each
font's OS/2 usWeightClass straight from the .ttf (stdlib only) and checks it against the declared weight.
"""

import pathlib
import re
import struct
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[3]
TYPE_KT = ROOT / "app/src/main/java/com/example/ui/theme/Type.kt"
FONT_DIR = ROOT / "app/src/main/res/font"
LICENSE_DIR = ROOT / "app/src/main/assets/licenses"

WEIGHTS = {"Thin": 100, "ExtraLight": 200, "Light": 300, "Normal": 400, "Medium": 500,
           "SemiBold": 600, "Bold": 700, "ExtraBold": 800, "Black": 900}


def os2_weight_class(path: pathlib.Path) -> int:
    data = path.read_bytes()
    num_tables = struct.unpack(">H", data[4:6])[0]
    for i in range(num_tables):
        rec = data[12 + 16 * i: 28 + 16 * i]
        tag, _checksum, offset, _length = struct.unpack(">4sIII", rec)
        if tag == b"OS/2":
            return struct.unpack(">H", data[offset + 4: offset + 6])[0]
    raise AssertionError(f"{path.name} has no OS/2 table")


def has_glyph(path: pathlib.Path, codepoint: int) -> bool:
    """True if the font's format-4 Unicode cmap maps [codepoint] (BMP only; enough for the rupee sign)."""
    data = path.read_bytes()
    num_tables = struct.unpack(">H", data[4:6])[0]
    cmap_off = None
    for i in range(num_tables):
        tag, _c, offset, _l = struct.unpack(">4sIII", data[12 + 16 * i: 28 + 16 * i])
        if tag == b"cmap":
            cmap_off = offset
    assert cmap_off is not None
    n_sub = struct.unpack(">H", data[cmap_off + 2: cmap_off + 4])[0]
    for j in range(n_sub):
        platform, encoding, sub_off = struct.unpack(">HHI", data[cmap_off + 4 + 8 * j: cmap_off + 12 + 8 * j])
        base = cmap_off + sub_off
        if struct.unpack(">H", data[base: base + 2])[0] != 4 or (platform, encoding) not in ((3, 1), (0, 3), (0, 4)):
            continue
        seg_x2 = struct.unpack(">H", data[base + 6: base + 8])[0]
        ends = struct.unpack(f">{seg_x2 // 2}H", data[base + 14: base + 14 + seg_x2])
        starts = struct.unpack(f">{seg_x2 // 2}H", data[base + 16 + seg_x2: base + 16 + 2 * seg_x2])
        if any(s <= codepoint <= e for s, e in zip(starts, ends)):
            return True
    return False


class TypographyFontWeightsSpecTest(unittest.TestCase):

    def setUp(self):
        self.type_kt = TYPE_KT.read_text(encoding="utf-8")
        self.families = {}
        for fam, body in re.findall(r"val (\w+Family) = FontFamily\((.*?)\n\)", self.type_kt, re.S):
            self.families[fam] = re.findall(r"Font\(R\.font\.(\w+), FontWeight\.(\w+)\)", body)

    def test_both_families_declare_four_real_weights(self):
        self.assertEqual({"PlusJakartaFamily", "JetBrainsMonoFamily"}, set(self.families))
        for fam, fonts in self.families.items():
            weights = [w for _, w in fonts]
            self.assertEqual(["Normal", "Medium", "SemiBold", "Bold"], weights, fam)
            files = [f for f, _ in fonts]
            self.assertEqual(len(files), len(set(files)), f"{fam} maps one file to several weights")

    def test_each_declared_weight_matches_the_font_files_os2_weight(self):
        for fam, fonts in self.families.items():
            for res_name, weight in fonts:
                path = FONT_DIR / f"{res_name}.ttf"
                self.assertTrue(path.is_file(), f"missing {path.name}")
                self.assertEqual(WEIGHTS[weight], os2_weight_class(path), f"{fam}: {path.name} is not {weight}")

    def test_ui_font_has_rupee_sign_so_amounts_do_not_fall_back(self):
        for res_name, _ in self.families["PlusJakartaFamily"]:
            self.assertTrue(has_glyph(FONT_DIR / f"{res_name}.ttf", 0x20B9), f"{res_name} lacks U+20B9 (₹)")

    def test_labels_use_the_ui_font_and_monospace_is_reserved_for_codes(self):
        label_small = re.search(r"labelSmall = jakarta\(", self.type_kt)
        self.assertIsNotNone(label_small, "labelSmall must use Plus Jakarta (monospace made every label read like code)")
        self.assertNotIn("fontFamily = JetBrainsMonoFamily", self.type_kt)

    def test_time_picker_display_styles_are_defined(self):
        for slot in ("displayLarge", "displayMedium", "displaySmall"):
            self.assertIn(f"{slot} = jakarta(", self.type_kt)

    def test_ofl_licenses_ship_with_the_fonts(self):
        for name in ("OFL-PlusJakartaSans.txt", "OFL-JetBrainsMono.txt"):
            text = (LICENSE_DIR / name).read_text(encoding="utf-8")
            self.assertIn("SIL OPEN FONT LICENSE Version 1.1", text)
            self.assertIn("Copyright", text)


if __name__ == "__main__":
    unittest.main()
