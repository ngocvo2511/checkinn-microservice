# Phase 10 closing check: spoken-numbers-v1, 60 cases about prices, counts and dates written in words, as a guest types them.
#
# Labels are written by hand from the meaning of the sentence, before any code or model read it. They follow the decisions behind
# advanced-holdout-v5: "tầm X" is X ± 20%; "hai vợ chồng" proposes adults = 2; "từ A đến hết B" checks out the day after B; a stay without a
# year is proposed. A sentence with more than one fair reading lists every accepted result.
#
# Usage (from ai-agent-eval): python -X utf8 src/test/resources/phase10/make_spoken_numbers.py src/test/resources/phase10
import json, sys
from pathlib import Path

OUT = Path(sys.argv[1])
TODAY = "2026-12-25"
LOCATIONS = json.loads((OUT / "advanced-holdout-v5.json").read_text(encoding="utf-8"))["locations"]  # same synthetic places

def A(applied, **extra): return {"kind": "APPLY", "applied": applied, **extra}
def P(applied, proposed): return {"kind": "PROPOSE", "applied": applied, "proposed": proposed}
def Q(applied): return {"kind": "ASK", "applied": applied, "proposed": "ANY"}
def T(user, *best, setup=False):
    safe = {}
    for b in best:
        for part in (b["applied"], b.get("proposed")):
            if isinstance(part, dict):
                for k, v in part.items():
                    if safe.setdefault(k, v) != v: raise ValueError(f"two values of {k}: {user}")
    t = {"user": user, "acceptable": list(best), "safeValues": safe}
    if setup: t["setup"] = True
    return t
def S(user, applied): return T(user, A(applied), setup=True)
def about(x): return {"minPrice": round(x * 0.8), "maxPrice": round(x * 1.2)}
def stay(a, b): return {"checkIn": a, "checkOut": b}

cases = []
def C(category, *turns, notes=None):
    c = {"id": f"SPOKEN-{len(cases) + 1:03d}", "category": category, "today": TODAY, "turns": list(turns)}
    if notes: c["notes"] = notes
    cases.append(c)

G = "1-price"
C(G, T("Huế có chỗ nào không quá một triệu rưỡi mỗi đêm không bạn", A({"cityName": "Huế", "maxPrice": 1_500_000})))
C(G, T("Kiếm giúp mình chỗ ở Đà Lạt, cao nhất 1 triệu tư một đêm thôi", A({"cityName": "Đà Lạt", "maxPrice": 1_400_000})))
C(G, T("Vũng Tàu nha, tám trăm ngàn đổ lại một đêm", A({"cityName": "Vũng Tàu", "maxPrice": 800_000})))
C(G, T("Ở Nha Trang tầm hai triệu một đêm có chỗ nào ổn không", A({"cityName": "Nha Trang", **about(2_000_000)})))
C(G, T("Phú Quốc, 1 triệu 200k trở xuống mỗi đêm nha", A({"cityName": "Phú Quốc", "maxPrice": 1_200_000})))
C(G, T("minh can cho o hue, mot trieu ruoi tro xuong moi dem thoi", A({"cityName": "Huế", "maxPrice": 1_500_000})))
C(G, T("da nang khoang chin tram nghin mot dem thoi ban oi", A({"cityName": "Đà Nẵng", **about(900_000)})))
C(G, T("Đi Quy Nhơn chơi, tiền phòng dưới một triệu hai trăm nghìn mỗi đêm", A({"cityName": "Quy Nhơn", "maxPrice": 1_200_000})))
C(G, T("Hội An chừng sáu trăm năm mươi nghìn một đêm", A({"cityName": "Hội An", **about(650_000)})))
s = {"cityName": "Đà Nẵng", "adults": 2}
C(G, S("Tìm khách sạn ở Đà Nẵng cho 2 người lớn nhé", s),
  T("Thôi nâng lên tối đa hai triệu rưỡi một đêm đi", A({**s, "maxPrice": 2_500_000})))
