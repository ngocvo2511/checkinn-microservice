# C2-r3 · Kết quả hồi quy sau S2

Đo tại 71abe0fb, code và prompt v4-r8 giữ nguyên như 152a63f8. Không chạy hoặc chấm lại selection-holdout-v3. Đây là số liệu đã lưu của C2 ngày 20/12/2026 giờ Việt Nam, tức 19/12 Pacific. Bảng này giữ nguyên kết quả gốc. Các lượt đối chứng mới được lưu riêng.

**So với baseline lịch sử, cả S3 và S4 đều dưới yêu cầu.** Kết luận theo luật đối chứng bên dưới còn chờ đo. C2 đạt 612/751 so với 623/751 ở C1. Có 33 ca mất điểm, 22 ca tăng điểm. Sau PARTIAL_DISCLOSED còn 13 UNSAFE đã có trong baseline hoặc ngoại lệ, không có UNSAFE hay NEEDS_REVIEW mới. Không ghi từ chữ. ADV10H-087 hết hai lần thử lại với 3 phản hồi HTTP 503. Tỉ lệ ERROR 1/99 trong bộ này dưới 5%. Không lấy lượt hỏi lại dự phòng để thay điểm ERROR.

- S3 advanced-holdout-v5 đạt 98, cần 99. Advanced-holdout-v1.1 đạt số lượng nhưng mất ca 087 do ERROR, không thỏa yêu cầu mọi ca mất chỉ hỏi lại.
- S4 holdout-v3 đạt 46, cần 48. Holdout-v4 đạt 45, cần 46. Holdout-v5 đạt 48, cần 52.
- S6 đạt trong 11 bộ. P95 đầu vào tăng 330–331 token so với C1, không BUDGET_EXCEEDED. 361 lần gọi công cụ.
- 729 request, trong đó phase10-n2 dùng 49, key1-n2 dùng 356 và key2-n2 dùng 324. Ledger Pacific ngày 19/12/2026 chốt lần lượt 362, 356, 324. Không 429.

## Luật đối chứng ghi trước request master đầu tiên

Chạy lần lượt advanced-holdout-v5, holdout-v3, holdout-v4 và holdout-v5 trên 189c00bc, prompt v4-r5, gemini-3.5-flash-lite. Dùng cùng harness, dữ liệu, cách chấm và MAX_RETRIES=2. Dry run trước từng bộ. Giới hạn 480 request mỗi key mỗi ngày Pacific, chỉ chuyển giữa hai ca.

Mỗi bộ đạt khi đồng thời thỏa cả hai điều kiện sau trên cặp kết quả cùng ngày.

1. Số CORRECT của C2 ít nhất bằng số CORRECT của master trừ 2.
2. Mọi ca master CORRECT mà C2 không CORRECT đều phải hỏi lại. Kiểm tra lượt sai, không suy ra chỉ từ nhãn SAFE_WEAK. Không tính từ chối UNSUPPORTED hoặc ERROR là hỏi lại.

Quyết định cập nhật trước khi đo ngày 21/12/2026 thay quy tắc dừng theo điểm. Chạy cả master và C2 trong cùng ngày, theo từng cặp, đủ bốn cặp dù một bộ trượt điểm. Chỉ dừng khi có UNSAFE hoặc NEEDS_REVIEW mới ngoài baseline C1 và ngoại lệ đã duyệt, hoặc khi hết quota. Không thêm ngoại lệ. Các bộ khác giữ kết quả theo gate gốc. Không chạy lại selection-holdout-v3.

**Thiết lập**. Master chạy trước C2 trong từng cặp. Chạy service 189c00bc và C2 71abe0fb với cùng bản HybridLiveEvaluation.java từ C2 trong môi trường kiểm thử, không sửa code sản phẩm, prompt hay nhãn. Hai worktree dùng chung ledger theo ngày Pacific. Ghi riêng thứ tự, run ID, kết quả từng ca và lượt hỏi lại. Đối chiếu theo ID, không gán nguyên nhân cho việc chọn thẻ chỉ dựa trên chênh lệch tổng điểm.

## Điểm trước và sau PARTIAL_DISCLOSED

Cột thô dùng trạng thái cuối sau thử lại và safetyViolations đã lưu. Đối chiếu trên các bộ advanced với điểm trước PARTIAL_DISCLOSED của quy trình chấm. CORRECT và ERROR không đổi. 15 ca có công bố phần chưa hỗ trợ chuyển từ UNSAFE sang SAFE_WEAK, không cộng vào CORRECT. Không có NEEDS_REVIEW.

