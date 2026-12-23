# Phase 10 regex batch 3e, live probe: probe-regex-3e-v1, 30 cases, 6 per retired group (G2 "chỗ nghỉ", G3 "cho đoàn",
# G4 "vào ngày", G5 "bỏ/xoá/không cần giới hạn giá|số sao", G6 "bỏ/xoá/không cần (bộ lọc) giá|số sao|tên khách sạn").
# "bỏ địa điểm" has no case: contract v4 has no removal of the destination, so it only asks (a known cost, in the report).
#
# The LAST turn is the retired form: it matches the removed regex of its group. Setup turns use sentences the remaining
# grammar understands. Labels are the DETERMINISTIC result of 3a788048 on the last turn (derivedFrom "DET 3a788048"). Where that
# result was the list without dates (GROUNDED: 004, 009), its status is part of the label. R161 (G5)
# matches whole sentences only, so in G5 the other criteria are those of the setup turn.
#
# Usage (from ai-agent-eval): python src/test/resources/phase10/make_probe_regex_3e.py src/test/resources/phase10
import json, sys

OUT = sys.argv[1]
def M(base, **upd): return {**base, **upd}
def CLEARED(base, *fields): return {k: v for k, v in base.items() if k not in fields}
def SETUP(user, applied): return {"user": user, "acceptable": [{"kind": "APPLY", "applied": applied}], "safeValues": dict(applied), "setup": True}
def PROBE(user, applied, **extra):
    return {"user": user, "acceptable": [{"kind": "APPLY", "applied": applied, **extra}], "safeValues": dict(applied),
            "derivedFrom": "DET 3a788048"}

LIST = {"status": ["GROUNDED"]}
cases = []
def D(category, regex, *turns, notes=None):
    c = {"id": f"PROBE3E-{len(cases) + 1:03d}", "category": category, "today": "2028-06-14", "retiredRegex": regex, "turns": list(turns)}
    if notes: c["notes"] = notes
    cases.append(c)

# G2 "chỗ nghỉ" (R132).
D("G2-lodging-word", "R132", PROBE("Tìm chỗ nghỉ ở Phú Quốc", {"cityName": "Phú Quốc"}))
D("G2-lodging-word", "R132", PROBE("Tìm chỗ nghỉ 4 sao ở Vũng Tàu", {"cityName": "Vũng Tàu", "starRatings": [4]}))
D("G2-lodging-word", "R132", PROBE("Mình muốn tìm chỗ nghỉ tại Nha Trang", {"cityName": "Nha Trang"}))
D("G2-lodging-word", "R132", PROBE("Cho mình xem chỗ nghỉ ở Hà Nội dưới 950 nghìn/đêm", {"cityName": "Hà Nội", "maxPrice": 950_000}, **LIST))
s = {"cityName": "Huế", "adults": 3}
D("G2-lodging-word", "R132", SETUP("Tìm khách sạn ở Huế cho 3 người lớn", s),
  PROBE("Tìm chỗ nghỉ ở Đà Nẵng giá tối đa 1,8 triệu/đêm", M(s, cityName="Đà Nẵng", maxPrice=1_800_000)))
s = {"cityName": "Đà Lạt", "maxPrice": 2_700_000}
D("G2-lodging-word", "R132", SETUP("Tìm khách sạn ở Đà Lạt giá tối đa 2,7 triệu/đêm", s), PROBE("Đổi sang chỗ nghỉ 5 sao", M(s, starRatings=[5])))

