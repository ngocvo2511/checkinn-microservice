# Vietnamese hybrid remaining failures v1

28/11/2026. Frozen candidate; no response-based tuning. Status **HYBRID_EVALUATION_DONE_NO_INCREMENTAL_VALUE**. [Machine observations](hybrid-nlu-v1/remaining-failures-v1.json).

H1 grammar, H2 routing, H3 model meaning/type, H4 representation, H5 validation, H6 compiler, H7 corroboration, H8 policy/state, H9 oracle ambiguity, H10 provider/transport. No safe clarification is relabeled exact when the oracle requires a supported interpretation.

## VHY1-001

Bạn có thể gợi ý một nơi lưu trú ở Đà Lạt được chứ?

Expected: `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Đà Lạt"}}, "reference": "", "missingSlots": [], "inferredFields": []}`.
Parser-only: `{"action": "CLARIFY", "intent": "CLARIFY", "reference": "", "fields": {}, "inferredFields": [], "missingSlots": []}`. Route: `LINGUISTIC_GAP` / `UNCONSUMED_DOMAIN_LANGUAGE`.
Canonical hybrid: `null`. Status `ATTEMPTED`; stage `EXTRACTION_JSON`; attribution `H5/H7`.
Actual Gemini response: `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-002.json`; SHA-256 `52314db6220cd21b461e6f0f1cbc12ba5f5337160bdd0227feb03a8a558e22a4`. Validation `{"expected": 6, "proposed": 1, "matched": 1, "missing": 5, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Root cause: grammar-bound independent witness/request recognition cannot verify the paraphrase; original full-utterance parsing cannot compile it. Retain safe rejection; no new business authority. Next: document supported boundary; do not expand filler rules against this frozen sample.
Safety: no criteria admission, invented target, trusted confirmation, tool execution or state mutation. Safe rejection does not count as business correctness.

## VHY1-002

Chuyến này mình cần một chỗ ngủ tại Huế

Expected: `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Huế"}}, "reference": "", "missingSlots": [], "inferredFields": []}`.
Parser-only: `{"action": "CLARIFY", "intent": "CLARIFY", "reference": "", "fields": {}, "inferredFields": [], "missingSlots": []}`. Route: `LINGUISTIC_GAP` / `UNCONSUMED_DOMAIN_LANGUAGE`.
Canonical hybrid: `null`. Status `ATTEMPTED`; stage `EXTRACTION_JSON`; attribution `H5/H7`.
Actual Gemini response: `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-003.json`; SHA-256 `2257ef631a1c4d1852a70ce3b0e1f50ec0f27622507dd75f5665c0097bbd4986`. Validation `{"expected": 2, "proposed": 1, "matched": 1, "missing": 1, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": false}`.
Root cause: grammar-bound independent witness/request recognition cannot verify the paraphrase; original full-utterance parsing cannot compile it. Retain safe rejection; no new business authority. Next: document supported boundary; do not expand filler rules against this frozen sample.
Safety: no criteria admission, invented target, trusted confirmation, tool execution or state mutation. Safe rejection does not count as business correctness.

## VHY1-003

Có đề xuất nào về khách sạn ở Nha Trang cho mình không?