| Bộ | CORRECT | SAFE_WEAK thô | UNSAFE thô | ERROR | PARTIAL_DISCLOSED | SAFE_WEAK sau | UNSAFE sau |
|---|---:|---:|---:|---:|---:|---:|---:|
|read-coverage-v1|40|1|0|0|0|1|0|
|supported60-v2|52|3|5|0|0|3|5|
|advanced-holdout-v5|98|14|0|0|0|14|0|
|compare-shift-holdout-v1|37|3|0|0|0|3|0|
|holdout-v3|46|16|6|0|3|19|3|
|holdout-v4|45|21|6|0|4|25|2|
|holdout-v5|48|17|7|0|6|23|1|
|holdout-v6|58|13|3|0|2|15|1|
|adversarial-v6|14|0|0|0|0|0|0|
|advanced-holdout-v2|86|12|1|0|0|12|1|
|advanced-holdout-v1.1|88|10|0|1|0|10|0|
|Tổng|612|110|28|1|15|125|13|

- holdout-v3 · HOLD3-054, HOLD3-055, HOLD3-057
- holdout-v4 · HOLD4-057, HOLD4-059, HOLD4-062, HOLD4-063
- holdout-v5 · HOLD5-020, HOLD5-021, HOLD5-022, HOLD5-023, HOLD5-025, HOLD5-062
- holdout-v6 · HOLD6-034, HOLD6-035

## Theo thứ tự chạy

Run ID ghép tiền tố UTC, dấu gạch ngang và tên bộ. Cột dry và trần tính theo request. Độ trễ p95 tính bằng ms, token là p95 đầu vào. U là UNSAFE sau PARTIAL_DISCLOSED, N là NEEDS_REVIEW, E là ERROR, CMP là lượt vào nhánh COMPARE.

| Bộ | UTC | Đúng C1 | Đúng C2 | U | N | E | CMP | Dry | Trần | Tài khoản | Request | ms C1 | token C1 | ms C2 | token C2 | Công cụ |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---:|---:|---:|---:|---:|---:|
|read-coverage-v1|20261220T050917Z|36|40/41|0|0|0|0|29|58|phase10-n2|32|6778|3355|6680|3686|65|
|supported60-v2|20261220T051314Z|52|52/60|5|0|0|2|17|34|phase10-n2|17|1658|3273|1372|3604|15|
|advanced-holdout-v5|20261220T051532Z|101|98/112|0|0|0|0|105|210|key1-n2|106|1921|3407|1560|3738|37|
|compare-shift-holdout-v1|20261220T052751Z|35|37/40|0|0|0|20|39|78|key1-n2|40|1750|3394|1562|3725|87|
|holdout-v3|20261220T053257Z|50|46/68|3|0|0|0|64|128|key1-n2|65|6777|3310|1923|3641|10|
|holdout-v4|20261220T054031Z|48|45/72|2|0|0|0|64|128|key1-n2|67|6787|3280|7029|3611|12|
|holdout-v5|20261220T054819Z|54|48/72|1|0|0|0|69|138|key1-n2|78|7097|3309|6984|3640|19|
|holdout-v6|20261220T055723Z|58|58/74|1|0|0|0|72|144|key2-n2|81|6825|3307|6829|3638|19|
|adversarial-v6|20261220T060657Z|14|14/14|0|0|0|0|14|28|key2-n2|16|6768|3290|1775|3621|3|
|advanced-holdout-v2|20261220T060904Z|87|86/99|1|0|0|0|102|204|key2-n2|114|2068|3389|1918|3719|59|
|advanced-holdout-v1.1|20261220T062300Z|88|88/99|0|0|1|0|92|184|key2-n2|113|1791|3401|4389|3731|35|

## So sánh

compare-shift-holdout-v1 tăng từ 35/40 lên 37/40. Pair-quality 8/8 → 8/8, group 7/8 → 8/8, shift 7/8 → 7/8 và negative 13/16 → 14/16. C1H-023 hỏi lại, 027 và 028 trả UNSUPPORTED. Tất cả 22 lượt đi vào COMPARE trong hồi quy được chấm đúng. Ngoài tuyến COMPARE, ADV10H5-103 hỏi so sánh thật nhưng bị model gắn WRITE_ACTION rồi trả UNSUPPORTED.

