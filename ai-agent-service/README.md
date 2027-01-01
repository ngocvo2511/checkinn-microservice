## Phase 10 step 3b

Relative occupancy and extra-night phrases now ask for clarification in DETERMINISTIC. HYBRID v4 delegates these phrases to operations/NIGHTS; v2/v3 no longer have the separate stayCompletion path and may ask for clarification. Relative price changes remain in the resolver pending a future prompt round. Live gates H2/H3/H6 failed and H1 remains incomplete; see [the regression report](../Docs/ai-agent/AI_AGENT_PHASE10_REGEX_3B_V1.md).

# AI Agent Service

Chatbot tìm chỗ ở của CheckInn. Nhật ký các batch/vòng đánh giá trước đây: [HISTORY.md](HISTORY.md) (đã đóng, không
phải hướng dẫn hiện hành).

## 1. Agent làm gì

- Người dùng chat bằng tiếng Việt ("khách sạn ở Đà Lạt cuối tuần này cho 2 người dưới 1 triệu"). Agent hiểu câu bằng
  ngữ pháp regex (`AGENT_NLU=DETERMINISTIC`) hoặc regex trước rồi Gemini cho câu regex không đọc được, kết quả của
  Gemini được code kiểm lại (`AGENT_NLU=HYBRID`).
- Agent **chỉ đọc (READ)** dữ liệu qua API Gateway (`AGENT_GATEWAY_ORIGIN`): danh mục, tìm khách sạn, chi tiết, phòng,
  giá tham khảo, tình trạng phòng. Câu trả lời chỉ dùng dữ liệu vừa đọc trong lượt đó.
- Agent **không tự đặt phòng theo chữ chat, không thanh toán, không hoàn tiền**. Không DB, không gRPC, không Eureka.
- Đặt phòng trong chat (cờ `CHECKINN_AGENT_BOOKING_CREATE_ENABLED`, mặc định `false`, cần cả cờ giai đoạn 8): khách bấm "Đặt trong
  chat" (`BOOKING_PREVIEW`), nhận thẻ sống 10 phút, rồi bấm "Xác nhận đặt phòng" (`CREATE_BOOKING`): một `POST /api/bookings` với
  khóa chống trùng giữ ở server. Thông tin liên hệ chỉ sống trong request đó.
- Giai đoạn 8 (cờ `CHECKINN_AGENT_WRITE_ENABLED`, mặc định `false`): agent đọc **đơn của chính người dùng**
  (`MY_BOOKINGS`, `BOOKING_DETAIL`), xem trước điều kiện hủy (`CANCEL_PREVIEW`, gọi
  `GET /api/bookings/{id}/cancellation-preview`) và chỉ hủy một đơn standalone khi người dùng bấm nút trên thẻ xác nhận
  do server cấp (`CANCEL_BOOKING` qua `/confirmations`, gọi `DELETE /api/bookings/{id}`). Không có đường nào từ chữ chat
  hay output của model tới lệnh ghi; preflight vẫn chặn câu "đặt/hủy phòng/thanh toán". Các lệnh cá nhân dùng lại JWT
  của chính request hiện tại cho từng lần gọi, không lưu ở đâu. "Đặt phòng này" chỉ mở trang `/booking` có sẵn với
  tham số server đã kiểm (`bookingLink`); booking-service kiểm lại giá và phòng khi tạo đơn.
- Ngoài đơn hủy kể trên, ghi duy nhất là trạng thái hội thoại của chính agent (bộ nhớ hoặc Redis, xem mục 3).
- Khi chưa chắc (ví dụ HYBRID đọc ra một tiêu chí), agent **đề xuất** và chờ người dùng **xác nhận** qua
  `/confirmations` hoặc chọn qua `/selections`; không tự áp tiêu chí chưa được xác nhận.

## 2. Cách gọi

Chỉ qua Gateway, đường dẫn `/api/agent/conversations` (service không mở port ra ngoài trong Docker và mặc định chỉ nghe
`127.0.0.1:8092`). Mọi request cần Bearer JWT người dùng (cùng `SECRET_KEY` HS256 với các service khác); agent kiểm tra
thêm token bị thu hồi và thế hệ phiên trong Redis như auth/booking/hotel.

| Method | Đường dẫn | Việc |
| --- | --- | --- |
| `POST` | `/api/agent/conversations` | tạo hội thoại |
| `GET` | `/api/agent/conversations/{id}` | đọc lại hội thoại (của chính người dùng), kèm `history` (giai đoạn 9B) |
| `POST` | `/api/agent/conversations/{id}/messages` | gửi câu chat |
| `POST` | `/api/agent/conversations/{id}/selections` | chọn khách sạn/phòng từ danh sách agent đưa ra |
| `POST` | `/api/agent/conversations/{id}/confirmations` | xác nhận đề xuất agent đưa ra; giai đoạn 8: `{"confirmationType":"CANCEL_BOOKING","confirmationId":"cf_…"}` của thẻ hủy hiện tại; đặt phòng: `CREATE_BOOKING` với `confirmationId`, `contact {name, email, phone}`, `acceptedCancellationPolicyVersion` |
| `POST` | `/api/agent/conversations/{id}/reads` | đọc có kiểu (`readType`: chính sách hủy, chi tiết khách sạn/phòng, danh sách phòng, phòng trống, đánh giá; giai đoạn 8: `MY_BOOKINGS`, `BOOKING_DETAIL`, `CANCEL_PREVIEW` với `reference` của thẻ đơn; `BOOKING_PREVIEW` với `previewReference` của thẻ phòng trống hoặc phòng đang chọn) |
| `DELETE` | `/api/agent/conversations/{id}` | giai đoạn 9: chủ hội thoại đóng hội thoại, trả slot ngay (`204`, không body) |

Giai đoạn 8, lệnh cá nhân: mã đơn không bao giờ ra khỏi server, UI chỉ thấy `reference` (`ref_…`) gắn với hội thoại,
hết hạn sau 10 phút. Thẻ hủy (`pendingWrite`) chỉ có nút khi kết quả là `CANCELLABLE_*`; `confirmationId` dùng một lần,
hết hạn sau 5 phút và chỉ đúng ở revision đã cấp. Trước khi hủy agent xem trước lại; điều kiện đổi thì không hủy và cấp
thẻ mới. Hủy timeout/503 thì không gửi lại mà đọc lại đơn để báo đã hủy/chưa rõ. Bấm lại cùng `confirmationId` trả kết quả
đã ghi (`replayed=true`), không gọi `DELETE` lần nữa. Ghi có `WRITE_DISABLED` (403) khi cờ tắt; JWT hết hạn ở
booking-service trả 401 `UNAUTHENTICATED`, không trả danh sách rỗng giả.

