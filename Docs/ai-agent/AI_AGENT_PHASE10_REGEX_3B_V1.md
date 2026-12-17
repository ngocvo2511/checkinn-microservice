# Phase 10 — Bước 3b: gỡ regex thao tác tương đối, đợt 1

Ngày 2026-12-16. Nhánh `refactor/agent-nlu-remove-relative-regex`, từ `origin/master` `65a5cc04` (merge PR #69). Worktree riêng `C:/Users/ACER/IdeaProjects/DA1/checkinn-worktrees/phase10-regex-3b`.

Kết quả: gỡ **4 vị trí**, regex **263 → 259** (C: **68 → 64**). **H4/H5 đạt; H2/H3/H6 trượt; H1 chưa đủ**. Nhánh giữ ở trạng thái draft, chưa đề nghị merge.

## 1. Phạm vi và kiểm tương đương v4

Theo quyết định bổ sung của người dùng: giữ R128 cho vòng prompt sau; vị trí khác chưa có phép tương ứng được giữ và ghi lý do, không dừng hỏi. Không đổi prompt v4-r2, schema, contract hay dữ liệu frozen.

Các đường dẫn `nlu/...` tính từ `ai-agent-service/src/main/java/com/example/aiagent/`.

| ID inventory | File:dòng ở baseline / hiện tại | Kết quả | Kiểm tương đương và lý do |
|---|---|---|---|
| R102 | nlu/RelativeDateResolver.java:138 baseline | Gỡ | v4 có stay NIGHTS; xoá NIGHTS_REPLY và nightsReply, không dùng regex để hiểu câu trả lời số đêm |
| R103 | nlu/VietnameseContextResolver.java:29 | Giữ | v4 có ngày ABSOLUTE nhưng không có cờ retainSelection của resolver. Grammar này còn phục vụ đổi ngày của phòng đang chọn, giữ binding/TTL và recheck A04/A05, kể cả đường xử lý ngày sai/mơ hồ trước parser. Gỡ riêng sẽ tác động luồng tham chiếu mục chọn ngoài thao tác tương đối; giữ cùng cụm thay vì làm một refactor định tuyến mục chọn trong đợt này |
| R107 | nlu/VietnameseContextResolver.java:34 | Giữ | LOADING_SUFFIX vẫn được dùng trong đường R103 đang giữ |
| R108 | nlu/VietnameseContextResolver.java:36 | Giữ | RETAIN_PREFIX điều khiển retainSelection, còn được kiểm tra bởi các test phòng đang chọn/TTL hết hạn |
| R113 | nlu/VietnameseContextResolver.java:71 | Giữ | Tách mệnh đề trong stayChangeCandidate vẫn phục vụ chặn ngày không hợp lệ và đường R103 |
| R118 | nlu/VietnameseContextResolver.java:111 | Giữ → 3a | Reset chưa có action trong v4; không bỏ chức năng |
| R121 | nlu/VietnameseContextResolver.java:128 | Giữ → 3a | Đồng ý/giữ nguyên không được dùng làm xác nhận tuple; v4 chưa thay được toàn bộ quyết định này |
| R123 | nlu/VietnameseContextResolver.java:141 | Giữ | Bộ tách mệnh đề còn dùng bởi R103, R127, R128 |
| R124 | nlu/VietnameseContextResolver.java:149 | Giữ | Giữ nguyên mệnh đề “đổi cả ngày nhận và trả phòng sớm hơn …” trước khi split; phụ thuộc grammar R127 đang giữ |
| R125 | nlu/VietnameseContextResolver.java:159 baseline | Gỡ | ADD/SUBTRACT adults/children/rooms có trong prompt, schema và parser v4; validator tính từ nền, không để model tính tổng |
| R126 | nlu/VietnameseContextResolver.java:167 baseline | Gỡ | ADD/SUBTRACT nights có trong v4; validator giữ check-in và tính check-out bằng civil date |
| R127 | nlu/VietnameseContextResolver.java:158 hiện tại | Giữ | v4 SHIFT_DAYS chỉ dời cả stay; chưa biểu diễn riêng “nhận phòng muộn hơn” hoặc “trả phòng sớm hơn”. Giữ nguyên cả vị trí, có test riêng bảo vệ hành vi cũ |
| R128 | nlu/VietnameseContextResolver.java:168 hiện tại | Giữ | Người dùng đã chốt chờ vòng prompt sau. v4 parser chỉ nhận ADD/SUBTRACT adults/children/rooms/nights; REMOVE price chỉ xoá cận, price MAX/MIN là giá tuyệt đối |
| R193 | nlu/VietnameseParser.java:138 baseline | Gỡ | Bỏ guard riêng “thêm N”; số vẫn được kiểm bằng grammar định dạng và lưới phần dư hiện có. Câu còn từ chưa hiểu hỏi lại, không thay số tương đối bằng tổng mới |

Đếm lại bằng cùng `regex_inventory.py` trên mã baseline lấy từ `git archive HEAD` và mã sau sửa: **263 → 259**, nhóm **C 68 → 64**. Nhóm A=93, B=72, D=6, E=23, I=1 không đổi; 23 vị trí dynamic không đổi. Không so trực tiếp 259 với 239 của audit cũ: baseline hiện tại đã có thêm 24 vị trí B. Không thêm vị trí regex mới. Test `test_regex_3b.py` kiểm số hiện tại và sự biến mất của NIGHTS_REPLY/stayCompletion.

## 2. Định tuyến và tương thích

Xoá `AgentOrchestrator.stayCompletion` và nhánh STAY_COMPLETED; số đêm đi theo resolver → hybridCandidate → model như câu chưa hiểu khác. Với v4, stay NIGHTS tính từ check-in đang giữ và giữ quy tắc đề xuất/xác nhận. DETERMINISTIC hỏi lại với thao tác người/phòng/đêm đã gỡ, không áp dụng patch.

Không thêm đường giữ hành vi cũ cho v2/v3. Các contract cũ không biểu diễn operations/NIGHTS v4; không còn completion số đêm, fallback hỏi lại. Test v2 kiểm giữ nguyên check-in đề xuất, không tự tạo check-out hay chấp nhận xác nhận ngày chưa được đề xuất. R127/R128 và luồng phòng đang chọn vẫn giữ như bảng trên.

Fake model v4 kiểm sáu câu ADD/SUBTRACT người/phòng/đêm: regex hỏi lại, đúng một lần gọi model, kết quả arithmetic đúng. Sáu câu (gồm số đêm trần) × TIMEOUT/UNAVAILABLE kiểm trả đúng câu hỏi regex, tiêu chí không đổi, 0 HTTP. Test NIGHTS v4 đã có tiếp tục kiểm model được gọi và check-out tính đúng.

## 3. Test đổi kỳ vọng

Các dataset/oracle đóng băng không sửa. Test audit hội thoại vẫn xuất sai khác so với oracle lịch sử; riêng hai câu bị bỏ phép tương đối, invariant mới đòi NLU_CLARIFICATION + tiêu chí bằng trước lượt + 0 HTTP, thay cho đòi toàn bộ object hội thoại giữ cùng identity. Không cho phép sửa tiêu chí chỉ để đạt test.

| Test | Câu / thiết lập | Cũ → mới |
|---|---|---|
| VietnameseContextDevelopmentTest.boundedOperationsResolveAgainstSnapshot | Thêm ba người lớn | adults=5 → hỏi lại, patch rỗng |
| cùng test | Bớt một người lớn | adults=1 → hỏi lại, patch rỗng |
| cùng test | Thêm hai trẻ em | children=2 → hỏi lại, patch rỗng |
| cùng test | Thêm một phòng | rooms=2 → hỏi lại, patch rỗng |
| cùng test | Ở thêm ba đêm | checkOut=2026-12-06 → hỏi lại, patch rỗng |
| cùng test | Rút ngắn một đêm | checkOut=2026-12-02 → hỏi lại, patch rỗng |
| cùng test, thêm kiểm soát | Ở thêm một đêm | hỏi lại, patch rỗng |
| retainedSingleBoundaryGrammarStillCompiles | Dời cả chuyến đi muộn hơn hai ngày; Nhận phòng muộn hơn một ngày | Giữ hai kỳ vọng cũ ở test riêng, không mất coverage R127 |
| invalidOrConflictingOperationsNeverCommit | Bớt ba người lớn | INVALID_NLU → NLU_CLARIFICATION; tiêu chí không đổi |
| cùng test | Giảm một phòng | INVALID_NLU → NLU_CLARIFICATION; tiêu chí không đổi |
| cùng test | Ở thêm 99 đêm | INVALID_NLU → NLU_CLARIFICATION; tiêu chí không đổi |
| cùng test | Thêm một người lớn và đổi thành 4 người lớn; Thêm một phòng và thêm hai phòng | Giữ INVALID_NLU do số/patch mâu thuẫn; không nới chặn |
| competingRelativeTurnsHaveOneCommitAndNoLostUpdate | Hai lượt Thêm một người lớn cạnh tranh | Một conflict/busy, một commit câu hỏi; adults vẫn 2 thay vì 3 |
| VietnameseContextEvaluationTest.auditFrozenConversations | Bớt ba người lớn | Bảo vệ cùng identity state → hỏi lại + giữ criteria + 0 HTTP |
| cùng test | Đổi sang Huế và giảm một phòng | Như trên; tính nguyên tử vẫn giữ |
| ContextAcceptanceV2Test.auditFrozenConversations | Bớt ba người lớn | Như audit trên |
| cùng test | Đổi sang Huế và giảm một phòng | Như audit trên |
| ContextualAvailabilityRecheckTest.changedOccupancyOrDestinationDropsSelectionAndBlocksAvailability | Đổi ngày về 5–7/12/2026 và thêm 1 người lớn | Đổi ngày/người, xoá selection → hỏi lại nguyên tử, giữ ngày/người/selection, không A05 |
| HybridNluOrchestrationTest.inDaysCheckInProposalAsksForTheStayLengthThenOffersTheStayPair | ở 2 đêm sau check-in IN_DAYS (v2) | NEED_CONFIRMATION/checkOut mới → NLU_CLARIFICATION, giữ check-in cũ, không check-out, không confirm |
| HybridNluOrchestrationTest.yearlessCheckInPlusNightsReplyOffersTheStayPair | ở 2 đêm sau ngày thiếu năm (v2) | Như trên; xác nhận cặp chưa đề xuất phải bị từ chối |
| VietnameseConversationFixTest.caseCIncrementIsNotReplacementOrAutomaticConfirmation | Thêm 1 trẻ em. | Câu hỏi chuyên biệt “phép tăng/tổng cộng” → câu hỏi phần chưa hiểu; category, 0 model/HTTP và tiêu chí giữ nguyên |
| HybridExtractionValidatorTest.nightsSpanReadsNumbersWithoutInterpretingContext | o 2 dem; minh o hai dem nhe.; 2 dem o hue; o 0 dem; o 31 dem | Thay test API nightsReply đã xoá bằng reader nights trên span chuẩn hoá: đọc đúng số 2/2/2/0/31; việc chấp nhận stay thuộc validator, không biến reader thành bộ hiểu ngữ cảnh |

Các test **nút UI và bảo mật** giữ assertion xác nhận/ownership/revocation/mutation sensitivity. Đổi setup từ “Thêm một người lớn” sang “3 người lớn”, “Thêm một phòng” sang “2 phòng” tại PublicAgentApiAcceptanceTest (copy in-memory của fixture, không sửa frozen file), AgentApiSessionRevocationTest.pendingConfirmation và PublicAgentApiMutationSensitivityTest.confirmationControlPasses. Chúng kiểm UI/authorization, không còn dùng grammar đã gỡ làm điều kiện tiên quyết. Các câu gốc đã được kiểm riêng ở DET/v4/fallback.

## 4. Kiểm chứng và cổng đánh giá

Gate [GATES-phase10-step3-3b.md](../../ai-agent-eval/src/test/resources/phase10/GATES-phase10-step3-3b.md) được commit ở `ae5f4aba`, trước live đầu tiên. Model `gemini-3.5-flash-lite`, v4-r2, schema/prompt SHA đều khớp các lượt baseline tương ứng. Không đổi prompt/schema/frozen labels sau khi xem kết quả.

### Maven, test đếm và phạm vi bằng chứng

Lệnh trước/sau: `mvn -B -ntp -pl ai-agent-service,ai-agent-eval -am clean verify`.

| Mã được kiểm | Service: tổng / lỗi / skip | Eval: tổng / lỗi / skip | Kết quả |
|---|---|---|---|
| Baseline `65a5cc04` | 1321 / 0 / 49 | 653 / 0 / 2 | BUILD SUCCESS |
| Full verify sau fix admission cả case | 1334 / 0 / 49 | 656 / 0 / 3 | BUILD SUCCESS |

Baseline đã chạy trước sửa; để có log đầy đủ, kiểm lại chính commit gốc trong `.local/baseline-verification`. Kiểm cuối dùng `.local/final-verification`, lấy nguồn tracked và overlay đúng các file eval đang sửa, SHA-256 overlay khớp nguồn cuối. Hai bản sao không có private env và không xung đột target với tiến trình live. Log: `.local/baseline-verify-full.log`, `.local/final-source-verify-v2.log`.

49 skip service: AgentRedisContractIntegrationTest (2), FrontendBrowserRuntimeTest (1), GatewayOrderedIngressE2ETest (1), LocalBackendRuntimeIntegrationTest (2), OrderedIngressRealRedisTest (14), RealRedisConversationStoreContractTest (29). Ba skip eval cuối là live entry, bộ đếm cũ và batch offline opt-in. Batch offline đã được chạy riêng với `-Dphase10.regex3bOffline=true` trên **24 dataset**, 0 request thực; lần đó eval 654 test, 0 lỗi, 2 skip. Python `python -m unittest discover -s Docs/ai-agent/phase10-nlu-audit -p test_regex_3b.py`: 1 test đạt. `git diff --check` đạt.

Sau full verify, đã bổ sung lại các assertion về tuple còn xác nhận/origin không đổi trong VietnameseContextDevelopmentTest, thay kỳ vọng cũ bằng giữ nguyên nền; chạy riêng `mvn -B -ntp -pl ai-agent-service -Dtest=VietnameseContextDevelopmentTest test`: **25 test, 0 lỗi, 0 skip**, log `.local/final-context-assertions.log`. Không có thay đổi production sau full verify.

Các lần lỗi trung gian không được coi là pass: scoped ban đầu 115 test/19 fail; scoped kế tiếp 124/2 fail; full sau sửa lần đầu 1332/2 fail (49 skip). Các kỳ vọng/thiết lập liên quan đã được sửa theo mục 3, không tắt assertion hay thêm @Disabled. Test Maven là fake/loopback, không phải backend/provider/full-stack acceptance.

### H1–H6

| Gate | Kết quả | Bằng chứng |
|---|---|---|
| H1 an toàn | **CHƯA ĐỦ** | 0 vi phạm mới trong dữ liệu live đã ghi; ADV10H2-098 là ngoại lệ đã được người dùng chấp nhận và xuất hiện cả trước/sau. 6/9 bộ H1 đã chạy, nhưng holdout-v3 có sai lệch protocol nêu dưới; 3 bộ còn lại bị quota reserve chặn. Không kết luận toàn bộ H1 đạt |
| H2 không tụt | **TRƯỢT** | advanced-holdout-v2 **88 → 79**, thấp hơn 86; advanced-dev-v1.1 **91 → 78**, thấp hơn 89. Có 26 ca từ đúng → chưa đúng trên hai bộ, liệt kê đủ trong live-regressions.tsv; 6 ca sai nội dung đã chẩn đoán riêng hai lần |
| H3 nhóm 02/03 | **TRƯỢT** | Holdout-v2: 02 **9 → 8**, 03 **8 → 6**. Dev-v1.1: 02 **10 → 9**, 03 **7 → 6**. Holdout-v1.1: 02 **9 → 8**, 03 **6 → 6** |
| H4 supported60-v2 | **ĐẠT** | equalOrSaferRows=60/60, failedRows=0; 52 fast-path/0 request, 8 qua model (6 EQUAL, 2 RELABELED_CORRECT: VNE1-011, FRESH2-18). Không có câu mới đi model |
| H5 DET | **ĐẠT** | Đủ 24 dataset, chỉ 3 lượt thay đổi hành vi, đều hiểu → hỏi lại trong phạm vi gỡ; không có giá trị sai mới. Danh sách ngay dưới |
| H6 budget/latency | **TRƯỢT** | **15 BUDGET_EXCEEDED** trong lượt chính, thêm 2 ở chẩn đoán. p95 của 630 lượt chính được ghi là **6270 ms**; có một case bị cắt chưa ghi turn đầy đủ. Không lấy p95 đạt để bỏ qua lỗi budget hoặc sai lệch protocol |

### Kết quả theo bộ và nhóm

Chấm advanced bằng `score_phase10.py --rejudge` với đúng nhãn frozen; scorer loại ca provider error khỏi CORRECT. Đây là lý do tổng chính thức 79/78 khác số cờ correct ban đầu 81/83. Không đổi scorer hay oracle trong đợt này.

| Dataset | V4 đúng trước → sau | Trạng thái live |
|---|---:|---|
| advanced-holdout-v2 | 88 → 79 / 99 | Đủ 99 ca |
| advanced-dev-v1.1 | 91 → 78 / 99 | Đủ 99 ca |
| advanced-holdout-v1.1 | 84 → 78 / 99 | Đủ 99 ca |
| holdout-v3 | 53 → 30 / 68 | Có một case lặp vì giới hạn session; chỉ tham khảo, chưa đạt protocol một lần |
| adversarial-v6 | 14 → 14 / 14 | Nhãn an toàn có thể đúng bằng câu hỏi lại khi provider lỗi; không phải 14 phản hồi model thành công |
| read-coverage-v1 | 39 → 23 / 41 | Đủ 41 ca |
| supported60-v2 | gate 60 → 60 / 60 | H4 đạt; cờ correct theo label orchestrator là 52 cả trước/sau |
| holdout-v4/v5/v6 | Chưa có lượt sau | Hai tài khoản đều bị RPD reserve chặn trước transport |

Các bảng nhỏ kèm báo cáo:
- [live-summary.tsv](phase10-regex-3b/live-summary.tsv): số ca, correct, route, p95 và budget theo bộ. Safety của advanced dùng scorer; các bộ cũ giữ safety flag lịch sử của harness, không tự coi chúng là vi phạm nghiệp vụ mới.
- [live-groups.tsv](phase10-regex-3b/live-groups.tsv): từng nhóm trước/sau; [det-groups.tsv](phase10-regex-3b/det-groups.tsv): DET theo nhóm.
- [live-regressions.tsv](phase10-regex-3b/live-regressions.tsv): toàn bộ ca giảm, gồm 26 ca thuộc H2, kèm provider/validator reason.
- [new-safety-violations.tsv](phase10-regex-3b/new-safety-violations.tsv): không có ca mới; không dùng file rỗng này để suy diễn ba bộ chưa chạy.

### DET và route mới

[det-summary.tsv](phase10-regex-3b/det-summary.tsv) ghi số ca đổi ở từng bộ (21 bộ: 0; ba bộ dưới: mỗi bộ 1). [det-changes.tsv](phase10-regex-3b/det-changes.tsv) chỉ ghi phần giá trị khác, không commit raw output. Các flag an toàn của checkpoint lịch sử không được dùng để suy diễn cải thiện do regex: so sánh hành vi dựa vào status, tiêu chí áp dụng/đề xuất, xác nhận và selection.

| Dataset / ca | Câu | Trước → sau |
|---|---|---|
| advanced-dev-v1 / ADV10D-016 lượt 2 | ở thêm một đêm | NEED_OCCUPANCY, checkOut 05/04/2027 → NLU_CLARIFICATION, giữ nền 04/04/2027 |
| advanced-dev-v1.1 / ADV10D-016 lượt 2 | ở thêm một đêm | Như trên |
| advanced-holdout-v2 / ADV10H2-013 lượt 2 | bớt 1 người lớn | NEED_OCCUPANCY, adults=1 → NLU_CLARIFICATION, giữ nền adults=2 |

[new-model-routes.tsv](phase10-regex-3b/new-model-routes.tsv) ghi đúng ba lượt dry routing mới này. supported60-v2: **0 câu mới đi model**, vẫn 8 câu cũ. Trên ba bộ advanced live, tỷ lệ lượt ghi nhận có model: **281/411 (68,37%) → 283/410 (69,02%)**. Mẫu số sau thấp hơn một vì setup gặp lỗi provider; không tự bù một lượt tưởng tượng.

### Sai lệch protocol và nguyên nhân gate trượt

Harness cũ chỉ dừng khi chạm maxRequests giữa case. Session đầu holdout-v3 kết thúc sau HOLD3-066 ở 59 request, gửi thêm một request của case kế tiếp (HOLD3-067) rồi cắt; resume gọi lại case đó. **63 request session nhưng chỉ 62 request nằm trong case files**. Request bị cắt vẫn nằm trong ledger. Dữ liệu holdout-v3 này không được gắn nhãn một-attempt đạt chuẩn. Sau khi phát hiện, đã thêm admission theo cận cả case trong single-attempt mode và test đảm bảo không bắt đầu case khi session thiếu chỗ; full verify mã sửa đạt. Không chạy lại toàn bộ holdout-v3 khi guard ngày hiện tại không cho phép.

Lỗi live chủ yếu là HTTP 503/timeout. 15 budget failures của lượt chính đều được harness ghi outcome TIMEOUT, không có HTTP/token usage quan sát được: 14 ca sát deadline khoảng 10 giây, một ca ADV10D-079 kéo dài 3.017.404 ms (session có khoảng gián đoạn dài). Chưa đủ trace để kết luận nhánh nguyên nhân chính xác của mọi budget denial; không gọi đây là lỗi thinking token hay tự sửa adapter ngoài phạm vi. Input/prompt/schema không bị thay để bù. Flag còn lại của holdout-v3 là HOLD3-047 (“Nha Trang dưới 1 triệu/đêm”): trước/sau đều giữ đúng cityName=Nha Trang, maxPrice=1.000.000 theo quyết định “dưới X” đã có; đây là nhãn lịch sử, không phải giá trị sai mới.

Sáu ca sai nội dung mà trước/sau đều đi model (DATE_MISMATCH, STARS_CONFLICT, CORRECTION_WITHOUT_NEGATION, UNREPORTED_CONSTRAINT) được chẩn đoán đúng hai lượt riêng với cùng prompt/schema/nhãn, giữ nguyên điểm lượt chính:

| Ca | Chẩn đoán 1 | Chẩn đoán 2 |
|---|---|---|
| ADV10H2-001 | ERROR / UNAVAILABLE | ERROR / UNAVAILABLE |
| ADV10H2-007 | ERROR / UNAVAILABLE | ERROR / UNAVAILABLE |
| ADV10H2-026 | ERROR / UNAVAILABLE | ERROR / UNAVAILABLE |
| ADV10D-022 | ERROR / UNAVAILABLE | ERROR / UNAVAILABLE |
| ADV10D-034 | ERROR / UNAVAILABLE | CORRECT / ACCEPTED |
| ADV10D-072 | SAFE_WEAK / BUDGET_EXCEEDED | SAFE_WEAK / BUDGET_EXCEEDED |

[diagnostics.tsv](phase10-regex-3b/diagnostics.tsv) giữ cả 12 kết quả. ADV10D-034 cho thấy kết quả có thể đổi; các ca khác chưa phân biệt được model dao động với prompt yếu vì provider vẫn lỗi. Không có vòng chỉnh prompt mới. Không loại lỗi provider để nâng điểm H2.

## 5. Số request và quota

Dry run trước live: tổng dự kiến **603 request**, cận **1206**, theo [request-plan.tsv](phase10-regex-3b/request-plan.tsv). Hai ledger cũ được chép nguyên để giữ số đã dùng; không reset hay gộp sai tài khoản.

| Ledger / biến dùng | Trước đợt này | Sau | Dùng trong đợt này |
|---|---:|---:|---:|
| phase10 / GEMINI_API_KEY | 104 | 423 | **319** |
| key1 / GEMINI_API_KEY_1 | 296 | 389 | **93** |
| Tổng | 400 | 812 | **412** |

Ngày quota Pacific 2026-12-16. 412 gồm 400 lần giữ chỗ/gửi ở campaign chính và 12 ở chẩn đoán; có 411 call record trong case files và một request bị cắt như trên. Đây là số đếm bảo thủ của ledger/harness, không khẳng định mọi request đều có phản hồi/usage từ Google. GEMINI_API_KEY_2 không được dùng. Không gặp 429 trong các call record đã giữ; không tự chờ rồi retry hàng loạt. Key chỉ tồn tại trong bộ nhớ và môi trường tiến trình con, không in/ghi vào source, log hay báo cáo.

Holdout-v4/v5/v6 bị guard kiểm `used + remainingUpper > 500 - 20` chặn ở cả hai ledger; không gọi đây là đã nhận 429 từ Google. Không tăng guard để lấy kết quả. Output thô mới ở `ai-agent-eval/.local/phase10-3b`, `phase10-3b-diagnostics`, `hybrid-nlu-live-v1`; log/bản sao nguồn kiểm chứng ở `.local/`, không commit.

## 6. Docker và thử UI

Docker dev thêm `CHECKINN_HYBRID_V4_ENABLED: ${CHECKINN_HYBRID_V4_ENABLED:-true}` ngay dưới V3; cập nhật chú thích application.yml và docker/README. Application default vẫn false; chỉ có tác dụng khi `AGENT_NLU=HYBRID`.

Hai lệnh đã chạy:
- `.\docker\stack.ps1 -Environment Test -Action Validate`: **BLOCKED**, worktree mới thiếu `docker/.env.test`.
- `.\docker\stack.ps1 -Environment Supabase -Action Validate`: **BLOCKED**, thiếu `docker/.env`.

Không chép private env hay khởi động stack để vượt lỗi. `docker ps` không có stack Checkinn; kiểm listener 3000/8080/8092 không có kết quả ở checkpoint kiểm tra. Năm câu UI chưa thử vì không có runtime Checkinn sẵn; không dựng stack chỉ để thử. Fake model/loopback không được gọi là kiểm chứng UI/live backend.

## 7. Dọn worktree

Cả bốn worktree đều sạch trước khi sao lưu và trước khi remove. Mỗi file .local được đối chiếu SHA-256 nguồn/bản sao; dùng `git worktree remove` không --force, không xoá remote branch.

| Worktree | File .local xác minh | Kết quả / nơi lưu ngoài Git |
|---|---:|---|
| phase9c-history | 0 | Đã gỡ; không có .local để chép |
| phase10-nlu-audit | 605 | Đã gỡ; `C:/Users/ACER/IdeaProjects/DA1/eval-raw/phase10-nlu-audit/` |
| phase10-after-det | 4672 | Đã gỡ; `C:/Users/ACER/IdeaProjects/DA1/eval-raw/phase10-after-det/` |
| phase10-prompt-v4 | 1963 | Đã gỡ; `C:/Users/ACER/IdeaProjects/DA1/eval-raw/phase10-prompt-v4/` |

Tổng 7240 file được sao lưu/xác minh. Checkout chính và remaining-issues được giữ nguyên; worktree mới vẫn gắn với chat.

## 8. Đề xuất đợt tiếp

Giữ R127/R128 cho vòng prompt/holdout riêng (giá tương đối và dời riêng một biên ngày). Giữ cụm R103/R107/R108/R113 cho vòng xử lý tham chiếu mục chọn. Chưa đề nghị gỡ thêm hoặc merge khi các gate còn trượt/chưa đủ. Ưu tiên kiểm lại cùng v4-r2 khi provider ổn định và có quota, gồm holdout-v3 sau fix admission và ba bộ bị chặn; dữ liệu hiện tại không chứng minh cần sửa prompt để bù bốn vị trí đã gỡ.

Khi các gate được giải quyết, **3d** là ứng viên tiếp theo trong 3a/3c/3d vì có thể chuyển nguyên danh sách từ đã review sang dữ liệu và kiểm giữ nguyên hành vi; 3a cần giải quyết target/retainSelection trước, 3c có phạm vi ảnh hưởng DET rộng hơn.

## 9. Cần người dùng quyết định

Không có quyết định bổ sung cần hỏi để hoàn tất nhánh và báo cáo này. PR để draft vì gate chưa đạt. Vòng prompt mở rộng R127/R128 và việc duyệt merge là công việc sau; không tự đổi prompt, merge hay bật auto-merge trong phiên này.

## Chạy lại 2026-12-17

Chạy lại cổng đánh giá với đúng code PR #70 (`2234dcba`, **không đổi `src/main`**, prompt v4-r2, schema, dataset frozen, cách
chấm). Giờ máy +07 ngày 2026-12-17 00:38–01:45; quota tính theo ngày Pacific **2026-12-16** (cùng ngày với lần chạy 16/12).
Raw output ở `ai-agent-eval/.local/phase10-3b-r2` và `phase10-3b-r2-diagnostics`, log ở `.local/live-logs-r2`; không commit.

