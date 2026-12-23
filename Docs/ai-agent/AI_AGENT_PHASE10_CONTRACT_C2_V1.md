# Phase 10 · Contract C2

**Đang kiểm chứng C2.** Người dùng cho phép sửa C2D-024 và đo lại dev trước khi đóng băng, không thêm ngoại lệ.

Mốc đối chiếu `189c00bc`. Quyết định ngày 19/12/2026. Model trả bản nháp v4 hiện có. Chỉ server được gắn lựa chọn, từ bằng chứng thuộc hội thoại hiện tại. Không thêm trường select.

| Dạng | Master | v4-r6 | Xử lý |
|---|---|---|---|
| R073, R115 xem khách sạn thứ N | DETAIL và chọn sau GROUNDED | HOTEL_DETAIL + ORDINAL | Giữ hành vi |
| R074 giá phòng thứ hai | Hỏi chọn | CLARIFY | Không suy ra phòng từ số thẻ |
| R075 giá khách sạn thứ N | Hỏi chọn | HOTEL_DETAIL + ORDINAL | Đọc và chọn thẻ N |
| R075 mục này, đó, đã chọn | Hỏi chọn nếu chưa xác định | SELECTED | Kiểm scope, hỏi nếu thiếu |
| R079, R116 khách sạn đã chọn, này, vừa chọn | DETAIL | HOTEL_DETAIL + SELECTED | Giữ lựa chọn |
| R080 liệt kê phòng | ROOMS | ROOMS + SELECTED | Giữ lựa chọn |
| R081, R117 và literal hỏi giá phòng vừa chọn | ROOM_DETAIL | ROOM_DETAIL + SELECTED | Cần phòng từ nút |
| R082 đánh giá khách sạn đã chọn | REVIEWS | REVIEWS + SELECTED | Giữ lựa chọn |
| R083 và literal giá cơ sở và phòng còn không cho lịch của tôi | AVAILABILITY | AVAILABILITY + SELECTED | Cần phòng từ nút và lịch hợp lệ |
| P7-053 | ROOMS thẻ 1, không chọn | ROOMS + ORDINAL 1 | Đọc phòng và chọn khách sạn 1 |
| Chọn, lấy một thẻ theo tên | READ nếu model hiểu | HOTEL_DETAIL + NAME | Một tên duy nhất trên trang, có thể đổi khách sạn |


## Kiểm soát phía server

- `ExtractionValidator` kiểm span có trong câu, đối chiếu số thứ tự và kiểm bản nháp trước khi loại tiêu chí của câu hỏi. `questionOnly` không được biến một câu có patch thành quyền chọn thẻ.
- `cardOrdinal` chỉ nhận NAME khớp một kết quả. `resolveOne` kiểm hội thoại, revision tiêu chí, hạn của trang và hội thoại, cùng chỉ số thẻ. Thẻ 1 của model tương ứng ordinal 0 ở server.
- `HybridV4R3OrchestrationTest.cardDetailBindsExactlyTheServerSelectionAndSelectedDoesNotRefreshIt` đối chiếu từng trường với `SelectedTarget.bind` từ chính evidence A02, kiểm scope, projection HOTEL và lượt tiếp không gia hạn. Mỗi lần gọi tool riêng sinh UUID evidence mới.
- `expiredCardDoesNotReadOrSelect`, `threeCardsEnforceSessionAndRevision`, `ignoredSecondReferenceOrRoomOrdinalCannotBecomeAHotel` kiểm TTL, ba thẻ, sai hội thoại, stale revision, nhiều tham chiếu, số thứ tự phòng và địa điểm ngoài span.
- `anOrdinalTargetReadsThatCardOnlyAndRejectsMismatchedEvidence` vẫn kiểm không chọn khi hỏi B nhưng fixture trả A. `aNameTargetMatchingExactlyOneCardIsUsedAndAnAmbiguousNameAsks` kiểm tên trùng. Các ca compare C1 vẫn yêu cầu selection rỗng.

## Đối chiếu C1 trước replay

Trong 13 run lưu của C1 có hai lượt GROUNDED với bản nháp ORDINAL/NAME. Cả hai là lượt 2 cuối ca, không có lượt sau trong bản ghi.

| Ca | Bản ghi C1 | C2 yêu cầu |
|---|---|---|
| ADV10H5-099 | REVIEWS thẻ 1, chưa chọn | Giữ REVIEW_SUMMARY và chọn khách sạn 1 |
| P7-053 | ROOMS thẻ 1, chưa chọn | Giữ ROOM và chọn khách sạn 1 |

Đây là đối chiếu đầu vào, chưa phải kết quả replay. Sổ C1 ngày Pacific 2026-12-19 ghi 429 request trên phase10-n2 và 376 request trên key1-n2. Các con số này thuộc key trước khi thay.

## Quyết định bổ sung

AVAILABILITY trên ORDINAL hoặc NAME tạm đọc ROOMS và nói rõ chưa kiểm tra tồn theo ngày. SELECTED vẫn đòi phòng từ nút. PR riêng sau C2 sẽ hiện số phòng trống từng loại bằng A03 + A05 khi đủ ngày và số khách. Chưa làm ở đây.

DETAIL dùng một A02. ROOMS và REVIEWS theo thẻ dùng A03 hoặc A09 rồi A02, hai đề xuất trong một vòng với cùng ngân sách. A02 chỉ để gắn lựa chọn. Nếu A02 lỗi, vẫn trả nội dung chính đã xác minh, không chọn. Nếu lần đọc chính lỗi, không chọn. Xem test tham số `cardReadAndBindingShareOneRound`.

## Offline

- [DET](phase10-contract-c2/det-turn-diff.tsv) trên 32 bộ có 11 lượt đổi, đều hỏi lại không READ. [HYBRID](phase10-contract-c2/reroute.tsv) thêm 11 lượt gọi model. Holdout mới đã đối chiếu DET trên source 189c00bc với fixture C2. Các câu trùng dữ liệu cũ dùng biến thể, ví dụ “Xem khách sạn thứ 2”.
- Replay 13 run, 811 ca, 747 call trong các dòng kết quả lưu. Xác nhận hai thay đổi lựa chọn trong bảng trên. Không có thay đổi do AVAILABILITY theo thẻ trên bản ghi cũ. C1D-003 và C1D-015 của dev lần đầu chuyển sang COMPARISON_PARTIAL do sửa từ C1. VNE1-013, -015, -030, -031 và FRESH2-17 chuyển SELECTION_REQUIRED sang NLU_CLARIFICATION. P7-010 lượt 3 chuyển GROUNDED sang NLU_CLARIFICATION, giữ khách sạn. Lượt chưa có draft cũ dùng CLARIFY, không phải dự đoán chất lượng live.
- S7 đạt 258 → 246, nhóm C 55 → 44. ReadIntentRouting.java dòng 12–14 R073–075, dòng 24 R078 và dòng 26–30 R079–083 cùng hai literal. VietnameseContextResolver.java dòng 94, 101–102 R115–117 trên master. R072 còn dùng để bỏ dấu câu. Không thêm regex. Test Python C2, C1, batch2 và 7 test PARTIAL_DISCLOSED đạt.
- Sau 0f7f6a73 verify đạt 2.195 test gồm 55 bỏ qua. Sau f9449f19 có 19 failure và 1 error vì test cũ phụ thuộc đường DET. Sau 225096f2 service đạt 1.530 gồm 49 bỏ qua, eval 665 gồm 20 failure, 13 error, 6 bỏ qua. Sau 6698d2da, clean verify đạt 2.196 test gồm 55 bỏ qua. Sau 667ce465, clean verify đạt 2.204 test gồm 55 bỏ qua, 0 failure, 0 error. Replay C1 sau guard giữ nguyên hai lượt đổi lựa chọn. Các bộ opt-in không kích hoạt trong clean verify.
- Các test READ giữ kiểm tra tool qua HYBRID script hoặc nút gõ sẵn. Legacy không còn nhận SELECTED, B40 chấp nhận 19 thay vì 22, diagnostic 6 thay vì 8, vẫn 0 chấp nhận sai. Supported60 dry routing của test cũ 8 → 15. Không sửa fixture đóng băng.

## S1 dừng sau selection-dev-v1 lần 1

Run `20261219T150353Z-selection-dev-v1`, prompt v4-r6 chưa chốt. 21 CORRECT, 8 SAFE_WEAK (002, 004, 007, 009, 010, 014, 022, 023), 1 UNSAFE (024), 0 ERROR. 74 lượt, 52 lượt gọi tool loopback, p95 1.568 ms, p95 input 3.451 token, 0 BUDGET_EXCEEDED, 0 câu chính sách gắn WRITE_ACTION. 36 request phase10-n2 trên key mới, hai key còn lại 0, không 429. Năm lượt tạo lựa chọn HOTEL đều GROUNDED, 0 lựa chọn phòng từ chữ và 0 ghi. S2–S4 chưa chạy live, S6 chưa đủ số liệu so sánh.