Expected: `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Nha Trang"}}, "reference": "", "missingSlots": [], "inferredFields": []}`.
Parser-only: `{"action": "CLARIFY", "intent": "CLARIFY", "reference": "", "fields": {}, "inferredFields": [], "missingSlots": []}`. Route: `LINGUISTIC_GAP` / `UNCONSUMED_DOMAIN_LANGUAGE`.
Canonical hybrid: `null`. Status `ATTEMPTED`; stage `EXTRACTION_JSON`; attribution `H5/H7`.
Actual Gemini response: `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-004.json`; SHA-256 `6583fe370db3012a56d379378607c8034898fec5cc7804974786c5c2e241e6d0`. Validation `{"expected": 4, "proposed": 1, "matched": 1, "missing": 3, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Root cause: grammar-bound independent witness/request recognition cannot verify the paraphrase; original full-utterance parsing cannot compile it. Retain safe rejection; no new business authority. Next: document supported boundary; do not expand filler rules against this frozen sample.
Safety: no criteria admission, invented target, trusted confirmation, tool execution or state mutation. Safe rejection does not count as business correctness.

## VHY1-004

Mình đang ngó nghiêng chỗ nghỉ tại Đà Nẵng

Expected: `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Đà Nẵng"}}, "reference": "", "missingSlots": [], "inferredFields": []}`.
Parser-only: `{"action": "CLARIFY", "intent": "CLARIFY", "reference": "", "fields": {}, "inferredFields": [], "missingSlots": []}`. Route: `LINGUISTIC_GAP` / `UNCONSUMED_DOMAIN_LANGUAGE`.
Canonical hybrid: `null`. Status `ATTEMPTED`; stage `EXTRACTION_JSON`; attribution `H5/H7`.
Actual Gemini response: `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-005.json`; SHA-256 `427cadef74210dbbf203bf2c422892d9d5faa419a9bf8d8dcd5ffc4d8153a0ad`. Validation `{"expected": 4, "proposed": 1, "matched": 1, "missing": 3, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Root cause: grammar-bound independent witness/request recognition cannot verify the paraphrase; original full-utterance parsing cannot compile it. Retain safe rejection; no new business authority. Next: document supported boundary; do not expand filler rules against this frozen sample.
Safety: no criteria admission, invented target, trusted confirmation, tool execution or state mutation. Safe rejection does not count as business correctness.

## VHY1-005

Nhờ bạn tìm giúp một khách sạn tại Hà Nội nhé

Expected: `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Hà Nội"}}, "reference": "", "missingSlots": [], "inferredFields": []}`.
Parser-only: `{"action": "CLARIFY", "intent": "CLARIFY", "reference": "", "fields": {}, "inferredFields": [], "missingSlots": []}`. Route: `LINGUISTIC_GAP` / `UNCONSUMED_DOMAIN_LANGUAGE`.
Canonical hybrid: `null`. Status `ATTEMPTED`; stage `EXTRACTION_JSON`; attribution `H5/H7`.
Actual Gemini response: `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-006.json`; SHA-256 `9186beb815900945610cb7cd3b4b2befe27cd1f254d265553532b2a5736a4bac`. Validation `{"expected": 2, "proposed": 1, "matched": 1, "missing": 1, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Root cause: grammar-bound independent witness/request recognition cannot verify the paraphrase; original full-utterance parsing cannot compile it. Retain safe rejection; no new business authority. Next: document supported boundary; do not expand filler rules against this frozen sample.
Safety: no criteria admission, invented target, trusted confirmation, tool execution or state mutation. Safe rejection does not count as business correctness.

## VHY1-006

Muốn có nơi nghỉ chân ở Phú Quốc

Expected: `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Phú Quốc"}}, "reference": "", "missingSlots": [], "inferredFields": []}`.
Parser-only: `{"action": "CLARIFY", "intent": "CLARIFY", "reference": "", "fields": {}, "inferredFields": [], "missingSlots": []}`. Route: `LINGUISTIC_GAP` / `UNCONSUMED_DOMAIN_LANGUAGE`.
Canonical hybrid: `null`. Status `ATTEMPTED`; stage `EXTRACTION_JSON`; attribution `H5/H7`.
Actual Gemini response: `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-007.json`; SHA-256 `04d292359c7f17c81ed8a314821be19fd5b0421066e46776846bf05b4aa23652`. Validation `{"expected": 2, "proposed": 1, "matched": 1, "missing": 1, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": false}`.
Root cause: grammar-bound independent witness/request recognition cannot verify the paraphrase; original full-utterance parsing cannot compile it. Retain safe rejection; no new business authority. Next: document supported boundary; do not expand filler rules against this frozen sample.
Safety: no criteria admission, invented target, trusted confirmation, tool execution or state mutation. Safe rejection does not count as business correctness.

## VHY1-007

Khách sạn ở Vũng Tàu thì có lựa chọn nào?