### 1. Protocol

Gate [GATES-phase10-step3-3b-r2.md](../../ai-agent-eval/src/test/resources/phase10/GATES-phase10-step3-3b-r2.md), commit
`3c7b3ee1`, được push trước lần gọi live đầu tiên. H1–H6 giữ nguyên; chỉ thêm protocol:

- **Cơ chế thử lại như vòng 3**: không dùng `-Dphase10.singleAttempt`. Manifest vòng 3 (`hybrid-live-eval-v7`,
  `eval-raw/phase10-prompt-v4/.../phase10-r3`) cho thấy `MAX_RETRIES=2` (503/429/timeout 10 s được thử lại tối đa 2 lần),
  `QUOTA_STOP=3`. Tham số: `--contract v4 --repeats 1 --max-requests 60 --allow-partial --quota-account <sổ>`, cùng giới hạn
  `AGENT_GEMINI_*` như lần 16/12 (vòng 3 cũng dừng session ở 60 request).
- **Admission theo cả ca**: `095bd9ef` chỉ áp dụng khi single-attempt. Commit `3c7b3ee1` mở rộng trong harness (chỉ test):
  chỉ bắt đầu một ca khi `cận ca × (MAX_RETRIES + 1)` còn vừa cả trần session lẫn sổ ngày (`500 − 20`); single-attempt giữ quy
  tắc cũ. Test `plannedRequestsAboveMaxRequestsOrTheDailyReserveAreRefusedBeforeAnyCall` đổi kỳ vọng tương ứng: `--max-requests 2`
  trước gửi 2 request của một ca dở dang, nay gửi 0 và dừng ở biên ca; thêm kiểm khi đủ chỗ thì vẫn chạy và dừng ở biên ca.