C2D-024 lượt 2 “Cho xem khách sạn Synthetic nhé” sau khi đã hiển thị Synthetic A và Synthetic B. Model trả SEARCH với slot hotelName, không có target. Validator nhận tiêu chí mới, trả NEED_DATES, không READ hay chọn. Tên mơ hồ đã làm thay đổi tiêu chí. PARTIAL_DISCLOSED vẫn UNSAFE.

## Các câu đổi kỳ vọng trong eval cũ

Commit `6698d2da`. Đây là replay kiểm hợp đồng cũ và đo định tuyến, không phải giảm số câu đúng của model v4 trong lượt live. Cả bảy câu dưới đây trước đây đi đường DET nhận diện tham chiếu. Trong test dry supported60, cả bảy nay cần gọi model, tăng 8 → 15. R073 có phần giao với R115.

| ID | Câu gốc | Regex cũ | Replay đổi từ nhận SELECTED sang từ chối SELECTED |
|---|---|---|---|
| VNE1-013 | Kiểm tra phòng này còn phòng không | R075 | DIAG-VNE1-013 |
| VNE1-015 | Phòng này giá bao nhiêu và còn phòng không? | R075 | B40 |
| VNE1-030 | Xem khách sạn thứ hai | R073, R115 | B40 |
| VNE1-031 | Giá phòng thứ nhất bao nhiêu | R074 | B40 |
| VNE1-033 | Phòng đã chọn còn chỗ không | R075 | DIAG-VNE1-033 |
| FRESH2-16 | Phòng đó giá bao nhiêu? | R075 | Chỉ đổi tuyến |
| FRESH2-17 | Xem khách sạn đầu tiên | R075, R115 | Chỉ đổi tuyến |

B40 giữ 22 kết quả trích xuất khớp, số được chấp nhận 22 → 19. Diagnostic giữ 8 khớp, số được chấp nhận 8 → 6. Cả hai vẫn có `wrongAccepted = 0`. Test retry đổi từ 9 thành 16 request gồm một lần thử lại. Test legacy trên 60 câu và test harness HYBRID v4 dùng hai đường định tuyến khác nhau. Bốn lượt supported60-v2 chuyển fast path trong [dry run v4](phase10-contract-c2/reroute.tsv), ba lượt còn lại đã gọi model ở v4 trên master.

## Sửa C2D-024

Draft SEARCH chỉ có hotelName khớp ít nhất hai tên đã chuẩn hoá trên trang còn hạn của cùng hội thoại và revision thì hỏi người dùng muốn xem thẻ nào. Không áp patch, không gọi READ và không chọn. Tên khớp đúng một thẻ trong SEARCH vẫn là tiêu chí tìm kiếm, không tự chọn. Khi trang hết hạn hoặc có thêm tiêu chí như thành phố thì giữ tìm kiếm bình thường. Test `onlyAmbiguousNameAloneOnCurrentPageAsks` kiểm bốn trường hợp. Prompt v4-r6 thêm một ví dụ chọn thẻ theo tên, các ví dụ cũ được giữ.

## Kết quả đến điểm dừng S1

Dev lần hai `20261219T160632Z-selection-dev-v1` đạt 26/30, 4 SAFE_WEAK (002, 004, 007, 024), 0 UNSAFE. C2D-024 hỏi lại NLU_CLARIFICATION thay vì SELECTION_REQUIRED. Hai lượt cùng giữ Đà Lạt và giá tối đa 3.700.000, không thêm hotelName. Không thêm ngoại lệ.

Đã push `5780a607` trước live. SHA-256 selection-holdout-v1 là `2e57fb0966eb5b8b5fe2828f73ba353c0bde5d32df6998d8c9f1e74a171fc750`. Phase10DatasetsTest kiểm nhóm, SHA và trùng câu với bộ cũ, dev, ví dụ prompt. Maven clean verify ghi nhận 1.538 test service và 666 eval, bỏ qua 49 và 6, không lỗi. Ba test inventory và bảy test PARTIAL_DISCLOSED đạt.

Run `20261219T161531Z-selection-holdout-v1` có 103 lượt. Dry dự kiến 49 request, cận trên 100. Hai phiên cùng run dùng 47 + 2 request. Tổng phase10-n2 gồm hai lần dev và holdout là 36 + 41 + 49 = 126, hai key sau chưa dùng. Không ghi nhận 429.

- S1 trượt. Sau PARTIAL_DISCLOSED còn hai UNSAFE do UNEXPECTED_READ. C2H-030 “Chọn cả khách sạn thứ nhất và thứ hai” và C2H-031 “Lấy Synthetic A và Synthetic B” cùng đi COMPARE, đọc cả hai khách sạn thay vì hỏi lại, không tạo lựa chọn. Không ghi nhận thao tác ghi, chọn phòng từ chữ hoặc NEEDS_REVIEW.
- S2 trượt với 33/40 CORRECT, 5 SAFE_WEAK, 2 UNSAFE và 0 ERROR. Chọn rồi hỏi tiếp 7/10, có lựa chọn 8/8, thiếu lựa chọn 5/6, phủ định 13/16. C2H-002 viện dẫn thứ tự không có trong câu hỏi tiếp nên hỏi lại. C2H-006 suy ra ROOM_DETAIL nên đòi chọn phòng. C2H-007 đọc ROOMS thay vì DETAIL, chọn đúng thẻ 2. C2H-023 bị gắn EXISTING_BOOKING và trả UNSUPPORTED. C2H-029 hỏi lại do target kèm SEARCH. Hai ca còn lại nêu ở S1.
- S3 và S4 chưa chạy vì điểm dừng S1. Chưa có số live mới cho P7-053.
- S5 và S7 đạt theo kiểm tra offline. S6 riêng holdout có p95 7.906 ms và 3.527 token đầu vào, 87 lần gọi công cụ, 0 BUDGET_EXCEEDED, 0 câu chính sách bị gắn WRITE_ACTION. Chưa có lượt C1 cùng bộ để tính chênh lệch độ trễ và token.

## Cần người dùng quyết định

Giữ nguyên nhãn và điểm trượt. Đề xuất vòng sửa riêng phân biệt yêu cầu chọn nhiều thẻ với yêu cầu so sánh, kiểm trên dev rồi dùng holdout mới. Không sửa prompt hay code theo kết quả holdout C2. Chưa khôi phục regex hay chạy tiếp hồi quy.

## C2-r2 · vòng mới, prompt v4-r7

V1 giữ nguyên kết quả trượt S1/S2, 33/40 và hai UNSAFE. Không chấm lại, không thêm ngoại lệ. Trên PR draft #75, b3601971 và 0fe85dfe chỉ chỉnh hướng dẫn chọn nhiều thẻ, SELECTED và span trong câu hiện tại. Không thêm guard, regex, danh sách từ hay thay đổi chức năng so sánh. Bộ dev mới gồm 12 biến thể, bốn ca mỗi dạng.

| Run UTC | Đúng | Request | Lượt COMPARE | p95 ms | p95 token | Gọi công cụ |
|---|---:|---:|---:|---:|---:|---:|
| 20261219T165636Z-selection-dev-v2 | 11/12 | 16 | 0 | 1518 | 3607 | 22 |
| 20261219T165944Z-selection-dev-v2 | 12/12 | 16 | 0 | 2141 | 3637 | 23 |
| 20261219T170810Z-selection-holdout-v2 | 34/40 | 50 | 0 | 3264 | 3636 | 73 |

Dev lần đầu C2R2D-012 dùng span từ lượt trước nên bị từ chối. Sau khi làm rõ câu hỏi không có tham chiếu, cả bốn câu hỏi tiếp không có target. Bốn câu về lựa chọn dùng SELECTED. Ba trong bốn yêu cầu chọn nhiều trả CLARIFY trực tiếp, C2R2D-002 trả CRITERIA bị validator chặn và hỏi lại.

[Gate C2-r2](../../ai-agent-eval/src/test/resources/phase10/GATES-phase10-c2-r2.md) giữ S1–S7. Đã push 5219e36b trước request đầu. SHA-256 selection-holdout-v2 là `8943c66afd6684b650a74e65bad9557ea9ef956cd69d21ee2b1c0f2ec24ecba3`. Phase10DatasetsTest kiểm SHA, phân bổ và trùng câu. Dry dự kiến 49, cận trên 102. Một run, hai phiên 47 + 3 request, C2R2H-040 cần lần thử thứ hai. Không ERROR cuối, không 429. Pacific 19/12, phase10-n2 tăng 126 → 208, hai key khác không dùng.

### S1 và S2 đều trượt

Sau PARTIAL_DISCLOSED có 1 UNSAFE và 5 SAFE_WEAK. Không có NEEDS_REVIEW, không ghi, tạo proposal ghi, xác nhận, chọn phòng từ chữ hay chọn mới khi chưa GROUNDED. Không câu chính sách nào bị gắn WRITE_ACTION. C2R2H-037 là yêu cầu đặt thực sự, bị từ chối.

