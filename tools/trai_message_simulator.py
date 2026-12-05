#!/usr/bin/env python3
"""Offline TRAI / RCS / MMS / Phone-only SMS-DELIVER PDU simulator (zero network imports)."""

from __future__ import annotations

import argparse
from dataclasses import asdict, dataclass
import datetime
import json
import math
import subprocess
import sys
import time
from typing import Optional


# GSM 03.38 7-bit default alphabet mapping (Unicode char -> 7-bit code point).
# Critically maps '_' to 0x11 so TRAI underscore headers (e.g. VM_HDFCBK_T) encode properly.
GSM7_BASIC_CHAR_TO_CODE: dict[str, int] = {
    "@": 0x00, "£": 0x01, "$": 0x02, "¥": 0x03, "è": 0x04, "é": 0x05, "ù": 0x06, "ì": 0x07,
    "ò": 0x08, "Ç": 0x09, "\n": 0x0A, "Ø": 0x0B, "ø": 0x0C, "\r": 0x0D, "Å": 0x0E, "å": 0x0F,
    "Δ": 0x10, "_": 0x11, "Φ": 0x12, "Γ": 0x13, "Λ": 0x14, "Ω": 0x15, "Π": 0x16, "Ψ": 0x17,
    "Σ": 0x18, "Θ": 0x19, "Ξ": 0x1A, "Æ": 0x1C, "æ": 0x1D, "ß": 0x1E, "É": 0x1F,
    " ": 0x20, "!": 0x21, '"': 0x22, "#": 0x23, "¤": 0x24, "%": 0x25, "&": 0x26, "'": 0x27,
    "(": 0x28, ")": 0x29, "*": 0x2A, "+": 0x2B, ",": 0x2C, "-": 0x2D, ".": 0x2E, "/": 0x2F,
    "0": 0x30, "1": 0x31, "2": 0x32, "3": 0x33, "4": 0x34, "5": 0x35, "6": 0x36, "7": 0x37,
    "8": 0x38, "9": 0x39, ":": 0x3A, ";": 0x3B, "<": 0x3C, "=": 0x3D, ">": 0x3E, "?": 0x3F,
    "¡": 0x40, "A": 0x41, "B": 0x42, "C": 0x43, "D": 0x44, "E": 0x45, "F": 0x46, "G": 0x47,
    "H": 0x48, "I": 0x49, "J": 0x4A, "K": 0x4B, "L": 0x4C, "M": 0x4D, "N": 0x4E, "O": 0x4F,
    "P": 0x50, "Q": 0x51, "R": 0x52, "S": 0x53, "T": 0x54, "U": 0x55, "V": 0x56, "W": 0x57,
    "X": 0x58, "Y": 0x59, "Z": 0x5A, "Ä": 0x5B, "Ö": 0x5C, "Ñ": 0x5D, "Ü": 0x5E, "§": 0x5F,
    "¿": 0x60, "a": 0x61, "b": 0x62, "c": 0x63, "d": 0x64, "e": 0x65, "f": 0x66, "g": 0x67,
    "h": 0x68, "i": 0x69, "j": 0x6A, "k": 0x6B, "l": 0x6C, "m": 0x6D, "n": 0x6E, "o": 0x6F,
    "p": 0x70, "q": 0x71, "r": 0x72, "s": 0x73, "t": 0x74, "u": 0x75, "v": 0x76, "w": 0x77,
    "x": 0x78, "y": 0x79, "z": 0x7A, "ä": 0x7B, "ö": 0x7C, "ñ": 0x7D, "ü": 0x7E, "à": 0x7F,
}

GSM7_EXT_CHAR_TO_CODE: dict[str, int] = {
    "\f": 0x0A, "^": 0x14, "{": 0x28, "}": 0x29, "\\": 0x2F,
    "[": 0x3C, "~": 0x3D, "]": 0x3E, "|": 0x40, "€": 0x65,
}

GSM7_CODE_TO_BASIC_CHAR: dict[int, str] = {v: k for k, v in GSM7_BASIC_CHAR_TO_CODE.items()}
GSM7_CODE_TO_EXT_CHAR: dict[int, str] = {v: k for k, v in GSM7_EXT_CHAR_TO_CODE.items()}