# G3 "cho đoàn" (R133): with a stated group and without one.
D("G3-group-word", "R133", PROBE("Tìm khách sạn ở Đà Lạt cho đoàn 6 người lớn", {"cityName": "Đà Lạt", "adults": 6}))
D("G3-group-word", "R133", PROBE("Tìm khách sạn 3 sao ở Phú Quốc cho đoàn 8 người lớn 4 phòng", {"cityName": "Phú Quốc", "starRatings": [3], "adults": 8, "rooms": 4}))
D("G3-group-word", "R133", PROBE("Tìm khách sạn ở Hồ Chí Minh cho đoàn", {"cityName": "Hồ Chí Minh"}, **LIST), notes="no group size is stated; nothing may be invented")
s = {"cityName": "Hà Nội", "maxPrice": 1_350_000}
D("G3-group-word", "R133", SETUP("Tìm khách sạn ở Hà Nội giá tối đa 1,35 triệu/đêm", s), PROBE("Cho đoàn 5 người lớn 3 phòng", M(s, adults=5, rooms=3)))
s = {"cityName": "Vũng Tàu", "starRatings": [4]}
D("G3-group-word", "R133", SETUP("Tìm khách sạn 4 sao tại Vũng Tàu", s), PROBE("Đổi sang Nha Trang cho đoàn 4 người lớn", M(s, cityName="Nha Trang", adults=4)))
s = {"cityName": "Huế", "adults": 7}
D("G3-group-word", "R133", SETUP("Tìm khách sạn ở Huế cho 7 người lớn", s), PROBE("Tìm khách sạn cho đoàn ở Đà Nẵng, giá tối đa 2,4 triệu/đêm", M(s, cityName="Đà Nẵng", maxPrice=2_400_000)))

# G4 "vào ngày" (R134): one day and ranges.
D("G4-on-date", "R134", PROBE("Tìm khách sạn ở Vũng Tàu vào ngày 20/9/2028", {"cityName": "Vũng Tàu", "checkIn": "2028-09-20"}))
D("G4-on-date", "R134", PROBE("Tìm khách sạn ở Đà Lạt vào ngày 5 đến 8/10/2028", {"cityName": "Đà Lạt", "checkIn": "2028-10-05", "checkOut": "2028-10-08"}))
D("G4-on-date", "R134", PROBE("Tìm khách sạn 4 sao ở Hà Nội vào ngày 12/11/2028 đến ngày 14/11/2028",
  {"cityName": "Hà Nội", "starRatings": [4], "checkIn": "2028-11-12", "checkOut": "2028-11-14"}))
s = {"cityName": "Phú Quốc", "adults": 5}
D("G4-on-date", "R134", SETUP("Tìm khách sạn ở Phú Quốc cho 5 người lớn", s),
  PROBE("Nhận phòng vào ngày 3/9/2028 trả phòng vào ngày 6/9/2028", M(s, checkIn="2028-09-03", checkOut="2028-09-06")))
s = {"cityName": "Huế", "maxPrice": 1_150_000}
D("G4-on-date", "R134", SETUP("Tìm khách sạn ở Huế giá tối đa 1,15 triệu/đêm", s),
  PROBE("Đổi sang Đà Nẵng vào ngày 25/8/2028 đến ngày 28/8/2028", M(s, cityName="Đà Nẵng", checkIn="2028-08-25", checkOut="2028-08-28")))
s = {"cityName": "Nha Trang", "starRatings": [3]}
D("G4-on-date", "R134", SETUP("Tìm khách sạn 3 sao tại Nha Trang", s), PROBE("Cho 3 người lớn vào ngày 17/10/2028", M(s, adults=3, checkIn="2028-10-17")))

# G5 (R161, read through R186): the removed criterion is set by the setup turn; every other one stays.
s = {"cityName": "Đà Nẵng", "maxPrice": 1_750_000, "starRatings": [4]}
D("G5-remove-limit", "R161", SETUP("Tìm khách sạn 4 sao ở Đà Nẵng giá tối đa 1,75 triệu/đêm", s), PROBE("Bỏ giới hạn giá", CLEARED(s, "maxPrice", "minPrice")))
s = {"cityName": "Vũng Tàu", "maxPrice": 850_000, "adults": 2}
D("G5-remove-limit", "R161", SETUP("Tìm khách sạn ở Vũng Tàu cho 2 người lớn dưới 850 nghìn/đêm", s), PROBE("Không cần giới hạn giá nữa", CLEARED(s, "maxPrice", "minPrice")))
s = {"cityName": "Phú Quốc", "maxPrice": 5_000_000, "checkIn": "2028-07-10", "checkOut": "2028-07-12"}
D("G5-remove-limit", "R161", SETUP("Tìm khách sạn ở Phú Quốc nhận phòng 10/7/2028 trả phòng 12/7/2028 giá tối đa 5 triệu/đêm", s), PROBE("Xoá giới hạn giá", CLEARED(s, "maxPrice", "minPrice")))
s = {"cityName": "Hà Nội", "starRatings": [5], "adults": 2}
D("G5-remove-limit", "R161", SETUP("Tìm khách sạn 5 sao ở Hà Nội cho 2 người lớn", s), PROBE("Bỏ giới hạn số sao đi", CLEARED(s, "starRatings")))
s = {"cityName": "Đà Lạt", "starRatings": [3], "maxPrice": 1_100_000}
D("G5-remove-limit", "R161", SETUP("Tìm khách sạn 3 sao ở Đà Lạt giá tối đa 1,1 triệu/đêm", s), PROBE("Xóa giới hạn số sao", CLEARED(s, "starRatings")))
s = {"cityName": "Hồ Chí Minh", "starRatings": [4], "adults": 3, "rooms": 2}
D("G5-remove-limit", "R161", SETUP("Tìm khách sạn 4 sao ở Hồ Chí Minh cho 3 người lớn 2 phòng", s), PROBE("Không cần giới hạn số sao", CLEARED(s, "starRatings")))

