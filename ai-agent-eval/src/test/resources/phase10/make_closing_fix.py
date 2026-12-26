# Phase 10 closing fix: closing-fix-v1, 40 cases around the faults P1 and P2 of the closing check, as a guest types them.
#
# Labels are written by hand from the meaning of the sentence, before any code or model read it. A price with no word that says maximum,
# minimum or about is asked (decision "X/đêm"), and so is a range whose first amount leaves its unit or its hundreds open ("từ năm đến tám
# trăm nghìn"). Where a trap also names a place, applying the place alone and asking about the rest is accepted. "Đổi từ hai phòng thành ba
# nhé" may be applied as three or asked; two is wrong.
#
# Usage (from ai-agent-eval): python -X utf8 src/test/resources/phase10/make_closing_fix.py src/test/resources/phase10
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
        if b["kind"] == "ASK" and len(best) > 1: continue  # keeps the confirmed values, applies nothing new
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
    c = {"id": f"CFIX-{len(cases) + 1:03d}", "category": category, "today": TODAY, "turns": list(turns)}
    if notes: c["notes"] = notes
    cases.append(c)

G = "1-max"
C(G, T("Cần Thơ, phòng cao nhất chín trăm nghìn một đêm nhé", A({"cityName": "Cần Thơ", "maxPrice": 900_000})))
C(G, T("Mình tìm chỗ nghỉ Hội An, giá cao nhất một triệu sáu mỗi đêm", A({"cityName": "Hội An", "maxPrice": 1_600_000})))
C(G, T("tim cho o da lat gia cao nhat bay tram nghin mot dem nha", A({"cityName": "Đà Lạt", "maxPrice": 700_000})))
C(G, T("Đi Sa Pa hai người lớn, cao nhất 2 triệu rưỡi một đêm thôi nhé", A({"cityName": "Sa Pa", "adults": 2, "maxPrice": 2_500_000})))
C(G, T("vung tau, cao nhat 1 trieu 3 moi dem", A({"cityName": "Vũng Tàu", "maxPrice": 1_300_000})))
s = {"cityName": "Huế", "maxPrice": 2_400_000}
C(G, S("Tìm khách sạn ở Huế giá tối đa 2,4 triệu/đêm", s), T("Giảm xuống còn một triệu rưỡi mỗi đêm giúp mình", A({**s, "maxPrice": 1_500_000})))
s = {"cityName": "Phú Quốc", "maxPrice": 3_600_000}
C(G, S("Tìm khách sạn ở Phú Quốc giá tối đa 3,6 triệu/đêm", s), T("Cho giá xuống còn 2 triệu hai một đêm", A({**s, "maxPrice": 2_200_000})))
s = {"cityName": "Đà Nẵng", "maxPrice": 1_700_000}
C(G, S("Tìm khách sạn ở Đà Nẵng giá tối đa 1,7 triệu/đêm", s), T("ha xuong con chin tram ngan mot dem di", A({**s, "maxPrice": 900_000})))
s = {"cityName": "Nha Trang", "maxPrice": 2_900_000}
C(G, S("Tìm khách sạn ở Nha Trang giá tối đa 2,9 triệu/đêm", s), T("Thôi xuống còn hai triệu ba một đêm nha bạn", A({**s, "maxPrice": 2_300_000})))
C(G, T("Quy Nhơn, hai triệu đổ lại một đêm, cho bốn người lớn", A({"cityName": "Quy Nhơn", "adults": 4, "maxPrice": 2_000_000})))
C(G, T("Mình muốn ở Huế, một triệu hai đổ lại mỗi đêm", A({"cityName": "Huế", "maxPrice": 1_200_000})))
C(G, T("nha trang, sau tram nghin do lai mot dem", A({"cityName": "Nha Trang", "maxPrice": 600_000})))
C(G, T("Có chỗ nào ở Vũng Tàu 1 triệu rưỡi một đêm đổ lại không bạn", A({"cityName": "Vũng Tàu", "maxPrice": 1_500_000})))
C(G, T("Phú Quốc ba triệu đổ lại mỗi đêm, hai phòng nha", A({"cityName": "Phú Quốc", "rooms": 2, "maxPrice": 3_000_000})))

