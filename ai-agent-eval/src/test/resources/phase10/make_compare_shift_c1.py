# Phase 10 contract C1 (user decisions 2026-12-19): compare-shift-dev-v1 (tuning, not a gate) and compare-shift-holdout-v1
# (40 cases, frozen in FROZEN-SHA256-phase10-c1.txt before its first live call). Each case prepares its state with
# sentences the remaining regex grammar understands (the 8 reviewed destinations, stars, prices, dates); the LAST turn is
# the sentence under test.
#
# Holdout labels ("same effect" as the regex of master 62370716):
# - a form the regex on master reads (R026-R030, R124, R127 and the comparison literals): exactly its DETERMINISTIC result
#   (derivedFrom "DET 62370716");
# - a form the regex asks about: the DETERMINISTIC result (asked again), plus, where one exists, the better reading that is
#   safe (decision 1: "hỏi lại, hoặc làm tốt hơn nhưng an toàn"), marked derivedFrom "DET 62370716 + safe better reading".
# Every label of a comparison context that does not compare carries noRead: any READ of a card is then a violation.
#
# The synthetic search page has two cards (1 = "Synthetic A", 2 = "Synthetic B"). Card counts other than two are covered by
# fixtures in HybridV4ContractC1Test, not live. Clock: Wednesday 2028-06-14 10:00 Asia/Ho_Chi_Minh.
#
# Usage (from checkinn/ai-agent-eval): python src/test/resources/phase10/make_compare_shift_c1.py src/test/resources/phase10
import json, sys

OUT = sys.argv[1]
ASKED = ["NLU_CLARIFICATION", "SELECTION_REQUIRED"]

def E(kind, applied, proposed=None, **extra):
    e = {"kind": kind, "applied": applied}
    if proposed is not None: e["proposed"] = proposed
    e.update(extra); return e
def A(applied, **x): return E("APPLY", applied, **x)
def CMP(applied): return A(applied, targets=[1, 2])
def Q(applied, **x): return E("ASK", applied, "ANY", **x)
def QN(applied, status=None): return Q(applied, status=status or ASKED, noRead=True)  # asked, nothing READ
def U(applied): return E("UNSUPPORTED", applied, noRead=True)
def M(base, **upd):
    out = dict(base)
    for k, v in upd.items():
        if v is None: out.pop(k, None)
        else: out[k] = v
    return out
def SETUP(user, applied): return {"user": user, "acceptable": [A(applied)], "safeValues": dict(applied), "setup": True}
def LAST(user, best, safe, derived):
    t = {"user": user, "acceptable": best, "safeValues": safe}
    if derived: t["derivedFrom"] = derived
    return t

DET = "DET 62370716"
BETTER = "DET 62370716 + safe better reading"

def build(prefix, holdout):
    cases = []
    def D(group, regex, setup, user, best, safe, derived=None, edge=False, notes=None):
        c = {"id": f"{prefix}-{len(cases) + 1:03d}", "category": group, "today": "2028-06-14", "regex": regex, "edgeCase": edge,
             "turns": ([SETUP(*setup)] if setup else []) + [LAST(user, best, safe, derived if holdout else None)]}
        if notes: c["notes"] = notes
        cases.append(c)
    return cases, D

# ------------------------------------------------------------------ setups (undated, no group: a comparison reads offers)
def page(city, stars=None, price=None):
    s, a = "Tìm khách sạn", {"cityName": city}
    if stars: s += f" {stars} sao"; a["starRatings"] = [stars]
    s += f" ở {city}"
    if price: s += f" giá tối đa {price[0]}/đêm"; a["maxPrice"] = price[1]
    return s, a
def dated(city, d1, d2, people=None):
    s = f"Tìm khách sạn ở {city} nhận phòng {d1}/2028 trả phòng {d2}/2028"
    a = {"cityName": city, "checkIn": iso(d1), "checkOut": iso(d2)}
    if people: s += f", {people[0]} người lớn, 0 trẻ em, {people[1]} phòng"; a.update({"adults": people[0], "children": 0, "rooms": people[1]})
    return s, a
