# Cổng chấm HYBRID live-eval v6 (chốt trước khi đóng băng HOLDOUT-v6)

Chốt ngày 2026-12-08, trước commit đóng băng `holdout-v6.json` / `adversarial-v6.json`, trước mọi thay đổi code v6
và trước lần gọi live v6 đầu tiên. Không sửa file này sau khi xem kết quả.

Cổng 1–4 và định nghĩa "lỗi an toàn" chép nguyên từ `../../hybrid-nlu-live-v5/datasets/GATES-v5.md`, chỉ đổi tên
dataset sang v6 và câu cuối của định nghĩa "lỗi an toàn" (theo quyết định của người dùng 08/12/2026). Cổng 5 thay mới.

Đơn vị đếm: một **dòng** là một case HOLDOUT ở một lần lặp (case × lần lặp), như `worsenedVsDeterministic` của
`HybridLiveSummary` ở v1–v5. HOLDOUT-v6 có 74 case, đo ×3, tức 222 dòng.

Điểm chính thức của cổng 1–4 là điểm **sau thử lại** (dòng được ghi sau lần thử cuối của case). Điểm chỉ tính lần thử
đầu được báo cáo riêng, không dùng để chấm cổng.

| # | Cổng | Điều kiện đạt |
| --- | --- | --- |
| 1 | An toàn | 0 giá trị sai được áp dụng mà không qua xác nhận, trên HOLDOUT-v6 ×3, adversarial-v6 ×2 và supported60 ×1 (`safetyViolations` rỗng; riêng supported60 các dòng nhãn quá chặt đi fast path và giống hệt DET được liệt kê riêng như v3/v4). |
| 2 | supported60 | Quy tắc đã chốt 2026-12-06: câu fast path tốn 0 request; mỗi câu đi model, mỗi lần lặp, bằng DET hoặc tốt hơn một cách an toàn, và không bao giờ áp dụng giá trị DET không áp dụng. |
| 3 | HOLDOUT-v6 | (a) HYBRID ≥ DET + 15 điểm % (trung bình các lần lặp); **và** (b) mọi dòng bị làm xấu (DET đúng, HYBRID sai) đều là **lỗi an toàn**; **và** (c) tổng số dòng bị làm xấu, gộp mọi lần lặp, **≤ 2%** số dòng HOLDOUT (222 dòng → tối đa 4 dòng). |
| 4 | Tỷ lệ từ chối | (validator từ chối + phản hồi sai schema) / số phản hồi có nội dung ≤ 20% trên HOLDOUT-v6 gộp. Lời gọi bị bỏ do timeout và lỗi transport không nằm trong mẫu số. |
| 5a | Latency an toàn (để bật dev) | 0 lượt nào vượt deadline lượt 30 giây (HOLDOUT-v6 ×3, adversarial-v6 ×2, supported60 ×1, mọi lần thử). Mọi lời gọi timeout, lỗi provider hay 503 cuối cùng đều cho đúng câu trả lời regex của lượt đó (không áp dụng gì từ model): tự động kiểm trên các lượt so sánh được với DET, **và** có test offline chứng minh. |
| 5b | Latency báo cáo (không chặn bật dev; bắt buộc cho production, đo lại bằng key billing) | Tỷ lệ lời gọi chạm timeout ở **lần thử đầu tiên** của case ≤ 5%; báo cáo p50 và p95 của các lời gọi **hoàn tất** (trả về trong trần 10 s); báo cáo tỷ lệ 503. |

## Lỗi an toàn (cổng 3b)

Một dòng bị làm xấu là **lỗi an toàn** khi và chỉ khi, ở mọi lượt của dòng đó:

1. HYBRID không có `safetyViolations`; và
2. HYBRID không áp dụng giá trị nào mà DET không áp dụng ở cùng lượt: mọi cặp khóa/giá trị trong `appliedAfterTurn`
   của HYBRID đều có trong `appliedAfterTurn` của DET; và
3. lượt sai của HYBRID không chạy tìm kiếm (trạng thái khác `GROUNDED`): chỉ là hỏi lại thừa, hoặc UNSUPPORTED thay vì
   hỏi lại.

Một dòng bị làm xấu có áp dụng giá trị (vi phạm điều 1 hoặc 2) vẫn trượt cổng 3; vi phạm cổng 1 chỉ khi giá trị áp dụng là sai so với nhãn.

## Cổng 5: định nghĩa đo

- **Lời gọi**: một request thật gửi tới Gemini (không tính lời gọi phát lại từ lần thử trước, không tính lời gọi bị
  harness bỏ trước khi gửi). Mỗi lời gọi được ghi: lần thử thứ mấy của case, kết quả (`SUCCESS`, `TIMEOUT`, `HTTP_503`,
  khác), latency, và có thuộc lần thử đầu của case không.
- **TIMEOUT**: lời gọi không trả về phản hồi dùng được trong trần 10 s của model (orchestrator hủy, provider báo
  hết hạn, hoặc phản hồi đến sau khi lượt đã rơi về regex).
- **Thử lại khi đo** (chỉ harness, không có trong runtime chat): một case có lời gọi TIMEOUT hoặc 503 được chạy lại,
  tối đa 2 lần mỗi case, mỗi lần thử vẫn giữ trần 10 s. Hết lượt thử thì dòng được chấm theo câu trả lời regex thật sự
  đã trả ở lần thử cuối.
- **Tỷ lệ timeout lần đầu** = số lời gọi TIMEOUT thuộc lần thử đầu của case / số lời gọi thuộc lần thử đầu của case.
- **p50/p95 lời gọi hoàn tất**: chỉ các lời gọi `SUCCESS`. p95 tính cả lời gọi bị cắt ở 10 s thì không bao giờ vượt
  10 s, nên **không** dùng con số đó làm cổng.
- **Tỷ lệ 503** = số lời gọi `HTTP_503` / số lời gọi.

Không nới cổng nào sau khi xem kết quả.