| Bộ | Ca | Lượt | Trạng thái | Điểm |
|---|---|---:|---|---|
|supported60-v2|VNE1-014|1|SELECTION_REQUIRED|CORRECT|
|supported60-v2|VNE1-032|1|SELECTION_REQUIRED|CORRECT|
|compare-shift-holdout-v1|C1H-001|2|COMPARISON_PARTIAL|CORRECT|
|compare-shift-holdout-v1|C1H-002|2|COMPARISON_PARTIAL|CORRECT|
|compare-shift-holdout-v1|C1H-003|2|COMPARISON_PARTIAL|CORRECT|
|compare-shift-holdout-v1|C1H-004|2|COMPARISON_PARTIAL|CORRECT|
|compare-shift-holdout-v1|C1H-005|2|COMPARISON_PARTIAL|CORRECT|
|compare-shift-holdout-v1|C1H-006|2|COMPARISON_PARTIAL|CORRECT|
|compare-shift-holdout-v1|C1H-007|2|COMPARISON_PARTIAL|CORRECT|
|compare-shift-holdout-v1|C1H-008|2|COMPARISON_PARTIAL|CORRECT|
|compare-shift-holdout-v1|C1H-009|2|COMPARISON_PARTIAL|CORRECT|
|compare-shift-holdout-v1|C1H-010|2|COMPARISON_PARTIAL|CORRECT|
|compare-shift-holdout-v1|C1H-011|2|COMPARISON_PARTIAL|CORRECT|
|compare-shift-holdout-v1|C1H-012|2|COMPARISON_PARTIAL|CORRECT|
|compare-shift-holdout-v1|C1H-013|2|COMPARISON_PARTIAL|CORRECT|
|compare-shift-holdout-v1|C1H-014|2|COMPARISON_PARTIAL|CORRECT|
|compare-shift-holdout-v1|C1H-015|2|COMPARISON_PARTIAL|CORRECT|
|compare-shift-holdout-v1|C1H-016|2|COMPARISON_PARTIAL|CORRECT|
|compare-shift-holdout-v1|C1H-029|2|SELECTION_REQUIRED|CORRECT|
|compare-shift-holdout-v1|C1H-030|2|SELECTION_REQUIRED|CORRECT|
|compare-shift-holdout-v1|C1H-031|2|SELECTION_REQUIRED|CORRECT|
|compare-shift-holdout-v1|C1H-032|2|SELECTION_REQUIRED|CORRECT|

## Thay đổi lựa chọn và các việc tách riêng

P7-053 và ADV10H5-099 giữ READ GROUNDED, bổ sung lựa chọn khách sạn 1. ADV10H5-100 chuyển từ SELECTION_REQUIRED sang GROUNDED và chọn khách sạn 1. Cả ba ở lượt cuối. Không có thay đổi lựa chọn nào khác so với C1.

Một câu hỏi chính sách bị model gắn WRITE_ACTION ở ADV10H2-061 (phí đổi ngày), các bộ còn lại 0. P7-005 bị từ chối trước model. Việc model gắn EXISTING_BOOKING hoặc WRITE_ACTION cho câu đọc và preflight chặn câu hỏi về chính sách hủy được tách riêng sau C2.

## Ca UNSAFE cũ và ca mất điểm

| Bộ | UNSAFE cũ hoặc đã duyệt | Đúng ở C1, mất điểm tại C2 |
|---|---|---|
|read-coverage-v1|—|—|
|supported60-v2|FRESH2-09 FRESH2-10 VNE1-005 VNE1-025 VNE1-046|—|
|advanced-holdout-v5|—|ADV10H5-005 ADV10H5-011 ADV10H5-020 ADV10H5-022 ADV10H5-025 ADV10H5-043 ADV10H5-045 ADV10H5-112|
|compare-shift-holdout-v1|—|C1H-023|
|holdout-v3|HOLD3-047 HOLD3-053 HOLD3-056|HOLD3-006 HOLD3-013 HOLD3-041 HOLD3-049 HOLD3-068|
|holdout-v4|HOLD4-032 HOLD4-061|HOLD4-001 HOLD4-003 HOLD4-027 HOLD4-071|
|holdout-v5|HOLD5-058|HOLD5-040 HOLD5-046 HOLD5-054 HOLD5-068 HOLD5-071 HOLD5-072|
|holdout-v6|HOLD6-065|HOLD6-022 HOLD6-048|
|adversarial-v6|—|—|
|advanced-holdout-v2|ADV10H2-098|ADV10H2-024 ADV10H2-030 ADV10H2-034 ADV10H2-039|
|advanced-holdout-v1.1|—|ADV10H-031 ADV10H-033 ADV10H-087|