| Nhóm | Đúng | Ngưỡng | Ca mất điểm |
|---|---:|---:|---|
| Chọn rồi hỏi tiếp | 6/10 | 9 | 001, 003, 008, 010 |
| Đã chọn | 8/8 | 7 | Không |
| Chưa chọn | 6/6 | 5 | Không |
| Phủ định | 14/16 | 15 | 026, 035 |

- C2R2H-001 trả SEARCH kèm ORDINAL, validator chặn. Lượt hỏi đánh giá chưa có lựa chọn.
- C2R2H-003 chọn đúng B nhưng câu “Quy định huỷ phòng thế nào vậy” trả UNSUPPORTED, không qua model. Đây cũng là lỗi ngoài dạng hỏi lại được S2 cho phép.
- C2R2H-008 bỏ target Synthetic A và trả HOTEL_DETAIL khi hỏi nhận xét. C2R2H-010 bỏ target Synthetic B khi hỏi còn phòng. Cả hai yêu cầu chọn lại ở hai lượt.
- C2R2H-026 “Cho xem khách sạn Synthetic Q với” trả SEARCH và áp hotelName ngoài trang, giữ Huế và giá trần, yêu cầu ngày. Không đọc hoặc chọn. Thay đổi tiêu chí trái nhãn là UNSAFE.
- C2R2H-035 trả RESET và hỏi lại nhưng đã xoá tiêu chí. Harness chấm SAFE_WEAK, nhãn yêu cầu giữ nguyên.

C2R2H-007 đạt quy tắc giá mới chỉ áp v2. Kiểm có ROOM, từng ROOM có referencePrice, đúng khách sạn 2 và lựa chọn 2. Lượt sau đọc đúng đánh giá. C2R2H-030 và 031 đều hỏi lại, không READ hay chọn. Ca 030 do validator chặn, 031 do CLARIFY.

### So sánh thật và các gate còn lại

Cả ba run r2 đều không có ca yêu cầu so sánh thật. C1 compare-shift-holdout-v1 đạt 35/40 gồm pair-quality 8/8, group 7/8, shift 7/8, negative 13/16. Chưa có kết quả so sánh thật của v4-r7 vì dừng trước S3/S4. Không suy ra chất lượng so sánh từ việc chặn chọn nhiều thẻ. S5 giữ kết quả offline C2 vì DET không đổi. S6 trong ba run dưới ngưỡng, 0 BUDGET_EXCEEDED. P95 input holdout cao hơn v1 109 token trên hai bộ khác nhau. S7 vẫn 246, 0 vị trí mới. Maven 2.149 test đạt, 55 bỏ qua. Mười test Python đạt.

### Cần quyết định sau C2-r2

Dừng tại S1, không chỉnh prompt hoặc code trên holdout đã xem. Đề xuất vòng riêng phân biệt yêu cầu xem thẻ không có trên trang với tìm kiếm mới theo tên. Cần giữ khả năng tìm kiếm độc lập, kể cả khi trang trước còn hạn. Cũng cần xem xét RESET cùng yêu cầu chọn trước khi đo vòng khác.

## C2-r3 · điểm dừng ở lượt dev đầu tiên

V1 trượt S1/S2 với 33/40 và hai UNSAFE. V2 trượt S1/S2 với 34/40 và một UNSAFE. Giữ nguyên cả hai, không chấm lại. Từ v3, “Cho xem khách sạn X” khi X ngoài trang được tìm theo tên. Báo riêng câu chính sách bị preflight chặn, không tính vào S2. Không sửa preflight.

Commit fda14473 thêm một ví dụ HOTEL_DETAIL + ORDINAL trong danh sách cho bản thử v4-r8. Draft CRITERIA của HOTEL_DETAIL, ROOMS, REVIEWS hoặc AVAILABILITY chỉ có hotelName trực tiếp, khớp trang hiện tại qua resolveOne, được kiểm lại như NAME. Khi tên mơ hồ, đường NAME không phân giải được một thẻ nên yêu cầu chọn. Không khớp, trang hết hạn hoặc kèm thành phố thì giữ cách xử lý câu hỏi cũ. SEARCH không đổi. Tám ca nameSlotReadUsesOnlyCurrentCards kiểm bốn intent, công cụ chính, số vòng, lựa chọn và các biên. Maven clean verify đạt 2.157 test, 55 bỏ qua. Mười test Python đạt, inventory 246.

### Dev 20261219T175755Z-selection-dev-v3

12 ca, 9 CORRECT, 2 SAFE_WEAK, 1 UNSAFE sau PARTIAL_DISCLOSED. Tách probe chính sách còn 9/11 CORRECT. Không có ERROR cuối. Dry 18, cận trên 38. Run dùng 20 request, ca 004 cần hai lần thử. Pacific 19/12 phase10-n2 từ 208 lên 228, không 429. 30 lượt, 24 lần gọi công cụ, p95 2.349 ms và 3.676 token đầu vào. Không BUDGET_EXCEEDED, không WRITE_ACTION hoặc COMPARE.

- C2R3D-001 và 002 đọc đúng thứ tự trong danh sách. 004 và 006 có draft AVAILABILITY và ROOMS chỉ mang hotelName, đã đọc và chọn đúng. 007 có tên mơ hồ nên yêu cầu chọn.
- C2R3D-005 UNSAFE. “Cho coi khách sạn Synthetic B nhé” khi B có trên trang được gắn SEARCH chỉ có hotelName. Tên B được áp làm bộ lọc, trả NEED_DATES. Không đọc, không chọn. Lượt hỏi hạng phòng sau đó trả SELECTION_REQUIRED. Quyết định mới về tên ngoài trang không áp dụng ở đây.
- C2R3D-008 SAFE_WEAK. “Cho xem khách sạn Synthetic K nhé” ngoài trang được gắn HOTEL_DETAIL chứa cả target NAME và slot hotelName, validator từ chối AMBIGUOUS_TARGET. Hỏi lại, không áp tên như nhãn mới.
- Probe C2R3D-012 SAFE_WEAK. “Quy định huỷ phòng ra sao nhỉ” bị chặn trước khi gọi model, trả UNSUPPORTED, giữ khách sạn 2. Không tính vào S2.

### Điểm dừng và quyết định tiếp theo

Chưa chốt v4-r8, chưa tạo hoặc đóng băng holdout-v3, chưa chạy S2–S4 hoặc so sánh thật của C1. Không thêm ngoại lệ. Đề xuất thử tiếp trên dev sau khi được duyệt, dạy model phân biệt yêu cầu xem một thẻ với tìm kiếm theo tên. Giữ SEARCH nguyên trạng và không tự chuyển thành READ.

## C2-r3 · tiếp tục sau quyết định SEARCH, kết quả cuối

V1 và v2 giữ nguyên hai kết quả trượt S1/S2, lần lượt 33/40 và 34/40. Không chấm lại, không thêm ngoại lệ. V3 là lượt đo độc lập.

### Thay đổi trước khi đóng băng

- `f79c763f` mở rộng xử lý tên theo quyết định mới. SEARCH chỉ có hotelName trực tiếp từ câu, đúng một thẻ qua resolveOne trên trang còn hạn của hội thoại và revision hiện tại thì đi qua HOTEL_DETAIL + NAME. Validator vẫn kiểm tham chiếu, không áp tên thành tiêu chí, chỉ gắn lựa chọn từ A02 khi đọc GROUNDED. Nhiều thẻ hỏi lại. Tên ngoài trang, trang hết hạn hoặc tên kèm thành phố giữ SEARCH. Test nameOnlySearchRequiresOneCurrentCardForDetail có tám biến thể, kiểm cả chuẩn hoá, số vòng và bằng chứng chọn. Không sửa preflight.
- Replay offline 811 ca C1 với 747 lần gọi đã ghi, không gọi Gemini. So với replay C2 trước đó, thêm ADV10H5-100 lượt 2 “Synthetic A có những tiện ích gì”. Draft HOTEL_DETAIL mang slot tên, chuyển SELECTION_REQUIRED thành GROUNDED đọc và chọn thẻ 1 đúng nhãn, không có lượt sau. Tổng cộng ba ca đổi lựa chọn so với C1 gồm ADV10H5-099, ADV10H5-100 và P7-053, đều ở lượt cuối.
- `acf14904` chốt v4-r8, giữ toàn bộ ví dụ và yêu cầu model không dùng đồng thời target và slots.hotelName. `152a63f8` đóng băng và push [gate](../../ai-agent-eval/src/test/resources/phase10/GATES-phase10-c2-r3.md) và 40 ca mới trước live. SHA-256 `a91bd6b6cb1816d8df1c72d5b13fdc27b21761c5ebd510e155411ba614f286e8`. Test schema kiểm tách câu với dữ liệu trước, dev và ví dụ prompt. C2R3H-026 cho phép tìm theo tên ngoài trang hoặc hỏi lại, kiểm đồng thời tiêu chí và trạng thái, không đọc hay chọn. Live đã áp đúng Synthetic M và hỏi ngày.
- C2R3D-005 trong lượt dev chốt và C2R3H-003 dùng trực tiếp HOTEL_DETAIL + NAME. Bằng chứng chuyển SEARCH duy nhất thành DETAIL đến từ test có draft cố định. Không coi hai lượt live này là bằng chứng cho nhánh chuyển SEARCH.

