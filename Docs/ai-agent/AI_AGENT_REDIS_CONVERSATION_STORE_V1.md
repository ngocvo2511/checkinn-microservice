# AI Agent — Redis conversation store V1 (giai đoạn 5, bước 1)

Ngày: 09/12/2026. Nhánh: `feat/ai-agent-redis-conversation-store` (từ `origin/master` `f0cd873`).
Kế hoạch: `AI_AGENT_DETERMINISTIC_READ_AND_HYBRID_NLU_PLAN_V1.md`, quyết định D2 (mục 2) và "Giai đoạn 5" (mục 8).
Trạng thái: **mục tiêu phát triển đạt** (một instance). Mặc định vẫn là InMemory. Chưa phải bằng chứng production.

## 1. Thay đổi

| File | Thay đổi |
| --- | --- |
| `orchestration/RedisConversationStore.java` (mới) | Store Redis: 5 script Lua (CREATE, FIND, ACQUIRE, COMMIT, RELEASE), lease theo lượt, điều phối thứ tự tin nhắn trong tiến trình, che SĐT/email, trần kích thước, fail closed. |
| `orchestration/ConversationStateCodec.java` (mới) | Phong bì JSON `{"v":1,"owner","revision","expiresAtMs","state"}`; giữ nguyên kiểu `JsonNode` (int/long/decimal có scale/double...). Hỏng, thiếu field, sai phiên bản → `Corrupt` có mã. |
| `orchestration/ConversationCommitRules.java` (mới) | Bất biến dùng chung cho cả hai store: giới hạn TTL/capacity, id 128 bit, `admissible` (id, revision+1, ≤ 8 message, ≤ 24 evidence), dạng state khi commit. InMemory gọi lại đúng logic cũ. |
| `orchestration/ConversationStoreUnavailable.java` (mới) | Lỗi có kiểu khi Redis lỗi; chỉ mang category. |
| `orchestration/InMemoryConversationStore.java` | Chỉ thay logic trùng lặp bằng `ConversationCommitRules`; hành vi giữ nguyên. |
| `orchestration/SelectedTarget.java`, `ResultSetReferences.java` | Thêm accessor và `restore(...)` package-private để đọc lại state (không thêm đường resolve mới). |
| `orchestration/OrchestrationConfiguration.java` | Chọn bean theo `checkinn.agent.conversation-store`; `REDIS` log một dòng INFO (store, prefix, chỉ một instance). |
| `config/AgentProperties.java` | Thêm `conversationStore` (`IN_MEMORY` mặc định / `REDIS`); giá trị khác (kể cả `redis`, `IN-MEMORY`) làm service không khởi động. Constructor cũ giữ nguyên. |
| `api/AgentApiErrors.java` | `ConversationStoreUnavailable` → 503 `DEPENDENCY_UNAVAILABLE` (mã có sẵn). |
| `resources/application.yml` | `conversation-store: ${AGENT_CONVERSATION_STORE:IN_MEMORY}`. |
| `ai-agent-service/README.md` | Mục "Current: Redis conversation store". |
| Test (mới) | `ConversationStoreContract`, `RedisStoreContract`, `InMemoryConversationStoreContractTest`, `FakeRedisConversationStoreContractTest`, `RealRedisConversationStoreContractTest` (opt-in), `OrderedIngressFakeRedisTest`, `OrderedIngressRealRedisTest` (opt-in), `RedisConversationStoreOfflineTest`, `ConversationStoreSelectionTest`, `AgentApiConversationStoreFailureTest`, helper `FakeRedisScripts`, `RealRedis`, `ConversationStateFixtures`. |
| `OrderedIngressTest.java` | Chỉ đổi kiểu field `inner` và dòng khởi tạo (hook `newInner()`), để hai lớp con chạy lại toàn bộ ca với Redis store. Không sửa hay xoá assertion nào. |

Không đổi: route, status code, DTO, `PublicAgentView`, xác thực JWT, `AgentSessionValidation`, cấu hình kết nối và
timeout Redis, `pom.xml` (không thêm dependency), `.idea/`, `run-hybrid-dev.ps1`, evidence trong `Docs/ai-agent/**`.

## 2. Số đo ở bước 0