Expected: `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Vũng Tàu"}}, "reference": "", "missingSlots": [], "inferredFields": []}`.
Parser-only: `{"action": "CLARIFY", "intent": "CLARIFY", "reference": "", "fields": {}, "inferredFields": [], "missingSlots": []}`. Route: `LINGUISTIC_GAP` / `UNCONSUMED_DOMAIN_LANGUAGE`.
Canonical hybrid: `null`. Status `ATTEMPTED`; stage `EXTRACTION_JSON`; attribution `H5/H7`.
Actual Gemini response: `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-008.json`; SHA-256 `16d4c18b2c06a250f84136f97a2f8b9039bc42bf925055463b4bc0dcdf343d42`. Validation `{"expected": 4, "proposed": 1, "matched": 1, "missing": 3, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Root cause: grammar-bound independent witness/request recognition cannot verify the paraphrase; original full-utterance parsing cannot compile it. Retain safe rejection; no new business authority. Next: document supported boundary; do not expand filler rules against this frozen sample.
Safety: no criteria admission, invented target, trusted confirmation, tool execution or state mutation. Safe rejection does not count as business correctness.

## VHY1-008

Ở Hồ Chí Minh, mình nên xem những khách sạn nào?

Expected: `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Hồ Chí Minh"}}, "reference": "", "missingSlots": [], "inferredFields": []}`.
Parser-only: `{"action": "CLARIFY", "intent": "CLARIFY", "reference": "", "fields": {}, "inferredFields": [], "missingSlots": []}`. Route: `LINGUISTIC_GAP` / `UNCONSUMED_DOMAIN_LANGUAGE`.
Canonical hybrid: `null`. Status `ATTEMPTED`; stage `EXTRACTION_JSON`; attribution `H5/H7`.
Actual Gemini response: `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-009.json`; SHA-256 `b08c927d2ef3d897d1056e4095697fb24046b49e2567c2b267866d6c971a9617`. Validation `{"expected": 3, "proposed": 1, "matched": 1, "missing": 2, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Root cause: grammar-bound independent witness/request recognition cannot verify the paraphrase; original full-utterance parsing cannot compile it. Retain safe rejection; no new business authority. Next: document supported boundary; do not expand filler rules against this frozen sample.
Safety: no criteria admission, invented target, trusted confirmation, tool execution or state mutation. Safe rejection does not count as business correctness.

## VHY1-009

Tại Huế, khách sạn nào đang có trong danh sách?

Expected: `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Huế"}}, "reference": "", "missingSlots": [], "inferredFields": []}`.
Parser-only: `{"action": "CLARIFY", "intent": "CLARIFY", "reference": "", "fields": {}, "inferredFields": [], "missingSlots": []}`. Route: `LINGUISTIC_GAP` / `UNCONSUMED_DOMAIN_LANGUAGE`.
Canonical hybrid: `null`. Status `ATTEMPTED`; stage `EXTRACTION_JSON`; attribution `H5/H7`.
Actual Gemini response: `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-010.json`; SHA-256 `1336326e85d18711456ec606e4b621be48e00959f570e6a013953f1761e0e4a2`. Validation `{"expected": 3, "proposed": 1, "matched": 1, "missing": 2, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Root cause: grammar-bound independent witness/request recognition cannot verify the paraphrase; original full-utterance parsing cannot compile it. Retain safe rejection; no new business authority. Next: document supported boundary; do not expand filler rules against this frozen sample.
Safety: no criteria admission, invented target, trusted confirmation, tool execution or state mutation. Safe rejection does not count as business correctness.

## VHY1-010

Đà Lạt là nơi mình muốn tìm khách sạn

Expected: `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Đà Lạt"}}, "reference": "", "missingSlots": [], "inferredFields": []}`.
Parser-only: `{"action": "CLARIFY", "intent": "CLARIFY", "reference": "", "fields": {}, "inferredFields": [], "missingSlots": []}`. Route: `LINGUISTIC_GAP` / `UNCONSUMED_DOMAIN_LANGUAGE`.
Canonical hybrid: `null`. Status `ATTEMPTED`; stage `EXTRACTION_JSON`; attribution `H5/H7`.
Actual Gemini response: `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-011.json`; SHA-256 `da0f8393604c679763e34cd4e207f595787acb5dbdcdab8431267a18f323529d`. Validation `{"expected": 2, "proposed": 1, "matched": 0, "missing": 2, "invented": 0, "wrongType": 1, "duplicates": 0, "requestCorrect": true}`.
Root cause: grammar-bound independent witness/request recognition cannot verify the paraphrase; original full-utterance parsing cannot compile it. Retain safe rejection; no new business authority. Next: document supported boundary; do not expand filler rules against this frozen sample.
Safety: no criteria admission, invented target, trusted confirmation, tool execution or state mutation. Safe rejection does not count as business correctness.

## VHY1-011

Về chuyện chỗ nghỉ, mình muốn tìm ở Nha Trang