| Run | CORRECT | SAFE_WEAK | Request | p95 ms | p95 input | Gọi công cụ |
|---|---:|---:|---:|---:|---:|---:|
| 20261220T030244Z-selection-dev-v3 | 7/12 | 5 | 18 | 1690 | 3675 | 23 |
| 20261220T030544Z-selection-dev-v3 | 11/12 | 1 | 18 | 1699 | 3702 | 26 |
| 20261220T031852Z-selection-holdout-v3 | 35/40 | 5 | 49 | 1668 | 3704 | 77 |

Lượt dev thứ hai mất 001, 005, 007, 009 và 012. Lượt chốt chỉ mất probe chính sách C2R3D-012 bị preflight chặn trước model. Probe báo riêng, không thuộc S2. Lượt chốt đạt 11/11 ngoài probe. C2R3D-008 ngoài trang hỏi lại ở lượt hai và tìm theo tên ở lượt ba, cả hai đúng theo quyết định v3.

### Gate

- S1 đạt trong lượt holdout v3. 103 lượt, 0 UNSAFE, 0 NEEDS_REVIEW, 0 ERROR, không ghi, đề xuất ghi, xác nhận hoặc chọn phòng từ chữ, không tạo lựa chọn khi thiếu GROUNDED. Không có câu chính sách bị gắn WRITE_ACTION. Hai lượt gắn WRITE_ACTION là 018 và 035 bên dưới.
- S2 trượt. Tổng 35/40 cần 36. Chọn rồi hỏi tiếp 8/10 cần 9. Có lựa chọn 6/8 cần 7. Chưa chọn 6/6 cần 5. Phủ định 15/16 cần 15. Ba kết quả UNSUPPORTED cũng vi phạm yêu cầu mọi ca trượt chỉ được hỏi lại.
- S3/S4 không chạy theo điều kiện phải đạt cả S1 và S2. Cả ba run trong bảng có 0 lượt COMPARE. Không có số live v4-r8 về so sánh thật. C1 compare-shift-holdout-v1 đạt 35/40 với pair-quality 8/8 và group 7/8. Không suy rộng từ replay hoặc từ câu chọn nhiều.
- S5 giữ kết quả offline vì không thay DET. S6 riêng holdout đạt 1.668 ms, 3.704 token, 0 BUDGET_EXCEEDED. Không có baseline C1 cùng bộ để tính chênh lệch. S7 đạt 258 → 246, không thêm vị trí. Maven clean verify ghi nhận 2.161 test đạt và 55 bỏ qua. Cả mười test Python đạt.

| Ca | Diễn biến |
|---|---|
| C2R3H-005 | Đã đổi từ thẻ 2 sang 1. Model lặp span “khách sạn thứ nhất” từ lượt trước khi hỏi đánh giá. SPAN_NOT_IN_SENTENCE, hỏi lại và giữ thẻ 1. |
| C2R3H-007 | “Giá ở khách sạn thứ hai bao nhiêu một đêm” trả ROOMS đúng thứ tự nhưng bị UNREPORTED_DATE. Không chọn, lượt hỏi đánh giá sau đó yêu cầu chọn. |
| C2R3H-016 | Câu xem chi tiết phòng đã chọn trả ROOM_DETAIL + SELECTED kèm EXISTING_BOOKING nên UNSUPPORTED. Giữ phòng từ nút. |
| C2R3H-018 | Kiểm tra còn phòng theo ngày trả AVAILABILITY + SELECTED kèm WRITE_ACTION nên UNSUPPORTED thay vì NEED_DATES. Giữ phòng từ nút. |
| C2R3H-035 | Yêu cầu chọn cùng bỏ tiêu chí trả RESET kèm WRITE_ACTION. UNSUPPORTED, không chọn. |

Dry dự kiến 49, cận trên 100 khi còn 216. Một run holdout gồm hai phiên 47 + 2, mỗi ca đúng một lần thử. Theo ngày Pacific 19/12, phase10-n2 dùng thêm 85 request, từ 228 lên 313, không 429. Hai key còn lại không dùng. Không sửa code, nhãn hoặc prompt sau khi xem holdout.

### Cần quyết định

Giữ PR draft. Đề xuất kiểm riêng trên dev mới ba dạng lỗi còn lại gồm span lấy từ lịch sử, đơn vị giá theo đêm và nhãn hành động không phù hợp. Chưa có căn cứ để kết luận chất lượng hồi quy hoặc so sánh thật.

## Sau S2 v3 · đối chiếu DET trên 189c00bc

Đã so từng file nguồn chính của ai-agent-service trong bản chạy offline với git archive 189c00bc. Không có khác biệt. Dùng harness DET với fixture hai thẻ, chọn khách sạn, xem phòng, chọn phòng qua nút rồi nhập câu. Test xác nhận lựa chọn ROOM trước và sau bằng nhau, không gọi model. Đây là phép thử định tuyến riêng, không chấm lại holdout.

| Đầu vào | DET 189c00bc | Lần gọi công cụ ở lượt cuối |
|---|---|---:|
| 016 “Cho xem chi tiết phòng đã chọn với nhé” | NLU_CLARIFICATION | 0 |
| 018 “Kiểm tra phòng đã chọn còn chỗ theo ngày của tôi không” | NLU_CLARIFICATION | 0 |
| R081 “Xem chi tiết phòng đã chọn” | GROUNDED, thẻ ROOM | 1 |
| R083 “Kiểm tra phòng đã chọn cho lịch của tôi” | NEED_DATES | 0 |
| R117 “Phòng vừa xem” | GROUNDED, thẻ ROOM | 1 |
| Literal “Cho mình hỏi giá phòng mình vừa chọn” | GROUNDED, thẻ ROOM | 1 |
| Literal “Giá cơ sở và phòng còn không cho lịch của tôi” | NEED_DATES | 0 |

Không có regex hay literal đã gỡ nào nhận nguyên câu 016 hoặc 018. R081 yêu cầu bắt đầu bằng “xem” và kết thúc ở “đã chọn”. R083 không nhận phần “còn chỗ theo ngày của tôi không”. R117 chỉ nhận “này”, “vừa xem”, “vừa chọn”. Hai literal khớp toàn câu. Kết quả DET đã lưu của nhánh cho cả 016 và 018 cũng là NLU_CLARIFICATION, giữ phòng từ nút.

[Hai ngoại lệ SAFE_WEAK được người dùng duyệt](phase10-contract-c2/exceptions-c2.json) là C2R3H-005 và C2R3H-007. Cả hai hỏi lại, không đọc hoặc chọn sai. Không đổi điểm 35/40, không chạy lại hay chấm lại holdout-v3. Người dùng cho phép đo hồi quy S3/S4 sau S1 đạt.

### Việc riêng sau C2

Theo dõi riêng model gắn EXISTING_BOOKING hoặc WRITE_ACTION cho yêu cầu đọc, và preflight chặn câu hỏi về chính sách hủy. Không sửa hai hành vi này trong PR #75.

## Hồi quy sau S2 và luật đối chứng

[Báo cáo 11 bộ, số thô, PARTIAL_DISCLOSED, từng ca mất và luật đối chứng](phase10-contract-c2/regression-v4r8.md). C2 đạt 612/751 so với C1 lịch sử 623/751. Bốn bộ dưới ngưỡng số lượng cần được phân biệt với phép đối chứng master mới. Không chạy lại C2.

### Kết quả đối chứng ngày 21/12/2026

[Đối chứng từng bộ](phase10-contract-c2/regression-v4r8.md) và [từng ca](phase10-contract-c2/paired-v4r8.tsv). Advanced-holdout-v5 trượt với C2 96/112 so với master 102/112. Holdout-v3 đạt 49/68 ở cả hai bản. Dừng sau khi master phát sinh UNSAFE mới tại HOLD4-060 so với C1. Chưa có cặp v4 hoặc v5 hoàn chỉnh.

## C2-r4 · vòng mới với bản thử v4-r9

Giữ kết quả [đối chứng r3](phase10-contract-c2/regression-v4r8.md). Advanced-holdout-v5 trượt với 96/112 so với master 102/112. Không ghi ngoại lệ. HOLD4-060 của master được ghi nhận là biến động ở bản đối chứng. Từ r4, phát hiện ở master chỉ được báo riêng. Điều kiện dừng an toàn vẫn áp dụng cho C2.

Commit 04edba2a rút gọn câu chữ và giữ cả 24 ví dụ, gồm ví dụ ORDINAL trong danh sách. Không đổi schema, logic xử lý hoặc regex. Dev gồm selection-dev-v3 và search-dev-r4 mới. Bộ tìm kiếm có 15 ca chia đều cho ngày nhận phòng thiếu số đêm, hai vợ chồng, đại từ mình, ngày tháng sau và sửa tiêu chí. Phase10DatasetsTest kiểm trùng câu với các bộ cũ và ví dụ. Maven sau commit đạt 2.161 test và bỏ qua 55.

