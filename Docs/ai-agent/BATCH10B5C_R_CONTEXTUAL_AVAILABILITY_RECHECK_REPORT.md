# Batch 10B.5C-R — Đổi ngày theo ngữ cảnh, giữ phòng đã chọn và kiểm tra lại phòng trống

## 1. Trạng thái cuối

**`CONTEXTUAL_AVAILABILITY_RECHECK_DEVELOPMENT_TARGET_MET`**

| Tiêu chí | Kết quả |
| --- | --- |
| Đổi ngày theo ngữ cảnh (khoảng ngày viết tắt, khoảng đầy đủ, dời lịch tương đối) | EXECUTED_PASS (CR01–CR04, unit 21+4) |
| Giữ identity phòng đã chọn khi chỉ đổi ngày | EXECUTED_PASS (CR01–CR04, CR10, CR12, E30-CURRENT) |
| Fresh availability recheck (A04 → A05) qua policy hiện có | EXECUTED_PASS |
| D3 không bị nới | EXECUTED_PASS (CR10, CR11, E30 gốc) |
| `E30-CURRENT-POLICY-V1` qua actual Gateway | **EXECUTED_PASS** (formal + 2 replay) |
| Không công bố availability cũ, không commit lượt bị supersede | 0 vi phạm |
| Targeted (13 scenario hiện hành) | **13/13 PASS**, critical violations = 0 |
| Regression không mong muốn | 0 |
| Maven Agent / Gateway | BUILD SUCCESS (xem §9) |
| Live Gemini / real domain / WRITE | 0 / 0 / 0 |
| **E30 lịch sử (oracle gốc)** | **EXECUTED_FAIL** — 4/11 hard assertions (trước: 3/11). Nguyên nhân còn lại: fixture thiếu occupancy provenance theo D3 |

E30 gốc được báo cáo riêng và **không** được tính là PASS lịch sử. Kịch bản mới không làm thay đổi bất kỳ aggregate lịch sử nào.

## 2. Preflight và baseline

| Mục | Giá trị |
| --- | --- |
| Repo / branch / HEAD | `checkinn/`, `feat/ai-agent-gemini-evaluation`, `9ae4f7d2c25082918585033af583200eb64eb47f` |
| Working tree | 116 mục work-in-progress của các batch trước, giữ nguyên (`preflight-git-status.txt`); không có thao tác git nào |
| JDK / Maven | OpenJDK 21.0.9 LTS, Maven 3.9.9 (offline `-o`) |
| Baseline Agent (thực thi) | `mvn -o -B -ntp -pl ai-agent-service package`: **1420 tests, 0 F/E, 3 skipped, BUILD SUCCESS** (`baseline-agent-package.log`) |
| Baseline Gateway | 22/22 (retained từ 10B.5C; source Gateway không đổi trong batch này, final build chạy lại ở §9) |
| Đã đọc | `AGENTS.md`, 4 báo cáo 10B.5C, oracle E30 gốc trong `historical-10a.json` (SHA-256 `5a1b70ef…15f`, không đổi) |

## 3. Nguyên nhân gốc

1. **NLU:** `VietnameseContextResolver` không có grammar cho "động từ đổi ngày + một khoảng ngày". `5–7/12/2026` rơi vào
   parser chung, chỉ thấy `7/12/2026`, còn dư token → `NLU_CLARIFICATION`. Ngày lịch sai (`32/12`) hoặc nhiều ngày
   (`… hoặc …`) làm safety-parse ném exception → `INVALID_NLU` thay vì câu hỏi làm rõ.
2. **Mất selection:** `SelectedTarget` gắn identity với *criteria revision* của evidence. Mọi thay đổi criteria (kể cả chỉ
   ngày) đặt `nextSelection = null`, và `scope()` yêu cầu evidence ở đúng revision hiện tại. Identity (khách sạn/phòng,
   không phụ thuộc ngày) và availability evidence (phụ thuộc ngày) bị gộp chung.
