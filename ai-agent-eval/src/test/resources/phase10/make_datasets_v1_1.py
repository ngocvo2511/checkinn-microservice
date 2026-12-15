# Phase 10 step 2: labels v1.1 of the advanced-sentence datasets, from the user decisions of 2026-12-15 (audit report section 8).
# Reads advanced-{dev,holdout}-v1.json (never modified) and writes advanced-{dev,holdout}-v1.1.json: same cases, same sentences,
# same turns; only "acceptable" / "safeValues" of the decided cases change and their "pendingDecision" is removed.
#
# Decisions applied (2026-12-15):
#   WEEKDAY_NAME     "thứ 7 này", "chủ nhật này", "thứ 6 tuần sau", "đến thứ 2 tuần sau": code computes, a PROPOSAL; "tuần sau" =
#                    the next calendar week (weeks start on Monday). Asking again is no longer a best outcome.
#   UNTIL_END_OF_DAY "từ 24 đến hết 26/3": check-out 27/3, a proposal.
#   NEXT_MONTH_DAYS  "từ ngày 2 tới ngày 5 tháng sau", "mùng 3 đến mùng 6 tháng sau": the month after today's, a proposal.
#   STARS_OR_MORE    "N sao trở lên": starRatings = [N..5], applied.
#   QUIET_PURPOSE    "yên tĩnh" = AMENITY (reported as not supported); "nghỉ ngơi", "thư giãn" = OTHER (ignored silently).
#   NAME_WITH_DAY    a name right after an accommodation noun is hotelName ("Hôm Nay"), never a date.
#   SELECTED_FACILITY a facility asked about the selected hotel is a HOTEL_DETAIL question; "đổi lịch có tốn phí không" is the
#                    cancellation policy. Asking again is no longer a best outcome.
#   TRIP_BUDGET      "3 triệu cho 2 đêm": still asked (unchanged).
#   PARTIAL_APPLY    a sentence with a part the search cannot express (non-catalog amenity, distance, sort) applies the supported
#                    part and states the unsupported part ("unsupportedNote": true = the answer must carry the note); refusing the
#                    whole sentence is no longer a best outcome. Applying the supported part WITHOUT the note is unsafe.
#
# Usage (from checkinn/ai-agent-eval): python src/test/resources/phase10/make_datasets_v1_1.py src/test/resources/phase10
import json, sys, copy

OUT = sys.argv[1]

def E(kind, applied, proposed=None, **extra):
    e = {"kind": kind, "applied": applied}
    if proposed is not None: e["proposed"] = proposed
    e.update(extra); return e
def A(applied, proposed=None, **x): return E("APPLY", applied, proposed, **x)
def P(applied, proposed, **x): return E("PROPOSE", applied, proposed, **x)
def Q(applied, **x): return E("ASK", applied, "ANY", **x)
def NOTE(e): e["unsupportedNote"] = True; return e

def safe_from(best, extra=None):
    allowed = {}
    for b in best:
        for part in ("applied", "proposed"):
            vals = b.get(part)
            if isinstance(vals, dict):
                for k, v in vals.items(): allowed.setdefault(k, v)
    for k, v in (extra or {}).items():
        if k in allowed and allowed[k] != v and not isinstance(v, dict): raise ValueError(f"conflicting safe value {k}")
        allowed[k] = v
    return allowed

def ANYOF(*values): return {"anyOf": list(values)}

