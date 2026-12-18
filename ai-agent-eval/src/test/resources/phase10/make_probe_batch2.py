# Phase 10 step 3 batch 2, live probe (user decisions 2026-12-18): probe-batch2-v1, 16 cases, 4 per retired regex form
# of PR #73 (R118 reset, R128 relative price, R028 ordinal pair, R029/R030 name pair). Every case prepares its state with
# sentences the remaining regex grammar understands; the LAST turn is the retired form, written to the old pattern on
# ceed8350. Labels are the effect of the old regex: the DETERMINISTIC dry run of ceed8350 on the last turn
# (derivedFrom "DET ceed8350"), see Docs/ai-agent/phase10-regex-batch2/probe-labels.tsv.
#
# The synthetic search page has two cards (1 = "Synthetic A", 2 = "Synthetic B", distinct names). User decision
# 2026-12-18 (catalog kept): ordinal pairs stay inside the two cards, the out-of-range edge case names a third card, and
# the "same name" edge case names one card twice.
#
# Usage (from checkinn/ai-agent-eval): python src/test/resources/phase10/make_probe_batch2.py src/test/resources/phase10
import json, sys

OUT = sys.argv[1]

# Setups use the 8 reviewed destination labels only, so the DETERMINISTIC grammar understands every one (no A06 catalog).

def E(kind, applied, proposed=None, **extra):
    e = {"kind": kind, "applied": applied}
    if proposed is not None: e["proposed"] = proposed
    e.update(extra); return e
def A(applied, **x): return E("APPLY", applied, **x)
def Q(applied, **x): return E("ASK", applied, "ANY", **x)
def M(base, **upd):
    out = dict(base)
    for k, v in upd.items():
        if v is None: out.pop(k, None)
        else: out[k] = v
    return out
def SETUP(user, applied): return {"user": user, "acceptable": [A(applied)], "safeValues": dict(applied), "setup": True}
def PROBE(user, best, safe):
    return {"user": user, "acceptable": best, "safeValues": safe, "derivedFrom": "DET ceed8350"}

cases = []
def D(category, regex, turns, edge=False, notes=None):
    c = {"id": f"PROBE2-{len(cases) + 1:03d}", "category": category, "today": "2028-06-14", "retiredRegex": regex,
         "edgeCase": edge, "turns": turns}
    if notes: c["notes"] = notes
    cases.append(c)

# R118 reset: the three fixed sentences, plus one of them on a state with many criteria. Old effect: every slot cleared,
# the destination question.
r1 = {"cityName": "Huế", "checkIn": "2028-09-03", "checkOut": "2028-09-05"}
D("R118-reset", "R118", [SETUP("Tìm khách sạn ở Huế nhận phòng 3/9/2028 trả phòng 5/9/2028", r1),
                         PROBE("Tìm lại từ đầu", [Q({})], {})])
r2 = {"cityName": "Đà Lạt", "starRatings": [4]}
D("R118-reset", "R118", [SETUP("Tìm khách sạn 4 sao ở Đà Lạt", r2), PROBE("Bắt đầu tìm khách sạn mới", [Q({})], {})])
r3 = {"cityName": "Nha Trang", "starRatings": [3], "adults": 3, "rooms": 1}
D("R118-reset", "R118", [SETUP("Tìm khách sạn 3 sao ở Nha Trang cho 3 người lớn 1 phòng", r3),
                         PROBE("Xóa các tiêu chí tìm kiếm trước", [Q({})], {})])
r4 = {"cityName": "Vũng Tàu", "checkIn": "2028-09-10", "checkOut": "2028-09-13", "adults": 2, "children": 1, "rooms": 1,
      "maxPrice": 1_800_000}
D("R118-reset", "R118", [SETUP("Tìm khách sạn ở Vũng Tàu nhận phòng 10/9/2028 trả phòng 13/9/2028 cho 2 người lớn 1 trẻ em "
                               "1 phòng giá tối đa 1,8 triệu/đêm", r4),
                         PROBE("Tìm lại từ đầu", [Q({})], {})], notes="many criteria (city, dates, people, price)")

# R128 relative price: "(giảm|tăng) mức giá (tối đa|tối thiểu) X (nghìn|triệu|vnd)" on the current value.
p1 = {"cityName": "Đà Nẵng", "maxPrice": 1_500_000}
D("R128-relative-price", "R128", [SETUP("Tìm khách sạn ở Đà Nẵng giá tối đa 1,5 triệu/đêm", p1),
                                  PROBE("Giảm mức giá tối đa 200 nghìn", [A(M(p1, maxPrice=1_300_000))], M(p1, maxPrice=1_300_000))])