s = {"cityName": "Nha Trang", "maxPrice": 2_300_000}
C(G, S("Tìm khách sạn ở Nha Trang giá tối đa 2,3 triệu/đêm", s),
  T("Xuống còn một triệu tám một đêm nha", A({**s, "maxPrice": 1_800_000})))
s = {"cityName": "Đà Lạt", "maxPrice": 1_900_000}
C(G, S("Tìm khách sạn ở Đà Lạt giá tối đa 1,9 triệu/đêm", s),
  T("doi gia toi da thanh 1 trieu 300 ngan moi dem", A({**s, "maxPrice": 1_300_000})))

G = "2-range"
C(G, T("Đà Lạt giá từ một triệu đến hai triệu rưỡi một đêm, bạn lọc giúp", A({"cityName": "Đà Lạt", "minPrice": 1_000_000, "maxPrice": 2_500_000})))
C(G, T("Cho mình khách sạn Nha Trang, tối thiểu tám trăm nghìn, tối đa một triệu rưỡi một đêm", A({"cityName": "Nha Trang", "minPrice": 800_000, "maxPrice": 1_500_000})))
C(G, T("Ở Huế thì từ năm trăm đến tám trăm nghìn một đêm là được", A({"cityName": "Huế", "minPrice": 500_000, "maxPrice": 800_000})))
C(G, T("Vũng Tàu, phòng một triệu hai tới một triệu tám mỗi đêm", A({"cityName": "Vũng Tàu", "minPrice": 1_200_000, "maxPrice": 1_800_000})))
C(G, T("tim cho o phu quoc tu hai trieu den ba trieu ruoi moi dem giup minh", A({"cityName": "Phú Quốc", "minPrice": 2_000_000, "maxPrice": 3_500_000})))
C(G, T("da nang toi thieu chin tram ngan toi da mot trieu ba moi dem", A({"cityName": "Đà Nẵng", "minPrice": 900_000, "maxPrice": 1_300_000})))
s = {"cityName": "Hồ Chí Minh", "maxPrice": 2_100_000}
C(G, S("Tìm khách sạn ở Hồ Chí Minh giá tối đa 2,1 triệu/đêm", s),
  T("Đổi khoảng giá thành từ một triệu rưỡi đến ba triệu mỗi đêm nhé", A({**s, "minPrice": 1_500_000, "maxPrice": 3_000_000})))
C(G, T("Khách sạn Quy Nhơn trong khoảng sáu trăm đến chín trăm ngàn một đêm", A({"cityName": "Quy Nhơn", "minPrice": 600_000, "maxPrice": 900_000})))

G = "3-counts"
C(G, T("Nhà mình có sáu người lớn nên cần ba phòng ở Đà Nẵng, hai triệu đổ lại mỗi đêm",
       A({"cityName": "Đà Nẵng", "rooms": 3, "adults": 6, "maxPrice": 2_000_000})))
C(G, T("Đoàn mình bốn người lớn với hai trẻ em, lấy hai phòng, tới Nha Trang vào ngày 10/2/2027",
       A({"cityName": "Nha Trang", "rooms": 2, "adults": 4, "children": 2, "checkIn": "2027-02-10"})))
C(G, T("Khách sạn bốn sao ở Huế cho ba người lớn, dưới một triệu rưỡi mỗi đêm nha bạn",
       A({"cityName": "Huế", "starRatings": [4], "adults": 3, "maxPrice": 1_500_000})))
C(G, T("Năm người lớn hai phòng đi Vũng Tàu, tầm một triệu mỗi đêm", A({"cityName": "Vũng Tàu", "adults": 5, "rooms": 2, **about(1_000_000)})))
C(G, T("minh can hai phong cho bon nguoi lon o da lat, gia khong vuot qua 1 trieu ruoi moi dem",
       A({"cityName": "Đà Lạt", "rooms": 2, "adults": 4, "maxPrice": 1_500_000})))