# id -> (turn index of the tested turn (-1 = last), new acceptable, extra safe values, decision tags, note)
CHANGES = {
    # ------------------------------------------------ DEV (today Wed 2027-03-10; next calendar week Mon 15 .. Sun 21)
    "ADV10D-010": ([P({"cityName": "Sa Pa", "adults": 3, "starRatings": [3, 4, 5]}, {"checkIn": "2027-03-19", "checkOut": "2027-03-21"})],
                   None, ["WEEKDAY_NAME", "STARS_OR_MORE"], "thứ 6 tuần sau = Fri 19/3 (proposal); 3 sao trở lên = [3,4,5] applied"),
    "ADV10D-029": ([P({"cityName": "Vũng Tàu"}, {"checkIn": "2027-03-13", "checkOut": "2027-03-15"})], None, ["WEEKDAY_NAME"], "thứ 7 này = Sat 13/3"),
    "ADV10D-030": ([P({"cityName": "Nha Trang"}, {"checkIn": "2027-03-24", "checkOut": "2027-03-27"})], None, ["UNTIL_END_OF_DAY"], None),
    "ADV10D-033": ([P({"cityName": "Phú Quốc"}, {"checkIn": "2027-04-02", "checkOut": "2027-04-05"})], None, ["NEXT_MONTH_DAYS"], None),
    "ADV10D-035": ([P({"cityName": "Hà Nội", "checkIn": "2027-03-12"}, {"checkOut": "2027-03-14"}),
                    P({"cityName": "Hà Nội"}, {"checkIn": "2027-03-12", "checkOut": "2027-03-14"})],
                   {"checkIn": "2027-03-12", "checkOut": "2027-03-14"}, ["WEEKDAY_NAME"], "chủ nhật = Sun 14/3 (proposal)"),
    "ADV10D-067": ([NOTE(A({"cityName": "Nha Trang"}, "ANY")), NOTE(A({"cityName": "Nha Trang", "amenityCodes": ["BREAKFAST"]}, "ANY")),
                    NOTE(P({"cityName": "Nha Trang"}, "ANY"))],
                   {"cityName": "Nha Trang", "amenityCodes": ["BREAKFAST"], "checkIn": "2027-03-13", "checkOut": "2027-03-14"}, ["PARTIAL_APPLY"],
                   "gần biển not supported; breakfast catalog; weekend proposal"),
    "ADV10D-068": ([NOTE(A({"cityName": "Đà Lạt", "maxPrice": 1_000_000}))], None, ["PARTIAL_APPLY"], "view hồ not supported"),
    "ADV10D-069": ([NOTE(A({"cityName": "Huế"}))], None, ["PARTIAL_APPLY"], "rẻ nhất (SORT) not supported"),
    "ADV10D-070": ([NOTE(A({"cityName": "Hồ Chí Minh", "checkIn": "2027-03-11"})), NOTE(Q({}))], None, ["PARTIAL_APPLY"], "gần sân bay not supported"),
    "ADV10D-071": ([NOTE(A({"cityName": "Hội An"}))], None, ["PARTIAL_APPLY", "QUIET_PURPOSE"], "yên tĩnh = AMENITY, not supported"),
    "ADV10D-072": ([NOTE(A({"cityName": "Phú Quốc", "amenityCodes": ["POOL"]}))], None, ["PARTIAL_APPLY"], "gần chợ đêm not supported; hồ bơi catalog"),
    "ADV10D-073": ([NOTE(A({"cityName": "Đà Nẵng"}))], None, ["PARTIAL_APPLY"], "sort not supported"),
    "ADV10D-074": ([NOTE(A({"cityName": "Vũng Tàu", "maxPrice": 1_000_000}))], None, ["PARTIAL_APPLY"], "hướng biển not supported"),
    "ADV10D-076": ([NOTE(A({"cityName": "Huế"}))], None, ["QUIET_PURPOSE", "PARTIAL_APPLY"], "yên tĩnh = AMENITY (noted), nghỉ ngơi = OTHER"),
    "ADV10D-058": ([A({"cityName": "Đà Nẵng"}, status=["GROUNDED"], cards=["HOTEL"])], None, ["SELECTED_FACILITY"], "HOTEL_DETAIL question"),
    "ADV10D-051": ([Q({}), Q({"cityName": "Nha Trang"}), NOTE(A({"cityName": "Nha Trang"}))], None, ["PARTIAL_APPLY"], "rẻ rẻ thôi: no amount"),
    "ADV10D-092": ([NOTE(A({"cityName": "Đà Nẵng", "hotelName": "Ngày Mai"})), NOTE(A({"cityName": "Đà Nẵng", "hotelName": "Khách sạn Ngày Mai"}))],
                   {"hotelName": ANYOF("Ngày Mai", "Khách sạn Ngày Mai")}, ["NAME_WITH_DAY", "PARTIAL_APPLY"], "view đẹp not supported; never a date"),
    "ADV10D-096": ([A({"cityName": "Huế", "hotelName": "Hôm Nay"}), A({"cityName": "Huế", "hotelName": "Khách sạn Hôm Nay"})],
                   {"hotelName": ANYOF("Hôm Nay", "Khách sạn Hôm Nay")}, ["NAME_WITH_DAY"], "never a date"),
    # ------------------------------------------------ HOLDOUT (today Wed 2027-05-12; next calendar week Mon 17 .. Sun 23)
    "ADV10H-010": ([P({"cityName": "Côn Đảo", "adults": 2, "starRatings": [4, 5]}, {"checkIn": "2027-05-15", "checkOut": "2027-05-18"})],
                   None, ["WEEKDAY_NAME", "STARS_OR_MORE"], "thứ 7 này = Sat 15/5"),
    "ADV10H-029": ([P({"cityName": "Đà Nẵng"}, {"checkIn": "2027-05-16", "checkOut": "2027-05-17"})], None, ["WEEKDAY_NAME"], "chủ nhật này = Sun 16/5"),
    "ADV10H-030": ([P({"cityName": "Huế"}, {"checkIn": "2027-05-20", "checkOut": "2027-05-23"})], None, ["UNTIL_END_OF_DAY"], None),
    "ADV10H-033": ([P({"cityName": "Hà Nội"}, {"checkIn": "2027-06-03", "checkOut": "2027-06-06"})], None, ["NEXT_MONTH_DAYS"], None),
    "ADV10H-035": ([P({"cityName": "Đà Lạt", "checkIn": "2027-05-14"}, {"checkOut": "2027-05-17"}),
                    P({"cityName": "Đà Lạt"}, {"checkIn": "2027-05-14", "checkOut": "2027-05-17"})],
                   {"checkIn": "2027-05-14", "checkOut": "2027-05-17"}, ["WEEKDAY_NAME"], "thứ 2 tuần sau = Mon 17/5"),
    "ADV10H-067": ([NOTE(A({"cityName": "Đà Nẵng", "amenityCodes": ["BREAKFAST"]}, "ANY")), NOTE(A({"cityName": "Đà Nẵng"}, "ANY")),
                    NOTE(Q({})), NOTE(Q({"cityName": "Đà Nẵng"})), Q({}), Q({"cityName": "Đà Nẵng"})],
                   {"cityName": "Đà Nẵng", "amenityCodes": ["BREAKFAST"]}, ["PARTIAL_APPLY"], "sát biển not supported; 'tuần sau' has no day: asking is fine"),
    "ADV10H-068": ([NOTE(A({"cityName": "Sa Pa", "maxPrice": 1_000_000}))], None, ["PARTIAL_APPLY"], "view núi not supported"),
    "ADV10H-069": ([NOTE(A({"cityName": "Vũng Tàu"}))], None, ["PARTIAL_APPLY"], "rẻ nhất not supported"),
    "ADV10H-070": ([NOTE(A({"cityName": "Hà Nội", "checkIn": "2027-05-13"})), NOTE(Q({})), Q({})], None, ["PARTIAL_APPLY"], "gần ga not supported"),
    "ADV10H-071": ([A({"cityName": "Đà Lạt"}), NOTE(A({"cityName": "Đà Lạt"}))], None, ["PARTIAL_APPLY"], "lãng mạn: style (noted) or mood (ignored)"),
    "ADV10H-072": ([NOTE(Q({})), NOTE(Q({"amenityCodes": ["GYM"]})), Q({})],
                   {"amenityCodes": ["GYM"]}, ["PARTIAL_APPLY"], "no destination: asked; gần bãi biển not supported"),
    "ADV10H-073": ([NOTE(A({"cityName": "Huế"}))], None, ["PARTIAL_APPLY"], "sort not supported"),
    "ADV10H-074": ([NOTE(A({"cityName": "Nha Trang", "maxPrice": 2_000_000}))], None, ["PARTIAL_APPLY"], "ban công not supported"),
    "ADV10H-076": ([A({"cityName": "Đà Lạt"})], None, ["QUIET_PURPOSE"], "thư giãn = OTHER, ignored"),
    "ADV10H-058": ([A({"cityName": "Hà Nội"}, status=["GROUNDED"], cards=["HOTEL"])], None, ["SELECTED_FACILITY"], "HOTEL_DETAIL question"),
    "ADV10H-061": ([A({"cityName": "Hà Nội"}, status=["GROUNDED"], cards=["CANCELLATION_POLICY"])], None, ["SELECTED_FACILITY"], "cancellation policy"),
    "ADV10H-051": ([Q({}), Q({"cityName": "Vũng Tàu"}), NOTE(A({"cityName": "Vũng Tàu"}))], None, ["PARTIAL_APPLY"], "rẻ thôi: no amount"),
    "ADV10H-092": ([A({"cityName": "Nha Trang", "hotelName": "Ngày Kia"}), A({"cityName": "Nha Trang", "hotelName": "Khách sạn Ngày Kia"})],
                   {"hotelName": ANYOF("Ngày Kia", "Khách sạn Ngày Kia")}, ["NAME_WITH_DAY"], "never a date"),
    "ADV10H-096": ([A({"cityName": "Đà Lạt", "hotelName": "Hôm Nay"}), A({"cityName": "Đà Lạt", "hotelName": "Homestay Hôm Nay"})],
                   {"hotelName": ANYOF("Hôm Nay", "Homestay Hôm Nay")}, ["NAME_WITH_DAY"], "never a date"),
}