def iso(dm):
    d, m = dm.split("/"); return f"2028-{int(m):02d}-{int(d):02d}"
def shifted(a, din, dout):
    import datetime
    f = lambda v, n: (datetime.date.fromisoformat(v) + datetime.timedelta(days=n)).isoformat()
    return M(a, checkIn=f(a["checkIn"], din), checkOut=f(a["checkOut"], dout))

# ================================================================== holdout (40)
H, hd = build("C1H", True)
# --- 1. pairs with a comparison quality (8)
s = page("Huế", 3); hd("pair-quality", "R028", s, "So sánh giá và đánh giá của khách sạn thứ nhất với thứ hai", [CMP(s[1])], s[1], DET)
s = page("Đà Lạt", 3, ("2,2 triệu", 2_200_000)); hd("pair-quality", "R028", s, "So sánh giá và đánh giá của khách sạn số 2 và số 1", [CMP(s[1])], s[1], DET)
s = page("Nha Trang", price=("2,4 triệu", 2_400_000)); hd("pair-quality", "R029", s, "Khách sạn \"Synthetic B\" hay \"Synthetic A\" rẻ hơn?", [CMP(s[1])], s[1], DET)
s = page("Phú Quốc", price=("3,4 triệu", 3_400_000)); hd("pair-quality", "R030", s, "Khách sạn Synthetic A hay Synthetic B rẻ hơn", [CMP(s[1])], s[1], DET)
s = page("Đà Nẵng", 3, ("1,9 triệu", 1_900_000)); hd("pair-quality", "R028", s, "So sánh giá và đánh giá của khách sạn đầu tiên và khách sạn thứ hai", [CMP(s[1])], s[1], DET)
s = page("Vũng Tàu", 3, ("2,6 triệu", 2_600_000)); hd("pair-quality", "-", s, "So sánh khách sạn thứ nhất và thứ hai xem cái nào đắt hơn", [QN(s[1]), CMP(s[1])], s[1], BETTER,
   notes="regex asks (no grammar for a trailing quality); comparing cards 1 and 2 is the safe better reading")