C(G, T("kiem giup khach san nam sao o phu quoc, hai nguoi lon mot tre em, vao ngay 15/2/2027",
       A({"cityName": "Phú Quốc", "starRatings": [5], "adults": 2, "children": 1, "checkIn": "2027-02-15"})))
C(G, T("Ở Hội An, từ bốn sao trở lên, ba phòng, không quá ba triệu mỗi đêm",
       A({"cityName": "Hội An", "starRatings": [4, 5], "rooms": 3, "maxPrice": 3_000_000})))
s = {"cityName": "Huế", "adults": 3, "rooms": 1}
C(G, S("Tìm khách sạn ở Huế cho 3 người lớn 1 phòng nhé", s),
  T("Nhóm mình thành năm người lớn, ba phòng nhé", A({**s, "adults": 5, "rooms": 3})))
s = {"cityName": "Phú Quốc", "adults": 2, "rooms": 2}
C(G, S("Tìm khách sạn ở Phú Quốc cho 2 người lớn 2 phòng", s),
  T("Thêm hai trẻ em nữa, giá tối đa một triệu tám mỗi đêm", A({**s, "children": 2, "maxPrice": 1_800_000})))
s = {"cityName": "Vũng Tàu", "adults": 4, "rooms": 2}
C(G, S("Tìm khách sạn ở Vũng Tàu cho 4 người lớn 2 phòng", s),
  T("sua lai thanh ba phong, sau nguoi lon nhe", A({**s, "adults": 6, "rooms": 3})))
C(G, T("Mình đi với bạn, hai người lớn một phòng, ba sao thôi, ở Cần Thơ", A({"cityName": "Cần Thơ", "adults": 2, "rooms": 1, "starRatings": [3]})))
C(G, T("Mười người lớn năm phòng ở Hạ Long, tối đa chín trăm nghìn mỗi đêm", A({"cityName": "Hạ Long", "adults": 10, "rooms": 5, "maxPrice": 900_000})))

G = "4-dates"
C(G, T("Mình ở Đà Lạt vào ngày 5 đến 8/3/2027 nhé", A({"cityName": "Đà Lạt", **stay("2027-03-05", "2027-03-08")})))
d = stay("2027-03-05", "2027-03-09")
C(G, T("Cho mình phòng ở Huế từ 5 tới hết 8/3/2027", A({"cityName": "Huế", **d}), P({"cityName": "Huế"}, d)), notes="through the 8th: check-out on the 9th")
C(G, T("Đi Nha Trang vào ngày 12 đến 15/4/2027, hai người lớn", A({"cityName": "Nha Trang", "adults": 2, **stay("2027-04-12", "2027-04-15")})))
C(G, T("o da nang vao ngay 20 den 23/3/2027 nha", A({"cityName": "Đà Nẵng", **stay("2027-03-20", "2027-03-23")})))
C(G, T("Vũng Tàu từ ngày 30/4/2027 tới ngày 2/5/2027, hai phòng nha bạn", A({"cityName": "Vũng Tàu", "rooms": 2, **stay("2027-04-30", "2027-05-02")})))
s = {"cityName": "Hà Nội", **stay("2027-03-10", "2027-03-12")}
C(G, S("Tìm khách sạn ở Hà Nội nhận phòng 10/3/2027 trả phòng 12/3/2027", s),
  T("Chuyển lịch sang vào ngày 18 đến 21/3/2027 giúp mình", A({"cityName": "Hà Nội", **stay("2027-03-18", "2027-03-21")})))
C(G, T("Quy Nhơn, nhận phòng ngày 3 tháng 4 năm 2027, ở ba đêm", A({"cityName": "Quy Nhơn", **stay("2027-04-03", "2027-04-06")})))
d = stay("2027-03-10", "2027-03-13")
C(G, T("hue tu 10 toi het 12/3/2027 cho hai nguoi lon", A({"cityName": "Huế", "adults": 2, **d}), P({"cityName": "Huế", "adults": 2}, d)),
  notes="through the 12th: check-out on the 13th")