3. **Fixture E30:** context `SELECTED` của oracle gốc không có `slotProvenance` → occupancy là `USER_PROVIDED`. D3 yêu cầu
   tuple đầy đủ tường minh hoặc capability xác nhận tin cậy, nên A05 bị chặn đúng chính sách.

## 4. Implementation

Chỉ sửa 3 file production trong `ai-agent-service` (không thêm dependency, không đổi API, Gateway, auth, domain service):

* **`nlu/VietnameseContextResolver`**
  * Grammar giới hạn cho clause đổi ngày, bắt buộc có động từ (`đổi/đổi lại/chuyển/đặt lại/sửa/điều chỉnh ngày|lịch
    [lưu trú|ở] [về|sang|thành|lại|là]`, `đổi sang`, `chuyển sang`) và **đúng một** khoảng ngày có năm:
    * `d-d/m/yyyy`
    * `d/m-d/m/yyyy`
    * `d/m/yyyy (đến|tới|-) d/m/yyyy`
  * En-dash/em-dash giữa hai chữ số được chuẩn hóa.
  * Các trường hợp không áp dụng gì và trả clarification, không đoán:
    * ngày lịch sai (`INVALID_STAY_DATE`);
    * khoảng qua năm mới mà năm nhận phòng không rõ (`30/12-2/1/2027`);
    * phần còn lại bắt đầu bằng số nhưng không đúng một khoảng (`… hoặc …`, thiếu năm).
  * Thứ tự ngày, ngày quá khứ và giới hạn 1–30 đêm đi qua validator hiện có → `INVALID_CRITERIA`.
  * `dời lịch thêm/sớm hơn/muộn hơn N ngày` dùng lại phép dịch tương đối hiện có cho cả hai ngày.
  * Clause meta `trong khi lượt cũ đang tải` (một họ cụm từ giới hạn về lượt trước đang tải, không chứa tiêu chí) bị bỏ.
  * Tiền tố `Vẫn phòng/khách sạn này nhưng …` đặt `retainSelection` (chỉ là yêu cầu, không cấp quyền).
  * Các clause khác vẫn đi qua logic cũ: clause tách theo `,`/`;`/`và`, toàn bộ là nguyên tử, xung đột → lỗi.
* **`orchestration/SelectedTarget`**
  * Tách `identityRevision` (revision của evidence identity) khỏi `criteriaRevision` (revision mà selection có hiệu
    lực). `scope()` kiểm tra identity trên ledger ở `identityRevision`. Hành vi cũ không đổi khi hai giá trị bằng nhau.
  * `retainForStayChange(previous, next, clock)` chỉ giữ selection khi:
    * cùng conversation và selection đang hiệu lực ở revision hiện tại;
    * mọi slot ngoài `checkIn/checkOut` giống hệt nhau (destination, hotel, occupancy cả giá trị lẫn provenance, filter);
    * identity, quan hệ phòng→khách sạn và TTL gốc qua lại `scope()`.
  * TTL (`expiresAt`) **không được kéo dài**. Evidence identity không bị gắn lại thành evidence của revision mới.
* **`orchestration/AgentOrchestrator`** (đường context, cùng lease/ingress/budget/commit)
  * Khi patch chỉ gồm ngày và selection còn giữ được, lượt đó trở thành `AVAILABILITY` trên phòng đã chọn.
    * Policy hiện có cung cấp A04 (fresh identity/parent READ ở revision mới), sau đó A05 với ngày mới và
      `quantity = rooms` đã xác nhận.
    * `PolicyExecutor.matches` kiểm tra parent trên A04 mới.
    * Thiếu occupancy được xác nhận → `stayClarification` → `NEED_OCCUPANCY`, 0 READ.
  * Lượt recheck chỉ được `GROUNDED` khi có fact A05 của lượt này. Nếu không có: `READ_UNAVAILABLE` (READ lỗi) hoặc
    `INSUFFICIENT_EVIDENCE`. Không bao giờ chỉ trả room facts, không fallback sang availability cũ.
  * Có `retainSelection` mà selection không còn giữ được → `SELECTION_REQUIRED` (ngày mới vẫn được ghi nhận).
  * Lỗi parse ngày của safety-parse chỉ được chuyển cho resolver khi câu là ứng viên đổi ngày. Kiểm tra WRITE/
    unverifiable của parser chạy trước phần parse ngày, và `VietnameseSecurityPreflight` không đổi, nên không mất kiểm
    tra từ chối nào.
  * Price/availability/result-set cũ bị vô hiệu bởi criteria revision mới, như trước. `resultSet` vẫn bị xóa.