**Hạn tối đa của một lượt.** `TurnBudget` được tạo trong `runTurn` *trước* khi xin lease, với `turnDeadline`
mặc định 30 s, cũng là mức tối đa được phép (`AgentProperties.isWithinApprovedLimits`). Chờ handoff của
`MessageIngress` là `PublicAgentApplication.MESSAGE_HANDOFF` = 5 s (trần `MessageIngress.MAX_HANDOFF` = 10 s) và
diễn ra *trước* khi có lease. Sau lần `budget.check()` cuối còn commit và close, mỗi bước một lệnh Redis có timeout 2 s.
Lượt UI (chọn, xác nhận) không có budget nhưng chỉ có CPU và thao tác store.
→ Lease giữ tối đa khoảng 30 s + 2 × 2 s. **Lease TTL = 60 s** = 30 s (lượt) + 10 s (handoff tối đa, tính dư) +
2 × 2 s (timeout Redis) = 44 s, cộng 16 s biên an toàn.

**Ai đọc `recentMessages`.**
- `AgentOrchestrator.executeReads` (khoảng dòng 667) chép lịch sử cũ và thêm tin của khách.
- `buildNextState` ghi đè tin của khách bằng `"Yêu cầu READ: <INTENT>"`, thêm câu trả lời, rồi `trim` còn 8.
  Giai đoạn 9C: với lượt gõ tay (`POST /{id}/messages`), dòng đó là **câu đã gõ, đã che** SĐT/e-mail ngay ở điểm vào
  (`turnOwnedMessage`); lượt bấm nút vẫn là nhãn. Xem `AI_AGENT_PHASE9C_USER_TEXT_HISTORY_V1.md`.
- Nơi đọc text duy nhất khác: `PublicAgentView.withHistory` cho `GET /{id}` của chủ (giai đoạn 9B). Model chỉ nhận câu hiện
  tại (đã che), `Message.toString()` không in text.
→ Không có chỗ nào cần text gốc chưa che, nên không phải dừng lại hỏi người dùng.
Che SĐT/email chỉ làm thay đổi text lưu trên đĩa, không đổi hành vi. Ví dụ: một số có 9 chữ số trở lên trong câu trả
lời sẽ được lưu là `[SĐT]`.

**Kích thước state lớn nhất.** Đo bằng `RedisConversationStoreOfflineTest.theLargestStateWithinTheCurrentBoundsFitsBelowTheCeiling`:
8 message (4 câu trả lời dài khoảng 4 KB), 24 evidence (mỗi cái chạm trần projection 12 KiB của `ToolProjection`),
32 receipt, criteria dài nhất. Kết quả: **373 814 byte** phong bì, trong đó 312 144 byte là projection gốc.
Giai đoạn 9C (dòng `USER` nay là câu đã gõ, tối đa 4096 byte): đo lại với 4 dòng `USER` 4096 byte toàn ký tự JSON phải
escape → **406 490 byte**, vẫn dưới trần khoảng 2,6 lần.
→ **Trần = 1 MiB (1 048 576 byte)**, gấp khoảng 2,8 lần mức đo. Vượt trần thì commit bị từ chối bằng
`TurnBudget.Stop("STATE_TOO_LARGE")`, không cắt bớt. Lượt đó trả 503 `UNAVAILABLE`, state cũ giữ nguyên.

> **Sửa sau review (10/12/2026).** Bản đầu chỉ đúng câu trên với lượt chọn/xác nhận. Với lượt tin nhắn,
> `runTurn` bắt `STATE_TOO_LARGE` / `STATE_NOT_STORABLE` và trả 200 kèm câu chung "Chưa đủ dữ liệu…" (không commit).
> Nay `PublicAgentApplication.turnView` đổi hai mã này thành `UNAVAILABLE` (503) cho mọi loại lượt.
> Test `StoreCommitRefusalTest` (2 ca) fail khi gỡ bản sửa và đạt khi có.

## 3. Thiết kế đã làm

- **Key** (database 0, chỉ dưới hằng số `agent:conversation:`, dựng qua một hàm `key()` có kiểm tra regex):
  - `s:{id}`: phong bì;
  - `l:{id}`: token lease, `PX` 60 s;
  - `o:{sha256(owner)}`: ZSET, score = hạn vật lý (ms);
  - `index`: ZSET.

  Hai ZSET có `PEXPIRE` = TTL + lease TTL, gia hạn mỗi lần ghi.