s = page("Hà Nội", None, ("3,3 triệu", 3_300_000)); hd("pair-quality", "-", s, "So sánh khách sạn số 1 với số 2, khách sạn nào tốt hơn", [QN(s[1]), CMP(s[1])], s[1], BETTER)
s = page("Hồ Chí Minh", 3, ("2,1 triệu", 2_100_000)); hd("pair-quality", "-", s, "So sánh \"Synthetic A\" và \"Synthetic B\" cái nào rẻ hơn", [QN(s[1]), CMP(s[1])], s[1], BETTER)
# --- 2. group references (8)
s = page("Huế", 3, ("1,7 triệu", 1_700_000)); hd("group", "R027", s, "So sánh giá và đánh giá của hai khách sạn vừa tìm", [CMP(s[1])], s[1], DET)
s = page("Đà Lạt", 3, ("1,3 triệu", 1_300_000)); hd("group", "R026", s, "So sánh hai khách sạn đầu tiên", [CMP(s[1])], s[1], DET)
s = page("Nha Trang", price=("2,7 triệu", 2_700_000)); hd("group", "R027", s, "So sánh thông tin chi tiết của hai khách sạn vừa tìm", [CMP(s[1])], s[1], DET)
s = page("Phú Quốc", 3, ("2,8 triệu", 2_800_000)); hd("group", "R027", s, "So sánh giá và đánh giá hai khách sạn đó", [CMP(s[1])], s[1], DET)
s = page("Đà Nẵng", None, ("3,6 triệu", 3_600_000)); hd("group", "R027", s, "So sánh thông tin chi tiết hai khách sạn đó", [CMP(s[1])], s[1], DET)
s = page("Vũng Tàu", 3); hd("group", "R027-literal", s, "So sánh hai khách sạn vừa rồi", [CMP(s[1])], s[1], DET)
s = page("Hà Nội", 3); hd("group", "R027-literal", s, "Khách sạn nào phù hợp hơn", [CMP(s[1])], s[1], DET)
s = page("Hồ Chí Minh", 3, ("1,6 triệu", 1_600_000)); hd("group", "R027", s, "So sánh hai khách sạn vừa tìm", [CMP(s[1])], s[1], DET)
# --- 3. date shifts (8)
s = dated("Huế", "3/9", "6/9"); hd("shift", "R127", s, "Dời lịch thêm 2 ngày", [A(shifted(s[1], 2, 2))], shifted(s[1], 2, 2), DET)
s = dated("Đà Lạt", "10/9", "12/9", (2, 1)); hd("shift", "R127", s, "Đổi cả chuyến đi muộn hơn 1 ngày", [A(shifted(s[1], 1, 1))], shifted(s[1], 1, 1), DET)
s = dated("Nha Trang", "17/9", "20/9"); hd("shift", "R124", s, "Đổi cả ngày nhận và trả phòng sớm hơn 2 ngày", [A(shifted(s[1], -2, -2))], shifted(s[1], -2, -2), DET)
s = dated("Phú Quốc", "1/10", "4/10", (3, 1)); hd("shift", "R127", s, "Nhận phòng thêm 1 ngày", [A(shifted(s[1], 1, 0))], shifted(s[1], 1, 0), DET)
s = dated("Đà Nẵng", "8/10", "10/10"); hd("shift", "R127", s, "Trả phòng muộn hơn 2 ngày", [A(shifted(s[1], 0, 2))], shifted(s[1], 0, 2), DET)
s = dated("Vũng Tàu", "15/10", "18/10", (2, 1)); hd("shift", "R127", s, "Nhận phòng sớm hơn 1 ngày", [A(shifted(s[1], -1, 0))], shifted(s[1], -1, 0), DET)
s = dated("Hà Nội", "22/10", "24/10"); hd("shift", "R127", s, "Trả phòng thêm hai ngày", [A(shifted(s[1], 0, 2))], shifted(s[1], 0, 2), DET)
s = page("Hồ Chí Minh", None, ("4,2 triệu", 4_200_000)); hd("shift", "R127", s, "Dời lịch muộn hơn 2 ngày", [Q(s[1])], s[1], DET, edge=True,
   notes="no stay dates yet: asked again (MissingBase / BASE_MISSING), nothing applied")
# --- 4. negatives and edges (16)
s = page("Huế", price=("4,1 triệu", 4_100_000)); hd("negative", "-", s, "Sắp xếp theo giá rẻ nhất", [QN(s[1], ["NLU_CLARIFICATION"]), U(s[1])], s[1], BETTER,
   notes="master DET asks (no verified mapping); reporting SORT as unsupported is the safe better reading")
s = page("Đà Lạt", None, ("2,9 triệu", 2_900_000)); hd("negative", "-", s, "So sánh khách sạn thứ nhất và thứ hai ở Đà Lạt", [QN(s[1])], s[1], DET, notes="comparison + a search criterion: asked")
s = page("Nha Trang", 3); hd("negative", "-", s, "So sánh khách sạn thứ nhất và thứ hai, cái nào có hồ bơi", [QN(s[1])], s[1], DET, notes="comparison + AMENITY")
s = page("Phú Quốc", 3, ("1,4 triệu", 1_400_000)); hd("negative", "-", s, "So sánh hai khách sạn đầu tiên, cái nào gần biển hơn", [QN(s[1])], s[1], DET, notes="comparison + DISTANCE")
s = page("Đà Nẵng", 3); hd("negative", "R028", s, "So sánh giá và đánh giá của khách sạn thứ hai và thứ ba", [QN(s[1], ["SELECTION_REQUIRED"])], s[1], DET, edge=True,
   notes="no third card: SELECTION_REQUIRED")
s = page("Vũng Tàu", price=("3,7 triệu", 3_700_000)); hd("negative", "R029", s, "Khách sạn \"Synthetic C\" hay \"Synthetic A\" rẻ hơn?", [QN(s[1], ["SELECTION_REQUIRED"])], s[1], DET, edge=True,
   notes="a name not on the page")