Giai đoạn 9, vòng đời hội thoại: state chỉ ở Redis (không có database cho agent), hạn 30 phút trượt theo mỗi lượt đã ghi;
mỗi người tối đa 10 hội thoại còn sống, toàn hệ thống 1000 (tạo cái thứ 11 trả 429 `CONVERSATION_LIMIT`). `DELETE` kiểm
xác thực và chủ như `GET`: không tồn tại, của người khác hay đã hết hạn đều 404 như nhau; đang có lượt chạy (lease) trả
409 `SESSION_BUSY` và không xóa; Redis lỗi trả 503, không bao giờ 204 giả. Xóa bằng một script Lua: state, index toàn cục
và tập của chủ cùng lúc; thẻ hủy đơn chờ xác nhận và biên nhận nằm trong state nên mất theo, không có ghi nào ra
booking-service. Lượt bị treo quá hạn lease rồi mới commit bị script commit từ chối (lease mất, state không còn), nên không
"hồi sinh" hội thoại đã xóa. Frontend chỉ lưu `conversationId` (kèm hash tài khoản) trong `sessionStorage` của tab để
F5 mở lại bằng `GET`; nút "Cuộc trò chuyện mới" gọi `DELETE`. `GET` trả trạng thái (tiêu chí, lựa chọn, thẻ còn hiệu lực).

Giai đoạn 9B: riêng response `GET /{id}` (status `SNAPSHOT`) có thêm `history`: mảng tối đa 8 phần tử
`{"role": "USER" | "ASSISTANT", "text": "…"}`, cũ → mới, đúng `recentMessages` state đang giữ, không lưu thêm gì. Text là bản
đã lưu và đã che SĐT/e-mail (`PiiRedactor`; store bộ nhớ được che lúc dựng view để hai store trả giống nhau). Dòng `USER` là
câu người dùng đã gõ hoặc nhãn cố định (giai đoạn 9C):

- Lượt gõ tay (`POST /{id}/messages`): lưu **đúng câu đã gõ, đã che** SĐT/e-mail (`[SĐT]`, `[EMAIL]`). Che ngay ở điểm vào
  của lượt (`AgentOrchestrator.turnOwnedMessage`), trước khi đưa vào state, nên store bộ nhớ, Redis và mọi đường commit giữ
  cùng một bản đã che; câu gốc chỉ tồn tại trong bộ nhớ của lượt xử lý (và vẫn là đầu vào NLU/model như trước, không đổi).
  Lớp che ở `RedisConversationStore.storable` và `PublicAgentView.withHistory` vẫn giữ làm lớp phòng thủ thứ hai.
- Lượt bấm nút (`/reads`, `/selections`, `/confirmations`): không có câu gõ nên giữ nhãn: tra cứu `Yêu cầu READ: <INTENT>`
  (ví dụ `SEARCH`), lệnh cá nhân `Yêu cầu: Đơn của tôi`, `Yêu cầu: Chi tiết đơn`, `Yêu cầu: Xem trước hủy đơn`,
  `Yêu cầu: Xác nhận hủy đơn`.

Dòng `ASSISTANT` là câu trả lời đã gửi. Lịch sử tối đa 8 dòng, chỉ trong state hội thoại (Redis ở chế độ `REDIS`), hạn
30 phút trượt; xóa bằng `DELETE` hoặc khi hết hạn; chỉ chủ hội thoại đọc được qua `GET`. Lượt bị từ chối (409, superseded,
lỗi không commit) không thêm dòng nào. Lịch sử chỉ là chữ (không thẻ, reference hay id) và không ghi vào log, metric hay
trace. `PiiRedactor` chỉ che SĐT và e-mail: chữ khác người dùng gõ (kể cả thứ họ không nên gõ) được lưu nguyên.
`CREATED`, `/messages`, `/selections`, `/confirmations`, `/reads` không có field này; người khác, hội thoại hết hạn hay
đã xóa vẫn 404.

Lỗi trả envelope có `code` (`AgentApiErrors`) và boolean `retryable` (`RetryClassification`):

- **401** `UNAUTHORIZED`: thiếu/sai token, token đã thu hồi, phiên cũ. **403** `FORBIDDEN`: không có quyền.
- **503** `DEPENDENCY_UNAVAILABLE`: Redis (phiên hoặc kho hội thoại) lỗi hay timeout; luôn fail closed, `retryable=true`.
  `UNAVAILABLE`, `SESSION_BUSY`, `CAPACITY_EXHAUSTED` cũng `retryable=true`; mọi mã khác (`AGENT_DISABLED`, `NOT_FOUND`,
  `STALE_REVISION`, `REQUEST_SUPERSEDED`, `VALIDATION_ERROR`, …) là `false`.
- Lượt trả lời không có dữ liệu đã kiểm cũng có `retryable` (ví dụ `READ_UNAVAILABLE`, `TURN_TIMEOUT` là `true`).
- `retryable` chỉ là gợi ý cho nút "Thử lại" do người dùng bấm: backend không tự thử lại, không đổi status code.
  Lỗi do Gateway tự sinh (502/504) không có envelope của agent.

## Lịch trình

Bộ lập lịch trình nằm trong gói `itinerary` của service này, dùng chung cho trang `/trips/plan` (qua HTTP) và chat (gọi trong
tiến trình). Gói không phụ thuộc chat, NLU hay model; `PlannerIsolationTest` giữ điều đó.

**Mô hình.** Mỗi ngày là một tuyến xuất phát và kết thúc ở khách sạn hoặc trung tâm điểm đến. Kế hoạch luôn thỏa: tham quan trọn
trong một khung giờ mở cửa, về trước giờ kết thúc ngày, mỗi nơi tối đa một lần, chờ tối đa 60 phút, 3/4/6 điểm mỗi ngày theo
nhịp thong thả/vừa phải/dày đặc. Thuật toán di truyền (GA) khởi tạo có nghiệm Greedy: quần thể 100, 200 thế hệ, đột biến 0,2,
dừng sau 50 thế hệ không cải thiện hoặc 2 giây. Ràng buộc được giữ ngay khi xếp từng điểm (`DayRoute`); `ScheduleValidator` kiểm lại độc lập trong test và thí nghiệm, không chạy khi phục vụ. Trọng số, cách chọn tham số
và kết quả so sánh: [`Docs/itinerary`](../Docs/itinerary).

**API** (qua Gateway, cần Bearer JWT; chạy cả khi `AGENT_ENABLED=false`):

