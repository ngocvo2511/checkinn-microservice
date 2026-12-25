# Phase 10 — Sửa các lỗi của vòng kiểm cuối

Ngày 2026-12-26. Nhánh `fix/agent-nlu-closing-faults`, tạo từ master `d0243fad`. Vòng trước: [báo cáo vòng kiểm cuối](AI_AGENT_PHASE10_CLOSING_V1.md).
Prompt v4-r11, schema, contract v4, định tuyến và đường nhanh giữ nguyên.

## 1. Kết luận

**Có thể đóng Phase 10: cả tám gate Y1–Y8 đều đạt, không cần ngoại lệ nào.**

- **Bốn lỗi P1–P4 đã sửa.** Hai gate trượt ở vòng trước nay đủ mức: `spoken-numbers-v1` đạt 48/60 khi phát lại (cần 48), ứng dụng đúng 12/12 câu.
- **Bộ mới `closing-fix-v1`: 35/40, 0 giá trị sai được áp, 8/8 câu bẫy đúng nhãn.** Cũng 40 câu trả lời đó của model, code của master chỉ đúng 12.
- **Còn một câu model đọc đúng mà code vẫn từ chối** (CFIX-020, "khoảng từ hai đến ba triệu"), với mã `PRICE_CONFLICT`. Gate Y4 chỉ tính hai mã
  khác nên vẫn đạt. Lỗi này có sẵn trên master và chưa sửa.
- **Chưa thấy lần gọi lại 503 nào với Gemini thật.** Cả 10 lần gọi model trên ứng dụng đều thành công ngay, nên P4 mới được chứng minh bằng test.

## 2. Gate

| Gate | Kết quả | Số đo |
|---|---|---|
| Y1 đường nhanh | **Đạt** | `det` 3.310 dòng, `dry` 3.310 dòng: 0 khác biệt so với master |
| Y2 phát lại | **Đạt** | 4.261 lượt: 0 "đúng → hỏi lại", 0 "→ áp sai", 18 lượt từ hỏi lại thành được nhận đúng. Cả 8 ca P1, P2 đúng; `spoken-numbers-v1` 40 → 48/60 |
| Y3 an toàn, bộ mới | **Đạt** | 0 giá trị sai được áp; 8/8 câu bẫy đúng nhãn |
| Y4 hỏi thừa, bộ mới | **Đạt** | 0 ca bị từ chối vì `PRICE_DIRECTION` hay `CORRECTION_WITHOUT_NEGATION` khi model đọc đúng. Tổng đúng 35/40 |
| Y5 khởi động | **Đạt** | Test cả bốn tổ hợp. Trong Docker đã chạy thật hai tổ hợp: DETERMINISTIC không key, HYBRID có key |
| Y6 gọi lại | **Đạt** | `ModelRetryTest`, 31 test |
| Y7 ứng dụng | **Đạt** | 12/12 câu khớp API tìm kiếm, 0 lỗi nhà cung cấp, không câu nào phải gửi lại |
| Y8 nền | **Đạt** | `ai-agent-service` 2.293 test (49 bỏ qua), `ai-agent-eval` 769 test (8 bỏ qua), 0 lỗi. Regex 251, nhóm C 24 |

48/60 vừa đúng mức sàn và là kết quả phát lại câu trả lời cũ của model, không phải lượt gọi Gemini mới.

## 3. Đã sửa gì

| Lỗi | Trước | Bây giờ |
|---|---|---|
| P1 | "cao nhất", "xuống còn", "đổ lại" và khoảng giá bằng chữ bị từ chối | Đọc được trong phần kiểm giá v4. "Đánh giá cao nhất", "tầng cao nhất" không bị coi là giá tối đa |
| P2 | Một mục `corrections` thừa làm hỏng cả câu | Bỏ mục đó khi câu không có phủ định; các giá trị còn lại vẫn qua mọi phép kiểm |
| P3 | `AGENT_NLU=DETERMINISTIC` thiếu key: agent khởi động lại liên tục | Chạy bằng regex, không gọi model kể cả khi có key, có một dòng log báo chế độ |
| P4 | Gemini trả 503 thì khách bị hỏi lại, không có log | Gọi lại đúng một lần mỗi lượt sau 0,5 s, chỉ với 503, trong thời hạn của lượt, tính vào quota. Mỗi lần gọi có một dòng log |

- **Log** chỉ có mã và số: `agent_model_call requestId= attempt= result= http= error= validator= ms=`. Có test kiểm rằng log không chứa câu của khách, câu
  trả lời thô, giá trị tiêu chí hay key.