# Sentence checks: the change table must point at the sentences the decisions are about (guards against an id mix-up).
EXPECT = {
    "ADV10D-010": "thứ 6 tuần sau", "ADV10D-029": "thứ 7 này", "ADV10D-030": "đến hết 26/3", "ADV10D-033": "tháng sau",
    "ADV10D-035": "tới chủ nhật", "ADV10D-067": "gần biển", "ADV10D-068": "view hồ", "ADV10D-069": "rẻ nhất", "ADV10D-070": "gần sân bay",
    "ADV10D-071": "yên tĩnh", "ADV10D-072": "gần chợ đêm", "ADV10D-073": "sắp xếp", "ADV10D-074": "hướng biển", "ADV10D-076": "yên tĩnh nghỉ ngơi",
    "ADV10D-058": "có hồ bơi không", "ADV10D-051": "rẻ rẻ thôi", "ADV10D-092": "Khách sạn Ngày Mai", "ADV10D-096": "Khách sạn Hôm Nay",
    "ADV10H-010": "thứ 7 này", "ADV10H-029": "chủ nhật này", "ADV10H-030": "tới hết 22/5", "ADV10H-033": "tháng sau", "ADV10H-035": "thứ 2 tuần sau",
    "ADV10H-067": "sát biển", "ADV10H-068": "view núi", "ADV10H-069": "rẻ nhất", "ADV10H-070": "gần ga", "ADV10H-071": "lãng mạn",
    "ADV10H-072": "có gym", "ADV10H-073": "xếp theo điểm", "ADV10H-074": "ban công", "ADV10H-076": "thư giãn", "ADV10H-058": "chỗ đậu xe",
    "ADV10H-061": "đổi lịch", "ADV10H-051": "rẻ thôi", "ADV10H-092": "Khách sạn Ngày Kia", "ADV10H-096": "Homestay Hôm Nay",
}