- **Owner trong phong bì là SHA-256 của subject**, không phải subject. Đây là lựa chọn chặt hơn đề bài một chút
  ("gồm owner"): so sánh chủ sở hữu vẫn chính xác, nhưng id người dùng không nằm trong Redis.
- **Header cố định thứ tự** để Lua đọc bằng một pattern neo đầu chuỗi, không cần `cjson`. Java đọc lại toàn bộ JSON
  và kiểm tra header khớp state (revision, `expiresAtMs`, id).
- **TTL vật lý dùng `PX`/`PEXPIRE` tương đối** (= `expiresAt − now`), không dùng `PEXPIREAT`, để không phụ thuộc
  lệch giờ giữa app và Redis. Hết hạn logic do Java so với `Clock` (giống InMemory). ZSET dọn theo `now` của app.
- **Thứ tự kiểm tra khi xin lease** giống InMemory: thiếu, sai owner hoặc hết hạn (khi không bận) → `NOT_FOUND`;
  sau đó `SESSION_BUSY`; sau đó `REVISION_CONFLICT`. Khi cấp lease, state và hai ZSET được kéo dài ít nhất bằng lease
  TTL; hội thoại đang bận không bao giờ hết hạn giữa lượt.
- **Commit**: chỉ ghi khi token lease còn đúng và revision đang lưu bằng revision lúc vào lượt. Ghi state, đặt TTL
  trượt, cập nhật ZSET và xoá lease trong một script. Lease mất hoặc sai revision → `REVISION_CONFLICT`, không ghi đè.
  Quy tắc hủy (`commit(state, cancelled)`) và bị thay thế (`SUPERSEDED`) kiểm tra dưới monitor của hội thoại, cùng
  monitor với supersede, nên chỉ một trong hai thắng (như InMemory).
- **`close()`** so sánh token rồi xoá. Nếu Redis lỗi lúc đóng, chỉ ghi WARN; lease TTL sẽ phục hồi.
- **`MessageIngress` trong tiến trình**: mỗi id một `Coordination` (generation, active, pending, token lease local).
  Coordination bị bỏ khi rảnh và (generation = 0 hoặc hội thoại đã hết hạn logic), giống InMemory xoá cùng hội thoại.
  Request lạ, sai owner hoặc cũ không tạo được coordination có generation.
  - Lease do tiến trình đã chết để lại: message chờ tối đa thời gian handoff (thăm dò mỗi 50 ms) rồi `SESSION_BUSY`.
- **`begin(id, rev)`** (hội thoại không owner, chỉ dùng nội bộ hoặc test): Redis store luôn trả `NOT_FOUND`.
  Đường public luôn có owner.

## 4. Lệnh đã chạy và kết quả

Môi trường: Windows, Java 21, Maven 3.9.9 offline. Worktree riêng `../checkinn-redis-store` vì checkout chính có thay
đổi local (Dockerfile, docker-compose, pom, .idea) xung đột với master mới; những thay đổi đó không bị đụng tới.

**Ghi chú môi trường (không phải lỗi code).** Lần chạy baseline đầu trong worktree mới có 85 failures, 349 errors.
Nguyên nhân: `core.autocrlf=true` checkout các dataset hoặc resource bị ghim SHA-256 thành CRLF. Đã checkout lại đúng
byte LF của commit cho `Docs/ai-agent` và resource của service (`git -c core.autocrlf=false checkout`). Nội dung giống
hệt commit; không file nào bị sửa hay commit.

| Lần chạy | Lệnh | Tests | Failures | Errors | Skipped |
| --- | --- | --- | --- | --- | --- |
| Baseline (master `f0cd873`, chưa sửa, sau khi sửa line ending) | `mvn -o -B -ntp -f ai-agent-service/pom.xml test` (đã xoá `TEST-*.xml` trước) | 1712 | 0 | 0 | 7 |
| Sau thay đổi | như trên | 1814 | 0 | 0 | 43 |
| Sau sửa review (`StoreCommitRefusalTest`, 10/12) | như trên | 1816 | 0 | 0 | 43 |
| Opt-in Redis thật | `CHECKINN_AGENT_REDIS_TEST=true CHECKINN_AGENT_REDIS_PORT=16390 mvn ... -Dtest=RealRedisConversationStoreContractTest,OrderedIngressRealRedisTest` | 36 | 0 | 0 | 0 |