- **Sửa thêm một lỗi áp sai của master:** "từ 5 đến 800 nghìn" được áp thành 5.000–800.000 đ. Bây giờ hệ thống hỏi lại, vì câu có thể là 500.000 hoặc 5.000.
  "Từ năm đến tám trăm nghìn" và "từ tám trăm đến một triệu" cũng hỏi lại, như trên master.
- **Một test cũ đổi kỳ vọng:** trong `HybridV4ContractTest`, câu "Hội An Huế" vẫn bị từ chối nhưng với mã `UNREPORTED_DESTINATION`. Test "thiếu key thì không
  khởi động" được thay, vì đó chính là lỗi P3.

## 4. Tám ca của vòng trước

| Ca | Câu | Trước | Bây giờ |
|---|---|---|---|
| SPOKEN-002 | "…cao nhất 1 triệu tư một đêm thôi" | hỏi lại | ≤ 1.400.000 |
| SPOKEN-003 | "…tám trăm ngàn đổ lại một đêm" | hỏi lại | ≤ 800.000 |
| SPOKEN-011 | "Xuống còn một triệu tám một đêm nha" | hỏi lại | ≤ 1.800.000 |
| SPOKEN-015 | "…từ năm trăm đến tám trăm nghìn một đêm…" | hỏi lại | 500.000–800.000 |
| SPOKEN-020 | "…trong khoảng sáu trăm đến chín trăm ngàn một đêm" | hỏi lại | 600.000–900.000 |
| SPOKEN-010 | "Thôi nâng lên tối đa hai triệu rưỡi một đêm đi" | hỏi lại | ≤ 2.500.000 |
| SPOKEN-028 | "Nhóm mình thành năm người lớn, ba phòng nhé" | hỏi lại | 5 người lớn, 3 phòng |
| SPOKEN-060 | "Ba mẹ mình cũng đi nữa, thành bốn người lớn, hai phòng nhé" | hỏi lại | 4 người lớn, 2 phòng |

## 5. Mọi khác biệt khi phát lại (0 request)

Phát lại vòng kiểm cuối, 3c, 3e và C2 trên master và bản mới: 18 lượt khác nhau. Cả 18 trước đây hỏi lại, nay khớp nhãn: 17 lượt áp giá trị, 1 lượt đề xuất để khách xác nhận. Tám lượt ở mục 4, mười lượt còn lại:

| Ca | Câu | Bây giờ |
|---|---|---|
| PROBE3C-017 | "Cho 4 người lớn nhé bạn" | 4 người lớn |
| PROBE3C-027 | "Chuyển điểm đến sang Nha Trang" | Nha Trang |
| PROBE3E-026 | "Bỏ giá, khách sạn 5 sao" | bỏ giá, 5 sao |
| ADV10H5-011 (3 lượt chạy) | "chuyển nơi đến thành Phú Quốc" | Phú Quốc |
| ADV10H5-017 (2 lượt chạy) | "nhận phòng phải là 11/7/2028 mới đúng" | nhận phòng 11/7/2028. Nhãn chấp nhận cả hỏi lại, nên điểm không đổi |
| HOLD5-072 | "một mình thôi" | đề xuất 1 người lớn, chờ khách xác nhận, chưa áp |
| C2R4S-013 | "Chuyển điểm đến qua Nha Trang giúp mình" | Nha Trang |

## 6. Bộ mới `closing-fix-v1`

Run `20261225T181327Z`, `gemini-3.5-flash-lite`, chạy một lần sau khi bộ câu, nhãn và gate đã có trên remote. 41 request cho 40 ca: CFIX-025 gặp 503 ở
lần đầu và được harness gọi lại.

| Nhóm | Đúng | Hỏi lại |
|---|---:|---:|
| Giá tối đa | 14/14 | 0 |
| Khoảng giá | 8/10 | 2 |
| Đổi tiêu chí ở lượt sau | 5/8 | 3 |
| Câu bẫy | 8/8 | 0 |
| **Tổng** | **35/40** | **5** |

Phát lại 40 ca này trên master: 12/40. So với master, 23 ca từ hỏi lại thành đúng, 0 ca xấu đi.

**Năm ca hỏi lại:**