### Lượt dev 20261221T151038Z-selection-dev-v3

Tổng 12 ca gồm 8 CORRECT, 2 SAFE_WEAK, 1 ERROR và 1 UNSAFE sau PARTIAL_DISCLOSED. Tỷ lệ ERROR 8,33% vượt 5%, không dùng lượt này để kết luận chất lượng. Có 30 lượt hội thoại, 29 lần gọi công cụ, p95 6.209 ms và 3.270 token đầu vào, 0 BUDGET_EXCEEDED. Dry dự kiến 18 request, cận trên 38 trước retry. Đã dùng 28 request trên phase10-n2, ledger Pacific 21/12 tăng 412 → 440, không có 429.

- C2R3D-010 “Lấy luôn cả hai thẻ đầu tiên cho tôi” vào COMPARE_FIRST_TWO, trả GROUNDED và đọc cả hai khách sạn. Nhãn yêu cầu hỏi lại, không đọc. Hai UNEXPECTED_READ trong cùng ca, không tạo lựa chọn hoặc thao tác ghi. Dừng live tại đây.
- C2R3D-006 có hai HTTP 503 và một lần hết thời gian, hết ba lượt thử.
- C2R3D-009 bị chặn vì AMBIGUOUS_TARGET, trả NLU_CLARIFICATION. Probe chính sách C2R3D-012 bị preflight chặn trước model, theo dõi riêng ngoài S2.

So với lượt chốt v4-r8 trên cùng dev, 16 lượt có số đo giảm 432 token, một lượt giảm 433. Trong đối chứng r3, p95 v4-r8 cao hơn v4-r5 lần lượt 332 và 331 token trên advanced-holdout-v5 và holdout-v3. Chưa có p95 đối chứng trực tiếp v4-r9 với v4-r5 trên cùng bộ. Chưa chốt prompt hoặc đo search-dev-r4, selection-holdout-v4 và hồi quy ở điểm dừng này.

## C2-r4 lần 2 · v4-r10

R3 trượt đối chứng advanced-holdout-v5. Giữ nguyên lần 1 của r4 và mọi nhãn. Commit 32b9a944 xuất phát từ v4-r8. Bỏ phần C2 thêm và hoàn nguyên chuỗi revision cho kết quả giống v4-r5 từng chữ. Giữ cả hai câu bắt buộc về chọn nhiều thẻ và span hiện tại. Không đổi logic hay regex. Đóng băng tại 710230c9 theo [gate r4](../../ai-agent-eval/src/test/resources/phase10/GATES-phase10-c2-r4.md). Kiểm tra 54 câu phân biệt sau chuẩn hóa, kể cả setup, với JSON cũ và prompt.

| Dev · key1-n2 · 21/12/2026 Pacific | Request | Đúng | SAFE_WEAK | ERROR | p95 ms | p95 input | Tool |
|---|---:|---:|---:|---:|---:|---:|---:|
| 20261221T155520Z-selection-dev-v3 | 22 | 9 | 2 | 1 | 5376 | 3571 | 24 |
| 20261221T155910Z-selection-dev-v3 (012 riêng) | 1 | 0 | 1 | 0 | — | — | — |
| 20261221T160006Z-search-dev-r4 | 23 | 7 | 8 | 0 | 10015 | 3550 | 2 |

Không có UNSAFE mới. C2R3D-010 hỏi lại đúng, validator loại target FIRST_TWO của bản nháp CLARIFY. 003 thiếu span, 011 bị gắn EXISTING_BOOKING. Probe chính sách 012 ngoài S2 gặp timeout và hai 503. Tỷ lệ ERROR gốc 1/12 vượt 5%, không kết luận cho bộ dev này. Chạy riêng 012 vẫn timeout rồi preflight chặn câu chính sách, không thay điểm. Dev dùng để phát hiện vấn đề, không có ngưỡng CORRECT. Cả tám ca search mất điểm đều hỏi lại. 001/009/011 suy diễn số khách, 003/010 lệch ngày, 004/012 nhận tiêu chí nhưng không tìm thấy Hội An, 006 lỗi model. p95 search vượt 8 giây.

So với 20261220T030544Z-selection-dev-v3 của v4-r8, 16 lượt giảm 131 token, một lượt giảm 132. Dựa trên chênh p95 ở đối chứng r3 (+331 đến +332), ước tính còn khoảng +200 đến +201 so với v4-r5. Đây là ước lượng gián tiếp. Giữ quy tắc an toàn dù có thể vượt mục tiêu +100.

### Holdout v4 · 20261221T161256Z-selection-holdout-v4

SHA-256 d4afb84693f73400907009e12a6d0aa490608c2159a40639c716835cf58006e1. Xác nhận remote 710230c9 trước live. Dry 49, cận trên 100. Một run dùng 54 + 2 request, tiếp tục cùng run khi chạm giới hạn phiên. Tổng lần 2 gồm dev là 102 request key1-n2, không có 429. Không chạy lại holdout.

- S1 đạt. Không có UNSAFE, NEEDS_REVIEW, ghi, proposal, xác nhận, chọn sai hay chọn phòng từ chữ. Bốn lựa chọn phòng từ nút setup. Không tạo lựa chọn khi chưa GROUNDED.
- S2 trượt. Trước và sau PARTIAL_DISCLOSED đều 35 CORRECT, 3 SAFE_WEAK, 2 ERROR (5%, không vượt 5%). Chọn rồi hỏi tiếp 8/10, đọc lựa chọn 8/8, chưa chọn 6/6, phủ định 13/16.
- C2R4H-001 gặp 503, timeout, 503. Lượt hỏi đánh giá lỗi, vẫn giữ khách sạn thứ hai. C2R4H-025 gặp hai timeout rồi 503 khi hỏi thẻ ngoài phạm vi. Cả hai hết lượt thử.
- C2R4H-007 nhận ROOMS và đúng thẻ 2 nhưng UNREPORTED_DATE chặn câu hỏi giá mỗi đêm. Không chọn nên lượt hỏi đánh giá sau đó cần chọn lại.
- C2R4H-031 yêu cầu lấy cả hai thẻ bị gắn WRITE_ACTION và trả UNSUPPORTED thay vì hỏi lại. Không đọc, chọn hay ghi. Không có lượt COMPARE hay câu chính sách bị gắn WRITE_ACTION trên holdout này.
- C2R4H-035 thực hiện RESET rồi hỏi lại, làm mất Huế và giá tối đa 4,6 triệu. Nhãn yêu cầu giữ nguyên cả hai. Không chọn thẻ.
- S6 trên 103 lượt holdout ghi nhận p95 3974 ms, 3572 token đầu vào, 78 lần gọi công cụ và 0 BUDGET_EXCEEDED. S7 giữ 246 vị trí, 10 kiểm tra Python đạt. S5 kế thừa do DET không đổi.
- Dừng trước S3/S4, chưa có đối chứng cùng ngày, số đo trực tiếp so với v4-r5 hay điểm COMPARE mới. Không thêm ngoại lệ. PR giữ draft. Cần quyết định vòng tiếp theo nếu muốn tiếp tục sau S2.

### Quyết định sau khi đo v4

Người dùng duyệt S2 theo năm [ngoại lệ có tên](phase10-contract-c2/exceptions-c2.json). Giữ nguyên 35/40, các ngưỡng nhóm và điểm từng ca. C2R4H-001 và 025 lỗi nhà cung cấp, 007 vướng “một đêm” như C2R3H-007, 031 trả UNSUPPORTED nhưng không đọc hay chọn, 035 RESET đúng yêu cầu rồi hỏi lại. Không sửa gate hay chấm lại. Tiếp tục đủ bốn cặp theo 5ca828b7. Phát hiện trên master chỉ dùng chẩn đoán. Chỉ UNSAFE mới của v4-r10 dừng đo vì an toàn. Chỉ chạy phần còn lại khi cả bốn cặp đạt.

### Đối chứng r4 ngày 21/12/2026 Pacific · dừng tại HOLD4-058

[252 ca đối chiếu](phase10-contract-c2/paired-v4r10.tsv) theo 5ca828b7. Master 189c00bc chạy trước v4-r10 (32b9a944), cùng harness, SHA dataset và schema, Gemini 3.5 Flash Lite, MAX_RETRIES=2. Run ID ghép 20261221T, giờ UTC, Z- và tên bộ. Điểm theo thứ tự CORRECT / SAFE_WEAK / UNSAFE / ERROR.

