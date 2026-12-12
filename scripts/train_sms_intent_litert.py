#!/usr/bin/env python3
"""
Trains MySms's on-device SMS intent classifier (a small 2-layer neural network) and exports:
  1. app/src/main/assets/models/sms_intent_classifier.tflite  TFLite v3 FlatBuffer run by the LiteRT Interpreter.
  2. app/src/main/assets/models/sms_intent_vocab.txt          The feature tokens, one per line.
  3. app/src/main/assets/models/sms_intent_weights.bin        The same float32 weights, used where LiteRT's native
                                                               library can't load (JVM unit tests).
  4. app/src/test/resources/sms_intent_parity_fixture.json    Features and probabilities this script computes for
                                                               test messages. LiteRtSmsIntentParityRobolectricTest
                                                               checks the Kotlin code gives the same.

Training examples come from sms_intent_training_data.py: message templates filled with random banks, amounts,
dates, funds and billers, plus the original hand-written examples. The vocabulary is the hand-picked tokens below
plus the most informative words and phrases in the training messages (numbers and names excluded). Its EVAL_SET is
written separately and never trained on; the script reports accuracy on it and refuses to export a model that
would hide a real bill.

100% Python standard library, deterministic. Usage: python3 -I scripts/train_sms_intent_litert.py [--validate]
(--validate also trains once without a fifth of the templates and reports accuracy on those unseen templates.)
"""

from __future__ import annotations

import importlib.util
import json
import math
import random
import re
import struct
import sys
from collections import Counter
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
_DATA_SPEC = importlib.util.spec_from_file_location(
    "sms_intent_training_data", Path(__file__).resolve().parent / "sms_intent_training_data.py"
)
DATA = importlib.util.module_from_spec(_DATA_SPEC)
_DATA_SPEC.loader.exec_module(DATA)

INTENT_LABELS: list[str] = DATA.INTENT_LABELS
NUM_CLASSES = len(INTENT_LABELS)
HIDDEN_DIM = 32

# Labels that mean "this message is not a bill to pay". Money & Bills drops a rule-detected bill when the model puts
# at least BILL_OVERRULE_MIN_SETTLED of its probability on these (MoneyAndBillAnalyticsEngine keeps the same list and
# threshold; test_sms_intent_classifier_spec.py checks they match).
SETTLED_LABELS = [
    "BANK_TRANSACTION_ALERT",
    "MONEY_RECEIVED",
    "INVESTMENT_CONFIRMATION",
    "MANDATE_SETUP",
    "PROMOTIONAL_OFFER",
]
BILL_OVERRULE_MIN_SETTLED = 0.85
BILL_LABELS = ["FUTURE_PRE_DEBIT_NOTICE", "BILL_DUE_REMINDER"]

# Hand-picked tokens (the first model's vocabulary) ...
CURATED_TOKENS = [
    # Bank / completed debit / credit signals
    "debit", "debited", "credit", "credited", "spent", "withdrawn", "bal", "avl",
    "available", "balance", "a/c", "ac", "acct", "account", "bank", "axis", "hdfc",
    "icici", "sbi", "kotak", "indusind", "yesbank", "rbl", "pnb", "bob", "canara",
    "ach", "nach", "ecs", "upi", "neft", "imps", "rtgs", "atm", "pos", "card",
    "blockall", "custid", "not_you", "if_not_you", "dispute", "txn", "txnid", "utr",
    "rrn", "ref", "inr", "rs", "usd", "whatsapp_bal", "ach_dr", "upi_dr", "ecs_dr",
    "nach_dr", "neft_dr", "imps_dr", "dr_tp", "indiancleari", "clearing", "paid",
    "purchase", "payment", "merchant", "vpa", "cashback", "statement", "credited_to",
    "debited_from", "sig_bank_debit_code", "sig_avl_bal", "sig_masked_account",
    # Future-tense / pre-debit / mandate / SIP / EMI signals
    "will_be_debited", "to_be_debited", "scheduled_debit", "pre_debit", "pre-debit",
    "sip", "installment", "emi", "autopay", "auto-debit", "autodebit", "mandate",
    "e-mandate", "emandate", "standing_instruction", "ensure", "sufficient", "fund",
    "funds", "upcoming", "due", "due_date", "payable", "bill_due", "total_due",
    "min_due", "minimum_due", "reminder", "renewal", "renew", "auto_renew",
    "will_be_charged", "will_be_deducted", "deducted_on", "debited_on",
    "sig_future_debit", "sig_ensure_funds",
    # Doctor / clinic / salon / appointment booking signals
    "appointment", "appt", "doctor", "clinic", "hospital", "dentist", "dental",
    "salon", "spa", "consultation", "checkup", "diagnostic", "physiotherapy", "opd",
    "lab", "visit", "slot", "token", "rescheduled", "patient", "apollo", "practo",
    "max_hospital", "fortis", "manipal", "medanta", "dr_name", "sig_doctor_name",
    "appointment_confirmed", "appointment_scheduled", "booked_with", "scheduled_on",
    "consultation_with", "haircut", "grooming", "therapy", "vaccine", "vaccination",
    "health_checkup", "pathology", "radiology", "report_ready",
    # Travel / flight / IRCTC train / hotel booking signals
    "flight", "indigo", "airindia", "vistara", "akasa", "spicejet", "emirates",
    "lufthansa", "boarding", "gate", "terminal", "airline", "pnr", "irctc", "train",
    "express", "rajdhani", "shatabdi", "vande", "coach", "berth", "seat", "platform",
    "departure", "departing", "arrival", "boarding_pass", "web_check", "check-in",
    "checkin", "check-out", "checkout", "hotel", "resort", "stay", "room", "oyo",
    "airbnb", "makemytrip", "goibibo", "taj", "marriott", "hyatt", "hilton",
    "reservation", "itinerary", "booking_id", "booking_confirmed", "sig_flight_code",
    "sig_ten_digit_pnr", "sig_hotel_stay",
    # Movie / concert / show event ticket signals
    "movie", "ticket", "tickets", "bookmyshow", "pvr", "inox", "cinepolis", "cinema",
    "show", "showtime", "concert", "event", "audi", "screen", "seats", "row",
    "theatre", "theater", "live_show", "match", "stadium", "pass", "entry_pass",
    "paytm_insider", "district", "zomato_live", "sig_movie_ticket",
    # General / OTP / delivery / personal / promo signals
    "otp", "verification", "code", "passcode", "mpin", "tpin", "cvv", "do_not_share",
    "valid_for", "minutes", "parcel", "package", "shipment", "courier", "awb",
    "waybill", "bluedart", "delhivery", "ekart", "dtdc", "fedex", "dhl",
    "out_for_delivery", "delivered", "dispatched", "shipped", "arriving", "tracking",
    "recharge", "plan", "data", "gb", "validity", "jio", "airtel", "vi", "bsnl",
    "offer", "discount", "sale", "flat", "off", "coupon", "shop", "hey", "hello",
    "thanks", "ok", "call", "meet", "dinner", "lunch", "home", "reaching", "tomorrow",
]