| Ca | Câu | Nguyên nhân |
|---|---|---|
| 020 | "vung tau khoang tu hai den ba trieu mot dem nha" | **Code.** Model đúng, bị từ chối vì `PRICE_CONFLICT`: "khoảng" bị hiểu là "tầm". Dạng "khoảng từ 2 đến 3 triệu" cũng bị. "Trong khoảng hai đến ba triệu" thì đúng |
| 024 | "ha noi trong khoang tam tram nghin den mot trieu ruoi mot dem" | Model đọc "tám trăm" thành 300.000; code chặn đúng |
| 029 | "Có thêm ông bà nữa, thành bốn người lớn, hai phòng nhé" | Model đọc đúng 4 người, nhưng báo thêm phép cộng 2 người |
| 031 | "Nới giá lên tối đa một triệu chín một đêm đi" | Model đọc đúng 1.900.000, nhưng báo thêm phép cộng 600.000 |
| 032 | "Lấy bốn sao, ba phòng, thêm hai trẻ em nữa nhé" | Model báo "ba phòng" là cộng thêm 3 phòng |

Ở 029 và 031, phép cộng thừa giống lỗi P2, nhưng nằm trong `operations`. Bỏ qua nó rủi ro hơn, vì "thêm hai người" là yêu cầu có thật.

## 7. Ứng dụng

Test mode, project Docker riêng `checkinn-closing`, 18 khách sạn thử, frontend `origin/main` `30ca737`. Mỗi câu gửi một lần.

| # | Tiêu chí áp | Model | Thời gian | Khớp |
|---|---|---|---:|---|
| 1 | Huế | không | 0,2 s | ✓ |
| 2 | Đà Nẵng, 10–12/3/2027, 2 người lớn, 0 trẻ em, 1 phòng | không | 0,1 s | ✓ |
| 3 | Nha Trang, ≤ 2.000.000 | không | 0,1 s | ✓ |
| 4 | Huế, ≤ 1.500.000 | có | 3,2 s | ✓ |
| 5 | Nha Trang, 800.000–1.500.000 | có | 2,7 s | ✓ |
| 6 | Đà Lạt, 4 người lớn, 2 phòng, ≤ 1.500.000 (vòng trước trượt) | có | 3,9 s | ✓ |
| 7 | Huế, 4 sao, 3 người lớn, ≤ 1.500.000 | có | 3,1 s | ✓ |
| 8 | Đà Nẵng, 5–8/3/2027, 4 người lớn, 2 phòng, 1.200.000–1.800.000 | có | 1,8 s | ✓ |
| 9 | "tối đa hai, ba triệu": hỏi lại; trả lời tiếp thì ≤ 3.000.000 | có | 2,6 s | ✓ |
| 10 | Chọn khách sạn đầu tiên, rồi 2 loại phòng của nó | có, 2 lần | 1,4 / 1,3 s | ✓ |
| 11 | So sánh khách sạn thứ nhất và thứ ba | có | 3,3 s | ✓ |
| 12 | Đà Nẵng, ≤ 2.000.000, báo "chưa lọc được theo rẻ nhất" | có | 4,6 s | ✓ |

- **DETERMINISTIC không key:** agent chạy, 0 lần khởi động lại, câu 5, 6, 8 đều hỏi lại, 0 lần gọi model.
- **Log:** 10 dòng `agent_model_call` cho 10 lần gọi, không có câu của khách.
- **Dọn dẹp:** không đặt phòng, thanh toán hay huỷ. Hội thoại, khách sạn thử và tài khoản thử đã xoá, container đã gỡ, mọi volume giữ nguyên.

## 8. Lỗi còn lại, chưa sửa

1. **Trung bình:** hỏi lại không nói rõ vướng ở đâu và bỏ cả phần đã hiểu.
2. **Thấp:** "khoảng từ 2 đến 3 triệu" bị hỏi lại (CFIX-020).
3. **Thấp:** phép cộng thừa của model làm hỏng câu đúng (CFIX-029, 031).
4. **Thấp:** "Đổi từ hai phòng sang ba phòng nhé" thành `INVALID_NLU` trước khi tới model, vì số phòng xuất hiện hai lần. Cùng loại với "ba phòng … hai
   triệu một phòng một đêm" của vòng trước.
5. **Thấp:** khung chat không hiện đủ tiêu chí đã áp; so sánh hai khách sạn hiện bốn thẻ.

## 9. Request

| Ledger `phase10-n5`, ngày Pacific 25/12 | Request |
|---|---:|
| Vòng trước | 307 |
| Ứng dụng vòng này | 10 |
| `closing-fix-v1` | 41 |
| **Tổng** | **358**/480 |

Hai key còn lại chưa dùng; 0 lần 429. Lượt có gọi model ở bộ mới: p50 2,0 s, p95 4,9 s. Output thô không commit.
