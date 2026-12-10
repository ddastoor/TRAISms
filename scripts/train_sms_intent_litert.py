#!/usr/bin/env python3
"""
Trains a compact 2-layer neural SMS Semantic Intent Classifier and exports:
  1. app/src/main/assets/models/sms_intent_classifier.tflite  (TFLite v3 FlatBuffer for LiteRT Interpreter)
  2. app/src/main/assets/models/sms_intent_vocab.txt          (feature tokens, one per line)
  3. app/src/main/assets/models/sms_intent_weights.json       (identical weights for JVM/Robolectric fallback)

100% pure Python stdlib (zero external pip dependencies), deterministic seed, ~30 KB model.
"""

from __future__ import annotations

import json
import math
import os
import random
import re
import struct
from pathlib import Path

INTENT_LABELS = [
    "BANK_TRANSACTION_ALERT",
    "FUTURE_PRE_DEBIT_NOTICE",
    "APPOINTMENT_BOOKING",
    "TRAVEL_OR_STAY_BOOKING",
    "EVENT_OR_MOVIE_TICKET",
    "GENERAL_OR_OTHER",
]

# Carefully curated vocabulary of unigrams, bigrams, and structural signal tokens
# designed for Indian & global SMS disambiguation.
FEATURE_TOKENS = [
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

# Deduplicate while preserving deterministic order
FEATURE_TOKENS = list(dict.fromkeys(FEATURE_TOKENS))
TOKEN_TO_IDX = {tok: i for i, tok in enumerate(FEATURE_TOKENS)}
NUM_FEATURES = len(FEATURE_TOKENS)
HIDDEN_DIM = 24
NUM_CLASSES = len(INTENT_LABELS)

# Regex detectors for high-precision structural features (mirrored identically in Kotlin)
RE_BANK_DEBIT_CODE = re.compile(r"(?i)\b(?:ach|nach|ecs|upi|neft|imps|rtgs)[-/]dr\b|\bdr[-/]tp\b")
RE_AVL_BAL = re.compile(r"(?i)\b(?:avl\.?\s*bal|available\s+bal(?:ance)?|whatsapp\s+bal)\b")
RE_MASKED_ACCOUNT = re.compile(r"(?i)\b(?:a/c|acct|account)\s*(?:no\.?\s*)?(?:xx+|x+\d|\*+\d|\d{2,4}x+)")
RE_FUTURE_DEBIT = re.compile(r"(?i)\b(?:will\s+be\s+(?:auto[- ]?)?(?:debited|deducted|charged)|to\s+be\s+(?:auto[- ]?)?debited|pre[- ]?debit|upcoming\s+(?:sip|emi|autopay|mandate))\b")
RE_ENSURE_FUNDS = re.compile(r"(?i)\b(?:ensure\s+sufficient|maintain\s+sufficient|keep\s+sufficient)\b")
RE_DOCTOR_NAME = re.compile(
    r"(?<![-/])\bDr\.?\s+(?!(?:Rs|Inr|Usd|Eur|Gbp|From|To|Bal|Ac|Acct|Account|Upi|Ach|Ecs|Nach|Neft|Imps|Rtgs|Txn|Ref|Card|Amt|Amount|Bank|Tp|Cr|Dr)\b)[A-Z][a-z]{1,18}"
)
RE_FLIGHT_CODE = re.compile(r"\b(?:6E|AI|UK|SG|QP|IX|EK|LH|BA|QR|SQ)[-\s]?\d{2,4}\b")
RE_TEN_DIGIT_PNR = re.compile(r"(?i)\bpnr\s*(?:no\.?|number|:|#|-)?\s*\d{10}\b")
RE_HOTEL_STAY = re.compile(r"(?i)\b(?:check[- ]?in|check[- ]?out|hotel\s+booking|room\s+booking|stay\s+booking|stay\s+confirmed)\b")
RE_MOVIE_TICKET = re.compile(r"(?i)\b(?:movie\s+ticket|bookmyshow|pvr|inox|cinepolis|showtime|audi\s*\d|screen\s*\d|concert\s+ticket)\b")


def extract_features(text: str) -> list[float]:
    vec = [0.0] * NUM_FEATURES
    lower = text.lower()
    words = [w for w in re.split(r"[^a-z0-9/+-]+", lower) if w]

    # Unigrams
    for w in words:
        idx = TOKEN_TO_IDX.get(w)
        if idx is not None:
            vec[idx] = 1.0
        # Also split hyphen/slash parts (e.g., "ach-dr-tp" -> "ach", "ach_dr", "dr_tp")
        if "-" in w or "/" in w:
            parts = [p for p in re.split(r"[-/]+", w) if p]
            for p in parts:
                p_idx = TOKEN_TO_IDX.get(p)
                if p_idx is not None:
                    vec[p_idx] = 1.0
            for a, b in zip(parts, parts[1:]):
                bg = f"{a}_{b}"
                bg_idx = TOKEN_TO_IDX.get(bg)
                if bg_idx is not None:
                    vec[bg_idx] = 1.0

    # Word bigrams & trigrams
    for a, b in zip(words, words[1:]):
        bg = f"{a}_{b}"
        idx = TOKEN_TO_IDX.get(bg)
        if idx is not None:
            vec[idx] = 1.0
    for a, b, c in zip(words, words[1:], words[2:]):
        tg = f"{a}_{b}_{c}"
        idx = TOKEN_TO_IDX.get(tg)
        if idx is not None:
            vec[idx] = 1.0

    # Structural signals
    if RE_BANK_DEBIT_CODE.search(text):
        vec[TOKEN_TO_IDX["sig_bank_debit_code"]] = 1.0
    if RE_AVL_BAL.search(text):
        vec[TOKEN_TO_IDX["sig_avl_bal"]] = 1.0
    if RE_MASKED_ACCOUNT.search(text):
        vec[TOKEN_TO_IDX["sig_masked_account"]] = 1.0
    if RE_FUTURE_DEBIT.search(text):
        vec[TOKEN_TO_IDX["sig_future_debit"]] = 1.0
    if RE_ENSURE_FUNDS.search(text):
        vec[TOKEN_TO_IDX["sig_ensure_funds"]] = 1.0
    if RE_DOCTOR_NAME.search(text):
        vec[TOKEN_TO_IDX["sig_doctor_name"]] = 1.0
    if RE_FLIGHT_CODE.search(text):
        vec[TOKEN_TO_IDX["sig_flight_code"]] = 1.0
    if RE_TEN_DIGIT_PNR.search(text):
        vec[TOKEN_TO_IDX["sig_ten_digit_pnr"]] = 1.0
    if RE_HOTEL_STAY.search(text):
        vec[TOKEN_TO_IDX["sig_hotel_stay"]] = 1.0
    if RE_MOVIE_TICKET.search(text):
        vec[TOKEN_TO_IDX["sig_movie_ticket"]] = 1.0

    return vec


TRAINING_DATA: list[tuple[str, int]] = [
    # 0: BANK_TRANSACTION_ALERT (including tricky ACH-DR, hospital/salon/hotel spend receipts)
    ("Debit INR 5000.00 Axis Bank A/c XX6174 10-12-26 07:14:58 ACH-DR-TP ACH INDIANCLEARI WhatsApp BAL to 917036165000 Not You? SMS BLOCKALL CustID to 919951860002", 0),
    ("Debit INR 12500.00 Axis Bank A/c XX6174 11-12-26 08:30:10 NACH-DR-HDFC MF SIP Not You? SMS BLOCKALL", 0),
    ("INR 2,450.00 debited from HDFC Bank A/c XX4812 on 10-12-26 via UPI/DR/432198765432 to BLINKIT. Avl Bal INR 51,220.40.", 0),
    ("Rs. 1,500.00 debited from HDFC Bank A/c XX1234 at APOLLO HOSPITAL on 10-12-26 09:15:00. Avl Bal Rs. 50,000.00.", 0),
    ("Spent Rs. 3,200.00 on ICICI Bank Card XX9911 at TAJ HOTEL on 10-12-26. Avl Limit Rs. 1,20,000.", 0),
    ("INR 850 debited from SBI A/c X4321 at LAKME SALON on 09-12-26 14:20:00. UPI Ref 512345678901. Avl Bal Rs. 22,100.", 0),
    ("Rs. 4,500.00 paid at FORTIS DIAGNOSTIC LAB using Kotak Card XX3344 on 10-12-26. Available Balance Rs. 60,000.", 0),
    ("Axis Bank: A/c XX6174 debited by INR 999.00 on 10-12-26 ECS-DR-AIRTEL. Bal INR 42,100.00.", 0),
    ("ICICI Bank Acct XX2001 debited for Rs 1800.00 on 10-Dec-26; UPI/DR/9988776655 DR LAL PATHLABS. Avl Bal Rs 88000.", 0),
    ("SBI: Dear Customer, Your A/c X9876 is debited by Rs. 750.00 on 10Dec26 transfer to MANIPAL CLINIC Ref No 123456789.", 0),
    ("INR 50,000.00 credited to HDFC Bank A/c XX4812 on 10-12-26 via NEFT-CR-SALARY. Avl Bal INR 1,50,000.00.", 0),
    ("Rs 2000 withdrawn at HDFC ATM on 10-12-26 11:10:00 from A/c XX1122. Avl Bal Rs 18,450.", 0),
    ("You have spent USD 45.00 on Axis Bank Credit Card XX7788 at MARRIOTT RESORT on 10-12-26. Not you? Call 1800.", 0),
    ("Alert: INR 650.00 debited from Kotak A/c XX5511 on 10-12-26 via IMPS/DR/4455667788 to PVR CINEMAS.", 0),
    ("Your A/c XX6174 is debited with INR 3000.00 on 10-12-26 07:14:58 ACH-DR-TP CLEARING. WhatsApp BAL.", 0),
    ("Rs. 1,200.00 debited from A/c XX8899 at CITY DENTAL CLINIC on 10-12-26. Avl Bal Rs. 34,500.", 0),
    ("Debit Alert: Rs. 2,100.00 spent at OYO ROOMS via UPI on 10-12-26 from A/c XX7712. Avl Bal Rs. 15,000.", 0),
    ("Credited INR 1200.00 to Axis Bank A/c XX6174 on 10-12-26 Refund from AMAZON. Avl Bal INR 45,000.", 0),
    ("Txn Alert: Rs 450 debited from Yes Bank A/c XX3210 on 10-12-26 POS purchase at SPA WELLNESS.", 0),
    ("Rs. 8,000.00 debited from ICICI A/c XX1009 on 10-12-26 NEFT-DR to HDFC MUTUAL FUND.", 0),

    # 1: FUTURE_PRE_DEBIT_NOTICE
    ("SIP Installment amount of Rs. 75000.0 for 10 SIP(s) will be debited on 10-12-2026. Pls ensure sufficient fund in Ac X2001. Pls refer email for details.", 1),
    ("Pre-debit notification: Your AutoPay mandate of Rs. 649.00 for Netflix will be auto-debited on 15-12-2026 from A/c XX4812.", 1),
    ("Dear Customer, your EMI of Rs. 18,500.00 is due on 05-01-2027 and will be debited via NACH mandate. Please maintain sufficient balance in A/c XX6174.", 1),
    ("Upcoming SIP alert: INR 10,000 will be deducted on 18-Dec-2026 from HDFC A/c XX1234. Keep sufficient funds.", 1),
    ("E-Mandate alert: Rs. 499 for Spotify AutoPay will be charged on 20-12-2026. Ensure sufficient funds in Ac XX9012.", 1),
    ("HDFC Bank Credit Card XX4812 Bill Due: Total Due Rs. 24,500.00, Min Due Rs. 1,225.00 payable by 25-Dec-2026.", 1),
    ("Standing instruction of Rs. 5,000.00 for Mutual Fund SIP is scheduled to be debited on 12-12-2026. Maintain sufficient funds.", 1),
    ("Reminder: Your electricity bill of Rs. 3,420.00 is due on 16-Dec-2026. Pay before due date to avoid late fee.", 1),
    ("Auto-debit notice: INR 1,499.00 for Amazon Prime renewal will be debited on 22-12-2026 from ICICI A/c XX2001.", 1),
    ("Your loan installment of Rs. 12,300 will be debited on 01-01-2027. Pls ensure sufficient fund in Ac X4321.", 1),
    ("Axis Bank: Upcoming AutoPay of Rs. 799.00 to Apple Services will be debited on 19-12-2026.", 1),
    ("Credit Card statement generated: Total Due INR 15,800 due date 28-12-2026. Minimum due INR 790.", 1),

    # 2: APPOINTMENT_BOOKING
    ("Apollo Clinic: Your doctor appointment with Dr. Mehta is scheduled on 24 Jun 2025 at 10:30 AM.", 2),
    ("Practo: Appointment confirmed with Dr. Priya Sharma at Manipal Hospital on 15-Dec-2026 at 04:00 PM. Token #14.", 2),
    ("Reminder: Your dental checkup appointment with Dr. Rao at Smile Dental Clinic is on 18-12-2026 at 11:00 AM.", 2),
    ("Lakme Salon: Your haircut & grooming appointment is confirmed for 14-Dec-2026 at 5:30 PM. Slot booked.", 2),
    ("Fortis Hospital OPD: Your consultation with Dr. Ananya Nair is booked on 20-12-2026 at 09:30 AM.", 2),
    ("Healthians: Your diagnostic lab visit for blood checkup is scheduled on 16-12-2026 at 07:30 AM.", 2),
    ("Max Hospital: Your physiotherapy consultation with Dr. Vikram Singh has been rescheduled to 22-12-2026 at 3:00 PM.", 2),
    ("Your appointment at Medanta Clinic with Dr. Kapoor is confirmed for 19 Dec 2026 at 10:00 AM.", 2),
    ("Dr. Verma Eye Clinic: Your consultation slot is confirmed on 21-12-2026 at 12:15 PM.", 2),
    ("Urban Company Salon: Your spa appointment is scheduled on 17-12-2026 at 2:00 PM.", 2),
    ("Vaccination appointment confirmed at Apollo Hospital on 23-Dec-2026 at 11:30 AM. Patient Token 08.", 2),
    ("Dentist appt confirmed with Dr. Kulkarni on 26-12-2026 at 6:00 PM at City Dental Care.", 2),

    # 3: TRAVEL_OR_STAY_BOOKING
    ("IndiGo Flight 6E 2145 from BLR to DEL on 28 Jun 2025 at 07:15 AM confirmed. PNR: AB12CD. Gate 14.", 3),
    ("IRCTC Train 12951 Rajdhani Express on 02 Jul 2025 at 16:30. PNR: 4521897630 Coach B2 Berth 24 Confirmed.", 3),
    ("Taj West End Hotel booking confirmed! Check-in on 25 Jun 2025 at 2:00 PM. Booking ID: TAJ88412.", 3),
    ("Air India Flight AI 804 from BOM to DEL on 18-Dec-2026 at 09:45 AM. PNR: XY98ZT Terminal 2.", 3),
    ("Vistara boarding pass ready for Flight UK 812 BLR to BOM on 20-Dec-2026. Web check-in complete.", 3),
    ("MakeMyTrip Hotel Booking Confirmed: Marriott Resort Goa. Check-in 24-Dec-2026 2:00 PM, Check-out 27-Dec-2026.", 3),
    ("Airbnb reservation confirmed! Stay at Coorg Villa Check-in on 29 Dec 2026 at 3:00 PM. Booking ID: HM88123.", 3),
    ("IRCTC: PNR 6543210987 Train 20607 Vande Bharat Express 19-Dec-2026 06:00 AM Coach C4 Seat 12.", 3),
    ("Akasa Air Flight QP 1345 confirmed on 22-Dec-2026 18:20. PNR: AK77PQ. Boarding Gate 7.", 3),
    ("OYO Room Booking ID OYO99412 confirmed for 15-Dec-2026 Check-in 12:00 PM at OYO Townhouse.", 3),
    ("Hyatt Regency itinerary: Your hotel stay reservation is confirmed for 30-Dec-2026 check-in 2:00 PM.", 3),
    ("Emirates Flight EK 565 from BLR to DXB on 05 Jan 2027 at 04:30 AM. PNR: EM45KR.", 3),

    # 4: EVENT_OR_MOVIE_TICKET
    ("BookMyShow: Movie ticket confirmed for Dune at PVR Orion Mall on 10 May 2025 at 7:00 PM. Booking ID: BMS77321.", 4),
    ("INOX Cinema: 2 movie tickets booked for Interstellar on 18-Dec-2026 at 8:30 PM. Audi 3 Seats G10, G11.", 4),
    ("Paytm Insider: Concert pass confirmed for Coldplay Live Show on 21-Dec-2026 at 6:00 PM at DY Patil Stadium.", 4),
    ("Cinepolis: Your showtime ticket for Pushpa 2 on 15-Dec-2026 at 9:15 PM Screen 2 Row F is confirmed.", 4),
    ("Zomato Live: Event entry pass confirmed for Standup Comedy Show on 22-Dec-2026 at 7:30 PM.", 4),
    ("BookMyShow: Match ticket confirmed for IPL at Chinnaswamy Stadium on 12-Apr-2027 at 7:30 PM.", 4),
    ("PVR Cinemas: Ticket Booking ID PVR88321 for Gladiator 2 on 19-Dec-2026 6:45 PM Audi 1.", 4),
    ("District: Your theatre event tickets are confirmed for 24-Dec-2026 at 8:00 PM.", 4),

    # 5: GENERAL_OR_OTHER
    ("482910 is your OTP for Axis Bank login. Valid for 5 minutes. Do not share with anyone.", 5),
    ("Your verification code is 774123. Use this passcode within 10 minutes.", 5),
    ("Delhivery: Your parcel AWB DL9988776655 is out for delivery today. Share delivery OTP 4321 with agent.", 5),
    ("BlueDart: Package AWB BD123456789 has been delivered successfully on 10-12-26.", 5),
    ("Ekart Logistics: Your shipment tracking ID FMPC12345678 has been dispatched and is arriving tomorrow.", 5),
    ("Jio: Your recharge of Rs 299 with 2GB/day data for 28 days validity is successful.", 5),
    ("Airtel: You have used 90% of your daily 1.5 GB data pack.", 5),
    ("Mega Sale! Get flat 50% off discount on all shoes today. Use coupon SAVE50 and shop now.", 5),
    ("Hey are we still meeting for dinner at 8pm tonight? Call me when you reach home.", 5),
    ("Thanks! Reaching in 15 minutes, see you tomorrow.", 5),
    ("Your Amazon order has been shipped via courier and will be delivered by Friday.", 5),
    ("Dear user, your MPIN reset code is 908172. Do not share.", 5),
]


def softmax(logits: list[float]) -> list[float]:
    m = max(logits)
    exps = [math.exp(x - m) for x in logits]
    s = sum(exps)
    return [e / s for e in exps]


def train_mlp() -> tuple[list[list[float]], list[float], list[list[float]], list[float]]:
    rng = random.Random(42)
    scale1 = math.sqrt(2.0 / NUM_FEATURES)
    scale2 = math.sqrt(2.0 / HIDDEN_DIM)
    w1 = [[rng.gauss(0.0, scale1) for _ in range(NUM_FEATURES)] for _ in range(HIDDEN_DIM)]
    b1 = [0.0] * HIDDEN_DIM
    w2 = [[rng.gauss(0.0, scale2) for _ in range(HIDDEN_DIM)] for _ in range(NUM_CLASSES)]
    b2 = [0.0] * NUM_CLASSES

    dataset = [(extract_features(text), label) for text, label in TRAINING_DATA]
    lr = 0.08
    l2 = 1e-4
    epochs = 260

    for epoch in range(epochs):
        rng.shuffle(dataset)
        cur_lr = lr * (0.5 ** (epoch / 160.0))
        for x, y in dataset:
            # Forward pass: hidden = ReLU(W1 x + b1)
            active_idx = [i for i, v in enumerate(x) if v != 0.0]
            h_pre = [b1[j] + sum(w1[j][i] for i in active_idx) for j in range(HIDDEN_DIM)]
            h = [v if v > 0.0 else 0.0 for v in h_pre]
            logits = [b2[c] + sum(w2[c][j] * h[j] for j in range(HIDDEN_DIM)) for c in range(NUM_CLASSES)]
            probs = softmax(logits)

            # Backward pass
            dlogits = [probs[c] - (1.0 if c == y else 0.0) for c in range(NUM_CLASSES)]
            dh = [0.0] * HIDDEN_DIM
            for c in range(NUM_CLASSES):
                dl = dlogits[c]
                b2[c] -= cur_lr * dl
                for j in range(HIDDEN_DIM):
                    dh[j] += dl * w2[c][j]
                    w2[c][j] -= cur_lr * (dl * h[j] + l2 * w2[c][j])

            for j in range(HIDDEN_DIM):
                if h_pre[j] <= 0.0:
                    continue
                dg = dh[j]
                b1[j] -= cur_lr * dg
                for i in active_idx:
                    w1[j][i] -= cur_lr * (dg + l2 * w1[j][i])

    # Evaluate accuracy on training set
    correct = 0
    for text, label in TRAINING_DATA:
        x = extract_features(text)
        h = [max(0.0, b1[j] + sum(w1[j][i] * x[i] for i in range(NUM_FEATURES))) for j in range(HIDDEN_DIM)]
        logits = [b2[c] + sum(w2[c][j] * h[j] for j in range(HIDDEN_DIM)) for c in range(NUM_CLASSES)]
        probs = softmax(logits)
        pred = max(range(NUM_CLASSES), key=lambda c: probs[c])
        if pred == label:
            correct += 1
        else:
            print(f"MISCLASSIFIED [{INTENT_LABELS[label]} -> {INTENT_LABELS[pred]}]: {text[:70]}")
    print(f"Training accuracy: {correct}/{len(TRAINING_DATA)} ({100.0 * correct / len(TRAINING_DATA):.1f}%)")
    assert correct == len(TRAINING_DATA), "Expected 100% accuracy on curated training benchmark"
    return w1, b1, w2, b2


# ---------------------------------------------------------------------------
# Minimal, spec-compliant FlatBuffer builder for TFLite v3 (`TFL3`)
# ---------------------------------------------------------------------------
class FlatBufferBuilder:
    def __init__(self) -> None:
        self.buf = bytearray()
        self.vtables: list[int] = []
        self.cur_vtable: list[int] | None = None
        self.obj_start = 0

    def offset(self) -> int:
        return len(self.buf)

    def pad(self, n: int) -> None:
        if n > 0:
            self.buf.extend(b"\x00" * n)

    def prep(self, align: int, additional_bytes: int) -> None:
        # We build backward by appending to reversed buffer, then reverse?
        # No — FlatBuffers writes backward from end of buffer! Using a reversed bytearray
        # where index 0 is the end of the final file makes offsets trivial & bug-free.
        pass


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


def export_tflite_v3(
    w1: list[list[float]],
    b1: list[float],
    w2: list[list[float]],
    b2: list[float],
) -> bytes:
    """
    Exports:
      Tensor 0: input_features [1, NUM_FEATURES] FLOAT32 (buffer 0)
      Tensor 1: fc1_weights    [HIDDEN_DIM, NUM_FEATURES] FLOAT32 (buffer 1)
      Tensor 2: fc1_bias       [HIDDEN_DIM] FLOAT32 (buffer 2)
      Tensor 3: fc1_output     [1, HIDDEN_DIM] FLOAT32 (buffer 0)
      Tensor 4: fc2_weights    [NUM_CLASSES, HIDDEN_DIM] FLOAT32 (buffer 3)
      Tensor 5: fc2_bias       [NUM_CLASSES] FLOAT32 (buffer 4)
      Tensor 6: fc2_logits     [1, NUM_CLASSES] FLOAT32 (buffer 0)
      Tensor 7: intent_probs   [1, NUM_CLASSES] FLOAT32 (buffer 0)
    Operators:
      Op 0: FULLY_CONNECTED (inputs=[0,1,2], outputs=[3], fused_activation=RELU)
      Op 1: FULLY_CONNECTED (inputs=[3,4,5], outputs=[6], fused_activation=NONE)
      Op 2: SOFTMAX         (inputs=[6], outputs=[7], beta=1.0)
    """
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

    # Buffers: 0 = empty sentinel, 1..4 = weights/biases
    buf0 = make_buffer(None)
    buf1 = make_buffer(pack_floats_2d(w1))
    buf2 = make_buffer(pack_floats_1d(b1))
    buf3 = make_buffer(pack_floats_2d(w2))
    buf4 = make_buffer(pack_floats_1d(b2))
    buffers_vec = fb.create_offset_vector([buf0, buf1, buf2, buf3, buf4])

    # OperatorCodes: 0 = FULLY_CONNECTED (9), 1 = SOFTMAX (25)
    def make_opcode(code: int) -> int:
        fb.start_object(4)
        fb.add_i8(0, code, default=0)     # deprecated_builtin_code
        fb.add_i32(2, 1, default=1)       # version (default 1)
        fb.add_i32(3, code, default=0)    # builtin_code
        return fb.end_object()

    opcodes_vec = fb.create_offset_vector([make_opcode(9), make_opcode(25)])

    # Tensors
    def make_tensor(shape: list[int], buf_idx: int, name: str) -> int:
        shape_off = fb.create_int32_vector(shape)
        name_off = fb.create_string(name)
        fb.start_object(4)
        fb.add_offset(0, shape_off)
        fb.add_i8(1, 0, default=0)        # TensorType.FLOAT32 == 0
        fb.add_u32(2, buf_idx, default=0)
        fb.add_offset(3, name_off)
        return fb.end_object()

    tensors_vec = fb.create_offset_vector([
        make_tensor([1, NUM_FEATURES], 0, "input_features"),
        make_tensor([HIDDEN_DIM, NUM_FEATURES], 1, "fc1_weights"),
        make_tensor([HIDDEN_DIM], 2, "fc1_bias"),
        make_tensor([1, HIDDEN_DIM], 0, "fc1_relu_out"),
        make_tensor([NUM_CLASSES, HIDDEN_DIM], 3, "fc2_weights"),
        make_tensor([NUM_CLASSES], 4, "fc2_bias"),
        make_tensor([1, NUM_CLASSES], 0, "fc2_logits"),
        make_tensor([1, NUM_CLASSES], 0, "intent_probs"),
    ])

    # Operators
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
        fb.add_u8(3, opt_type, default=0)  # BuiltinOptions: 8 = FullyConnectedOptions, 9 = SoftmaxOptions
        fb.add_offset(4, opt_off)
        return fb.end_object()

    op0 = make_operator(0, [0, 1, 2], [3], 8, make_fc_options(activation=1))
    op1 = make_operator(0, [3, 4, 5], [6], 8, make_fc_options(activation=0))
    op2 = make_operator(1, [6], [7], 9, make_softmax_options(beta=1.0))
    ops_vec = fb.create_offset_vector([op0, op1, op2])

    # SubGraph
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

    # Model
    desc_off = fb.create_string("MySms LiteRT v3 Offline SMS Semantic Intent Classifier")
    fb.start_object(5)
    fb.add_u32(0, 3, default=0)  # schema version = 3
    fb.add_offset(1, opcodes_vec)
    fb.add_offset(2, subgraphs_vec)
    fb.add_offset(3, desc_off)
    fb.add_offset(4, buffers_vec)
    model = fb.end_object()

    return fb.finish(model, b"TFL3")


def main() -> None:
    w1, b1, w2, b2 = train_mlp()
    repo_root = Path(__file__).resolve().parent.parent
    models_dir = repo_root / "app" / "src" / "main" / "assets" / "models"
    models_dir.mkdir(parents=True, exist_ok=True)

    tflite_bytes = export_tflite_v3(w1, b1, w2, b2)
    tflite_path = models_dir / "sms_intent_classifier.tflite"
    tflite_path.write_bytes(tflite_bytes)

    vocab_path = models_dir / "sms_intent_vocab.txt"
    vocab_path.write_text("\n".join(FEATURE_TOKENS) + "\n", encoding="utf-8")

    weights_payload = {
        "labels": INTENT_LABELS,
        "num_features": NUM_FEATURES,
        "hidden_dim": HIDDEN_DIM,
        "w1": [[round(v, 6) for v in row] for row in w1],
        "b1": [round(v, 6) for v in b1],
        "w2": [[round(v, 6) for v in row] for row in w2],
        "b2": [round(v, 6) for v in b2],
    }
    weights_path = models_dir / "sms_intent_weights.json"
    weights_path.write_text(json.dumps(weights_payload, separators=(",", ":")), encoding="utf-8")

    print(f"Wrote {tflite_path} ({len(tflite_bytes):,} bytes, magic={tflite_bytes[4:8]!r})")
    print(f"Wrote {vocab_path} ({NUM_FEATURES} features)")
    print(f"Wrote {weights_path} ({weights_path.stat().st_size:,} bytes)")


if __name__ == "__main__":
    main()