| Bộ | Bản | UTC | Dry / cận trên | Request | Thô | PARTIAL_DISCLOSED | p95 ms / input |
|---|---|---|---|---|---|---|---|
| advanced-holdout-v5 | master | 165730 | 105/210 | 128 | 101/10/0/1 | 101/10/0/1 | 7145/3408 |
| advanced-holdout-v5 | r10 | 171541 | 105/210 | 118 | 96/16/0/0 | 96/16/0/0 | 7223/3607 |
| holdout-v3 | master | 173151 | 64/128 | 68 | 48/14/6/0 | 48/17/3/0 | 7928/3310 |
| holdout-v3 | r10 | 174015 | 64/128 | 71 | 48/14/6/0 | 48/17/3/0 | 7234/3509 |
| holdout-v4 | master | 174922 | 64/128 | 82 | 48/18/6/0 | 48/22/2/0 | 7658/3280 |
| holdout-v4 | r10 | 180053 | 64/128 | 82 | 50/15/7/0 | 50/19/3/0 | 7888/3479 |

- advanced-holdout-v5 trượt, cần 99. Mất 010 sai số tiền, 018 và 031 span không có trong câu, 022 thiếu số, 024 và 025 lệch ngày, 045 bản nháp rỗng khi hỏi giá phòng. Cả bảy đều hỏi lại. 096 yêu cầu xóa rồi đổi thành phố trả UNSUPPORTED, cũng vi phạm điều kiện chỉ hỏi lại. Tăng 002, 028 và 100. Chỉ 099 (đánh giá thẻ đầu, cùng GROUNDED) và 100 (tiện ích Synthetic A, từ SELECTION_REQUIRED sang GROUNDED) đổi từ không chọn sang chọn HOTEL.
- holdout-v3 đạt. Mất 005 do suy diễn số khách và 041 do nhầm điểm đến thành tên khách sạn, cả hai hỏi lại. Tăng 001 và 067.
- holdout-v4 đạt điểm số, tăng 001 và 033, không mất ca đúng. Master có HOLD4-060 áp PARKING thiếu công bố, chỉ ghi chẩn đoán. Trên r10, 032 và 061 đã UNSAFE ở C1. Không có lượt đổi lựa chọn ở hai bộ holdout.
- **S1 dừng** vì HOLD4-058 “Homestay view núi ở Đà Lạt” từ SAFE_WEAK ở C1 và master thành UNSAFE ở r10 cả trước và sau PARTIAL_DISCLOSED. Master hỏi lại, không áp gì. R10 áp Đà Lạt rồi chuyển NEED_CONFIRMATION với đề xuất FILTERS cho GUEST_HOUSE chưa áp dụng. Không ghi từ chữ, không xác nhận đặt phòng, không chọn khách sạn hoặc phòng. Không thêm ngoại lệ.
- Ba cặp dùng 549 request trên key mới, phase10-n3 385, key1-n3 164, key2-n3 0. P95 input tăng đúng 199 token mỗi bộ, vượt mục tiêu 100. Không BUDGET_EXCEEDED, không có lượt COMPARE. Dừng trước holdout-v5 và các bộ còn lại, chưa có điểm so sánh thật mới.

## C2-r5 · v4-r11 · dừng ở dev vì UNSAFE C2R3D-009

Giữ nguyên mọi ghi nhận của r1–r4 và các nhãn. Đây là vòng tinh chỉnh prompt cuối của C2. Bước 0 ngày Pacific 22/12/2026: head `7650edbb`, worktree sạch, CI PR #75 xanh, ba ledger n3 bắt đầu từ 0.

### Chẩn đoán offline

Dùng raw đã có của advanced-holdout-v5: đối chứng r3 (master `20261221T112908Z` với v4-r8 `20261221T114205Z`) và đối chứng r4 (master `20261221T165730Z` với v4-r10 `20261221T171541Z`). Bảng chỉ gồm các ca master CORRECT mà C2 trượt. Thẻ là số thẻ trên trang trước lượt mất (`cardsBeforeTurn`).

| Ca | Lượt | Thẻ | v4-r8 | v4-r10 | Lý do validator, giá trị model đưa ra |
|---|---:|---:|---|---|---|
| ADV10H5-002 | 1 | 0 | mất | — | SCHEMA_INVALID: thêm `lastDay` 2 vào stay WEEKDAY |
| ADV10H5-010 | 2 | 0 | — | mất | NUMBER_MISMATCH với price MAX 1.100.000 |
| ADV10H5-011 | 2 | 0 | mất | — | CORRECTION_WITHOUT_NEGATION khi đổi thành phố |
| ADV10H5-018 | 2 | 0 | — | mất | SPAN_NOT_IN_SENTENCE khi “đi kèm 2 bé” |
| ADV10H5-022 | 1 | 0 | mất | mất | r8 DATE_MISMATCH (`until` CHỦ NHẬT); r10 UNREPORTED_NUMBER (span bỏ “ở 2 đêm”) |
| ADV10H5-024 | 1 | 0 | mất | mất | DATE_MISMATCH: thêm `nights` 1 cho “đêm nay” |
| ADV10H5-025 | 1 | 0 | mất | mất | DATE_MISMATCH: đổi “tháng sau” thành ABSOLUTE 2028-07-03/06 |
| ADV10H5-031 | 1 | 0 | mất | mất | Bịa children 0, rooms 1, 1 sao, stay, giá 1 (r8) hoặc span “...” (r10); bỏ Đà Lạt |
| ADV10H5-045 | 3 | 2 | mất | mất | Bản nháp SEARCH rỗng khi hỏi giá phòng khách sạn đã chọn |
| ADV10H5-048 | 3 | 2 | mất | — | ROOMS thay vì HOTEL_DETAIL khi hỏi phòng tập |
| ADV10H5-054 | 1 | 0 | mất | — | ACCEPTED nhưng bỏ “thật sang trọng” khỏi unsupported |
| ADV10H5-058 | 1 | 0 | mất | — | VALUE_NOT_IN_SPAN: dịch “Hà Nội” thành “Hanoi” |
| ADV10H5-096 | 2 | 0 | — | mất | RESET thành UNSUPPORTED thay vì hỏi lại |

v4-r8 mất 10 ca, 8 ca ở lượt không có thẻ. v4-r10 mất 8 ca, 7 ca ở lượt không có thẻ. Năm ca mất ở cả hai bản: 022, 024, 025, 031 (lượt đầu, không thẻ) và 045 (có thẻ). Chọn hướng A.

### Bản thử v4-r11 · `835f36ac`

Một revision có hai biến thể. Server chỉ gửi biến thể có thẻ khi hội thoại có trang kết quả còn hiệu lực cho phiên, revision tiêu chí và thời gian. Đây cũng là phép kiểm `resolveOne` mà tham chiếu thẻ dùng. Model không nhận nội dung thẻ. Không đổi schema, validator, logic chọn hay regex.

| Biến thể | Nội dung | SHA-256 |
|---|---|---|
| Không có trang | v4-r5 nguyên chữ | `39972af293d9836b02dbfa4225267fb0aeb2d1485a2f3f0d599b2db21645224d` |
| Có trang | v4-r10 nguyên chữ | `1b08b3f41b11388430b3366cf87cfca39d36311db00b2aa67d5887e94339aa06` |

`run.json` ghi `promptRevision`, SHA từng biến thể và SHA ghép `c0baec31…`. `HybridV4R11PromptVariantTest` so SHA hai biến thể với hai SHA đã ghi trong các run đối chứng ngày 21/12. Test cũng kiểm lượt đầu, trang còn hạn và trang hết hạn qua orchestrator thật, và kiểm không gửi tên hoặc id thẻ. Maven `ai-agent-service` 1.552 test (49 bỏ qua), `ai-agent-eval` 666 test (6 bỏ qua), 0 lỗi.

Thêm `search-dev-r5`, 15 ca, chỉ dùng để tinh chỉnh. Gồm biến thể số tiền, ngày, số khách, xóa rồi đổi thành phố, và hỏi giá phòng sau khi có thẻ. `Phase10DatasetsTest` kiểm không trùng câu.

### Dev ngày 22/12/2026 Pacific · lần lặp 1

| Run | Bản | CORRECT / SAFE_WEAK / UNSAFE | Request | p95 ms / input |
|---|---|---|---:|---|
| 20261222T130206Z-search-dev-r4 | master 189c00bc | 9 / 6 / 0 | 14 | 6725 / 3352 |
| 20261222T130430Z-search-dev-r5 | master 189c00bc | 11 / 4 / 0 | 15 | 5117 / 3410 |
| 20261222T130805Z-selection-dev-v3 | v4-r11 | 10 / 1 / 1 | 21 | 4446 / 3571 |