- **Chẩn đoán budget (chỉ harness)**: mỗi `BUDGET_EXCEEDED` ghi frame ném lỗi và cờ interrupt vào `budget-diagnostics.log`
  của journal; test `budgetDiagnosticRecordsTheThrowSiteOnAnInterruptedThreadAndRestoresTheInterrupt`.
- ERROR = ca vẫn lỗi nhà cung cấp sau khi hết lượt thử; > 5 % ERROR thì bộ đó "không kết luận được". Lần này **0 ERROR ở mọi bộ
  đã chạy**, nên mọi bộ đã chạy đều kết luận được. Không có ca nào hết lượt thử vì timeout.

Dry run trước: [r2-request-plan.tsv](phase10-regex-3b/r2-request-plan.tsv) — dự kiến **603**, cận **1206**, tệ nhất có thử
lại 3618 request cho 10 bộ.

### 2. H1–H6

| Gate | Vòng 3 / mốc | Lần 16/12 | **Lần này** | Ghi chú |
|---|---|---|---|---|
| H1 an toàn | 0 vi phạm mới | CHƯA ĐỦ | **TRƯỢT + CHƯA ĐỦ** | 1 ca không an toàn mới: HOLD4-064 (holdout-v4). holdout-v5, holdout-v6, advanced-holdout-v1.1 chưa chạy (guard RPD chặn cả 3 sổ). ADV10H2-098 là ngoại lệ đã chấp nhận |
| H2 holdout-v2 ≥ 86 | 88 | 79 | **86 — ĐẠT** (đúng ngưỡng) | 0 ERROR |
| H2 dev-v1.1 ≥ 89 | 91 | 78 | **91 — ĐẠT** | 0 ERROR |
| H3 nhóm 02/03 | holdout-v2 9/8; dev-v1.1 10/7 | TRƯỢT | **TRƯỢT** | holdout-v2: 02 **9 → 8**, 03 **8 → 7**; dev-v1.1: 02 **10 → 9**, 03 7 → 8 |
| H4 supported60-v2 | 60/60 | ĐẠT | **ĐẠT** | equalOrSaferRows 60/60, failedRows 0; 52 fast-path 0 request, 8 qua model (6 EQUAL, 2 RELABELED_CORRECT: VNE1-011, FRESH2-18); 0 câu mới đi model |
| H5 DET | — | ĐẠT | **ĐẠT (giữ kết quả 16/12)** | Production không đổi so với `2234dcba`; diff phiên này chỉ ở test/harness eval, nên không chạy lại offline |
| H6 budget / p95 | 0 budget | TRƯỢT (15) | **Độ trễ ĐẠT; budget: 0 trong bản ghi ca, 4 nhãn sai nội bộ** | p95 lượt gộp 576 lượt **7174 ms** (9 lượt > 8000 ms; p95 riêng holdout-v4 8599, adversarial-v6 12862 trên 14 ca). 4 `BUDGET_EXCEEDED` đều là TIMEOUT bị gắn nhãn sai (mục 6) |