# ... plus tokens for the newer labels. The vocabulary learner adds more from the training messages.
CURATED_TOKENS += [
    "processed", "allotted", "allotment", "units", "nav", "folio", "investor", "mutual", "scheme", "purchase",
    "redemption", "redeemed", "switch", "lumpsum", "nps", "pran", "contribution", "fd", "deposit", "maturity",
    "shares", "executed", "trade", "gold", "invested", "investment", "unitholder", "is_processed", "are_allotted",
    "received", "refund", "refunded", "cashback", "salary", "interest", "dividend", "reversal", "reversed",
    "deposited", "received_from", "sent_you", "paid_you",
    "bill", "bills", "generated", "overdue", "pending", "outstanding", "pay_now", "pay_by", "late_fee",
    "disconnection", "premium", "policy", "maintenance", "dues", "minimum", "electricity", "postpaid", "broadband",
    "gas", "water", "consumer", "rent", "fee", "is_due", "due_on", "due_by",
    "registered", "registration", "created", "cancelled", "revoked", "paused", "modified", "set_up", "umrn",
    "apply", "eligible", "pre-approved", "loan", "limited", "hurry", "win", "won", "voucher", "nfo", "upgrade",
    "lowest", "instant", "exclusive", "congratulations", "free",
    "successful", "successfully", "thank", "receipt", "completed", "towards", "against", "thank_you",
    "failed", "declined", "unsuccessful", "email", "emailed", "kyc", "blocked", "login", "password", "shutdown",
    "will_be", "has_been", "be_credited", "be_debited", "be_charged", "be_processed",
]