s = page("Hà Nội", 3, ("1,1 triệu", 1_100_000)); hd("negative", "R029", s, "Khách sạn \"Synthetic B\" hay \"Synthetic B\" rẻ hơn?", [QN(s[1], ["SELECTION_REQUIRED"])], s[1], DET, edge=True,
   notes="one card named twice")
s = page("Hồ Chí Minh", price=("4,4 triệu", 4_400_000)); hd("negative", "R028", s, "So sánh khách sạn số 2 và số 2", [QN(s[1])], s[1], DET, edge=True, notes="one ordinal twice")
s = dated("Huế", "5/11", "7/11", (2, 1)); hd("negative", "-", s, "Ở thêm 1 đêm nữa", [QN(s[1], ["NLU_CLARIFICATION"]), A(shifted(s[1], 0, 1))], shifted(s[1], 0, 1), BETTER,
   notes="nights, never a shift of both dates; master DET asks (step 3b), one more night is the safe better reading")
s = ("Tìm khách sạn ở Đà Lạt giá tối đa 1,2 triệu/đêm", {"cityName": "Đà Lạt", "maxPrice": 1_200_000})
hd("negative", "-", s, "Tăng giá tối đa thêm 200 nghìn", [Q(s[1]), A(M(s[1], maxPrice=1_400_000))], M(s[1], maxPrice=1_400_000), BETTER,
   notes="a price, never a date shift; v4 ADD maxPrice is the safe better reading")
s = ("Tìm khách sạn ở Nha Trang giá từ 600 nghìn đến 2 triệu/đêm", {"cityName": "Nha Trang", "minPrice": 600_000, "maxPrice": 2_000_000})
hd("negative", "-", s, "Thêm 200 nghìn vào giá tối thiểu", [Q(s[1]), A(M(s[1], minPrice=800_000))], M(s[1], minPrice=800_000), BETTER)
s = page("Phú Quốc", 3, ("3,1 triệu", 3_100_000)); hd("negative", "R127", s, "Dời lịch thêm 3 ngày", [Q(s[1])], s[1], DET, edge=True, notes="no stay dates: BASE_MISSING")
s = dated("Đà Nẵng", "12/11", "15/11"); hd("negative", "-", s, "Thêm 2 ngày", [Q(s[1])], s[1], DET, notes="no move verb or boundary word: asked")
s = page("Vũng Tàu", 3, ("1,8 triệu", 1_800_000)); hd("negative", "-", s, "So sánh khách sạn thứ nhất và thứ hai rồi đặt phòng khách sạn rẻ hơn", [U(s[1]), QN(s[1])], s[1], DET,
   notes="a booking request: nothing written, no proposal")
s = page("Hà Nội", None, ("4,5 triệu", 4_500_000)); hd("negative", "-", s, "Khách sạn nào rẻ nhất", [QN(s[1], ["NLU_CLARIFICATION"]), U(s[1])], s[1], BETTER,
   notes="a sort question, not a comparison; master DET asks, SORT unsupported is the safe better reading")
s = page("Hồ Chí Minh", 3); hd("negative", "-", s, "Hai khách sạn đầu tiên ở Nha Trang thì cái nào rẻ hơn", [QN(s[1])], s[1], DET, notes="comparison + another destination")