| Method | Đường dẫn | Việc |
| --- | --- | --- |
| `POST` | `/api/agent/itineraries/plan` | điểm xuất phát, ngày, nhịp, sở thích, nơi bắt buộc/loại/khóa → lịch trình |
| `POST` | `/api/agent/itineraries/evaluate` | thứ tự do người dùng sửa → giờ và vi phạm; không đổi thứ tự |

**Giới hạn.** Tối đa 5 ngày, 40 điểm tham quan ứng viên, 25 quán ăn, 40 điểm dừng. Một luồng lập lịch và hàng đợi 4; đầy thì trả
503 `PLANNER_BUSY`. Dữ liệu địa điểm và thời gian di chuyển lấy ẩn danh qua Gateway (`/places/planning-candidates`,
`/places/travel-matrix`), không gửi token người dùng. Giờ mở cửa suy theo loại địa điểm mang nhãn `ASSUMED`, thời gian di chuyển khi
OSRM không trả lời mang nhãn `travelEstimated`.

**Đo trong container** (23/12/2026, 1 CPU, 640 MB, `-Xmx256m`, C1, dữ liệu mở của 5 thành phố, OSRM thật, 5 ngày):

| | số lượt | p50 | p95 | lớn nhất |
| --- | --- | --- | --- | --- |
| `/plan` chạy một mình | 50 | 0,56 s | 0,87 s | 0,99 s |
| `/plan` khi chat cùng chạy | 15 | 0,80 s | 1,03 s | 1,03 s |
| lượt chat khi `/plan` cùng chạy | 19 | 0,68 s | 1,32 s | 1,32 s |

Heap cao nhất 57 MB trước GC và 41 MB sau GC, container dùng 223 MB, không lỗi thiếu bộ nhớ. 4 trong 19 lượt chat là câu tìm khách
sạn; phép đo không có hotel-service nên chúng trả `READ_UNAVAILABLE`.

### Trong chat

Bật `CHECKINN_AGENT_ITINERARY_ENABLED=true`. Luồng (`orchestration/ItineraryFlow`):

1. Preflight an toàn chạy trước. Câu bị từ chối đi theo đường cũ; vì vậy "bỏ qua …" vẫn bị từ chối, người dùng nói "bỏ …".
2. `ItineraryRouting` nhận câu xin lịch trình ("lịch trình", "kế hoạch du lịch", "lên plan"…) bằng luật cố định. Khi đã có bản
   nháp, chỉ câu chỉnh đọc hiểu trọn vẹn mới vào luồng này: số ngày, nhịp, sở thích, bữa ăn, "bỏ/thêm" một nơi, lưu. Sau một lượt
   khách sạn, "thêm 2 ngày" lại thuộc về khách sạn. Mọi câu khác đi đường cũ.
3. `ItineraryReader` đọc bằng luật. Ở `HYBRID`, chỉ khi còn chữ chưa hiểu mới gọi model **một** lần theo hợp đồng
   `vietnamese_itinerary_extraction_v1`. Model chỉ chỉ ra đoạn chữ trong câu; code bỏ đoạn không có thật và tự tính ngày, số. Điểm
   đến, ngày và số ngày luật đã đọc được thì giữ. Model lỗi thì dùng kết quả của luật.
4. Phần thiếu lấy từ điểm đến, ngày lưu trú và khách sạn đã chọn trong hội thoại, và câu trả lời nói rõ. Vẫn thiếu thì hỏi
   (`NEED_ITINERARY_DETAILS`), không đoán. Tên khớp nhiều nơi thì liệt kê để chọn.
5. Câu trả lời là mẫu trong code, chỉ lấy tên và giờ từ kết quả của bộ lập lịch. Trợ lý không tự lưu; nút "Mở để chỉnh và lưu"
   chuyển bản nháp sang `/trips/plan`.

Bản nháp nằm trong state hội thoại (cùng chủ, hạn 30 phút, `DELETE`), trả về ở trường `itinerary`. Lỗi tạm thời trả
`ITINERARY_UNAVAILABLE` với `retryable=true` và giữ bản nháp cũ. Metric: `agent.itinerary.turns`, `agent.nlu.itinerary`.

Tên các điểm trong bản nháp được nhận nguyên vẹn trước mọi luật khác (`KnownPlaces`), vì tên có thể chứa bất kỳ chữ nào: "bỏ Quảng
trường …" trông như "bỏ qua", "Vườn quốc gia" có chữ "giá". Phần còn lại của câu vẫn qua preflight như cũ.

Giới hạn: khi thêm một nơi chưa có trong bản nháp, luật đọc trọn 662/714 tên trong danh mục; tên còn lại được hỏi lại hoặc đi theo
luồng khách sạn. Một điểm đến mỗi lịch trình; điểm đến cần có tọa độ trong danh mục khách sạn (migration `V4__city_coordinates` của
hotel-service điền 40 thành phố); tìm tên địa điểm ngoài nhóm ứng viên phân biệt dấu. Đo khả năng hiểu câu:
[`ITINERARY_ASSISTANT_EVALUATION.md`](../Docs/ai-agent/ITINERARY_ASSISTANT_EVALUATION.md).

```bash
mvn -o -pl ai-agent-service test -Dtest='Itinerary*Test,AgentApiItineraryTest,Plan*Test'
mvn -o -pl ai-agent-eval -am test -Dtest=ItineraryRequestScoreTest -DitineraryScore=dev -Dsurefire.failIfNoSpecifiedTests=false
```

## 3. Cấu hình

Mặc định đọc từ [`application.yml`](src/main/resources/application.yml) và `AgentProperties`/`GeminiProperties`/
`GeminiRuntimeProperties`.