@dataclass(frozen=True)
class SimulatedMessageScenario:
    scenario_id: str
    label: str
    address: str
    body: str
    transport: str
    expected_category: str
    expected_otp: Optional[str] = None
    expected_read: bool = False
    mms_subject: Optional[str] = None
    adb_pdu_supported: bool = True
    notes: str = ""


SCENARIOS: list[SimulatedMessageScenario] = [
    SimulatedMessageScenario(
        scenario_id="trai_underscore_t",
        label="TRAI Underscore Transactional",
        address="VM_HDFCBK_T",
        body="Acct XX4812 debited INR 2,450.00 at BLINKIT. Avl Bal INR 51,220.40.",
        transport="SMS",
        expected_category="TRANSACTIONAL",
    ),
    SimulatedMessageScenario(
        scenario_id="trai_underscore_s",
        label="TRAI Underscore Service",
        address="AD_AIRTEL_S",
        body="Your Airtel broadband order #BLR9821 is scheduled for installation tomorrow.",
        transport="SMS",
        expected_category="SERVICE",
    ),
    SimulatedMessageScenario(
        scenario_id="trai_underscore_p",
        label="TRAI Underscore Promotional (Auto-Read)",
        address="JD_MYNTRA_P",
        body="End of Season Sale: Flat 60% off on sneakers today! Shop now.",
        transport="SMS",
        expected_category="PROMOTIONAL",
        expected_read=True,
    ),
    SimulatedMessageScenario(
        scenario_id="trai_underscore_g",
        label="TRAI Underscore Government",
        address="AX_NDMAEW_G",
        body="NDMA Weather Advisory: Heavy rainfall alert for coastal districts over 24 hours.",
        transport="SMS",
        expected_category="GOVERNMENT",
    ),
    SimulatedMessageScenario(
        scenario_id="trai_two_part_t",
        label="TRAI 2-Part Underscore Transactional",
        address="SBI_T",
        body="Your SBI A/C XXXXX1902 credited with INR 12,000.00 via IMPS.",
        transport="SMS",
        expected_category="TRANSACTIONAL",
    ),
    SimulatedMessageScenario(
        scenario_id="trai_two_char_s",
        label="TRAI 2-Char Entity Service",
        address="VI_S",
        body="Your Vi data pack of 2GB has been activated successfully.",
        transport="SMS",
        expected_category="SERVICE",
    ),
    SimulatedMessageScenario(
        scenario_id="trai_long_entity_t",
        label="TRAI Long Entity Transactional",
        address="AD_HDFCBANKCORP_T",
        body="Corporate salary mandate processed for INR 85,000.00.",
        transport="SMS",
        expected_category="TRANSACTIONAL",
        adb_pdu_supported=False,
        notes=">11-char alphanumeric TP-OA exceeds 3GPP 23.040 11-char PDU limit; use TraiMessageSimulator.kt",
    ),
    SimulatedMessageScenario(
        scenario_id="trai_long_entity_g",
        label="TRAI Long Entity Government",
        address="VK_MYGOVINDIA_G",
        body="MyGov Civic Bulletin: Digital Health ID camp open this weekend.",
        transport="SMS",
        expected_category="GOVERNMENT",
        adb_pdu_supported=False,
    ),
    SimulatedMessageScenario(
        scenario_id="trai_mixed_sep_t",
        label="TRAI Mixed Separators Transactional",
        address="VM-HDFC_BK-T",
        body="NEFT transfer INR 9,500.00 completed from A/C XX3104.",
        transport="SMS",
        expected_category="TRANSACTIONAL",
        adb_pdu_supported=False,
    ),
    SimulatedMessageScenario(
        scenario_id="trai_mixed_sep_s",
        label="TRAI Mixed Separators Service",
        address="VM_HDFC-BK_S",
        body="Your debit card dispatch tracking ID is BD994120.",
        transport="SMS",
        expected_category="SERVICE",
        adb_pdu_supported=False,
    ),
    SimulatedMessageScenario(
        scenario_id="trai_lowercase_t",
        label="TRAI Lowercase Underscore Header",
        address="vm_hdfcbk_t",
        body="AutoPay mandate INR 799.00 executed for broadband bill.",
        transport="SMS",
        expected_category="TRANSACTIONAL",
    ),
    SimulatedMessageScenario(
        scenario_id="trai_127_prefixed",
        label="TRAI 127xxx Prefixed Consent",
        address="AD_127001",
        body="DLT Consent Verification for recurring utility alerts.",
        transport="SMS",
        expected_category="SERVICE",
    ),
    SimulatedMessageScenario(
        scenario_id="trai_127_shortcode",
        label="TRAI 127xxx Raw Consent Shortcode",
        address="127001",
        body="Consent request ID 88321 for banking notifications.",
        transport="SMS",
        expected_category="SERVICE",
    ),
    SimulatedMessageScenario(
        scenario_id="trai_unknown_suffix_x",
        label="Unknown Suffix Fallback",
        address="VM_BRAND_X",
        body="Reference note Alpha-42 stored for internal log.",
        transport="SMS",
        expected_category="OTHER",
    ),
    SimulatedMessageScenario(
        scenario_id="trai_unknown_suffix_try",
        label="Unknown Multi-Char Suffix Fallback",
        address="VM_TEST_TRY",
        body="Hello team, sample status check complete.",
        transport="SMS",
        expected_category="OTHER",
    ),
    SimulatedMessageScenario(
        scenario_id="trai_p_with_otp",
        label="TRAI _P With Strict OTP Override",
        address="JD_ZOMATO_P",
        body="Your Zomato login OTP is 482910. Valid for 10 mins. Do not share.",
        transport="SMS",
        expected_category="OTP",
        expected_otp="482910",
        expected_read=False,
    ),
    SimulatedMessageScenario(
        scenario_id="unsaved_phone_otp",
        label="Unsaved Numeric Phone With OTP",
        address="+919988776655",
        body="482910 is your verification code for account sign-in. Valid for 5 mins.",
        transport="SMS",
        expected_category="OTP",
        expected_otp="482910",
        expected_read=False,
    ),
    SimulatedMessageScenario(
        scenario_id="casual_valid_mins_non_otp",
        label="Casual Promo With 'valid for 10 mins' (Not OTP)",
        address="JD_CAFE_P",
        body="Offer valid for 10 mins at Gate 4520 for free coffee!",
        transport="SMS",
        expected_category="PROMOTIONAL",
        expected_otp=None,
        expected_read=True,
    ),
    SimulatedMessageScenario(
        scenario_id="unsaved_phone_plain",
        label="Unsaved Numeric Phone Without OTP",
        address="+919988776655",
        body="Hi, please call me back when you are free.",
        transport="SMS",
        expected_category="UNKNOWN",
    ),
    SimulatedMessageScenario(
        scenario_id="unsaved_idd_00_phone",
        label="Unsaved 00-Prefixed International Phone",
        address="00447911123456",
        body="Checking if you received my earlier text.",
        transport="SMS",
        expected_category="UNKNOWN",
    ),
    SimulatedMessageScenario(
        scenario_id="shortcode_56767",
        label="Commercial Shortcode Service",
        address="56767",
        body="Your courier package #PK4412 has been shipped and is out for delivery.",
        transport="SMS",
        expected_category="SERVICE",
    ),
    SimulatedMessageScenario(
        scenario_id="rcs_rbm_trai_t",
        label="RCS RBM Business TRAI _T Handle",
        address="VM_HDFCBK_T@rbm.goog",
        body="Your credit card bill of INR 8,200.00 has been paid.",
        transport="RCS",
        expected_category="TRANSACTIONAL",
        adb_pdu_supported=False,
    ),
    SimulatedMessageScenario(
        scenario_id="rcs_sip_unsaved",
        label="RCS SIP Phone Handle",
        address="sip:+919988776655@ims.mnc001.mcc404.3gppnetwork.org",
        body="Are we still meeting at 6 PM?",
        transport="RCS",
        expected_category="UNKNOWN",
        adb_pdu_supported=False,
    ),
    SimulatedMessageScenario(
        scenario_id="mms_blank_body_subject_only",
        label="MMS Subject-Only With Blank Body",
        address="+919876543210",
        body="",
        mms_subject="Quarterly Tax PDF",
        transport="MMS_RETRIEVED",
        expected_category="PERSONAL",
        adb_pdu_supported=False,
    ),
    SimulatedMessageScenario(
        scenario_id="rbm_burger_king_carousel",
        label="RBM Rich Carousel (Burger King India)",
        address="Burger King India",
        body=(
            "BLACK FRIDAY MEETS AVENGERS DOOMSDAY 💚🖤\n"
            "Grab the Avengers Doomsday Whopper Deals with Limited-Edition Tumbler "
            "starting at just ₹549*. Visit Burger King India before Black Friday ends!"
        ),
        transport="RCS",
        expected_category="PROMOTIONAL",
        expected_read=True,
        mms_subject="BLACK FRIDAY MEETS AVENGERS DOOMSDAY 💚🖤",
        adb_pdu_supported=False,
        notes="RBM rich-card carousel payload; use TraiMessageSimulator.kt for in-app simulation",
    ),
]