# Structural signals: regexes over the ASCII-normalized text. LiteRtSmsIntentClassifier.kt has these exact patterns.
SIGNAL_PATTERNS: list[tuple[str, str]] = [
    ("sig_bank_debit_code", r"(?i)\b(?:ach|nach|ecs|upi|neft|imps|rtgs)[-/]dr\b|\bdr[-/]tp\b"),
    ("sig_avl_bal", r"(?i)\b(?:avl\.?\s*bal|available\s+bal(?:ance)?|whatsapp\s+bal)\b"),
    ("sig_masked_account", r"(?i)\b(?:a/c|acct|account)\s*(?:no\.?\s*)?(?:xx+|x+\d|\*+\d|\d{2,4}x+)"),
    ("sig_future_debit", r"(?i)\b(?:will\s+be\s+(?:auto[- ]?)?(?:debited|deducted|charged)|to\s+be\s+(?:auto[- ]?)?debited|pre[- ]?debit|upcoming\s+(?:sip|emi|autopay|mandate))\b"),
    ("sig_ensure_funds", r"(?i)\b(?:ensure\s+sufficient|maintain\s+sufficient|keep\s+sufficient)\b"),
    ("sig_doctor_name", r"(?<![-/])\bDr\.?\s+(?!(?:Rs|Inr|Usd|Eur|Gbp|From|To|Bal|Ac|Acct|Account|Upi|Ach|Ecs|Nach|Neft|Imps|Rtgs|Txn|Ref|Card|Amt|Amount|Bank|Tp|Cr|Dr)\b)[A-Z][a-z]{1,18}"),
    ("sig_flight_code", r"\b(?:6E|AI|UK|SG|QP|IX|EK|LH|BA|QR|SQ)[-\s]?\d{2,4}\b"),
    ("sig_ten_digit_pnr", r"(?i)\bpnr\s*(?:no\.?|number|:|#|-)?\s*\d{10}\b"),
    ("sig_hotel_stay", r"(?i)\b(?:check[- ]?in|check[- ]?out|hotel\s+booking|room\s+booking|stay\s+booking|stay\s+confirmed)\b"),
    ("sig_movie_ticket", r"(?i)\b(?:movie\s+ticket|bookmyshow|pvr|inox|cinepolis|showtime|audi\s*\d|screen\s*\d|concert\s+ticket)\b"),
    ("sig_completed_processing", r"(?i)\b(?:is|has\s+been|have\s+been|was|were)\s+(?:successfully\s+)?processed\b|\bprocessed\s+successfully\b|\bunits?\s+(?:(?:are|is|have\s+been|has\s+been|were|was)\s+)?allot+ed\b|\ballotment\b|@\s*nav\b|\bnav\s+(?:of|rs)\b"),
    ("sig_payment_ack", r"(?i)\bthank\s+you\s+for\s+(?:your\s+)?pay|\breceived\s+with\s+thanks\b|\bpayment\s+(?:has\s+been\s+|is\s+|was\s+)?(?:received|successful|completed)\b|\bsuccessfully\s+(?:paid|received|completed)\b|\bpaid\s+successfully\b"),
    ("sig_due_date", r"(?i)\bdue\s+(?:date|on|by|in)\b|\b(?:pay|payable)\s+(?:by|before)\b|\blast\s+(?:date|day)\s+to\s+pay\b|\boverdue\b|\bfalls\s+due\b"),
    ("sig_future_credit", r"(?i)\b(?:will|shall)\s+be\s+(?:credited|refunded|reversed|allotted)\b"),
    ("sig_url", r"(?i)\bhttps?://|\bwww\.|\b[a-z0-9-]+\.(?:com|in|ly|me|co)/"),
    ("sig_currency_amount", r"(?i)(?:\brs\.?|\binr|\busd)\s*\d"),
    ("sig_offer_terms", r"(?i)\bt\s*&\s*c\b|\bapply\s+now\b|\boffer\s+(?:valid|ends)\b|\blimited\s+period\b|\bpre-?approved\b|\beligible\s+for\b|\buse\s+code\b|\bshop\s+now\b|\bhurry\b"),
]
SIGNAL_REGEXES = [(name, re.compile(pattern)) for name, pattern in SIGNAL_PATTERNS]

# Text normalization (mirrored in Kotlin): the rupee sign becomes " rs ", and anything outside printable ASCII
# becomes a space, so Python's and the JVM's / Android's regex engines see identical text.
NON_PRINTABLE_ASCII_RE = re.compile(r"[^\x20-\x7e]")
WORD_SPLIT_RE = re.compile(r"[^a-z0-9/+-]+")
SUBTOKEN_SPLIT_RE = re.compile(r"[-/]+")
HAS_DIGIT_RE = re.compile(r"[0-9]")

# Vocabulary learning
MIN_DOC_FREQ = 6
MIN_TEMPLATES = 3
MAX_LEARNED_TOKENS = 900

# Training
EPOCHS = 26
LEARNING_RATE = 0.045
LR_DECAY = 0.12
FEATURE_DROPOUT = 0.12
LABEL_SMOOTHING = 0.04
L2 = 2e-5
SEED = 20261212


def normalize_text(text: str) -> str:
    return NON_PRINTABLE_ASCII_RE.sub(" ", text.replace("₹", " rs "))


def candidate_keys(normalized: str) -> list[str]:
    """Unigrams, the parts of hyphen/slash words (and their bigrams), word bigrams and trigrams."""
    lower = normalized.lower()
    words = [w for w in WORD_SPLIT_RE.split(lower) if w]
    keys: list[str] = []
    for w in words:
        keys.append(w)
        if "-" in w or "/" in w:
            parts = [p for p in SUBTOKEN_SPLIT_RE.split(w) if p]
            keys.extend(parts)
            for a, b in zip(parts, parts[1:]):
                keys.append(f"{a}_{b}")
    for a, b in zip(words, words[1:]):
        keys.append(f"{a}_{b}")
    for a, b, c in zip(words, words[1:], words[2:]):
        keys.append(f"{a}_{b}_{c}")
    return keys


def extract_feature_indices(text: str, vocab_index: dict[str, int]) -> list[int]:
    normalized = normalize_text(text)
    active = set()
    for key in candidate_keys(normalized):
        idx = vocab_index.get(key)
        if idx is not None:
            active.add(idx)
    for name, regex in SIGNAL_REGEXES:
        if regex.search(normalized):
            idx = vocab_index.get(name)
            if idx is not None:
                active.add(idx)
    return sorted(active)


def classify_text(sender: str, body: str) -> str:
    """The text the app classifies: sender header and body, as LiteRtSmsIntentClassifier.classify() builds it."""
    return f"{sender} {body}"