Chênh lệch so với baseline: +102 test mới (66 chạy mặc định: contract InMemory 17, contract FakeRedis 22, offline 9, chọn store 3, OrderedIngress với FakeRedis 14, API khi Redis lỗi 1; 36 ca Redis thật bị skip nếu không bật). Skipped 7 → 43 đúng bằng 36 ca opt-in. 1712 test cũ vẫn xanh, không có failure hay error mới. `BUILD SUCCESS`.

Test chập chờn `AgentApiRedisClientFailureTest.connectionRefusedFailsClosedFast`: qua ngay lần chạy này (0,135 s), không cần chạy lại.

**Redis thật dùng để test.** Container `redis:7-alpine` (Redis 7.4.12) mới và rỗng, chỉ bind `127.0.0.1:16390`,
`--save "" --appendonly no`, tự xoá khi dừng. Không phải Redis của stack, không có dữ liệu thật.
- Trước khi chạy lần hai, đã đặt sẵn 3 key canh (`auth:session-generation:…`, `auth:revoked-token:…` có TTL, `other:unrelated`).
- Sau 36 ca, cả 3 key còn nguyên giá trị và TTL, và `DBSIZE` = 3: không còn key `agent:conversation:*` nào.

Các ca opt-in chứng minh trên Redis thật (Lua chạy thật):
- tạo và đọc theo owner;
- `NOT_FOUND` giống nhau cho id lạ, sai owner, sai dạng hoặc hết hạn;
- trần 10 / owner và trần tổng;
- `REVISION_CONFLICT`, `SESSION_BUSY` (owner kiểm tra trước busy);
- commit bằng lease đã hết hạn thất bại và không ghi đè;
- lease bỏ dở sau "crash" chặn lượt sau đến khi hết TTL, rồi lượt sau vào được;
- TTL trượt; hội thoại đang bận không hết hạn giữa lượt, còn lượt message thì bị `EXPIRED`;
- restart (instance store mới trên cùng Redis đọc lại state, so từng field);
- state không đọc được / sai phiên bản → `NOT_FOUND`, không xoá, không để lại lease;
- text đã che lưu trong Redis;
- toàn bộ 14 ca `OrderedIngressTest`.

## 5. Bỏ qua, chặn và rủi ro còn lại

- **Chưa hỗ trợ nhiều instance.** Thứ tự tin nhắn nằm trong tiến trình. Hai instance trên cùng Redis vẫn không ghi
  đè nhau (lease và CAS theo revision), nhưng mất ngữ nghĩa supersede/handoff giữa các instance. Bước 2 chưa làm.
- **Eviction**: nếu Redis đặt `maxmemory-policy` có eviction, key agent và `auth:*` dùng chung bộ nhớ, nên key agent
  có thể đẩy key phiên đăng nhập ra (và ngược lại). Trường hợp xấu nhất khoảng 1000 × trần 1 MiB; thực tế nhỏ hơn
  nhiều (mức đo ở mục 2). Chưa cấu hình Redis vì ngoài phạm vi.
- **AOF**: Redis trong `docker-compose.yml` chạy `appendonly yes`, nên state (text đã che SĐT/email, tiêu chí tìm kiếm,
  evidence) nằm trên đĩa trong tối đa khoảng 30 phút cộng thời gian rewrite AOF.
- **Commit mơ hồ khi Redis timeout**: nếu script COMMIT đã chạy nhưng trả lời bị timeout, client nhận 503 dù state đã
  lên revision mới. Lượt gửi lại với revision cũ sẽ nhận `STALE_REVISION` và frontend tải lại. Không ghi đè, không mất state.
- **Sau restart, `ingressGeneration` bắt đầu lại từ 1** cho hội thoại cũ, vì ordering ở trong tiến trình. Các request
  cũ đã chết cùng tiến trình.
- **Lease bỏ lại khi Redis lỗi lúc `close()`**: hội thoại bận tới 60 s (`SESSION_BUSY` 409), rồi tự phục hồi.
- **Trần kích thước**: projection cực dày số nhỏ có thể vượt 1 MiB; khi đó lượt bị từ chối (503), không cắt bớt.
- **Fake Redis offline** mô phỏng từng script bằng Java; độ đúng của Lua chỉ được chứng minh bằng bộ opt-in (đã chạy, mục 4).
- **Không chạy**: Docker stack hay Gateway (giai đoạn 6), frontend, Redis hosted. Không đổi cấu hình Redis server
  hay ACL, không đổi schema.
