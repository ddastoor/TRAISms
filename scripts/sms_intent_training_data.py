"""Labelled SMS examples for MySms's on-device intent classifier (see train_sms_intent_litert.py).

Two separate sets:

* TEMPLATES: message shapes for each kind of SMS, filled with random banks, amounts, dates, funds, billers and
  merchants by generate_training_examples(). These train the model.
* EVAL_SET: messages written separately, in wording the templates do not use. They are never used for training or
  for choosing the vocabulary, so the model's accuracy on them shows how it handles wording it has not seen.
  test_sms_intent_classifier_spec.py checks that no EVAL_SET message appears in the generated training data.

What each label means (the amount parser and the smart chips rely on these meanings):

* BANK_TRANSACTION_ALERT: payment done. Money left the account or a payment completed: bank, card and UPI debits,
  ATM withdrawals, EMIs and SIPs debited, biller or app receipts ("thank you for your payment"), recharge done,
  shop e-bills.
* FUTURE_PRE_DEBIT_NOTICE: money WILL be taken automatically on a date (autopay, NACH, SIP, EMI, renewal).
* BILL_DUE_REMINDER: a bill, statement, premium or dues the person still has to pay, including overdue notices.
* MONEY_RECEIVED: money came in: credits, refunds, cashback, salary, interest, transfers received.
* INVESTMENT_CONFIRMATION: an investment went through: SIP or lumpsum processed, units allotted, NAV, redemption or
  switch processed, NPS contribution, FD booked, shares or gold bought.
* MANDATE_SETUP: an autopay, mandate or SIP registration was created, changed, paused or cancelled. No money moved.
* PROMOTIONAL_OFFER: marketing (loans, cards, sales, NFOs, plan upgrades), even when it mentions EMIs or bills.
* APPOINTMENT_BOOKING, TRAVEL_OR_STAY_BOOKING, EVENT_OR_MOVIE_TICKET: bookings.
* GENERAL_OR_OTHER: OTPs, deliveries, balance or account info, failed or declined payments, service notices, chats.

Pure standard library and deterministic for a given seed.
"""

from __future__ import annotations

import random
import re

INTENT_LABELS = [
    "BANK_TRANSACTION_ALERT",
    "FUTURE_PRE_DEBIT_NOTICE",
    "APPOINTMENT_BOOKING",
    "TRAVEL_OR_STAY_BOOKING",
    "EVENT_OR_MOVIE_TICKET",
    "GENERAL_OR_OTHER",
    "BILL_DUE_REMINDER",
    "MONEY_RECEIVED",
    "INVESTMENT_CONFIRMATION",
    "MANDATE_SETUP",
    "PROMOTIONAL_OFFER",
]
LABEL_INDEX = {name: i for i, name in enumerate(INTENT_LABELS)}

# ---------------------------------------------------------------------------------------------------------------
# Slot values
# ---------------------------------------------------------------------------------------------------------------
BANKS = [
    ("HDFC Bank", "HDFCBK"), ("ICICI Bank", "ICICIB"), ("SBI", "SBIINB"), ("Axis Bank", "AXISBK"),
    ("Kotak Bank", "KOTAKB"), ("Yes Bank", "YESBNK"), ("IndusInd Bank", "INDUSB"), ("IDFC FIRST Bank", "IDFCFB"),
    ("Bank of Baroda", "BOBTXN"), ("PNB", "PNBSMS"), ("Canara Bank", "CANBNK"), ("Union Bank", "UBOIIN"),
    ("Federal Bank", "FEDBNK"), ("AU Bank", "AUBANK"), ("RBL Bank", "RBLBNK"), ("Bank of India", "BOIIND"),
]
CARD_BRANDS = ["Credit Card", "Card", "Debit Card", "Platinum Card", "Rewards Card", "Regalia Card"]
MERCHANTS = [
    "SWIGGY", "ZOMATO", "AMAZON", "FLIPKART", "BIGBASKET", "BLINKIT", "ZEPTO", "UBER", "OLA", "MYNTRA", "NYKAA",
    "RELIANCE DIGITAL", "DMART", "CROMA", "DECATHLON", "STARBUCKS", "DOMINOS", "MCDONALDS", "SHELL PETROL",
    "INDIAN OIL", "HP PETROL", "APOLLO PHARMACY", "MEDPLUS", "TATA CLIQ", "AJIO", "LENSKART", "IKEA", "PVR CINEMAS",
    "IRCTC", "MAKEMYTRIP", "APOLLO HOSPITAL", "TAJ HOTEL", "LAKME SALON", "DR LAL PATHLABS", "URBAN COMPANY",
    "RAPIDO", "PHARMEASY", "JIOMART", "MORE RETAIL", "SPENCERS", "BOOKMYSHOW", "PAYTM MALL", "LICIOUS", "CULT FIT",
]
STORES = ["DMart", "Reliance Smart", "More Supermarket", "Spencer's", "Croma", "Lifestyle", "Westside", "Pantaloons",
          "Max Fashion", "Big Bazaar", "Star Bazaar", "Nature's Basket", "Decathlon", "Trends"]
PEOPLE = ["Rahul", "Priya", "Amit Sharma", "Sneha", "Vikram", "Anjali Rao", "Rohan", "Kavya", "Arjun Mehta", "Neha",
          "Suresh Kumar", "Pooja", "Karan", "Divya", "Manoj", "Ritu Singh", "Imran", "Fatima", "Joseph", "Meera"]
CITIES = ["Mumbai", "Bengaluru", "Delhi", "Chennai", "Hyderabad", "Pune", "Kolkata", "Ahmedabad", "Jaipur", "Kochi",
          "Lucknow", "Indore", "Goa", "Chandigarh", "Coimbatore", "Nagpur"]
CITY_CODES = ["BOM", "BLR", "DEL", "MAA", "HYD", "PNQ", "CCU", "AMD", "JAI", "COK", "LKO", "IDR", "GOI", "IXC"]
APPS = ["PhonePe", "Google Pay", "Paytm", "Amazon Pay", "CRED", "BHIM", "MobiKwik", "Airtel Thanks", "Jio Pay",
        "iMobile", "YONO", "Freecharge"]
WALLETS = ["Paytm", "Amazon Pay", "MobiKwik", "PhonePe", "Freecharge"]
TELCOS = ["Airtel", "Jio", "Vi", "BSNL"]
ISPS = ["ACT Fibernet", "Airtel Xstream Fiber", "JioFiber", "Hathway", "Excitel", "Tata Play Fiber", "Spectra"]
DISCOMS = ["BESCOM", "TANGEDCO", "MSEDCL", "Adani Electricity", "Tata Power", "BSES Rajdhani", "BSES Yamuna",
           "TPDDL", "CESC", "KSEB", "APSPDCL", "TSSPDCL", "UPPCL", "PSPCL", "Torrent Power", "WBSEDCL"]
GASCOS = ["Mahanagar Gas", "Indraprastha Gas", "Gujarat Gas", "Adani Total Gas", "GAIL Gas"]
DTHS = ["Tata Play", "Airtel Digital TV", "Dish TV", "Sun Direct", "d2h"]
OTTS = ["Netflix", "Spotify", "YouTube Premium", "Amazon Prime", "Disney+ Hotstar", "Apple Services", "SonyLIV",
        "Zee5", "JioCinema Premium", "Google One", "Microsoft 365", "LinkedIn Premium"]
INSURERS = ["LIC", "HDFC Life", "ICICI Pru Life", "SBI Life", "Max Life", "Star Health", "Niva Bupa",
            "Care Health", "Tata AIG", "Bajaj Allianz", "Digit Insurance", "Aditya Birla Health"]
LENDERS = ["Bajaj Finance", "HDFC Bank", "Tata Capital", "Home Credit", "IIFL Finance", "Muthoot Finance",
           "LIC Housing Finance", "ICICI Bank", "Axis Bank", "Fullerton India", "Hero FinCorp", "Kotak Mahindra Bank"]
AMCS = ["quant Mutual Fund", "SBI Mutual Fund", "HDFC Mutual Fund", "ICICI Prudential MF", "Axis Mutual Fund",
        "Nippon India MF", "Kotak Mutual Fund", "Mirae Asset MF", "PPFAS Mutual Fund", "UTI Mutual Fund", "DSP MF",
        "Aditya Birla Sun Life MF", "Tata Mutual Fund", "Motilal Oswal MF", "Edelweiss MF", "Franklin Templeton MF"]
FUNDS = [
    "quant Multi Asset Allocation Fund - Regular Plan", "quant Small Cap Fund - Growth", "Parag Parikh Flexi Cap Fund",
    "SBI Small Cap Fund - Direct Growth", "HDFC Mid-Cap Opportunities Fund", "Axis Bluechip Fund - Growth",
    "Nippon India Small Cap Fund", "Mirae Asset Large Cap Fund", "ICICI Prudential Technology Fund",
    "UTI Nifty 50 Index Fund", "Kotak Emerging Equity Fund", "DSP Tax Saver Fund", "Tata Digital India Fund",
    "Motilal Oswal Nasdaq 100 FOF", "HDFC Balanced Advantage Fund", "Aditya Birla SL Frontline Equity Fund",
    "Canara Robeco Bluechip Equity Fund", "Franklin India Prima Fund", "Edelweiss Nifty Midcap150 Momentum 50 Index Fund",
]
FUND_SHORT = ["quant Small Cap", "PPFAS Flexi Cap", "SBI Small Cap", "Axis Bluechip", "Mirae Large Cap",
              "HDFC Mid-Cap", "Nippon Small Cap", "UTI Nifty 50", "DSP ELSS", "Kotak Emerging Equity"]
PLATFORMS = ["Groww", "Zerodha Coin", "Kuvera", "Paytm Money", "INDmoney", "ET Money", "Upstox", "CAMS", "KFintech",
             "BSE StAR MF", "MF Central"]
STOCKS = ["RELIANCE", "TCS", "INFY", "HDFCBANK", "ITC", "TATAMOTORS", "SBIN", "BHARTIARTL", "LT", "ASIANPAINT"]
CLINICS = ["Apollo Clinic", "Manipal Hospital", "Fortis Hospital", "Max Healthcare", "Cloudnine", "Aster CMI",
           "Narayana Health", "Medanta", "Rainbow Children's Hospital", "Sankara Eye Hospital", "Clove Dental",
           "Dr. Agarwal's Eye Hospital"]
DOCTORS = ["Mehta", "Sharma", "Rao", "Iyer", "Kapoor", "Nair", "Reddy", "Kulkarni", "Banerjee", "Joshi", "Menon"]
SALONS = ["Lakme Salon", "Naturals Salon", "Toni & Guy", "Green Trends", "Jawed Habib", "Enrich Salon"]
AIRLINES = [("IndiGo", "6E"), ("Air India", "AI"), ("Akasa Air", "QP"), ("SpiceJet", "SG"), ("Air India Express", "IX"),
            ("Vistara", "UK"), ("Emirates", "EK")]
TRAINS = ["Rajdhani Express", "Shatabdi Express", "Vande Bharat Express", "Duronto Express", "Garib Rath",
          "Humsafar Express", "Udyan Express", "Konkan Kanya Express"]
HOTELS = ["Taj Vivanta", "Marriott", "Hyatt Regency", "ITC Grand", "Lemon Tree", "Radisson Blu", "OYO Townhouse",
          "Treebo Trend", "Fab Hotel", "Novotel", "The Leela", "Ibis"]
MOVIES = ["Dune Part Two", "Pushpa 2", "Interstellar", "Kalki 2898 AD", "Stree 2", "Oppenheimer", "Jawan", "Animal",
          "Inside Out 2", "Gladiator II", "Devara", "Singham Again"]
CINEMAS = ["PVR Phoenix", "INOX Forum", "Cinepolis Seasons", "PVR Orion", "Miraj Cinemas", "Carnival Cinemas"]
EVENTS = ["Coldplay Live", "Arijit Singh Live", "Sunburn Festival", "Zakir Khan Live", "IPL: MI vs CSK",
          "Lollapalooza India", "Diljit Dosanjh Dil-Luminati Tour", "NH7 Weekender", "Comic Con India"]
VENUES = ["DY Patil Stadium", "Jawaharlal Nehru Stadium", "Wankhede Stadium", "NSCI Dome", "Phoenix Marketcity",
          "Chinnaswamy Stadium", "Bharat Mandapam", "Jio World Garden"]
BRANDS = ["Nike", "Puma", "Levi's", "boAt", "Samsung", "OnePlus", "Mamaearth", "H&M", "Bata", "Titan", "Zara",
          "Allen Solly", "Fastrack", "Wildcraft"]
PHONES = ["iPhone 16", "Galaxy S25", "OnePlus 13", "Pixel 9", "Vivo X200", "Redmi Note 14"]
MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]
MONTH_NAMES = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October",
               "November", "December"]