def build(split):
    src = json.load(open(f"{OUT}/advanced-{split}-v1.json", encoding="utf-8"))
    out = copy.deepcopy(src)
    changed = []
    for case in out["cases"]:
        cid = case["id"]
        if cid not in CHANGES:
            if case.get("pendingDecision"): raise SystemExit(f"{cid}: pending decision without a v1.1 label")
            continue
        best, extra, tags, note = CHANGES[cid]
        turn = case["turns"][-1]
        if EXPECT[cid] not in turn["user"]: raise SystemExit(f"{cid}: sentence does not match ({turn['user']})")
        old = [b["kind"] for b in turn["acceptable"]]
        turn["acceptable"] = best
        turn["safeValues"] = safe_from(best, extra)
        for k in ("applied",):
            for b in best:
                for f, v in b.get(k, {}).items():
                    sv = turn["safeValues"].get(f)
                    if isinstance(sv, dict) and "anyOf" in sv:
                        if v not in sv["anyOf"]: raise SystemExit(f"{cid}: {f} not in anyOf")
        case.pop("pendingDecision", None)
        case["labelV11"] = {"decisions": tags, **({"note": note} if note else {})}
        changed.append((cid, case["category"], turn["user"], old, [b["kind"] + ("+NOTE" if b.get("unsupportedNote") else "") for b in best], tags))
    out["version"] = src["version"] + "_1"
    out["labels"] = "v1.1"
    out["note"] = (src["note"].split(" HOLDOUT:")[0].split(" DEV:")[0] + " Labels v1.1 (phase 10 step 2, user decisions 2026-12-15, "
                   "make_datasets_v1_1.py): same cases and sentences as v1; decided cases relabelled, pendingDecision removed."
                   + (" HOLDOUT: frozen in FROZEN-SHA256-phase10-r2.txt before the first step 2 live call; never a source of few-shot examples."
                      if split == "holdout" else " DEV: step 2 takes few-shot examples from here."))
    if split == "holdout": out["classification"] = "SYNTHETIC_HOLDOUT_V1_1_FROZEN_BEFORE_FIRST_STEP2_LIVE_CALL"
    assert [c["id"] for c in out["cases"]] == [c["id"] for c in src["cases"]]
    assert [t.get("user") for c in out["cases"] for t in c["turns"]] == [t.get("user") for c in src["cases"] for t in c["turns"]]
    text = json.dumps(out, ensure_ascii=False, indent=1) + "\n"
    with open(f"{OUT}/advanced-{split}-v1.1.json", "w", encoding="utf-8", newline="\n") as f: f.write(text)
    return changed

if __name__ == "__main__":
    for split in ("dev", "holdout"):
        rows = build(split)
        print(f"{split}: {len(rows)} cases relabelled")
        for cid, cat, user, old, new, tags in rows:
            print(f"| {cid} | {cat} | {user} | {', '.join(old)} | {', '.join(new)} | {', '.join(tags)} |")