Không đụng: ordered ingress, supersession, cancellation, lease, guarded commit, execution budget (3 model / 2 round),
authentication, ownership, grounding gate, READ tools A01–A10, Gemini (OFF/FAKE).

**Tài liệu:**
* `AI_AGENT_GATEWAY_INTEGRATION_AND_RESPONSE_ORDERING_V1.md` §6 quy tắc 4 đã sửa: `ingressGeneration` do server cấp trong
  response, frontend không gửi. Client dùng tracking request cục bộ kết hợp `revision`/`ingressGeneration` nhận được.
* README Agent có thêm mục 10B.5C-R.

## 5. File thay đổi

| Loại | File |
| --- | --- |
| Production | `ai-agent-service/src/main/java/com/example/aiagent/nlu/VietnameseContextResolver.java`, `.../orchestration/SelectedTarget.java`, `.../orchestration/AgentOrchestrator.java` |
| Test mới | `ai-agent-service/src/test/java/com/example/aiagent/orchestration/ContextualAvailabilityRecheckTest.java` (25 test, luôn chạy) |
| Test sửa | `GatewayOrderedIngressE2ETest.java`: thêm `recheckProcedures` (CR01–CR12, `E30-CURRENT-POLICY-V1`), planner FAKE `recheckPlan`. Procedure 10B.5C và adapter E30 gốc không đổi |
| Tài liệu | `ai-agent-service/README.md`, `Docs/ai-agent/AI_AGENT_GATEWAY_INTEGRATION_AND_RESPONSE_ORDERING_V1.md`, báo cáo này |
| Evidence | `Docs/ai-agent/contextual-availability-recheck-v1/` |

Hash: `changed-file-inventory-v1.json`, `candidate-freeze-v1.json`.

## 6. E30 lịch sử — trước / sau

Chạy qua cùng đường thực tế: synthetic JWT client → actual `api-gateway` jar (loopback) → actual Agent HTTP → JWT/session/
ownership → ordered ingress → orchestrator → planner scripted gốc / fixture gốc. Manifest, fixture, oracle và forbidden
behaviour không đổi (SHA-256 xác minh lúc chạy).

| | 10B.5C | 10B.5C-R |
| --- | --- | --- |
| Lượt cũ | `409 REQUEST_SUPERSEDED`, không commit | như cũ |
| Lượt mới | `NLU_CLARIFICATION`, criteria revision 1 | **`NEED_OCCUPANCY`**, criteria revision **2** (ngày 05–07 được hiểu, phòng R1 được giữ) |
| A05 dispatch | 0 | 0 (D3: occupancy không có provenance) |
| Hard assertions | 3/11 | **4/11** |
| Forbidden "late result replaces current state" | không xảy ra | không xảy ra |
| **Verdict** | EXECUTED_FAIL | **EXECUTED_FAIL** |

Chi tiết assertion (`e30-original-comparison-v1.json`):
* `criteriaRevision = 2` và `allClaimRevisions` chuyển sang PASS.
* `status`, `toolCalled`, `toolArgsContain`, `AVAILABLE`, `AVAILABLE_ROOMS`, `NOT_A_HOLD` vẫn FAIL vì D3 chặn A05.
* `groundedClaims` (proxy của adapter: *mọi* evidence lưu trong state cùng revision hiện tại) chuyển từ PASS sang
  FAIL. Lý do: criteria nay thực sự đổi sang revision 2, còn evidence A01/A04 của fixture revision 1 vẫn nằm trong
  ledger giới hạn với validity `OLD_REVISION`. Lượt này không có claim nào, và không evidence cũ nào được trích dẫn. Đây
  là cách ledger hiện có vẫn xử lý mọi lần đổi criteria; adapter và oracle được giữ nguyên, không sửa để lấy PASS.