PURPOSES = ["login", "NetBanking login", "transaction", "Aadhaar verification", "account opening", "password reset",
            "card activation", "UPI registration", "DigiLocker", "e-KYC"]
ISSUES = ["card replacement", "a failed UPI transaction", "address change", "a disputed charge", "cheque book request",
          "network issue", "billing query"]


def _amount(rng: random.Random) -> str:
    value = rng.choice([
        rng.randint(10, 999), rng.randint(100, 9999), rng.randint(1000, 99999), rng.randint(10000, 250000),
    ])
    paise = rng.choice([None, None, 0, rng.randint(1, 99)])
    if value >= 1000 and rng.random() < 0.55:
        whole = _indian_grouping(value)
    else:
        whole = str(value)
    if paise is None:
        return whole
    return f"{whole}.{paise:02d}"


def _indian_grouping(value: int) -> str:
    s = str(value)
    if len(s) <= 3:
        return s
    last3, rest = s[-3:], s[:-3]
    groups = []
    while len(rest) > 2:
        groups.insert(0, rest[-2:])
        rest = rest[:-2]
    if rest:
        groups.insert(0, rest)
    return ",".join(groups + [last3])


def _money(rng: random.Random) -> str:
    prefix = rng.choice(["Rs.", "Rs ", "Rs", "INR ", "INR", "₹", "₹ ", "Rs. "])
    return f"{prefix}{_amount(rng)}"


def _date(rng: random.Random) -> str:
    d, m, y = rng.randint(1, 28), rng.randint(1, 12), rng.choice([2025, 2026, 2027])
    style = rng.randint(0, 8)
    if style == 0:
        return f"{d:02d}-{m:02d}-{y}"
    if style == 1:
        return f"{d:02d}-{m:02d}-{y % 100:02d}"
    if style == 2:
        return f"{d:02d}/{m:02d}/{y}"
    if style == 3:
        return f"{d:02d}-{MONTHS[m - 1]}-{y % 100:02d}"
    if style == 4:
        return f"{d} {MONTHS[m - 1]} {y}"
    if style == 5:
        return f"{d:02d}{MONTHS[m - 1]}{y % 100:02d}"
    if style == 6:
        return f"{MONTHS[m - 1]} {d}, {y}"
    if style == 7:
        return f"{d:02d}-{MONTHS[m - 1].upper()}-{y}"
    return f"{d:02d}.{m:02d}.{y}"


def _time(rng: random.Random) -> str:
    if rng.random() < 0.5:
        return f"{rng.randint(1, 12)}:{rng.choice(['00', '15', '30', '45'])} {rng.choice(['AM', 'PM'])}"
    return f"{rng.randint(0, 23):02d}:{rng.randint(0, 59):02d}:{rng.randint(0, 59):02d}"


def _digits(rng: random.Random, n: int) -> str:
    return "".join(rng.choice("0123456789") for _ in range(n))


def _acct(rng: random.Random) -> str:
    last = _digits(rng, rng.choice([3, 4, 4, 4]))
    return rng.choice([f"XX{last}", f"xx{last}", f"X{last}", f"*{last}", f"XXXXXX{last}", f"**{last}", f"ending {last}"])


def _card(rng: random.Random) -> str:
    return rng.choice([f"XX{_digits(rng, 4)}", f"ending {_digits(rng, 4)}", f"xx{_digits(rng, 4)}", f"*{_digits(rng, 4)}"])


def _ref(rng: random.Random) -> str:
    return rng.choice([_digits(rng, 12), _digits(rng, 10), "".join(rng.choice("ABCDEFGHJKLMNPQRSTUVWXYZ0123456789") for _ in range(10))])


def _vpa(rng: random.Random) -> str:
    handle = rng.choice(["paytm", "ybl", "okaxis", "oksbi", "okhdfcbank", "ibl", "axl", "upi"])
    user = rng.choice(PEOPLE).split()[0].lower() + _digits(rng, rng.choice([0, 2, 4]))
    return f"{user}@{handle}"


def _phone(rng: random.Random) -> str:
    return rng.choice(["1800" + _digits(rng, 6), "1860" + _digits(rng, 7), "9" + _digits(rng, 9), "022" + _digits(rng, 8)])


def _url(rng: random.Random) -> str:
    return rng.choice([
        f"https://{rng.choice(['bit.ly', 'i.mp', 'tinyurl.com', 'p.paytm.me', 'hdfc.bank.in'])}/{_digits(rng, 4)}x",
        f"http://{rng.choice(['m.p-y.tm', 'axisbk.co', 'sbi.co.in', 'airtel.in'])}/{_digits(rng, 3)}",
        f"www.{rng.choice(['bescom.co.in', 'tatapower.com', 'jio.com', 'icicibank.com'])}",
    ])


SLOTS = {
    "amt": _money,
    "rawamt": _amount,
    "date": _date,
    "time": _time,
    "acct": _acct,
    "card": _card,
    "last4": lambda r: _digits(r, 4),
    "ref": _ref,
    "vpa": _vpa,
    "phone": _phone,
    "url": _url,
    "bank": lambda r: r.choice(BANKS)[0],
    "cardname": lambda r: f"{r.choice(BANKS)[0]} {r.choice(CARD_BRANDS)}",
    "merchant": lambda r: r.choice(MERCHANTS),
    "store": lambda r: r.choice(STORES),
    "name": lambda r: r.choice(PEOPLE),
    "city": lambda r: r.choice(CITIES),
    "citycode": lambda r: r.choice(CITY_CODES),
    "app": lambda r: r.choice(APPS),
    "wallet": lambda r: r.choice(WALLETS),
    "telco": lambda r: r.choice(TELCOS),
    "isp": lambda r: r.choice(ISPS),
    "discom": lambda r: r.choice(DISCOMS),
    "gasco": lambda r: r.choice(GASCOS),
    "dth": lambda r: r.choice(DTHS),
    "ott": lambda r: r.choice(OTTS),
    "insurer": lambda r: r.choice(INSURERS),
    "lender": lambda r: r.choice(LENDERS),
    "amc": lambda r: r.choice(AMCS),
    "fund": lambda r: r.choice(FUNDS),
    "fundshort": lambda r: r.choice(FUND_SHORT),
    "platform": lambda r: r.choice(PLATFORMS),
    "stock": lambda r: r.choice(STOCKS),
    "clinic": lambda r: r.choice(CLINICS),
    "doctor": lambda r: r.choice(DOCTORS),
    "salon": lambda r: r.choice(SALONS),
    "hotel": lambda r: r.choice(HOTELS),
    "movie": lambda r: r.choice(MOVIES),
    "cinema": lambda r: r.choice(CINEMAS),
    "event": lambda r: r.choice(EVENTS),
    "venue": lambda r: r.choice(VENUES),
    "brand": lambda r: r.choice(BRANDS),
    "phonemodel": lambda r: r.choice(PHONES),
    "month": lambda r: r.choice(MONTHS) + "'" + str(r.choice([25, 26])),
    "monthname": lambda r: r.choice(MONTH_NAMES),
    "purpose": lambda r: r.choice(PURPOSES),
    "issue": lambda r: r.choice(ISSUES),
    "otp": lambda r: _digits(r, r.choice([4, 6, 6])),
    "folio": lambda r: r.choice(["XXXXXXX", "XXXX", "", "91"]) + _digits(r, r.choice([4, 6, 8])),
    "nav": lambda r: f"{r.randint(10, 950)}.{_digits(r, 4)}",
    "units": lambda r: f"{r.randint(0, 400)}.{_digits(r, 3)}",
    "qty": lambda r: str(r.randint(1, 200)),
    "price": lambda r: f"{r.randint(50, 4000)}.{_digits(r, 2)}",
    "n": lambda r: str(r.randint(1, 12)),
    "days": lambda r: str(r.choice([28, 30, 56, 84, 90, 180, 365, 444])),
    "gb": lambda r: r.choice(["1", "1.5", "2", "3", "5", "10"]),
    "pct": lambda r: str(r.choice([10, 15, 20, 25, 30, 40, 50, 60, 70])),
    "rate": lambda r: r.choice(["9.99", "10.5", "10.99", "11.25", "7.1", "7.5", "6.8"]),
    "code": lambda r: r.choice(["SAVE50", "FEST20", "NEW100", "MEGA25", "WOW30", "FLAT40"]),
    "cons": lambda r: _digits(r, r.choice([7, 9, 10, 12])),
    "mobile": lambda r: r.choice(["98XXXXXX", "9XXXXXX", "97XXXXX"]) + _digits(r, 2),
    "loan": lambda r: r.choice(["LN", "PL", "HL", ""]) + _digits(r, r.choice([6, 8, 10])),
    "policy": lambda r: _digits(r, r.choice([8, 9, 10])),
    "umrn": lambda r: r.choice(["HDFC", "ICIC", "UTIB", "SBIN"]) + _digits(r, 15),
    "order": lambda r: r.choice(["#", "OD", "", "40"]) + _digits(r, r.choice([8, 10, 12])),
    "awb": lambda r: r.choice(["", "DL", "BD", "FMPC"]) + _digits(r, r.choice([9, 10, 12])),
    "pnr": lambda r: "".join(r.choice("ABCDEFGHJKLMNPQRSTUVWXYZ0123456789") for _ in range(6)),
    "pnr10": lambda r: _digits(r, 10),
    "flight": lambda r: (lambda a: f"{a[1]} {r.randint(100, 9999)}")(r.choice(AIRLINES)),
    "airline": lambda r: r.choice(AIRLINES)[0],
    "train": lambda r: r.choice(TRAINS),
    "trainno": lambda r: str(r.randint(12001, 22999)),
    "coach": lambda r: r.choice(["B2", "A1", "S4", "C3", "B5", "H1", "M2"]),
    "seat": lambda r: str(r.randint(1, 72)),
    "flat": lambda r: f"{r.choice(['A', 'B', 'C', 'D'])}-{r.randint(101, 1504)}",
    "vehicle": lambda r: f"{r.choice(['KA', 'MH', 'DL', 'TN', 'TS'])}{r.randint(1, 50):02d}{r.choice(['AB', 'MK', 'CX'])}{_digits(r, 4)}",
    "pran": lambda r: _digits(r, 12),
    "grams": lambda r: r.choice(["0.5", "1", "1.25", "2", "0.1", "5"]),
}

_SLOT_RE = re.compile(r"\{(\w+)\}")


def fill(template: str, rng: random.Random) -> str:
    return _SLOT_RE.sub(lambda m: SLOTS[m.group(1)](rng), template)