# ---------------------------------------------------------------------------------------------------------------
# Vocabulary
# ---------------------------------------------------------------------------------------------------------------
def _proper_name_tokens() -> set[str]:
    """Words that only come from names (banks, merchants, funds, people...), which say nothing about intent."""
    pools = [
        [b[0] for b in DATA.BANKS], [b[1] for b in DATA.BANKS], DATA.MERCHANTS, DATA.STORES, DATA.PEOPLE,
        DATA.CITIES, DATA.CITY_CODES, DATA.APPS, DATA.WALLETS, DATA.ISPS, DATA.DISCOMS, DATA.GASCOS, DATA.DTHS,
        DATA.OTTS, DATA.INSURERS, DATA.LENDERS, DATA.AMCS, DATA.FUNDS, DATA.FUND_SHORT, DATA.PLATFORMS, DATA.STOCKS,
        DATA.CLINICS, DATA.DOCTORS, DATA.SALONS, [a[0] for a in DATA.AIRLINES], DATA.TRAINS, DATA.HOTELS, DATA.MOVIES,
        DATA.CINEMAS, DATA.EVENTS, DATA.VENUES, DATA.BRANDS, DATA.PHONES, [a[1] for a in DATA.AIRLINES],
    ]
    # Generic words that also occur in names but describe the message ("fund", "bank", "bill"...) stay usable.
    descriptive = {
        "fund", "funds", "mutual", "mf", "plan", "tax", "bank", "card", "credit", "debit", "life", "health",
        "insurance", "finance", "loan", "gas", "power", "electricity", "broadband", "postpaid", "prepaid", "premium",
        "services", "hotel", "hospital", "clinic", "salon", "pharmacy", "petrol", "live", "money", "pay", "wallet",
    }
    blocked: set[str] = set()
    for pool in pools:
        for value in pool:
            for word in WORD_SPLIT_RE.split(normalize_text(value).lower()):
                for part in [word] + [p for p in SUBTOKEN_SPLIT_RE.split(word) if p]:
                    if part and part not in descriptive:
                        blocked.add(part)
    return blocked


def _key_is_wording(key: str, blocked: set[str]) -> bool:
    if HAS_DIGIT_RE.search(key):
        return False
    parts = key.split("_")
    for part in parts:
        if len(part) < 2 or not re.search(r"[a-z]", part) or part in blocked:
            return False
        if "-" in part or "/" in part:
            return False
    return True


def build_vocabulary(training: list[tuple[str, str, int, str]]) -> list[str]:
    curated = list(dict.fromkeys(CURATED_TOKENS))
    signals = [name for name, _ in SIGNAL_PATTERNS]
    fixed = list(dict.fromkeys(curated + signals))
    fixed_set = set(fixed)
    blocked = _proper_name_tokens()

    doc_freq: Counter = Counter()
    class_freq: dict[str, Counter] = {}
    class_docs = Counter()
    templates_with: dict[str, set[str]] = {}
    for _sender, body, label, template in training:
        keys = {k for k in candidate_keys(normalize_text(body)) if k not in fixed_set and _key_is_wording(k, blocked)}
        class_docs[label] += 1
        for k in keys:
            doc_freq[k] += 1
            class_freq.setdefault(k, Counter())[label] += 1
            templates_with.setdefault(k, set()).add(template)

    total = sum(class_docs.values())
    scored = []
    for key, df in doc_freq.items():
        # A phrase from a single template is that template's quirk, not wording the model should rely on.
        if df < MIN_DOC_FREQ or len(templates_with[key]) < MIN_TEMPLATES:
            continue
        best = 0.0
        for label, n_c in class_docs.items():
            a = class_freq[key][label]          # in class, has key
            b = df - a                          # other classes, has key
            c = n_c - a                         # in class, lacks key
            d = total - n_c - b                 # other classes, lack key
            denom = (a + c) * (b + d) * (a + b) * (c + d)
            if denom:
                best = max(best, total * (a * d - c * b) ** 2 / denom)
        scored.append((-best, key))
    scored.sort()
    learned = [key for _score, key in scored[:MAX_LEARNED_TOKENS]]
    return fixed + learned


# ---------------------------------------------------------------------------------------------------------------
# Model
# ---------------------------------------------------------------------------------------------------------------
class Model:
    """Feature-major first layer (w1[feature][hidden]) so sparse inputs only touch their own rows."""

    def __init__(self, num_features: int, rng: random.Random) -> None:
        self.w1 = [[rng.gauss(0.0, 0.08) for _ in range(HIDDEN_DIM)] for _ in range(num_features)]
        self.b1 = [0.0] * HIDDEN_DIM
        scale = math.sqrt(2.0 / HIDDEN_DIM)
        self.w2 = [[rng.gauss(0.0, scale) for _ in range(HIDDEN_DIM)] for _ in range(NUM_CLASSES)]
        self.b2 = [0.0] * NUM_CLASSES

    def hidden(self, active: list[int], value: float = 1.0) -> tuple[list[float], list[float]]:
        if active:
            sums = [sum(col) for col in zip(*(self.w1[i] for i in active))]
        else:
            sums = [0.0] * HIDDEN_DIM
        pre = [b + value * s for b, s in zip(self.b1, sums)]
        return pre, [v if v > 0.0 else 0.0 for v in pre]

    def probs(self, active: list[int]) -> list[float]:
        _pre, h = self.hidden(active)
        logits = [b + sum(w * x for w, x in zip(row, h)) for b, row in zip(self.b2, self.w2)]
        return softmax(logits)

    def round_to_float32(self) -> None:
        f32 = lambda v: struct.unpack("<f", struct.pack("<f", v))[0]  # noqa: E731
        self.w1 = [[f32(v) for v in row] for row in self.w1]
        self.b1 = [f32(v) for v in self.b1]
        self.w2 = [[f32(v) for v in row] for row in self.w2]
        self.b2 = [f32(v) for v in self.b2]


