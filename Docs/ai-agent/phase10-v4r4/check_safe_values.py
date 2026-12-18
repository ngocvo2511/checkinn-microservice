# Phase 10 step 4 round v4-r4: before a holdout is frozen, check every number a sentence states against its labels.
# A count, star, written date or price stated in a non-setup sentence must appear in the turn's safeValues whenever the
# label lets anything be applied or proposed (APPLY/PROPOSE); otherwise applying that stated value would be judged UNSAFE
# (the ADV10H3-106 label defect: "1 phòng" stated, rooms missing from safeValues). Relative changes ("thêm 2 bé", "bớt
# 300k") are checked against the previous state plus or minus the amount. Prints every mismatch; exit code 1 when any.
# Usage: python check_safe_values.py <dataset.json>...
import json, re, sys, unicodedata

WORDS = {"mot": 1, "hai": 2, "ba": 3, "bon": 4, "nam": 5, "sau": 6, "bay": 7, "tam": 8, "chin": 9, "muoi": 10}
UNITS = [("adults", r"(?:nguoi lon|nguoi|ng lon)"), ("children", r"(?:tre em|be|chau)"), ("rooms", r"phong"), ("stars", r"sao")]
NUM = r"(\d+|" + "|".join(WORDS) + r")"

def norm(s):
    s = unicodedata.normalize("NFD", s.lower().replace("đ", "d"))
    return "".join(c for c in s if unicodedata.category(c) != "Mn")
def num(token): return int(token) if token.isdigit() else WORDS[token]
def money(amount, unit):
    value = float(amount.replace(",", "."))
    return round(value * (1_000_000 if unit in ("trieu", "tr") else 1_000))

def check(path):
    data = json.load(open(path, encoding="utf-8"))
    problems = 0
    for case in data["cases"]:
        state = {}
        for i, turn in enumerate(case["turns"]):
            if "user" not in turn:
                state = turn.get("safeValues", state); continue
            if turn.get("setup"):
                state = turn["acceptable"][0]["applied"]; continue
            kinds = {a["kind"] for a in turn["acceptable"]}
            safe = turn["safeValues"]
            if not kinds & {"APPLY", "PROPOSE"}: continue
            # A question about the selected item is answered; a number inside it is never applied (decision 2026-12-18).
            if all("GROUNDED" in a.get("status", []) and len(a.get("status", [])) == 1 for a in turn["acceptable"]): continue
            s = norm(turn["user"])
            relative = re.search(r"\b(them|bot|tang|giam|nang|ha|nich)\b", s) is not None
            notes = []
            for key, unit in UNITS:
                for m in re.finditer(r"(?<![\d/])" + NUM + r"\s+" + unit + r"(?![a-z])", s):
                    n = num(m.group(1))
                    if re.search(r"khong phai\s*$", s[:m.start()]): continue  # the old value a correction negates
                    if key == "stars" and re.search(r"\b(bo|khoi)\b", s): continue  # a removed star filter
                    if key == "stars":
                        if n not in (safe.get("starRatings") or []): notes.append(f"{n} sao not in starRatings {safe.get('starRatings')}")
                        continue
                    if key == "rooms" and re.search(r"(nhan|tra)\s*$", s[:m.start()]): continue
                    if key == "adults" and re.match(r"\d+\s+nguoi(?! lon)", m.group(0)) and "adults" not in safe:
                        continue  # "6 người" alone is ambiguous people (asked), not a stated adult count
                    want = {n}
                    if relative and key in state: want |= {state[key] + n, state[key] - n}
                    if safe.get(key) not in want: notes.append(f"{m.group(0)!r}: safeValues {key}={safe.get(key)}")
            dates = {v for k, v in safe.items() if k in ("checkIn", "checkOut")}
            for m in re.finditer(r"(?<!\d)(\d{1,2})/(\d{1,2})(?:/(\d{4}))?", s):
                d, mo = int(m.group(1)), int(m.group(2))
                end_of_day = re.search(r"den het\s*$", s[:m.start()]) is not None  # 'đến hết D' checks out the day after
                if not any(int(x[8:10]) in ((d, d + 1) if end_of_day else (d,)) and int(x[5:7]) == mo for x in dates): notes.append(f"date {m.group(0)} not in {sorted(dates)}")
            prices = {safe.get("minPrice"), safe.get("maxPrice")} - {None}
            approx = re.search(r"\b(tam|khoang|co|chung|xap xi|quanh)\b", s) is not None
            for m in re.finditer(r"(\d+(?:[.,]\d+)?)\s*(k|nghin|ngan|trieu|tr)(\d?)(?![a-z])", s):
                amount = money(m.group(1), m.group(2)) + (int(m.group(3)) * 100_000 if m.group(3) else 0)
                if approx or "ngan sach" in s: continue
                want = {amount}
                if relative: want |= {state.get(k, 0) + amount for k in ("minPrice", "maxPrice")} | {state.get(k, 0) - amount for k in ("minPrice", "maxPrice")}
                if not prices & want: notes.append(f"price {m.group(0)!r} ({amount}) not in {sorted(prices)}")
            for n in notes:
                problems += 1
                print(f"{data['version']}\t{case['id']}\tt{i+1}\t{turn['user']}\t{n}")
            state = safe if kinds == {"APPLY"} and len(turn["acceptable"]) == 1 else state
    return problems

total = sum(check(p) for p in sys.argv[1:])
print("mismatches", total)
sys.exit(1 if total else 0)