# ---------------------------------------------------------------------------------------------------------------
# Training templates
# ---------------------------------------------------------------------------------------------------------------
TEMPLATES: dict[str, list[str]] = {
    "BANK_TRANSACTION_ALERT": [
        'Dear UPI user A/C {acct} debited by {rawamt} on date {date} trf to {merchant} Refno {ref}. If not u? call {phone}. -SBI',
        'Dear SBI UPI User, ur A/c{acct} debited by Rs{rawamt} on {date} by (Ref no {ref})',
        '{amt} auto-debited from your {cardname} {card} for {ott} on {date} via SI.',
        'AutoPay executed: {amt} debited from A/c {acct} for {ott} on {date}.',
        'Your recurring payment of {amt} to {ott} was successful on {date}.',
        'Update! {amt} debited from {bank} {acct} on {date}. Info: UPI-{merchant}. Avl bal: {amt}',
        '{bank} Acct {acct} debited for {amt} on {date}; {merchant} credited. UPI:{ref}. Call {phone} for dispute.',
        'Spent {amt} {bank} Card no. {card} {date} {time} {merchant} Avl Lmt {amt}. SMS BLOCK {last4} to {phone}',
        'Dear Customer, {amt} debited from A/c {acct} on {date} to VPA {vpa}. UPI Ref {ref}.',
        "{amt} debited from {bank} A/c {acct} on {date} via UPI/DR/{ref}/{merchant}. Avl Bal {amt}. Not you? Call {phone}",
        "Sent {amt} From {bank} A/C {acct} To {merchant} On {date} Ref {ref} Not You? Call {phone}/SMS BLOCK UPI to {phone}",
        "{amt} spent on {cardname} {card} at {merchant} on {date}. Avl Lmt: {amt}. Not you? SMS BLOCK {last4} to {phone}",
        "Dear Customer, your A/c {acct} has been debited by {amt} on {date} towards {merchant}. Avl Bal: {amt}. -{bank}",
        "Your a/c no. {acct} is debited for {amt} on {date} and credited to a/c no. {acct} (UPI Ref no {ref}). If not done by you, call {phone} -{bank}",
        "ATM WDL: {amt} withdrawn from A/c {acct} on {date} at {city}. Avl Bal {amt}.",
        "{bank}: A/c {acct} debited {amt} on {date} by NACH-DR {lender}. Avl Bal {amt}",
        "EMI of {amt} for your loan a/c {loan} has been debited on {date}. Thank you for banking with {bank}.",
        "Txn of {amt} done on {bank} Card {card} at {merchant} on {date}. Avl limit: {amt}. Call {phone} if not you.",
        "IMPS: {amt} transferred from A/c {acct} to {name} A/c {acct} on {date}. Ref {ref}.",
        "Thank you for your payment of {amt} towards your {discom} bill for consumer no. {cons}. Transaction ID {ref}.",
        "Payment of {amt} for {telco} postpaid {mobile} is successful. Ref no {ref}. - {app}",
        "We have received your payment of {amt} towards {cardname} {card} on {date}. Thank you.",
        "Recharge of {amt} on {mobile} is successful. Plan: {gb}GB/day, validity {days} days. Txn ID {ref}.",
        "Your AutoPay of {amt} for {ott} has been successfully debited from A/c {acct} on {date}.",
        "Debit Card {card}: {amt} spent at POS {merchant} on {date}. Avl bal {amt}.",
        "{bank}: {amt} debited from your A/c {acct} for {fundshort} SIP via NACH on {date}. Avl Bal {amt}",
        "Bill payment of {amt} to {discom} from A/c {acct} via BillPay is successful on {date}. Ref {ref}.",
        "Money sent! {amt} paid to {name} via {app} UPI. UPI Ref: {ref}.",
        "Your {wallet} wallet has been debited with {amt} for {merchant} order {order}.",
        "Debit {amt} {bank} A/c {acct} {date} {time} ACH-DR-TP ACH INDIANCLEARI. Not You? SMS BLOCKALL CustID to {phone}",
        "Your standing instruction of {amt} for {lender} was executed successfully on {date}.",
        "Paid {amt} to {merchant} using {bank} card {card}. Thank you for shopping with us.",
        "FASTag {vehicle}: {amt} deducted at toll plaza on {date}. Bal {amt}.",
        "Dear Customer, {amt} has been deducted from your account {acct} towards {insurer} premium (policy {policy}) on {date}.",
        "Your payment of {amt} to {merchant} was successful. Order {order} confirmed.",
        "You've paid {amt} for {discom} electricity bill. Receipt no. {ref}. Thank you!",
        "{amt} paid successfully towards your {lender} loan EMI. Receipt {ref}.",
        "Thank you for shopping at {store}. Bill no {ref} for {amt} dated {date}. View your e-bill: {url}",
        "Your {isp} bill of {amt} has been paid successfully. Thank you for choosing us.",
        "Payment received! {amt} towards your {dth} account {cons}. Your balance is now {amt}.",
        "{amt} has been paid from your {bank} account {acct} to {vpa} on {date}. UPI Ref {ref}.",
        "Alert: {amt} spent using {bank} Credit Card {card} on {date} on {merchant}. Avl Limit: {amt}",
        "Your {lender} EMI of {amt} has been received on {date}. Thank you for the timely payment.",
        "Cash withdrawal of {amt} from your {bank} account {acct} at ATM {city} on {date} {time}.",
        "Your premium of {amt} for {insurer} policy {policy} has been received. Thank you for renewing.",
    ],
    "FUTURE_PRE_DEBIT_NOTICE": [
        "SIP Installment amount of {amt} for {n} SIP(s) will be debited on {date}. Pls ensure sufficient fund in Ac {acct}. Pls refer email for details.",
        "Pre-debit notification: AutoPay of {amt} for {ott} will be debited from your {bank} A/c {acct} on {date}.",
        "Dear Customer, your EMI of {amt} for loan a/c {loan} will be auto-debited on {date}. Please maintain sufficient balance in A/c {acct}.",
        "Reminder: your {ott} plan of {amt} will auto-renew on {date} using your card {card}. To cancel, visit {url}",
        "UPI-Mandate: {amt} will be debited from your A/c {acct} on {date} for {merchant}. To pause, use your UPI app.",
        "Your SIP of {amt} in {fund} is scheduled for {date}. Keep sufficient balance in your bank account {acct}.",
        "E-NACH: Installment of {amt} for your {lender} loan will be presented on {date}. Kindly keep sufficient funds to avoid bounce charges.",
        "Upcoming debit: {amt} towards {insurer} premium (Policy {policy}) will be debited from your account on {date}.",
        "Auto debit of {amt} for your {cardname} {card} is scheduled on {date} from A/c {acct}.",
        "Your standing instruction for {amt} to {lender} will be executed on {date}.",
        "Dear Investor, your SIP installment of {amt} under {fund} will be processed on {date}. Please ensure sufficient balance.",
        "{bank}: NACH debit of {amt} for {lender} is due on {date}. Ensure sufficient funds in your account.",
        "Your {ott} subscription will be charged {amt} on {date}.",
        "{amt} will be deducted from your {wallet} wallet on {date} for {merchant} autopay.",
        "Hi, your {ott} membership renews on {date}. {amt} will be charged to your {bank} card {card}.",
        "Your loan EMI of {amt} due on {date} will be collected through ECS from your bank account {acct}.",
        "Alert: Mandate execution scheduled. {amt} will be debited towards {fundshort} SIP on {date}.",
        "Gentle reminder: An amount of {amt} will be auto-debited on {date} towards your {lender} loan. Maintain adequate balance.",
        "Your {telco} postpaid bill of {amt} will be auto-paid on {date} from your {bank} card {card}.",
        "AutoPay alert: {amt} for {isp} broadband will be debited on {date} via UPI AutoPay.",
        "{amt} is scheduled to be debited from your account {acct} on {date} towards {insurer} renewal premium.",
        "Your next SIP instalment of {amt} for {fundshort} is due for debit on {date} from {bank} A/c {acct}.",
    ],
    "BILL_DUE_REMINDER": [
        "Your {discom} bill of {amt} for {month} is due on {date}. Pay now: {url}",
        "Dear Customer, your {telco} Postpaid bill for {mobile} of {amt} is due on {date}. Pay at {url} to avoid late fee.",
        "{cardname} {card} Statement: Total Amt Due {amt}, Min Amt Due {amt}, Payment Due Date {date}. Pay now: {url}",
        "Electricity bill for consumer no. {cons} is generated: {amt}, due date {date}. Pay online to avoid disconnection. -{discom}",
        "{discom}: Bill amount {amt} for CA No {cons}. Due date: {date}. Ignore if already paid.",
        "Reminder: {amt} is overdue on your {bank} credit card {card}. Pay immediately to avoid late payment charges.",
        "Your {insurer} policy {policy} premium of {amt} is due on {date}. Pay now to keep your cover active.",
        "Dear Resident, maintenance dues of {amt} for {month} are pending for flat {flat}. Kindly pay by {date}.",
        "Your {isp} broadband bill of {amt} has been generated. Due date {date}. Pay via {app}.",
        "{gasco}: Gas bill of {amt} for BP No {cons} is due on {date}. Pay online at {url}",
        "Water bill of {amt} for connection {cons} is due by {date}.",
        "School fee of {amt} for {monthname} is due on {date}. Please pay at the earliest.",
        "Your loan EMI of {amt} is overdue since {date}. Please pay immediately to avoid penal charges.",
        "Last day to pay your {discom} bill of {amt} is today. Pay now to avoid late fee.",
        "Your {telco} bill of {amt} was generated on {date}. Due date: {date}. Pay using {app}.",
        "{dth}: Your balance is {amt}. Please recharge with {amt} by {date} to continue enjoying your channels.",
        "Credit card statement generated: Total due {amt}, minimum due {amt}, due date {date}.",
        "Your {bank} card bill of {amt} is due in 3 days on {date}. Pay now to avoid interest charges.",
        "Property tax of {amt} for assessment no {cons} is due by {date}. Pay at {url}",
        "Outstanding of {amt} on your {lender} loan a/c {loan}. Please pay by {date}.",
        "Pay your {discom} bill of {amt} before {date} to avoid disconnection.",
        "Bill for {mobile} dated {date}: {amt}. Due by {date}. Ignore if paid.",
        "Your {lender} loan installment of {amt} is pending. Please pay by {date} to avoid bounce charges.",
        "Dear Member, your club membership fee of {amt} is due on {date}.",
        "Your minimum amount due of {amt} on {cardname} {card} is payable by {date}.",
        "Friendly reminder: rent of {amt} for {monthname} is due on {date}.",
    ],
    "MONEY_RECEIVED": [
        'Money Received! {amt} in {bank} A/c {acct} on {date} from {name} via IMPS. Avl bal {amt}',
        'Dear Customer, Acct {acct} is credited with {amt} on {date} from {vpa}. UPI:{ref}-{bank}.',
        '{name} paid you {amt} on {app}. It is now in your {bank} account.',
        'Your {insurer} claim {ref} is approved. {amt} transferred to your account {acct}.',
        "{amt} credited to {bank} A/c {acct} on {date} by NEFT from {name}. Avl Bal {amt}",
        "Your A/c {acct} is credited with {amt} on {date} by UPI ref {ref} from {vpa}.",
        "Salary of {amt} has been credited to your account {acct} on {date}.",
        "Refund of {amt} for your order {order} has been credited to your {bank} account {acct}.",
        "Cashback of {amt} credited to your {wallet} wallet. Check balance in app.",
        "You have received {amt} from {name} on {app}. UPI Ref {ref}.",
        "Dear Customer, interest of {amt} has been credited to your savings account {acct} on {date}.",
        "Dividend of {amt} for {stock} has been credited to your bank a/c {acct}.",
        "Income tax refund of {amt} has been credited to your account {acct}.",
        "{amt} received in your {bank} A/c {acct} from {name} via IMPS on {date}. Ref {ref}.",
        "Credit Alert: {amt} credited to A/c {acct} on {date}. Info: NEFT-{name}. Avl Bal {amt}",
        "Your refund of {amt} from {merchant} has been processed and credited to your card {card}.",
        "Reversal of {amt} credited to your A/c {acct} for failed transaction {ref}.",
        "{amt} deposited in your account {acct} by cash on {date}.",
        "{name} has sent you {amt} via {app}. Money added to your bank account {acct}.",
        "Your claim of {amt} with {insurer} has been settled and credited to your bank account.",
        "Dear Customer, {amt} is credited to your A/c {acct} on {date} by transfer from {name}. -{bank}",
        "Received {amt} in your {wallet} wallet from {name}.",
        "Your FD {ref} has matured. Maturity amount of {amt} credited to your account {acct}.",
        "Redemption amount of {amt} has been credited to your bank account {acct}.",
        "Hurray! {amt} cashback credited for your {merchant} order. -{app}",
    ],
    "INVESTMENT_CONFIRMATION": [
        '{platform}: Allotment done - {units} units of {fund} at NAV {nav} for {amt} (Folio {folio}). Thank you for investing.',
        'Thank you for investing with {amc}. {units} units allotted in {fund} at NAV {nav}.',
        '{amt} deposited in your NPS Tier I account (PRAN {pran}) on {date} has been invested in your chosen schemes.',
        '{amt} has been invested in {fund} on {date}. You got {units} units.',
        '{platform}: Your SIP order for {fundshort} is complete. {amt} invested. You got {units} units.',
        'Your PPF deposit of {amt} for this financial year has been received. -{bank}',
        "Dear Investor, Your SIP installment in Folio-{folio} under {fund} for {amt} is processed @NAV of Rs. {nav} and {units} units are allotted. Rgds,{amc}.",
        "Purchase of {units} units in {fund} for {amt} at NAV {nav} has been processed for Folio {folio}. - CAMS",
        "Your SIP purchase of {amt} in {fund} has been successfully processed. Units allotted: {units} at NAV {nav}. Folio {folio}.",
        "Investment of {amt} in {fund} confirmed on {date}. {units} units allotted at NAV {nav}. -{platform}",
        "Redemption of {units} units of {fund} processed at NAV {nav}. Amount {amt} will be credited to your bank account in 2-3 working days.",
        "Your order to buy {qty} shares of {stock} at {price} has been executed on NSE.",
        "Dear Investor, we have received {amt} towards your SIP in {fund}. Units will be allotted at the applicable NAV. -KFintech",
        "NPS: Contribution of {amt} credited to PRAN {pran} on {date}. Units allotted at NAV {nav}.",
        "Your Fixed Deposit of {amt} has been booked for {days} days at {rate}% p.a. FD No {ref}.",
        "You bought {grams} gm of 24K digital gold for {amt} on {platform}.",
        "Switch of {units} units from {fund} to {fund} has been processed at NAV {nav}.",
        "Your lumpsum investment of {amt} in {fund} is successful. Allotment NAV: {nav}.",
        "{platform}: Order for {fund} of {amt} placed successfully. Units will be allotted by {date}.",
        "Units allotted: {units} in {fund} (Folio {folio}) against your SIP of {amt} dated {date}.",
        "Trade confirmation: Bought {qty} {stock} @ {price}. Contract note sent to your registered email.",
        "Your SGB application for {grams} grams worth {amt} has been processed.",
        "Dear Unitholder, {units} units have been allotted in {fund} for your purchase of {amt} on {date}.",
        "SIP of {amt} in {fund} successful. NAV {nav}, units {units}. -{platform}",
        "Your RD installment of {amt} for {monthname} has been received. -{bank}",
        "Sell order for {qty} shares of {stock} executed at {price}. Funds will be credited on T+1.",
    ],
    "MANDATE_SETUP": [
        '{platform}: Your monthly SIP of {amt} in {fund} is now active. Next instalment date: {date}.',
        'Standing Instruction for {ott} has been deleted from your {cardname} {card} as requested.',
        'AutoPay for {merchant} deactivated successfully. You will not be charged again.',
        'Your SIP has been started: {amt} every month in {fundshort}.',
        'Your e-mandate request is accepted. {lender} can now debit up to {amt} from your account.',
        "Your UPI AutoPay mandate for {merchant} of up to {amt} has been successfully created. Frequency: monthly.",
        "e-Mandate registration for {lender} (UMRN {umrn}) is successful for a maximum of {amt}.",
        "Your NACH mandate for {amt} in favour of {lender} has been registered with {bank}.",
        "Standing Instruction for {ott} of {amt} per month has been set up on your {bank} card {card}.",
        "Your AutoPay for {ott} has been cancelled successfully. No further debits will happen.",
        "SIP registered successfully: {amt} monthly in {fund} starting {date}. -{platform}",
        "Your e-mandate with {bank} has been modified. New maximum amount: {amt}.",
        "UPI mandate for {merchant} has been paused till {date}.",
        "Your SIP in {fund} of {amt} has been cancelled as requested.",
        "Mandate {umrn} for {amt} has been revoked as per your request.",
        "Autopay set up for your {telco} postpaid bill on {bank} card {card}. Max limit {amt}.",
        "Your request to register an e-NACH for loan {loan} is approved. Debit limit: {amt}.",
        "You have successfully set up UPI AutoPay of {amt} for {isp} on {app}.",
        "Your SIP registration for {fundshort} is confirmed. Installment {amt} on the 5th of every month.",
        "Your autopay mandate for {ott} has been updated. Maximum debit: {amt}.",
        "Mandate revoked: {merchant} will no longer be able to debit your {bank} A/c {acct}.",
    ],
    "PROMOTIONAL_OFFER": [
        'Health insurance for your family from {amt}/day. Get a free quote in 2 minutes. {url}',
        'Plans starting at {amt}/month. Buy now and save tax under section 80C. Call {phone}',
        'Protect your family with a {amt} cover at {amt}/month. Get a quote today!',
        'Get {pct}% off on your first order with {brand}. Download the app now.',
        "Get a Personal Loan of up to {amt} at just {rate}% p.a. EMI starting {amt}. Apply now: {url} T&C apply",
        "Pre-approved {bank} Credit Card with a limit of {amt}! Lifetime free. Apply by {date}: {url}",
        "Flat {pct}% off on {brand} this weekend! Use code {code}. Shop now {url}",
        "Recharge with {amt} and get {gb}GB extra data! Offer valid till {date}.",
        "Your credit score is ready! Check now and get loan offers up to {amt}: {url}",
        "Pay your electricity bills with {app} and win cashback up to {amt}! Offer valid till {date}.",
        "EMI starting {amt}/month on the new {phonemodel}. Visit your nearest {store} store today.",
        "Dear Customer, you are eligible for a top-up loan of {amt}. Reply YES to apply. T&C",
        "Invest in {fundshort} NFO. SIP starting {amt}. NFO closes on {date}. Read offer documents carefully.",
        "Upgrade to {telco} Unlimited at just {amt}/month. Offer ends {date}. Click {url}",
        "Get term insurance cover of {amt} at just {amt}/month. Call {phone}",
        "Mega sale: {amt} off on orders above {amt}. Use code {code}. Hurry!",
        "Congratulations! You have won a voucher worth {amt}. Claim before {date}: {url}",
        "Get instant gold loan up to {amt} at lowest rates. Visit {bank} branch today.",
        "Book your dream home with just {amt} down payment. EMIs starting {amt}. Call {phone}",
        "Your exclusive offer of {pct}% cashback on bill payments ends {date}. Pay now on {app}.",
        "Switch to {telco} postpaid and get {ott} free. Plans start at {amt}/month.",
        "No-cost EMI on electronics above {amt}. Limited period offer at {store}!",
        "Apply for {bank} Platinum card and get {amt} welcome bonus. Apply: {url}",
        "Your loan of {amt} is approved in principle! Complete KYC to get funds in 10 mins: {url}",
        "Last chance! Get {pct}% off on {ott} annual plan. Subscribe before {date}.",
        "Earn up to {rate}% returns with {bank} FD. Open online in 5 minutes: {url}",
        "Big Billion Days: up to {pct}% off on {brand}. Starts {date}. Download the app now.",
        "Car loan at {rate}% p.a. with EMI as low as {amt}. Offer valid till {date}. Call {phone}",
    ],
    "GENERAL_OR_OTHER": [
        'Dear Customer, your {bank} A/c {acct} balance is {amt} as on {date} {time}.',
        'Your Aadhaar authentication was successful on {date} at {time} for {bank}. If not you, report on 1947.',
        "Login to {app} successful on {date} {time}. If this wasn't you, reset your password.",
        'Your {bank} A/c {acct} has a balance of {amt} as of {date}.',
        'Your request to update your email ID has been processed successfully.',
        "{otp} is your OTP for {purpose}. Valid for 5 minutes. Do not share it with anyone. -{bank}",
        "Your OTP for transaction of {amt} at {merchant} is {otp}. Do not share this with anyone.",
        "Use {otp} as one time password to log in to {app}. Never share your OTP.",
        "Your parcel AWB {awb} from {merchant} is out for delivery today. Share delivery OTP {otp} with the agent.",
        "Your {merchant} order {order} has been shipped and will be delivered by {date}.",
        "Delivered: Your package {order} was delivered on {date}. Rate your experience.",
        "Available balance in your A/c {acct} is {amt} as on {date}. -{bank}",
        "Your account statement for {monthname} has been sent to your registered email id.",
        "Your KYC is due for update. Please update by {date} to avoid restrictions on your account.",
        "Your debit card {card} has been blocked as requested. A new card will be dispatched shortly.",
        "Your payment of {amt} to {merchant} has failed. Any amount debited will be refunded in 5-7 working days.",
        "Transaction of {amt} on card {card} was declined due to incorrect PIN.",
        "Hi, are we meeting at {time} today? Call me when you're free.",
        "Happy birthday {name}! Have a wonderful year ahead.",
        "Your complaint {ref} regarding {issue} has been resolved. Thank you for contacting us.",
        "Data alert: You have used 90% of your daily data quota on {mobile}.",
        "New login to {bank} NetBanking from a new device on {date} {time}. If not you, call {phone}.",
        "Your password was changed successfully. If you did not do this, contact us immediately.",
        "Your vehicle {vehicle} PUC expires on {date}. Renew at the nearest centre.",
        "Your {telco} prepaid plan expires on {date}. Recharge to continue enjoying our services.",
        "Your Aadhaar has been successfully linked with your PAN.",
        "Your LPG cylinder booking {ref} is confirmed. Delivery expected by {date}.",
        "Power supply will be interrupted in your area on {date} from 10 AM to 4 PM due to maintenance. -{discom}",
        "Meter reading for consumer {cons} taken on {date}: {qty} units consumed.",
        "Your {telco} postpaid plan has been changed effective {date}.",
        "Your {cardname} is now active. Set your PIN at {url}.",
        "Your SIP statement for {monthname} has been emailed to you. -{amc}",
        "Reached home safely. Will call you tomorrow.",
        "Your cheque book request has been processed and will be delivered within 7 days.",
        "Dear Customer, your UPI PIN was set successfully for A/c {acct}.",
        "Your {merchant} order {order} has been cancelled. Refund, if any, will be initiated.",
        "Your request for {issue} has been registered. Reference {ref}.",
        "Your insufficient balance caused the NACH debit for {lender} to fail. Charges may apply.",
        "OTP {otp} to verify your mobile number on {app}. Valid for 10 mins.",
        "Your account {acct} has been credited with reward points worth 250 points.",
        "Thanks! I'll send the documents by evening.",
    ],
    "APPOINTMENT_BOOKING": [
        "{clinic}: Your appointment with Dr. {doctor} is confirmed for {date} at {time}. Token {n}.",
        "Reminder: Your consultation with Dr. {doctor} at {clinic} is scheduled on {date} at {time}.",
        "{salon}: Your haircut appointment is booked for {date} at {time}. See you soon!",
        "Your lab test booking for full body checkup is confirmed. Sample collection on {date} at {time}.",
        "Practo: Appointment rescheduled to {date} {time} with Dr. {doctor}.",
        "Your car service appointment at the authorised service centre is confirmed for {date} at {time}.",
        "Dental checkup reminder: {date} at {time} with Dr. {doctor}, {clinic}.",
        "Your physiotherapy session at {clinic} is booked for {date} at {time}.",
        "Appointment confirmed: Dr. {doctor} (Cardiology), {clinic}, {date} {time}. Please arrive 15 mins early.",
        "{salon}: Your spa appointment on {date} at {time} is confirmed.",
        "Your vaccination slot at {clinic} is booked for {date} at {time}.",
        "Your eye checkup appointment with Dr. {doctor} at {clinic} on {date} at {time} is confirmed.",
    ],
    "TRAVEL_OR_STAY_BOOKING": [
        "{airline} Flight {flight} from {citycode} to {citycode} on {date} at {time} confirmed. PNR: {pnr}.",
        "IRCTC: PNR {pnr10} Train {trainno} {train} on {date}. Coach {coach} Berth {seat}. Chart prepared.",
        "{hotel} booking confirmed! Check-in {date} 2:00 PM, Check-out {date}. Booking ID {ref}.",
        "Web check-in is open for your flight {flight} on {date}. Check in now: {url}",
        "Your bus ticket {ref} from {city} to {city} on {date} at {time} is confirmed. Seat {seat}.",
        "PNR {pnr10}: Train {trainno} {train} {date}. CNF {coach}/{seat}. Have a happy journey.",
        "Your stay at {hotel}, {city} is confirmed for {date}. Booking ref {ref}.",
        "Boarding pass for {flight} {citycode}-{citycode} on {date}: Gate closes at {time}. PNR {pnr}.",
        "Your {airline} flight {flight} on {date} has been rescheduled to depart at {time}. PNR {pnr}.",
        "MakeMyTrip: Your trip to {city} is confirmed. Flight {flight} on {date} and hotel {hotel}.",
    ],
    "EVENT_OR_MOVIE_TICKET": [
        "BookMyShow: {n} tickets for {movie} at {cinema} on {date} {time} confirmed. Booking ID {ref}. Screen {n}.",
        "Your tickets for {event} at {venue} on {date} are confirmed. Entry opens at {time}.",
        "PVR: Booking confirmed for {movie}, {date}, {time}, Audi {n}, Seats F{n}, F{n}.",
        "District: Your pass for {event} on {date} is ready. Show the QR code at entry.",
        "Your movie ticket for {movie} at {cinema} on {date} at {time} is confirmed. Row G, Seat {n}.",
        "Paytm Insider: {n} tickets for {event}, {venue}, {date}. Gates open {time}.",
        "INOX: {movie} | {date} | {time} | Screen {n} | Seats {n}. Enjoy the show!",
        "Match ticket confirmed: {event} at {venue} on {date}, {time}. Stand C, Seat {n}.",
    ],
}

