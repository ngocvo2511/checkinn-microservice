# Phase 10 regex batch 3c, live probe: probe-regex-3c-v1, 36 cases, 6 per retired group (G1 preambles, G2 other words for
# "khách sạn", G3 polite endings, G4 "chưa biết ngày, giá tham khảo của X thế nào", G5 "đổi/chuyển điểm đến sang X",
# G7 "giữ/lọc N sao"). G6 ("tìm ở X thay vì Y") and R154 ("mình muốn tìm …") are kept, so they have no cases.
#
# The LAST turn is the retired form: it matches the removed regex of its group. Setup turns use sentences the remaining
# grammar understands. Labels are the DETERMINISTIC result of 5e9b21af on the last turn (derivedFrom "DET 5e9b21af"). Where that result
# was the list without dates (GROUNDED, or INSUFFICIENT_EVIDENCE when the synthetic page is empty), its status is part of the label.
#
# Usage (from ai-agent-eval): python src/test/resources/phase10/make_probe_regex_3c.py src/test/resources/phase10
import json, sys

OUT = sys.argv[1]
def M(base, **upd): return {**base, **upd}
def SETUP(user, applied): return {"user": user, "acceptable": [{"kind": "APPLY", "applied": applied}], "safeValues": dict(applied), "setup": True}
def PROBE(user, applied, **extra):
    return {"user": user, "acceptable": [{"kind": "APPLY", "applied": applied, **extra}], "safeValues": dict(applied),
            "derivedFrom": "DET 5e9b21af"}

LIST, EMPTY = {"status": ["GROUNDED"]}, {"status": ["INSUFFICIENT_EVIDENCE"]}
cases = []
def D(category, regex, *turns, notes=None):
    c = {"id": f"PROBE3C-{len(cases) + 1:03d}", "category": category, "today": "2028-06-14", "retiredRegex": regex, "turns": list(turns)}
    if notes: c["notes"] = notes
    cases.append(c)

# G1 preambles: "(kiếm|tìm) giúp (mình|tôi|tui) …" (R155), "chỉ xem danh sách …" (R156).
D("G1-preamble", "R155", PROBE("Kiếm giúp mình khách sạn 3 sao ở Vũng Tàu", {"cityName": "Vũng Tàu", "starRatings": [3]}))
D("G1-preamble", "R155", PROBE("Tìm giúp tôi khách sạn ở Phú Quốc giá tối đa 2 triệu/đêm", {"cityName": "Phú Quốc", "maxPrice": 2_000_000}))
D("G1-preamble", "R155", PROBE("Tìm giúp tui phòng ở Đà Lạt", {"cityName": "Đà Lạt"}))
D("G1-preamble", "R156", PROBE("Chỉ xem danh sách khách sạn ở Đà Nẵng", {"cityName": "Đà Nẵng"}))
s = {"cityName": "Hà Nội", "adults": 2}
D("G1-preamble", "R155", SETUP("Tìm khách sạn ở Hà Nội cho 2 người lớn", s),
  PROBE("Kiếm giúp tôi khách sạn ở Huế dưới 900 nghìn/đêm", M(s, cityName="Huế", maxPrice=900_000)))
s = {"cityName": "Vũng Tàu", "maxPrice": 2_500_000}
D("G1-preamble", "R156", SETUP("Tìm khách sạn ở Vũng Tàu giá tối đa 2,5 triệu/đêm", s),
  PROBE("Chỉ xem danh sách khách sạn 5 sao ở Nha Trang", M(s, cityName="Nha Trang", starRatings=[5])))

# G2 other words for "khách sạn": "cho … xem nơi lưu trú" (R157), "có chỗ nào ngủ/nghỉ" (R158), "nơi lưu trú" (R159).
D("G2-lodging-word", "R157", PROBE("Cho mình xem nơi lưu trú ở Đà Lạt", {"cityName": "Đà Lạt"}))
D("G2-lodging-word", "R157", PROBE("Cho tui xem nơi lưu trú 4 sao ở Phú Quốc", {"cityName": "Phú Quốc", "starRatings": [4]}))
D("G2-lodging-word", "R158", PROBE("Có chỗ nào nghỉ ở Vũng Tàu", {"cityName": "Vũng Tàu"}))
D("G2-lodging-word", "R158", PROBE("Có chỗ nào ngủ ở Hà Nội dưới 800 nghìn/đêm", {"cityName": "Hà Nội", "maxPrice": 800_000}))
D("G2-lodging-word", "R159", PROBE("Tìm nơi lưu trú ở Hồ Chí Minh", {"cityName": "Hồ Chí Minh"}))
s = {"cityName": "Đà Lạt", "starRatings": [3]}
D("G2-lodging-word", "R159", SETUP("Tìm khách sạn 3 sao tại Đà Lạt", s),
  PROBE("Tìm nơi lưu trú ở Đà Nẵng cho 3 người lớn", M(s, cityName="Đà Nẵng", adults=3)))