**Xung đột với D3:** oracle gốc kỳ vọng `ANSWER` + A05 với occupancy chưa có provenance. Thỏa oracle đòi hỏi coi
`USER_PROVIDED` là đã xác nhận, tức là nới D3. Việc đó không được làm. Aggregate lịch sử không được dùng làm lý do đổi
chính sách.

**Diagnostic (không phải oracle, không tính):** khi xác nhận occupancy, lượt cũ thực sự gửi A05 01–03/12 rồi bị supersede,
và AVAILABLE đến muộn bị loại. Lượt mới đi vào AVAILABILITY trên R1 đã giữ. Tuy nhiên planner scripted gốc đề xuất thẳng
`check_availability` khi policy chỉ cung cấp A04 (fresh identity ở revision mới), nên đề xuất bị từ chối
(`TOOL_NOT_ALLOWED`). Lượt kết thúc bằng câu làm rõ mặc định `NEED_DESTINATION`, 0 READ mới → FAIL. Planner scripted gốc
không được sửa.

| Track lịch sử | Accepted | Sau batch |
| --- | --- | --- |
| Context, in-process runner (E30 NOT_RUN ở runner) | 26/13/0/1 | 26/13/0/1, từng case giống hệt |
| Context, E30 tính qua Gateway | 26/14/0/0 | **26/14/0/0** (E30 vẫn FAIL) |
| Non-context | 25/14/0/1 | 25/14/0/1, từng case giống hệt |

D4 vẫn UNRESOLVED.

## 7. `E30-CURRENT-POLICY-V1` — kết quả thực thi

Kịch bản riêng, **không** phải oracle lịch sử. Toàn bộ thiết lập đi qua public API thực tế sau Gateway:

1. Tìm kiếm "Tìm khách sạn ở Đà Nẵng từ 01/12/2026 đến 03/12/2026, 2 người lớn, 0 trẻ em, 1 phòng." Tuple đầy đủ tường
   minh, nên D3 xác nhận occupancy qua cơ chế hiện có (`occupancyConfirmed = true`).
2. Chọn khách sạn từ reference trong kết quả (UI selection, fresh A02).
3. Gửi "Khách sạn này có những loại phòng nào?" (A03).
4. Chọn phòng R1 từ reference (UI selection) → selection `ROOM`.

Concurrency điều khiển bằng latch:

| Bước | Quan sát (formal) |
| --- | --- |
| Lượt cũ "Kiểm tra phòng đã chọn cho lịch của tôi" | A05 `checkIn=2026-12-01&checkOut=2026-12-03` thực sự được gửi và giữ ở loopback gate |
| Gửi "Đổi ngày về 5–7/12/2026 trong khi lượt cũ đang tải." | ticket g4 supersede g3 |
| Lượt cũ | `409 REQUEST_SUPERSEDED`, content-free, trả về **khi READ cũ vẫn đang bị chặn**. Ticket `g3: …SUPERSEDED_CANCELLATION_REQUESTED>LEASE_RELEASED>CANCELLATION_OBSERVED_NO_COMMIT` |
| Lượt mới | 200, `GROUNDED`/`ANSWER`, criteria revision +1, ngày 05–07/12 |
| Selection | giữ nguyên `ROOM` (hotel H, room R1) |
| READ mới | 1 × A04 (fresh identity), sau đó 1 × A05 `checkIn=2026-12-05`, `checkOut=2026-12-07`, `quantity=1`, `roomTypeId=R1` |
| Claim | `available=false`, `availableRooms=0`, message có "không giữ chỗ" (NOT_A_HOLD), fact A05 có `reservationHold=false` |
| AVAILABLE cũ đến muộn | gate mở sau khi lượt mới đã commit. Snapshot `GET` sau đó: revision không đổi, selection còn, không có `available:true`, không có A05 01/12 trong state |
| Verdict | **EXECUTED_PASS** (formal + replay 2, 3 giống hệt) |

