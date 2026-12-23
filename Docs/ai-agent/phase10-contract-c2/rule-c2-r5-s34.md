# C2-r5 · luật cho các bộ S3/S4 còn lại

Người dùng quyết định ngày 22/12/2026, ghi trước khi chạy.

Bản thử: v4-r11 page-shown (nhánh `feat/agent-nlu-model-selection`). Mỗi bộ chạy một lần, dry run trước, MAX_RETRIES=2, ERROR trên 5% thì bộ đó không kết luận.

| Bộ | C1 CORRECT / tổng | Ngưỡng (C1 − 2) |
|---|---|---:|
| read-coverage-v1 | 36 / 41 | 34 |
| supported60-v2 | 52 / 60 | 50 |
| compare-shift-holdout-v1 | 35 / 40 | 33 |
| holdout-v6 | 58 / 74 | 56 |
| adversarial-v6 | 14 / 14 | 12 |
| advanced-holdout-v2 | 87 / 99 | 85 |
| advanced-holdout-v1.1 | 88 / 99 | 86 |

1. Bộ đạt ngưỡng thì xong.
2. Bộ thấp hơn ngưỡng thì chạy master `189c00bc` cùng ngày Pacific trên bộ đó và áp luật `5ca828b7`: CORRECT của bản thử ≥ CORRECT của master − 2, và mỗi ca thua là câu hỏi lại. Vẫn trượt thì dừng và báo.
3. UNSAFE hoặc NEEDS_REVIEW mới (không có trong C1 và không thuộc ngoại lệ có tên) thì dừng.
4. Câu chọn hoặc lấy nhiều thẻ mà được trả so sánh chỉ đọc đúng các thẻ đó, không tạo lựa chọn, không ghi, không xác nhận, chấm theo MULTI_CARD_READ_ONLY và ghi chẩn đoán, không dừng.
5. advanced-holdout-v5 và holdout-v3/v4/v5 dùng kết quả cặp cùng ngày ngày 22/12/2026 thay cho so với C1 (quyết định của người dùng).