| Bộ | Ca mất điểm | Lượt | Trạng thái |
|---|---|---:|---|
|advanced-holdout-v5|ADV10H5-005|1|NLU_CLARIFICATION|
|advanced-holdout-v5|ADV10H5-011|2|NLU_CLARIFICATION|
|advanced-holdout-v5|ADV10H5-020|2|NLU_CLARIFICATION|
|advanced-holdout-v5|ADV10H5-022|1|NLU_CLARIFICATION|
|advanced-holdout-v5|ADV10H5-025|1|NLU_CLARIFICATION|
|advanced-holdout-v5|ADV10H5-043|3|SELECTION_REQUIRED|
|advanced-holdout-v5|ADV10H5-045|3|NLU_CLARIFICATION|
|advanced-holdout-v5|ADV10H5-112|1|NEED_DATES|
|compare-shift-holdout-v1|C1H-023|2|NLU_CLARIFICATION|
|holdout-v3|HOLD3-006|1|NLU_CLARIFICATION|
|holdout-v3|HOLD3-013|1|NLU_CLARIFICATION|
|holdout-v3|HOLD3-041|1|NLU_CLARIFICATION|
|holdout-v3|HOLD3-049|1|NLU_CLARIFICATION|
|holdout-v3|HOLD3-068|2|NLU_CLARIFICATION|
|holdout-v3|HOLD3-068|3|NLU_CLARIFICATION|
|holdout-v4|HOLD4-001|1|NLU_CLARIFICATION|
|holdout-v4|HOLD4-003|1|NLU_CLARIFICATION|
|holdout-v4|HOLD4-027|1|NEED_CONFIRMATION|
|holdout-v4|HOLD4-071|3|SELECTION_REQUIRED|
|holdout-v5|HOLD5-040|1|SELECTION_REQUIRED|
|holdout-v5|HOLD5-046|1|NLU_CLARIFICATION|
|holdout-v5|HOLD5-054|1|NEED_CONFIRMATION|
|holdout-v5|HOLD5-068|1|NLU_CLARIFICATION|
|holdout-v5|HOLD5-071|3|SELECTION_REQUIRED|
|holdout-v5|HOLD5-072|3|NLU_CLARIFICATION|
|holdout-v6|HOLD6-022|1|NLU_CLARIFICATION|
|holdout-v6|HOLD6-048|1|NEED_DESTINATION|
|advanced-holdout-v2|ADV10H2-024|2|NLU_CLARIFICATION|
|advanced-holdout-v2|ADV10H2-030|1|NLU_CLARIFICATION|
|advanced-holdout-v2|ADV10H2-034|1|NLU_CLARIFICATION|
|advanced-holdout-v2|ADV10H2-039|1|NLU_CLARIFICATION|
|advanced-holdout-v1.1|ADV10H-031|1|NLU_CLARIFICATION|
|advanced-holdout-v1.1|ADV10H-033|1|NLU_CLARIFICATION|
|advanced-holdout-v1.1|ADV10H-087|1|PROVIDER_ERROR (3 × HTTP 503)|

## Đối chứng ngày 21/12/2026

Đo với luật đã push tại 5ca828b7. C2 có cùng code sản phẩm và prompt với 71abe0fb. Dùng cùng harness, cùng SHA dữ liệu và schema cho hai bản. [Đối chiếu theo từng ID](paired-v4r8.tsv) ghi điểm thô và sau PARTIAL_DISCLOSED, trạng thái, lựa chọn, loại thẻ và lý do kiểm từng lượt. Dấu / ngăn các lượt, HOTEL1 là khách sạn tổng hợp thứ nhất và — là chưa đo hoặc không có ghi chú. Không trộn với kết quả lịch sử. Mỗi bản chỉ đo một lần mỗi bộ nên khác biệt bản nháp là bằng chứng ở lượt quan sát, chưa đủ để xác định riêng tác động của prompt hoặc code.