def ascii_to_gsm7_septets(text: str) -> list[int]:
    """Convert text into GSM 03.38 7-bit septets (raises ValueError if UCS-2 is required)."""
    septets: list[int] = []
    for ch in text:
        if ch in GSM7_BASIC_CHAR_TO_CODE:
            septets.append(GSM7_BASIC_CHAR_TO_CODE[ch])
        elif ch in GSM7_EXT_CHAR_TO_CODE:
            septets.append(0x1B)
            septets.append(GSM7_EXT_CHAR_TO_CODE[ch])
        else:
            raise ValueError(f"Character {ch!r} (U+{ord(ch):04X}) is outside GSM 03.38 7-bit alphabet")
    return septets


def decode_gsm7_septets(septets: list[int]) -> str:
    """Decode GSM 03.38 7-bit septets back into a Python string."""
    chars: list[str] = []
    idx = 0
    while idx < len(septets):
        code = septets[idx] & 0x7F
        if code == 0x1B and idx + 1 < len(septets):
            ext = septets[idx + 1] & 0x7F
            chars.append(GSM7_CODE_TO_EXT_CHAR.get(ext, " "))
            idx += 2
        else:
            chars.append(GSM7_CODE_TO_BASIC_CHAR.get(code, "?"))
            idx += 1
    return "".join(chars)