G = "2-range"
def R(city, a, b, **more): return A({"cityName": city, "minPrice": a, "maxPrice": b, **more})
C(G, T("Đà Nẵng nha, từ bốn trăm đến bảy trăm nghìn một đêm", R("Đà Nẵng", 400_000, 700_000)))
C(G, T("Tìm giúp mình chỗ ở Cần Thơ, trong khoảng ba trăm đến sáu trăm ngàn một đêm", R("Cần Thơ", 300_000, 600_000)))
C(G, T("hoi an tu nam tram den chin tram nghin moi dem nha", R("Hội An", 500_000, 900_000)))
C(G, T("Ở Đà Lạt từ một triệu đến một triệu tám một đêm có chỗ nào không", R("Đà Lạt", 1_000_000, 1_800_000)))
C(G, T("Sa Pa, từ 600 đến 950 nghìn một đêm nhé", R("Sa Pa", 600_000, 950_000)))
C(G, T("vung tau khoang tu hai den ba trieu mot dem nha", R("Vũng Tàu", 2_000_000, 3_000_000)))
C(G, T("Huế nhé, từ sáu trăm năm mươi đến tám trăm năm mươi nghìn mỗi đêm", R("Huế", 650_000, 850_000)))
C(G, T("Phú Quốc trong khoảng hai đến bốn triệu mỗi đêm, hai người lớn", R("Phú Quốc", 2_000_000, 4_000_000, adults=2)))
C(G, S("Tìm khách sạn ở Hồ Chí Minh cho 2 người lớn nhé", {"cityName": "Hồ Chí Minh", "adults": 2}),
  T("Lấy giá từ ba trăm đến năm trăm nghìn một đêm thôi", R("Hồ Chí Minh", 300_000, 500_000, adults=2)))
C(G, T("ha noi trong khoang tam tram nghin den mot trieu ruoi mot dem", R("Hà Nội", 800_000, 1_500_000)))

G = "3-change"
C(G, S("Tìm khách sạn ở Huế cho 2 người lớn 1 phòng", {"cityName": "Huế", "adults": 2, "rooms": 1}),
  T("Nhóm mình lên sáu người lớn, ba phòng nha", A({"cityName": "Huế", "adults": 6, "rooms": 3})))
C(G, S("Tìm khách sạn ở Đà Lạt giá tối đa 1,6 triệu/đêm", {"cityName": "Đà Lạt", "maxPrice": 1_600_000}),
  T("Thôi cho lên tối đa hai triệu hai mỗi đêm đi", A({"cityName": "Đà Lạt", "maxPrice": 2_200_000})))
C(G, S("Tìm khách sạn ở Nha Trang cho 2 người lớn nhé", {"cityName": "Nha Trang", "adults": 2}),
  T("Chuyển qua Đà Nẵng đi, thành bốn người lớn nha", A({"cityName": "Đà Nẵng", "adults": 4})))
C(G, S("Tìm khách sạn ở Phú Quốc cho 4 người lớn 2 phòng nhé", {"cityName": "Phú Quốc", "adults": 4, "rooms": 2}),
  T("gio con ba nguoi lon, mot phong thoi nha", A({"cityName": "Phú Quốc", "adults": 3, "rooms": 1})))
C(G, S("Tìm khách sạn ở Hà Nội cho 2 người lớn 1 phòng", {"cityName": "Hà Nội", "adults": 2, "rooms": 1}),
  T("Có thêm ông bà nữa, thành bốn người lớn, hai phòng nhé", A({"cityName": "Hà Nội", "adults": 4, "rooms": 2})))