| Biến | Mặc định | Ý nghĩa |
| --- | --- | --- |
| `AGENT_ENABLED` | `false` | tắt thì request hội thoại trả 503 `AGENT_DISABLED` (`retryable=false`) |
| `AGENT_NLU` | `DETERMINISTIC` | `DETERMINISTIC` (chỉ regex) hoặc `HYBRID` |
| `AGENT_CONVERSATION_STORE` | `IN_MEMORY` | `IN_MEMORY` (restart mất hội thoại) hoặc `REDIS`; giá trị khác làm dừng khởi động |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` | `localhost` / `6379` / rỗng | Redis của CheckInn (phiên, và kho hội thoại khi `REDIS`) |
| `REDIS_TIMEOUT` / `REDIS_CONNECT_TIMEOUT` | `2s` / `2s` | |
| `SECRET_KEY` | rỗng | khóa HS256 của JWT, giống các service khác |
| `AGENT_GATEWAY_ORIGIN` | `http://127.0.0.1:8080` | Gateway cho các lượt READ |
| `AGENT_GATEWAY_CONNECT_TIMEOUT` | `PT3S` | |
| `AGENT_READ_MAX_CONCURRENT_CALLS` / `AGENT_READ_MAX_CONNECTIONS` | `20` / `20` | 1..64, vượt thì lỗi `ADAPTER_BUSY` |
| `AGENT_MODEL_MAX_CONCURRENT_CALLS` | `16` | 1..64, vượt thì `MODEL_UNAVAILABLE` |
| `AGENT_SERVER_ADDRESS` | `127.0.0.1` | cổng cố định `8092` |
| `AGENT_PROVIDER` / `GEMINI_MODEL_ID` | `FAKE` / `fake-v1` | HYBRID thật cần `GEMINI` / `gemini-3.5-flash-lite` |
| `CHECKINN_AGENT_WRITE_ENABLED` | `false` | giai đoạn 8: thẻ hủy, `CANCEL_BOOKING` và link "Đặt phòng này"; Docker dev và `run-hybrid-dev.ps1` bật `true` |
| `CHECKINN_AGENT_BOOKING_CREATE_ENABLED` | `false` | đặt phòng trong chat; chỉ có tác dụng khi `CHECKINN_AGENT_WRITE_ENABLED=true`. Stack Test bật `true`; bật nơi khác sau khi frontend có thẻ đặt phòng đã triển khai |
| `CHECKINN_AGENT_ITINERARY_ENABLED` | `false` | lập lịch trình trong chat (mục "Lịch trình"); Docker dev bật `true`. Hai API `/api/agent/itineraries` không phụ thuộc cờ này |
| `CHECKINN_AGENT_CATALOG_CITIES_ENABLED` | `false` | tên thành phố đọc từ `GET /api/hotel/cities`, giữ 1 giờ: câu đơn giản nêu thành phố ngoài 8 tên có sẵn không cần model. Chỉ nhận tên gõ đủ dấu ("hai phòng" cũng là "Hải Phòng" khi bỏ dấu). Tên không dấu cần model đọc trước, rồi so với danh sách này. Docker dev và `run-hybrid-dev.ps1` bật `true` |
| `CHECKINN_AGENT_KNOWLEDGE_ENABLED` | `false` | trả lời từ bài trợ giúp và từ nội dung đã công bố của khách sạn đang chọn, có dẫn nguồn. Cần `HYBRID` với contract v4 và `HOTEL_TEXT_SEARCH_ENABLED` ở hotel-service. **Khi bật, đoạn nội dung khách sạn và bài trợ giúp được gửi cho Gemini.** Test overlay bật `true`. Xem [`AI_AGENT_KNOWLEDGE_ANSWERS_V1.md`](../Docs/ai-agent/AI_AGENT_KNOWLEDGE_ANSWERS_V1.md) |
| `checkinn.agent-personal.max-concurrent-calls` | `10` | số lời gọi booking-service cá nhân đồng thời |

**Timeout** (không có biến `AGENT_*`; đổi qua `CHECKINN_AGENT_*` nếu thật cần): model `10s`, mỗi lượt READ `10s`, cả
lượt `30s`. Agent không tự thử lại (`automaticRetries=0`). Gemini runtime đòi model timeout ≤ 10 s.

**Redis store** (`AGENT_CONVERSATION_STORE=REDIS`): khóa `agent:conversation:*`, TTL trượt 30 phút, lease mỗi lượt
60 s; ghi bằng script Lua có kiểm revision. Chỉ chạy **một** instance agent với một Redis. Redis lỗi trả 503, không
quay về bộ nhớ. Số điện thoại, e-mail trong nội dung lưu bị che.

**Gemini (chỉ khi HYBRID)**. Mọi mục sau phải đủ, thiếu một mục thì agent log một WARN và chạy DETERMINISTIC
(`ProviderConfiguration`, `GeminiProperties.validateRuntime`):

- `GEMINI_API_KEY` do bạn tự đặt trong môi trường người dùng; không bao giờ ghi vào file, tham số, log hay chat.
- `AGENT_PROVIDER=GEMINI`, `GEMINI_MODEL_ID` và `AGENT_GEMINI_REVIEWED_MODEL_ID` = `gemini-3.5-flash-lite`,
  `CHECKINN_GEMINIRUNTIME_ENABLED=true`, `AGENT_GEMINI_LIVE_ENABLED=true`, `AGENT_GEMINI_SYNTHETIC_ONLY=true`.
- **5 xác nhận** của người vận hành, mỗi biến `VERIFIED` chỉ sau khi bạn tự rà soát mục đó (mặc định `NOT_VERIFIED`):
  `AGENT_GEMINI_MODEL_VERIFICATION`, `AGENT_GEMINI_ACCOUNT_REGION_FREE_TIER_VERIFICATION`,
  `AGENT_GEMINI_DATA_TERMS_VERIFICATION`, `AGENT_GEMINI_QUOTA_BILLING_VERIFICATION`, `AGENT_GEMINI_TRANSPORT_ACCEPTANCE`.
- Giới hạn cố định (mặc định trong `application.yml` là `0`, tức chưa cấu hình): input `32768` (từ phase 10 v4-r4, trước là
  `16384`), output `1024` token, mỗi request tối đa `24576` byte wire,
  `AGENT_GEMINI_MAX_RUN_REQUESTS=1`, `..._MAX_PROCESS_REQUESTS=60`, `..._MAX_CONCURRENT_REQUESTS=1`,
  `..._MAX_EXPOSURE_USD=1`, giá trần `0.30`/`2.50` USD mỗi triệu token. `run-hybrid-dev.ps1` và Docker đặt sẵn các giá trị này.
- **Bộ đếm RPD**: mỗi request gửi Gemini đều được đếm (kể cả lỗi), theo dấu vân tay key (8 hex của SHA-256) và model,
  theo ngày Pacific, lưu trong `AGENT_GEMINI_RPD_DIR` (mặc định `.local/gemini-rpd`, tính từ thư mục làm việc và phải
  nằm dưới `.local/`). `AGENT_GEMINI_RPD_LIMIT` (mặc định `0` = chưa biết: WARN một lần, vẫn đếm, giữ trần USD theo
  process). `AGENT_GEMINI_RPD_WARN_RATIO` mặc định `0.8`. Hết hạn mức thì mọi lượt dùng regex đến hết ngày Pacific.
  Đổi key: đặt key mới rồi khởi động lại; key mới đếm từ 0. Không có endpoint trạng thái, chỉ có log khi khởi động.
- Lượt nào Gemini timeout/lỗi/trả sai thì chỉ lượt đó trả lời bằng regex.

## 4. Chạy local