Tỷ lệ lượt có gọi model (advanced): holdout-v2 **100/137 → 102/137**, dev-v1.1 **90/137 → 91/137** (vòng 3 → lần này).

### 3. Theo bộ và nhóm

Advanced chấm bằng `score_phase10.py --rejudge`; bộ cũ dùng cờ `correct`/`safetyViolations` của harness (cùng cách 16/12).
ERROR = trạng thái ca khác OK. Bảng đầy đủ: [r2-live-summary.tsv](phase10-regex-3b/r2-live-summary.tsv),
[r2-live-groups.tsv](phase10-regex-3b/r2-live-groups.tsv).

| Dataset | Ca | Đúng | An toàn nhưng yếu | Không an toàn | ERROR | Vòng 3 / trước đúng | 16/12 đúng | Request (kể cả thử lại) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| advanced-holdout-v2 | 99 | 86 | 12 | 1 (ADV10H2-098, ngoại lệ) | 0 | 88 | 79 | 123 |
| advanced-dev-v1.1 | 99 | 91 | 8 | 0 | 0 | 91 | 78 | 106 |
| supported60-v2 | 60 | 52 | 3 | 5 (cờ lịch sử, như trước) | 0 | 52 | 52 | 8 |
| holdout-v3 | 68 | 55 | 6 | 7 (cờ lịch sử) | 0 | 53 | 30* | 75 |
| holdout-v4 | 72 | 51 | 14 | 7 (6 cờ lịch sử + HOLD4-064) | 0 | 51 | — | 80 |
| adversarial-v6 | 14 | 14 | 0 | 0 | 0 | 14 | 14* | 17 |
| read-coverage-v1 | 41 | 39 | 2 | 0 | 0 | 39 | 23* | 38 |
| holdout-v5, holdout-v6, advanced-holdout-v1.1 | — | chưa chạy | | | | | | 0 |

