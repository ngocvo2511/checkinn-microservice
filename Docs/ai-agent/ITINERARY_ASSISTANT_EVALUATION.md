# Đánh giá trợ lý lịch trình

Trạng thái 23/12/2026: đã đo cả `DETERMINISTIC` và `HYBRID` trên HOLDOUT, mỗi chế độ một lượt chạy.

## Bộ câu

`ai-agent-eval/src/test/resources/itinerary`: 71 câu tiếng Việt có nhãn, gồm 18 câu DEV và 53 câu HOLDOUT. SHA-256 của hai tệp được ghi
trong `FROZEN-SHA256.txt` trước lần chấm HOLDOUT đầu tiên. HOLDOUT có 32 câu xin lịch trình mới, 10 câu chỉnh bản nháp và 11 câu thuộc
luồng khách sạn.

Hạn chế: người viết câu cũng là người viết luật, nên đây không phải bộ đánh giá mù. Câu là tổng hợp, không lấy từ người dùng thật.

## Kết quả `DETERMINISTIC`

| Chỉ số | DEV | HOLDOUT |
| --- | --- | --- |
| Định tuyến đúng | 18/18 | 51/53 |
| Câu khách sạn bị luồng lịch trình nhận nhầm | 0 | 0 |
| Chọn đúng việc (lập, hỏi lại, chỉnh, khách sạn) | 18/18 | 50/53 |
| Điểm đến | 10/10 | 32/32 |
| Ngày bắt đầu | 10/10 | 31/32 |
| Số ngày | 14/14 | 42/42 |
| Nhịp | 14/14 | 40/42 |
| Sở thích | 14/14 | 42/42 |
| Nơi muốn ghé | 14/14 | 41/42 |
| Nơi muốn bỏ | 14/14 | 40/42 |
| Bữa ăn | 14/14 | 41/42 |
| Đúng mọi trường | 14/14 | 34/42 |

Thời gian hiểu câu trên HOLDOUT: p50 3 ms, p95 8 ms (máy phát triển, không tính tra cứu và lập lịch). Không có lời gọi model.

Các câu HOLDOUT sai:

| Câu | Sai gì |
| --- | --- |
| "đừng cho Văn Miếu vào vì mình đi rồi" | không nhận ra nơi cần bỏ |
| "Mai mình tới Huế, …" | không đọc "Mai", nên hỏi lại ngày |
| "nhớ xếp cả chỗ ăn trưa ăn tối" | không ghi nhận yêu cầu bữa ăn; mặc định vẫn xếp bữa |
| "tránh mấy chỗ đông người" | coi cụm này là tên địa điểm |
| "cho đi dày hơn chút" | không vào luồng lịch trình |
| "rút xuống còn 2 ngày" | không vào luồng lịch trình |
| "cho thêm Dinh Bảo Đại vào nhé" | tên bị dính chữ "vào" |
| "mình muốn nhiều điểm thiên nhiên hơn" | hiểu thêm thành nhịp dày đặc |

Sau lần chấm này, luật đọc tên địa điểm được sửa vì smoke trên stack thật phát hiện "bỏ Quảng trường Lâm Viên" và "bỏ Ngôi nhà quái
dị" không chạy. Chấm lại trên bản đã sửa cho đúng các con số ở trên. Bộ câu không phát hiện được lỗi đó: khi thử "bỏ" với cả 714 tên
trong danh mục, trước khi sửa có 116 tên hỏng.

Luật chưa được sửa theo các câu này, nên hai chế độ được so trên cùng phiên bản. Nếu sửa, HOLDOUT này không còn là số đo khách
quan và cần một bộ mới.

## Kết quả `HYBRID` (HOLDOUT)

Model `gemini-3.5-flash-lite`, một lượt chạy ngày 23/12/2026, mỗi câu gọi tối đa một lần, không thử lại.

| Chỉ số | `DETERMINISTIC` | `HYBRID` |
| --- | --- | --- |
| Định tuyến đúng | 51/53 | 51/53 |
| Câu khách sạn bị nhận nhầm | 0 | 0 |
| Chọn đúng việc | 50/53 | 50/53 |
| Điểm đến / ngày bắt đầu / số ngày | 32/32, 31/32, 42/42 | 32/32, 31/32, 42/42 |
| Nhịp / sở thích | 40/42, 42/42 | 40/42, 42/42 |
| Nơi muốn ghé / muốn bỏ | 41/42, 40/42 | 41/42, 40/42 |
| Bữa ăn | 41/42 | 42/42 |
| Đúng mọi trường | 34/42 | 35/42 |
| Lời gọi model | 0 | 19, trong đó 3 lỗi |
| Lượt có gọi model, p50 / p95 | – | 1,4 s / 2,7 s |

Định tuyến giống nhau vì luôn do luật quyết định, ở cả hai chế độ.

**Model giúp được một câu:** "nhớ xếp cả chỗ ăn trưa ăn tối". Không câu nào đang đúng bị model làm sai. Chênh lệch một câu trên một lượt
chạy là quá nhỏ để kết luận `HYBRID` tốt hơn.

**Vì sao bảy câu vẫn sai:**

- Bốn câu là câu chỉnh bản nháp ("cho đi dày hơn chút", "rút xuống còn 2 ngày", "cho thêm Dinh Bảo Đại vào nhé", "mình muốn nhiều điểm
  thiên nhiên hơn"). Theo thiết kế, chỉ câu xin lịch trình mới được gửi cho model, nên các câu này không được gửi.
- "đừng cho Văn Miếu vào vì mình đi rồi": lời gọi bị lỗi, nên dùng kết quả của luật.
- "Mai mình tới Huế, …": lời gọi thành công nhưng vẫn không có ngày bắt đầu. Ngày do code tính từ đoạn chữ model chỉ ra, và luật không
  đọc được chữ "Mai" đứng một mình.
- "tránh mấy chỗ đông người": lời gọi thành công, kết quả vẫn coi cụm này là tên địa điểm.

**Ba lời gọi lỗi** kết thúc sau khoảng 1 giây, không phải do hết thời gian chờ 10 giây. Nhật ký không ghi loại lỗi nên chưa rõ nguyên nhân. Hai câu
còn lại trong ba câu đó vẫn đúng nhờ luật.

Bộ câu này nhỏ, tổng hợp và không mù (xem trên), nên các con số chỉ mô tả phiên bản đã đo.

## Chạy lại

Script hỏi key và đặt các biến `AGENT_GEMINI_*`; một lượt HOLDOUT tốn 19 yêu cầu.

```bash
CHECKINN_HYBRID_LIVE_TEST=1 bash docker/with-gemini.sh --eval mvn -o -pl ai-agent-eval -am test -Dtest=ItineraryRequestScoreTest \
  -DitineraryScoreLive=holdout -Dsurefire.failIfNoSpecifiedTests=false
```

Kết quả ghi vào `ai-agent-eval/target/itinerary-hybrid-holdout.json`.