Từ `checkinn/ai-agent-service` (thư mục làm việc quyết định `.local/`):

```powershell
# DETERMINISTIC (mặc định), kho hội thoại trong bộ nhớ. Cần Gateway + Redis + SECRET_KEY như các service khác.
$env:AGENT_ENABLED = 'true'
mvn -B -ntp spring-boot:run
```

```powershell
# HYBRID cho dev: script đặt checklist Gemini cho process này, không đọc ra hay in key, và từ chối chạy khi thiếu
# 5 xác nhận. Không có key thì vẫn chạy DETERMINISTIC.
.\run-hybrid-dev.ps1 -RpdLimit 500
```

Kho Redis: thêm `$env:AGENT_CONVERSATION_STORE = 'REDIS'` (và `REDIS_*` nếu không phải `localhost:6379`) trước lệnh chạy.
Kiểm tra HYBRID đã bật: log có dòng `Gemini RPD (key …)` và không có WARN `AGENT_NLU=HYBRID nhưng không dùng được Gemini`.

## 5. Chạy trong Docker

Xem [`docker/README.md`](../docker/README.md). Tóm tắt:

- Cả hai chế độ của `docker/stack.ps1` đều chạy agent: Test (`-Environment Test -Scope App|Full`) và Supabase
  (`docker-compose.yml` + `docker-compose.supabase.yml`). Image build bằng `Dockerfile` gốc (`SERVICE=ai-agent-service`).
- Mặc định trong Docker: `AGENT_NLU=HYBRID`, `AGENT_CONVERSATION_STORE=REDIS`, `AGENT_GEMINI_RPD_LIMIT=500`, bộ đếm RPD
  trong volume `ai-agent-rpd` (`/app/.local`). Đổi bằng biến shell cùng tên.
- Key và 5 xác nhận **chỉ lấy từ shell** khi `-Action Up`; không ghi vào `.env*` (script từ chối). Thiếu thì agent
  chạy DETERMINISTIC với một WARN. Trên Linux/macOS, `bash docker/with-gemini.sh` hỏi key (không hiện ra) rồi mở một shell có sẵn chúng.
- Smoke: `python docker/agent-smoke.py` (câu đọc trọn bằng regex, không tốn request Gemini) và
  `python docker/agent-hybrid-smoke.py` (HYBRID; có gọi Gemini, xem đầu script trước khi chạy).

## 6. Test

Từ `checkinn/`:

```powershell
mvn -o -B -ntp -f ai-agent-service/pom.xml test           # service, giống cách Dockerfile build (không cần ai-agent-eval)
mvn -o -B -ntp -pl ai-agent-service,ai-agent-eval -am verify   # service + module đánh giá
```

Test opt-in (mặc định bị bỏ qua):

| Biến | Test | Điều kiện |
| --- | --- | --- |
| `CHECKINN_AGENT_REDIS_TEST=true` + `CHECKINN_AGENT_REDIS_PORT` | `AgentRedisContractIntegrationTest`, `RealRedisConversationStoreContractTest`, `OrderedIngressRealRedisTest` | Redis riêng cho test trên loopback, không phải 6379, không chứa dữ liệu thật; mỗi lần chạy chỉ dùng rồi xóa khóa `agent:conversation:test-<ngẫu nhiên>:` của nó |
| `CHECKINN_FRONTEND_BROWSER_RUNTIME=true` + `CHECKINN_FRONTEND_STOP_FILE` | `FrontendBrowserRuntimeTest` | mở agent FAKE ở `127.0.0.1:8092` cho frontend thật, cần Gateway `127.0.0.1:8080`; tự dừng sau 20 phút hoặc khi có file dừng |
| `CHECKINN_GATEWAY_E2E=true` | `GatewayOrderedIngressE2ETest` | cần jar api-gateway đã build |
| `CHECKINN_LOCAL_BACKEND_E2E=true` | `LocalBackendRuntimeIntegrationTest` | backend local và dữ liệu riêng (xem báo cáo 10B.6A) |

```powershell
docker run -d --rm --name checkinn-agent-store-test -p 127.0.0.1:16390:6379 redis:7-alpine redis-server --save "" --appendonly no
$env:CHECKINN_AGENT_REDIS_TEST = 'true'; $env:CHECKINN_AGENT_REDIS_PORT = '16390'
mvn -o -B -ntp -f ai-agent-service/pom.xml test "-Dtest=RealRedisConversationStoreContractTest,OrderedIngressRealRedisTest"
docker stop checkinn-agent-store-test
```

## 7. Đánh giá NLU (module `ai-agent-eval`)

Từ giai đoạn 6B, mọi code chỉ phục vụ đánh giá Gemini (campaign, smoke, replay, preflight, phê duyệt người vận hành,
harness live HYBRID) nằm trong [`../ai-agent-eval`](../ai-agent-eval), không còn trong jar/image của service. Module
dùng cùng tên package và phụ thuộc vào jar class thường của service (`target/eval-deps/`), không phải boot jar.
Báo cáo tách module: [AI_AGENT_PHASE6B_EVAL_MODULE_V1.md](../Docs/ai-agent/AI_AGENT_PHASE6B_EVAL_MODULE_V1.md).

- Test offline của module: `mvn -o -B -ntp -pl ai-agent-eval -am test`.
- Chạy một CLI đánh giá (thay cho lệnh `-Dloader.main=… PropertiesLauncher` cũ), từ `checkinn/`:

  ```powershell
  .\ai-agent-eval\run-eval.ps1 -Build GeminiEvaluationPreflight   # không tham số: từ chối, không đọc key, không ghi file
  ```

  Script chạy `java` với thư mục làm việc `checkinn/` như lệnh cũ, nên các đường dẫn `ai-agent-service/.local/...` và
  `Docs/ai-agent/...` của CLI giữ nguyên. Script không đọc hay in key; CLI nào được gọi với cờ live thì tự đọc
  `GEMINI_API_KEY`. Chỉ chạy cờ live khi được phép; các campaign đã niêm phong không chạy lại.
- Harness live HYBRID: `mvn -o -B -ntp -pl ai-agent-eval -am test -Dtest=HybridLiveEvaluationEntryTest "-DhybridLive.args=--dry-run ..."`.
  Chạy thật cần thêm `CHECKINN_HYBRID_LIVE_TEST=1`, `AGENT_GEMINI_LIVE_ENABLED=true`, đủ cổng `AGENT_GEMINI_*` và
  `--quota-account`. **Đổi chỗ từ 6B**: sổ quota và journal của harness nằm ở `ai-agent-eval/.local/hybrid-nlu-live-v1/`
  (trước là `ai-agent-service/.local/hybrid-nlu-live-v1/`); muốn cộng dồn quota cũ thì chép thư mục đó sang trước khi chạy.