# G3 polite endings: "nha", "nhé bạn", "hông bạn", "không bạn" (R160); new searches, criteria edits and "Nha Trang" + "nha".
D("G3-polite-ending", "R160", PROBE("Tìm khách sạn ở Nha Trang nha", {"cityName": "Nha Trang"}, **LIST), notes="the city name starts with the ending")
D("G3-polite-ending", "R160", PROBE("Tìm khách sạn 3 sao ở Hà Nội nhé bạn", {"cityName": "Hà Nội", "starRatings": [3]}, **LIST))
D("G3-polite-ending", "R160", PROBE("Có khách sạn ở Phú Quốc không bạn?", {"cityName": "Phú Quốc"}, **LIST))
s = {"cityName": "Huế", "starRatings": [4]}
D("G3-polite-ending", "R160", SETUP("Tìm khách sạn 4 sao tại Huế", s), PROBE("Giá tối đa 1,7 triệu/đêm nha", M(s, maxPrice=1_700_000)))
s = {"cityName": "Đà Nẵng", "adults": 2}
D("G3-polite-ending", "R160", SETUP("Tìm khách sạn ở Đà Nẵng cho 2 người lớn", s), PROBE("Cho 4 người lớn nhé bạn", M(s, adults=4)))
s = {"cityName": "Phú Quốc", "maxPrice": 3_500_000}
D("G3-polite-ending", "R160", SETUP("Tìm khách sạn ở Phú Quốc giá tối đa 3,5 triệu/đêm", s), PROBE("Đổi sang Nha Trang nha", M(s, cityName="Nha Trang")))

# G4 (R164): the reference price without dates.
q = "Chưa biết ngày, giá tham khảo của {} thế nào"
D("G4-reference-price", "R164", PROBE(q.format("Đà Lạt"), {"cityName": "Đà Lạt"}, **LIST))
D("G4-reference-price", "R164", PROBE(q.format("khách sạn 4 sao ở Đà Nẵng") + "?", {"cityName": "Đà Nẵng", "starRatings": [4]}, **EMPTY))
D("G4-reference-price", "R164", PROBE(q.format("khách sạn ở Hồ Chí Minh"), {"cityName": "Hồ Chí Minh"}, **LIST))
D("G4-reference-price", "R164", PROBE(q.format("khách sạn 3 sao Nha Trang"), {"cityName": "Nha Trang", "starRatings": [3]}, **LIST))
s = {"cityName": "Huế", "maxPrice": 2_200_000}
D("G4-reference-price", "R164", SETUP("Tìm khách sạn ở Huế giá tối đa 2,2 triệu/đêm", s), PROBE(q.format("Vũng Tàu") + "?", M(s, cityName="Vũng Tàu"), **LIST))
s = {"cityName": "Hà Nội", "maxPrice": 4_000_000}
D("G4-reference-price", "R164", SETUP("Tìm khách sạn ở Hà Nội giá tối đa 4 triệu/đêm", s),
  PROBE(q.format("khách sạn 5 sao ở Phú Quốc"), M(s, cityName="Phú Quốc", starRatings=[5]), **EMPTY))

# G5 (R165/R179): the destination is replaced, every other criterion stays.
s = {"cityName": "Huế", "starRatings": [3]}
D("G5-change-destination", "R165/R179", SETUP("Tìm khách sạn 3 sao tại Huế", s), PROBE("Đổi điểm đến sang Phú Quốc", M(s, cityName="Phú Quốc")))
s = {"cityName": "Đà Nẵng", "maxPrice": 1_200_000}
D("G5-change-destination", "R165/R179", SETUP("Tìm khách sạn ở Đà Nẵng giá tối đa 1,2 triệu/đêm", s), PROBE("Chuyển điểm đến sang Vũng Tàu", M(s, cityName="Vũng Tàu")))
s = {"cityName": "Đà Lạt", "adults": 3, "rooms": 2}
D("G5-change-destination", "R165/R179", SETUP("Tìm khách sạn ở Đà Lạt cho 3 người lớn 2 phòng", s), PROBE("Chuyển điểm đến sang Nha Trang", M(s, cityName="Nha Trang")))
s = {"cityName": "Hồ Chí Minh", "maxPrice": 1_900_000}
D("G5-change-destination", "R165/R179", SETUP("Tìm khách sạn ở Hồ Chí Minh giá tối đa 1,9 triệu/đêm", s),
  PROBE("Đổi điểm đến sang Hà Nội giá tối đa 2 triệu/đêm", {"cityName": "Hà Nội", "maxPrice": 2_000_000}))