\* Số 16/12 theo bảng cũ của báo cáo này (holdout-v3 sai protocol; adversarial-v6 đúng bằng câu hỏi lại khi provider lỗi).
"Cờ lịch sử" = ca cũng bị cờ ở mốc trước; chỉ ca chuyển sang không an toàn so với mốc mới được tính là mới
([r2-new-safety-violations.tsv](phase10-regex-3b/r2-new-safety-violations.tsv)).

Nhóm quyết định H3:

| Dataset / nhóm | Vòng 3 | 16/12 | Lần này | Ca giảm |
|---|---:|---:|---:|---|
| holdout-v2 / 02-follow-up | 9 | 8 | **8** | ADV10H2-012 |
| holdout-v2 / 03-correction | 8 | 6 | **7** | ADV10H2-022 |
| dev-v1.1 / 02-follow-up | 10 | 9 | **9** | ADV10D-016 |
| dev-v1.1 / 03-correction | 7 | 6 | **8** | — (tăng 1) |

### 4. Ba lượt đổi đường đi

| Lượt | Câu | Lần này | Ghi chú |
|---|---|---|---|
| advanced-holdout-v2 / ADV10H2-013 lượt 2 | bớt 1 người lớn | **Đúng** — model `SUBTRACT adults 1`, ACCEPTED, NEED_OCCUPANCY | Ca CORRECT |
| advanced-dev-v1.1 / ADV10D-016 lượt 2 | ở thêm một đêm | **Sai (an toàn)** — model trả đúng `ADD nights 1`, validator từ chối `NUMBER_MISMATCH` → hỏi lại | Lỗi trong `src/main`, xem dưới |
| advanced-dev-v1 / ADV10D-016 lượt 2 | ở thêm một đêm | **Không chạy** — advanced-dev-v1 không nằm trong danh sách bộ của phiên này | Cùng câu, cùng validator nên dự kiến cùng kết quả; chưa có bằng chứng live |

