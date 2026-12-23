# Phase 10 — Bước 3 (đợt 3d): chuyển từ vựng NLU ra file dữ liệu

Ngày 2026-12-23. Nhánh `refactor/agent-nlu-vocabulary-data`, tạo từ `origin/master` `69a0535f` (merge PR #77).
Đây là refactor thuần: không câu nào đổi kết quả. 0 request Gemini.

## Kết luận ngắn

- Năm danh sách từ trong code Java nay nằm ở `ai-agent-service/src/main/resources/nlu/vietnamese-vocabulary-v1.json`, nguyên văn,
  đúng thứ tự. Lớp `NluVocabulary` nạp file một lần từ classpath.
- **0 khác biệt** so với master ở cả bốn phép so sánh (mục 2).
- **Inventory 236 → 230, nhóm C 34 → 33.** Đây là **chuyển chỗ từ vựng**, không phải giảm lượng luật: hệ thống vẫn dùng đủ các từ đó
  để hiểu câu.
- File thiếu hoặc hỏng thì service không khởi động.

## 1. Đã chuyển gì

| Danh sách trong file | Số từ | ID cũ | Cách khớp (giữ nguyên) |
|---|---:|---|---|
| `destinations` | 8 | R237, R034 | Nguyên cụm, có dấu trong file |
| `fillers` | 25 | R235 | So nguyên từng từ; parser và validator dùng chung |
| `unsupportedCriteria` | 8 | R174, R129 | **Chuỗi con, không có ranh giới từ** (`String.contains`) |
| `guestGroups` | 6 | R039 | Nguyên cụm, thứ tự có nghĩa |
| `soloGuests` | 2 | R040 | Nguyên cụm, thứ tự có nghĩa |

- Khớp nguyên cụm dùng chung `NluVocabulary.wholePhrase`.
- `DestinationLabels.reviewedDefaults()` nay trả một bản bất biến dùng chung. Trước đây mỗi lần gọi tạo bản mới và biên dịch lại 8 mẫu.
- **R129** là bản sao của R174 trong `VietnameseExtraction.corroborate`. Riêng biểu thức thì không tương đương: `matches(".*…")` không
  khớp khi giữa câu có ký tự U+2028. Nhưng nhánh chứa nó không bao giờ chạy tới: câu parser hỏi lại phải là CLARIFY hoặc COMPARISON,
  và cả hai đã trả về trước đó. Vì vậy trỏ về danh sách chung không đổi kết quả nào. Test `extractionCopyIsNeverReached` kiểm điều này.

## 2. So sánh với master `69a0535f`

| Phép so | Đã so | Khác biệt |
|---|---|---:|
| Danh sách | 5 danh sách, cả nội dung lẫn thứ tự; giá trị kỳ vọng viết thẳng trong test | 0 |
| Hàm khớp | 40 048 chuỗi (5 608 từ dataset, còn lại sinh tự động với seed cố định), mỗi chuỗi so dạng gốc và dạng chuẩn hoá | 0 |
| Dry run DET | 43 bộ, 2 135 ca, 3 189 lượt | 0 |
| Dry run HYBRID v4 | 43 bộ, 2 135 ca, 3 189 lượt | 0 |
| Phát lại hội thoại với output model đã ghi (C2 và 3c) | 2 459 ca, 3 662 lượt | 0 |
| Gọi thẳng validator với output đã ghi | 2 368 output, mỗi output với 2 trạng thái tiêu chí (4 736 lần) | 0 |

- Hàm khớp: so cả vị trí và đoạn khớp của `PEOPLE`, `ALONE` và điểm đến. Số chuỗi có khớp lần lượt là 26 551, 15 081 và 26 918; tiêu
  chí chưa hỗ trợ là 23 191.
- Mỗi lượt so toàn bộ kết quả: trạng thái, câu trả lời, tiêu chí, thẻ, lựa chọn, đường đi và số lần gọi model. Chỉ bỏ thời gian chạy.
  Danh sách vi phạm của bộ chấm được sắp xếp trước khi so, vì chạy master hai lần thứ tự của nó cũng đã khác nhau.
- Kết quả từng lượt chỉ ở máy (`ai-agent-eval/.local/vocabulary-3d`), không commit.

## 3. File hỏng

- Test nạp 21 kiểu file hỏng: rỗng, sai JSON, khoá lạ, khoá lặp, thiếu hoặc sai `version`, thiếu danh sách, danh sách rỗng, từ trống,
  từ trùng, từ không chuẩn hoá… Kiểu nào cũng báo lỗi. Thiếu hẳn file có test riêng.
- Chạy thật boot jar: file đúng thì khởi động được; thiếu file hoặc danh sách rỗng thì `Application run failed`, thoát mã 1.
- Không có biến môi trường, thư mục ngoài hay Config Server nào ghi đè được file.

## 4. Inventory

| | Vị trí | Nhóm C |
|---|---:|---:|
| Master | 236 | 34 |
| Rời khỏi code: R034, R039, R040, R174, R235, R237, R129 | −7 | −1 |
| Thêm: `NluVocabulary.wholePhrase` | +1 | 0 |
| **Sau đợt này** | **230** | **33** |

Có sửa `regex_inventory.py`: script đếm R237 theo tên hàm `reviewedDefaults()` nên vẫn tính dù danh sách đã rời đi. Nay chỉ đếm khi danh
sách còn nằm trong file Java. Cũng thêm dòng phân loại nhóm D cho mẫu dùng chung. Số đếm của master vẫn là 236.

## 5. Thêm một từ mới

1. Thêm từ vào đúng danh sách trong file JSON: chữ thường, không dấu, một dấu cách giữa các từ. Riêng `destinations` viết có dấu.
2. Từ chỉ đi một mình phải có ở cả `soloGuests` và `guestGroups`.
3. `unsupportedCriteria` khớp chuỗi con, nên từ ngắn dễ dính vào từ khác. Validator có danh sách riêng `KNOWN_UNSUPPORTED`, cần xem lại
   cùng lúc.
4. Sửa giá trị kỳ vọng trong `NluVocabularyTest` và số từ trong `test_regex_3d.py`, chạy lại dry run, rồi mở PR. Thêm từ là đổi hành vi.

## 6. Kiểm chứng

- Service 1 632 test, eval 671 test: **0 trượt**; bỏ qua 49 và 6 test tích hợp cần bật cờ. Không test cũ nào đổi kỳ vọng.
- `test_regex_batch2/c1/c2/3c/3d.py`: đạt. `test_regex_3c.py` được ghim vào `69a0535f`, số đếm giữ nguyên.
- `test_regex_3b.py` đã trượt sẵn trên master, không sửa.
- Chưa chạy trong Docker hay với backend thật.

## 7. Phát hiện ngoài phạm vi (chưa sửa)

- Nhánh cuối của `VietnameseExtraction.corroborate` (giải thích tiêu chí chưa hỗ trợ và giá chưa rõ) là code chết, có thể xoá ở đợt sau.
- `KNOWN_UNSUPPORTED` của validator gần giống `unsupportedCriteria` nhưng không trùng: có thêm "be boi", "yen tinh", "khong phai".
  Thuộc bước gộp validator.
- `GeminiEvidenceEvaluation.candidate()` băm mã nguồn của `VietnameseParser`, `DestinationLabels`… nhưng không băm file từ vựng. Công cụ
  cũ này sẽ không nhận ra khi chỉ file từ vựng đổi.