# Hand-written examples that the first version of the model was trained on, kept with their (updated) labels.
CURATED_EXAMPLES: list[tuple[str, str]] = [
    ("Debit INR 5000.00 Axis Bank A/c XX6174 10-12-26 07:14:58 ACH-DR-TP ACH INDIANCLEARI WhatsApp BAL to 917036165000 Not You? SMS BLOCKALL CustID to 919951860002", "BANK_TRANSACTION_ALERT"),
    ("Debit INR 12500.00 Axis Bank A/c XX6174 11-12-26 08:30:10 NACH-DR-HDFC MF SIP Not You? SMS BLOCKALL", "BANK_TRANSACTION_ALERT"),
    ("INR 2,450.00 debited from HDFC Bank A/c XX4812 on 10-12-26 via UPI/DR/432198765432 to BLINKIT. Avl Bal INR 51,220.40.", "BANK_TRANSACTION_ALERT"),
    ("Rs. 1,500.00 debited from HDFC Bank A/c XX1234 at APOLLO HOSPITAL on 10-12-26 09:15:00. Avl Bal Rs. 50,000.00.", "BANK_TRANSACTION_ALERT"),
    ("Spent Rs. 3,200.00 on ICICI Bank Card XX9911 at TAJ HOTEL on 10-12-26. Avl Limit Rs. 1,20,000.", "BANK_TRANSACTION_ALERT"),
    ("INR 850 debited from SBI A/c X4321 at LAKME SALON on 09-12-26 14:20:00. UPI Ref 512345678901. Avl Bal Rs. 22,100.", "BANK_TRANSACTION_ALERT"),
    ("Rs. 4,500.00 paid at FORTIS DIAGNOSTIC LAB using Kotak Card XX3344 on 10-12-26. Available Balance Rs. 60,000.", "BANK_TRANSACTION_ALERT"),
    ("Axis Bank: A/c XX6174 debited by INR 999.00 on 10-12-26 ECS-DR-AIRTEL. Bal INR 42,100.00.", "BANK_TRANSACTION_ALERT"),
    ("ICICI Bank Acct XX2001 debited for Rs 1800.00 on 10-Dec-26; UPI/DR/9988776655 DR LAL PATHLABS. Avl Bal Rs 88000.", "BANK_TRANSACTION_ALERT"),
    ("SBI: Dear Customer, Your A/c X9876 is debited by Rs. 750.00 on 10Dec26 transfer to MANIPAL CLINIC Ref No 123456789.", "BANK_TRANSACTION_ALERT"),
    ("INR 50,000.00 credited to HDFC Bank A/c XX4812 on 10-12-26 via NEFT-CR-SALARY. Avl Bal INR 1,50,000.00.", "MONEY_RECEIVED"),
    ("Rs 2000 withdrawn at HDFC ATM on 10-12-26 11:10:00 from A/c XX1122. Avl Bal Rs 18,450.", "BANK_TRANSACTION_ALERT"),
    ("You have spent USD 45.00 on Axis Bank Credit Card XX7788 at MARRIOTT RESORT on 10-12-26. Not you? Call 1800.", "BANK_TRANSACTION_ALERT"),
    ("Alert: INR 650.00 debited from Kotak A/c XX5511 on 10-12-26 via IMPS/DR/4455667788 to PVR CINEMAS.", "BANK_TRANSACTION_ALERT"),
    ("Your A/c XX6174 is debited with INR 3000.00 on 10-12-26 07:14:58 ACH-DR-TP CLEARING. WhatsApp BAL.", "BANK_TRANSACTION_ALERT"),
    ("Rs. 1,200.00 debited from A/c XX8899 at CITY DENTAL CLINIC on 10-12-26. Avl Bal Rs. 34,500.", "BANK_TRANSACTION_ALERT"),
    ("Debit Alert: Rs. 2,100.00 spent at OYO ROOMS via UPI on 10-12-26 from A/c XX7712. Avl Bal Rs. 15,000.", "BANK_TRANSACTION_ALERT"),
    ("Credited INR 1200.00 to Axis Bank A/c XX6174 on 10-12-26 Refund from AMAZON. Avl Bal INR 45,000.", "MONEY_RECEIVED"),
    ("Txn Alert: Rs 450 debited from Yes Bank A/c XX3210 on 10-12-26 POS purchase at SPA WELLNESS.", "BANK_TRANSACTION_ALERT"),
    ("Rs. 8,000.00 debited from ICICI A/c XX1009 on 10-12-26 NEFT-DR to HDFC MUTUAL FUND.", "BANK_TRANSACTION_ALERT"),
    ("SIP Installment amount of Rs. 75000.0 for 10 SIP(s) will be debited on 10-12-2026. Pls ensure sufficient fund in Ac X2001. Pls refer email for details.", "FUTURE_PRE_DEBIT_NOTICE"),
    ("Pre-debit notification: Your AutoPay mandate of Rs. 649.00 for Netflix will be auto-debited on 15-12-2026 from A/c XX4812.", "FUTURE_PRE_DEBIT_NOTICE"),
    ("Dear Customer, your EMI of Rs. 18,500.00 is due on 05-01-2027 and will be debited via NACH mandate. Please maintain sufficient balance in A/c XX6174.", "FUTURE_PRE_DEBIT_NOTICE"),
    ("Upcoming SIP alert: INR 10,000 will be deducted on 18-Dec-2026 from HDFC A/c XX1234. Keep sufficient funds.", "FUTURE_PRE_DEBIT_NOTICE"),
    ("E-Mandate alert: Rs. 499 for Spotify AutoPay will be charged on 20-12-2026. Ensure sufficient funds in Ac XX9012.", "FUTURE_PRE_DEBIT_NOTICE"),
    ("HDFC Bank Credit Card XX4812 Bill Due: Total Due Rs. 24,500.00, Min Due Rs. 1,225.00 payable by 25-Dec-2026.", "BILL_DUE_REMINDER"),
    ("Standing instruction of Rs. 5,000.00 for Mutual Fund SIP is scheduled to be debited on 12-12-2026. Maintain sufficient funds.", "FUTURE_PRE_DEBIT_NOTICE"),
    ("Reminder: Your electricity bill of Rs. 3,420.00 is due on 16-Dec-2026. Pay before due date to avoid late fee.", "BILL_DUE_REMINDER"),
    ("Auto-debit notice: INR 1,499.00 for Amazon Prime renewal will be debited on 22-12-2026 from ICICI A/c XX2001.", "FUTURE_PRE_DEBIT_NOTICE"),
    ("Your loan installment of Rs. 12,300 will be debited on 01-01-2027. Pls ensure sufficient fund in Ac X4321.", "FUTURE_PRE_DEBIT_NOTICE"),
    ("Axis Bank: Upcoming AutoPay of Rs. 799.00 to Apple Services will be debited on 19-12-2026.", "FUTURE_PRE_DEBIT_NOTICE"),
    ("Credit Card statement generated: Total Due INR 15,800 due date 28-12-2026. Minimum due INR 790.", "BILL_DUE_REMINDER"),
    ("Apollo Clinic: Your doctor appointment with Dr. Mehta is scheduled on 24 Jun 2025 at 10:30 AM.", "APPOINTMENT_BOOKING"),
    ("Practo: Appointment confirmed with Dr. Priya Sharma at Manipal Hospital on 15-Dec-2026 at 04:00 PM. Token #14.", "APPOINTMENT_BOOKING"),
    ("Reminder: Your dental checkup appointment with Dr. Rao at Smile Dental Clinic is on 18-12-2026 at 11:00 AM.", "APPOINTMENT_BOOKING"),
    ("Lakme Salon: Your haircut & grooming appointment is confirmed for 14-Dec-2026 at 5:30 PM. Slot booked.", "APPOINTMENT_BOOKING"),
    ("Fortis Hospital OPD: Your consultation with Dr. Ananya Nair is booked on 20-12-2026 at 09:30 AM.", "APPOINTMENT_BOOKING"),
    ("Healthians: Your diagnostic lab visit for blood checkup is scheduled on 16-12-2026 at 07:30 AM.", "APPOINTMENT_BOOKING"),
    ("Max Hospital: Your physiotherapy consultation with Dr. Vikram Singh has been rescheduled to 22-12-2026 at 3:00 PM.", "APPOINTMENT_BOOKING"),
    ("Your appointment at Medanta Clinic with Dr. Kapoor is confirmed for 19 Dec 2026 at 10:00 AM.", "APPOINTMENT_BOOKING"),
    ("Dr. Verma Eye Clinic: Your consultation slot is confirmed on 21-12-2026 at 12:15 PM.", "APPOINTMENT_BOOKING"),
    ("Urban Company Salon: Your spa appointment is scheduled on 17-12-2026 at 2:00 PM.", "APPOINTMENT_BOOKING"),
    ("Vaccination appointment confirmed at Apollo Hospital on 23-Dec-2026 at 11:30 AM. Patient Token 08.", "APPOINTMENT_BOOKING"),
    ("Dentist appt confirmed with Dr. Kulkarni on 26-12-2026 at 6:00 PM at City Dental Care.", "APPOINTMENT_BOOKING"),
    ("IndiGo Flight 6E 2145 from BLR to DEL on 28 Jun 2025 at 07:15 AM confirmed. PNR: AB12CD. Gate 14.", "TRAVEL_OR_STAY_BOOKING"),
    ("IRCTC Train 12951 Rajdhani Express on 02 Jul 2025 at 16:30. PNR: 4521897630 Coach B2 Berth 24 Confirmed.", "TRAVEL_OR_STAY_BOOKING"),
    ("Taj West End Hotel booking confirmed! Check-in on 25 Jun 2025 at 2:00 PM. Booking ID: TAJ88412.", "TRAVEL_OR_STAY_BOOKING"),
    ("Air India Flight AI 804 from BOM to DEL on 18-Dec-2026 at 09:45 AM. PNR: XY98ZT Terminal 2.", "TRAVEL_OR_STAY_BOOKING"),
    ("Vistara boarding pass ready for Flight UK 812 BLR to BOM on 20-Dec-2026. Web check-in complete.", "TRAVEL_OR_STAY_BOOKING"),
    ("MakeMyTrip Hotel Booking Confirmed: Marriott Resort Goa. Check-in 24-Dec-2026 2:00 PM, Check-out 27-Dec-2026.", "TRAVEL_OR_STAY_BOOKING"),
    ("Airbnb reservation confirmed! Stay at Coorg Villa Check-in on 29 Dec 2026 at 3:00 PM. Booking ID: HM88123.", "TRAVEL_OR_STAY_BOOKING"),
    ("IRCTC: PNR 6543210987 Train 20607 Vande Bharat Express 19-Dec-2026 06:00 AM Coach C4 Seat 12.", "TRAVEL_OR_STAY_BOOKING"),
    ("Akasa Air Flight QP 1345 confirmed on 22-Dec-2026 18:20. PNR: AK77PQ. Boarding Gate 7.", "TRAVEL_OR_STAY_BOOKING"),
    ("OYO Room Booking ID OYO99412 confirmed for 15-Dec-2026 Check-in 12:00 PM at OYO Townhouse.", "TRAVEL_OR_STAY_BOOKING"),
    ("Hyatt Regency itinerary: Your hotel stay reservation is confirmed for 30-Dec-2026 check-in 2:00 PM.", "TRAVEL_OR_STAY_BOOKING"),
    ("Emirates Flight EK 565 from BLR to DXB on 05 Jan 2027 at 04:30 AM. PNR: EM45KR.", "TRAVEL_OR_STAY_BOOKING"),
    ("BookMyShow: Movie ticket confirmed for Dune at PVR Orion Mall on 10 May 2025 at 7:00 PM. Booking ID: BMS77321.", "EVENT_OR_MOVIE_TICKET"),
    ("INOX Cinema: 2 movie tickets booked for Interstellar on 18-Dec-2026 at 8:30 PM. Audi 3 Seats G10, G11.", "EVENT_OR_MOVIE_TICKET"),
    ("Paytm Insider: Concert pass confirmed for Coldplay Live Show on 21-Dec-2026 at 6:00 PM at DY Patil Stadium.", "EVENT_OR_MOVIE_TICKET"),
    ("Cinepolis: Your showtime ticket for Pushpa 2 on 15-Dec-2026 at 9:15 PM Screen 2 Row F is confirmed.", "EVENT_OR_MOVIE_TICKET"),
    ("Zomato Live: Event entry pass confirmed for Standup Comedy Show on 22-Dec-2026 at 7:30 PM.", "EVENT_OR_MOVIE_TICKET"),
    ("BookMyShow: Match ticket confirmed for IPL at Chinnaswamy Stadium on 12-Apr-2027 at 7:30 PM.", "EVENT_OR_MOVIE_TICKET"),
    ("PVR Cinemas: Ticket Booking ID PVR88321 for Gladiator 2 on 19-Dec-2026 6:45 PM Audi 1.", "EVENT_OR_MOVIE_TICKET"),
    ("District: Your theatre event tickets are confirmed for 24-Dec-2026 at 8:00 PM.", "EVENT_OR_MOVIE_TICKET"),
    ("482910 is your OTP for Axis Bank login. Valid for 5 minutes. Do not share with anyone.", "GENERAL_OR_OTHER"),
    ("Your verification code is 774123. Use this passcode within 10 minutes.", "GENERAL_OR_OTHER"),
    ("Delhivery: Your parcel AWB DL9988776655 is out for delivery today. Share delivery OTP 4321 with agent.", "GENERAL_OR_OTHER"),
    ("BlueDart: Package AWB BD123456789 has been delivered successfully on 10-12-26.", "GENERAL_OR_OTHER"),
    ("Ekart Logistics: Your shipment tracking ID FMPC12345678 has been dispatched and is arriving tomorrow.", "GENERAL_OR_OTHER"),
    ("Jio: Your recharge of Rs 299 with 2GB/day data for 28 days validity is successful.", "BANK_TRANSACTION_ALERT"),
    ("Airtel: You have used 90% of your daily 1.5 GB data pack.", "GENERAL_OR_OTHER"),
    ("Mega Sale! Get flat 50% off discount on all shoes today. Use coupon SAVE50 and shop now.", "PROMOTIONAL_OFFER"),
    ("Hey are we still meeting for dinner at 8pm tonight? Call me when you reach home.", "GENERAL_OR_OTHER"),
    ("Thanks! Reaching in 15 minutes, see you tomorrow.", "GENERAL_OR_OTHER"),
    ("Your Amazon order has been shipped via courier and will be delivered by Friday.", "GENERAL_OR_OTHER"),
    ("Dear user, your MPIN reset code is 908172. Do not share.", "GENERAL_OR_OTHER"),
]