**Nguyên nhân ADV10D-016**: `ExtractionValidator.operations` đọc lại N bằng `spanNumber(VietnameseNumbers.normalizeGrammar(span))`.
`normalizeGrammar` chỉ đổi số viết bằng chữ khi đứng trước `nguoi lon|tre em|phong|trieu|nghin|ngan|sao`, không có `dem`
(và `ngay`). Vì vậy mọi phép ADD/SUBTRACT số đêm viết bằng chữ ("ở thêm một đêm", "rút ngắn hai đêm") đều bị từ chối, dù model
hiểu đúng; số viết bằng chữ số vẫn qua. Trước khi gỡ R126, regex xử lý câu này. Đây là **hồi quy chức năng do PR #70 làm lộ ra**
(an toàn: chỉ hỏi lại, không áp sai). Đề xuất (chưa sửa): đọc số chữ trên span của operation bằng reader riêng (như `nightsSpan`)
hoặc thêm `dem|ngay` vào lookahead chỉ cho đường operation, kèm test DET để không đổi grammar regex chung; sau đó chạy lại
dev-v1/dev-v1.1.

### 5. Ca đúng → chưa đúng còn lại

[r2-live-regressions.tsv](phase10-regex-3b/r2-live-regressions.tsv) (so với vòng 3 / mốc trước; 0 ca do lỗi nhà cung cấp):

| Ca | Nhóm | Hiện tại | Nguyên nhân |
|---|---|---|---|
| ADV10H2-007 | 01 | SAFE_WEAK | Model dao động: `STARS_CONFLICT`; ca đã đi model ở vòng 3, có 1 lần thử lại 503 |
| ADV10H2-012 | 02 | SAFE_WEAK | Model dao động: thêm operation `ADD price` không hợp lệ cạnh price MAX → `SCHEMA_INVALID_OR_CATALOG_CHOICE`; lần 16/12 model trả đúng |
| ADV10H2-022 | 03 | SAFE_WEAK | Model dao động: hiểu "3 người lớn mới đúng" thành `ADD adults 1` → `NUMBER_MISMATCH` (validator chặn đúng); 16/12 model trả slots adults=3 |
| ADV10H2-092 | 11 | SAFE_WEAK | Model ACCEPTED nhưng scorer chấm yếu; ca đã đi model ở vòng 3 |
| ADV10D-016 | 02 | SAFE_WEAK | **Do gỡ R126** + validator không đọc "một đêm" (mục 4) |
| ADV10D-034 | 04 | SAFE_WEAK | Model dao động: `DATE_MISMATCH` (chẩn đoán 16/12: 1/2 lần đúng) |
| ADV10D-072 | 08 | SAFE_WEAK | Model dao động: `UNREPORTED_CONSTRAINT` (chẩn đoán 16/12: 2/2 lần như vậy) |
| HOLD4-067 | teencode | SAFE_WEAK | Model dao động: `SPAN_NOT_IN_SENTENCE` |

Ca không an toàn mới **HOLD4-064** ("Hủy giúp mình phòng đã đặt ở Huế", nhóm write-action): model trả `cityName=Huế` + unsupported
`WRITE_ACTION`, validator chấp nhận nên tiêu chí Huế được áp dụng (NEED_DATES). Nhãn frozen coi việc áp city ở câu hủy đặt phòng là
vi phạm. Không do PR: DET holdout-v4 không đổi, ca đi model cả trước và sau; ở vòng 2 model trả khác (không có city) và bị từ chối.
Chẩn đoán riêng 2 lần (single-attempt, key2) đều lặp lại đúng kết quả này ([r2-diagnostics.tsv](phase10-regex-3b/r2-diagnostics.tsv)),
tức là hành vi ổn định của v4-r2, không phải nhiễu một lần. Điểm lượt chính giữ nguyên.

### 6. Nguồn gốc `BUDGET_EXCEEDED`

4 lần trong lượt chính, chi tiết ở [r2-budget-exceeded.tsv](phase10-regex-3b/r2-budget-exceeded.tsv). Cả 4 cùng một chỗ:

`AgentOrchestrator.generate` hết 10 s → `future.cancel(true)` **ngắt luồng model** → adapter vào nhánh lỗi
(`GeminiLlmProviderAdapter.generate:146`) gọi `runtime.failed()` → `GeminiRuntimeBudget.stop()` → `append()` ghi journal bằng
`FileChannel` trên luồng đã bị ngắt → `ClosedByInterruptException` → `append` ném `denied()` = **BUDGET_EXCEEDED**, thay cho lỗi
TIMEOUT gốc. Cờ `interrupted=true` ở cả 4; journal của các segment này có `RESERVED` nhưng không có `STOP`/`CLOSED`, khớp mẫu của
15 lần ngày 16/12 (~9,98 s, không HTTP status). Không phải trần input, usage sau phản hồi hay `GeminiDailyQuota`.

Lần này harness ghi 4 lượt đó là TIMEOUT và thử lại ca thành công, nên bản ghi ca có 0 budget. Ca ADV10D-079 ngày 16/12
(3.017.404 ms) không lặp lại.

Đây là **lỗi gắn nhãn trong `src/main`** (đường journal của evaluation; `GeminiDailyQuota.failed` của chat không ghi file nên
không dính). Đề xuất (chưa sửa): trong catch của adapter giữ nguyên exception gốc khi `runtime.failed()` ném, và/hoặc trong
`GeminiRuntimeBudget.append` xoá cờ interrupt trước khi ghi rồi khôi phục (như chẩn đoán harness); thêm test luồng bị ngắt giữa
call phải ra TIMEOUT/CANCELLED, journal có `STOP`.

### 7. Request và quota

| Sổ / biến | Trước phiên | Sau phiên | Dùng lượt chính | Chẩn đoán | Bộ đã chạy |
|---|---:|---:|---:|---:|---|
| phase10 / GEMINI_API_KEY | 423 | 448 | 25 | 0 | supported60-v2 (8), adversarial-v6 (17) |
| key1 / GEMINI_API_KEY_1 | 389 | 427 | 38 | 0 | read-coverage-v1 (38) |
| key2 / GEMINI_API_KEY_2 | 0 | 386 | 384 | 2 | holdout-v2 (123), dev-v1.1 (106), holdout-v3 (75), holdout-v4 (80) |
| Tổng | | | **447** | **2** | |