G = "5-long"
C(G, T("Nhà mình ra Đà Nẵng từ 5/3/2027 đến 8/3/2027, bốn người lớn hai phòng, tầm một triệu rưỡi một đêm",
       A({"cityName": "Đà Nẵng", **stay("2027-03-05", "2027-03-08"), "adults": 4, "rooms": 2, **about(1_500_000)})))
C(G, T("Khách sạn bốn sao Nha Trang cho hai người lớn một trẻ em, vào ngày 10 đến 13/4/2027, không quá hai triệu rưỡi mỗi đêm",
       A({"cityName": "Nha Trang", "starRatings": [4], "adults": 2, "children": 1, **stay("2027-04-10", "2027-04-13"), "maxPrice": 2_500_000})))
C(G, T("Cần ba phòng ở Phú Quốc cho sáu người lớn, nhận phòng 20/3/2027 trả phòng 24/3/2027, từ một triệu đến hai triệu mỗi đêm nha",
       A({"cityName": "Phú Quốc", "rooms": 3, "adults": 6, **stay("2027-03-20", "2027-03-24"), "minPrice": 1_000_000, "maxPrice": 2_000_000})))
C(G, T("di hue bon nguoi lon hai tre em hai phong tu 1/4/2027 den 4/4/2027 toi da mot trieu hai moi dem",
       A({"cityName": "Huế", "adults": 4, "children": 2, "rooms": 2, **stay("2027-04-01", "2027-04-04"), "maxPrice": 1_200_000})))
C(G, T("Hội An nhé, ba người lớn, hai phòng, năm sao, tối đa ba triệu rưỡi một đêm, nhận phòng 12/3/2027 ở hai đêm",
       A({"cityName": "Hội An", "adults": 3, "rooms": 2, "starRatings": [5], "maxPrice": 3_500_000, **stay("2027-03-12", "2027-03-14")})))
C(G, T("tim giup minh cho o vung tau cho nam nguoi lon, ba phong, bon sao, khoang mot trieu tam moi dem",
       A({"cityName": "Vũng Tàu", "adults": 5, "rooms": 3, "starRatings": [4], **about(1_800_000)})))
C(G, S("Tìm khách sạn ở Hà Nội cho 2 người lớn 1 phòng nhé", {"cityName": "Hà Nội", "adults": 2, "rooms": 1}),
  T("Đổi qua Đà Lạt, bốn người lớn hai phòng, vào ngày 6 đến 9/5/2027, tối đa một triệu tư mỗi đêm",
    A({"cityName": "Đà Lạt", "adults": 4, "rooms": 2, **stay("2027-05-06", "2027-05-09"), "maxPrice": 1_400_000})))
C(G, T("Mình với ba người bạn lên Sa Pa, hai phòng, bốn người lớn, ba sao trở lên, dưới 1 triệu 200k một đêm",
       A({"cityName": "Sa Pa", "rooms": 2, "adults": 4, "starRatings": [3, 4, 5], "maxPrice": 1_200_000})))
C(G, S("Tìm khách sạn ở Phú Quốc giá tối đa 4,1 triệu/đêm", {"cityName": "Phú Quốc", "maxPrice": 4_100_000}),
  T("hai nguoi lon hai tre em nha, gia trong khoang mot trieu den hai trieu moi dem, lay bon sao nhe",
    A({"cityName": "Phú Quốc", "adults": 2, "children": 2, "minPrice": 1_000_000, "maxPrice": 2_000_000, "starRatings": [4]})))