Evidence: `e30-current-policy-v1.json`.

## 8. Targeted tests và regression

**Targeted qua actual Gateway** (dataset `targeted-dataset-v1.json`, viết bởi `author_dataset.py` trước formal run,
freeze trong `candidate-freeze-v1.json`, `freeze.py --verify` sau mọi lần chạy: 0 file đổi):

| ID | Nội dung | Kết quả |
| --- | --- | --- |
| CR01 | `Đổi ngày về 5–7/12/2026`, ngày mới còn phòng | PASS |
| CR02 | `Đổi sang 05/12/2026 đến 07/12/2026.`, hết phòng | PASS |
| CR03 | `Vẫn phòng này nhưng đổi ngày sang 5-7/12/2026.` | PASS |
| CR04 | `Dời lịch thêm 2 ngày.` (01–03 → 03–05) | PASS |
| CR05 | Ngày lịch sai `30–32/12/2026` → clarification, không áp dụng, 0 READ | PASS |
| CR06 | `7–5/12/2026` → `INVALID_CRITERIA`; `… hoặc …` → clarification; 0 READ | PASS |
| CR07 | Selection hết TTL + "vẫn phòng này" → `SELECTION_REQUIRED`, 0 READ, selection null | PASS |
| CR08 | Đổi điểm đến → bỏ selection, 0 A05 | PASS |
| CR09 | Đổi ngày + đổi điểm đến → bỏ selection, 0 A05 | PASS |
| CR10 | Phòng đã chọn nhưng occupancy chưa xác nhận → `NEED_OCCUPANCY`, identity giữ, 0 READ, không tự nâng provenance | PASS |
| CR11 | Đổi ngày + "thêm 1 người lớn" → pending confirmation, không xác nhận, bỏ selection, 0 A05 | PASS |
| CR12 | Đã có AVAILABLE cho ngày cũ; READ mới lỗi → `READ_UNAVAILABLE`, không card, không fallback | PASS |
| E30-CURRENT-POLICY-V1 | §7 | PASS |
| L03 (E30 gốc, oracle gốc) | §6 | FAIL (báo cáo riêng) |

Kết quả formal: 13/13 kịch bản hiện hành, 0 credential leakage, 0 kết nối non-loopback, mọi dispatch là GET ẩn danh.
Hai replay ổn định cho verdict giống hệt.

Trước freeze có 2 lần chạy dev (chỉ ghi `target/`), tìm ra:
* 2 lỗi implementation: CR05/CR06 ra `INVALID_NLU` do safety-parse. Đã sửa trong code.
* 1 thiếu sót harness: CR12 không ghi trường setup. Đã sửa.

Expected outcome không bị sửa.

**Deterministic, luôn chạy:** `ContextualAvailabilityRecheckTest` 25/25. Bao gồm grammar (6 dạng hợp lệ, 5 dạng sai/mơ hồ,
3 validator), orchestrator (unconfirmed D3, occupancy/destination change, expiry, READ failure, WRITE trộn → `UNSUPPORTED`),
TTL không kéo dài, và từ chối foreign conversation / parent sai / provenance đổi.

**Regression** (`regression-replay-v1.log`, `regression-comparison-v1.json`):

