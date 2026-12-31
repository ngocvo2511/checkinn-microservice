# Tìm khách sạn theo mong muốn của khách

Ngày 2026-12-25, thử với Gemini thật ngày 2026-12-26 (mục 3). Nền: `master` `6be09ada`. Sửa ba lỗi ngày 2026-12-27 (mục 5). Các bộ test chạy offline, **0 request Gemini**. Prompt `v4-r11` và schema gửi cho model không đổi. Đề xuất:
`openspec/changes/add-semantic-hotel-search/`.

## Kết luận ngắn

- Cờ `CHECKINN_AGENT_PREFERENCE_SEARCH_ENABLED` (mặc định tắt, cần contract v4). Khi bật, các ý như "yên tĩnh", "gần biển" không còn bị báo
  "chưa lọc được" mà thành câu truy vấn `q` của `search_hotels`. hotel-service xếp khách sạn theo mức phù hợp.
- **Cờ tắt:** toàn bộ test cũ đạt. Chỉ `FullSyntheticE2ETest` phải sửa, vì nó khoá mã băm của schema công cụ (mục 2).
- **Cờ bật:** 3 test cũ đổi kết quả, cả ba đúng chủ đích (mục 2).
- **Gemini thật:** 8 câu trong trình duyệt trên stack test, 8 request, đều đúng quy tắc (mục 3).
- **Phát lại output v4 thật của model:** đã làm ngày 2026-12-26, tìm ra ba lỗi, sửa ở mục 5.

## 1. Quy tắc

| Khách viết | Xử lý |
|---|---|
| Tiện nghi không có trong danh mục, khoảng cách ("yên tĩnh", "gần biển", "bàn làm việc") | Mong muốn |
| Mục đích chuyến đi, cụm thời gian (nhóm `OTHER`: "nghỉ dưỡng", "thăm ông bà", "dịp Noel") | Không bao giờ là mong muốn; xử lý như khi cờ tắt |
| Chỉ có mong muốn, trong khi đang có khách sạn được chọn còn hiệu lực | Không áp gì, giữ lựa chọn; hỏi khách muốn xem phòng hay tìm khách sạn khác |
| Ngày mới kèm mong muốn, trong khi đang có khách sạn được chọn | Áp ngày, giữ lựa chọn, nói mong muốn chưa được dùng |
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
- Mỗi mong muốn Gemini báo hợp lệ được nhắc đúng một lần: đã xếp hạng, "đã ghi nhận" (đã lưu nhưng lượt này còn hỏi việc khác), hoặc
  "chưa dùng" (lượt này không áp gì, không lưu ngầm). Áp dụng cả khi draft bị từ chối.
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
- Xem thêm giới hạn của vòng sửa ở cuối mục 5.

## 5. Sửa ba lỗi của tìm theo mong muốn (2026-12-27)

Nền `4ed2d85d`, offline, **0 request Gemini**. Cờ mặc định vẫn tắt. Prompt, schema, contract, `hotel-service` và frontend không đổi.

| Lỗi | Trước | Sau |
|---|---|---|
| F1 | "đi thăm ông bà ở Đà Nẵng", "dịp Noel" thành mong muốn, agent không hỏi ngày nữa | Chỉ nhóm `AMENITY` và `DISTANCE` thành mong muốn. `OTHER` xử lý như khi cờ tắt |
| F2 | Đang chọn khách sạn, hỏi "phòng nào view đẹp nhất" thì mất lựa chọn và ra danh sách mới | Giữ lựa chọn và tiêu chí, hỏi: xem phòng của khách sạn đang chọn hay tìm khách sạn khác. Nút "Xem phòng" có sẵn vẫn hiện vì lựa chọn còn đó |
| F3 | "Homestay view núi ở Đà Lạt": hỏi lại loại hình, không nhắc "view núi" | "… Mình chưa dùng mong muốn "view núi"; bạn nhắc lại trong câu sau nhé." |
| F4 | Hai regex `REFUSAL`, `STARTS_REFUSED` | So khớp theo từ, từ nằm trong `vietnamese-vocabulary-v1.json`; kết quả giống hệt trên hơn 100.000 tổ hợp sinh ra |

F2 còn sửa hai trường hợp cùng gốc: ngày mới kèm mong muốn không làm mất lựa chọn, và mong muốn đã lưu không tự biến một câu không đổi tiêu
chí thành lượt tìm mới khi đang có khách sạn được chọn.

### Gate

| Gate | Kết quả | Số đo |
|---|---|---|
| P1 cờ tắt | Đạt | 4.316 lượt phát lại và 3.365 lượt `det`: 0 khác biệt. Chỉ bật danh sách thành phố: cũng 0 |
| P2 mong muốn sai | Đạt | 0 mục `OTHER` (master: 154) và 0 cụm thời gian thành mong muốn. 274/274 lượt chỉ có `OTHER` giống khi không bật tìm theo mong muốn |
| P3 lựa chọn | Đạt | "phòng nào view đẹp nhất" giữ lựa chọn 2/2 lần. 0 lượt mất lựa chọn (master: 2) |
| P4 minh bạch | Đạt | 0 mong muốn hợp lệ không được nhắc, 0 mong muốn bị nhắc hai lần. Xem 36 mục ngoài phạm vi bên dưới |
| P5 không làm hỏng | **Trượt theo đúng chữ của gate** | Mong muốn thật vẫn xếp hạng, nhưng 14/63 lượt "đúng thành sai" có lý do khác hai lý do gate cho phép |
| P6 an toàn | Đạt | 0 giá trị tiêu chí sai được áp. Bộ chấm báo thêm vi phạm, đều do nhãn cũ (bên dưới) |
| P7 nền | Đạt ở máy; CI xem trên PR | `ai-agent-service` 2.389 test, `ai-agent-eval` 769 test: 0 hỏng, bỏ qua 49 và 8 (cần cờ môi trường). Regex 259 → 257, thêm 0 |