def softmax(logits: list[float]) -> list[float]:
    m = max(logits)
    exps = [math.exp(x - m) for x in logits]
    s = sum(exps)
    return [e / s for e in exps]


def train(dataset: list[tuple[list[int], int]], num_features: int) -> Model:
    rng = random.Random(SEED)
    model = Model(num_features, rng)
    order = list(range(len(dataset)))
    keep_scale = 1.0 / (1.0 - FEATURE_DROPOUT)
    smooth_off = LABEL_SMOOTHING / NUM_CLASSES
    smooth_on = 1.0 - LABEL_SMOOTHING + smooth_off
    for epoch in range(EPOCHS):
        rng.shuffle(order)
        lr = LEARNING_RATE / (1.0 + LR_DECAY * epoch)
        decay = 1.0 - lr * L2
        for k in order:
            active, label = dataset[k]
            kept = [i for i in active if rng.random() >= FEATURE_DROPOUT] or active
            pre, h = model.hidden(kept, keep_scale)
            logits = [b + sum(w * x for w, x in zip(row, h)) for b, row in zip(model.b2, model.w2)]
            p = softmax(logits)
            dlogits = [p[c] - (smooth_on if c == label else smooth_off) for c in range(NUM_CLASSES)]
            dh = [0.0] * HIDDEN_DIM
            for c in range(NUM_CLASSES):
                g = dlogits[c]
                row = model.w2[c]
                dh = [acc + g * w for acc, w in zip(dh, row)]
                model.w2[c] = [w * decay - lr * g * x for w, x in zip(row, h)]
                model.b2[c] -= lr * g
            dpre = [d if v > 0.0 else 0.0 for d, v in zip(dh, pre)]
            model.b1 = [b - lr * d for b, d in zip(model.b1, dpre)]
            step = [lr * d * keep_scale for d in dpre]
            for i in kept:
                model.w1[i] = [w * decay - s for w, s in zip(model.w1[i], step)]
    return model


def accuracy(model: Model, dataset: list[tuple[list[int], int]]) -> float:
    correct = sum(1 for active, label in dataset if argmax(model.probs(active)) == label)
    return correct / max(1, len(dataset))


def argmax(values: list[float]) -> int:
    return max(range(len(values)), key=lambda i: values[i])


def featurize(examples, vocab_index):
    return [(extract_feature_indices(classify_text(s, b), vocab_index), label) for s, b, label, _t in examples]