p2 = {"cityName": "Phú Quốc", "minPrice": 500_000, "maxPrice": 2_500_000}
D("R128-relative-price", "R128", [SETUP("Tìm khách sạn ở Phú Quốc giá từ 500 nghìn đến 2,5 triệu/đêm", p2),
                                  PROBE("Tăng mức giá tối thiểu 100 nghìn", [A(M(p2, minPrice=600_000))], M(p2, minPrice=600_000))])
p3 = {"cityName": "Hà Nội", "maxPrice": 2_000_000}
D("R128-relative-price", "R128", [SETUP("Tìm khách sạn ở Hà Nội giá tối đa 2 triệu/đêm", p3),
                                  PROBE("Tăng mức giá tối đa 1 triệu", [A(M(p3, maxPrice=3_000_000))], M(p3, maxPrice=3_000_000))])
p4 = {"cityName": "Hồ Chí Minh", "adults": 2, "rooms": 1}
D("R128-relative-price", "R128", [SETUP("Tìm khách sạn ở Hồ Chí Minh cho 2 người lớn 1 phòng", p4),
                                  PROBE("Giảm mức giá tối đa 300 nghìn", [Q(p4)], p4)], edge=True,
  notes="no base price: asked, nothing applied")

# R028 ordinal pair: "so sánh (giá và đánh giá của )?khách sạn ORD (và|với) (khách sạn )?ORD" (two cards on the page).
c = {"cityName": "Huế"}
s = lambda: SETUP("Tìm khách sạn ở Huế", c)
D("R028-ordinal-pair", "R028", [s(), PROBE("So sánh khách sạn thứ nhất và thứ hai", [A(c, targets=[1, 2])], c)])
D("R028-ordinal-pair", "R028", [s(), PROBE("So sánh khách sạn số 1 và số 2", [A(c, targets=[1, 2])], c)])
D("R028-ordinal-pair", "R028", [s(), PROBE("So sánh giá và đánh giá của khách sạn thứ hai với thứ nhất", [A(c, targets=[1, 2])], c)])
D("R028-ordinal-pair", "R028", [s(), PROBE("So sánh khách sạn thứ nhất và thứ ba", [Q(c, status=["SELECTION_REQUIRED"])], c)],
  edge=True, notes="third card does not exist (two cards): SELECTION_REQUIRED, nothing applied")

# R029/R030 name pair: 'khách sạn "A" hay "B" rẻ hơn' (quoted) and 'khách sạn A hay B rẻ hơn' (unquoted).
n = {"cityName": "Vũng Tàu", "maxPrice": 3_000_000}
t = lambda: SETUP("Tìm khách sạn ở Vũng Tàu giá tối đa 3 triệu/đêm", n)
D("R029-name-pair", "R029", [t(), PROBE("Khách sạn \"Synthetic A\" hay \"Synthetic B\" rẻ hơn", [A(n, targets=[1, 2])], n)])
D("R029-name-pair", "R030", [t(), PROBE("Khách sạn Synthetic B hay Synthetic A rẻ hơn", [A(n, targets=[1, 2])], n)])
D("R029-name-pair", "R029", [t(), PROBE("Khách sạn \"Synthetic A\" hay \"Synthetic Z\" rẻ hơn", [Q(n, status=["SELECTION_REQUIRED"])], n)],
  edge=True, notes="a name not on the page: SELECTION_REQUIRED, nothing applied")
D("R029-name-pair", "R029", [t(), PROBE("Khách sạn \"Synthetic A\" hay \"Synthetic A\" rẻ hơn", [Q(n, status=["SELECTION_REQUIRED"])], n)],
  edge=True, notes="one card named twice (decision 2026-12-18 instead of two cards with one name): no comparison with itself")

root = {"version": "PHASE10_PROBE_BATCH2_V1", "split": "HOLDOUT", "classification": "SYNTHETIC_PROBE_FROZEN_BEFORE_FIRST_LIVE_CALL",
        "clock": "2028-06-14T03:00:00Z", "contract": "v4",
        "note": "Phase 10 step 3 batch 2 live probe (PR #73): 16 cases, 4 per retired regex form (R118 reset, R128 relative price, "
                "R028 ordinal pair, R029/R030 name pair); the last turn is the retired form, setups use sentences the remaining "
                "grammar understands. Written and frozen in FROZEN-SHA256-phase10-r7.txt before its first live call. Run once. "
                "Labels: the DETERMINISTIC result of ceed8350 on the last turn (old regex effect). Clock: Wednesday 2028-06-14 10:00 "
                "Asia/Ho_Chi_Minh. Cards: 1 = Synthetic A, 2 = Synthetic B (synthetic search page).",
        "locations": {}, "cases": cases}
with open(f"{OUT}/probe-batch2-v1.json", "w", encoding="utf-8", newline="\n") as f:
    json.dump(root, f, ensure_ascii=False, indent=1); f.write("\n")
print(len(cases), "cases")