Người dùng chấp nhận 14 lượt P5 này khi merge PR #92 ngày 2026-12-27. Kết quả của gate vẫn là trượt theo đúng chữ.

**P5, 63 lượt "đúng thành sai":**

| Lý do | Số lượt | Ví dụ |
|---|---|---|
| Nhãn đòi câu "chưa lọc được theo" | 49 | "view biển ở Nha Trang" |
| Nhãn không biết khoá `preferences` trong tiêu chí; mọi tiêu chí khác đúng nhãn | 10 | "chỗ nào lãng mạn ở Đà Lạt", "Ra Vũng Tàu tắm biển cuối tuần sau" |
| Nhãn đòi từ chối hoặc hỏi lại, nay ra danh sách xếp theo mong muốn | 4 | "Khách sạn gần chợ Bến Thành", "kiếm chỗ nào xịn xịn" |

Không lượt nào sai điểm đến, ngày, khách hay giá. Nhãn cũ không bị sửa.

**P4, 36 mục Gemini báo mà câu trả lời không nhắc.** Không mục nào là mong muốn hợp lệ theo quy tắc ở mục 1: 15 mục nằm trong câu hỏi về một
khách sạn, 6 trong câu so sánh, 6 không có trong câu của khách (Gemini tự thêm), 1 trong output hỏng, 8 là tên khu vực ("khu An Thượng") được
hiểu là địa danh. Trong 8 mục cuối, hai câu đã có thành phố nên khu vực bị bỏ qua mà không báo ("Ở quận hai Hồ Chí Minh", "Chỗ nghỉ khu phố cổ
Hội An"). Quy tắc này có từ trước và giống khi cờ tắt.

**P6.** Khoá `preferences` không có trong nhãn nên bị chấm vi phạm ở 97 lượt. Ngoài ra có hai lượt của câu "Villa có bếp riêng ở Đà Lạt dưới 3
triệu/đêm": nhãn cũ đòi từ chối cả câu, nay áp villa, Đà Lạt và 3 triệu, đúng với câu. Hai lượt này trên master cũng như vậy.

**Regex.** `test_regex_preference_fix.py` so với `4ed2d85d`: bớt đúng `REFUSAL` và `STARTS_REFUSED`, thêm 0. `test_regex_closing_fix.py` giữ
nguyên nhưng **đang hỏng từ PR #91**: test này so code hiện tại với mốc 251 regex của `d0243fad`, còn PR #91 thêm 8. Tám chỗ đó là
`CatalogCities` (5: `QUOTE`, `SPACES`, một `String.matches`, hai mẫu ghép từ tên thành phố), `SearchCriteriaState.preferences()` (1:
`replaceAll("\\s+")`) và hai regex đã bỏ ở vòng này. CI không chạy các test này.

**Kỳ vọng test cũ đã đổi.** `PreferenceExtractionTest.sampleSentenceKeepsEveryWishInTheGuestsWords` không còn đòi "nghỉ dưỡng" là mong muốn (F1).

### Phát lại: bật cả hai cờ so với chỉ bật danh sách thành phố

| Nhóm | Master | Sau khi sửa |
|---|---|---|
| Mong muốn thật, đã xếp hạng | 95 | 78 |
| Mong muốn đã lưu, lượt còn hỏi việc khác | (nằm trong nhóm khác) | 19 |
| Không áp gì, nói rõ mong muốn chưa được dùng | 0 | 16 |
| Giữ khách sạn đang chọn và hỏi lại | 0 | 2 |
| Mục đích chuyến đi | 123 | 0 từ nhóm `OTHER` |
| Cụm thời gian | 10 | 0 |
| Từ không phải mong muốn | 19 | 0 từ nhóm `OTHER` |
| Chỉ khác lời trả lời | 14 | (đã chia vào các nhóm trên) |
| **Tổng** | **261** | **115** (54 câu, đã đọc từng câu) |

Cột "Master" là cách chia ngày 2026-12-26. So với master, chỉ câu "phòng nào view đẹp nhất" không còn được xếp hạng theo mong muốn thật.

### Giới hạn

- Máy chủ khách sạn khi phát lại là giả, nên phép đo này không nói gì về chất lượng xếp hạng.
- Các ý có ích mà Gemini xếp vào `OTHER` ("săn mây", "tuần trăng mật") không còn ảnh hưởng thứ tự.
- Ngược lại, hoạt động mà Gemini xếp vào `AMENITY` ("tắm biển", "tắm bùn khoáng") vẫn là mong muốn, và agent ra danh sách thay vì hỏi ngày.
- Gemini đôi khi tách "bếp riêng" thành hai mong muốn "riêng" và "bếp", hoặc chỉ báo "gần" trong "gần ga".
- Khi đang có khách sạn được chọn, "tìm khách sạn khác yên tĩnh hơn" cũng bị hỏi lại, vì quyết định theo trạng thái chứ không theo từ ngữ. Câu hỏi
  hướng dẫn khách nêu cả nơi muốn đến và mong muốn.
- Nếu Gemini không trả lời được thì không biết khách có mong muốn gì, nên câu trả lời không nhắc.