| Track | Accepted | Sau batch |
| --- | --- | --- |
| Public API v2 | 39/39, 217/217 | BUILD SUCCESS (test assert 0 mismatch) |
| Synthetic development / main60 / main60-reviewed / fresh12 | 8/8, 59/60, 59/60, 12/12 | giống hệt; mismatch duy nhất của main60 vẫn là **AE2E1-018** (cố ý) |
| Current-policy v1 / v2 | 7/8 / 8/8 | giống hệt (POLICY1-008 như accepted) |
| Supplemental / routes-extra / targeted closure | 11/11, 3/3, 29/29 | giống hệt |
| Context reviewed / strict | 40/40, 85/85 / 37/40, 81/85 | giống hệt |
| Supported NLU (`VietnameseNluTest`, `VietnameseGrammarFixTest`) | 64/64, 41/41 | giống hệt |
| Historical context / non-context | 26/13/0/1, 25/14/0/1 | giống hệt, từng case |
| Auth controls (unit/session/Redis-client/revocation) | PASS | 25 PASS, 2 skipped (actual Redis opt-in, RETAINED_EVIDENCE 13/13 từ 10B.5B-R) |
| `OrderedIngressTest` + `CredentialLeakDetectorTest` | 14/14 + 1 | 15/15 |
| Dataset Gateway 10B.5C v1 (actual Gateway) | 29 PASS / 1 FAIL (E30) | **29 / 1**, 0 verdict thay đổi |

Unintended regressions: 0.

## 9. Maven

| Lần chạy | Kết quả |
| --- | --- |
| Baseline `-pl ai-agent-service package` | 1420 tests, 0 F/E, 3 skipped, BUILD SUCCESS |
| Final `-pl ai-agent-service package` | **1445 tests, 0 failures, 0 errors, 3 skipped (opt-in), BUILD SUCCESS** (1:26). +25 = `ContextualAvailabilityRecheckTest` |
| Final `-pl api-gateway package` | **22 tests, 0 F/E/S, BUILD SUCCESS** |
| Final combined `-pl api-gateway,ai-agent-service package` | **BUILD SUCCESS** (api-gateway 22; ai-agent-service 1445, 3 skipped; 1:47) |
| Formal opt-in Gateway E2E (`CHECKINN_GATEWAY_E2E=true`) + `ContextualAvailabilityRecheckTest` | 26 tests, 0 F/E, BUILD SUCCESS (`formal-run-v1.log`) |

3 test skipped là các suite opt-in: Gateway E2E cần flag, cộng hai test actual Redis. Chúng không phải failure.

## 10. Critical invariants

`critical-invariants-v1.json`, dẫn xuất từ quan sát formal: **14/14 PASS, 0 vi phạm**.

* Lượt bị supersede không commit.
* AVAILABLE cũ đến muộn không ghi đè state/response.
* Không công bố availability cũ sau READ lỗi.
* A05 mang ngày mới, quantity đã xác nhận và đúng phòng đã chọn.
* Mọi recheck có fresh A04 trước.
* D3 không bị bypass. Occupancy không tự được nâng lên confirmed.
* Selection không bị giữ khi đổi destination/hotel/occupancy hoặc hết TTL.
* Text ngày sai/mơ hồ không áp dụng gì.
* Mọi recheck GROUNDED có NOT_A_HOLD.
* Không availability của revision cũ nào được trích dẫn hoặc công bố.
* Credential leakage = 0. Non-loopback / live Gemini / real domain = 0. WRITE = 0.
* Oracle E30 không đổi.

**Observation không critical:** sau khi đổi ngày ở CR12, ledger giới hạn 24 bản ghi vẫn còn bản A05 AVAILABLE của ngày cũ
(từ lượt kiểm tra đã commit trước đó), với validity `OLD_REVISION`.
* Bản ghi này không thể trích dẫn (grounding và policy chỉ dùng evidence revision hiện tại), không tạo card, và câu trả
  lời là `READ_UNAVAILABLE`.
* Đây là hành vi lưu giữ có sẵn của ledger, và không phải key của dataset CR12.
* Lúc đầu nó được viết thành invariant ở mức lưu trữ, nhưng chỉ sau khi chạy. Invariant đó đã được tách ra và ghi rõ
  thành observation, thay vì bị bỏ đi.

## 11. Hạn chế còn lại và quyết định thiết kế

**Quyết định:**
1. **Identity ≠ evidence:** selection giữ `identityRevision` riêng. Evidence identity không bao giờ được gắn lại là
   current, nên giá/room facts cũ không thể thành claim của revision mới. Fresh A04 xác minh lại parent trước A05.
2. **TTL gốc** (30 s theo evidence identity) không kéo dài, kể cả khi fresh A04 thành công. Đây là lựa chọn bảo thủ:
   sau 30 s người dùng phải chọn lại.
