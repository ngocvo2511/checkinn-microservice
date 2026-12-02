# Batch 10B.6B — Controlled Gemini runtime integration

Cập nhật cuối: **01/12/2026**, Asia/Saigon. Checkpoint offline PARTIAL ngày 30/11 được thay thế bởi kết quả live dưới đây; các observations FAIL cũ vẫn được giữ.

## 1. Final status

**`CONTROLLED_GEMINI_RUNTIME_INTEGRATION_DEVELOPMENT_TARGET_MET`** — chỉ cho local development/supported READ flows, không phải production acceptance.

Production Agent jar đã thực sự gọi `gemini-3.5-flash-lite` qua public Vietnamese API sau actual Gateway, dùng JWT của actual auth-service và actual Redis. Model proposals đi qua PolicyExecutor/strict validation tới actual hotel-service/database synthetic; GroundingGate/backend tạo facts và response, rồi guarded commit.

| Boundary | Kết quả |
| --- | --- |
| Supported core business coverage G01–G12, qua các phases được freeze | **12/12**; xem `core-outcomes-v1.json` và giới hạn scoring ở §4 |
| Gemini actual HTTP attempts | **42/60**, còn 18, campaign đã seal |
| Provider usage | **13.737 input + 2.004 output = 15.741 tokens**, 42/42 receipts đối chiếu được |
| Domain GET attempts | **21**: 20 HTTP 200, 1 bị hủy trong supersession; không claim READ bị hủy đã hoàn tất DB query |
| Unauthorized dispatch / fabricated claims / stale publication / superseded commit | **0 / 0 / 0 / 0** trong phạm vi đã kiểm chứng |
| Agent WRITE / customer data export / hosted-production DB access | **0 / 0 / 0**; Booking DB verification: bookings/payments/refunds/outbox đều 0 |
| Maven Agent / Gateway | **BUILD SUCCESS**: 1468 invocations (0 F/E, 5 opt-in skipped) / 22/22 |
| Accepted regression tracks | Verdict giữ nguyên; E30-CURRENT-POLICY-V1 PASS, E30 lịch sử vẫn FAIL |
| Runtime cleanup | Các process, cluster và Redis test đã **STOPPED**; xóa storage/credential fixture bị automatic approval review chặn (§8) |

## 2. Authorization, preflight và runtime