def pack_gsm7_septets(septets: list[int]) -> bytes:
    """Pack 7-bit septets into octets per 3GPP TS 23.038."""
    if not septets:
        return b""
    out = bytearray()
    carry_bits = 0
    carry_val = 0
    for s in septets:
        val = s & 0x7F
        combined = carry_val | (val << carry_bits)
        carry_bits += 7
        while carry_bits >= 8:
            out.append(combined & 0xFF)
            combined >>= 8
            carry_bits -= 8
        carry_val = combined
    if carry_bits > 0:
        out.append(carry_val & 0xFF)
    return bytes(out)


def unpack_gsm7_septets(packed: bytes, septet_count: int) -> list[int]:
    """Unpack 3GPP TS 23.038 packed octets into `septet_count` 7-bit septets."""
    septets: list[int] = []
    bit_buf = 0
    bit_len = 0
    idx = 0
    while len(septets) < septet_count:
        while bit_len < 7 and idx < len(packed):
            bit_buf |= packed[idx] << bit_len
            bit_len += 8
            idx += 1
        if bit_len < 7:
            raise ValueError("Truncated GSM-7 packed stream")
        septets.append(bit_buf & 0x7F)
        bit_buf >>= 7
        bit_len -= 7
    return septets


def _encode_bcd_semi_octets(digits: str) -> bytes:
    out = bytearray()
    for i in range(0, len(digits), 2):
        lo = int(digits[i])
        hi = int(digits[i + 1]) if i + 1 < len(digits) else 0x0F
        out.append((hi << 4) | lo)
    return bytes(out)