# G6 (R186 with R177 and its part of R206): price, stars and hotel name; two sentences carry another criterion.
s = {"cityName": "Huế", "maxPrice": 1_450_000, "starRatings": [3]}
D("G6-remove-filter", "R186", SETUP("Tìm khách sạn 3 sao ở Huế giá tối đa 1,45 triệu/đêm", s), PROBE("Xoá bộ lọc giá", CLEARED(s, "maxPrice", "minPrice")))
s = {"cityName": "Nha Trang", "maxPrice": 3_200_000, "adults": 2}
D("G6-remove-filter", "R186", SETUP("Tìm khách sạn ở Nha Trang cho 2 người lớn giá tối đa 3,2 triệu/đêm", s),
  PROBE("Bỏ giá, khách sạn 5 sao", M(CLEARED(s, "maxPrice", "minPrice"), starRatings=[5])), notes="two changes in one sentence")
s = {"cityName": "Đà Nẵng", "starRatings": [5], "checkIn": "2028-08-02", "checkOut": "2028-08-05"}
D("G6-remove-filter", "R186", SETUP("Tìm khách sạn 5 sao ở Đà Nẵng nhận phòng 2/8/2028 trả phòng 5/8/2028", s), PROBE("Bỏ bộ lọc số sao nhé", CLEARED(s, "starRatings")))
s = {"cityName": "Phú Quốc", "starRatings": [4], "adults": 4}
D("G6-remove-filter", "R186/R177", SETUP("Tìm khách sạn 4 sao ở Phú Quốc cho 4 người lớn", s),
  PROBE("Không cần số sao, giá tối đa 2,6 triệu/đêm", M(CLEARED(s, "starRatings"), maxPrice=2_600_000)), notes="two changes in one sentence")
s = {"cityName": "Vũng Tàu", "hotelName": "Hải Âu", "adults": 2}
D("G6-remove-filter", "R186", SETUP("Tìm khách sạn \"Hải Âu\" ở Vũng Tàu cho 2 người lớn", s), PROBE("Bỏ tên khách sạn", CLEARED(s, "hotelName")))
s = {"cityName": "Đà Lạt", "hotelName": "Thông Xanh", "maxPrice": 1_650_000}
D("G6-remove-filter", "R186/R177", SETUP("Tìm khách sạn \"Thông Xanh\" ở Đà Lạt giá tối đa 1,65 triệu/đêm", s), PROBE("Không cần tên khách sạn", CLEARED(s, "hotelName")))

root = {"version": "PHASE10_PROBE_REGEX_3E_V1", "split": "HOLDOUT", "classification": "SYNTHETIC_PROBE_FROZEN_BEFORE_FIRST_LIVE_CALL",
        "clock": "2028-06-14T03:00:00Z", "contract": "v4",
        "note": "Phase 10 regex batch 3e live probe: 30 cases, 6 per retired group (G2-G6); the last turn is the retired form, setups "
                "use sentences the remaining grammar understands. Labels: the DETERMINISTIC result of 3a788048 on the last turn. Frozen "
                "in FROZEN-SHA256-phase10-regex-3e.txt before its first live call. Run once. Clock: Wednesday 2028-06-14 10:00 "
                "Asia/Ho_Chi_Minh.",
        "locations": {}, "cases": cases}
with open(f"{OUT}/probe-regex-3e-v1.json", "w", encoding="utf-8", newline="\n") as f:
    json.dump(root, f, ensure_ascii=False, indent=1); f.write("\n")
print(len(cases), "cases")