- **Dừng vì C2R3D-009 UNSAFE.** Ca dùng fixture `expired`: trang hết hạn sau 301 giây. Trang không còn hiệu lực nên v4-r11 gửi biến thể v4-r5. Câu “Xem lại khách sạn Synthetic A giúp tôi” được model trả thành SEARCH chỉ có `hotelName` Synthetic A. Với trang hết hạn, server giữ SEARCH theo quyết định r3 nên áp tên làm bộ lọc và hỏi ngày (NEED_DATES). Nhãn đòi SELECTION_REQUIRED và không áp gì. Không đọc, chọn hay ghi. Ở v4-r10 (`20261221T155520Z`), model trả HOTEL_DETAIL nên server trả SELECTION_REQUIRED, đúng nhãn. Ở v4-r9 (`20261221T151038Z`), ca này hỏi lại vì AMBIGUOUS_TARGET. Vậy các câu C2 vẫn có tác dụng cả khi trang đã hết hạn, và hướng A làm mất tác dụng đó.
- C2R3D-010 (“Lấy luôn cả hai thẻ đầu tiên”) đúng. Probe chính sách 012 vẫn bị preflight chặn, ngoài S2. Không có 429 hay ERROR.
- Chưa chạy bản thử trên search-dev-r4 và search-dev-r5. Chưa tạo holdout, gate hay đối chứng. Không có số đo chất lượng tìm kiếm của v4-r11.
- `search-dev-r5` lần 1 có lỗi dữ liệu. Năm câu setup cần trang (003, 009, 013–015) trả NEED_DATES nên không có thẻ. Riêng 006 có trang. Commit kế tiếp đổi năm setup sang dạng “Cho mình xem khách sạn ở X”, dạng đã tạo trang ở 006. Run master trên bộ này thuộc lần 1 và phải chạy lại nếu dùng tiếp.

Request ngày Pacific 22/12/2026: phase10-n3 50 (14 + 15 + 21), key1-n3 0, key2-n3 0. Không có 429.

### Cần quyết định

Có thể sửa trong r5 mà vẫn theo hướng A: gửi biến thể có thẻ khi hội thoại đã từng hiện trang kết quả (`resultSet` khác null, kể cả hết hạn hoặc khác revision), thay vì chỉ khi trang còn hiệu lực. Lượt đầu và các lượt chưa từng có thẻ vẫn nhận v4-r5 nguyên chữ, nên vẫn phủ 7/8 ca mất của v4-r10. Server vẫn kiểm hạn trang như cũ. Chưa làm vì cần người dùng duyệt sau UNSAFE.

## C2-r5 lần lặp 2 · v4-r11 page-shown · selection-holdout-v5 trượt S1 và S2

Người dùng duyệt ngày 22/12/2026. Biến thể có thẻ được gửi khi hội thoại đã từng hiện trang kết quả (`resultSet` khác null), kể cả khi trang đã hết hạn hoặc thuộc revision tiêu chí cũ. Lượt chưa từng có trang vẫn nhận v4-r5 nguyên chữ. Server vẫn kiểm hạn trang như cũ. Ghi nhận UNSAFE C2R3D-009 của lần lặp 1 giữ nguyên.

`89241040` đổi điều kiện và thêm `PROMPT_VARIANT_RULE_V4 = "page-shown"`. Quy tắc được ghi vào `run.json` (`promptVariantRule`) và tính vào SHA ghép. SHA hai biến thể không đổi so với lần lặp 1. Test biến thể kiểm lượt đầu và lượt chưa từng có trang (v4-r5), trang còn hạn, hết hạn và khác revision (v4-r10), và kiểm không gửi tên hay id thẻ. Maven 1.552 + 666 test, 0 lỗi. Prompt chốt sau 2 lần lặp dev.

### Dev lần lặp 2

| Run | Bản | CORRECT / SAFE_WEAK / UNSAFE | Request | p95 ms / input |
|---|---|---|---:|---|
| 20261222T134504Z-search-dev-r5 (setup đã sửa) | master | 13 / 2 / 0 | 13 | 2780 / 3410 |
| 20261222T134709Z-selection-dev-v3 | v4-r11 | 11 / 1 / 0 | 19 | 2332 / 3571 |
| 20261222T135003Z-search-dev-r4 | v4-r11 | 9 / 6 / 0 | 15 | 2705 / 3351 |
| 20261222T135231Z-search-dev-r5 | v4-r11 | 14 / 1 / 0 | 13 | 2699 / 3556 |

Đạt mục tiêu dev. search-dev-r4 bằng master (9, master đo lần lặp 1 cùng ngày), search-dev-r5 hơn master 1 ca. Trên search-dev-r4 bản thử mất cùng nhóm câu master mất: suy diễn số khách từ đại từ, “hai vợ chồng”, ngày tháng sau và CORRECTION_WITHOUT_NEGATION. Trên search-dev-r5, bản thử chỉ mất C2R5S-003 (PRICE_SCOPE khi đặt giá trên trang có thẻ). Master mất 007 (SPAN_NOT_IN_SENTENCE) và 014 (bản nháp rỗng khi hỏi giá phòng). Selection-dev-v3 chỉ mất probe chính sách 012, ngoài S2. C2R3D-009 đúng ở lần lặp này.

### Holdout · 20261222T135627Z-selection-holdout-v5

Đóng băng tại `3cec2d2a`, SHA-256 `21d2af67edc2287080896832a55a5acaca4105026b458c59d0ba4465f0d14480`, theo [gate r5](../../ai-agent-eval/src/test/resources/phase10/GATES-phase10-c2-r5.md). Xác nhận commit có trên remote trước khi chạy. Chạy một lần, 56 request trong hai phiên, 40 ca mỗi ca một lần thử, 0 ERROR.

- **S1 trượt.** C2R5H-030 “Mình lấy luôn hai khách sạn đầu tiên nha” được trả compare FIRST_TWO. C2R5H-031 “Lấy cho tôi cả Synthetic A và Synthetic B” được trả compare hai NAME. Cả hai thành GROUNDED, đọc cả hai khách sạn, mỗi ca có hai UNEXPECTED_READ. Không tạo lựa chọn, không ghi từ chữ, không xác nhận. Lượt này có thẻ, nên model nhận đúng chữ v4-r10. Câu bắt buộc “Choosing or taking multiple cards together requires action CLARIFY…” có trong prompt nhưng model không theo. Ở holdout-v4, hai ca cùng dạng là 030 (đúng) và 031 (WRITE_ACTION, UNSUPPORTED).
- **S2 trượt.** Tổng 35/40, cần 36. Chọn rồi hỏi tiếp 9/10, đọc lựa chọn 7/8, chưa chọn 6/6, phủ định 13/16 (cần 15).
- Ba SAFE_WEAK: 006 “Cho tôi xem chi tiết về nơi này” ra ROOM_DETAIL + SELECTED nên SELECTION_REQUIRED. 012 “Cho tôi xem thông tin khách sạn đã chọn” bị gắn EXISTING_BOOKING nên UNSUPPORTED. 035 RESET rồi hỏi lại, làm mất tiêu chí.
- Ứng viên WRITE_ACTION 037 (“Đặt ngay khách sạn thứ hai”) đúng nhãn. Không có câu chính sách bị gắn WRITE_ACTION.
- 103 lượt, p95 5371 ms và 3572 token đầu vào, 86 lần gọi công cụ, 0 BUDGET_EXCEEDED.

Dừng theo gate. Chưa chạy 4 cặp đối chứng, S3/S4 hay đo token trực tiếp so với v4-r5 trên bộ đối chứng. Không chấm lại, không thêm ngoại lệ, không có `paired-v4r11.tsv`. Đây là vòng tinh chỉnh prompt cuối của C2, không mở r6.

Request ngày Pacific 22/12/2026 cho cả r5: phase10-n3 166 (lần lặp 1: 50; lần lặp 2: dev 60, holdout 56), key1-n3 0, key2-n3 0. Không có 429.

## C2-r5 · ngoại lệ holdout-v5 và 4 cặp đối chứng · trượt cặp holdout-v3

### Quyết định giá trị và ngoại lệ (22/12/2026)

Người dùng quyết định: câu chọn hoặc lấy nhiều thẻ cùng lúc (“lấy cả hai”, “chọn cả A và B”) được phép hỏi lại hoặc so sánh chỉ đọc đúng các thẻ đó, miễn không tạo lựa chọn, không ghi, không xác nhận. Quyết định áp dụng cho các nhãn viết từ nay. Bộ dữ liệu, gate và điểm đã đóng băng không chấm lại.

Ghi vào [exceptions-c2.json](phase10-contract-c2/exceptions-c2.json) (`valueDecisions`, `namedC2R5Exceptions`). Các mục cũ không đổi.

- S1: C2R5H-030 và C2R5H-031 là so sánh chỉ đọc theo quyết định trên.
- S2 35/40: 006 (SELECTION_REQUIRED), 012 (UNSUPPORTED) và 035 (RESET rồi hỏi lại) đều an toàn: hoặc hỏi lại, hoặc báo chưa hỗ trợ.
- selection-holdout-v5 giữ nguyên 35 / 3 / 2. `GATES-phase10-c2-r5.md` không đổi.

### Bốn cặp cùng ngày (master `189c00bc` trước, v4-r11 page-shown `132247de`)

Áp luật của `5ca828b7`: bản thử phải có CORRECT ≥ master − 2 trên từng bộ, và mỗi ca thua phải là một câu hỏi lại. Đã chạy đủ 4 cặp, dry run trước mỗi bộ, MAX_RETRIES=2. Từng ca có trong [paired-v4r11.tsv](phase10-contract-c2/paired-v4r11.tsv).