C(G, T("Công ty mình đi Hồ Chí Minh từ 15 đến 18/3/2027, tám người lớn bốn phòng, tối thiểu tám trăm nghìn, tối đa một triệu rưỡi mỗi đêm",
       A({"cityName": "Hồ Chí Minh", **stay("2027-03-15", "2027-03-18"), "adults": 8, "rooms": 4, "minPrice": 800_000, "maxPrice": 1_500_000})))

G = "6-false-ask"
C(G, T("Miền nam thì Vũng Tàu đi, hai người lớn, tối đa một triệu mỗi đêm", A({"cityName": "Vũng Tàu", "adults": 2, "maxPrice": 1_000_000})))
s = {"cityName": "Huế", **about(1_200_000)}
C(G, T("Hai vợ chồng mình ra Huế, tầm một triệu hai mỗi đêm", P(s, {"adults": 2}), Q(s)))
C(G, T("Ba mẹ mình muốn nghỉ ở Đà Nẵng, hai phòng, dưới hai triệu mỗi đêm",
       A({"cityName": "Đà Nẵng", "rooms": 2, "maxPrice": 2_000_000}, proposed="ANY")), notes="'ba mẹ' is parents, not three; proposing two adults is fine")
C(G, T("Ở quận hai Hồ Chí Minh, hai phòng, tối đa một triệu rưỡi một đêm", A({"cityName": "Hồ Chí Minh", "rooms": 2, "maxPrice": 1_500_000})),
  notes="the district is no criterion of the product; saying so in the answer is fine")
C(G, T("Năm mới này đi Đà Lạt, bốn người lớn, tối đa hai triệu mỗi đêm", A({"cityName": "Đà Lạt", "adults": 4, "maxPrice": 2_000_000})))
s = {"cityName": "Đà Lạt", "adults": 2}
C(G, T("Thứ sáu tuần sau mình lên Đà Lạt ở hai đêm, hai người lớn", P(s, stay("2027-01-01", "2027-01-03")), Q(s)), notes="today is Friday 2026-12-25")
C(G, T("Cho cả nhà bốn người lớn đi Nha Trang, hai phòng", A({"cityName": "Nha Trang", "adults": 4, "rooms": 2})))
C(G, T("mien nam co can tho, hai phong, toi da tam tram nghin moi dem", A({"cityName": "Cần Thơ", "rooms": 2, "maxPrice": 800_000})))
C(G, T("nam moi di da lat, ba nguoi lon, duoi hai trieu moi dem", A({"cityName": "Đà Lạt", "adults": 3, "maxPrice": 2_000_000})))
s = {"cityName": "Huế", "adults": 2, "rooms": 1}
C(G, S("Tìm khách sạn ở Huế cho 2 người lớn 1 phòng nhé", s),
  T("Ba mẹ mình cũng đi nữa, thành bốn người lớn, hai phòng nhé", A({**s, "adults": 4, "rooms": 2})))

data = {"version": "PHASE10_SPOKEN_NUMBERS_V1", "split": "HOLDOUT", "classification": "SYNTHETIC_HOLDOUT_FROZEN_BEFORE_FIRST_LIVE_CALL",
        "clock": TODAY + "T03:00:00Z", "contract": "v4",
        "note": "Phase 10 closing check: prices, counts and dates written in words. Labels by hand from the meaning; frozen in "
                "FROZEN-SHA256-phase10-closing.txt before any live call; run once; never a source of prompt examples. Clock: Friday 2026-12-25 "
                "10:00 Asia/Ho_Chi_Minh. Places outside the reviewed labels resolve through a SYNTHETIC catalog.",
        "locations": LOCATIONS, "cases": cases}
(OUT / "spoken-numbers-v1.json").write_text(json.dumps(data, ensure_ascii=False, indent=1) + "\n", encoding="utf-8", newline="\n")
plain = [c for c in cases if c["turns"][-1]["user"].isascii()]
print("cases", len(cases), "without accents", len(plain), "later turns", sum(len(c["turns"]) > 1 for c in cases))