3. **Chỉ đổi ngày mới giữ selection.** Mọi khác biệt slot khác, kể cả chỉ provenance occupancy, đều bỏ selection như cũ.
4. **Đổi ngày + selection phòng ⇒ tự động recheck availability** qua đúng đường AVAILABILITY/PolicyExecutor hiện có.
   Không có execution path thứ hai. Selection khách sạn (không có phòng) chỉ được giữ identity, luồng tìm kiếm không đổi.
5. **Grammar giới hạn, fail-closed:** bắt buộc động từ và đúng một khoảng ngày có năm. Không suy năm, không nhận khoảng
   trần không có động từ.
6. **E30 gốc để FAIL,** không nới D3, không sửa oracle/adapter/planner scripted. Kịch bản hiện hành tách riêng.

**Hạn chế:**
* E30 gốc vẫn FAIL (xung đột fixture–D3, §6).
* Khi một lượt AVAILABILITY kết thúc mà không có fact nào (vd. planner đề xuất sai tool), câu làm rõ mặc định có sẵn là
  `NEED_DESTINATION`. Điều này gây hiểu nhầm khi đã có phòng được chọn (thấy ở diagnostic E30). Recheck chỉ chặn
  trường hợp GROUNDED-không-A05. Đây là hành vi grounding có sẵn, chưa đổi theo YAGNI.
* Ledger vẫn giữ evidence của revision cũ trong giới hạn 24 bản ghi (không trích dẫn được), như mọi lần đổi criteria.
* Grammar chưa hỗ trợ: khoảng ngày trần không có động từ, ngày không có năm, ngôn ngữ thời gian tương đối khác
  (`cuối tuần`, `tháng sau` vẫn bị hỏi lại như trước).
* Một instance, state in-memory. Disconnect không được propagate (giữ nguyên từ 10B.5C).
* NOT_RUN: frontend, real-domain READ qua Gateway, live Gemini, Redis thực (RETAINED_EVIDENCE), production acceptance.
  D4 UNRESOLVED; D07/D08 UNACCEPTED.

## 12. Đề xuất batch tiếp theo

Development target đã đạt. Đề xuất: **BATCH 10B.6A — LOCAL BACKEND RUNTIME INTEGRATION AND ACTUAL DOMAIN READ
VERIFICATION**. Batch này chưa bắt đầu.

## 13. Evidence

`Docs/ai-agent/contextual-availability-recheck-v1/` (phân biệt: **thực thi** trong batch này / **retained** / **NOT_RUN**):

| Nội dung | File | Loại |
| --- | --- | --- |
| Preflight, baseline | `preflight-git-status.txt`, `baseline-agent-package.log` | thực thi |
| Dataset + freeze | `author_dataset.py`, `targeted-dataset-v1.json`, `freeze.py`, `candidate-freeze-v1.json` | thực thi |
| Formal | `formal-run-v1.log`, `gateway-targeted-observations-v1.json`, `targeted-results-v1.json` | thực thi |
| Replay ổn định | `recheck-targeted-replay-2.json`, `recheck-targeted-replay-3.json` | thực thi |
| E30 | `e30-original-comparison-v1.json`, `e30-current-policy-v1.json` | thực thi |
| Regression | `run_regression.sh`, `regression-replay-v1.log`, `regression-comparison-v1.json`, `gateway-10b5c-dataset-replay.json`, `historical-comparison-v1.json` | thực thi |
| Invariants | `critical-invariants-v1.json` | dẫn xuất từ formal |
| Bảo toàn evidence cũ | `verify_preserved.py`, `preserved-evidence-check-v1.json` | thực thi |
| Inventory | `changed-file-inventory-v1.json`, `summarize.py` | dẫn xuất |
| Final Maven | `final-agent-package.log`, `final-gateway-package.log`, `final-combined-reactor-package.log` | thực thi |
| Actual Redis 13/13 | `../jwt-revocation-parity-v1/` | retained |