# ---------------------------------------------------------------------------------------------------------------
# TFLite export
# ---------------------------------------------------------------------------------------------------------------
class BackwardFlatBuffer:
    """Clean backward-growing FlatBuffer writer matching google/flatbuffers byte layout."""

    def __init__(self, initial_size: int = 65536) -> None:
        self.buf = bytearray(initial_size)
        self.head = initial_size
        self.minalign = 1
        self.vtables: list[int] = []
        self.current_vtable: list[int] | None = None
        self.object_start = 0

    def offset(self) -> int:
        return len(self.buf) - self.head

    def _grow(self, needed: int) -> None:
        if self.head >= needed:
            return
        old_size = len(self.buf)
        new_size = max(old_size * 2, old_size + needed + 4096)
        new_buf = bytearray(new_size)
        used = old_size - self.head
        new_buf[new_size - used:] = self.buf[self.head:]
        self.head = new_size - used
        self.buf = new_buf

    def prep(self, size: int, additional_bytes: int) -> None:
        if size > self.minalign:
            self.minalign = size
        align_size = (~(len(self.buf) - self.head + additional_bytes) + 1) & (size - 1)
        self._grow(align_size + size + additional_bytes)
        self.head -= align_size
        for i in range(align_size):
            self.buf[self.head + i] = 0

    def put_bytes(self, data: bytes) -> None:
        self._grow(len(data))
        self.head -= len(data)
        self.buf[self.head:self.head + len(data)] = data

    def put_u8(self, val: int) -> None:
        self.prep(1, 0)
        self.put_bytes(struct.pack("<B", val))

    def put_i8(self, val: int) -> None:
        self.prep(1, 0)
        self.put_bytes(struct.pack("<b", val))

    def put_u16(self, val: int) -> None:
        self.prep(2, 0)
        self.put_bytes(struct.pack("<H", val))

    def put_i32(self, val: int) -> None:
        self.prep(4, 0)
        self.put_bytes(struct.pack("<i", val))

    def put_u32(self, val: int) -> None:
        self.prep(4, 0)
        self.put_bytes(struct.pack("<I", val))

    def put_f32(self, val: float) -> None:
        self.prep(4, 0)
        self.put_bytes(struct.pack("<f", val))

    def put_uoffset(self, target_off: int) -> None:
        self.prep(4, 0)
        rel = self.offset() - target_off + 4
        self.put_bytes(struct.pack("<I", rel))

    def create_string(self, s: str) -> int:
        raw = s.encode("utf-8")
        self.prep(4, len(raw) + 1)
        self.put_bytes(b"\x00")
        self.put_bytes(raw)
        self.put_u32(len(raw))
        return self.offset()

    def create_byte_vector(self, raw: bytes, align: int = 16) -> int:
        # Align data payload to `align` bytes (16-byte alignment required by TFLite for buffers)
        self.prep(max(4, align), len(raw))
        self.put_bytes(raw)
        self.put_u32(len(raw))
        return self.offset()

    def create_int32_vector(self, vals: list[int]) -> int:
        self.prep(4, len(vals) * 4)
        for v in reversed(vals):
            self.put_i32(v)
        self.put_u32(len(vals))
        return self.offset()

    def create_offset_vector(self, offsets: list[int]) -> int:
        self.prep(4, len(offsets) * 4)
        for off in reversed(offsets):
            self.put_uoffset(off)
        self.put_u32(len(offsets))
        return self.offset()

    def start_object(self, num_fields: int) -> None:
        self.current_vtable = [0] * num_fields
        self.object_start = self.offset()

    def slot(self, field_idx: int) -> None:
        assert self.current_vtable is not None
        self.current_vtable[field_idx] = self.offset()

    def add_i8(self, field_idx: int, val: int, default: int = 0) -> None:
        if val != default:
            self.put_i8(val)
            self.slot(field_idx)

    def add_u8(self, field_idx: int, val: int, default: int = 0) -> None:
        if val != default:
            self.put_u8(val)
            self.slot(field_idx)

    def add_i32(self, field_idx: int, val: int, default: int = 0) -> None:
        if val != default:
            self.put_i32(val)
            self.slot(field_idx)

    def add_u32(self, field_idx: int, val: int, default: int = 0) -> None:
        if val != default:
            self.put_u32(val)
            self.slot(field_idx)

    def add_f32(self, field_idx: int, val: float, default: float = 0.0) -> None:
        if val != default:
            self.put_f32(val)
            self.slot(field_idx)

    def add_offset(self, field_idx: int, off: int) -> None:
        if off != 0:
            self.put_uoffset(off)
            self.slot(field_idx)

    def end_object(self) -> int:
        assert self.current_vtable is not None
        self.put_i32(0)  # placeholder for soffset to vtable
        table_off = self.offset()
        # Trim trailing zero fields from vtable
        vlen = len(self.current_vtable)
        while vlen > 0 and self.current_vtable[vlen - 1] == 0:
            vlen -= 1
        # Write vtable entries in reverse
        for i in range(vlen - 1, -1, -1):
            field_off = (table_off - self.current_vtable[i]) if self.current_vtable[i] != 0 else 0
            self.put_u16(field_off)
        table_size = table_off - self.object_start
        self.put_u16(table_size)
        vtable_size = (vlen + 2) * 2
        self.put_u16(vtable_size)
        vtable_off = self.offset()
        # Patch table's soffset (vtable_off - table_off)
        soffset = vtable_off - table_off
        pos = len(self.buf) - table_off
        self.buf[pos:pos + 4] = struct.pack("<i", soffset)
        self.current_vtable = None
        return table_off

    def finish(self, root_table: int, file_identifier: bytes) -> bytes:
        assert len(file_identifier) == 4
        self.prep(self.minalign, 8)
        self.put_bytes(file_identifier)
        self.put_uoffset(root_table)
        return bytes(self.buf[self.head:])


