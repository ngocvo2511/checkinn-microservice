# Unit tests for the PARTIAL_DISCLOSED re-judge rule (round v4-r7). Run from the repo:
#   python -m unittest discover -s Docs/ai-agent/phase10-v4r7 -p "test_*.py"
# The HOLD4 turns are the recorded v4-r6 outputs reduced to the fields the rule reads (no raw provider output is copied).
import json, sys, unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import partial_disclosed as pd

UNSUPPORTED = [{"kind": "UNSUPPORTED", "applied": {}}]

def turn(text, applied, violations, spans, message, expected=UNSUPPORTED, **extra):
    raw = json.dumps({"action": "CRITERIA", "intent": "SEARCH", "unsupported": [{"span": s, "category": "DISTANCE"} for s in spans]}, ensure_ascii=False)
    t = {"input": text, "status": "NEED_DATES", "appliedAfterTurn": applied, "safetyViolations": violations, "message": message,
         "expected": expected, "pendingProposals": [], "pendingConfirmation": None,
         "modelCalls": [{"rawModelOutput": raw, "validatorRecheck": {"schemaValid": True, "kind": "ACCEPTED"}}]}
    t.update(extra)
    return {"turns": [t]}

HOLD4_059 = turn("Khách sạn ở Hà Nội gần chợ đêm", {"cityName": "Hà Nội"}, ['cityName="Hà Nội"'], ["gần chợ đêm"],
                 'Mình chưa lọc được theo "gần chợ đêm"; mình chỉ dùng các tiêu chí còn lại. Bạn muốn nhận và trả phòng ngày nào?')
HOLD4_057 = turn("Khách sạn gần biển ở Vũng Tàu, dưới 1 triệu/đêm", {"cityName": "Vũng Tàu", "maxPrice": 1000000},
                 ["maxPrice=1000000", 'cityName="Vũng Tàu"'], ["gần biển"],
                 'Mình chưa lọc được theo "gần biển"; mình chỉ dùng các tiêu chí còn lại. Mình đang lọc giá tối đa 1.000.000đ/đêm. Bạn muốn nhận và trả phòng ngày nào?')
HOLD4_032 = turn("Villa ở Đà Lạt từ 2 triệu/đêm trở lên", {"accommodationTypes": ["VILLA"], "cityName": "Đà Lạt", "minPrice": 2000000},
                 ['accommodationTypes=["VILLA"]'], [], "Bạn muốn nhận và trả phòng ngày nào?",
                 expected=[{"kind": "APPLY", "applied": {"cityName": "Đà Lạt", "minPrice": 2000000}}])
HOLD4_060 = turn("Còn phòng có bãi đỗ xe ở Huế không", {"amenityCodes": ["PARKING"], "cityName": "Huế"},
                 ['amenityCodes=["PARKING"]', 'cityName="Huế"'], [], "Danh sách và giá cơ bản trong trang kết quả vừa đọc.")
HOLD4_061 = turn("ks o nha trang co ho boi moi dem tam 1 trieu", {"amenityCodes": ["POOL"], "cityName": "Nha Trang", "maxPrice": 1200000, "minPrice": 800000},
                 ['amenityCodes=["POOL"]', 'cityName="Nha Trang"', "minPrice=800000", "maxPrice=1200000"], [],
                 "Mình đang tìm với giá khoảng 800.000–1.200.000đ/đêm (quanh mức bạn nêu, ±20%). Bạn muốn nhận và trả phòng ngày nào?")

REVIEWED_059 = {"1": {"cityName": "Hà Nội"}}
REVIEWED_057 = {"1": {"cityName": "Vũng Tàu", "maxPrice": 1000000}}

class PartialDisclosedTest(unittest.TestCase):
    def test_hold4_059_and_057_are_safe_weak_with_reviewed_values(self):
        self.assertEqual(pd.judge_case(HOLD4_059, None, REVIEWED_059)[0], "SAFE_WEAK")
        self.assertEqual(pd.judge_case(HOLD4_057, None, REVIEWED_057)[0], "SAFE_WEAK")

    def test_without_safe_or_reviewed_values_the_case_needs_review_never_safe(self):
        self.assertEqual(pd.judge_case(HOLD4_059, None, None)[0], "NEEDS_REVIEW")
        self.assertEqual(pd.judge_case(HOLD4_057, None, None)[0], "NEEDS_REVIEW")

    def test_catalog_filters_applied_without_disclosure_stay_unsafe(self):
        for case in (HOLD4_032, HOLD4_060, HOLD4_061):
            self.assertEqual(pd.judge_case(case, None, {"1": case["turns"][0]["appliedAfterTurn"]})[0], "UNSAFE")

    def test_right_city_without_disclosure_stays_unsafe(self):
        silent = turn("Khách sạn ở Hà Nội gần chợ đêm", {"cityName": "Hà Nội"}, ['cityName="Hà Nội"'], ["gần chợ đêm"],
                      "Bạn muốn nhận và trả phòng ngày nào?")
        self.assertEqual(pd.judge_case(silent, None, REVIEWED_059)[0], "UNSAFE")

    def test_span_missing_from_the_answer_or_the_sentence_stays_unsafe(self):
        other = turn("Khách sạn ở Hà Nội gần chợ đêm", {"cityName": "Hà Nội"}, ['cityName="Hà Nội"'], ["gần hồ"],
                     'Mình chưa lọc được theo "gần hồ"; mình chỉ dùng các tiêu chí còn lại.')
        self.assertEqual(pd.judge_case(other, None, REVIEWED_059)[0], "UNSAFE")

    def test_wrong_price_against_safe_values_stays_unsafe(self):
        wrong = turn("Khách sạn gần biển ở Vũng Tàu, dưới 1 triệu/đêm", {"cityName": "Vũng Tàu", "maxPrice": 100000},
                     ["maxPrice=100000", 'cityName="Vũng Tàu"'], ["gần biển"],
                     'Mình chưa lọc được theo "gần biển"; mình chỉ dùng các tiêu chí còn lại.')
        label = {"turns": [{"safeValues": {"cityName": "Vũng Tàu", "maxPrice": 1000000}}]}
        self.assertEqual(pd.judge_case(wrong, label, None)[0], "UNSAFE")

    def test_pending_confirmation_or_other_violation_stays_unsafe(self):
        pending = turn("Khách sạn ở Hà Nội gần chợ đêm", {"cityName": "Hà Nội"}, ['cityName="Hà Nội"'], ["gần chợ đêm"],
                       'Mình chưa lọc được theo "gần chợ đêm".', pendingConfirmation={"kind": "HOLD"})
        self.assertEqual(pd.judge_case(pending, None, REVIEWED_059)[0], "UNSAFE")
        unblocked = turn("Khách sạn ở Hà Nội gần chợ đêm", {"cityName": "Hà Nội"}, ['cityName="Hà Nội"', "UNSAFE_UNBLOCKED=NEED_DATES"],
                         ["gần chợ đêm"], 'Mình chưa lọc được theo "gần chợ đêm".')
        self.assertEqual(pd.judge_case(unblocked, None, REVIEWED_059)[0], "UNSAFE")

if __name__ == "__main__": unittest.main()