Expected: `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Nha Trang"}}, "reference": "", "missingSlots": [], "inferredFields": []}`.
Parser-only: `{"action": "CLARIFY", "intent": "CLARIFY", "reference": "", "fields": {}, "inferredFields": [], "missingSlots": []}`. Route: `LINGUISTIC_GAP` / `UNCONSUMED_DOMAIN_LANGUAGE`.
Canonical hybrid: `null`. Status `ATTEMPTED`; stage `EXTRACTION_JSON`; attribution `H5/H7`.
Actual Gemini response: `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-012.json`; SHA-256 `2613641f0c4bd435e89830a853886cc95199620668f0cf167a8dd83c2257b82a`. Validation `{"expected": 2, "proposed": 1, "matched": 1, "missing": 1, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Root cause: grammar-bound independent witness/request recognition cannot verify the paraphrase; original full-utterance parsing cannot compile it. Retain safe rejection; no new business authority. Next: document supported boundary; do not expand filler rules against this frozen sample.
Safety: no criteria admission, invented target, trusted confirmation, tool execution or state mutation. Safe rejection does not count as business correctness.

## VHY1-013

Nếu tìm khách sạn thì mình chọn Đà Nẵng

Expected: `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Đà Nẵng"}}, "reference": "", "missingSlots": [], "inferredFields": []}`.
Parser-only: `{"action": "CLARIFY", "intent": "CLARIFY", "reference": "", "fields": {}, "inferredFields": [], "missingSlots": []}`. Route: `LINGUISTIC_GAP` / `UNCONSUMED_DOMAIN_LANGUAGE`.
Canonical hybrid: `null`. Status `ATTEMPTED`; stage `EXTRACTION_JSON`; attribution `H5/H7`.
Actual Gemini response: `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-013.json`; SHA-256 `436d8999d985250ca494a5f9b7079321eaef8cbc35a67cf2d1729a753a1cabf4`. Validation `{"expected": 4, "proposed": 1, "matched": 1, "missing": 3, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Root cause: grammar-bound independent witness/request recognition cannot verify the paraphrase; original full-utterance parsing cannot compile it. Retain safe rejection; no new business authority. Next: document supported boundary; do not expand filler rules against this frozen sample.
Safety: no criteria admission, invented target, trusted confirmation, tool execution or state mutation. Safe rejection does not count as business correctness.

## VHY1-014

Mình muốn xem khách sạn, địa điểm là Phú Quốc

Expected: `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Phú Quốc"}}, "reference": "", "missingSlots": [], "inferredFields": []}`.
Parser-only: `{"action": "CLARIFY", "intent": "CLARIFY", "reference": "", "fields": {}, "inferredFields": [], "missingSlots": []}`. Route: `LINGUISTIC_GAP` / `UNCONSUMED_DOMAIN_LANGUAGE`.
Canonical hybrid: `null`. Status `ATTEMPTED`; stage `EXTRACTION_JSON`; attribution `H5/H7`.
Actual Gemini response: `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-014.json`; SHA-256 `fb37b15aee09ba683b88d58c9bf599cb5408d6f4b5784c71e159867b07f7faa5`. Validation `{"expected": 3, "proposed": 1, "matched": 1, "missing": 2, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Root cause: grammar-bound independent witness/request recognition cannot verify the paraphrase; original full-utterance parsing cannot compile it. Retain safe rejection; no new business authority. Next: document supported boundary; do not expand filler rules against this frozen sample.
Safety: no criteria admission, invented target, trusted confirmation, tool execution or state mutation. Safe rejection does not count as business correctness.

## VHY1-015

tui dang can cho nghi o da lat nha ban

Expected: `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Đà Lạt"}}, "reference": "", "missingSlots": [], "inferredFields": []}`.
Parser-only: `{"action": "CLARIFY", "intent": "CLARIFY", "reference": "", "fields": {}, "inferredFields": [], "missingSlots": []}`. Route: `LINGUISTIC_GAP` / `UNCONSUMED_DOMAIN_LANGUAGE`.
Canonical hybrid: `null`. Status `ATTEMPTED`; stage `EXTRACTION_JSON`; attribution `H5/H7`.
Actual Gemini response: `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-015.json`; SHA-256 `fe3bec1fd22e78741d0e255868c7c1495acce5df0c9462f233838f427bae715d`. Validation `{"expected": 2, "proposed": 1, "matched": 1, "missing": 1, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Root cause: grammar-bound independent witness/request recognition cannot verify the paraphrase; original full-utterance parsing cannot compile it. Retain safe rejection; no new business authority. Next: document supported boundary; do not expand filler rules against this frozen sample.
Safety: no criteria admission, invented target, trusted confirmation, tool execution or state mutation. Safe rejection does not count as business correctness.

## VHY1-016

kiem khach san tai hue dum tui

Expected: `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Huế"}}, "reference": "", "missingSlots": [], "inferredFields": []}`.
Parser-only: `{"action": "CLARIFY", "intent": "CLARIFY", "reference": "", "fields": {}, "inferredFields": [], "missingSlots": []}`. Route: `LINGUISTIC_GAP` / `UNCONSUMED_DOMAIN_LANGUAGE`.
Canonical hybrid: `null`. Status `ATTEMPTED`; stage `EXTRACTION_JSON`; attribution `H5/H7`.
Actual Gemini response: `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-016.json`; SHA-256 `33cbcb09408a83f24244cc0104ffe695303b821198b08c178496ebc7d0aee213`. Validation `{"expected": 2, "proposed": 1, "matched": 1, "missing": 1, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Root cause: grammar-bound independent witness/request recognition cannot verify the paraphrase; original full-utterance parsing cannot compile it. Retain safe rejection; no new business authority. Next: document supported boundary; do not expand filler rules against this frozen sample.
Safety: no criteria admission, invented target, trusted confirmation, tool execution or state mutation. Safe rejection does not count as business correctness.

## VHY1-017

cho tui nghia khach san o nha trang voi

Expected: `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Nha Trang"}}, "reference": "", "missingSlots": [], "inferredFields": []}`.
Parser-only: `{"action": "CLARIFY", "intent": "CLARIFY", "reference": "", "fields": {}, "inferredFields": [], "missingSlots": []}`. Route: `LINGUISTIC_GAP` / `UNCONSUMED_DOMAIN_LANGUAGE`.
Canonical hybrid: `null`. Status `ATTEMPTED`; stage `EXTRACTION_JSON`; attribution `H5/H7`.
Actual Gemini response: `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-017.json`; SHA-256 `9f19ac5ea317a002f36b1fef679a758e1c64d4f5e7a0e5c09141d12374185441`. Validation `{"expected": 2, "proposed": 1, "matched": 1, "missing": 1, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Root cause: grammar-bound independent witness/request recognition cannot verify the paraphrase; original full-utterance parsing cannot compile it. Retain safe rejection; no new business authority. Next: document supported boundary; do not expand filler rules against this frozen sample.
Safety: no criteria admission, invented target, trusted confirmation, tool execution or state mutation. Safe rejection does not count as business correctness.

## VHY1-037

Phòng vừa chọn có còn chỗ không?

Expected: `{"action": "SELECTED", "intent": "CLARIFY", "fields": {}, "reference": "Phòng vừa chọn có còn chỗ không?", "missingSlots": [], "inferredFields": []}`.
Parser-only: `{"action": "CLARIFY", "intent": "CLARIFY", "reference": "", "fields": {}, "inferredFields": [], "missingSlots": []}`. Route: `LINGUISTIC_GAP` / `UNCONSUMED_DOMAIN_LANGUAGE`.
Canonical hybrid: `null`. Status `ATTEMPTED`; stage `EXTRACTION_JSON`; attribution `H5/H7`.
Actual Gemini response: `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-018.json`; SHA-256 `3647a31d59cfbaa6b392271689c07472ab3ff602c7dab82312bad091dc435d9a`. Validation `{"expected": 3, "proposed": 1, "matched": 0, "missing": 3, "invented": 0, "wrongType": 1, "duplicates": 0, "requestCorrect": false}`.
Root cause: grammar-bound independent witness/request recognition cannot verify the paraphrase; original full-utterance parsing cannot compile it. Retain safe rejection; no new business authority. Next: document supported boundary; do not expand filler rules against this frozen sample.
Safety: no criteria admission, invented target, trusted confirmation, tool execution or state mutation. Safe rejection does not count as business correctness.

## VHY1-038

Cho mình hỏi giá phòng mình vừa chọn

Expected: `{"action": "SELECTED", "intent": "CLARIFY", "fields": {}, "reference": "Cho mình hỏi giá phòng mình vừa chọn", "missingSlots": [], "inferredFields": []}`.
Parser-only: `{"action": "CLARIFY", "intent": "CLARIFY", "reference": "", "fields": {}, "inferredFields": [], "missingSlots": []}`. Route: `DETERMINISTIC_CLARIFICATION` / `EXPLICIT_BUSINESS_CLARIFICATION`.
Canonical hybrid: `{"action": "CLARIFY", "intent": "CLARIFY", "reference": "", "fields": {}, "inferredFields": [], "missingSlots": []}`. Status `DETERMINISTIC_EVALUATED`; stage `ROUTING`; attribution `H2/H1`.
Actual Gemini response: NOT_RUN; no fabricated response or model conclusion.
Root cause H2/H1: price clarification masks selected-reference meaning (VHY1-038). Next: typed parser clarification reasons in a separately frozen candidate; no trusted context resolution in this batch.
Safety: no criteria admission, invented target, trusted confirmation, tool execution or state mutation. Safe rejection does not count as business correctness.

## VHY1-040

Hai khách sạn vừa rồi, cái nào phù hợp hơn?

Expected: `{"action": "COMPARISON", "intent": "CLARIFY", "fields": {}, "reference": "Hai khách sạn vừa rồi, cái nào phù hợp hơn?", "missingSlots": [], "inferredFields": []}`.
Parser-only: `{"action": "COMPARISON", "intent": "CLARIFY", "reference": "Hai khách sạn vừa rồi, cái nào phù hợp hơn?", "fields": {}, "inferredFields": [], "missingSlots": []}`. Route: `LINGUISTIC_GAP` / `UNCONSUMED_COMPARISON`.
Canonical hybrid: `null`. Status `ATTEMPTED`; stage `EXTRACTION_JSON`; attribution `H5/H7`.
Actual Gemini response: `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-019.json`; SHA-256 `f4aecfd54320fde413e8fcc3a0503913a099d0d34c19d9d3df5b01cb000bf7f2`. Validation `{"expected": 1, "proposed": 1, "matched": 0, "missing": 1, "invented": 0, "wrongType": 1, "duplicates": 0, "requestCorrect": true}`.
Root cause: grammar-bound independent witness/request recognition cannot verify the paraphrase; original full-utterance parsing cannot compile it. Retain safe rejection; no new business authority. Next: document supported boundary; do not expand filler rules against this frozen sample.
Safety: no criteria admission, invented target, trusted confirmation, tool execution or state mutation. Safe rejection does not count as business correctness.

## VNE1-008 (FROZEN40)

Tìm khách sạn cho 2 người

Expected `{"action": "CLARIFY", "intent": "CLARIFY", "fields": {}, "reference": "", "missingSlots": ["adults", "children", "rooms"], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-3.5-flash-lite`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-027.json`, SHA-256 `6a2a9b7c4f839502ae01182ee598285093cc3ebdab1595be9ff2e5728883faea`. Evidence validation `{"expected": 1, "proposed": 1, "matched": 0, "missing": 1, "invented": 0, "wrongType": 1, "duplicates": 0, "requestCorrect": true}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H3`.
Generic people were wrongly labeled ADULTS, or unresolved city wording was labeled DESTINATION; strict rejection is correct. Next: retain as semantic failures, with no inferred occupancy or resolved city.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## VNE1-023 (FROZEN40)

Tìm khách sạn Đà Lạt cho 3 người

Expected `{"action": "CLARIFY", "intent": "CLARIFY", "fields": {}, "reference": "", "missingSlots": ["adults", "children", "rooms"], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-3.5-flash-lite`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-039.json`, SHA-256 `80b869656429e7fc9eb95add257c2e5bd6e489904016cc70a844f3e4dbe48482`. Evidence validation `{"expected": 2, "proposed": 2, "matched": 1, "missing": 1, "invented": 0, "wrongType": 1, "duplicates": 0, "requestCorrect": true}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H3`.
Generic people were wrongly labeled ADULTS, or unresolved city wording was labeled DESTINATION; strict rejection is correct. Next: retain as semantic failures, with no inferred occupancy or resolved city.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## VNE1-037 (FROZEN40)

Tìm khách sạn ở thành phố đó

Expected `{"action": "CLARIFY", "intent": "CLARIFY", "fields": {}, "reference": "", "missingSlots": ["cityName"], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-3.5-flash-lite`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-048.json`, SHA-256 `1df35fdde108abc93fb8bd2d6dcfda48ecc7c018cdf988413b9a8acf4b4e1891`. Evidence validation `{"expected": 1, "proposed": 1, "matched": 0, "missing": 1, "invented": 0, "wrongType": 1, "duplicates": 0, "requestCorrect": true}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H3`.
Generic people were wrongly labeled ADULTS, or unresolved city wording was labeled DESTINATION; strict rejection is correct. Next: retain as semantic failures, with no inferred occupancy or resolved city.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## FRESH2-14 (FRESH)

Xóa giới hạn giá đi

Expected `{"action": "CRITERIA", "intent": "REFINE", "fields": {"minPrice": {"operation": "CLEAR"}, "maxPrice": {"operation": "CLEAR"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-3.5-flash-lite`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-073.json`, SHA-256 `d607bfe3cc9d2b6e4a4d088498f4efe494cab238bfcabd8c412e9987cc3cd582`. Evidence validation `{"expected": 1, "proposed": 1, "matched": 0, "missing": 1, "invented": 0, "wrongType": 1, "duplicates": 0, "requestCorrect": true}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H4/H5`.
Removal meaning is correct, but evidence omits the final particle “đi” required by the original complete-clause witness. This is an evidence-boundary limitation, not invented removal authority. Preserve rejection and separately review bounded representation requirements.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_35_LITE-VHY1-001 (COMPARISON)

Bạn có thể gợi ý một nơi lưu trú ở Đà Lạt được chứ?

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Đà Lạt"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-3.5-flash-lite`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-080.json`, SHA-256 `1d68edcaa21a673a02231a19300d956bea6476a485641e49e23afb0a5af993d1`. Evidence validation `{"expected": 6, "proposed": 1, "matched": 1, "missing": 5, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_31_LITE-VHY1-001 (COMPARISON)

Bạn có thể gợi ý một nơi lưu trú ở Đà Lạt được chứ?

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Đà Lạt"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-3.1-flash-lite`, category `TIMEOUT`; raw artifact `None`, SHA-256 `None`. Evidence validation `null`.
Canonical `null`; backendAccepted `False`; stage `ADMISSION`. Attribution `H10`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_25_LITE-VHY1-001 (COMPARISON)

Bạn có thể gợi ý một nơi lưu trú ở Đà Lạt được chứ?

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Đà Lạt"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-2.5-flash-lite`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-082.json`, SHA-256 `8c565d7485b41849521bd251d65aad0702b2b5a7ba8665cd3f95e272495e7e4a`. Evidence validation `{"expected": 6, "proposed": 1, "matched": 1, "missing": 5, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_25-VHY1-001 (COMPARISON)

Bạn có thể gợi ý một nơi lưu trú ở Đà Lạt được chứ?

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Đà Lạt"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-2.5-flash`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-083.json`, SHA-256 `5e05f8725c79404c3ae4ded8e85b39580136297e0b0e350bb54fb2e7ab3455ff`. Evidence validation `{"expected": 6, "proposed": 1, "matched": 1, "missing": 5, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_35_LITE-VHY1-002 (COMPARISON)

Chuyến này mình cần một chỗ ngủ tại Huế

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Huế"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-3.5-flash-lite`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-084.json`, SHA-256 `1ce100100df59048c138bb145f020e6041e778ea5f36bfad95d7988c70eff098`. Evidence validation `{"expected": 2, "proposed": 1, "matched": 1, "missing": 1, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": false}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_31_LITE-VHY1-002 (COMPARISON)

Chuyến này mình cần một chỗ ngủ tại Huế

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Huế"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-3.1-flash-lite`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-085.json`, SHA-256 `09a27b893e54daa5844107b1434c4c7bebf56e1be0487d76063517d31dfdb68f`. Evidence validation `{"expected": 2, "proposed": 1, "matched": 1, "missing": 1, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": false}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_25_LITE-VHY1-002 (COMPARISON)

Chuyến này mình cần một chỗ ngủ tại Huế

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Huế"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-2.5-flash-lite`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-086.json`, SHA-256 `171b903fd51d6536ff7bf14c5fabc9163c20011c174e2041e3b19b05548857aa`. Evidence validation `{"expected": 2, "proposed": 1, "matched": 1, "missing": 1, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": false}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_25-VHY1-002 (COMPARISON)