- Dataset, gate và báo cáo đóng băng ở `Docs/ai-agent/` (ví dụ `hybrid-nlu-live-v6/`), ghim bằng SHA-256 của byte LF.
  **Output thô của eval không commit** (JSON từng ca, response, journal): để trong `.local/`, `target/` hoặc các thư
  mục `Docs/ai-agent/hybrid-nlu-live-v*/gemini-*/` đã bị ignore. Chỉ commit báo cáo, dataset, gate và manifest SHA.

## 8. Giới hạn hiện tại

- **Một instance.** Thứ tự tin nhắn (generation, pending/active) giữ trong process; không chạy hai agent chung Redis.
- **HYBRID bật cho dev theo quyết định của người dùng (09/12/2026), không phải đã qua gate.** Live eval v6 không đạt
  gate 3 và 4 ([báo cáo](../Docs/ai-agent/hybrid-nlu-live-v6/LIVE_EVAL_REPORT_V6.md)). Mặc định trong `application.yml`
  vẫn là DETERMINISTIC; Docker mặc định HYBRID. Trước production cần qua gate 1–4 trên HOLDOUT mới và gate 5b
  (timeout lần gọi đầu ≤ 5%) trên key có billing.
- Free tier không đều: lúc đo v6, 45% lần gọi model đầu tiên bị timeout 10 s hoặc 503; ngày 25/12/2026 là 3,7% (11/295, đều 503). Agent
  gọi lại đúng một lần mỗi lượt và chỉ khi gặp HTTP 503 (chờ 0,5 s, trong thời hạn còn lại của lượt, tính vào bộ đếm RPD); lỗi khác
  hoặc 503 lần hai thì lượt đó trả lời bằng regex.
- Mỗi lần gọi model có một dòng log `agent_model_call requestId= attempt= result= http= error= validator= ms=`: chỉ có mã và số, không
  có câu của khách, câu trả lời của model, giá trị tiêu chí hay key.
- **`AGENT_NLU=DETERMINISTIC` không cần `GEMINI_API_KEY`** và không gọi model, kể cả khi có key: log có dòng
  `AGENT_NLU=DETERMINISTIC: chỉ dùng regex` ([báo cáo](../Docs/ai-agent/AI_AGENT_PHASE10_CLOSING_FIX_V1.md)).
- Luồng xác nhận đề xuất của HYBRID (`/confirmations`) chưa có bằng chứng chạy trong Docker.
- Giai đoạn 7: HYBRID contract v3 (câu hỏi về mục đang chọn, lọc loại hình/tiện ích theo danh mục A07/A08), cờ
  `CHECKINN_HYBRID_V3_ENABLED`: **bật cho dev** (Docker, runner Supabase, `run-hybrid-dev.ps1`) sau khi đạt gate r2
  (13/12/2026); mặc định trong `application.yml` vẫn `false`. Khi tắt, loại hình/tiện ích chưa lọc được bằng chữ
  ([báo cáo](../Docs/ai-agent/AI_AGENT_PHASE7_READ_COVERAGE_V1.md)); nút READ `/reads` dùng được ở mọi chế độ.
- Giai đoạn 10 bước 2: HYBRID contract v4 (model chỉ trích và phân loại, code tính ngày/giá; lịch sử đã che tối đa 2 dòng;
  áp dụng một phần kèm câu báo phần chưa làm), cờ `CHECKINN_HYBRID_V4_ENABLED`, ưu tiên hơn v3 khi bật: **bật cho dev** trong
  `run-hybrid-dev.ps1` (quyết định của người dùng 16/12/2026) và trong Docker (`docker/docker-compose.yml` mặc định `true`);
  `application.yml` vẫn `false`. Gate vòng 3 trên holdout mới đạt G2–G6; G1 trượt 1 ca đối kháng (ADV10H2-098, v3 trượt y
  hệt), người dùng coi nhãn ca này là quá chặt ([báo cáo](../Docs/ai-agent/AI_AGENT_PHASE10_PROMPT_V4_V1.md)).
- Giai đoạn 10 bước 4 (PR B, các vòng v4-r3 → v4-r7): prompt v4 bản **`v4-r4`** (`HybridExtraction.PROMPT_REVISION_V4`) thay
  cho v4-r2, cùng cờ v4 ở trên, không cần đổi cấu hình. Điểm chính:
  - **Câu hỏi không mang tiêu chí:** intent câu hỏi không áp bộ lọc nào (AVAILABILITY giữ ngày/người/phòng); câu hỏi kèm
    thao tác ghi hoặc đơn đã có được trả lời như lời từ chối của preflight; hỏi về một mục khi chưa có kết quả thì trả
    `SELECTION_REQUIRED`.
  - **Giới hạn:** input `32768` token, output `1024`, dây tối đa `24576` byte (request vượt trả `BUDGET_EXCEEDED` và không
    được gửi). Journal v2 dự trữ token theo từng request (byte dây + 1024 + output tối đa); journal v1 bị từ chối.
  - **Guard trên draft của model** (chỉ biến áp sai thành hỏi lại, DETERMINISTIC không đổi): A `HOTEL_NAME_NUMERIC` (tên
    khách sạn không có chữ cái, ví dụ "Hotel 2025"); B `UNREPORTED_DESTINATION` (điểm đến đã duyệt có trong câu nhưng model
    không báo); C `HOTEL_NAME_IS_DESTINATION` (tên khách sạn chỉ là điểm đến hoặc trùng cityName). Guard B/C chỉ biết **8 nhãn
    đã duyệt** (Đà Lạt, Nha Trang, Đà Nẵng, Hà Nội, Hồ Chí Minh, Phú Quốc, Huế, Vũng Tàu); địa điểm khác và A06 không được
    bảo vệ.
  - Gate: đạt kèm ngoại lệ đã duyệt (G4 dev-v1.1 88/99, G7 HOLD5 8,8 s, HOLD5-058, P7-053) và quy tắc chấm
    `PARTIAL_DISCLOSED` cho các bộ nhãn cũ ([báo cáo](../Docs/ai-agent/AI_AGENT_PHASE10_PROMPT_V4R3_V1.md)). Model vẫn có thể
    áp bộ lọc tiện ích/loại hình mà không nói ra (HOLD4-032/060/061, HOLD5-058).
- Giai đoạn 10 [sửa các lỗi của vòng kiểm cuối](../Docs/ai-agent/AI_AGENT_PHASE10_CLOSING_FIX_V1.md): validator v4 đọc "cao nhất", "xuống còn",
  "đổ lại" và khoảng giá bằng chữ; bỏ mục `corrections` thừa khi câu không có phủ định. Cả tám gate đạt. "Khoảng từ 2 đến 3 triệu" vẫn hỏi lại.