def export_tflite_v3(w1_out_in: list[list[float]], b1: list[float], w2: list[list[float]], b2: list[float]) -> bytes:
    """
    Tensors: 0 input_features [1, F] (buffer 0), 1 fc1_weights [H, F] (1), 2 fc1_bias [H] (2), 3 fc1_relu_out [1, H],
    4 fc2_weights [C, H] (3), 5 fc2_bias [C] (4), 6 fc2_logits [1, C], 7 intent_probs [1, C].
    Operators: FULLY_CONNECTED(0,1,2 -> 3, RELU), FULLY_CONNECTED(3,4,5 -> 6), SOFTMAX(6 -> 7).
    """
    hidden_dim = len(w1_out_in)
    num_features = len(w1_out_in[0])
    num_classes = len(w2)
    fb = BackwardFlatBuffer()

    def pack_floats_2d(mat: list[list[float]]) -> bytes:
        flat = [v for row in mat for v in row]
        return struct.pack(f"<{len(flat)}f", *flat)

    def pack_floats_1d(arr: list[float]) -> bytes:
        return struct.pack(f"<{len(arr)}f", *arr)

    def make_buffer(data: bytes | None) -> int:
        data_off = fb.create_byte_vector(data, align=16) if data is not None else 0
        fb.start_object(1)
        fb.add_offset(0, data_off)
        return fb.end_object()

    buf0 = make_buffer(None)
    buf1 = make_buffer(pack_floats_2d(w1_out_in))
    buf2 = make_buffer(pack_floats_1d(b1))
    buf3 = make_buffer(pack_floats_2d(w2))
    buf4 = make_buffer(pack_floats_1d(b2))
    buffers_vec = fb.create_offset_vector([buf0, buf1, buf2, buf3, buf4])

    def make_opcode(code: int) -> int:
        fb.start_object(4)
        fb.add_i8(0, code, default=0)     # deprecated_builtin_code
        fb.add_i32(2, 1, default=1)       # version
        fb.add_i32(3, code, default=0)    # builtin_code
        return fb.end_object()

    opcodes_vec = fb.create_offset_vector([make_opcode(9), make_opcode(25)])  # FULLY_CONNECTED, SOFTMAX

    def make_tensor(shape: list[int], buf_idx: int, name: str) -> int:
        shape_off = fb.create_int32_vector(shape)
        name_off = fb.create_string(name)
        fb.start_object(4)
        fb.add_offset(0, shape_off)
        fb.add_i8(1, 0, default=0)        # TensorType.FLOAT32
        fb.add_u32(2, buf_idx, default=0)
        fb.add_offset(3, name_off)
        return fb.end_object()

    tensors_vec = fb.create_offset_vector([
        make_tensor([1, num_features], 0, "input_features"),
        make_tensor([hidden_dim, num_features], 1, "fc1_weights"),
        make_tensor([hidden_dim], 2, "fc1_bias"),
        make_tensor([1, hidden_dim], 0, "fc1_relu_out"),
        make_tensor([num_classes, hidden_dim], 3, "fc2_weights"),
        make_tensor([num_classes], 4, "fc2_bias"),
        make_tensor([1, num_classes], 0, "fc2_logits"),
        make_tensor([1, num_classes], 0, "intent_probs"),
    ])

    def make_fc_options(activation: int) -> int:
        fb.start_object(3)
        fb.add_i8(0, activation, default=0)  # 0 = NONE, 1 = RELU
        return fb.end_object()

    def make_softmax_options(beta: float = 1.0) -> int:
        fb.start_object(1)
        fb.add_f32(0, beta, default=0.0)
        return fb.end_object()

    def make_operator(opcode_idx: int, inputs: list[int], outputs: list[int], opt_type: int, opt_off: int) -> int:
        in_vec = fb.create_int32_vector(inputs)
        out_vec = fb.create_int32_vector(outputs)
        fb.start_object(5)
        fb.add_u32(0, opcode_idx, default=0)
        fb.add_offset(1, in_vec)
        fb.add_offset(2, out_vec)
        fb.add_u8(3, opt_type, default=0)  # 8 = FullyConnectedOptions, 9 = SoftmaxOptions
        fb.add_offset(4, opt_off)
        return fb.end_object()

    op0 = make_operator(0, [0, 1, 2], [3], 8, make_fc_options(activation=1))
    op1 = make_operator(0, [3, 4, 5], [6], 8, make_fc_options(activation=0))
    op2 = make_operator(1, [6], [7], 9, make_softmax_options(beta=1.0))
    ops_vec = fb.create_offset_vector([op0, op1, op2])

    sg_inputs = fb.create_int32_vector([0])
    sg_outputs = fb.create_int32_vector([7])
    sg_name = fb.create_string("main")
    fb.start_object(5)
    fb.add_offset(0, tensors_vec)
    fb.add_offset(1, sg_inputs)
    fb.add_offset(2, sg_outputs)
    fb.add_offset(3, ops_vec)
    fb.add_offset(4, sg_name)
    subgraph = fb.end_object()
    subgraphs_vec = fb.create_offset_vector([subgraph])

    desc_off = fb.create_string("MySms LiteRT v3 Offline SMS Semantic Intent Classifier")
    fb.start_object(5)
    fb.add_u32(0, 3, default=0)  # schema version 3
    fb.add_offset(1, opcodes_vec)
    fb.add_offset(2, subgraphs_vec)
    fb.add_offset(3, desc_off)
    fb.add_offset(4, buffers_vec)
    model = fb.end_object()
    return fb.finish(model, b"TFL3")


WEIGHTS_MAGIC = b"MSIW"
WEIGHTS_VERSION = 1


def export_weights_bin(w1_out_in, b1, w2, b2) -> bytes:
    """MSIW v1: magic, version, features, hidden, classes (u32 LE), then float32 LE w1[H][F], b1, w2[C][H], b2."""
    hidden_dim, num_features, num_classes = len(w1_out_in), len(w1_out_in[0]), len(w2)
    out = bytearray(WEIGHTS_MAGIC)
    out += struct.pack("<IIII", WEIGHTS_VERSION, num_features, hidden_dim, num_classes)
    for row in w1_out_in:
        out += struct.pack(f"<{len(row)}f", *row)
    out += struct.pack(f"<{len(b1)}f", *b1)
    for row in w2:
        out += struct.pack(f"<{len(row)}f", *row)
    out += struct.pack(f"<{len(b2)}f", *b2)
    return bytes(out)


# ---------------------------------------------------------------------------------------------------------------
# Main
# ---------------------------------------------------------------------------------------------------------------
def report_eval(model: Model, vocab_index: dict[str, int], name: str, rows) -> tuple[float, float, list[str]]:
    """Accuracy on a held-out set and the largest 'settled' probability any real bill gets (must stay below the bar)."""
    settled_idx = [INTENT_LABELS.index(label) for label in SETTLED_LABELS]
    bill_idx = {INTENT_LABELS.index(label) for label in BILL_LABELS}
    correct = 0
    worst_bill = 0.0
    lines: list[str] = []
    overruled = receipts = 0
    for sender, body, label_name in rows:
        label = INTENT_LABELS.index(label_name)
        p = model.probs(extract_feature_indices(classify_text(sender, body), vocab_index))
        pred = argmax(p)
        settled = sum(p[i] for i in settled_idx)
        if pred == label:
            correct += 1
        else:
            lines.append(f"  MISS {label_name} -> {INTENT_LABELS[pred]} ({p[pred]:.2f}): {body[:90]}")
        if label in bill_idx:
            worst_bill = max(worst_bill, settled)
            if settled >= BILL_OVERRULE_MIN_SETTLED:
                lines.append(f"  !! REAL BILL WOULD BE HIDDEN (settled {settled:.3f}): {body[:90]}")
        elif label_name in SETTLED_LABELS:
            receipts += 1
            if settled >= BILL_OVERRULE_MIN_SETTLED:
                overruled += 1
    acc = correct / len(rows)
    lines.append(f"{name}: accuracy {correct}/{len(rows)} = {acc:.1%}; receipts the model would overrule: "
                 f"{overruled}/{receipts}; highest 'settled' score on a real bill: {worst_bill:.3f}")
    return acc, worst_bill, lines