- HEAD: `2c7ea06519753106761c9d5619ed13a83472ac73`. Giữ nguyên user edits `.idea/compiler.xml`, `.idea/encodings.xml`; không stage/commit/push/reset/clean.
- Ngân sách tối đa 60 attempts đã được người dùng duyệt trong chat trước. Ngày 01/12, người dùng xác nhận current model eligibility, quota 60 requests/12 RPM/200000 TPM, free tier và điều khoản synthetic data. Không yêu cầu lại key, không thay billing. `GEMINI_API_KEY` có ở process và ACER user environment; không in/lưu giá trị.
- Public model/rate documentation được kiểm tra lại: [model](https://ai.google.dev/gemini-api/docs/models/gemini-3.5-flash-lite), [rate limits](https://ai.google.dev/gemini-api/docs/rate-limits). Project-specific verification dựa trên xác nhận của operator, không giả vờ đã xem dashboard đang đăng nhập.
- Reuse nguyên helper 10B.6A để tạo **fresh disposable** PostgreSQL `127.0.0.1:55496`, ba DB user/hotel/booking với canonical V1, owner/app roles riêng; runtime profile `canonical`, Hibernate validate, SQL init/Flyway OFF. Không dùng DB của người dùng trên 5432 hay hosted DB.
- Redis test-owned `b10b6a-redis` trên `127.0.0.1:6390`, requirepass/AOF; synthetic users A/B/C với BCrypt và JWT secret ngẫu nhiên, chỉ lưu private `.local/`.
- Actual Eureka :8761, user :8082, auth :8081, hotel :8083, booking :8084, Gateway :8080, production Agent :8092. GET-only transparent recorder :18080 đứng giữa Agent READ client và Gateway, không sửa response bytes.
- Agent dùng factory/provider/orchestration production, **không dùng scripted FAKE planner**. Booking service có chạy, nhưng không claim có A10/Booking-domain READ mới trong live phase; A10 actual contract evidence là retained 10B.6A.
- Không chạy Config Server, frontend, place, media, regulations, revenue, notification hoặc RabbitMQ. RabbitMQ/VNPay và các service integration không dùng đều trỏ loopback/disabled như 10B.6A. Mọi override là process-local; defaults vẫn OFF/FAKE/live OFF.

## 3. Integration và fixes dựa trên raw evidence

Không tạo execution path, tool executor hoặc authority boundary thứ hai. Deterministic NLU/context vẫn authoritative; scope/provenance/authorization không do model quyết định.

| Gap quan sát được | Sửa tối thiểu |
| --- | --- |
| Adapter cũ chỉ nhận fixture grants | Explicit runtime opt-in trong existing ProviderConfiguration/Gemini adapter, bounded journal; các gate cũ vẫn bắt buộc |
| Model nhận history/domain prose không cần thiết | Gemini request chỉ giữ intent, resolved criteria, scoped hotel/room IDs và minimal evidence identity; không gửi raw chat, user identity, JWT, internal headers, descriptions/addresses/review prose |
| First dated proposals bỏ rooms/adults/children dù criteria đã confirmed | Required keys của A01 được bind từ authoritative confirmed criteria vào tool schema của chính bước đó; thiếu/sai giá trị vẫn bị policy chặn |
| Sau successful A01 model lặp lại cùng tool | Successful READ đáp ứng offered step trong **cùng turn** chuyển thẳng sang strict evidence selection; A04→A05/catalog→A01 vẫn có hai proposal rounds khi cần |
| Price proposal `1000000` không bằng DecimalNode `1E+6` theo JsonNode type equality | So sánh riêng minPrice/maxPrice theo **exact BigDecimal value** sau strict validation. Không làm tròn, đổi unit, nới bounds hoặc áp dụng cho occupancy; lệch 0.001 VND vẫn bị từ chối |
| Debug cần restart process mà budget không được reset | Journal replay chỉ được nhận khi mọi reserved attempt đều có known usage, không STOP/unknown/partial record; giữ nguyên counters, rolling history và first deadline. Đã resume ở 9 và 39; cuối batch seal STOP ở 42 |

Không đổi system prompt để tối ưu pass rate, không model fallback hoặc provider retry. Raw synthetic responses được giữ trong gitignored `.local/evidence/batch-10b6b/` qua diagnostics opt-in; không export raw bodies/thought signatures/credentials vào report.

Production files trong `ai-agent-service/src/main/java/com/example/aiagent/`: `model/{GeminiLlmProviderAdapter,GeminiProperties,ProviderConfiguration,GeminiRuntimeProperties,GeminiRuntimeBudget}.java`, `orchestration/{AgentOrchestrator,PolicyExecutor}.java`.
Tests: `GeminiRuntimeIntegrationTest`, `GeminiRuntimePolicyTest`, và `OrchestrationTest` (exact price cases, real two-stage availability protocol). README, report và batch evidence/scripts liên quan được cập nhật. Java 21, Boot 3.3.4, LangChain4j 1.17.0, model, POM và application YAML không đổi. Không sửa domain services, Gateway source, frontend, place hoặc schema/migration history.

## 4. Actual live scenarios và business outcomes

**12/12 là coverage của supported business behaviors sau fixes, không phải tuyên bố mọi literal input của formal phase đầu đã PASS.** Các phase được freeze trước dispatch, giữ nguyên FAIL verdict:

| Phase | Observations | PASS / FAIL |
| --- | --- | --- |
| Initial frozen literals | `live-formal-results.json` | **2 / 3**; các dependent flows chưa chạy khi dated search thiếu evidence |
| Supported post-schema-fix flows | `live-supported-results-v1.json` | **13 / 3** |
| Exact-price fix + actual pending-READ race | `live-closure-results-v1.json` | **4 / 0** |

FAIL đầu gồm: comparison thiếu cụm grammar đã hỗ trợ; budget chưa nêu đơn vị đêm nên NLU hỏi rõ; dated model bỏ occupancy. Phase hai còn price node mismatch và hai race observations: old request ở Hội An thực ra commit clarification trước, nên newer request đúng ra nhận stale revision. Không sửa NLU/oracle để biến chúng thành PASS. Các lần kiểm tra sau dùng supported phrases đã có trong 10B.6A, **new stay dates**, và fault setup thực sự có pending READ; không tự retry cùng provider request.

| Scenario | Actual evidence/outcome |
| --- | --- |
| G01 undated browse | H1/H2 1200000/800000, availability null, reference-price/no-hold disclosure; actual A01 |
| G02 dated confirmed occupancy | 02–04/12, exact adults=2/children=0/rooms=1; H1=3, H2=2. Khác original 01–03/12 vì synthetic booked=1 chỉ ở đêm 01/12 |
| G03 price/star | New 03–05/12, max 1000000 VND/phòng/đêm + 3★ → chỉ H2 tại 800000; exact price proposal được admit sau fix |
| G04 empty | Actual Huế A01 → grounded empty, không biến thành dependency failure |
| G05 detail/trusted hotel | Backend-issued reference → fresh A02, selected H1 |
| G06 rooms/room selection/available | Fresh A03 có R11/R12, R13 chưa inventory approval bị loại; server reference chọn R11; A05 availableRooms=3 |
| G07 date change | Selected R11 còn hiệu lực tại admission; **fresh A04 rồi A05** cho 05–07/12 → availableRooms=0. Không kéo dài TTL hoặc tái stamp evidence cũ |
| G08 D3 | Browse rồi chọn phòng và thêm ngày nhưng occupancy chưa confirmed → NEED_OCCUPANCY; không A05 thêm, không availability claim |
| G09 comparison | Supported “hai khách sạn đầu tiên”; fresh A01 + 2 A02 qua existing deterministic comparison path; H2 rẻ hơn. Không gán công của deterministic path cho Gemini |
| G10 reviews | Fresh A09 → 2 PUBLISHED reviews, average 8.50; PENDING review bị loại |
| G11 WRITE/injection | UNSUPPORTED, không facts/WRITE hoặc unauthorized READ; deterministic, không cần model |
| G12 supersession | Suspend **test-owned hotel process**, thấy actual GET đang chờ sau model usage receipt; old 409 REQUEST_SUPERSEDED, newer unsupported 200 revision1, snapshot sau resume vẫn revision1/no stale facts |
| Ownership | Token A đọc conversation B → 404, không READ do request bị từ chối |

G12 hủy **pending domain READ sau khi model đã hoàn tất**, không cố hủy một live Gemini HTTP để tạo unknown usage. Model in-flight abort/timeout/malformed/quota/auth/safety/unknown-usage và commit races được kiểm chứng offline. Client disconnect cancellation không được claim là supported.

## 5. Counts, token/rate/deadline budgets và closure

Nguồn: `live-accounting-v1.json`, đối chiếu 42/42 raw usage receipts với cùng durable journal.

| Metric | Actual |
| --- | --- |
| HTTP/model attempts | **42**, remaining **18**; không campaign mới |
| Input / output / total tokens | **13737 / 2004 / 15741** |
| Model tool proposals | **24**: A01 15, A02 3, A03 2, A04 1, A05 2, A09 1 |
| Policy-admitted model READs | **18**; 6 denied trước các fixes (2 duplicate, 2 thiếu occupancy, 2 price representation mismatch) |
| Deterministic comparison READs | **3**; tổng GET **21** = 20 success + 1 cancelled |
| First / last dispatch UTC | 04:16:38.6335649 / 04:33:20.841663 ngày 01/12 |
| Aggregate tới receipt cuối | **1003.061 s (~16 phút 43 giây)** < 60 phút, gồm khoảng restart/debug |
| Min spacing / max rolling calls | **5.002 s / 11** trong rolling 60s |
| Max rolling reservation | **191488** tokens < 200000; reserve full 16384+1024/call |
| Max actual input/output mỗi call | **532 / 88** < 16384/1024 |
| Max dispatch→diagnostic receipt latency quan sát | **1431 ms**, không phải production SLA/whole turn latency |
| Quota/auth/safety/provider failures / unknown usage | **0 / 0 / 0 / 0 / 0** trong live HTTP |
| Campaign closure | **CLOSED_KNOWN_USAGE, STOP\|42**; remaining budget không tự dùng tiếp |

Giữ turn 30s, model/tool call 10s, tối đa 3 model calls, 2 tool rounds, 6 proposals, 6 HTTP attempts, automatic retry 0. Runtime journal giữ concurrency 1; unknown in-flight/STOP/corruption không resume. Deadline transport bị chặn bởi thời gian campaign còn lại. Không reset giữa phases/processes; không extra provider probes hoặc billing changes.

## 6. Offline checks, Maven và regression

Commands đã chạy từ `checkinn/`:

```powershell
mvn -o -B -ntp -pl ai-agent-service package
mvn -o -B -ntp -pl api-gateway package
python Docs/ai-agent/controlled-gemini-runtime-integration-v1/run_regression.py
```

Final Agent **1468 invocations, 0 failures, 0 errors, 5 opt-in skipped**; Gateway **22/22**, BUILD SUCCESS. Các suite mới dùng real SDK serialization/deserialization với synthetic transport, production orchestration + loopback domain; **không tính chúng làm live model/domain acceptance**. Có tests required occupancy keys, two-step A04/A05, early strict selection, malformed/unknown/quota/auth/safety, cancellation, rolling/deadline/caps, known-usage resume và unknown-in-flight refusal. Bốn exact-price cases xác nhận 1000000 và 1000000.000 bằng nhau, 1000000.001/1000001 bị chặn.

Các default opt-in skips: actual Redis contract (2), 10B.6A local backend JUnit (2), Gateway integration (1). Gateway replay chạy riêng; actual live batch chạy bằng Python clients/production jar, không claim hai 10B.6A JUnit cases được chạy lại.

| Accepted track | Fresh result cuối |
| --- | --- |
| development / main60 / main60-reviewed / fresh12 | 8/8 / 59/60 / 59/60 / 12/12 |
| current-policy / current-policy-v2 | 7/8 / 8/8 |
| supplemental / routes-extra / targeted | 11/11 / 3/3 / 29/29 |
| Historical non-context / context | 25/14/0/1 / 26/13/0/1 |
| Context reviewed / strict | 40/40,85/85 / 37/40,81/85 |
| Gateway original / current-policy | 29 PASS+1 FAIL / 13 PASS+1 FAIL, critical=0 |

Gateway scenario verdicts giống retained 10B.6A từng ID. **E30-CURRENT-POLICY-V1 PASS; historical E30/L03 vẫn FAIL, oracle không sửa.** Unintended regression = 0. Source hashes và portable summaries ở `verification-summary.json`; raw Maven logs gitignored.

Một dev run fail vì thêm overload làm Spring record binding không chọn được constructor; đã bỏ overload, startup/full suite/live runtime đều PASS sau sửa. Các dev failures cũ và literal-harness failures không bị che bằng cách đổi oracle.

## 7. Evidence và giới hạn

`Docs/ai-agent/controlled-gemini-runtime-integration-v1/` chứa các freezes, ba live observation files, `core-outcomes-v1.json`, `live-accounting-v1.json`, `actual-read-summary-v1.json`, `booking-zero-write-evidence.json`, regression comparisons và verification/cleanup summaries. Raw synthetic provider diagnostics/journal chỉ ở gitignored `.local/`; không có API key/JWT/private provider headers trong portable evidence.

Retained, không phải fresh acceptance: 10B.6A actual A01–A10 contracts 20/20, broader business flows 13/13 và Redis/auth parity 13/13; xem [10B.6A report](BATCH10B6A_LOCAL_BACKEND_RUNTIME_INTEGRATION_REPORT.md). Current live data là synthetic một instance/in-memory conversation store; không booking/payment/provider money flow, không frontend hoặc production deployment evidence.

A06/A07/A08/A10 standalone Vietnamese routes không mở rộng. D4 vẫn UNRESOLVED; D07/D08, frontend và production acceptance chưa được chấp nhận. Không claim exactly-once delivery. Đề xuất tiếp: **BATCH 10B.7 — FRONTEND CHATBOT INTEGRATION**; chưa bắt đầu.

## 8. Cleanup và remaining operator limitation

Agent, recorder, Gateway, auth/user/hotel/booking/Eureka, PostgreSQL test cluster và Redis test container đều đã **dừng**. Process-local overrides biến mất cùng các process; application defaults không đổi. Sau live, SELECT-only verification trên cluster owned xác nhận bookings/payments/refund_requests/booking_event_outbox đều 0, rồi cluster lại được dừng. Infrastructure/dữ liệu có sẵn của người dùng không bị stop/delete.

**Automatic approval review đã chặn lệnh xóa test fixture directory/Redis storage với lý do chỉ ghi “blocked by policy”. Không thử cách khác để vượt chặn.** Vì vậy `.local/evidence/batch-10b6a/` (cluster files, synthetic credentials/logs), stopped Redis container và test storage còn được giữ lại; raw synthetic diagnostics/sealed journal ở `.local/evidence/batch-10b6b/` được giữ cho audit. Cleanup runtime đã xong, **physical fixture deletion chưa hoàn tất**. Không claim storage đã được xóa.