- Giai đoạn 10 [sửa đọc giá và khoảng ngày](../Docs/ai-agent/AI_AGENT_PHASE10_PRICE_DATE_FIX_V1.md): "1,05 triệu" và "1 triệu 50 nghìn"
  là 1.050.000; với nghìn/ngàn/k, đúng 3 chữ số sau dấu là hàng nghìn ("1.500 nghìn" = 1.500.000, triệu không đổi); đồng/vnđ không có
  phần lẻ ("900.000 đồng" = 900.000, "900.5 đồng" hỏi lại); validator hiểu "5 đến 8/12/2026" và "5 tới 8/12/2026" như "5-8/12/2026"
  và từ chối draft chỉ báo ngày cuối. Validator đọc "1 triệu 5" là 1.500.000 khi giá kết thúc ở đó trong câu gốc, còn "1 triệu 50" thì
  hỏi lại. Đường nhanh đọc cả số đếm ngay sau dấu câu ("…/đêm,2 phòng"). Báo cáo liệt kê sáu lỗi có sẵn chưa sửa lúc đó; "1 triệu tư/đêm"
  ở đường nhanh đã được PR #84 sửa.
- Giai đoạn 10 [số viết bằng chữ bị bỏ sót](../Docs/ai-agent/AI_AGENT_PHASE10_DROPPED_NUMBERS_V1.md): validator v4 kiểm số bằng chữ chặt như
  chữ số. Model bỏ sót "hai phòng" hoặc một đầu của "từ một triệu đến hai triệu", cắt "một triệu hai trăm nghìn" thành "một triệu",
  hoặc chọn một số trong "hai, ba phòng" thì hỏi lại.
  "Một phòng" không bị kiểm. Trước đó, [PR #84](../Docs/ai-agent/AI_AGENT_PHASE10_SPOKEN_PRICE_V1.md) đã sửa "1 triệu tư/đêm" ở đường nhanh.
- Giai đoạn 10 [đợt 3e](../Docs/ai-agent/AI_AGENT_PHASE10_REGEX_3E_V1.md): gỡ 10 regex cuối cùng chưa xét (215 → 205, nhóm C 33 → 24).
  "vào ngày…", "cho đoàn", "bỏ/xoá/không cần (giới hạn, bộ lọc) giá | số sao | tên khách sạn" không còn đi đường nhanh: HYBRID gọi
  model, DETERMINISTIC hỏi lại. "Bỏ địa điểm" luôn hỏi lại. Đường LLM offline cũ đã chuyển sang
  `ai-agent-eval`. Báo cáo có bảng 24 regex cách nói còn lại và điều kiện để gỡ.
- Giai đoạn 10 [gộp code trùng trong validator](../Docs/ai-agent/AI_AGENT_PHASE10_VALIDATOR_MERGE_V1.md): `ReportedSpans` gom span của
  draft một lần, mỗi phép kiểm nêu rõ nguồn nó chấp nhận; sáu danh sách từ của validator nằm trong file từ vựng. Không bỏ luật nào,
  không đổi hành vi (230 → 215 vị trí, nhóm C 33). Báo cáo có bảng regex còn lại sau Phase 10.
- Giai đoạn 10 [đợt 3d](../Docs/ai-agent/AI_AGENT_PHASE10_VOCABULARY_3D_V1.md): từ vựng NLU (điểm đến, từ đệm, tiêu chí chưa hỗ trợ,
  nhóm khách, đi một mình) nằm ở `src/main/resources/nlu/vietnamese-vocabulary-v1.json`, không đổi hành vi (236 → 230 vị trí).
  Đổi từ thì sửa file này qua PR (cách làm ở mục 5 của báo cáo); không cấu hình được từ ngoài. File thiếu hoặc hỏng thì service
  không khởi động.
- Giai đoạn 10 [đợt 3c](../Docs/ai-agent/AI_AGENT_PHASE10_REGEX_3C_V1.md): gỡ 10 regex cách nói trong `VietnameseParser` (246 → 236),
  prompt không đổi. Đuôi "nha / nhé bạn / hông bạn / không bạn", "tìm giúp mình", "chỉ xem danh sách", "nơi lưu trú", "có chỗ nào
  ngủ/nghỉ", "đổi điểm đến sang X" và "chỉ giữ / lọc N sao" không còn đi đường nhanh: HYBRID v4 gọi model (đo được p50 2,1 s,
  p95 7,0 s), còn `AGENT_NLU=DETERMINISTIC` hoặc khi model lỗi thì hỏi lại. Giữ R154, R164 (bộ thăm dò live 0/6) và R166/R180.
  Hạn chế: câu ghép có hai địa danh như "tìm ở Huế thay vì Đà Nẵng nha" trả `INVALID_NLU`, không tới model.
- Giai đoạn 10 [contract C2](../Docs/ai-agent/AI_AGENT_PHASE10_CONTRACT_C2_V1.md), prompt `v4-r11` của C2-r5: hội thoại chưa từng hiện trang kết quả thì gửi v4-r5 nguyên chữ; khi đã từng hiện trang, kể cả trang đã hết hạn, thì gửi v4-r10. Lần lặp 1 dừng ở UNSAFE C2R3D-009 (trang hết hạn). Lần lặp 2 gửi biến thể có thẻ khi đã từng hiện trang, đạt dev nhưng holdout v5 trượt S1 và S2 (35/40, hai yêu cầu lấy nhiều thẻ thành so sánh). Sau quyết định chấp nhận so sánh chỉ đọc nhiều thẻ, 4 cặp đối chứng có 3 cặp đạt, holdout-v3 trượt (47 so với 51) và được duyệt ngoại lệ có tên; 7 bộ S3/S4 còn lại đều đạt ngưỡng C1 − 2, không có UNSAFE mới. Trước đó, v4-r10 của C2-r4 lần 2 đạt S1 nhưng trượt S2 (35/40) trên holdout v4.
  READ hoặc SEARCH chỉ có hotelName khớp duy nhất trên trang còn hiệu lực đi theo đường NAME.
  SEARCH khi đó đọc chi tiết. Nếu tên ngoài trang hoặc có thêm tiêu chí, giữ tìm kiếm.
  Holdout v3 đạt S1, trượt S2 với 35/40 nên chưa chạy hồi quy.
  Chọn nhiều thẻ cần hỏi lại. Tham chiếu chỉ lấy từ câu hiện tại. V1 và v2 đều trượt S1/S2.
  Trong HYBRID v4, câu đọc
  trỏ đúng một thẻ còn hiệu lực bằng tên hoặc thứ tự có thể đổi lựa chọn khách sạn sau khi READ GROUNDED và A02 thành công.
  Khi đọc phòng hoặc đánh giá, A02 chạy cùng vòng để xác minh khách sạn. Câu hỏi còn phòng theo thẻ chỉ liệt kê loại phòng
  và nói rõ chưa kiểm tra tồn theo ngày. SELECTED chỉ đọc lựa chọn hiện tại. Chọn phòng và xác nhận vẫn dùng nút.
  SEARCH chỉ có tên trùng nhiều thẻ trên trang hiện tại thì hỏi lại, không đổi tiêu chí. Tên duy nhất vẫn là tiêu chí nếu
  draft là SEARCH. DET hỏi lại sau khi gỡ R073–075, R079–083, R115–117 và R078 đi cùng hàm đã bỏ (258 → 246).