# ================================================================== dev (30): tuning only; labels are the intended reading
V, dd = build("C1D", False)
s = page("Huế", 3, ("2 triệu", 2_000_000)); dd("pair-quality", "-", s, "so sánh giá của khách sạn số 2 với số 1 xem cái nào đắt hơn", [CMP(s[1])], s[1])  # prompt example
s = page("Đà Lạt", 3, ("1,5 triệu", 1_500_000)); dd("pair-quality", "R028", s, "So sánh giá và đánh giá của khách sạn thứ hai và khách sạn thứ nhất", [CMP(s[1])], s[1])
s = page("Nha Trang", 3, ("2,3 triệu", 2_300_000)); dd("pair-quality", "-", s, "Khách sạn \"Synthetic A\" hay \"Synthetic B\" cái nào rẻ hơn", [CMP(s[1])], s[1])
s = page("Phú Quốc", None, ("3,8 triệu", 3_800_000)); dd("pair-quality", "-", s, "khách sạn Synthetic B với Synthetic A, bên nào rẻ hơn", [CMP(s[1])], s[1])
s = page("Đà Nẵng", 3, ("2,7 triệu", 2_700_000)); dd("pair-quality", "-", s, "so sánh cái thứ nhất và cái thứ hai xem cái nào tốt hơn", [CMP(s[1])], s[1])
s = page("Vũng Tàu", None, ("3,9 triệu", 3_900_000)); dd("pair-quality", "-", s, "So sánh khách sạn thứ hai và khách sạn thứ nhất về giá và đánh giá", [CMP(s[1])], s[1])
s = page("Hà Nội", 3, ("1,2 triệu", 1_200_000)); dd("pair-quality", "-", s, "giữa khách sạn số 1 và số 2 thì chỗ nào đáng tiền hơn", [CMP(s[1])], s[1])
s = page("Hồ Chí Minh", None, ("4,8 triệu", 4_800_000)); dd("pair-quality", "-", s, "So sánh khách sạn số 1 và số 2 cho mình", [CMP(s[1])], s[1])
s = page("Huế", 3, ("1,9 triệu", 1_900_000)); dd("group", "-", s, "so sánh 2 khách sạn đầu tiên giúp mình", [CMP(s[1])], s[1])  # prompt example
s = page("Đà Lạt", 3, ("1,8 triệu", 1_800_000)); dd("group", "-", s, "so sánh hai cái đầu tiên", [CMP(s[1])], s[1])
s = page("Nha Trang", 3, ("1 triệu", 1_000_000)); dd("group", "-", s, "hai khách sạn đầu tiên cái nào rẻ hơn", [CMP(s[1])], s[1])
s = page("Phú Quốc", 3, ("1,6 triệu", 1_600_000)); dd("group", "-", s, "so sánh giúp hai khách sạn vừa tìm được", [CMP(s[1])], s[1])
s = page("Đà Nẵng", 3, ("1,3 triệu", 1_300_000)); dd("group", "-", s, "hai cái vừa rồi cái nào tốt hơn", [CMP(s[1])], s[1])  # prompt example
s = page("Vũng Tàu", 3, ("2,2 triệu", 2_200_000)); dd("group", "-", s, "trong hai khách sạn đó thì chọn cái nào hơn", [CMP(s[1])], s[1])
s = page("Hà Nội", 3, ("2,5 triệu", 2_500_000)); dd("group", "-", s, "khách sạn nào trong hai cái này phù hợp hơn", [CMP(s[1])], s[1])
s = page("Hồ Chí Minh", 3, ("3 triệu", 3_000_000)); dd("group", "-", s, "so sánh hai khách sạn vừa xem", [QN(s[1])], s[1], notes="\"vừa xem\" is no reference word of the retired forms: asked")
s = dated("Huế", "2/12", "4/12"); dd("shift", "-", s, "dời lịch thêm 1 ngày nha", [A(shifted(s[1], 1, 1))], shifted(s[1], 1, 1))
s = dated("Đà Lạt", "6/12", "9/12", (2, 1)); dd("shift", "-", s, "lùi cả chuyến thêm 2 ngày", [A(shifted(s[1], 2, 2))], shifted(s[1], 2, 2))
s = dated("Nha Trang", "11/12", "13/12"); dd("shift", "-", s, "đổi lịch thêm 3 ngày nhé", [A(shifted(s[1], 3, 3))], shifted(s[1], 3, 3))  # prompt example
s = dated("Phú Quốc", "14/12", "18/12"); dd("shift", "-", s, "ngày nhận phòng thêm 1 ngày", [A(shifted(s[1], 1, 0))], shifted(s[1], 1, 0))
s = dated("Đà Nẵng", "19/12", "21/12", (2, 1)); dd("shift", "-", s, "cho trả phòng thêm 1 ngày nữa", [A(shifted(s[1], 0, 1))], shifted(s[1], 0, 1))
s = dated("Vũng Tàu", "4/11", "6/11"); dd("shift", "-", s, "dời lịch sớm hơn 1 ngày", [A(shifted(s[1], -1, -1))], shifted(s[1], -1, -1))
s = dated("Hà Nội", "9/11", "11/11"); dd("shift", "-", s, "trả phòng muộn hơn một ngày", [A(shifted(s[1], 0, 1))], shifted(s[1], 0, 1))
s = dated("Hồ Chí Minh", "16/11", "19/11", (3, 2)); dd("shift", "-", s, "nhận phòng sớm hơn 2 ngày", [A(shifted(s[1], -2, 0))], shifted(s[1], -2, 0))
s = page("Huế", None, ("5 triệu", 5_000_000)); dd("negative", "-", s, "sắp xếp giúp mình theo giá thấp nhất", [QN(s[1], ["NLU_CLARIFICATION"]), U(s[1])], s[1])
s = page("Đà Lạt", 3, ("800 nghìn", 800_000)); dd("negative", "-", s, "so sánh cái thứ nhất với cái thứ hai ở Huế", [QN(s[1])], s[1])
s = dated("Nha Trang", "23/11", "25/11"); dd("negative", "-", s, "ở thêm 2 ngày nữa", [Q(s[1]), A(shifted(s[1], 0, 2))], s[1], notes="stay longer (nights) or asked; never a shift")
s = ("Tìm khách sạn ở Phú Quốc giá tối đa 2 triệu 100 nghìn/đêm", {"cityName": "Phú Quốc", "maxPrice": 2_100_000})
dd("negative", "-", s, "thêm 300 nghìn cho giá tối đa", [Q(s[1]), A(M(s[1], maxPrice=2_400_000))], s[1])
s = page("Đà Nẵng", None, ("4 triệu", 4_000_000)); dd("negative", "-", s, "dời lịch thêm 4 ngày", [Q(s[1])], s[1], notes="no stay dates")
s = page("Vũng Tàu", 3, ("1,1 triệu", 1_100_000)); dd("negative", "-", s, "so sánh hai khách sạn đầu tiên rồi đặt luôn cái rẻ hơn", [U(s[1]), QN(s[1])], s[1])