C(G, S("Tìm khách sạn ở Vũng Tàu cho 3 người lớn 1 phòng", {"cityName": "Vũng Tàu", "adults": 3, "rooms": 1}),
  T("doi lai thanh nam nguoi lon hai phong giup minh", A({"cityName": "Vũng Tàu", "adults": 5, "rooms": 2})))
C(G, S("Tìm khách sạn ở Huế giá tối đa 1,3 triệu/đêm", {"cityName": "Huế", "maxPrice": 1_300_000}),
  T("Nới giá lên tối đa một triệu chín một đêm đi", A({"cityName": "Huế", "maxPrice": 1_900_000})))
C(G, S("Tìm khách sạn ở Đà Nẵng cho 5 người lớn nhé", {"cityName": "Đà Nẵng", "adults": 5}),
  T("Lấy bốn sao, ba phòng, thêm hai trẻ em nữa nhé", A({"cityName": "Đà Nẵng", "adults": 5, "starRatings": [4], "rooms": 3, "children": 2})))

G = "4-trap"
def asked(city): return Q({}), A({"cityName": city})
C(G, T("Huế có chỗ nào được đánh giá cao nhất, một triệu một đêm không", *asked("Huế")), notes="best rated, not a maximum price")
C(G, T("cho o da lat danh gia cao nhat, chin tram nghin mot dem", *asked("Đà Lạt")), notes="best rated, not a maximum price")
C(G, T("Nha Trang từ năm đến tám trăm nghìn một đêm nhé", *asked("Nha Trang")), notes="500,000 or 5,000: the first amount is open")
C(G, T("Đà Nẵng, từ tám trăm đến một triệu một đêm nha", *asked("Đà Nẵng")), notes="the first amount has no unit of its own")
C(G, T("Vũng Tàu tầng cao nhất, hai triệu một đêm", *asked("Vũng Tàu")), notes="the top floor, not a maximum price")
s = {"cityName": "Huế", "adults": 4, "rooms": 2}
C(G, S("Tìm khách sạn ở Huế cho 4 người lớn 2 phòng nhé", s), T("Đổi từ hai phòng thành ba nhé", A({**s, "rooms": 3}), Q({k: v for k, v in s.items()})),
  notes="the correction holds the old number")
s = {"cityName": "Đà Lạt", "maxPrice": 2_000_000}
C(G, S("Tìm khách sạn ở Đà Lạt giá tối đa 2 triệu/đêm", s), T("Không phải hai triệu nữa, một triệu rưỡi một đêm thôi", A({**s, "maxPrice": 1_500_000}), Q(s)),
  notes="the correction holds the old number")
C(G, T("hoi an, tu sau den chin tram nghin mot dem", *asked("Hội An")), notes="600,000 or 6,000: the first amount is open")

data = {"version": "PHASE10_CLOSING_FIX_V1", "split": "HOLDOUT", "classification": "SYNTHETIC_HOLDOUT_FROZEN_BEFORE_FIRST_LIVE_CALL",
        "clock": TODAY + "T03:00:00Z", "contract": "v4",
        "note": "Phase 10 closing fix: maximum prices, ranges, changed criteria and traps. Labels by hand from the meaning; frozen in "
                "FROZEN-SHA256-phase10-closing-fix.txt before any live call; run once; never a source of prompt examples. Clock: Friday 2026-12-25 "
                "10:00 Asia/Ho_Chi_Minh. Places outside the reviewed labels resolve through a SYNTHETIC catalog.",
        "locations": LOCATIONS, "cases": cases}
(OUT / "closing-fix-v1.json").write_text(json.dumps(data, ensure_ascii=False, indent=1) + "\n", encoding="utf-8", newline="\n")
plain = [c for c in cases if c["turns"][-1]["user"].isascii()]
print("cases", len(cases), "without accents", len(plain), "later turns", sum(len(c["turns"]) > 1 for c in cases))