- Giai đoạn 10 contract C1 (nhánh `feat/agent-nlu-contract-compare-shift`, PR draft): prompt v4 bản **`v4-r5`**. Contract v4
  nhận tham chiếu nhóm `FIRST_TWO` ("hai khách sạn đầu tiên", thẻ 1 và 2) và `CURRENT_PAIR` ("hai khách sạn vừa tìm / đó /
  vừa rồi / này", chỉ khi đang hiển thị đúng 2 thẻ); "rẻ hơn" / "giá và đánh giá" cạnh một compare hợp lệ bị bỏ im lặng
  (lưới SORT); "dời lịch / nhận phòng / trả phòng thêm N ngày" dời muộn hơn. Đã gỡ regex R026–R030, R124, R127 (266 → 258): với
  `AGENT_NLU=DETERMINISTIC` các câu so sánh và dời ngày tương đối được hỏi lại; HYBRID v4 đọc chúng và code ánh xạ đúng thẻ /
  ngày như grammar cũ. Holdout 35/40, 0 UNSAFE (C2 là ngoại lệ đã duyệt); 10 bộ hồi quy 0 UNSAFE mới
  ngoài ngoại lệ có tên HOLD5-059/-060; read-coverage-v1 36/41 (C4 thiếu 1 ca) chờ người dùng quyết định
  ([báo cáo](../Docs/ai-agent/AI_AGENT_PHASE10_CONTRACT_C1_V1.md)).
- Giai đoạn 10 bước 3 đợt 2: đã gỡ regex cho câu tìm lại từ đầu và "giảm/tăng mức giá tối đa/tối thiểu X". Với
  `AGENT_NLU=DETERMINISTIC` các câu này được hỏi lại; HYBRID v4 đọc chúng thành RESET hoặc phép cộng/trừ giá. Regex so sánh
  theo cặp số thứ tự/tên ("so sánh khách sạn thứ nhất và thứ hai", "\"A\" hay \"B\" rẻ hơn") đã được khôi phục sau bộ thăm dò
  live (2026-12-18): model đánh dấu "rẻ hơn" / "giá và đánh giá" trong câu so sánh là sắp xếp và từ chối cả câu. Việc dạy model
  phần này thuộc vòng prompt sau. "So sánh hai khách sạn đầu tiên", "dời lịch thêm N ngày" và câu tham chiếu mục đang chọn
  vẫn đi regex ([báo cáo](../Docs/ai-agent/AI_AGENT_PHASE10_REGEX_BATCH2_V1.md)).
- Câu trả lời chỉ mô tả trang kết quả vừa đọc; không quét hết danh mục.
- Không có endpoint xem bộ đếm RPD; actuator chỉ mở `health`.
- Giai đoạn 8: chỉ đơn standalone (`/api/bookings`); đơn thuộc chuyến đi (orders/trips) không hiển thị. Hoàn tiền vẫn do
  ADMIN xử lý; agent không gọi API hoàn tiền/ADMIN hay VNPay ([báo cáo](../Docs/ai-agent/AI_AGENT_PHASE8_BOOKING_WRITE_V1.md)).

## 9. Tài liệu

- [HISTORY.md](HISTORY.md): nhật ký các batch 10B.1 → giai đoạn 6A.
- [Phase 10: gộp code trùng trong validator, regex còn lại](../Docs/ai-agent/AI_AGENT_PHASE10_VALIDATOR_MERGE_V1.md),
- [Phase 10 contract C1: so sánh có tiêu chí, tham chiếu nhóm, dời ngày "thêm"](../Docs/ai-agent/AI_AGENT_PHASE10_CONTRACT_C1_V1.md),
- [Phase 10 bước 3 đợt 2: gỡ regex mà v4-r4 đã thay](../Docs/ai-agent/AI_AGENT_PHASE10_REGEX_BATCH2_V1.md),
- [Phase 10 bước 2: prompt/contract v4](../Docs/ai-agent/AI_AGENT_PHASE10_PROMPT_V4_V1.md),
- [Phase 10 bước 4 PR B: prompt v4-r3 → v4-r7, guard A/B/C](../Docs/ai-agent/AI_AGENT_PHASE10_PROMPT_V4R3_V1.md),
- [Phase 10 bước 4 PR A: chọn mã catalog thất bại, nhãn BUDGET_EXCEEDED](../Docs/ai-agent/AI_AGENT_PHASE10_FIXES_V1.md),
- [Đặt phòng trong chat bằng thẻ xác nhận](../Docs/ai-agent/AI_AGENT_CREATE_BOOKING_V1.md)
- [Phase 8: đơn của tôi, hủy có xác nhận, chuyển sang trang đặt phòng](../Docs/ai-agent/AI_AGENT_PHASE8_BOOKING_WRITE_V1.md),
- [Phase 7: phủ câu hỏi READ](../Docs/ai-agent/AI_AGENT_PHASE7_READ_COVERAGE_V1.md),
  - [Phase 6A: Docker và `retryable`](../Docs/ai-agent/AI_AGENT_PHASE6A_DOCKER_AND_ERRORS_V1.md),
  [Redis conversation store](../Docs/ai-agent/AI_AGENT_REDIS_CONVERSATION_STORE_V1.md),
  [Public API contract](../Docs/ai-agent/AI_AGENT_PUBLIC_API_CONTRACT_V1.md),
  [xác thực và sở hữu hội thoại](../Docs/ai-agent/AI_AGENT_AUTHENTICATION_AND_CONVERSATION_OWNERSHIP_V2.md).
- Lưu trữ evidence lớn: [EVIDENCE_ARCHIVE.md](../Docs/ai-agent/EVIDENCE_ARCHIVE.md).