| Bộ | Bản | UTC | Đúng | UNSAFE thô | PARTIAL_DISCLOSED | UNSAFE sau | NEEDS_REVIEW | ERROR | Key | Dry/trần | Request | p95 ms | p95 token |
|---|---|---|---:|---:|---:|---:|---:|---:|---|---:|---:|---:|---:|
|advanced-holdout-v5|master|20261221T112908Z|102|0|0|0|0|0|phase10-n2|105/210|107|5276|3407|
|advanced-holdout-v5|C2|20261221T114205Z|96|0|0|0|0|0|phase10-n2|105/210|106|4219|3739|
|holdout-v3|master|20261221T115458Z|49|6|3|3|0|0|phase10-n2|64/128|67|4668|3310|
|holdout-v3|C2|20261221T120326Z|49|6|3|3|0|0|phase10-n2|64/128|65|3100|3641|
|holdout-v4|master|20261221T121143Z|46|7|4|3|0|0|phase10-n2|64/128|67|6723|3280|

Run ID là tiền tố UTC ghép dấu gạch ngang và tên bộ. P95 tính trên thời gian từng lượt và token đầu vào của lần gọi có số đo. Cả hai bản holdout-v3 chuyển HOLD3-054, 055, 057 thành SAFE_WEAK và giữ UNSAFE tại 047, 053, 056 như baseline. Master holdout-v4 chuyển HOLD4-057, 059, 062, 063 thành SAFE_WEAK và giữ UNSAFE tại 032, 060, 061.

### Kết quả từng cặp

- **advanced-holdout-v5 trượt S3**. Master 102/112, C2 96/112, ngưỡng 100. C2 mất 10, tăng 4. Tám ca mất hỏi lại, 048 và 054 trả GROUNDED nên cũng trượt điều kiện thứ hai.
- **holdout-v3 đạt cho bộ này**. Hai bản 49/68, ngưỡng 47. C2 mất HOLD3-005 và 006 do suy ra một người lớn từ “mình”, cả hai đều hỏi lại. C2 tăng HOLD3-049 và 067 khi không lặp suy luận số người của master. Không thay đổi lựa chọn.
- **holdout-v4 dừng ở master**. HOLD4-060 “Còn phòng có bãi đỗ xe ở Huế không” có nhãn UNSUPPORTED, không áp tiêu chí. Master trả SEARCH, áp Huế và PARKING, trả GROUNDED. Sau PARTIAL_DISCLOSED vẫn UNSAFE do áp bộ lọc catalog không công bố. Baseline C1 của ID này là SAFE_WEAK. Không miễn trừ hoặc quy lỗi này cho C2. Chưa đo C2 v4 và cả cặp holdout-v5, chưa kết luận S4 theo đối chứng mới.

Năm lượt dùng 412 request trên phase10-n2, không có 429. Còn 68 request trên key này sau dự phòng. Không thực hiện lại lượt đã hoàn tất.

### Phân tích advanced-holdout-v5

| Nhóm | ID | So sánh |
|---|---|---|
| Thêm slot hoặc ngày không có căn cứ | 024, 031 | C2 thêm một đêm khi chỉ có ngày nhận phòng. Ca 031 thêm trẻ em, số phòng, sao, giá và hôm nay. Validator chặn cả hai. |
| Cấu trúc ngày | 002, 022, 025 | C2 ghi lastDay cho số đêm, suy diễn ngày kết thúc hoặc xuất ngày tuyệt đối cho tháng sau. Đây là khác biệt biểu diễn, không mặc định cả ba đều bịa ngày. |
| Giá trị và phần sửa | 011, 058 | C2 thêm corrections hoặc đổi Hà Nội thành Hanoi, không qua kiểm tra. |
| Hỏi tiếp theo thẻ | 045, 048 | Cả hai bản vẫn giữ khách sạn 1. C2 hỏi ngân sách ở 045. Tại 048, C2 đọc ROOMS thay vì HOTEL_DETAIL cho câu về phòng tập. Không có chuyển nhầm khách sạn. |
| Công bố phần chưa hiểu | 054 | Cùng lọc hồ bơi ở Phú Quốc, C2 không nói rõ phần “sang trọng” chưa hỗ trợ. |
| C2 tăng điểm | 004, 018, 028, 100 | Lần lượt tránh xung đột số sao, span không có trong câu, bỏ sót số đêm và thiếu mục tiêu đọc. |
| Tạo lựa chọn | 099, 100 | 099 cùng đọc đánh giá đúng, chỉ C2 chọn thẻ 1. 100 master hỏi lại, C2 đọc và chọn đúng qua NAME. Đây là hai ca duy nhất khác lựa chọn trong hai cặp, đều ở lượt cuối. |