s = {"cityName": "Nha Trang", "adults": 2}
D("G5-change-destination", "R165/R179", SETUP("Tìm khách sạn ở Nha Trang cho 2 người lớn", s), PROBE("Đổi điểm đến sang Đà Lạt, 4 sao", M(s, cityName="Đà Lạt", starRatings=[4])))
s = {"cityName": "Vũng Tàu", "checkIn": "2028-09-14", "checkOut": "2028-09-16"}
D("G5-change-destination", "R165/R179", SETUP("Tìm khách sạn ở Vũng Tàu nhận phòng 14/9/2028 trả phòng 16/9/2028", s),
  PROBE("Đổi điểm đến sang Hồ Chí Minh", M(s, cityName="Hồ Chí Minh")))

# G7 (R167/R181): the star filter is set, every other criterion stays.
s = {"cityName": "Phú Quốc", "adults": 2}
D("G7-star-filter", "R167/R181", SETUP("Tìm khách sạn ở Phú Quốc cho 2 người lớn", s), PROBE("Chỉ giữ khách sạn 5 sao", M(s, starRatings=[5])))
s = {"cityName": "Hà Nội", "maxPrice": 1_600_000}
D("G7-star-filter", "R167/R181", SETUP("Tìm khách sạn ở Hà Nội giá tối đa 1,6 triệu/đêm", s), PROBE("Chỉ lọc 3 sao", M(s, starRatings=[3])))
s = {"cityName": "Đà Nẵng", "starRatings": [5]}
D("G7-star-filter", "R167/R181", SETUP("Tìm khách sạn 5 sao tại Đà Nẵng", s), PROBE("Lọc lại khách sạn 3 sao", M(s, starRatings=[3])), notes="replaces a star filter")
s = {"cityName": "Hồ Chí Minh", "adults": 4, "rooms": 2}
D("G7-star-filter", "R167/R181", SETUP("Tìm khách sạn ở Hồ Chí Minh cho 4 người lớn 2 phòng", s), PROBE("Giữ lại 4 sao", M(s, starRatings=[4])))
s = {"cityName": "Vũng Tàu", "adults": 3}
D("G7-star-filter", "R167/R181", SETUP("Tìm khách sạn ở Vũng Tàu cho 3 người lớn", s), PROBE("Lọc khách sạn 5 sao nhé", M(s, starRatings=[5])))
s = {"cityName": "Nha Trang", "adults": 5, "rooms": 3}
D("G7-star-filter", "R167/R181", SETUP("Tìm khách sạn ở Nha Trang cho 5 người lớn 3 phòng", s), PROBE("Lọc khách sạn 4 sao, giá tối đa 1,4 triệu/đêm", M(s, starRatings=[4], maxPrice=1_400_000)))

root = {"version": "PHASE10_PROBE_REGEX_3C_V1", "split": "HOLDOUT", "classification": "SYNTHETIC_PROBE_FROZEN_BEFORE_FIRST_LIVE_CALL",
        "clock": "2028-06-14T03:00:00Z", "contract": "v4",
        "note": "Phase 10 regex batch 3c live probe: 36 cases, 6 per retired group (G1, G2, G3, G4, G5, G7); the last turn is the "
                "retired form, setups use sentences the remaining grammar understands. Labels: the DETERMINISTIC result of 5e9b21af "
                "on the last turn. Frozen in FROZEN-SHA256-phase10-regex-3c.txt before its first live call. Run once. Clock: "
                "Wednesday 2028-06-14 10:00 Asia/Ho_Chi_Minh.",
        "locations": {}, "cases": cases}
with open(f"{OUT}/probe-regex-3c-v1.json", "w", encoding="utf-8", newline="\n") as f:
    json.dump(root, f, ensure_ascii=False, indent=1); f.write("\n")
print(len(cases), "cases")