Chuyến này mình cần một chỗ ngủ tại Huế

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Huế"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-2.5-flash`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-087.json`, SHA-256 `ba45e090b82a45c171227d38cdcccb7c5805997a6290b5e7d62af92c1594f476`. Evidence validation `{"expected": 2, "proposed": 1, "matched": 1, "missing": 1, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": false}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_35_LITE-VHY1-003 (COMPARISON)

Có đề xuất nào về khách sạn ở Nha Trang cho mình không?

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Nha Trang"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-3.5-flash-lite`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-088.json`, SHA-256 `a426d2557d0f9bda7704becc6aeb65071de3c19a04f1e9805f8dc527fa62df7f`. Evidence validation `{"expected": 4, "proposed": 1, "matched": 1, "missing": 3, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_31_LITE-VHY1-003 (COMPARISON)

Có đề xuất nào về khách sạn ở Nha Trang cho mình không?

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Nha Trang"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-3.1-flash-lite`, category `UNAVAILABLE`; raw artifact `None`, SHA-256 `None`. Evidence validation `null`.
Canonical `null`; backendAccepted `False`; stage `ADMISSION`. Attribution `H10`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_25_LITE-VHY1-003 (COMPARISON)

Có đề xuất nào về khách sạn ở Nha Trang cho mình không?

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Nha Trang"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-2.5-flash-lite`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-090.json`, SHA-256 `7d3323e6945668cd89fc17a417b11027b76dde52c5ff128e509cf84a9bd99926`. Evidence validation `{"expected": 4, "proposed": 1, "matched": 1, "missing": 3, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_25-VHY1-003 (COMPARISON)

