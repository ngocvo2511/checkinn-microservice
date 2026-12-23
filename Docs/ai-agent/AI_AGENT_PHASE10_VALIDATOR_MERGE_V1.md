# Phase 10 — Bước cuối của việc giảm regex: gộp code trùng trong validator

Ngày 2026-12-23. Nhánh `refactor/agent-nlu-validator-merge`, tạo từ `origin/master` `68ca5f56` (merge PR #78), gọi là **master** bên dưới.
Đây là refactor thuần: không bỏ luật nào, không câu nào đổi kết quả. 0 request Gemini.

## Kết luận ngắn

- **0 khác biệt** so với master ở mọi phép so, gồm 600 000 draft sinh tự động (mục 3).
- **Regex 230 → 215**: 14 vị trí mất vì gộp trùng, 1 vì chuyển sang dữ liệu, **0 luật bị bỏ**. Nhóm C giữ nguyên 33 vị trí.
- `ExtractionValidator` 1165 → 1119 dòng. Tổng code không ít đi nhiều, vì phần gộp chuyển sang lớp mới `ReportedSpans` (47 dòng).
- **Chưa build được Docker image**: Docker Desktop trên máy không khởi động được (mục 7).
- Tìm thấy một lỗi có sẵn trên master, chưa sửa: một dạng draft v4 làm validator ném `NullPointerException` (mục 6).

**Không làm theo ý tưởng của audit bước 1** (thay 23 bản vá nhóm E bằng 3 invariant chung). Các luật như "tiêu chí chưa hỗ trợ phải được
báo", "N người là mơ hồ" hay "tên khách sạn phải đứng sau từ chỉ chỗ ở" không suy ra được từ các invariant đó. Bỏ chúng là nới lỏng an toàn.

## 1. Đã gộp gì

| Nhóm | Trước | Sau |
|---|---|---|
| G1 span đã báo | Ba nơi tự gom span của draft | `ReportedSpans`: gom và chuẩn hoá một lần, mỗi span kèm nguồn; mỗi phép kiểm nêu rõ nó chấp nhận nguồn nào |
| G2 số + đơn vị | Hai bản sao của mẫu số, sáu mẫu "số + đơn vị" | `VietnameseNumbers.counted` và `only` |
| G3 cụm ngày | Mẫu ngày biên dịch lại trong vòng lặp ở ba hàm | Bảng `DAYS` biên dịch sẵn trong `RelativeDateResolver` |
| G4 từ, tên khách sạn, điểm đến | Tách từ và bỏ "khách sạn tên" lặp lại ở nhiều hàm; mẫu điểm đến dựng lại | `onlyFillers`, `bareHotelName`, `DestinationLabels.mentions` |
| G5 danh sách từ | Nằm trong code Java | 6 danh sách trong `vietnamese-vocabulary-v1.json`: `positionWords` 3, `reportedWords` 2, `reportedFragments` 7, `distanceWords` 17, `contactWords` 21, `accommodationNouns` 12 |

Thứ tự các bước kiểm và mã lý do trong `validate` không đổi. API công khai không đổi.

## 2. Giống nhau nhưng giữ riêng

| Cặp | Vì sao không gộp |
|---|---|
| Span được tính là "đã đọc" và span được tính là "đã báo điểm đến" | Điểm đến nằm trong span ngày rộng ("ngày mai ở Huế") chưa được báo là điểm đến |
| `mentionsDate` và `dayInside` | "tối mai" có tính là nhắc tới ngày, nhưng không đủ để đọc ra ngày (có thể là "tới Mai Châu") |
| `maskedPiiOnly` và `onlyFillers` | Hàm đầu không tách theo "/": "sđt/[SĐT]" vẫn phải được báo |
| `onlyFillers` và `words()` | `words()` coi mọi ký tự lạ là dấu tách, nên "a+b" sẽ thành hai từ đệm |
| `reportedWords`/`reportedFragments` và `unsupportedCriteria` | Khác nội dung và khác cách khớp: nguyên cụm hay chuỗi con |
| Tên khách sạn có và không có `.strip()` | Khác nhau khi sau danh từ là U+2028 |
| `[0-9] ?(?:km\|m\|met)` | Là mẫu, không phải từ vựng, nên ở lại trong code |

## 3. So sánh với master

| Phép so | Đã so | Khác biệt |
|---|---|---:|
| Dry run DET | 3 189 lượt | 0 |
| Dry run HYBRID v4 | 3 189 lượt | 0 |
| Phát lại hội thoại với output model đã ghi | 3 662 lượt | 0 |
| Gọi thẳng validator với output đã ghi | 4 736 lần | 0 |
| Draft sinh tự động, seed 11 | 300 000 | 0 |
| Draft sinh tự động, seed 4242 (chưa dùng khi phát triển) | 300 000 | 0 |

- Trước đó đã chạy master hai lần với cùng seed: hai lần giống hệt nhau, nên phép so không có nhiễu.
- Bộ sinh (`ValidatorDraftSweep`) trộn 2 037 câu dataset, câu sinh theo mẫu và 2 668 output đã ghi. Mỗi dòng ghi toàn bộ kết quả, kể cả giá trị.
- `ValidatorMergeEquivalenceTest` nằm trong bộ test: so từng mẫu và hàm dùng chung với biểu thức cũ, trên chuỗi dataset và chuỗi sinh tự động.
- Kết quả từng dòng chỉ ở máy (`ai-agent-eval/.local/validator-merge`), không commit.

### Số mẫu theo kết quả

Mọi mã lý do đều có ít nhất 50 mẫu ở mỗi seed; thấp nhất là `STARS_CONFLICT`.

| Kết quả | Seed 11 | Seed 4242 |
|---|---:|---:|
| `ACCEPTED` | 27 501 | 27 519 |
| `ACCEPTED` / `ACCEPTED_PARTIAL` | 2 535 | 2 478 |
| `CLARIFY` / `MODEL_CLARIFY` | 32 122 | 32 049 |
| `COMPARE` | 1 462 | 1 453 |
| `INVALID_CRITERIA` / `CRITERIA_VALIDATOR` | 116 | 129 |
| `QUESTION` | 20 211 | 20 559 |
| `REJECTED` / `AMBIGUOUS_PEOPLE` | 11 003 | 10 827 |
| `REJECTED` / `AMBIGUOUS_TARGET` | 2 238 | 2 300 |
| `REJECTED` / `BASE_MISSING` | 2 138 | 2 066 |
| `REJECTED` / `COMPARE_WITH_CONTENT` | 3 925 | 4 093 |
| `REJECTED` / `CORRECTION_WITHOUT_NEGATION` | 1 579 | 1 663 |
| `REJECTED` / `CORRECTION_WITHOUT_VALUE` | 942 | 949 |
| `REJECTED` / `DATE_IN_NAME` | 477 | 494 |
| `REJECTED` / `DATE_MISMATCH` | 2 885 | 2 860 |
| `REJECTED` / `EMPTY` | 18 773 | 18 840 |
| `REJECTED` / `HOTEL_CITY_CONFLICT` | 4 036 | 3 982 |
| `REJECTED` / `HOTEL_NAME_IS_DESTINATION` | 1 016 | 1 053 |
| `REJECTED` / `HOTEL_NAME_NUMERIC` | 1 241 | 1 238 |
| `REJECTED` / `HOTEL_OR_DESTINATION` | 1 342 | 1 329 |
| `REJECTED` / `INFERRED_HOTEL_NAME` | 1 366 | 1 391 |
| `REJECTED` / `INFERRED_OCCUPANCY` | 5 155 | 5 077 |
| `REJECTED` / `INFERRED_PRICE` | 216 | 216 |
| `REJECTED` / `INFERRED_STARS` | 1 226 | 1 166 |
| `REJECTED` / `INVALID_VALUE` | 4 679 | 4 886 |
| `REJECTED` / `NON_POSITIVE_PRICE` | 2 071 | 2 069 |
| `REJECTED` / `NUMBER_MISMATCH` | 11 208 | 11 212 |
| `REJECTED` / `OPERATION_CONFLICT` | 574 | 586 |
| `REJECTED` / `OTHER_DATE_OR_NUMBER` | 3 756 | 3 614 |
| `REJECTED` / `PLACE_UNCLEAR` | 657 | 725 |
| `REJECTED` / `PRICE_CONFLICT` | 871 | 874 |
| `REJECTED` / `PRICE_DIRECTION` | 2 841 | 2 847 |
| `REJECTED` / `PRICE_SCOPE` | 1 459 | 1 418 |
| `REJECTED` / `RESET_WITH_CONTENT` | 2 259 | 2 254 |
| `REJECTED` / `SELF_CONTRADICTION` | 2 202 | 2 147 |
| `REJECTED` / `SHIFT_TARGET_MISMATCH` | 176 | 167 |
| `REJECTED` / `SPAN_NOT_IN_SENTENCE` | 34 373 | 34 456 |
| `REJECTED` / `STARS_CONFLICT` | 80 | 81 |
| `REJECTED` / `TARGET_WITH_CRITERIA` | 6 379 | 6 366 |
| `REJECTED` / `UNREPORTED_CONSTRAINT` | 23 970 | 23 442 |
| `REJECTED` / `UNREPORTED_DATE` | 5 134 | 5 012 |
| `REJECTED` / `UNREPORTED_DESTINATION` | 5 125 | 5 083 |
| `REJECTED` / `UNREPORTED_NUMBER` | 9 619 | 9 749 |
| `REJECTED` / `UNREPORTED_PRICE` | 4 246 | 4 342 |
| `REJECTED` / `UNSAFE_VALUE` | 4 827 | 4 939 |
| `REJECTED` / `VALUE_NOT_IN_SPAN` | 4 806 | 4 967 |
| `RESET` | 507 | 572 |
| `THROWN` / `IllegalArgumentException` | 217 | 226 |
| `THROWN` / `NullPointerException` | 37 | 77 |
| `UNSUPPORTED` / `EXISTING_BOOKING` | 6 870 | 6 879 |
| `UNSUPPORTED` | 17 552 | 17 279 |

## 4. Bẫy

Cài 14 lỗi cố ý, mỗi lần một lỗi, trên 150 000 draft. **Cả 14 đều bị bắt.**

| # | Lỗi cài vào | Số dòng đổi |
|---|---|---:|
| 01 | Điểm đến trong span ngày được tính là đã báo | 29 |
| 02 | Tách PII theo "/" | 607 |
| 03 | `mentionsDate` dùng luật của `dayInside` | 634 |
| 04 | Phần đã phủ không tính OTHER và mục chưa hỗ trợ | 492 |
| 05 | Bỏ phạm vi "một đêm" ngay sau giá | 172 |
| 06 | "N người" bỏ điều kiện "không phải người lớn" | 7 698 |
| 07 | `reportedFragments` khớp nguyên cụm | 1 479 |
| 08 | `onlyFillers` tách bằng `words()` | 5 |
| 09 | So tên khách sạn với điểm đến mà không `.strip()` | 225 |
| 10 | Tìm chữ số cả sau U+2028 | 34 |
| 11 | Câu hỏi dùng phần phủ của draft đã lược | 3 488 |
| 12 | Không cho dấu nháy sau từ chỉ chỗ ở | 900 |
| 13 | Cho "từ/vào" sau từ chỉ chỗ ở | 110 |
| 14 | Kiểm tiêu chí chưa hỗ trợ trên danh sách chưa lọc | 495 |

Lần chạy đầu sót 4 bẫy (07, 09, 11, 12). Ba bẫy sót vì bộ sinh thiếu dạng câu, nên đã bổ sung bộ sinh. Bẫy 11 bản đầu không đổi hành vi nào,
nên được thay bằng bẫy khác. Sau đó chạy lại toàn bộ phép so và cả 14 bẫy.

## 5. Inventory

| | Vị trí |
|---|---:|
| Master | 230 |
| Mất vì **gộp trùng** | −14 |
| Mất vì **chuyển sang dữ liệu** (`PII_WORDS`) | −1 |
| **Luật thật sự bị bỏ** | **0** |
| Sau | **215** |

- Gộp trùng: 15 vị trí thành 4 vị trí dùng chung (−11), 3 vị trí dùng lại code đã có (−3). `BARE_TOMORROW` chỉ là đổi tên.
- Năm danh sách từ còn lại chuyển sang dữ liệu nhưng mẫu dùng chúng vẫn ở trong code, nên không làm giảm số vị trí.
- `test_regex_validator.py` kiểm từng vị trí mất và thêm. `test_regex_3d.py` được ghim vào `68ca5f56`, số kỳ vọng giữ nguyên.

## 6. Phát hiện ngoài phạm vi (chưa sửa)

1. **Draft v4 có loại chỗ ở chung chung bị mất phần v4.** Khi model báo "khách sạn" là loại chỗ ở, `withoutGenericTypes` dựng lại draft mà
   không mang theo phần v4. Giá, phép cộng/trừ, phần sửa lại và tham chiếu trong draft đó mất. Nếu draft có ngày dạng thứ trong tuần hoặc
   ngày của tháng sau, `validate` ném `NullPointerException`; lời gọi ở `AgentOrchestrator` chỉ bắt `ProviderException` và
   `IllegalArgumentException`. Bộ sinh gặp 37 và 77 lần ở hai seed.
2. **`validate` có thể ném `IllegalArgumentException`** với cụm như "nghìn phòng" (`Invalid tens`). Orchestrator chuyển thành `MODEL_MALFORMED`,
   nên không áp gì.
3. **Phép so "gọi thẳng validator" của đợt 3d chỉ so nguồn gốc của tiêu chí, không so giá trị**, vì `Slot.toString` ẩn giá trị. Bộ sinh mới so cả giá trị.
4. Mục OTHER có chữ số nằm sau U+2028 hoặc U+0085 không được `mentionsDate` coi là số. Giữ nguyên như master.

## 7. Gate và kiểm thử

| Gate | Kết quả | Ghi chú |
|---|---|---|
| M1 bốn phép so với dữ liệu đã ghi | Đạt | 0 khác biệt |
| M2 bộ sinh, hai seed | Đạt | 0 khác biệt; ít nhất 80 mẫu mỗi mã |
| M3 bẫy | Đạt | 14/14 |
| M4 không bỏ luật, giữ thứ tự và mã | Đạt | Mục 5 |
| M5 không đổi kỳ vọng test cũ | Đạt | Chỉ ghim `test_regex_3d.py`; `NluVocabularyTest` thêm 6 danh sách mới |
| M6 inventory | Đạt | 215, nhóm C 33 |
| M7 test và CI | Test ở máy đạt | Kết quả CI xem ở PR |

- `ai-agent-service`: 1 643 test, 0 lỗi, 49 bỏ qua. `ai-agent-eval`: 677 test, 0 lỗi, 6 bỏ qua.
- `test_regex_batch2`, `c1`, `c2`, `3c`, `3d`, `validator`: đạt. `test_regex_3b.py` lỗi sẵn trên master, không sửa.
- Boot jar: file từ vựng đúng thì khởi động được; bỏ bất kỳ danh sách nào trong 6 danh sách mới thì thoát mã 1.
- **Docker image: chưa kiểm được.** Docker Desktop lỗi khi khởi động vì file `engine.sock` cũ của chính nó. Bằng chứng thay thế: file trong
  boot jar, thứ mà image đóng gói, trùng từng byte với file nguồn, và `.dockerignore` không loại file này.

## 8. Regex còn lại sau Phase 10

| Nhóm | Ý nghĩa | Master | Sau |
|---|---|---:|---:|
| A | Định dạng: ngày, số, tiền, chuẩn hoá | 91 | 88 |
| B | An toàn: PII, preflight, định danh, kiểm span | 81 | 78 |
| C | Hiểu cách nói | 33 | 33 |
| D | Từ vựng | 1 | 1 |
| E | Bản vá theo ca của validator | 23 | 14 |
| I | Hạ tầng | 1 | 1 |
| | **Tổng** | **230** | **215** |

Một phần thay đổi giữa A, B và E là do vị trí dùng chung được xếp vào nhóm của nơi chứa nó.

### 33 vị trí nhóm C

ID là ID của audit bước 1. "Chưa xét" nghĩa là chưa báo cáo nào đánh giá riêng vị trí đó hoặc nêu lý do cụ thể để giữ.

| # | ID | Vị trí | Làm gì | Vì sao còn |
|---:|---|---|---|---|
| 1 | R076 | `ReadIntentRouting:13` | "tìm / có / cho xem khách sạn…" → xem danh sách | Chưa xét (ngoài phạm vi đợt 2) |
| 2 | R077 | `ReadIntentRouting:14` | Loại câu hỏi phòng, đặt phòng, so sánh khỏi đường trên | Chưa xét (ngoài phạm vi đợt 2) |
| 3 | R103 | `VietnameseContextResolver:28` | "đổi ngày sang…" | An toàn: giữ phòng đang chọn và kiểm lại phòng khi đổi ngày (3b) |
| 4 | R107 | `VietnameseContextResolver:33` | Bỏ mệnh đề "trong khi lượt cũ đang tải" | An toàn: thuộc đường R103 (3b) |
| 5 | R108 | `VietnameseContextResolver:35` | "vẫn phòng này nhưng…" | An toàn: quyết định có giữ lựa chọn hay không (3b) |
| 6 | R113 | `VietnameseContextResolver:70` | Tách mệnh đề khi đổi ngày | An toàn: chặn ngày không hợp lệ (3b) |
| 7 | R121 | `VietnameseContextResolver:109` | "đúng rồi", "giữ nguyên" | An toàn: không được coi là xác nhận nhóm khách (3b) |
| 8 | R123 | `VietnameseContextResolver:122` | Tách mệnh đề của cả câu | An toàn: đường R103 còn dùng (3b) |
| 9 | R130 | `VietnameseExtraction:146` | "N người" → thiếu nhóm khách | Chưa xét; chỉ chạy ở đường offline cũ |
| 10 | R131 | `VietnameseExtraction:147` | "nơi nào đó" → thiếu điểm đến | Chưa xét; chỉ chạy ở đường offline cũ |
| 11 | R132 | `VietnameseExtraction:161` | "chỗ nghỉ" → "khách sạn" | Chưa xét |
| 12 | R133 | `VietnameseExtraction:162` | Bỏ "cho đoàn" | Chưa xét |
| 13 | R134 | `VietnameseExtraction:162` | "vào ngày" → "ngày" | Chưa xét |
| 14 | R137 | `VietnameseExtraction:167` | "so sánh giá hai khách sạn đầu tiên" → câu chuẩn | Chưa xét |
| 15 | R138 | `VietnameseExtraction:169` | "phòng này còn phòng không" → câu chuẩn | Chưa xét |
| 16 | R153 | `VietnameseParser:36` | "cuối tuần", "tháng sau", "ngày kia" → hỏi lại | Chưa xét |
| 17 | R154 | `VietnameseParser:49` | "mình muốn tìm (một)…" | An toàn: gỡ thì "một phòng" bị đọc thành `rooms = 1` (3c) |
| 18 | R161 | `VietnameseParser:51` | "bỏ giới hạn giá / số sao" | Chưa xét (3c giữ theo phạm vi) |
| 19 | R164 | `VietnameseParser:57` | "chưa biết ngày, giá tham khảo của X" | **Đã probe trượt**: 0/6 (3c) |
| 20 | R166 | `VietnameseParser:60` | "tìm ở X thay vì Y" | Hai địa danh gây lỗi trước khi tới model (3c) |
| 21 | R168 | `VietnameseParser:65` | Từ báo ý định chỉnh tiêu chí | Chưa xét (3c giữ theo phạm vi) |
| 22 | R169 | `VietnameseParser:66` | Từ báo ý định khám phá | Chưa xét (3c giữ theo phạm vi) |
| 23 | R170 | `VietnameseParser:67` | Từ báo ý định tìm | Chưa xét (3c giữ theo phạm vi) |
| 24 | R171 | `VietnameseParser:70` | "N người" → hỏi lại | An toàn: chống đọc sai nhóm khách (audit) |
| 25 | R175 | `VietnameseParser:78` | "không cần / không phải N" | An toàn: thiếu nó, "không cần 4 sao" có thể thành lọc 4 sao (3c) |
| 26 | R176 | `VietnameseParser:80` | "không cần / không muốn" | An toàn: như R175 (3c) |
| 27 | R177 | `VietnameseParser:80` | "không cần bộ lọc giá / số sao…" | An toàn: như R175 (3c) |
| 28 | R180 | `VietnameseParser:89` | "tìm ở X thay vì Y", phần đọc điểm đến | Như R166 (3c) |
| 29 | R186 | `VietnameseParser:108` | Bỏ một tiêu chí theo tên | Chưa xét |
| 30 | R195 | `VietnameseParser:137` | "không có trẻ em" → 0 trẻ em | Chưa xét |
| 31 | R196 | `VietnameseParser:138` | "N người" → hỏi lại | An toàn: như R171 (audit) |
| 32 | R204 | `VietnameseParser:175` | Xoá phần số khách và sao đã đọc | An toàn: để kiểm phần còn thừa (audit) |
| 33 | R206 | `VietnameseParser:177` | Xoá phần giá, bỏ lọc, đổi ngày đã đọc | An toàn: để kiểm phần còn thừa (audit) |

Tổng: 14 vị trí giữ vì an toàn, 1 đã probe trượt, 2 vì lỗi hai địa danh, 16 chưa xét. Không vị trí nào giữ chỉ vì định dạng.