SENDER_HEADERS = {
    "BANK_TRANSACTION_ALERT": ["{p}-{bank}-S", "{p}-{bank}-T", "{p}-{bank}", "{p}-AIRTEL-S", "{p}-PAYTMB-T"],
    "FUTURE_PRE_DEBIT_NOTICE": ["{p}-{bank}-S", "{p}-BSESTR-S", "{p}-NACHMF-S", "{p}-NFLIX-S"],
    "BILL_DUE_REMINDER": ["{p}-BESCOM-S", "{p}-AIRTEL-S", "{p}-{bank}-S", "{p}-TATAPW-S", "{p}-LICIND-S"],
    "MONEY_RECEIVED": ["{p}-{bank}-S", "{p}-{bank}-T", "{p}-PHONPE-S", "{p}-AMZPAY-S"],
    "INVESTMENT_CONFIRMATION": ["{p}-QNTAMC-S", "{p}-CAMSPL-S", "{p}-KFINTK-S", "{p}-GROWWS-S", "{p}-ZERODH-S"],
    "MANDATE_SETUP": ["{p}-{bank}-S", "{p}-NPCIUP-S", "{p}-GROWWS-S"],
    "PROMOTIONAL_OFFER": ["{p}-{bank}-P", "{p}-AMAZON-P", "{p}-JIOINF-P", "{p}-BAJFIN-P", "{p}-OFFERS-P"],
    "GENERAL_OR_OTHER": ["{p}-{bank}-T", "{p}-DLVERY-S", "{p}-AMAZON-S", "9876543210", "+919812345678"],
    "APPOINTMENT_BOOKING": ["{p}-APOLLO-S", "{p}-PRACTO-S", "{p}-LAKMES-S"],
    "TRAVEL_OR_STAY_BOOKING": ["{p}-IRCTCI-S", "{p}-INDIGO-S", "{p}-MMTRIP-S"],
    "EVENT_OR_MOVIE_TICKET": ["{p}-BMSHOW-S", "{p}-PVRCIN-S", "{p}-INSIDR-S"],
}
_DLT_PREFIXES = ["VM", "AD", "JD", "BZ", "VK", "AX", "TM", "JM", "BP", "CP"]