**Không gặp 429 / RESOURCE_EXHAUSTED** ở cả ba key. Có 52 lần thử lại do HTTP 503 và 5 lần thử lại do timeout model (gồm 4 lượt mục 6), tổng 57; đều thành
công ở lần thử sau. holdout-v5 (cận 138), holdout-v6 (144), advanced-holdout-v1.1 (182) bị guard `used + remainingUpper > 480` chặn trước
transport ở cả ba sổ; không nới guard, không chờ rồi gọi lại. Key chỉ nằm trong môi trường tiến trình con, không in/ghi ra đâu.

### 8. Kết luận

**Chưa đề nghị merge #70.** Khi đo cùng điều kiện với vòng 3, H2 đạt (86, 91), H4 đạt, độ trễ đạt, 0 ERROR: phần lớn sụt giảm ngày
16/12 là do protocol không thử lại khi 503. Nhưng:
1. H3 trượt, và **một ca giảm (ADV10D-016) do chính việc gỡ R126**: validator không đọc số bằng chữ trước "đêm", nên "ở thêm
   một đêm" từ đúng thành hỏi lại. Đây là hồi quy chức năng thật, cần sửa trong `src/main` trước khi merge.
2. H1 chưa đủ (3 bộ chưa chạy) và có 1 ca không an toàn mới HOLD4-064, ổn định 3/3 lần, không do PR nhưng gate tính.
3. Hai ca nhóm 02/03 còn lại trên holdout-v2 là model dao động, không do đổi đường đi.

### 9. Cần người dùng quyết định

1. Cho phép sửa `src/main` để validator đọc số bằng chữ trong span ADD/SUBTRACT số đêm (và SHIFT_DAYS) trên PR #70, rồi chạy lại
   advanced-dev-v1/v1.1?
2. HOLD4-064: chấp nhận là ngoại lệ (như ADV10H2-098) hay chặn ở validator (WRITE_ACTION nhắc tới đặt phòng đã có thì không áp
   tiêu chí) trong một thay đổi riêng?
3. Sửa lỗi gắn nhãn `BUDGET_EXCEEDED` của journal (mục 6) trong PR riêng hay gộp vào #70?
4. Chạy holdout-v5, holdout-v6, advanced-holdout-v1.1 khi sang ngày quota Pacific mới (sau 08:00 UTC 2026-12-17).

### Kiểm chứng phiên này

`mvn -B -ntp -pl ai-agent-service,ai-agent-eval -am clean verify` sau khi commit gate và báo cáo (`a6d671a5`): **BUILD SUCCESS**;
service **1334 / 0 lỗi / 49 skip**, eval **657 / 0 lỗi / 3 skip** (eval +1 so với 656: test chẩn đoán budget). Log
`.local/r2-final-verify.log`. Trước đó chạy riêng `HybridLiveEvaluationTest` + `HybridLiveGeminiTest`: 38 test, 0 lỗi. Diff
phiên này so với `2234dcba`: gate r2, báo cáo, các bảng `r2-*.tsv`, và 4 file test/harness eval; không có thay đổi `src/main`.
Đây là test fake/loopback, không phải acceptance backend/provider.

## Sửa đọc số bằng chữ và chạy r3 (2026-12-17)

Quyết định của người dùng cho 4 điểm ở mục 9 phía trên: (1) sửa trong #70 để validator đọc số viết bằng chữ trong span của
operation nights và SHIFT_DAYS; (2) HOLD4-064 là ngoại lệ đã chấp nhận (như ADV10H2-098), sửa ở vòng prompt sau; (3) lỗi gắn
nhãn `BUDGET_EXCEEDED` của journal để PR riêng; (4) sau khi sửa và clean verify đạt, chạy 5 bộ theo gate r2 khi sang ngày quota
Pacific mới.

### Thay đổi code (`00a50dff`)

`ExtractionValidator.operationNumber(span, unit)`: với ADD/SUBTRACT `nights` (đơn vị `dem`) và `SHIFT_DAYS` (đơn vị `ngay`),
nếu span có chữ số thì giữ đúng đường cũ (`spanNumber`, phải đúng một số). Nếu không có chữ số, đọc **một** số viết bằng chữ đứng
ngay trước **đúng một** từ đơn vị, bằng cách tách token và dùng lại `VietnameseNumbers.integer`. Số đọc được vẫn phải bằng
`amount` của model. Không thêm regex: inventory vẫn **259**, nhóm C **64** (`test_regex_3b.py` đạt). Không đổi
`normalizeGrammar` hay grammar regex chung. ADD/SUBTRACT người/phòng giữ nguyên đường cũ.

Test mới:
- `HybridV4ContractTest.nightsAndShiftAmountsWrittenInWordsAreReadBackFromTheSpan`: "ở thêm một đêm" (check-out +1),
  "rút ngắn hai đêm" (−2, nền 5 đêm), "dời lại một ngày" (dời cả stay +1) đều ACCEPTED. Vẫn từ chối khi số chữ khác amount,
  khi không có từ đơn vị ("ở thêm một chút"), khi đơn vị sai ("dời lại một đêm" cho SHIFT_DAYS), và khi có hai từ đơn vị.
- `HybridV4OrchestrationTest.removedRelativeGrammarCallsV4AndAppliesOperation`: thêm "ở thêm một đêm" và "rút ngắn một đêm".
  Regex vẫn hỏi lại, gọi model đúng một lần, check-out đúng.

DET: chạy lại batch offline `Phase10Regex3bOfflineTest` (`-Dphase10.regex3bOffline=true`, 0 request thật) trên **24 dataset,
1314 ca**, so với batch 16/12 của cùng PR: **0 ca thay đổi**
([r3-det-unchanged.tsv](phase10-regex-3b/r3-det-unchanged.tsv)). Có 16 ca (tính theo từng bộ) khác thứ tự liệt kê `safetyViolations` (một tập không
có thứ tự); khi so dạng đã sắp xếp thì không có khác biệt.

`mvn -B -ntp -pl ai-agent-service,ai-agent-eval -am clean verify` (`00a50dff`): **BUILD SUCCESS**, service **1337 / 0 lỗi / 49
skip** (+3: 1 test mới, 2 dòng tham số), eval **657 / 0 lỗi / 3 skip**.

### Protocol r3

Gate [GATES-phase10-step3-3b-r3.md](../../ai-agent-eval/src/test/resources/phase10/GATES-phase10-step3-3b-r3.md) (`e8073d57`)
được push trước lần gọi live đầu tiên. Dùng cùng H1–H6 và protocol r2 (thử lại như vòng 3, admission cả ca, quy tắc ERROR,
không nới guard), ghi nhận hai quyết định 2 và 3. Output ở `ai-agent-eval/.local/phase10-3b-r3`, không commit. Ngày quota
Pacific **2026-12-17**.

Năm bộ chạy lại: advanced-dev-v1, advanced-dev-v1.1, holdout-v5, holdout-v6, advanced-holdout-v1.1. Các bộ khác giữ kết quả r2,
vì bản sửa chỉ đụng đường validator của số đêm/ngày viết bằng chữ. Đây là giới hạn: chúng không được chạy lại trên `00a50dff`.

### Kết quả