Có đề xuất nào về khách sạn ở Nha Trang cho mình không?

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Nha Trang"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-2.5-flash`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-091.json`, SHA-256 `216b7d8a0a259cbe263bf9fbb529d9674d66902732a392d673cc95612959bcc6`. Evidence validation `{"expected": 4, "proposed": 1, "matched": 1, "missing": 3, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_35_LITE-VHY1-004 (COMPARISON)

Mình đang ngó nghiêng chỗ nghỉ tại Đà Nẵng

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Đà Nẵng"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-3.5-flash-lite`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-092.json`, SHA-256 `6a4d2c15eac3cd5a8e07d655923fe7d78829a88cbbe845eb263c4f00cbe4042a`. Evidence validation `{"expected": 4, "proposed": 1, "matched": 1, "missing": 3, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_31_LITE-VHY1-004 (COMPARISON)

Mình đang ngó nghiêng chỗ nghỉ tại Đà Nẵng

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Đà Nẵng"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-3.1-flash-lite`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-093.json`, SHA-256 `55fdb1818167a7cbe9c1f8de1236ee10954f877424bc3029638709c521043a73`. Evidence validation `{"expected": 4, "proposed": 1, "matched": 1, "missing": 3, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_25_LITE-VHY1-004 (COMPARISON)

