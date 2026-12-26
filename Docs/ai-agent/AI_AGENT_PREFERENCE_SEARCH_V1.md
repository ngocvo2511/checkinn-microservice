# Tìm khách sạn theo mong muốn của khách

Ngày 2026-12-25, thử với Gemini thật ngày 2026-12-26 (mục 3). Nền: `master` `6be09ada`. Các bộ test chạy offline, **0 request Gemini**. Prompt `v4-r11` và schema gửi cho model không đổi. Đề xuất:
`openspec/changes/add-semantic-hotel-search/`.

## Kết luận ngắn

- Cờ `CHECKINN_AGENT_PREFERENCE_SEARCH_ENABLED` (mặc định tắt, cần contract v4). Khi bật, các ý như "yên tĩnh", "gần biển" không còn bị báo
  "chưa lọc được" mà thành câu truy vấn `q` của `search_hotels`. hotel-service xếp khách sạn theo mức phù hợp.
- **Cờ tắt:** toàn bộ test cũ đạt. Chỉ `FullSyntheticE2ETest` phải sửa, vì nó khoá mã băm của schema công cụ (mục 2).
- **Cờ bật:** 3 test cũ đổi kết quả, cả ba đúng chủ đích (mục 2).
- **Gemini thật:** 8 câu trong trình duyệt trên stack test, 8 request, đều đúng quy tắc (mục 3).
- **Chưa đo được:** không phát lại được output v4 thật của model, vì chúng nằm trong thư mục `.local/` không đưa vào Git và không có trên máy
  này.

## 1. Quy tắc

| Khách viết | Xử lý |
|---|---|
| Tiện nghi không có trong danh mục, khoảng cách ("yên tĩnh", "gần biển", "bàn làm việc") | Mong muốn |
| Ý chung như "nghỉ dưỡng" | Mong muốn, chỉ khi câu đó đã có lý do khác để tìm |
| Tiện nghi có trong danh mục ("hồ bơi") | Vẫn là bộ lọc cứng |
| Có chữ số, có ngày ("cách biển 500m") | Không thành mong muốn, vì xếp theo nghĩa không bảo đảm được con số |
| Phủ định ("không cần gần biển") | Không thành mong muốn |
| Sắp xếp ("rẻ nhất") | Vẫn báo là chưa áp dụng |
| Đặt phòng đã có, yêu cầu thao tác, câu hỏi về một khách sạn | Giữ quy tắc cũ, không tìm theo mong muốn |
| Số hoặc ngày model bỏ sót | Vẫn hỏi lại |

- Giữ tối đa 5 mong muốn, mỗi cái 2–100 ký tự, tổng tối đa 300. Lọc thêm thì giữ mong muốn cũ; đổi sang nơi khác thì bỏ.
- Đổi sang thành phố khác thì cũng bỏ mức giá cũ nếu câu mới không nêu giá, và câu trả lời nói rõ điều này. Áp dụng cả khi cờ tắt. Viết lại cùng
  thành phố không dấu, nêu điểm đến lần đầu hoặc nêu tên khách sạn thì vẫn giữ giá.
- Có mong muốn thì không bắt buộc có điểm đến.
- Câu trả lời nhắc lại đúng lời khách, nói rõ thứ tự là theo mức phù hợp và **chưa xác minh** từng ý. Mô tả và đánh giá của khách sạn không đi vào
  câu trả lời hay vào model.
- Mong muốn không được gửi kèm trong tiêu chí hiện tại của prompt, nên request gửi model giữ nguyên như trước.
- hotel-service trả 503 (`SEARCH_NOT_READY`, `SEARCH_BUSY`): tìm thường ngay trong cùng vòng và nói rõ chưa xếp theo mong muốn. Không có điểm đến
  thì hỏi điểm đến và giữ mong muốn cho lượt sau.
- Triển khai hotel-service trước ai-agent-service. Bản hotel-service cũ bỏ qua `q`, agent sẽ thấy cách sắp xếp không khớp và từ chối trả lời.

## 2. Kết quả test

| Bộ | Nền | Cờ tắt | Cờ bật |
|---|---|---|---|
| `ai-agent-service` | 2.239 test, 0 lỗi, 49 bỏ qua | 2.271 test (thêm 32 test mới), 0 lỗi, 49 bỏ qua | 3 test cũ đổi kết quả |
| `ai-agent-eval` | 767 test, 0 lỗi, 8 bỏ qua | 767, 0 lỗi, 8 bỏ qua | 767, 0 lỗi, 8 bỏ qua |

Cột "Cờ bật" đo trên một bản sao tạm có cờ mặc định bật, để mọi test cũ chạy qua đường mới. Hai test mới viết riêng cho trạng thái tắt cũng đổi, là
điều hiển nhiên nên không tính.