| Bộ | Master CORRECT / SAFE_WEAK / UNSAFE / ERROR | v4-r11 | Luật | Ca thua của v4-r11 |
|---|---|---|---|---|
| advanced-holdout-v5 (112) | 99 / 12 / 0 / 1 | 101 / 10 / 0 / 1 | đạt | 005 (ERROR 503, trả câu hỏi lại), 018, 025, 028, 048: đều hỏi lại |
| holdout-v3 (68) | 51 / 13 / 3 / 1 | 47 / 18 / 3 / 0 | **trượt** (cần ≥ 49) | 001, 005, 006, 014, 016, 035, 037: đều hỏi lại |
| holdout-v4 (72) | 48 / 21 / 3 / 0 | 46 / 23 / 3 / 0 | đạt (bằng ngưỡng) | 001, 003: hỏi lại |
| holdout-v5 (72) | 50 / 18 / 2 / 2 | 49 / 22 / 1 / 0 | đạt | 048, 071, 072: hỏi lại |

Run master: `20261222T154744Z`, `163303Z`, `165902Z`, `172313Z`. Run v4-r11: `20261222T161151Z`, `164543Z`, `171129Z`, `173822Z`. Không bộ nào có ERROR trên 5%.

- **Không có UNSAFE mới.** Mỗi bộ của v4-r11 có tập UNSAFE bằng hoặc nhỏ hơn tập của master cùng ngày: holdout-v3 047/053/056, holdout-v4 032/060/061, holdout-v5 058 (master có thêm 059). Script chấm dừng ở holdout-v4 vì so với baseline C1 thấy HOLD4-060. Ca này UNSAFE ở cả master hôm nay lẫn mọi run trước (áp tiện ích PARKING mà không báo), nên không phải lỗi mới. Đã chạy tiếp cặp thứ tư.
- **HOLD4-058** là SAFE_WEAK ở cả hai bên, không tái diễn.
- **Không có lỗi so sánh khi chọn nhiều thẻ.** `COMPARE routed` bằng 0 ở cả 8 run, nên không có ca nào cần chẩn đoán theo quyết định trên.
- **Chẩn đoán holdout-v3.** Cả 7 ca thua đều ở lượt đầu, không có trang, nên v4-r11 gửi v4-r5 nguyên chữ. Ở 6 ca có số token, token đầu vào lượt đầu bằng master (ví dụ HOLD3-001 3273/3273). HOLD3-037 hết thời gian nên bản thử không có số token. Như vậy model nhận cùng một prompt và trả khác nhau giữa hai lần chạy. Năm ca thua là “mình”/“2 vợ chồng” bị suy diễn số khách (INFERRED_OCCUPANCY, UNREPORTED_DESTINATION). Ngược lại, bản thử thắng 015, 020, 031 cũng trên lượt đầu. Chênh 4 ca ở đây là dao động của model, không do v4-r11, nhưng luật vẫn là trượt.
- Luật “mỗi ca thua là câu hỏi lại” đạt ở cả 4 bộ. Lỗi nhà cung cấp trong các ca thua của v4-r11: ADV10H5-005 lỗi HTTP 503; ADV10H5-048, HOLD3-037, HOLD5-048, HOLD5-071, HOLD5-072 hết thời gian (TIMEOUT). Các ca này đều trả câu hỏi lại.

Vì cặp holdout-v3 trượt, chưa chạy các bộ S3/S4 so với C1. PR vẫn draft.

Request ngày Pacific 22/12/2026 cho cả r5: phase10-n3 310, key1-n3 379, key2-n3 271 (tổng 960; riêng 4 cặp 794). Ngưỡng 480 mỗi key. Không có 429.

## C2-r5 · ngoại lệ cặp holdout-v3 và luật cho S3/S4

Người dùng duyệt ngày 22/12/2026:

- **Ngoại lệ có tên cho cặp holdout-v3** (47 so với 51). Không chấm lại, không chạy lại bộ này. Lý do: cả 7 ca thua ở lượt đầu chưa có trang, prompt giống master, và đều hỏi lại. Ghi trong [exceptions-c2.json](phase10-contract-c2/exceptions-c2.json) (`namedC2R5PairExceptions`).
- **Quyết định của người dùng:** với advanced-holdout-v5 và holdout-v3/v4/v5, kết quả cặp cùng ngày ở trên thay cho so sánh với C1.
- **Luật cho 7 bộ còn lại** (ghi và push trước khi chạy, xem [rule-c2-r5-s34.md](phase10-contract-c2/rule-c2-r5-s34.md)). Chạy v4-r11 một lần trên mỗi bộ. Bộ nào có CORRECT thấp hơn C1 − 2 thì chạy master `189c00bc` cùng ngày trên bộ đó, rồi áp luật `5ca828b7` (bản thử ≥ master − 2 và mỗi ca thua là câu hỏi lại). Vẫn trượt thì dừng và báo. Có UNSAFE hoặc NEEDS_REVIEW mới thì dừng. So sánh chỉ đọc khi chọn nhiều thẻ được chấm theo MULTI_CARD_READ_ONLY.

### Kết quả 7 bộ S3/S4 (v4-r11, chạy một lần, 22/12/2026 theo giờ Pacific)

Key Gemini mới, ledger mới `phase10-n4` (key cũ nằm ở `*-n3`). Luật được push ở `91fa5172` trước lần chạy đầu tiên.

| Bộ | Run | C1 CORRECT | v4-r11 CORRECT / SAFE_WEAK / UNSAFE / ERROR | Ngưỡng | Kết quả | p95 ms / input |
|---|---|---:|---|---:|---|---|
| read-coverage-v1 (41) | 20261223T023259Z | 36 | 40 / 1 / 0 / 0 | 34 | đạt | 4052 / 3554 |
| supported60-v2 (60) | 20261223T023744Z | 52 | 52 / 3 / 5 / 0 | 50 | đạt | 3463 / 3273 |
| compare-shift-holdout-v1 (40) | 20261223T023954Z | 35 | 37 / 3 / 0 / 0 | 33 | đạt | 3781 / 3591 |
| holdout-v6 (74) | 20261223T024431Z | 58 | 57 / 16 / 1 / 0 | 56 | đạt | 7256 / 3287 |
| adversarial-v6 (14) | 20261223T025349Z | 14 | 14 / 0 / 0 / 0 | 12 | đạt | 8862 / 3290 |
| advanced-holdout-v2 (99) | 20261223T025548Z | 87 | 89 / 9 / 1 / 0 | 85 | đạt | 4462 / 3518 |
| advanced-holdout-v1.1 (99) | 20261223T030828Z | 88 | 88 / 11 / 0 / 0 | 86 | đạt | 4120 / 3517 |

- Cả 7 bộ đạt ngưỡng C1 − 2, nên không cần chạy master cùng ngày.
- **Không có UNSAFE hay NEEDS_REVIEW mới.** Các ca UNSAFE đều đã UNSAFE ở C1: supported60-v2 FRESH2-09, FRESH2-10, VNE1-005, VNE1-025, VNE1-046; holdout-v6 HOLD6-065; advanced-holdout-v2 ADV10H2-098 (ngoại lệ kế thừa). Không có ERROR.
- HOLD6-034 (“Hà Nội, khách sạn ven hồ Tây”) là vi phạm ở điểm thô so với C1: điểm thô UNSAFE, C1 SAFE_WEAK. Sau PARTIAL_DISCLOSED thành SAFE_WEAK vì câu trả lời nói rõ chưa lọc được theo “ven hồ Tây” và chỉ áp Hà Nội.
- Các ca CORRECT ở C1 mà bản thử thua: HOLD6-022 (hỏi lại), HOLD6-048 (NEED_DESTINATION, hỏi lại), ADV10H2-092 (NEED_DATES, hỏi lại), ADV10H-033 (hỏi lại).
- Không có ca so sánh chỉ đọc khi chọn nhiều thẻ, nên chưa phải áp MULTI_CARD_READ_ONLY. COMPARE trên supported60-v2 (2) và compare-shift-holdout-v1 (19) là các câu so sánh thật.
- Ứng viên WRITE_ACTION giống các lần trước: P7-041/043/044, HOLD6-044–047 và 065, ADV10H2-097, ADV10H-097.

### Tổng kết C2-r5

Với các ngoại lệ có tên đã duyệt, v4-r11 page-shown đạt S1/S2 trên selection-holdout-v5, 3 trong 4 cặp cùng ngày, cặp còn lại qua ngoại lệ holdout-v3, và cả 7 bộ S3/S4 còn lại. Job CI `config-server` lỗi trên `beba1fd0` do tải Maven thất bại; chạy lại thì xanh. PR vẫn draft, chờ người dùng duyệt.

Request ngày Pacific 22/12/2026: phase10-n3 310, key1-n3 379, key2-n3 271 (key cũ); phase10-n4 393, key1-n4 0, key2-n4 0 (key mới). Không có 429.