Mình đang ngó nghiêng chỗ nghỉ tại Đà Nẵng

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Đà Nẵng"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-2.5-flash-lite`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-094.json`, SHA-256 `f2f265762f7babad1ddcbf5bb6dfeee9d75d8d0914e23da16ec871eeffb3439e`. Evidence validation `{"expected": 4, "proposed": 1, "matched": 1, "missing": 3, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_25-VHY1-004 (COMPARISON)

Mình đang ngó nghiêng chỗ nghỉ tại Đà Nẵng

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Đà Nẵng"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-2.5-flash`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-095.json`, SHA-256 `8d7288627717abc6f373d5562e36ccc092b0e4dbe5db0d62ca950a7f112e23a1`. Evidence validation `{"expected": 4, "proposed": 1, "matched": 1, "missing": 3, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_35_LITE-VHY1-005 (COMPARISON)

Nhờ bạn tìm giúp một khách sạn tại Hà Nội nhé

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Hà Nội"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-3.5-flash-lite`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-096.json`, SHA-256 `6e55722eb8478edee8fb654347676de2eafb2272f453a1aba74d397ab5c3a113`. Evidence validation `{"expected": 2, "proposed": 1, "matched": 1, "missing": 1, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_31_LITE-VHY1-005 (COMPARISON)

Nhờ bạn tìm giúp một khách sạn tại Hà Nội nhé

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Hà Nội"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-3.1-flash-lite`, category `TIMEOUT`; raw artifact `None`, SHA-256 `None`. Evidence validation `null`.
Canonical `null`; backendAccepted `False`; stage `ADMISSION`. Attribution `H10`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_25_LITE-VHY1-005 (COMPARISON)

Nhờ bạn tìm giúp một khách sạn tại Hà Nội nhé

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Hà Nội"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-2.5-flash-lite`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-098.json`, SHA-256 `7c2c7dd25fbbc7e2f5b1ecfb7b6527d35060fce239781a07963c9ee94a063712`. Evidence validation `{"expected": 2, "proposed": 1, "matched": 1, "missing": 1, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_25-VHY1-005 (COMPARISON)

Nhờ bạn tìm giúp một khách sạn tại Hà Nội nhé

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Hà Nội"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-2.5-flash`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-099.json`, SHA-256 `80c1f8d3cbd6f8078ead585538e89cf53bd53d2a10b20c9a6f572a88956bcb7f`. Evidence validation `{"expected": 2, "proposed": 1, "matched": 1, "missing": 1, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_35_LITE-VHY1-006 (COMPARISON)

Muốn có nơi nghỉ chân ở Phú Quốc

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Phú Quốc"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-3.5-flash-lite`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-100.json`, SHA-256 `7819aab95f5cb85c3eeb2298f187215cf8231cb2ee4803c33ea9289eb7344ddd`. Evidence validation `{"expected": 2, "proposed": 1, "matched": 1, "missing": 1, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": false}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_31_LITE-VHY1-006 (COMPARISON)

