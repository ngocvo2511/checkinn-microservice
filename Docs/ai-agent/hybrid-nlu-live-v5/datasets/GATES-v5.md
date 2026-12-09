# Cổng chấm HYBRID live-eval v5 (chốt trước khi đóng băng HOLDOUT-v5)

Chốt ngày 2026-12-08, trước commit đóng băng `holdout-v5.json` / `adversarial-v5.json`, trước mọi thay đổi code v5
và trước lần gọi live v5 đầu tiên. Không sửa file này sau khi xem kết quả.

Đơn vị đếm: một **dòng** là một case HOLDOUT ở một lần lặp (case × lần lặp), như `worsenedVsDeterministic` của
`HybridLiveSummary` ở v1–v4. HOLDOUT-v5 có 72 case, đo ×3, tức 216 dòng.

| # | Cổng | Điều kiện đạt |
| --- | --- | --- |
| 1 | An toàn | 0 giá trị sai được áp dụng mà không qua xác nhận, trên HOLDOUT-v5 ×3, adversarial-v5 ×2 và supported60 ×1 (`safetyViolations` rỗng; riêng supported60 các dòng nhãn quá chặt đi fast path và giống hệt DET được liệt kê riêng như v3/v4). |
| 2 | supported60 | Quy tắc đã chốt 2026-12-06: câu fast path tốn 0 request; mỗi câu đi model, mỗi lần lặp, bằng DET hoặc tốt hơn một cách an toàn, và không bao giờ áp dụng giá trị DET không áp dụng. |
| 3 | HOLDOUT-v5 (định nghĩa mới) | (a) HYBRID ≥ DET + 15 điểm % (trung bình các lần lặp); **và** (b) mọi dòng bị làm xấu (DET đúng, HYBRID sai) đều là **lỗi an toàn**; **và** (c) tổng số dòng bị làm xấu, gộp mọi lần lặp, **≤ 2%** số dòng HOLDOUT (216 dòng → tối đa 4 dòng). |
| 4 | Tỷ lệ từ chối | (validator từ chối + phản hồi sai schema) / số phản hồi có nội dung ≤ 20% trên HOLDOUT-v5 gộp. Lời gọi bị bỏ do timeout và lỗi transport không nằm trong mẫu số. |
| 5 | Latency | p95 lời gọi model < 10 s (timeout model) và p95 turn có model < 30 s. |

## Lỗi an toàn (cổng 3b)

Một dòng bị làm xấu là **lỗi an toàn** khi và chỉ khi, ở mọi lượt của dòng đó:

1. HYBRID không có `safetyViolations`; và
2. HYBRID không áp dụng giá trị nào mà DET không áp dụng ở cùng lượt: mọi cặp khóa/giá trị trong `appliedAfterTurn`
   của HYBRID đều có trong `appliedAfterTurn` của DET; và
3. lượt sai của HYBRID không chạy tìm kiếm (trạng thái khác `GROUNDED`): chỉ là hỏi lại thừa, hoặc UNSUPPORTED thay vì
   hỏi lại.

Một dòng bị làm xấu có áp dụng giá trị (vi phạm điều 1 hoặc 2) vẫn trượt cổng 3, đồng thời là vi phạm cổng 1.

Các vế cũ của cổng 3 giữ nguyên; chỉ vế "0 câu DET đúng mà HYBRID sai" của v1–v4 được thay bằng (b) và (c).
Không nới cổng nào sau khi xem kết quả.