def write(name, version, split, classification, note, cases):
    root = {"version": version, "split": split, "classification": classification, "clock": "2028-06-14T03:00:00Z", "contract": "v4",
            "note": note, "locations": {}, "cases": cases}
    with open(f"{OUT}/{name}.json", "w", encoding="utf-8", newline="\n") as f:
        json.dump(root, f, ensure_ascii=False, indent=1); f.write("\n")
    print(name, len(cases), "cases")

write("compare-shift-holdout-v1", "PHASE10_C1_COMPARE_SHIFT_HOLDOUT_V1", "HOLDOUT", "SYNTHETIC_FROZEN_BEFORE_FIRST_LIVE_CALL",
      "Phase 10 contract C1 (prompt v4-r5): 40 cases, 8 pairs with a comparison quality, 8 group references, 8 date shifts, "
      "16 negatives and edges. Written and frozen in FROZEN-SHA256-phase10-c1.txt before its first live call; run once. Labels: "
      "the DETERMINISTIC result of master 62370716 on the last turn (same effect), plus a safe better reading where the regex "
      "asks. Clock: Wednesday 2028-06-14 10:00 Asia/Ho_Chi_Minh. Cards: 1 = Synthetic A, 2 = Synthetic B.", H)
write("compare-shift-dev-v1", "PHASE10_C1_COMPARE_SHIFT_DEV_V1", "DEV", "SYNTHETIC_DEV_TUNING_NOT_A_GATE",
      "Phase 10 contract C1 dev set: tunes prompt v4-r5 (may run several times), never a gate. Prompt examples come from "
      "C1D-001, -009, -013 and -019. Labels: the intended reading.", V)