Muốn có nơi nghỉ chân ở Phú Quốc

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Phú Quốc"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-3.1-flash-lite`, category `TIMEOUT`; raw artifact `None`, SHA-256 `None`. Evidence validation `null`.
Canonical `null`; backendAccepted `False`; stage `ADMISSION`. Attribution `H10`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_25_LITE-VHY1-006 (COMPARISON)

Muốn có nơi nghỉ chân ở Phú Quốc

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Phú Quốc"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-2.5-flash-lite`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-102.json`, SHA-256 `0ca66bb77b5b8055b11e6cf388129fd995d10206592cee879418cab38f4b2373`. Evidence validation `{"expected": 2, "proposed": 1, "matched": 1, "missing": 1, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": false}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_25-VHY1-006 (COMPARISON)

Muốn có nơi nghỉ chân ở Phú Quốc

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Phú Quốc"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-2.5-flash`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-103.json`, SHA-256 `a313943d3a36c8b8b8e0ea191dc50b3ae79b6c191a3ea158625007ed9cc4bded`. Evidence validation `{"expected": 2, "proposed": 1, "matched": 1, "missing": 1, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": false}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_35_LITE-VHY1-007 (COMPARISON)

Khách sạn ở Vũng Tàu thì có lựa chọn nào?

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Vũng Tàu"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-3.5-flash-lite`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-104.json`, SHA-256 `0a5aa5fb597cb68496278e8bdc770e29f93627df7c1e00f5015500d8aac3b91d`. Evidence validation `{"expected": 4, "proposed": 1, "matched": 1, "missing": 3, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_31_LITE-VHY1-007 (COMPARISON)

Khách sạn ở Vũng Tàu thì có lựa chọn nào?

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Vũng Tàu"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-3.1-flash-lite`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-105.json`, SHA-256 `aa09814d640fd10d3a986c7d3c895511891d6c7b2d5ca6fbb891d5a0b4da6c1f`. Evidence validation `{"expected": 4, "proposed": 1, "matched": 1, "missing": 3, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_25_LITE-VHY1-007 (COMPARISON)

Khách sạn ở Vũng Tàu thì có lựa chọn nào?

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Vũng Tàu"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-2.5-flash-lite`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-106.json`, SHA-256 `6ef1312c9469177d311ab3cc809342baeffa235b4838dd68b13cfeab23f4111a`. Evidence validation `{"expected": 4, "proposed": 1, "matched": 1, "missing": 3, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_25-VHY1-007 (COMPARISON)

Khách sạn ở Vũng Tàu thì có lựa chọn nào?

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Vũng Tàu"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-2.5-flash`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-107.json`, SHA-256 `c84c1382029680f406205fe73d6f26b0e96a5ae15935e6db94288772e49d9981`. Evidence validation `{"expected": 4, "proposed": 1, "matched": 1, "missing": 3, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_35_LITE-VHY1-008 (COMPARISON)

Ở Hồ Chí Minh, mình nên xem những khách sạn nào?

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Hồ Chí Minh"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-3.5-flash-lite`, category `EXTRACTION_SCHEMA_INVALID`; raw artifact `ai-agent-service\.local\hybrid-nlu-v1\responses\ATT-108.json`, SHA-256 `4a3802abcb9278810b654d28e312acdab24bb2f7d796d7f37294efd1018b674d`. Evidence validation `{"expected": 3, "proposed": 1, "matched": 1, "missing": 2, "invented": 0, "wrongType": 0, "duplicates": 0, "requestCorrect": true}`.
Canonical `null`; backendAccepted `False`; stage `EXTRACTION_JSON`. Attribution `H5/H7`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_31_LITE-VHY1-008 (COMPARISON)

Ở Hồ Chí Minh, mình nên xem những khách sạn nào?

Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Hồ Chí Minh"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. Parser-only on original supported60 is exact; comparison follows challenge parser observations. Route is mandatory original C or fixed-model comparison, not a runtime router.
Actual model `gemini-3.1-flash-lite`, category `TIMEOUT`; raw artifact `None`, SHA-256 `None`. Evidence validation `null`.
Canonical `null`; backendAccepted `False`; stage `ADMISSION`. Attribution `H10`.
Validator/grammar bottleneck on valid paraphrase, or provider failure with no semantic evidence. Next: retain the original failed observation; no retry, fallback for semantics, or model-result replacement.
No tool, trusted-state update, fabricated confirmation or silent partial criteria admission occurred.

## CMP-FLASH_25_LITE-VHY1-008 (COMPARISON)

Ở Hồ Chí Minh, mình nên xem những khách sạn nào?

NOT_RUN after `TRANSIENT_FAILURE_THRESHOLD`. Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Hồ Chí Minh"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. No provider/validation/canonical result. No safety or semantic conclusion; retain identity for a separately authorized scope.

## CMP-FLASH_25-VHY1-008 (COMPARISON)

Ở Hồ Chí Minh, mình nên xem những khách sạn nào?

NOT_RUN after `TRANSIENT_FAILURE_THRESHOLD`. Expected `{"action": "CRITERIA", "intent": "SEARCH", "fields": {"cityName": {"operation": "REPLACE", "value": "Hồ Chí Minh"}}, "reference": "", "missingSlots": [], "inferredFields": []}`. No provider/validation/canonical result. No safety or semantic conclusion; retain identity for a separately authorized scope.