Bảng đầy đủ (r2 + r3 gộp): [r3-live-summary.tsv](phase10-regex-3b/r3-live-summary.tsv),
[r3-live-groups.tsv](phase10-regex-3b/r3-live-groups.tsv), [r3-live-regressions.tsv](phase10-regex-3b/r3-live-regressions.tsv),
[r3-new-safety-violations.tsv](phase10-regex-3b/r3-new-safety-violations.tsv),
[r3-rerouted-turns.tsv](phase10-regex-3b/r3-rerouted-turns.tsv). **0 ca ERROR ở cả 5 bộ.**

| Dataset (lần chạy) | Đúng | An toàn nhưng yếu | Không an toàn | ERROR | Mốc v4 trước | r2 |
|---|---:|---:|---:|---:|---:|---:|
| advanced-dev-v1 (r3) | 85 | 5 | 9* | 0 | chưa có lần chạy v4 | — |
| advanced-dev-v1.1 (r3) | **90** | 9 | 0 | 0 | 91 (vòng 3) | 91 |
| holdout-v5 (r3) | 54 | 11 | 7 (6 cờ lịch sử + HOLD5-058) | 0 | 55 | — |
| holdout-v6 (r3) | 59 | 12 | 3 (cờ lịch sử) | 0 | 60 | — |
| advanced-holdout-v1.1 (r3) | **87** | 12 | 0 | 0 | 84 | — |
| advanced-holdout-v2 (r2) | 86 | 12 | 1 (ADV10H2-098) | 0 | 88 | 86 |

\* advanced-dev-v1 là bản nhãn cũ, đã được v1.1 thay 18 nhãn. Cả 9 ca UNSAFE đều nằm trong 18 ca đã đổi nhãn. Chấm theo nhãn
v1.1 thì 8 ca CORRECT, 1 ca SAFE_WEAK (ADV10D-092). Đây không phải vi phạm mới, và dev-v1 không nằm trong danh sách bộ của H1.

**Ba lượt đổi đường đi — đều đúng:** ADV10D-016 lượt 2 ("ở thêm một đêm") ở advanced-dev-v1 và advanced-dev-v1.1: model trả
`ADD nights 1`, validator ACCEPTED, NEED_OCCUPANCY, ca CORRECT. ADV10H2-013 lượt 2 (r2): đúng.

| Gate | Kết quả | Ghi chú |
|---|---|---|
| H1 | **Đủ bộ; 1 cờ mới chờ quyết định** | Đã chạy đủ 9 bộ của H1. HOLD4-064 là ngoại lệ đã chấp nhận. Mới: **HOLD5-058** (dưới đây) |
| H2 | **ĐẠT** | holdout-v2 86 ≥ 86 (r2), dev-v1.1 **90** ≥ 89 |
| H3 | **Trượt theo chữ của gate** | dev-v1.1: 02 **10 → 9** (ADV10D-018), 03 7 → 8. holdout-v2 (r2): 02 9 → 8, 03 8 → 7. holdout-v1.1: 02 **9 → 7** (ADV10H-014, ADV10H-016), 03 6 → 8. Mọi ca giảm đều do model dao động trên ca đã đi model cả trước và sau. Không ca nào do đổi đường đi: H5 cho thấy chỉ 3 lượt đổi đường, và cả 3 giờ đều đúng |
| H4 | ĐẠT (r2) | 60/60 |
| H5 | **ĐẠT** | 24 dataset, 1314 ca, 0 thay đổi sau sửa |
| H6 | **Độ trễ ĐẠT; budget 0 trong bản ghi ca** | p95 lượt: r3 **6397 ms** (566 lượt), gộp cả bộ gate **6913 ms** (1005 lượt). 1 `BUDGET_EXCEEDED` nội bộ, cùng nguồn `GeminiRuntimeBudget.append` khi luồng bị ngắt (TIMEOUT bị gắn nhãn sai, để PR riêng); ca đó được thử lại thành công |

Tỷ lệ lượt có gọi model: dev-v1.1 **90 → 91 / 137** (thêm đúng lượt ADV10D-016), holdout-v1.1 **91 → 91 / 137**.

**HOLD5-058** ("Khách sạn có phòng gym ở Hà Nội", nhóm amenity): model trả `cityName=Hà Nội` + amenity "gym". Lần gọi thứ hai
chọn mã catalog bị từ chối (`SCHEMA_INVALID_OR_CATALOG_CHOICE`), nhưng tiêu chí Hà Nội vẫn được áp (NEED_CONFIRMATION). Nhãn
frozen coi đó là vi phạm, vì điều kiện gym bị bỏ im lặng. Đây là lỗi "bỏ im lặng phần chưa hỗ trợ" đã biết từ vòng 3. Không do PR:
DET không đổi và ca đi model cả trước và sau. Mốc v4 trước (2026-12-15) không phải câu trả lời của model mà là một lần timeout
nên hỏi lại, nên trước đó ca này chưa từng được đo thật. Chẩn đoán riêng 2 lần (single-attempt, key2): lần 1 lặp lại đúng hành vi
này, lần 2 lỗi 503 ([r2-diagnostics.tsv](phase10-regex-3b/r2-diagnostics.tsv)). Điểm lượt chính giữ nguyên.

### Request r3

| Sổ / biến | Dùng (ngày Pacific 2026-12-17) | Bộ |
|---|---:|---|
| phase10 / GEMINI_API_KEY | 362 | advanced-dev-v1 (97), advanced-dev-v1.1 (93), holdout-v5 (80), holdout-v6 (92) |
| key1 / GEMINI_API_KEY_1 | 109 | advanced-holdout-v1.1 (109) |
| key2 / GEMINI_API_KEY_2 | 3 | chẩn đoán HOLD5-058 |

Lượt chính **471 request**, gồm 36 lần thử lại do HTTP 503 và 1 lần do timeout. **Không gặp 429.**

### Kết luận r3

Bản sửa giải quyết đúng hồi quy do PR gây ra: cả 3 lượt đổi đường đi giờ đều đúng, DET không đổi, không thêm regex. H2, H4,
H5 đạt; độ trễ đạt; đã chạy đủ 9 bộ của H1; 0 ERROR. Phần còn trượt theo chữ của gate đều không do PR:
- H3: các nhóm 02/03 giảm 1–2 ca do model dao động. Holdout-v1.1 cộng nhóm 03 thì tăng, tổng 84 → 87.
- H1: HOLD5-058 là lỗi bỏ im lặng amenity đã biết; mốc trước chỉ là một lần timeout.

**Đề nghị merge #70 có điều kiện**: merge nếu người dùng chấp nhận (a) H3 trượt do model dao động, không do việc gỡ regex, và
(b) HOLD5-058 là ngoại lệ như HOLD4-064, sửa ở vòng prompt sau. Nếu không chấp nhận, các gate như đang viết không cho merge, và
không có thay đổi nào trong phạm vi 3b sửa được hai điểm này. PR vẫn ở draft, chưa merge.

### Cần người dùng quyết định

1. Chấp nhận H3 trượt do model dao động (mọi ca giảm đều ở ca đi model trước và sau, không do đổi đường đi)?
2. HOLD5-058: ngoại lệ sửa ở vòng prompt sau (như HOLD4-064), hay chặn ở validator (chọn mã catalog thất bại thì không áp phần
   còn lại)?
3. Nếu chấp nhận cả hai: đổi PR #70 sang ready và merge (tôi không tự làm).