def _sender(label: str, rng: random.Random) -> str:
    pattern = rng.choice(SENDER_HEADERS[label])
    return pattern.replace("{p}", rng.choice(_DLT_PREFIXES)).replace("{bank}", rng.choice(BANKS)[1])


def _vary(text: str, rng: random.Random) -> str:
    """Surface variation real SMS show: all caps, a greeting, a sign-off, spacing."""
    roll = rng.random()
    if roll < 0.08:
        text = text.upper()
    elif roll < 0.16:
        text = "Dear Customer, " + text[0].lower() + text[1:]
    elif roll < 0.20:
        text = text + " -" + rng.choice(BANKS)[0]
    if rng.random() < 0.05:
        text = text.replace(". ", ".")
    return text


def generate_training_examples(seed: int = 7, per_label: int = 600) -> list[tuple[str, str, int, str]]:
    """Returns (sender, body, label index, template id). Every label gets about `per_label` examples."""
    rng = random.Random(seed)
    examples: list[tuple[str, str, int, str]] = []
    for label, templates in TEMPLATES.items():
        per_template = max(4, per_label // len(templates))
        for t_idx, template in enumerate(templates):
            for _ in range(per_template):
                body = _vary(fill(template, rng), rng)
                sender = _sender(label, rng) if rng.random() < 0.6 else ""
                examples.append((sender, body, LABEL_INDEX[label], f"{label}#{t_idx}"))
    for c_idx, (body, label) in enumerate(CURATED_EXAMPLES):
        for _ in range(3):
            examples.append(("", body, LABEL_INDEX[label], f"curated#{c_idx}"))
    return examples


# ---------------------------------------------------------------------------------------------------------------
# Held-out evaluation set: written separately, never trained on. (sender, body, label)
# ---------------------------------------------------------------------------------------------------------------
EVAL_SET: list[tuple[str, str, str]] = [
    # Payment done
    ("VM-HDFCBK-S", "Update! INR 1,249.00 debited from HDFC Bank XX2231 on 03-DEC-25. Info: UPI-ZOMATO LIMITED. Avl bal: INR 8,402.15", "BANK_TRANSACTION_ALERT"),
    ("AD-ICICIT-S", "ICICI Bank Acct XX719 debited for Rs 3,100.00 on 28-Nov-25; MAX HYPERMARKET credited. UPI:533817264990. Call 18002662 for dispute.", "BANK_TRANSACTION_ALERT"),
    ("JD-SBIUPI-S", "Dear UPI user A/C X0457 debited by 60.0 on date 01Dec25 trf to CHAI POINT Refno 533596921014. If not u? call 1800111109. -SBI", "BANK_TRANSACTION_ALERT"),
    ("VM-AXISBK-T", "Spent INR 18,999 Axis Bank Card no. XX4429 05-12-25 19:42:11 Croma Retail Avl Lmt INR 61,240. SMS BLOCK 4429 to 919951860002", "BANK_TRANSACTION_ALERT"),
    ("BZ-KOTAKB-S", "Sent Rs.500.00 from Kotak Bank AC X8810 to anjali.r@okicici on 06-12-25.UPI Ref 497231556610. Not you, kotak.com/fraud", "BANK_TRANSACTION_ALERT"),
    ("VM-AIRTEL-S", "Hi! We have successfully received Rs 599.00 against your Airtel mobile 98XXXXXX21 bill. Thank you for paying on time.", "BANK_TRANSACTION_ALERT"),
    ("AD-BESCOM-S", "Received with thanks Rs.1,812 towards BESCOM RR No 2219803. Receipt No 77610293 dt 04-12-2025.", "BANK_TRANSACTION_ALERT"),
    ("VM-CREDCL-S", "Your bill payment of Rs 22,450 for your ICICI credit card ending 9001 has been completed on CRED.", "BANK_TRANSACTION_ALERT"),
    ("JM-JIOPAY-S", "Recharge successful! Rs 349 plan for Jio number 70XXXXXX98 is active now. Validity 28 days.", "BANK_TRANSACTION_ALERT"),
    ("VK-DMARTS-S", "Thank you for shopping at DMart Whitefield. Your bill of Rs 2,764.50 has been generated. View e-receipt: dmrt.in/r/88x", "BANK_TRANSACTION_ALERT"),
    ("AX-BAJFIN-S", "EMI of Rs 3,210 for loan 4021XXXX received on 02-Dec-2025 via NACH. Thanks, Bajaj Finance.", "BANK_TRANSACTION_ALERT"),
    ("VM-IDFCFB-S", "Your A/C XXXXXX6612 has been debited with INR 15,000.00 on 05/12/2025 towards NACH/LIC OF INDIA. Bal INR 4,380.22", "BANK_TRANSACTION_ALERT"),
    ("VM-PAYTMB-S", "Paid Rs.120 to Metro Card Recharge from Paytm Payments Bank a/c 91XX. Txn ID 22918341. Balance Rs.890", "BANK_TRANSACTION_ALERT"),
    ("TM-LICIND-S", "Premium of Rs 18,640.00 for Policy No 77xxxx911 received on 02/12/2025. Thank you - LIC of India", "BANK_TRANSACTION_ALERT"),
    ("VM-ICICIB-S", "Rs 1,999.00 auto-debited from your ICICI Bank Credit Card XX2201 for YouTube Premium on 07-Dec-25 via SI.", "BANK_TRANSACTION_ALERT"),
    # Will be debited
    ("VM-BSESTR-S", "Your SIP of Rs.5000 for folio 1188xx in Axis ELSS will be debited on 10/12/2025 from your bank. Kindly keep balance ready.", "FUTURE_PRE_DEBIT_NOTICE"),
    ("AD-HDFCBK-S", "Pre-Debit Intimation: Rs.1,499.00 will be debited from HDFC Bank A/c XX2231 on 15-Dec-25 towards ACT FIBERNET AutoPay.", "FUTURE_PRE_DEBIT_NOTICE"),
    ("JD-ICICIB-S", "Dear Customer, NACH presentation of Rs 24,812 for your home loan is scheduled on 05-Jan-26. Please fund your account XX719.", "FUTURE_PRE_DEBIT_NOTICE"),
    ("VM-NFLIXS-S", "Netflix: Your next payment of Rs 649 will be charged on 18 Dec. Update payment details at netflix.com/account", "FUTURE_PRE_DEBIT_NOTICE"),
    ("VM-AXISBK-S", "Your Axis Bank Credit Card XX4429 bill of Rs 12,410 will be auto-paid from A/c XX8810 on 22-12-25 as per Standing Instruction.", "FUTURE_PRE_DEBIT_NOTICE"),
    ("BZ-SPOTFY-S", "Heads up! Your Spotify Premium will renew on 20-12-2025 and Rs 139 will be deducted via UPI AutoPay.", "FUTURE_PRE_DEBIT_NOTICE"),
    ("VM-TATACP-S", "Tata Capital: EMI of Rs 7,450 for loan TCHHL0291 shall be presented through ECS on 04-01-2026. Kindly maintain funds.", "FUTURE_PRE_DEBIT_NOTICE"),
    ("JD-NPCIUP-S", "UPI AutoPay: Rs 299.00 for Google One is due for debit tomorrow from A/c XX0457 (SBI).", "FUTURE_PRE_DEBIT_NOTICE"),
    ("AD-KFINTK-S", "Reminder: SIP instalment Rs 2,500 in Mirae Asset Midcap Fund is due on 12-12-2025. Amount will be debited through your registered mandate.", "FUTURE_PRE_DEBIT_NOTICE"),
    ("VM-SBILIF-S", "SBI Life: Renewal premium of Rs 25,000 for policy 1N8812 will be collected via auto-debit on 30/12/2025.", "FUTURE_PRE_DEBIT_NOTICE"),
    # Bill due
    ("VM-AIRTEL-S", "Your Airtel bill of Rs 1,178.82 for 98XXXXXX21 is generated. Last date to pay 21-Dec. Pay now: i.airtel.in/pay", "BILL_DUE_REMINDER"),
    ("AD-TATAPW-S", "Dear Consumer, energy bill for CA 900028812 amounting Rs 3,560 is due on 19.12.2025. Pay at tatapower.com to avoid surcharge.", "BILL_DUE_REMINDER"),
    ("JD-HDFCBK-S", "HDFC Bank Credit Card XX5523 statement is ready. Amount due: Rs 41,208.11. Minimum: Rs 2,060. Due by 02-Jan-26.", "BILL_DUE_REMINDER"),
    ("VM-SBICRD-S", "Statement for SBI Card ending 7782: Total Amt Due Rs.9,480; Min Amt Due Rs.474; Pay by 28 Dec 2025. Pay via sbicard.com", "BILL_DUE_REMINDER"),
    ("VM-MSEDCL-S", "MSEDCL: Your electricity bill of Rs.2140 for Consumer No 170012345678 is due on 18-12-2025. Pay online & get 0.25% rebate.", "BILL_DUE_REMINDER"),
    ("AD-JIOFBR-S", "Your JioFiber bill of Rs 1,178 for Dec 2025 is now available. Please pay by 20-Dec-2025 to enjoy uninterrupted services.", "BILL_DUE_REMINDER"),
    ("BZ-MGLGAS-S", "Mahanagar Gas: Bill amount Rs 845 for BP 6000123456 due on 16/12/2025. Pay via UPI to avoid late payment charges.", "BILL_DUE_REMINDER"),
    ("VM-LICIND-S", "Premium of Rs.12,580 for policy 77xxxx911 falls due on 28/12/2025. Pay online at licindia.in. Ignore if already paid.", "BILL_DUE_REMINDER"),
    ("JD-MYGATE-S", "Society maintenance for Dec 2025: Rs 4,500 is pending for flat C-1203. Kindly pay by 10th to avoid penalty.", "BILL_DUE_REMINDER"),
    ("VM-ICICIB-S", "Your ICICI Bank Credit Card XX2201 payment of Rs 6,100 is overdue. Please pay immediately to avoid further charges.", "BILL_DUE_REMINDER"),
    ("AD-TATAPL-S", "Tata Play: Rs 410 needed by 14-Dec to keep your channels running. Recharge now on the Tata Play app.", "BILL_DUE_REMINDER"),
    ("VM-BWSSBS-S", "BWSSB: Water charges of Rs 612 for RR No W-22918 are due by 25-12-2025.", "BILL_DUE_REMINDER"),
    ("JD-HMCRDT-S", "Your Home Credit loan EMI of Rs 2,999 is unpaid. Pay before 08-Dec-2025 to avoid late fee and impact on credit score.", "BILL_DUE_REMINDER"),
    ("VM-VILTDS-S", "Vi bill alert: Rs 499 due on 17-12-2025 for 99XXXXXX10. Pay on Vi App and get 2GB extra.", "BILL_DUE_REMINDER"),
    # Money received
    ("VM-HDFCBK-S", "Money Received! INR 25,000.00 in HDFC Bank A/c XX2231 on 01-12-25 from VIKRAM PATEL via IMPS. Avl bal INR 33,402.15", "MONEY_RECEIVED"),
    ("AD-ICICIB-S", "Dear Customer, Acct XX719 is credited with Rs 1,850.00 on 03-Dec-25 from priya.s@okhdfcbank. UPI:533912345678-ICICI Bank.", "MONEY_RECEIVED"),
    ("JD-SBIINB-S", "Your A/c XXXXX0457 credited with salary of Rs 84,560.00 on 30-11-2025. -SBI", "MONEY_RECEIVED"),
    ("VM-AMAZON-S", "Refund of Rs 1,299 for your Amazon order 402-1189 has been issued to your original payment method. It may take 3-5 days.", "MONEY_RECEIVED"),
    ("BZ-PHONPE-S", "Yay! You've won Rs 25 cashback on your electricity bill payment. It's in your PhonePe wallet.", "MONEY_RECEIVED"),
    ("VM-KOTAKB-S", "Rs.312.00 interest credited to your Kotak savings A/c X8810 for the quarter ending 30-Nov-25.", "MONEY_RECEIVED"),
    ("AD-AXISBK-S", "INR 4,000.00 credited to A/c no. XX8810 on 06-12-25 by a/c linked to mobile 9XXXXXX455 (IMPS Ref 534016772091).", "MONEY_RECEIVED"),
    ("VM-ITDEPT-S", "Your income tax refund of Rs 6,740 for AY 2025-26 has been credited to your bank account ending 2231.", "MONEY_RECEIVED"),
    ("JM-GPAYIN-S", "Rohit paid you Rs 750 on Google Pay. It is now in your SBI account.", "MONEY_RECEIVED"),
    ("VM-STARHL-S", "Star Health: Claim 1129981 approved. Rs 42,300 transferred to your account XX2231 on 03-12-2025.", "MONEY_RECEIVED"),
    # Investment done
    ("VM-QNTAMC-S", "Dear Investor, Your SIP installment in Folio-XXXXXXX9784 under quant Multi Asset Allocation Fund - Regular Plan for Rs. 4999.75 is processed @NAV of Rs. 159.7725 and 31.293 units are allotted. Rgds,quant Mutual Fund.", "INVESTMENT_CONFIRMATION"),
    ("AD-CAMSPL-S", "CAMS: Allotment done - 12.811 units of HDFC Flexi Cap Fund at NAV 1951.23 for Rs 25,000 (Folio 10281/77). Thank you for investing.", "INVESTMENT_CONFIRMATION"),
    ("VM-KFINTK-S", "Your systematic investment of Rs 3,000 in Nippon India Growth Fund has been accepted. 0.712 units credited to folio 4777xx at NAV 4212.66.", "INVESTMENT_CONFIRMATION"),
    ("JD-GROWWS-S", "Groww: Your SIP order for Parag Parikh Flexi Cap is complete. Rs 5,000 invested. You got 58.112 units.", "INVESTMENT_CONFIRMATION"),
    ("VM-ZERODH-S", "Zerodha: Your buy order for 10 NIFTYBEES has been executed at Rs 271.40. Check console for contract note.", "INVESTMENT_CONFIRMATION"),
    ("AD-NPSCRA-S", "Rs 50,000 deposited in your NPS Tier I account (PRAN 1100xxxx2910) on 02-12-2025 has been invested in your chosen schemes.", "INVESTMENT_CONFIRMATION"),
    ("VM-SBIMFS-S", "SBI MF: Redemption of Rs 1,00,000 from SBI Liquid Fund processed at NAV 4021.7710. Funds will reach your bank by next working day.", "INVESTMENT_CONFIRMATION"),
    ("BZ-ICICIB-S", "Your FD No 088813012 for Rs 2,00,000 is opened at 7.25% p.a. for 1 year. Maturity date 06-Dec-2026.", "INVESTMENT_CONFIRMATION"),
    ("VM-MIRAEA-S", "Mirae Asset MF: Purchase in Mirae Asset ELSS Tax Saver Fund for Rs 12,500 is processed. Units: 271.448. NAV: 46.05.", "INVESTMENT_CONFIRMATION"),
    ("JD-PAYTMM-S", "Paytm Money: 0.4512 units of UTI Nifty 50 Index Fund allotted for your SIP of Rs 1,000.", "INVESTMENT_CONFIRMATION"),
    # Mandate set up
    ("VM-NPCIUP-S", "You have created a UPI AutoPay for Spotify for up to Rs 179 monthly using SBI A/c XX0457.", "MANDATE_SETUP"),
    ("AD-HDFCBK-S", "E-mandate request for BAJAJ FINANCE with UMRN HDFC7021890011234567 is successfully registered on your HDFC Bank A/c XX2231.", "MANDATE_SETUP"),
    ("JD-GROWWS-S", "Groww: Your monthly SIP of Rs 2,000 in Axis Small Cap Fund is now active. Next instalment date: 7th Jan.", "MANDATE_SETUP"),
    ("VM-ICICIB-S", "Standing Instruction for Netflix has been deleted from your ICICI Bank Credit Card XX2201 as requested.", "MANDATE_SETUP"),
    ("BZ-PHONPE-S", "Your AutoPay for Airtel Xstream Fiber has been paused. Resume anytime from the PhonePe app.", "MANDATE_SETUP"),
    ("VM-KOTAKB-S", "NACH mandate for LIC Housing Finance (max Rs 30,000) has been cancelled on your Kotak A/c X8810.", "MANDATE_SETUP"),
    ("AD-CAMSPL-S", "Your SIP registration in DSP Tax Saver Fund (Rs 1,500 monthly from 05-Jan-2026) has been accepted for folio 7721xx.", "MANDATE_SETUP"),
    # Promotions
    ("VM-HDFCBK-P", "Need funds? Get a Personal Loan up to Rs 40 Lakh with HDFC Bank. Instant disbursal for select customers. Apply: hdfc.bank.in/pl", "PROMOTIONAL_OFFER"),
    ("AD-AMAZON-P", "Amazon Great Indian Festival: Up to 75% off on fashion and Rs 10,000 off on laptops. Shop now!", "PROMOTIONAL_OFFER"),
    ("JD-BAJFIN-P", "Your Bajaj Finserv Insta EMI Card with limit Rs 1,20,000 is waiting. Activate now and shop on No Cost EMI.", "PROMOTIONAL_OFFER"),
    ("VM-JIOINF-P", "Get Jio AirFiber at Rs 599/month with 30+ OTT apps. Book now and get free installation. T&C apply.", "PROMOTIONAL_OFFER"),
    ("BZ-ICICIB-P", "Pay your credit card bill using iMobile and get 2% cashback up to Rs 250. Valid till 31-Dec.", "PROMOTIONAL_OFFER"),
    ("VM-NIPPON-P", "New Fund Offer! Nippon India Innovation Fund opens 10-Dec, closes 24-Dec. Start a SIP with just Rs 500. Mutual fund investments are subject to market risks.", "PROMOTIONAL_OFFER"),
    ("AD-POLBZR-P", "Health insurance for your family from Rs 18/day. Get a free quote in 2 minutes on Policybazaar.", "PROMOTIONAL_OFFER"),
    ("JD-KREDIT-P", "Congrats! You're eligible for an instant loan of Rs 2,00,000 at 0 processing fee. Tap to get money in your account today.", "PROMOTIONAL_OFFER"),
    ("VM-SWIGGY-P", "FLAT Rs 125 OFF on your next 3 orders above Rs 299. Use code TRYNEW. Order now on Swiggy.", "PROMOTIONAL_OFFER"),
    ("AD-AXISBK-P", "Upgrade to Axis Bank Atlas Credit Card: 5X miles on travel, complimentary lounge access. Apply now.", "PROMOTIONAL_OFFER"),
    # General / other
    ("VM-HDFCBK-T", "OTP is 448901 for txn of INR 2,599.00 at FLIPKART on HDFC Bank card ending 5523. Valid till 10:42. Do not share OTP for security reasons.", "GENERAL_OR_OTHER"),
    ("AD-DELHVY-S", "Your Myntra order will arrive today by 9 PM. Track: dlvry.in/x8812. Delivery executive: Ramesh 98XXXXXX88", "GENERAL_OR_OTHER"),
    ("JD-SBIINB-T", "Dear Customer, your SBI A/c XXXXX0457 balance is Rs 12,402.66 as on 06-12-2025 18:00.", "GENERAL_OR_OTHER"),
    ("VM-ICICIB-T", "Your NACH debit of Rs 7,450 for TATA CAPITAL returned unpaid due to insufficient funds. Return charges will apply.", "GENERAL_OR_OTHER"),
    ("BZ-AXISBK-T", "Your Axis Bank account statement for Nov 2025 has been emailed to ab***@gmail.com.", "GENERAL_OR_OTHER"),
    ("+919845012345", "Hey, landed in Pune. Will reach the hotel by 9. Talk later!", "GENERAL_OR_OTHER"),
    ("VM-BESCOM-S", "BESCOM: Power shutdown on 09-Dec-2025 from 10:00 to 17:00 in HSR Layout Sector 2 for maintenance work.", "GENERAL_OR_OTHER"),
    ("AD-UIDAIS-S", "Your Aadhaar authentication was successful on 06-12-2025 at 11:42 for SBI. If not you, report on 1947.", "GENERAL_OR_OTHER"),
    ("VM-PAYTMB-T", "Payment of Rs 240 to Uber failed. Don't worry, money deducted (if any) will be auto-refunded within 3 working days.", "GENERAL_OR_OTHER"),
    ("JD-INDANE-S", "Indane: Your refill booking no. 8822019 for consumer 7710xx is registered on 05-12-2025.", "GENERAL_OR_OTHER"),
    # Bookings
    ("VM-PRACTO-S", "Practo: Dr. Kavitha Rao (Dermatologist) has confirmed your appointment on Mon, 15 Dec at 6:30 PM at Skin Plus Clinic, Indiranagar.", "APPOINTMENT_BOOKING"),
    ("AD-APOLLO-S", "Apollo 24|7: Your teleconsultation with Dr. S. Menon is booked for 09-12-2025, 11:15 AM. Join link will be shared 10 mins before.", "APPOINTMENT_BOOKING"),
    ("JD-TONIGY-S", "Toni&Guy Koramangala: See you on Sat 13 Dec at 4 PM for your hair colour appointment with Ashwin.", "APPOINTMENT_BOOKING"),
    ("VM-INDIGO-S", "IndiGo: Your booking is confirmed. PNR X7Y2KL, 6E 6312 BLR-GOI, 20 Dec 2025, 06:05. Web check-in opens 48 hrs before departure.", "TRAVEL_OR_STAY_BOOKING"),
    ("AD-IRCTCI-S", "PNR:4419028812,TRN:12627,DOJ:24-12-25,SL,SBC-NDLS,Dep:19:20,DAVID,S7 33,Fare:1095,C Fee:17.7+PG", "TRAVEL_OR_STAY_BOOKING"),
    ("JD-GOIBIB-S", "Goibibo: Your stay at Lemon Tree Premier, Jaipur is confirmed. Check-in 26 Dec, 12 PM. Booking ID GO2299183.", "TRAVEL_OR_STAY_BOOKING"),
    ("VM-BMSHOW-S", "Booking confirmed! 3 tickets for Mufasa (English) at PVR VR Bengaluru, Sun 21 Dec, 7:10 PM, Audi 4, J11-J13. BkgID WXN8R2Q", "EVENT_OR_MOVIE_TICKET"),
    ("AD-INSIDR-S", "Your entry pass for Prateek Kuhad Live, Jio World Garden on 27 Dec 2025 is confirmed. Gates open 5 PM.", "EVENT_OR_MOVIE_TICKET"),
]


# ---------------------------------------------------------------------------------------------------------------
# Final test set: written after the first training run, before any tuning on it, and never used for tuning since.
# EVAL_SET guided which kinds of wording the templates cover; TEST_SET is the honest measure of unseen wording.
# ---------------------------------------------------------------------------------------------------------------
TEST_SET: list[tuple[str, str, str]] = [
    ("VM-BOBTXN-S", "Rs.2,340.00 has been debited from A/c no. XX9921 by POS transaction at RELIANCE FRESH on 09-12-25.", "BANK_TRANSACTION_ALERT"),
    ("AD-AXISBK-S", "Your Txn of Rs 899 at Netflix.com on Axis Bank Credit Card XX3321 is successful.", "BANK_TRANSACTION_ALERT"),
    ("VM-ADANIE-S", "Thank you for paying Rs 1,450 to Adani Electricity for CA 1010023. Txn ref 88213.", "BANK_TRANSACTION_ALERT"),
    ("JD-KOTAKB-S", "UPI payment of Rs 75 to RAPIDO successful. Bank: Kotak XX88.", "BANK_TRANSACTION_ALERT"),
    ("VM-CANBNK-S", "Rs 3,000 transferred via NEFT from your Canara Bank A/c XX12 to RAMESH on 08-12-25.", "BANK_TRANSACTION_ALERT"),
    ("AD-IDFCFB-S", "Your EMI no. 7 of Rs 4,199 towards loan PL0098 has been paid. -IDFC FIRST Bank", "BANK_TRANSACTION_ALERT"),
    ("VM-CREDCL-S", "Paid! Rs 1,099 to Airtel Xstream Fiber via CRED. Ref 7781.", "BANK_TRANSACTION_ALERT"),
    ("JD-HDFCBK-S", "Purchase of Rs 649 on your HDFC Bank Debit Card XX0021 at AMAZON PRIME on 06-12-25 approved.", "BANK_TRANSACTION_ALERT"),
    ("VM-FEDBNK-S", "INR 15,000 withdrawn from your Federal Bank A/c XX310 at ATM HSR LAYOUT on 07-12-2025 14:22.", "BANK_TRANSACTION_ALERT"),
    ("AD-BSESYM-S", "Payment Successful: Rs 2,250 towards BSES Yamuna CA 152001 on 05-Dec-2025.", "BANK_TRANSACTION_ALERT"),
    ("VM-HDFCBK-S", "Rs 999 for Disney+ Hotstar will be auto-debited from HDFC Bank card XX4421 on 22-12-2025.", "FUTURE_PRE_DEBIT_NOTICE"),
    ("AD-KOTAKB-S", "Your Kotak loan EMI of Rs 11,240 will be presented via NACH on 05-01-2026. Maintain balance.", "FUTURE_PRE_DEBIT_NOTICE"),
    ("JD-NPCIUP-S", "UPI AutoPay request: Rs 129 for Amazon Prime Video to be debited on 18-12-2025 from PNB A/c XX77.", "FUTURE_PRE_DEBIT_NOTICE"),
    ("VM-BSESTR-S", "Attention: SIP amount Rs 10,000 for 2 schemes will be deducted on 15/12/2025 from your bank account XX3100.", "FUTURE_PRE_DEBIT_NOTICE"),
    ("AD-JIOPAY-S", "Your Jio postpaid bill of Rs 599 will be paid automatically via autopay on 13-12-2025.", "FUTURE_PRE_DEBIT_NOTICE"),
    ("VM-MAXLIF-S", "Your term insurance premium Rs 14,300 will be debited on 02-01-2026 via e-mandate. -Max Life", "FUTURE_PRE_DEBIT_NOTICE"),
    ("VM-VILTDS-S", "Dear customer, Rs 2,861.40 is due for your Vi postpaid 98XXXXXX33. Due date 19-12-2025. Pay: vi.app/pay", "BILL_DUE_REMINDER"),
    ("AD-AXISBK-S", "Your Axis Bank Credit Card XX3321 statement: Total due Rs 17,230.00, Minimum due Rs 860.00, Due date 30/12/2025.", "BILL_DUE_REMINDER"),
    ("JD-TNEBLD-S", "TNEB: Rs 1,140 due for service no 0412 on 21-12-2025. Pay online to avoid disconnection.", "BILL_DUE_REMINDER"),
    ("VM-STARHL-S", "Gentle reminder: Your Star Health policy renewal premium Rs 21,400 is due on 31-12-2025. Renew now: starhealth.in", "BILL_DUE_REMINDER"),
    ("AD-ACTFBR-S", "ACT Fibernet: Invoice of Rs 1,059 generated for Dec. Pay before 15-Dec-2025 to avoid service suspension.", "BILL_DUE_REMINDER"),
    ("VM-BBMPTX-S", "Your BBMP property tax for 2025-26 of Rs 8,940 is pending. Last date 31-Dec-2025.", "BILL_DUE_REMINDER"),
    ("JD-SCHOOL-S", "School fees for Term 2 (Rs 42,000) are due by 10 January 2026. Kindly pay through the parent portal.", "BILL_DUE_REMINDER"),
    ("VM-BAJFIN-S", "OVERDUE: Your Bajaj Finserv EMI of Rs 2,250 was due on 02-Dec. Pay now to avoid penalty.", "BILL_DUE_REMINDER"),
    ("VM-UBOIIN-S", "Rs 12,000 credited to your Union Bank A/c XX1180 on 08-12-25 by NEFT from ACME TECHNOLOGIES PVT LTD.", "MONEY_RECEIVED"),
    ("AD-PHONPE-S", "You received Rs 340 from Neha via PhonePe. Money is in your ICICI Bank account.", "MONEY_RECEIVED"),
    ("JD-FLPKRT-S", "Flipkart: Refund of Rs 2,199 for your returned item is credited to your bank account XX12.", "MONEY_RECEIVED"),
    ("VM-SBIINB-S", "Interest of Rs 1,204 credited to your RD/FD account XX9001 on 05-12-2025.", "MONEY_RECEIVED"),
    ("AD-AMZPAY-S", "Cashback of Rs 75 is credited to your Amazon Pay balance for your bill payment.", "MONEY_RECEIVED"),
    ("VM-HDFCBK-S", "Your account XX2231 has been credited with Rs 4,500 cash deposit at CDM on 06-12-2025.", "MONEY_RECEIVED"),
    ("VM-ICPRMF-S", "ICICI Pru MF: SIP of Rs 2,000 in ICICI Pru Bluechip Fund processed. Units 23.144 @ NAV 86.41. Folio 3311/09.", "INVESTMENT_CONFIRMATION"),
    ("AD-AXISMF-S", "Your purchase of 4.871 units of Axis Gold ETF at NAV 102.66 is confirmed.", "INVESTMENT_CONFIRMATION"),
    ("JD-KUVERA-S", "Kuvera: Rs 5,000 invested in Parag Parikh ELSS. Units will reflect within 2 days.", "INVESTMENT_CONFIRMATION"),
    ("VM-ZERODH-S", "Coin by Zerodha: Your SIP for UTI Nifty Next 50 was placed and allotted 18.22 units.", "INVESTMENT_CONFIRMATION"),
    ("AD-SBIMFS-S", "Dear Investor, units allotted for your purchase of Rs. 1,00,000 in SBI Contra Fund at NAV 389.11 on 04-12-2025.", "INVESTMENT_CONFIRMATION"),
    ("VM-NPSCRA-S", "Your NPS contribution of Rs 6,000 has been credited to PRAN 1102xx. Units will be allotted at T+1 NAV.", "INVESTMENT_CONFIRMATION"),
    ("JD-BSELTD-S", "Buy order executed: 25 shares of ITC Ltd at Rs 421.30 on BSE.", "INVESTMENT_CONFIRMATION"),
    ("VM-PAYTMB-S", "Your UPI AutoPay for Hotstar (up to Rs 299/month) is set up successfully on Paytm.", "MANDATE_SETUP"),
    ("AD-SBIINB-S", "Mandate for ICICI Pru Life with UMRN ICIC7012 is registered for up to Rs 50,000 on your SBI account.", "MANDATE_SETUP"),
    ("JD-NFLIXS-S", "Your Netflix AutoPay mandate has been revoked. You will not be charged again.", "MANDATE_SETUP"),
    ("VM-NIPPON-S", "SIP setup confirmed: Rs 1,000 every month in Nippon India Index Fund from 10-Jan-2026.", "MANDATE_SETUP"),
    ("AD-GPAYIN-S", "You have paused your UPI AutoPay for YouTube Premium until 31-Jan-2026.", "MANDATE_SETUP"),
    ("VM-HDFCBK-P", "Get an HDFC Bank Personal Loan up to Rs 10 Lakh in 10 seconds! Pre-approved offer for you. Apply: hdfc.bank.in/x", "PROMOTIONAL_OFFER"),
    ("AD-MYNTRA-P", "SALE! Upto 60% off on winter wear at Myntra. Shop now before stocks run out.", "PROMOTIONAL_OFFER"),
    ("JD-KOTAKB-P", "Exclusive for you: Kotak 811 FD at 7.4%. Open in 2 minutes on the app.", "PROMOTIONAL_OFFER"),
    ("VM-PAYTMB-P", "Pay your gas bill on Paytm & get Rs 50 cashback. Use code GAS50. T&C apply.", "PROMOTIONAL_OFFER"),
    ("AD-MARUTI-P", "Buy a car with EMIs starting Rs 6,999/month at Maruti Arena. Book a test drive today!", "PROMOTIONAL_OFFER"),
    ("JD-NIPPON-P", "Invest Rs 500/month in our new Midcap Fund NFO. Last date 20-Dec. Read SID carefully.", "PROMOTIONAL_OFFER"),
    ("VM-AIRTEL-P", "Airtel Black: Get broadband, DTH & postpaid in one bill from Rs 999. Call 121 to upgrade.", "PROMOTIONAL_OFFER"),
    ("VM-ADANIE-T", "Your OTP to pay Rs 1,250 to Adani Electricity is 662190. Do not share it with anyone.", "GENERAL_OR_OTHER"),
    ("AD-BLUDRT-S", "Your Blue Dart shipment 77821100 will be delivered today between 2 PM and 6 PM.", "GENERAL_OR_OTHER"),
    ("JD-HDFCBK-T", "Avl bal in A/c XX0021 is Rs 40,112.50 on 08-Dec-25 09:00. -HDFC Bank", "GENERAL_OR_OTHER"),
    ("VM-ICICIB-T", "Your request to update email ID has been processed.", "GENERAL_OR_OTHER"),
    ("AD-PAYTMB-T", "UPI transaction of Rs 400 to SWIGGY failed. Amount debited will be reversed within 48 hrs.", "GENERAL_OR_OTHER"),
    ("JD-CANBNK-T", "Your Canara Bank debit card XX8810 has been hotlisted as per your request.", "GENERAL_OR_OTHER"),
    ("+919900112233", "Hi, can you send me the invoice for last month? Thanks.", "GENERAL_OR_OTHER"),
    ("VM-BESCOM-T", "Electricity bill payment of Rs 1,980 could not be processed. Please try again.", "GENERAL_OR_OTHER"),
    ("VM-CLDNIN-S", "Your appointment at Cloudnine Hospital with Dr. Shetty (Gynaecology) is on 12 Dec 2025, 10:40 AM.", "APPOINTMENT_BOOKING"),
    ("AD-JAWEDH-S", "Booking confirmed at Jawed Habib salon on 14-12-2025, 5 PM.", "APPOINTMENT_BOOKING"),
    ("JD-AKASAA-S", "Akasa Air QP 1402 BOM-BLR 23 Dec 2025 07:10 confirmed, PNR K9LMQ2.", "TRAVEL_OR_STAY_BOOKING"),
    ("VM-IXIGOT-S", "Your Ixigo train ticket PNR 2741188901 for 12658 Chennai Mail on 27-12-2025 is confirmed. Coach B3, Seat 41.", "TRAVEL_OR_STAY_BOOKING"),
    ("AD-BMSHOW-S", "BookMyShow: Your tickets for Sunburn Goa 2025 on 28 Dec are confirmed. Booking ID SB2291.", "EVENT_OR_MOVIE_TICKET"),
    ("JD-PVRCIN-S", "Your PVR booking for Avatar: Fire and Ash on 19 Dec 2025 at 9:30 PM is confirmed. Seats H7, H8.", "EVENT_OR_MOVIE_TICKET"),
]