| Test đổi kết quả | Trước | Khi bật |
|---|---|---|
| `HybridV4ContractTest.supportedPartsApplyAndUnsupportedPartsAreListed` | "Đà Lạt có view hồ": áp Đà Lạt, báo "view hồ" chưa lọc được | "view hồ" là mong muốn |
| `HybridV4OrchestrationTest.onlyUnsupportedStaysUnsupported` | "chỗ nào có view núi đẹp": không hỗ trợ | "view núi" được lưu làm mong muốn |
| `HybridV4OrchestrationTest.secondTurnSendsTwoMaskedHistoryLinesAndTheUnsupportedPartIsNamed` | "chỗ nghỉ ở Sa Pa có view núi": báo chưa lọc được | Gửi `q`. Máy chủ giả của test này không hiểu `q` nên agent từ chối trả lời, đúng như bản hotel-service cũ |

`FullSyntheticE2ETest` khoá mã băm của `read-input-schemas.json`. File bằng chứng cũ giữ nguyên; test bỏ `q` ra khỏi schema hiện tại rồi so với mã
băm cũ, nên mọi thay đổi khác vẫn bị phát hiện.

Test mới: `PreferenceExtractionTest`, `PreferenceSearchTest`.

## 3. Thử với Gemini thật (2026-12-26)

Stack test, `gemini-3.5-flash-lite`, chat trên trang web, dữ liệu khách sạn mẫu. Tổng cộng 8 request.

| Câu | Kết quả |
|---|---|
| "tìm khách sạn yên tĩnh gần biển, có ban công ngắm hoàng hôn, phù hợp nghỉ dưỡng và có bàn làm việc" | Nhận đủ 5 mong muốn. Hai khách sạn đầu: Mỹ Khê Ocean Resort, Phú Quốc Sunset Beach Resort |
| "dưới 800 nghìn thôi" | Hỏi lại ngân sách tính theo đêm hay cả chuyến (quy tắc cũ), giữ mong muốn |
| "khách sạn ở Đà Nẵng dưới 2 triệu một đêm, yên tĩnh gần biển" | Áp điểm đến và giá, xếp theo 2 mong muốn |
| "so sánh hai khách sạn đầu tiên" | So sánh như kết quả tìm thường |
| "dưới 800 nghìn một đêm thôi" | Áp giá mới, giữ mong muốn |
| "tìm khách sạn ở Hội An" | Bỏ mong muốn. Vẫn giữ giá 800 nghìn của câu trước nên không có kết quả (đã sửa sau lượt thử này) |
| Tắt tìm theo mô tả: "tìm khách sạn yên tĩnh gần biển" | Báo chưa tìm được theo mong muốn, hỏi tỉnh/thành phố |
| Tắt tìm theo mô tả: "ở Đà Nẵng nhé" | Kết quả tìm thường, nói rõ mong muốn nào chưa được xếp |

Hai hành vi có từ trước:

- Tìm theo tên "Đà Nẵng" có cả một khách sạn ở Hội An; tìm thường không có `q` cũng ra như vậy.
- Đổi thành phố vẫn giữ mức giá cũ. Đã sửa ngày 2026-12-26: `ai-agent-service` 2.273 test, `ai-agent-eval` 767 test, đều 0 lỗi. Thử lại
  trên trình duyệt với Gemini thật (thêm 8 request): từ Đà Nẵng dưới 800 nghìn sang Hội An, 3/5 lượt ra Hội An Ancient Garden Villa (1,65 triệu)
  kèm câu báo đã bỏ giá; sang Huế cũng bỏ giá. Hai lượt còn lại bị hỏi lại "chưa hiểu" và giữ nguyên tiêu chí: một lượt trùng lúc chạy hai
  cuộc chat song song, nhiều khả năng do giới hạn số lần gọi model cùng lúc; một lượt có gửi request nhưng log không ghi lý do.
- "Hội An" không có trong `vietnamese-vocabulary-v1.json` nên lúc đó luôn cần Gemini; "Huế", "Đà Nẵng" thì không. Đã sửa ngày 2026-12-26 bằng danh
  sách thành phố lấy từ hotel-service (cờ `CHECKINN_AGENT_CATALOG_CITIES_ENABLED`, xem `ai-agent-service/README.md`). Thử lại trên trình duyệt: Đà Nẵng →
  Hội An → Hải Phòng dùng 0 request Gemini, và Hội An sau một câu có mong muốn cũng đúng.
- Gõ không dấu "hoi an" báo không tìm thấy địa điểm: Gemini đọc ra tên, nhưng `/cities/search/locations` phân biệt dấu. Đã sửa: tên Gemini đọc ra
  được so với danh sách thành phố trong cache trước. Nhờ vậy "Cần Thơ" không còn bị hỏi lại vì trùng tên tỉnh, và nêu thành phố kèm tiện nghi
  ("ở Hội An có hồ bơi") không còn bị yêu cầu nêu điểm đến trước. Thử lại trên trình duyệt ngày 2026-12-26:
  cả ba câu đều đúng, mỗi câu một request Gemini.

## 4. Giới hạn

- Model có thể xếp một ý vào nhóm khác với nhóm đã giả định trong test. Tám câu ở mục 3 chưa đủ để kết luận tỉ lệ này.
- "Gần biển" được xếp theo nội dung khách sạn viết, không đo khoảng cách.