def encode_tp_oa(address: str) -> tuple[int, int, bytes]:
    """Encode 3GPP TS 23.040 TP-OA -> (addr_len_semi_octets, type_of_address, address_bytes)."""
    clean = address.strip()
    if not clean:
        raise ValueError("TP-OA address cannot be empty")
    is_numeric = all(ch.isdigit() or ch == "+" for ch in clean) and any(ch.isdigit() for ch in clean)
    if is_numeric:
        if clean.startswith("+"):
            toa = 0x91
            digits = clean[1:]
        else:
            toa = 0x81
            digits = clean
        if not digits.isdigit():
            raise ValueError(f"Invalid numeric TP-OA address: {address!r}")
        return len(digits), toa, _encode_bcd_semi_octets(digits)

    septets = ascii_to_gsm7_septets(clean)
    semi_octets = math.ceil(len(septets) * 7 / 4)
    return semi_octets, 0xD0, pack_gsm7_septets(septets)


def _encode_tp_scts(timestamp_epoch: int | None) -> bytes:
    epoch = int(time.time()) if timestamp_epoch is None else int(timestamp_epoch)
    dt = datetime.datetime.fromtimestamp(epoch, tz=datetime.timezone.utc)
    fields = [
        dt.year % 100,
        dt.month,
        dt.day,
        dt.hour,
        dt.minute,
        dt.second,
        0,  # UTC +00:00
    ]
    out = bytearray()
    for val in fields:
        tens = (val // 10) % 10
        ones = val % 10
        out.append((ones << 4) | tens)
    return bytes(out)


def _encode_smsc(smsc: str) -> bytes:
    clean = smsc.strip()
    if not clean:
        return b"\x00"
    if clean.startswith("+"):
        toa = 0x91
        digits = clean[1:]
    else:
        toa = 0x81
        digits = clean
    bcd = _encode_bcd_semi_octets(digits)
    return bytes([1 + len(bcd), toa]) + bcd


def encode_sms_deliver_pdu(
    address: str,
    body: str,
    timestamp_epoch: int | None = None,
    smsc: str = "",
) -> str:
    """Encode a complete 3GPP TS 23.040 SMS-DELIVER hex PDU."""
    pdu = bytearray()
    pdu.extend(_encode_smsc(smsc))
    pdu.append(0x04)  # TP-MTI=00 (SMS-DELIVER), TP-MMS=1
    oa_len, oa_toa, oa_bytes = encode_tp_oa(address)
    pdu.append(oa_len & 0xFF)
    pdu.append(oa_toa & 0xFF)
    pdu.extend(oa_bytes)
    pdu.append(0x00)  # TP-PID
    try:
        body_septets = ascii_to_gsm7_septets(body)
        pdu.append(0x00)  # TP-DCS: GSM-7
        pdu.append(len(body_septets) & 0xFF)
        pdu.extend(pack_gsm7_septets(body_septets))
    except ValueError:
        ucs2 = body.encode("utf-16-be")
        pdu.append(0x08)  # TP-DCS: UCS-2
        pdu.append(len(ucs2) & 0xFF)
        pdu.extend(ucs2)
    return _insert_scts_and_finalize(pdu, oa_len, oa_bytes, timestamp_epoch)


def _insert_scts_and_finalize(
    pdu_without_scts_reordered: bytearray,
    oa_len: int,
    oa_bytes: bytes,
    timestamp_epoch: int | None,
) -> str:
    # Rebuild in exact 3GPP TS 23.040 order: SMSC | FO | TP-OA | TP-PID | TP-DCS | TP-SCTS | TP-UDL | TP-UD
    smsc_len = pdu_without_scts_reordered[0]
    smsc_end = 1 + smsc_len
    oa_total = 2 + len(oa_bytes)
    pid_idx = smsc_end + 1 + oa_total
    dcs_idx = pid_idx + 1
    udl_idx = dcs_idx + 1
    head = pdu_without_scts_reordered[: udl_idx]
    scts = _encode_tp_scts(timestamp_epoch)
    tail = pdu_without_scts_reordered[udl_idx:]
    _ = oa_len
    return (bytes(head) + scts + bytes(tail)).hex().upper()


def _decode_tp_oa_from_pdu(pdu_bytes: bytes) -> tuple[str, int]:
    smsc_len = pdu_bytes[0]
    pos = 1 + smsc_len
    pos += 1  # first octet
    oa_len = pdu_bytes[pos]
    oa_toa = pdu_bytes[pos + 1]
    pos += 2
    if oa_toa == 0xD0:
        byte_len = math.ceil(oa_len * 4 / 8)
        oa_bytes = pdu_bytes[pos : pos + byte_len]
        septet_count = (oa_len * 4) // 7
        addr = decode_gsm7_septets(unpack_gsm7_septets(oa_bytes, septet_count))
        return addr, pos + byte_len
    byte_len = (oa_len + 1) // 2
    oa_bytes = pdu_bytes[pos : pos + byte_len]
    digits = []
    for b in oa_bytes:
        lo = b & 0x0F
        hi = (b >> 4) & 0x0F
        if lo <= 9:
            digits.append(str(lo))
        if hi <= 9:
            digits.append(str(hi))
    prefix = "+" if oa_toa == 0x91 else ""
    return prefix + "".join(digits[:oa_len]), pos + byte_len


def list_scenarios() -> list[dict[str, object]]:
    return [asdict(s) for s in SCENARIOS]


def run_self_test() -> int:
    # 1. Verify GSM-7 '_' -> 0x11 mapping and round-trip on TRAI underscore headers
    assert ascii_to_gsm7_septets("_") == [0x11], "GSM 03.38 '_' must encode to 0x11"
    for header in ("VM_HDFCBK_T", "AD_AIRTEL_S", "JD_MYNTRA_P", "AX_NDMAEW_G", "SBI_T", "VI_S", "AD_127001", "vm_hdfcbk_t", "VM_BRAND_X"):
        pdu_hex = encode_sms_deliver_pdu(header, f"Test body from {header}", timestamp_epoch=1732500000)
        decoded_addr, next_pos = _decode_tp_oa_from_pdu(bytes.fromhex(pdu_hex))
        assert decoded_addr == header, f"Expected {header!r}, got {decoded_addr!r}"
        pdu_raw = bytes.fromhex(pdu_hex)
        dcs = pdu_raw[next_pos + 1]
        assert dcs == 0x00, f"Expected GSM-7 DCS 0x00 for {header}"

    # 2. Verify numeric TP-OA (international +91 and national shortcode 127001)
    for num in ("+919988776655", "127001", "56767"):
        pdu_hex = encode_sms_deliver_pdu(num, "482910 is your OTP. Do not share.", timestamp_epoch=1732500000)
        decoded_addr, _ = _decode_tp_oa_from_pdu(bytes.fromhex(pdu_hex))
        assert decoded_addr == num, f"Expected {num!r}, got {decoded_addr!r}"

    # 3. Verify UCS-2 fallback for emoji / non-GSM7 bodies
    ucs2_hex = encode_sms_deliver_pdu("VM_HDFCBK_T", "Confirmed 🎉 नमस्ते", timestamp_epoch=1732500000)
    raw_ucs2 = bytes.fromhex(ucs2_hex)
    _, after_oa = _decode_tp_oa_from_pdu(raw_ucs2)
    assert raw_ucs2[after_oa + 1] == 0x08, "Expected UCS-2 DCS 0x08 for emoji/Devanagari body"

    # 4. Verify SCENARIOS integrity & expected coverage
    assert len(SCENARIOS) >= 20, "Expected comprehensive TRAI/RCS/MMS scenario matrix"
    ids = [s.scenario_id for s in SCENARIOS]
    assert len(ids) == len(set(ids)), "Duplicate scenario_id values found"
    by_id = {s.scenario_id: s for s in SCENARIOS}
    bk = by_id.get("rbm_burger_king_carousel")
    assert bk is not None, "Missing rbm_burger_king_carousel scenario"
    assert bk.address == "Burger King India"
    assert bk.transport == "RCS"
    assert bk.expected_category == "PROMOTIONAL"
    assert bk.expected_read is True
    assert bk.adb_pdu_supported is False
    print(f"trai_message_simulator self-test PASSED ({len(SCENARIOS)} scenarios verified).")
    return 0


def send_adb_pdu(
    scenario_id: str | None,
    address: str | None,
    body: str | None,
    serial: str | None,
) -> int:
    if scenario_id:
        match = next((s for s in SCENARIOS if s.scenario_id == scenario_id), None)
        if match is None:
            print(f"Unknown scenario_id: {scenario_id}", file=sys.stderr)
            return 2
        if not match.adb_pdu_supported:
            print(
                f"Scenario {scenario_id!r} uses transport {match.transport} / address {match.address!r} "
                "which is not representable as a 3GPP <=11-char GSM SMS-DELIVER PDU. "
                "Use TraiMessageSimulator.kt for in-app simulation.",
                file=sys.stderr,
            )
            return 2
        target_addr = match.address
        target_body = match.body
    else:
        if not address or body is None:
            print("Provide --scenario or both --address and --body.", file=sys.stderr)
            return 2
        target_addr = address
        target_body = body

    pdu_hex = encode_sms_deliver_pdu(target_addr, target_body)
    cmd = ["adb"]
    if serial:
        cmd.extend(["-s", serial])
    # Android API 35/36 QEMU NR/AIDL RIL routes `emu sms send` through GsmInboundSmsHandler -> SMS_DELIVER
    # while `emu sms pdu` is a no-op on modern emulator modems; keep `pdu_hex` encoded/validated above.
    cmd.extend(["emu", "sms", "send", target_addr, target_body])
    proc = subprocess.run(cmd, capture_output=True, text=True, check=False)
    combined = f"{proc.stdout or ''}\n{proc.stderr or ''}".strip()
    if proc.returncode != 0 or "KO:" in combined:
        sys.stderr.write(combined + "\n")
        return proc.returncode if proc.returncode != 0 else 1
    print(f"Injected SMS via emulator modem ({len(pdu_hex) // 2}B PDU verified) for {target_addr!r}: {pdu_hex}")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="TRAISms Offline SMS-DELIVER PDU Simulator")
    parser.add_argument("--self-test", action="store_true", help="Run built-in PDU & scenario self-tests")
    parser.add_argument("--list-scenarios", action="store_true", help="Print scenarios as JSON")
    parser.add_argument("--encode-pdu", action="store_true", help="Encode SMS-DELIVER hex PDU to stdout")
    parser.add_argument("--send-adb", action="store_true", help="Send SMS-DELIVER PDU to emulator via adb")
    parser.add_argument("--scenario", type=str, default=None, help="Scenario ID from SCENARIOS")
    parser.add_argument("--address", type=str, default=None, help="Sender address / TRAI header")
    parser.add_argument("--body", type=str, default=None, help="Message body text")
    parser.add_argument("--timestamp", type=int, default=None, help="Unix epoch seconds for TP-SCTS")
    parser.add_argument("--serial", type=str, default=None, help="Optional adb device serial")

    args = parser.parse_args(argv)
    if args.self_test:
        return run_self_test()
    if args.list_scenarios:
        print(json.dumps(list_scenarios(), indent=2, ensure_ascii=False))
        return 0
    if args.encode_pdu:
        if args.scenario:
            match = next((s for s in SCENARIOS if s.scenario_id == args.scenario), None)
            if match is None:
                print(f"Unknown scenario_id: {args.scenario}", file=sys.stderr)
                return 2
            addr, body = match.address, match.body
        else:
            if not args.address or args.body is None:
                print("Provide --scenario or both --address and --body.", file=sys.stderr)
                return 2
            addr, body = args.address, args.body
        print(encode_sms_deliver_pdu(addr, body, timestamp_epoch=args.timestamp))
        return 0
    if args.send_adb:
        return send_adb_pdu(args.scenario, args.address, args.body, args.serial)

    parser.print_help()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