def main() -> None:
    validate = "--validate" in sys.argv[1:]
    examples = DATA.generate_training_examples()
    print(f"Training examples: {len(examples)} from {len({e[3] for e in examples})} templates")

    if validate:
        held_out = {t for t in {e[3] for e in examples} if not t.startswith("curated#") and int(t.split("#")[1]) % 5 == 2}
        train_part = [e for e in examples if e[3] not in held_out]
        held_part = [e for e in examples if e[3] in held_out]
        vocab = build_vocabulary(train_part)
        index = {tok: i for i, tok in enumerate(vocab)}
        model = train(featurize(train_part, index), len(vocab))
        print(f"[validate] unseen templates ({len(held_out)}): accuracy {accuracy(model, featurize(held_part, index)):.1%}")

    vocab = build_vocabulary(examples)
    vocab_index = {tok: i for i, tok in enumerate(vocab)}
    dataset = featurize(examples, vocab_index)
    print(f"Vocabulary: {len(vocab)} features")
    model = train(dataset, len(vocab))
    model.round_to_float32()
    print(f"Training accuracy: {accuracy(model, dataset):.2%}")
    dev_acc, dev_worst, dev_lines = report_eval(model, vocab_index, "EVAL_SET (guided the templates)", DATA.EVAL_SET)
    test_acc, test_worst, test_lines = report_eval(model, vocab_index, "TEST_SET (never tuned on)", DATA.TEST_SET)
    print("\n".join(dev_lines + test_lines))
    if max(dev_worst, test_worst) >= BILL_OVERRULE_MIN_SETTLED:
        sys.exit("Refusing to export: the model would hide a real bill in a held-out set.")
    if min(dev_acc, test_acc) < 0.85:
        sys.exit(f"Refusing to export: held-out accuracy {min(dev_acc, test_acc):.1%} is below 85%.")

    w1_out_in = [list(col) for col in zip(*model.w1)]
    models_dir = REPO_ROOT / "app" / "src" / "main" / "assets" / "models"
    models_dir.mkdir(parents=True, exist_ok=True)
    tflite_bytes = export_tflite_v3(w1_out_in, model.b1, model.w2, model.b2)
    (models_dir / "sms_intent_classifier.tflite").write_bytes(tflite_bytes)
    (models_dir / "sms_intent_vocab.txt").write_text("\n".join(vocab) + "\n", encoding="utf-8")
    weights = export_weights_bin(w1_out_in, model.b1, model.w2, model.b2)
    (models_dir / "sms_intent_weights.bin").write_bytes(weights)
    legacy_json = models_dir / "sms_intent_weights.json"
    if legacy_json.exists():
        legacy_json.unlink()

    rng = random.Random(SEED + 1)
    cases = []
    for sender, body, label_name in DATA.EVAL_SET:
        cases.append((sender, body, label_name, "eval"))
    for sender, body, label_name in DATA.TEST_SET:
        cases.append((sender, body, label_name, "test"))
    for sender, body, label, _t in rng.sample(examples, 60):
        cases.append((sender, body, INTENT_LABELS[label], "train"))
    cases += [
        ("", "", "GENERAL_OR_OTHER", "edge"),
        ("", "₹500 debited — café \U0001F600 A/c XX12\tON 01-02-25", "BANK_TRANSACTION_ALERT", "edge"),
        ("VM-TEST-S", "Dr.Rao   PNR No 1234567890 check-in 6E-2145 audi 3", "TRAVEL_OR_STAY_BOOKING", "edge"),
    ]
    fixture = {
        "labels": INTENT_LABELS,
        "num_features": len(vocab),
        "settled_labels": SETTLED_LABELS,
        "bill_overrule_min_settled": BILL_OVERRULE_MIN_SETTLED,
        "cases": [
            {
                "address": sender,
                "body": body,
                "expected": label_name,
                "split": split,
                "features": extract_feature_indices(classify_text(sender, body), vocab_index),
                "probs": [round(v, 7) for v in model.probs(extract_feature_indices(classify_text(sender, body), vocab_index))],
            }
            for sender, body, label_name, split in cases
        ],
    }
    fixture_path = REPO_ROOT / "app" / "src" / "test" / "resources" / "sms_intent_parity_fixture.json"
    fixture_path.parent.mkdir(parents=True, exist_ok=True)
    fixture_path.write_text(json.dumps(fixture, indent=1, ensure_ascii=False) + "\n", encoding="utf-8")

    print(f"Wrote sms_intent_classifier.tflite ({len(tflite_bytes):,} bytes), sms_intent_vocab.txt ({len(vocab)}), "
          f"sms_intent_weights.bin ({len(weights):,} bytes), {fixture_path.name} ({len(cases)} cases)")


if __name__ == "__main__":
    main()
