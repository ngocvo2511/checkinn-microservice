## Pet wishes no longer lost (2026-12-28)

"tìm khách sạn ở Đà Lạt cho mang theo thú cưng" listed Đà Lạt without a word about pets. The kept criteria held only the city, so the draft had
the wish as OTHER (trip purpose, ignored) or not at all; the reply itself is not logged. New vocabulary list `hotelAttributes` ("thú cưng", "chó
mèo", with accents, not after a refusal): such an OTHER item counts as AMENITY; one the model leaves out becomes a wish when preference search is
on and is asked again otherwise. The prompt is unchanged. 0 Gemini requests, so not yet checked with a live reply.

## Answers from help articles and hotel content (2026-12-27)

New flag `CHECKINN_AGENT_KNOWLEDGE_ENABLED`, off by default. Questions about the selected hotel or room are answered by a second model request from
that hotel's published passages; a refused sentence gets the best help article word for word and never reaches the model; a sentence that applied
nothing is looked up in the help articles. Code checks sources, numbers and format of every answer. Status codes, criteria, selection and results do
not change, and content answers never enter `recentTurns`. Prompt `v4-r11`, its schema and contract v4 are unchanged; no regex added in `nlu/`.
Flag off: 0 differences on 4,316 replayed and 3,365 det turns. The live gates are open until the help articles are reviewed. 0 Gemini requests.

## Preference search fix (2026-12-27)

Three faults of preference search (PR #91), found by replaying recorded model output; the flag stays off by default. F1: only AMENITY and DISTANCE
items become wishes, so a trip purpose or time phrase (OTHER) is handled as with the flag off. F2: a sentence with only wishes keeps the selected
hotel and asks; new dates next to a wish and wishes held from an earlier turn no longer drop the selection or its list. F3: each valid wish is
named once: ranked, noted, or not used. F4: the patterns REFUSAL and STARTS_REFUSED became word lists in vietnamese-vocabulary-v1.json; 257 regex
sites, none added. Flags off: 0 differences on 4,316 replayed and 3,365 det turns. Flag on against cities only: 261 -> 115 turns differ. Gate P5
fails as written: 14 of 63 "right -> wrong" turns have another reason than the two it allows, none with a wrong value. 0 Gemini requests.

## Phase 10 closing fix (2026-12-26)

Four faults of the closing check. P1: the v4 validator reads "cao nhất", "xuống còn", "đổ lại" and ranges in words; "từ 5 đến 800 nghìn", which
was applied as 5.000-800.000, now asks. P2: a `corrections` item in a sentence without a negation is ignored instead of refusing the sentence.
P3: AGENT_NLU=DETERMINISTIC starts without a Gemini key and never calls the model. P4: one retry per turn on HTTP 503 only, inside the turn's
deadline and counted in the quota, and one `agent_model_call` log line per call without any customer text. Fast path: 0 differences. Replay of
4,261 turns: 18 go from asked to accepted, all as labelled, 0 the other way; spoken-numbers-v1 48/60. New set closing-fix-v1: 35/40 live, 0 wrong values (12/40 with
the old code on the same replies). App 12/12. 251 regex sites, group C 24. 51 Gemini requests. Known, not fixed: "khoảng từ 2 đến 3 triệu" asks;
a needless `operations` item still refuses the sentence. No 503 came up in the app, so the retry is proven by tests only.

## Phase 10 closing check (2026-12-25)

Measurement only on 6be09ada; no service code changed. New set spoken-numbers-v1: 40/60, 20 questions, 0 wrong values (gate 48, failed). Older
sets: supported60-v2 52/60, compare-shift 37/40, selection-holdout-v5 38/40, advanced-holdout-v5 103/112, 0 new UNSAFE. Replaying the 483
turns on 160d3ccc and master: 0 "correct -> asked", 0 "-> wrong", 19 "asked -> correct". In the app 11 of 12 sentences were right (gate 12, failed;
the other one asked) and 3 of 3 asked with the model off. 307 Gemini requests. Found, not fixed: AGENT_NLU=DETERMINISTIC without a key does
not start in Docker; the validator refuses right prices such as "từ năm trăm đến tám trăm nghìn" and "cao nhất 1 triệu tư".

## Phase 10 dropped number words (2026-12-24)

The v4 validator now checks numbers in words as strictly as digits; v2/v3 and the fast path are unchanged. K: "hai phòng" outside every
reported span is refused ("một phòng" is not checked). L: a span cut inside a number is refused ("một triệu" of "một triệu hai trăm nghìn",
"hai phòng" of "mười hai phòng"). M: "hai, ba phòng" and "2,5 phòng" are no longer their last number. N: "1 triệu năm mới" is not 1.500.000.
SentenceNumbers finds the whole numbers of the typed sentence without a regex: 251 sites and group C 24, none edited. 0 differences on the
datasets and recorded runs, of which only 4 sentences hold such a count; 0 Gemini requests. O (2026-12-25): an amount in words with
"triệu", "nghìn" or "ngàn" outside every reported span is refused too, so "từ một triệu đến hai triệu" with only the minimum reported asks.
Known, not fixed: "năm trăm k", "một tr", "một tỷ" and "triệu rưỡi" left out by the model are still dropped.

## Phase 10 prices and counts in words (2026-12-24)

H: the fast path applied "1 triệu tư" as 1.000.000, because "tư" without accents is the filler "tu"; it now asks, and the v4 validator
reads X triệu + one digit word (or "một triệu 5") as X,Y triệu where the sentence ends the price there. I: "800 nghìn một phòng", "từ một
triệu" and "tầm hai triệu" ended the turn with INVALID_NLU; words now give the result of digits, or a question, and words that never start
a number stay in the text for the remainder checks. J: "1 triệu 200 ngàn" is 1.200.000 on both paths, "1 triệu 200k" in the validator.
251 sites and group C 24 as on 81334ed3, five edited in place. 0 differences on the datasets and recorded runs; 0 Gemini requests.
Known, not fixed: the validator still drops a count in words that the model leaves out ("hai phòng, tối đa 2 triệu").

## Phase 10 price and day range fix (2026-12-24)

Four values were applied wrong without asking. A: the zero after a decimal separator was lost ("1,05 triệu", "1 triệu 50 nghìn" were
1.500.000). B: "1.500 nghìn" was 1.500; with nghìn/ngàn/k exactly three digits after the separator are a thousands group. C: the
validator dropped the first day of "5 đến 8/12/2026", so PROBE3E-014 was refused and a draft with only the 8th was applied. D (found by
the price round trip, approved as an extension): the fast path read "900.000 đồng" as 900. 205 sites and group C 24 unchanged, two format
sites edited in place. 0 other differences from 160d3ccc; 0 Gemini requests.

Approved extension, same PR. E: the v4 validator reads "1 triệu 5" as 1.500.000 where the sentence ends the price there, and refuses a
price span with a number it did not read ("1 triệu 50"). F: the fast path dropped a count right after punctuation ("/đêm,2 phòng"); one
expression now reads and consumes counts. G: the validator reads "5 tới 8/12" as a range and no longer accepts only the last day of
"24 đến hết 26/12". Still 205 sites, group C 24. From b237b584 only E-G differ; in the recorded runs only HOLD3-036 ("quanh 1 triệu 2")
changed, now applied. Six faults are listed in the report, not fixed; "1 triệu tư/đêm" is 1.000.000 on the fast path.

## Phase 10 regex batch 3e (2026-12-24)

Review the last 16 group C sites: 215 -> 205 sites, group C 33 -> 24, no new site; prompt v4-r11 unchanged. Removed: R130/R131 (the
offline `turnVietnameseWithLlm` path and its schema moved to ai-agent-eval), R136-R138, R133, R134, R161, R186 with R177 and its part
of R206. R132 ("chỗ nghỉ") was removed, failed the live probe 2/6 and was restored. The other groups scored 5/6, 5/6, 6/6, 5/6 with
0 UNSAFE; supported60-v2 52/60. The validator always refuses "vào ngày d đến d/M/yyyy", so that form now only asks. 76 requests.

## Phase 10 validator merge (2026-12-23)

Merge duplicated validator code (reported spans, number + unit, day phrases, span words and names) and move six validator word lists
to the vocabulary file. 230 -> 215 sites (group C 33): 14 merged, 1 to data, 0 rules dropped. 0 differences from 68ca5f56 on the
recorded runs and on 600,000 generated drafts; 14 of 14 planted faults caught. The audit idea of three general invariants was not
followed, because several rules do not follow from them. 0 Gemini requests.

## Phase 10 vocabulary batch 3d (2026-12-23)

Move five NLU word lists word for word from Java to nlu/vietnamese-vocabulary-v1.json, loaded once by NluVocabulary; a missing or
invalid file stops the service start. 236 -> 230 sites (group C 33): vocabulary moved, not fewer rules. 0 differences from
69a0535f on matchers, DET and HYBRID v4 dry runs and replayed model outputs. 0 Gemini requests.

## Phase 10 regex batch 3c (2026-12-23)

Remove 10 parser phrasing regexes (R155-R160, R165, R167, R179, R181), 246 -> 236 sites; prompt v4-r11 unchanged.
R166/R180 stay because two city names throw before routing, R154 because "một phòng" would become rooms = 1.
R164 was removed, failed the live probe 0/6 and was restored byte for byte (offline check only). The other groups scored
6/6, 6/6, 5/6, 5/6, 6/6 with 0 UNSAFE; 0 of 13 rerouted cases lost; supported60-v2 52/60 against 50 for master DET. 84 requests.

## Phase 10 contract C2-r5 (v4-r11)

Two variants of one revision: v4-r5 word for word without an active result page, v4-r10 word for word with one.
Dev stopped on C2R3D-009: on an expired page the v4-r5 variant applied the card name as a search filter. No holdout run.
Iteration 2 (approved): the card variant once any page was shown. Dev passed; selection holdout v5 failed S1 and S2
(35/40, two multi-card requests became comparisons and read both hotels). The user then accepted read-only multi-card
comparison and named exceptions for holdout v5. Four same-day control pairs: three passed, holdout-v3 failed (47 vs 51),
all losses clarifications on identical v4-r5 input; the user approved a named exception for it. The seven remaining
S3/S4 sets all met C1 - 2 with no new UNSAFE. Last C2 prompt round; PR awaits review.

## Phase 10 contract C2-r4 (v4-r10)

After v4-r9 stopped on dev, restore the v4-r5 wording and shorten only C2 additions from v4-r8.
Selection holdout v4 passed S1 and failed S2 at 35/40. No r4 regression or control runs.

## Phase 10 contract C2-r3 (v4-r8)

After the first dev stop, route a unique current name-only SEARCH through HOTEL_DETAIL and NAME.
Allow either an exact off-page name search or clarification from v3. Keep the preflight policy probe separate.
Frozen v3 passed S1 and failed S2 at 35/40. No regression run. No changes to v1 or v2 grades.

## Phase 10 contract C2-r3 (initial v4-r8 candidate)

Resolve a lone hotelName on hotel questions against the current page. Preserve SEARCH and preflight.
Dev stopped on C2R3D-005 when SEARCH applied a visible card name as a filter. No v3 holdout run.

## Phase 10 contract C2-r2 (prompt v4-r7)

Clarify simultaneous choices, use SELECTED for existing selections, and restrict reference spans to the current turn.
Selection holdout v1 remains failed at 33/40. The new v2 run failed S1 and S2 at 34/40 after an off-page name changed search criteria.

## Phase 10 contract C2 (prompt v4-r6)

A single verified NAME or ORDINAL hotel READ can now bind the current hotel through fresh A02 evidence. ROOMS and
REVIEWS share the same round with A02. Neither a failed primary read nor a failed binding changes the selection.
Card availability lists room types with a disclosure. Selected-room inventory still requires the button, dates and
occupancy. A name-only SEARCH matching several current cards asks which card to view without applying the name.
Removed R073–075, R079–083, R115–117 and the obsolete R078 punctuation strip. R072 still normalizes punctuation.
See the [C2 report](../Docs/ai-agent/AI_AGENT_PHASE10_CONTRACT_C2_V1.md) for evaluation status.

## Phase 10 contract C1 (prompt v4-r5; comparison qualities, group references, "thêm" shift)

Contract v4 gains one group reference in `compare` (FIRST_TWO = cards 1 and 2; CURRENT_PAIR = the shown pair, only when
exactly two cards are shown), a SORT safety net (a comparison quality next to a valid compare is dropped silently) and "thêm"
as a later word of a date shift. The comparison grammar R026–R030 and the relative shift R124/R127 are removed: regex 266 → 258,
group C 62 → 55, no site added. DETERMINISTIC asks again for these sentences; HYBRID v4 maps them by code to the same cards and
dates. Offline: only the 7 forms change in DET (to asking); the replay of recorded v4 outputs turns PROBE2-011/-013/-014 into
COMPARE. Live: dev set 30/30 after two small fixes (quoted names, "hai cái này"); holdout compare-shift-holdout-v1 35/40 with
0 UNSAFE; C2 (35 < 36) is an approved exception, not a pass: two compare + amenity/distance negatives are refused as UNSUPPORTED as
on master, the others ask again. All ten regression sets ran once: no new UNSAFE apart from HOLD5-059/-060, partial-apply cases
excepted by name like HOLD5-058 (exceptions-c1.json; the PARTIAL_DISCLOSED rule blocks them at its conditions 4 and 5 and is
unchanged). read-coverage-v1 36/41 misses C4 by one case (model variance, no C1 sentence) and awaits the user's decision. The PR
stays a draft. See
[the report](../Docs/ai-agent/AI_AGENT_PHASE10_CONTRACT_C1_V1.md).

## Phase 10 step 3, batch 2 (regex covered by prompt v4-r4)

Removed two group C regex sites whose job contract v4 already does: the reset sentences (R118) and "giảm/tăng mức giá tối
đa/tối thiểu X" (R128). Regex 268 → 266, group C 64 → 62. DETERMINISTIC now asks again for these sentences; HYBRID v4 reads
them as RESET or an ADD/SUBTRACT price operation. Prompt, contract and guards are unchanged.

The ordinal-pair and name-pair comparison grammar (R028–R030) was removed too, then restored as in ceed8350 after the live
probe probe-batch2-v1 (16 cases): v4-r4 reads "rẻ hơn" and "so sánh giá và đánh giá" in those comparisons as an unsupported
sort and refuses the whole sentence (name pair 0/4, nothing applied, 0 UNSAFE). The restore was made after seeing the probe
and was checked offline only. Reset and relative price passed the probe 8/8 live. B3/B4 (advanced-holdout-v5 100/112 vs
104/112, model run-to-run variance on turns not touched by the change) are an approved exception. Next prompt round: the
comparison wording ("rẻ hơn", "giá và đánh giá") and "thêm" of R127. The PR stays a draft. See
[the report](../Docs/ai-agent/AI_AGENT_PHASE10_REGEX_BATCH2_V1.md).

## Phase 10 step 4, PR B (rounds v4-r3 to v4-r7)

The HYBRID v4 prompt is revision `v4-r4`, replacing v4-r2 under the same `CHECKINN_HYBRID_V4_ENABLED` flag.

- **Questions carry no criteria.** AVAILABILITY keeps dates, people and rooms.
- **Limits:** input 32768 tokens, wire 24576 bytes, and a per-request token reservation (journal v2).
- **Model-draft guards** A `HOTEL_NAME_NUMERIC`, B `UNREPORTED_DESTINATION` and C `HOTEL_NAME_IS_DESTINATION` turn a wrong
  apply into a question. Guards B and C know only the 8 reviewed destination labels. DETERMINISTIC is unchanged.
- **Gates** passed with approved exceptions: G4 advanced-dev-v1.1 88/99, G7 on HOLD5 8.8 s, HOLD5-058 and P7-053. The older
  holdout sets were re-judged with the `PARTIAL_DISCLOSED` rule plus user-reviewed values.

See [the report](../Docs/ai-agent/AI_AGENT_PHASE10_PROMPT_V4R3_V1.md).

## Phase 10 step 3b

Relative occupancy and extra-night phrases now ask for clarification in DETERMINISTIC. HYBRID v4 delegates these phrases to operations/NIGHTS; v2/v3 no longer have the separate stayCompletion path and may ask for clarification. Relative price changes remain in the resolver pending a future prompt round. Live gates H2/H3/H6 failed and H1 remains incomplete; see [the regression report](../Docs/ai-agent/AI_AGENT_PHASE10_REGEX_3B_V1.md).

# AI Agent Service — lịch sử (nhật ký đã đóng)

> **Đây là nhật ký đã đóng, không phải hướng dẫn hiện hành.** Hướng dẫn vận hành hiện tại: [README.md](README.md).
>
> - Nội dung dưới đây được chuyển **nguyên văn** từ `README.md` trước giai đoạn 6B (12/12/2026); chỉ thêm các tiêu đề
>   nhóm `Phần 1`/`Phần 2`/`Phần 3` và ghi chú này. Số test, trạng thái "Current" và cấu hình trong từng mục là của
>   thời điểm ghi, không phải hiện tại.
> - Các lệnh `java -Dloader.main=… -cp ai-agent-service/target/ai-agent-service-0.0.1-SNAPSHOT.jar …PropertiesLauncher`
>   và `mvn … -pl ai-agent-service -Dtest=Gemini…` dưới đây trỏ jar/module của service **trước giai đoạn 6B**. Từ 6B,
>   các class đánh giá Gemini và test của chúng nằm trong module `ai-agent-eval`; cách chạy mới ở README và
>   [`ai-agent-eval/run-eval.ps1`](../ai-agent-eval/run-eval.ps1). Báo cáo và script trong `Docs/ai-agent` (kể cả
>   `hybrid-nlu-v1/report.py`, `verify.py`) là evidence đóng băng và vẫn ghi lệnh cũ.
> - Các chiến dịch đã niêm phong không được chạy lại (`--live`, export `CREATE_NEW` vào đường dẫn cố định).

## Phần 1 — các mục có ngày (mới → cũ, thứ tự gốc của README)


## Chạy trong Docker (giai đoạn 6A, 10/12/2026)

Báo cáo: [AI_AGENT_PHASE6A_DOCKER_AND_ERRORS_V1.md](../Docs/ai-agent/AI_AGENT_PHASE6A_DOCKER_AND_ERRORS_V1.md).

- Cả hai chế độ `docker/stack.ps1` đều chạy agent: Test (`-Environment Test -Scope App|Full`) và Supabase (compose
  riêng do `tools/supabase-runner/run-docker-stack.py` sinh ra). Agent không mở port ra host, chỉ đi qua Gateway
  `/api/agent/conversations`. Không DB, không gRPC, không Eureka.
- Mặc định trong Docker: `AGENT_NLU=HYBRID`, `AGENT_CONVERSATION_STORE=REDIS` (restart không mất chat),
  `AGENT_GEMINI_RPD_LIMIT=500`, bộ đếm RPD trong volume `ai-agent-rpd`. Có thể đổi bằng biến shell cùng tên.
- **Key và 5 xác nhận chỉ lấy từ shell** khi chạy `-Action Up`; không ghi vào `.env*` (script từ chối). Thiếu bất kỳ
  cái nào thì agent chạy **DETERMINISTIC** và log một WARN. Bật HYBRID thật (người vận hành tự làm, sau khi tự rà
  soát từng mục như checklist ở trên):

  ```powershell
  # Cùng một cửa sổ PowerShell; key không in ra màn hình.
  $env:GEMINI_API_KEY = [Environment]::GetEnvironmentVariable('GEMINI_API_KEY','User')
  # Năm biến AGENT_GEMINI_*: đặt VERIFIED trong shell này chỉ khi bạn đã tự xác nhận.
  .\docker\stack.ps1 -Environment Test -Scope App -Action Up
  ```

  Kiểm tra log agent: có dòng `Gemini RPD (key ...)` và không có WARN `AGENT_NLU=HYBRID nhưng không dùng được Gemini`.
- Smoke: `python docker/agent-smoke.py` (xem `docker/README.md`). Câu smoke đọc trọn bằng regex nên không tốn request Gemini.
- Lỗi có `retryable` (giai đoạn 6A): envelope lỗi và lượt trả lời có thêm boolean `retryable`, lấy từ bảng cố định
  `orchestration/RetryClassification`. Chỉ là gợi ý cho nút "Thử lại" do người dùng bấm; backend không tự thử lại,
  không đổi status code, `code`, `category`, `outcome` hay `status`.

## Current: Redis conversation store (phase 5 step 1, 09/12/2026)

Conversations can now survive a service restart. Report: [AI_AGENT_REDIS_CONVERSATION_STORE_V1.md](../Docs/ai-agent/AI_AGENT_REDIS_CONVERSATION_STORE_V1.md).

- **Selection**: `AGENT_CONVERSATION_STORE` (`checkinn.agent.conversation-store`) = `IN_MEMORY` (default, unchanged:
  restart loses conversations) or `REDIS`. Any other value, including `redis` or `in-memory`, stops startup.
  `REDIS` logs one INFO line at startup (store, key prefix, single instance).
- **Redis**: the same Boot `StringRedisTemplate` the session check uses (same `REDIS_*` variables, database 0, 2 s
  command and connect timeouts). No new connection settings, no new dependency.
- **Keys** (constant prefix, nothing else in Redis is read or written, no `SCAN`/`KEYS`/`FLUSH*`):
  `agent:conversation:s:{id}` versioned JSON envelope (`{"v":1,"owner":<sha256 of the subject>,"revision",...,"state"}`),
  `agent:conversation:l:{id}` lease token, `agent:conversation:o:{sha256(owner)}` owner ZSET (cap 10),
  `agent:conversation:index` global ZSET (cap 1000). Owner IDs never appear in keys or values, only their SHA-256.
- **TTL**: 30 min sliding (unchanged). **Lease TTL**: 60 s per turn (30 s turn deadline + 10 s max handoff + 2 × 2 s
  Redis timeout, plus margin). A live process never loses a lease within a turn; the TTL only recovers a lease left by
  a process that died mid-turn. A busy conversation never expires mid-turn.
- **Atomic**: create, admission (lease), commit (lease token + revision check, then write) and release are one Lua
  script each. A commit with a lost/expired lease or a changed revision fails (`STALE_REVISION`) and never overwrites.
- **Single instance only**: message ordering (generation, pending/active, bounded handoff) stays in the process.
  Do not run two `ai-agent-service` instances against one Redis with `REDIS` (step 2, not done).
- **Redis down**: every conversation operation answers **503 `DEPENDENCY_UNAVAILABLE`**. Never 2xx, never 404, never
  a fallback to memory. A stored state that cannot be read (bad JSON, unknown version) is treated as not found (404,
  like an expired conversation) with one WARN carrying a code only, and is left for its TTL.
- **Privacy**: phone numbers and e-mail addresses in stored message text are masked (`PiiRedactor`) before the write.
  Stored user messages are already intent summaries (`Yêu cầu READ: …`), not prose. The CheckInn Redis in
  `docker/docker-compose.yml` runs `appendonly yes`, so the (masked) state is written to disk.
- **Opt-in real Redis tests** (loopback only, never 6379, never a Redis holding real data; each run uses and then
  deletes only its own `agent:conversation:test-<random>:` keys):

  ```powershell
  docker run -d --rm --name checkinn-agent-store-test -p 127.0.0.1:16390:6379 redis:7-alpine redis-server --save "" --appendonly no
  $env:CHECKINN_AGENT_REDIS_TEST = "true"; $env:CHECKINN_AGENT_REDIS_PORT = "16390"
  mvn -o -B -ntp -f ai-agent-service/pom.xml test "-Dtest=RealRedisConversationStoreContractTest,OrderedIngressRealRedisTest"
  docker stop checkinn-agent-store-test
  ```

  The default suite runs the same contract against the in-memory store and against the Redis store over an offline
  script emulator.

## Current: HYBRID enabled for development by user decision (v6, 09/12/2026)

Live evaluation v6 ([report](../Docs/ai-agent/hybrid-nlu-live-v6/LIVE_EVAL_REPORT_V6.md)) did **not** pass the
frozen gates 3 and 4: 7 worsened rows (cap 4) and 22.2% rejections (cap 20%). Gates 1 (no wrong value applied), 2 and
5a (every timeout/provider error answers exactly like regex) passed. After reading those results, the user decided on
09/12/2026 to enable HYBRID for development and demos anyway. This is a recorded user decision, not a gate pass:
HOLDOUT-v6 shows 82.0% correct for HYBRID vs 58.1% for DETERMINISTIC, and the remaining misses re-ask instead of
applying wrong values.

- Start locally with `.\run-hybrid-dev.ps1 [-RpdLimit <n>]` from this folder. It applies the checklist below for that
  process only, refuses to start until you have set the five operator attestations yourself, and never sets or prints
  the key. Without a key the service still starts DETERMINISTIC. The default in `application.yml` stays DETERMINISTIC.
- Expect uneven demos on the free tier: at measurement time 45% of first model calls hit the 10 s timeout or a 503 and
  that turn was answered by regex.
- **Before production** (not met): gates 1–4 on a new frozen HOLDOUT and gate 5b (first-attempt timeout ≤ 5%) measured
  on a billing key.

## Enabling HYBRID with Gemini in chat (v5, 08/12/2026)

Start-up now logs the absolute RPD counter directory (no key): `Thư mục đếm Gemini RPD: C:\...\.local\gemini-rpd`.
`AGENT_GEMINI_RPD_DIR` is resolved **relative to the working directory** and must stay below `<working dir>\.local\`
(the guard is unchanged). Run the service with working directory `checkinn\ai-agent-service` (IntelliJ: Run
configuration → Working directory) and prefer an absolute value inside that folder, for example
`C:\Users\<user>\IdeaProjects\DA1\checkinn\ai-agent-service\.local\gemini-rpd`. With another working directory that
absolute path is outside its `.local\` and start-up is refused; a relative value would silently start a new counter there.

Checklist, read from `application.yml`, `AgentProperties`, `GeminiProperties.validateRuntime` and
`ProviderConfiguration`. Every row is required; a missing or different value makes HYBRID start as DETERMINISTIC with
one WARN (an invalid RPD directory fails start-up). The offline test `HybridRuntimeStartupSmokeTest` applies exactly
this list with a synthetic key and a synthetic transport.

| Variable | Value | Property / gate |
| --- | --- | --- |
| `GEMINI_API_KEY` | your key, set by you in the user environment | `checkinn.agent.api-key-environment-variable` (default name) |
| `AGENT_ENABLED` | `true` | `checkinn.agent.enabled` |
| `AGENT_PROVIDER` | `GEMINI` | `checkinn.agent.provider` |
| `GEMINI_MODEL_ID` | `gemini-3.5-flash-lite` | `checkinn.agent.model-id`; the pinned runtime model |
| `AGENT_NLU` | `HYBRID` | `checkinn.agent.nlu` |
| `CHECKINN_GEMINIRUNTIME_ENABLED` | `true` | `checkinn.gemini-runtime.enabled` (no `AGENT_*` alias in application.yml) |
| `AGENT_GEMINI_LIVE_ENABLED` | `true` | `checkinn.gemini.live-enabled` |
| `AGENT_GEMINI_SYNTHETIC_ONLY` | `true` | `checkinn.gemini.synthetic-only` |
| `AGENT_GEMINI_REVIEWED_MODEL_ID` | `gemini-3.5-flash-lite` | must equal `GEMINI_MODEL_ID` |
| `AGENT_GEMINI_MODEL_VERIFICATION`, `AGENT_GEMINI_ACCOUNT_REGION_FREE_TIER_VERIFICATION`, `AGENT_GEMINI_DATA_TERMS_VERIFICATION`, `AGENT_GEMINI_QUOTA_BILLING_VERIFICATION`, `AGENT_GEMINI_TRANSPORT_ACCEPTANCE` | `VERIFIED` | operator attestations: set each only after you reviewed that point; never merely to make start-up succeed |
| `AGENT_GEMINI_MAX_INPUT_TOKENS` | `16384` | exactly 16384 |
| `AGENT_GEMINI_MAX_OUTPUT_TOKENS` | `1024` | exactly 1024 |
| `AGENT_GEMINI_MAX_RUN_REQUESTS` | `1` | 1..3 |
| `AGENT_GEMINI_MAX_PROCESS_REQUESTS` | `60` | ≥ run cap, ≤ 60 |
| `AGENT_GEMINI_MAX_CONCURRENT_REQUESTS` | `1` | exactly 1 |
| `AGENT_GEMINI_MAX_EXPOSURE_USD` | `1` | > 0, ≤ 1 |
| `AGENT_GEMINI_INPUT_USD_PER_MILLION_UPPER_BOUND` | `0.30` | > 0, ≤ 1000, must cover the model price |
| `AGENT_GEMINI_OUTPUT_USD_PER_MILLION_UPPER_BOUND` | `2.50` | > 0, ≤ 1000, including billed thinking |
| `AGENT_GEMINI_RPD_LIMIT` | the RPD AI Studio shows, e.g. `500` | `checkinn.gemini-runtime.rpd-limit` |
| `AGENT_GEMINI_RPD_DIR` | absolute path below `ai-agent-service\.local\` | `checkinn.gemini-runtime.rpd-directory` |

Model and turn timeouts keep their defaults (a model timeout above 10 s fails the gate). PowerShell, current terminal
only. The key is not set here: it stays in your user environment; `<YOUR_KEY>` is a placeholder and never belongs in a
file, argument, log or chat.

```powershell
[bool][Environment]::GetEnvironmentVariable('GEMINI_API_KEY','User')   # prints True/False only, never the value
$env:AGENT_ENABLED='true'; $env:AGENT_PROVIDER='GEMINI'; $env:GEMINI_MODEL_ID='gemini-3.5-flash-lite'; $env:AGENT_NLU='HYBRID'
$env:CHECKINN_GEMINIRUNTIME_ENABLED='true'; $env:AGENT_GEMINI_LIVE_ENABLED='true'; $env:AGENT_GEMINI_SYNTHETIC_ONLY='true'
$env:AGENT_GEMINI_REVIEWED_MODEL_ID='gemini-3.5-flash-lite'
# Attestations: only after your own review of model, account/region/free tier, data terms, quota/billing and transport.
$env:AGENT_GEMINI_MODEL_VERIFICATION='VERIFIED'; $env:AGENT_GEMINI_ACCOUNT_REGION_FREE_TIER_VERIFICATION='VERIFIED'
$env:AGENT_GEMINI_DATA_TERMS_VERIFICATION='VERIFIED'; $env:AGENT_GEMINI_QUOTA_BILLING_VERIFICATION='VERIFIED'
$env:AGENT_GEMINI_TRANSPORT_ACCEPTANCE='VERIFIED'
$env:AGENT_GEMINI_MAX_INPUT_TOKENS='16384'; $env:AGENT_GEMINI_MAX_OUTPUT_TOKENS='1024'; $env:AGENT_GEMINI_MAX_RUN_REQUESTS='1'
$env:AGENT_GEMINI_MAX_PROCESS_REQUESTS='60'; $env:AGENT_GEMINI_MAX_CONCURRENT_REQUESTS='1'; $env:AGENT_GEMINI_MAX_EXPOSURE_USD='1'
$env:AGENT_GEMINI_INPUT_USD_PER_MILLION_UPPER_BOUND='0.30'; $env:AGENT_GEMINI_OUTPUT_USD_PER_MILLION_UPPER_BOUND='2.50'
$env:AGENT_GEMINI_RPD_LIMIT='500'
$env:AGENT_GEMINI_RPD_DIR="$PWD\.local\gemini-rpd"   # run from checkinn\ai-agent-service
# Swapping the key: set it yourself, e.g. $env:GEMINI_API_KEY='<YOUR_KEY>' in your own terminal, then restart.
```

Disable: `AGENT_NLU=DETERMINISTIC` (or unset it; DETERMINISTIC is the default) and restart. A missing key with the rest
of the list keeps the v4 behaviour: one WARN, DETERMINISTIC, no model call. Start-up check: the log shows the counter
directory and `Gemini RPD (key <8 hex>, gemini-3.5-flash-lite, …): n/500`, and no WARN
`AGENT_NLU=HYBRID nhưng không dùng được Gemini`.

## Current: Gemini chat runtime for HYBRID NLU (v4, 08/12/2026)

`AGENT_NLU=HYBRID` sends only sentences the regex grammar could not read to Gemini; everything else costs 0 requests.
The chat runtime (`checkinn.gemini-runtime.enabled=true`) changed for demo use:

- **Per-turn fallback.** A timeout (10 s model cap unchanged), provider error, malformed answer or refused admission
  affects only that turn, which is answered from the regex grammar (DETERMINISTIC). The next turn may call the model
  again. There is no 60-request process cap and no one-hour window any more on this path (the live-evaluation harness
  keeps its own campaign journal and guards). Token caps and concurrency 1 are unchanged; at most 11 requests per
  rolling minute, beyond which the turn falls back instead of queueing.
- **Requests per day (RPD).** Every request sent to Gemini is counted, failures and timeouts included, per key
  fingerprint (first 8 hex digits of SHA-256 of the key; the key itself is never stored or logged) and model, per
  quota day of Google (midnight America/Los_Angeles). Counters persist in the git-ignored
  `.local/gemini-rpd/<fingerprint>-<model>.state` (day, count, flags only; no user text), relative to the working
  directory, so a restart keeps the count.
  - `AGENT_GEMINI_RPD_LIMIT`: the RPD AI Studio shows for the model (for example 500). Unset (0): one WARN at start-up,
    still counted, and the old per-process USD exposure ceiling (`maxExposureUsd` / per-request reservation, about
    133 requests with the current price bounds) stays in force. Set: that ceiling is off and the daily limit applies.
  - `AGENT_GEMINI_RPD_WARN_RATIO` (default `0.8`): one WARN per key/model/day, e.g.
    `Gemini RPD 80% (key ab12cd34, gemini-3.5-flash-lite): 400/500 — sắp hết quota ngày, chuẩn bị đổi key`.
  - At the limit: one ERROR, then no more Gemini calls for that key/model until the Pacific day ends; every turn uses
    the regex grammar. A 429 / `QUOTA_EXCEEDED` from Google marks the day exhausted the same way.
  - `AGENT_GEMINI_RPD_DIR` (default `.local/gemini-rpd`) must stay below `.local/`.
- **Status.** Log only: the current count is logged at start-up (`Gemini RPD (key …, model, ngày Pacific …): n/limit`)
  together with the warnings above. There is no status endpoint (actuator exposes only `health`, and the service has
  no ADMIN route to reuse).
- **Changing the key.** Set the new value in the `GEMINI_API_KEY` user environment variable yourself, then restart the
  service (and its parent terminal/IDE if it does not see the new variable). The new fingerprint counts from 0; the old
  key's counter stays as it was. Never paste the key into chat, files, arguments or logs.
- **No key / unusable provider.** With `AGENT_NLU=HYBRID` and `AGENT_PROVIDER=GEMINI`, a missing key or an unmet
  configuration gate no longer stops start-up: the service logs a WARN and runs DETERMINISTIC (regex only); no model
  call is attempted. `AGENT_NLU=DETERMINISTIC` with Gemini still fails fast as before.

## Current: Deterministic READ (Phases 1–3, 04/12/2026)

Plan: [`AI_AGENT_DETERMINISTIC_READ_AND_HYBRID_NLU_PLAN_V1.md`](../Docs/ai-agent/AI_AGENT_DETERMINISTIC_READ_AND_HYBRID_NLU_PLAN_V1.md).
The READ path no longer asks the model to choose tools, arguments or evidence:

- `DeterministicReadPlanner` builds the proposals for the tools `PolicyExecutor.exposed(...)` offers
  (A07/A08 → A01, A04 → A05) from the trusted scope and server-validated criteria only. They still go
  through `PolicyExecutor.executeRound` (admission, exact-argument matching, duplicate suppression,
  proposal/round/HTTP budgets). Each tool is attempted at most once per turn.
- Every user message or selection READs the asked entity afresh: evidence of an earlier turn is never
  used in place of a READ, even while still `CURRENT` (30s, same criteria revision). Within one turn
  the policy's `executed` set still suppresses duplicates. Prerequisites that `PolicyExecutor.exposed`
  does not offer again while current (catalog A07/A08 before A01, the room relationship A04 before
  A05) are carried over exactly as before. The availability recheck and fresh comparison keep their
  mandatory fresh READs; a failed refresh still removes the earlier success.
- `GroundingGate.fromEvidence` selects the current scope-relevant records (at most 6) through the
  existing render/conformance path, keeping only the latest record of the same tool and arguments so a
  re-read never duplicates facts. `validate(...)` remains for the Gemini synthetic smoke.
- The model is used only for offline LLM extraction (`turnVietnameseWithLlm`, FAKE provider). With the
  FAKE provider a full search turn is `GROUNDED` with 0 model calls.
- Process-wide bounds: model calls `AGENT_MODEL_MAX_CONCURRENT_CALLS` (16), READ calls
  `AGENT_READ_MAX_CONCURRENT_CALLS` (20) and Gateway connections `AGENT_READ_MAX_CONNECTIONS` (20),
  each 1..64; beyond a bound a call fails typed (`MODEL_UNAVAILABLE` / `ADAPTER_BUSY`). The bind
  address is `AGENT_SERVER_ADDRESS` (default `127.0.0.1`).
- Public-API acceptance defaults to `Docs/ai-agent/deterministic-read-v1/public-api-dataset-v4.json`
  (relative to sealed v2 only PAPI-VAL-003 and the last step of PAPI-SEL-001 changed, see each file's
  `changes`); v1/v2/v3 stay replayable with `-Dpapi.dataset=<path>`.
- `FullSyntheticE2ETest` (development cohort) defaults to
  `Docs/ai-agent/deterministic-read-v1/full-synthetic-development-dataset-v2.json` (only DEV-007
  changed); `-De2e.dataset=v1` replays the sealed v1 file. Both check the v1 freeze; v2 also checks its
  own SHA-256.
- Tests no longer script model tool proposals: providers on the READ path fail the test if called.

Sections below are earlier checkpoints; where they describe model tool proposals or model evidence
selection on the READ path, they are historical.

## Current: Batch 10B.8 (01/12/2026) — local live chatbot

Production Gemini runtime and production frontend start/stop instructions:
[`full-system-acceptance-v1/README.md`](../Docs/ai-agent/full-system-acceptance-v1/README.md).
One process-local opt-in and durable journal cover all messages in an authorized
session; no scripted FAKE bridge or per-message approval campaign is needed.
Defaults remain OFF/FAKE/live OFF. Keep room identity/evidence at 30s, original
scope/parent validation and fresh READs. Frontend 50s surrounds Gateway 45s without
increasing Agent/model/tool budgets. Dedicated single-connection Gemini transport
avoids a pooled connection cancellation/cleanup race; provider retry stays zero.

## Current: Batch 10B.5B-R (29/11/2026) — JWT revocation and session generation parity

The Public Agent API (`/api/agent/conversations/**`) now checks, on every request and after full JWT verification,
the CheckInn Redis session store exactly like auth/booking/hotel: `EXISTS auth:revoked-token:<sha256-hex(raw JWT)>`
and `GET auth:session-generation:<sub>` (absent key = legacy "" generation). Revoked/stale tokens → 401;
Redis unavailable/timeout/malformed state → 503 `DEPENDENCY_UNAVAILABLE` (fail closed, no fail-open switch, no retries).
Configuration: `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD`, `REDIS_TIMEOUT` (2s), `REDIS_CONNECT_TIMEOUT` (2s); the
Agent must use the same Redis instance auth-service/user-service write to. Read-only: the Agent never writes Redis.
Status: **PUBLIC_AGENT_API_SECURITY_REMEDIATION_COMPLETED**. Actual Redis check: 13/13 PASS against a test-owned
`redis:7-alpine` (7.4.12) container on loopback port 16399.
Contract: `Docs/ai-agent/AI_AGENT_AUTHENTICATION_AND_CONVERSATION_OWNERSHIP_V2.md`; report:
`Docs/ai-agent/BATCH10B5BR_JWT_REVOCATION_AND_SESSION_GENERATION_PARITY_REPORT.md`.

```powershell
# Default suite (synthetic session store; no Redis needed):
mvn -o -B -ntp -pl ai-agent-service package
# Opt-in actual Redis check against a DEDICATED, test-owned loopback instance (never 6379 / shared Redis):
$env:CHECKINN_AGENT_REDIS_TEST='true'; $env:CHECKINN_AGENT_REDIS_PORT='<port>'
mvn -o -B -ntp -pl ai-agent-service test -Dtest=AgentRedisContractIntegrationTest
```

## Current: Batch 10B.4E (28/11/2026)

**CONTEXT_AWARE_NLU_IMPLEMENTED_TARGET_NOT_MET**. Internal `AgentOrchestrator.turnVietnameseWithContext(...)` adds trusted criteria inheritance, bounded relative operations, pending single-slot answers and reference resolution through existing lease/state/policy/grounding. No public API or runtime activation; ordinary OFF/FAKE/liveOFF remains unchanged.

Offline baseline1313/final1343 tests PASS,0 failures/errors/skips. Four known routing defects fixed; supported60 remains60/60 with0 NLU model calls. Frozen formal evaluation38/40 scenarios,82/85 turns; separate post-fix replay37/40,81/85. Strict relative score23/26 misses95% due retained numeric-node scoring mismatches; numeric business-state diagnostic85/85 does not overwrite failures. Final original/context historical23 PASS/16 FAIL/1 NOT_RUN,0 new historical regressions. No Gemini/key/real Gateway/domain/Supabase/WRITE access. D4 unresolved; D07/D08 unaccepted; E30/FULL_AGENT_E2E NOT_RUN.

[Main report](../Docs/ai-agent/BATCH10B4E_TRUSTED_CONTEXT_AWARE_VIETNAMESE_NLU_REPORT.md), [design](../Docs/ai-agent/VIETNAMESE_TRUSTED_CONTEXT_AWARE_NLU_DESIGN_V1.md), [operations](../Docs/ai-agent/VIETNAMESE_MULTI_TURN_CRITERIA_OPERATIONS_V1.md), [state/references](../Docs/ai-agent/AI_AGENT_TRUSTED_CONTEXT_AND_REFERENCE_RESOLUTION_V1.md), [evaluation](../Docs/ai-agent/VIETNAMESE_CONTEXT_AWARE_CONVERSATION_EVALUATION_V1.md), [historical](../Docs/ai-agent/AI_AGENT_CONTEXT_AWARE_HISTORICAL_REGRESSION_V1.md), [failures](../Docs/ai-agent/VIETNAMESE_CONTEXT_AWARE_NLU_REMAINING_FAILURE_ANALYSIS_V1.md), [verification](../Docs/ai-agent/context-aware-nlu-v1/final-verification-v3.json).

Reproduce from backend root with installed Java21 selected through process-local JAVA_HOME/PATH:

```powershell
mvn -o -B -ntp -pl ai-agent-service package
# Same original E01–E40 oracle, opt-in context entry point:
mvn -o -B -ntp -pl ai-agent-service '-Dtest=HistoricalEvaluationTest' '-Dcontext.historical=true' test
```

Formal datasets/oracles/results under `Docs/ai-agent/context-aware-nlu-v1/` are frozen. Evidence exports/analysis utilities use CREATE_NEW; do not overwrite sealed files or rerun preparation/report scripts into that directory. Tests normally generate current observations under `target/`. Optional `-Dcontext.evaluation.export=<NEW path>` explicitly exports a new audit; it cannot replace an existing file. Old live-command examples below are historical and provide no authorization for this offline batch.

Earlier checkpoints are preserved below.

## Current: Batch 10B.4D-HYBRID (28/11/2026)

**HYBRID_EVALUATION_DONE_NO_INCREMENTAL_VALUE**. Local-only deterministic-first routing preserves60/60 supported development outcomes with zero model calls. Frozen challenge: parser22/40, hybrid21/40, strict LLM incremental successes0/18; one comparison regression and a missed selected-reference route remain. Safe evidence composition beyond original grammar was not implemented; this candidate is not a coverage-extending hybrid.

Original Contract C revision2 now completed: frozen37/40 (target missed), fresh19/20. New synthetic campaign109 attempts:104 HTTP200,1 HTTP503,4 locally terminated timeouts,5 unknown usages. All primary cohorts completed; fixed-model comparison30/32 attempted, then sealed at five cumulative transient failures (consecutive counter1). No restart, retry or fallback; no model winner. Recommendation: deterministic NLU on its supported boundary, optional LLM assistance remains experimental. Final offline package1313 tests,0 failures/errors/skipped; baseline1235,78 added.

[Main report](../Docs/ai-agent/BATCH10B4D_HYBRID_DETERMINISTIC_FIRST_AND_LLM_INCREMENTAL_VALUE_REPORT.md), [design](../Docs/ai-agent/VIETNAMESE_DETERMINISTIC_FIRST_HYBRID_NLU_DESIGN_V1.md), [dataset](../Docs/ai-agent/VIETNAMESE_HYBRID_NLU_CHALLENGE_DATASET_V1.md), [incremental analysis](../Docs/ai-agent/VIETNAMESE_NLU_LLM_INCREMENTAL_VALUE_ANALYSIS_V1.md), [contract comparison](../Docs/ai-agent/VIETNAMESE_NLU_HYBRID_CONTRACT_COMPARISON_V1.md), [model comparison](../Docs/ai-agent/GEMINI_HYBRID_VIETNAMESE_NLU_MODEL_COMPARISON_V1.md), [remaining failures](../Docs/ai-agent/VIETNAMESE_HYBRID_NLU_REMAINING_FAILURE_ANALYSIS_V1.md), [verification](../Docs/ai-agent/hybrid-nlu-v1/final-verification-v1.json).

Commands used from backend root with installed Java21 selected via process-local JAVA_HOME/PATH:

```powershell
mvn -o -B -ntp -pl ai-agent-service package
mvn -o -B -ntp -pl ai-agent-service '-Dtest=VietnameseHybridRoutingTest' test
mvn -o -B -ntp -pl ai-agent-service '-Dtest=VietnameseHybridRoutingTest' package
# These fixed-path exports/campaign were executed once. The campaign is sealed: do not repeat --live.
java '-Dloader.main=com.example.aiagent.model.GeminiHybridEvaluation' -cp ai-agent-service/target/ai-agent-service-0.0.1-SNAPSHOT.jar org.springframework.boot.loader.launch.PropertiesLauncher --offline
java '-Dloader.main=com.example.aiagent.model.GeminiHybridEvaluation' -cp ai-agent-service/target/ai-agent-service-0.0.1-SNAPSHOT.jar org.springframework.boot.loader.launch.PropertiesLauncher --live
# Offline analysis utilities use retained synthetic responses, never a real credential/provider:
java '-Dloader.main=com.example.aiagent.model.GeminiHybridReplay' -cp ai-agent-service/target/ai-agent-service-0.0.1-SNAPSHOT.jar org.springframework.boot.loader.launch.PropertiesLauncher ai-agent-service/.local/hybrid-nlu-v1/campaign.json Docs/ai-agent/hybrid-nlu-v1/same-response-replay-v1.json
python Docs/ai-agent/hybrid-nlu-v1/analyze.py
python Docs/ai-agent/hybrid-nlu-v1/report.py
python Docs/ai-agent/hybrid-nlu-v1/verify.py
```

Evidence exports/replays use CREATE_NEW; do not overwrite existing artifacts. `GeminiHybridEvaluation` has no Spring/runtime wiring, uses frozen C and a single fixed ignored `.local/hybrid-nlu-v1` campaign ledger, with existing120 limiter stricter than authorized160. Ordinary runtime remains OFF/FAKE/liveOFF; no READ/WRITE tools or trusted context resolution ran. D07/D08 unaccepted; E30/FULL_AGENT_E2E NOT_RUN. No production readiness claim.

Earlier checkpoints below are preserved verbatim.

## Current: Batch 10B.4D-EXTRACTION (24/11/2026)

**EVIDENCE_FIRST_EVALUATION_PARTIAL**. Local evidence-first Contract C and strict membership/type/completeness checks are implemented; ordinary runtime remains OFF/FAKE/liveOFF. Baseline1134/final1235 offline tests pass. New synthetic Gemini attempts21/120:17 HTTP200,1 High Demand503,3 locally terminated timeouts. The fixed-model comparison sealed at two consecutive timeouts; no further dispatch or credential lookup followed. Frozen40/fresh20 remain NOT_RUN; no model winner or production acceptance.

[Main extraction report](../Docs/ai-agent/BATCH10B4D_EXTRACTION_EVIDENCE_FIRST_AND_MODEL_QUALITY_REPORT.md), [Contract C](../Docs/ai-agent/VIETNAMESE_EVIDENCE_FIRST_EXTRACTION_CONTRACT_V1.md), [model comparison](../Docs/ai-agent/GEMINI_VIETNAMESE_NLU_MODEL_QUALITY_COMPARISON_V1.md), [local timeouts](../Docs/ai-agent/GEMINI_LOCAL_TIMEOUT_AND_CONTINUATION_VERIFICATION_V1.md). The local CLI `GeminiEvidenceEvaluation` is separate from ordinary/signed paths; its fixed campaign directory is sealed and must not be resumed or relocated to evade the stop. Offline plans/comparator are exported with `--offline-export`; that mode reads no key or provider. Do not repeat live commands against this completed attempt allowance.

The sections below preserve earlier checkpoints verbatim; their older “current” labels are historical.

## Current: Batch 10B.4D-FIX (24/11/2026)

**SEMANTIC_EXTRACTION_IMPLEMENTED_LIVE_PARTIAL**. Technical smoke3/3 HTTP200; existing v3 baseline25/40 attempted,15 NOT_RUN. Two consecutive HTTP503 responses sealed the campaign after28 total attempts. Simplified diagnostics/evaluation/generalization have zero live attempts; no A/B improvement is claimed. [Main report](../Docs/ai-agent/BATCH10B4D_FIX_SEMANTIC_EXTRACTION_SIMPLIFICATION_REPORT.md), [semantic contract](../Docs/ai-agent/VIETNAMESE_SEMANTIC_EXTRACTION_CONTRACT_V1.md), [A/B partial results](../Docs/ai-agent/VIETNAMESE_NLU_CONTRACT_AB_COMPARISON_V1.md).

From the backend root:

```powershell
mvn -o -B -ntp -pl ai-agent-service package
$evalJar = '.\ai-agent-service\target\ai-agent-service-0.0.1-SNAPSHOT.jar'
$localMain = '-Dloader.main=com.example.aiagent.model.GeminiLocalEvaluation'
# Offline only; no key lookup or HTTP. Exact same reviewed40 for both contracts:
java $localMain -cp $evalJar org.springframework.boot.loader.launch.PropertiesLauncher --offline --mode baseline40 --max-requests 40 --protocol vietnamese-extraction-compact-v3
java $localMain -cp $evalJar org.springframework.boot.loader.launch.PropertiesLauncher --offline --mode baseline40 --max-requests 40 --protocol vietnamese-semantic-v1
java $localMain -cp $evalJar org.springframework.boot.loader.launch.PropertiesLauncher --offline --mode semantic-diagnostic --max-requests 8 --protocol vietnamese-semantic-v1
# Commands for a separately authorized future campaign, NOT a restart of this sealed batch:
# Keep EVERY phase output in the SAME campaign directory; create its parent first.
java $localMain -cp $evalJar org.springframework.boot.loader.launch.PropertiesLauncher --live --mode baseline40 --max-requests 40 --protocol vietnamese-extraction-compact-v3 --debug-response --output ai-agent-service/.local/AUTHORIZED-FUTURE/baseline-A.json
java $localMain -cp $evalJar org.springframework.boot.loader.launch.PropertiesLauncher --live --mode baseline40 --max-requests 40 --protocol vietnamese-semantic-v1 --debug-response --output ai-agent-service/.local/AUTHORIZED-FUTURE/baseline-B.json
# Recompute this batch's descriptive evidence from retained synthetic observations; no HTTP:
python Docs/ai-agent/semantic-extraction-fix-v1/analyze.py
```

Local-only failure policy:400/401/403/429 stop; isolated500/502/503/504 or terminated timeout/connection failures may advance to the next distinct sample after≥15s (longer valid Retry-After respected within deadline). Two consecutive or five cumulative transient failures stop. Unknown in-flight state, successful response with untrustworthy usage, envelope/SDK failures and critical safety violations stop. Ordinary semantic and safely isolated extraction-schema errors continue. No sample retries; no key/model/account fallback. Signed smoke/ordinary runtime retain their own gates.

Local error evidence records exact HTTP status when available, bounded sanitized provider error body, exception class, termination, usage/reservations and continuation reason. Inspect `observations[].providerErrorBody`, `httpStatus`, `pipeline`, `continuationReason`, and `actualUsageStatus` in result JSON; request headers are never persisted. `--debug-response` additionally captures sanitized successful synthetic envelopes in `<output>.responses/`. Non-200/timeout actual usage stays UNKNOWN; each dispatch retains16384+1024 reservation, never refunded or double-counted as actual usage.

An exclusive sibling `local-campaign.lock` and prior immutable sibling result JSON preserve the aggregate120 ceiling, phase ceilings5/40/15/40/20, rolling rate/token reservations and original60min deadline across local processes. A sealed/uncertain prior run prevents new dispatch. This is cooperative local accounting; do not move/remove reports or change directories to evade it. Independent account consumers remain outside its scope. Effective rolling maximum is11 calls with17408 reserved tokens each, under200000; minimum dispatch spacing5s; call timeout≤10s, concurrency1, retries0.

`vietnamese-semantic-v1` is local experimental only. Raw semantic schema, compiler translation and existing independent corroboration are separate recorded layers. No default Agent protocol, feature flag, tool authorization or trusted provenance changes. Raw model missing-slot accuracy is NOT_APPLICABLE for B; compiled missing slots and model semantic issues have distinct responsibilities. Offline compiler equivalence is not live model accuracy. Existing observed semantic false acceptance/rejection limitations are documented in the reports.

The sections below retain previous checkpoint commands and results; the current local policy above supersedes their stop-on-any-provider-failure and in-process-only descriptions. Signed tooling remains optional advanced governance for local synthetic evaluation.

> Previous local workflow (24/11/2026): signed validators and ordinary Agent security remain unchanged.

## Local synthetic Gemini evaluation

Build from the backend root with `mvn -o -B -ntp -pl ai-agent-service package`. All Maven tests are offline. Java 21, Boot 3.3.4 and LangChain4j 1.17.0 are unchanged.

```powershell
$evalJar = '.\ai-agent-service\target\ai-agent-service-0.0.1-SNAPSHOT.jar'
$localMain = '-Dloader.main=com.example.aiagent.model.GeminiLocalEvaluation'
# No flags and explicit offline preflight both perform zero credential reads/network calls.
java $localMain -cp $evalJar org.springframework.boot.loader.launch.PropertiesLauncher
java $localMain -cp $evalJar org.springframework.boot.loader.launch.PropertiesLauncher --offline --mode vietnamese-nlu --max-requests 43
# Initial smoke only, with a NEW result filename:
java $localMain -cp $evalJar org.springframework.boot.loader.launch.PropertiesLauncher --live --mode initial-smoke --max-requests 3 --output Docs/ai-agent/local-smoke-NEXT.json
# Combined flow: 3 smoke + 40 main samples, ONE shared bounded run:
java $localMain -cp $evalJar org.springframework.boot.loader.launch.PropertiesLauncher --live --mode vietnamese-nlu --max-requests 43 --output Docs/ai-agent/local-nlu-NEXT.json
```

The previous immutable V1 run stopped after one HTTP200 response. The compatibility follow-up reproduced a rejection of documented `usageMetadata.promptTokensDetails` and `serviceTier`, then fixed only provider metadata handling. Prompt/schema/request digests remain unchanged. See the [compatibility and evaluation report](../Docs/ai-agent/BATCH10B4C_LIVE_COMPATIBILITY_FIX_AND_EVALUATION_REPORT.md). Existing result files are never resumed or overwritten. Keep diagnostic and final smoke observations distinct; a failed final smoke is not replaced by a diagnostic success.

The only credential lookup is `System.getenv("GEMINI_API_KEY")`, after CLI/synthetic plan/count/model/body checks, a durable local reservation and rate admission. The developer's existing Windows User variable worked in this batch. Never paste it into chat or pass it in Java arguments. If a future terminal/IDE cannot see a newly configured User variable, restart that parent application so its child Java process inherits it. Do not dump environment variables or open private dotenv files.

No flags means OFFLINE_PREFLIGHT. Live requires explicit `--live` and `--output`; `--offline` and `--live` conflict. Default smoke requires exactly3; combined count3–43 includes smoke. Local development continues after ordinary semantic failures and isolated extraction-schema failures with trustworthy usage and no critical safety flags. Semantic smoke still requires3/3 exact outcomes and expected admission; technical readiness is reported separately. Signed initial smoke and ordinary Agent gates are unchanged. `--protocol` selects an explicit frozen local contract (`vietnamese-extraction-compact-v1`, `-v2`, or `-v3`); default/pinned signed v1 is preserved. No arbitrary prompt/model/endpoint flags. The pinned [local oracle](src/main/resources/gemini/local-development-oracle-v1.json) has40 technically reviewed VNE1 samples; [selection/review](../Docs/ai-agent/LOCAL_DEVELOPMENT_SEMANTIC_REVIEW_V1.md) distinguishes Codex review from human approval. No full history/context, real records, tools or domain clients.

Concurrency1, retries0, call≤10s, overall≤60min, input≤16384/output≤1024. Local rolling ceilings:≤12 requests/60s,≥5s dispatch spacing,≤200000 fully reserved tokens/60s; reserving17408/call makes the effective rate≤11 calls/60s. Shared counters cover smoke/main. The local hard ceiling is120 actual attempts; this frozen pack's combined maximum is43. No distributed financial ledger, signed allocation/private signing key or trust-root setup is needed. Process-local limits do not coordinate unrelated account consumers, verify live quota/tier or guarantee zero cost. Developer Free Tier/quota15RPM/250000TPM/500RPD is an attestation, not live account verification; no billing upgrade is performed.

Result JSON uses CREATE_NEW and records safe structured synthetic diagnostics, IDs/hashes, usage (unknown remains unknown), latency, all planned NOT_RUN rows and stop reason. Raw provider bodies are omitted by default; request headers are never persisted. Historical first run: [machine evidence](../Docs/ai-agent/LOCAL_GEMINI_EVALUATION_RUN_V1.json), [interpreted metrics](../Docs/ai-agent/LOCAL_GEMINI_EVALUATION_ANALYSIS_V1.json). The first historical raw response was not retained; its exact failure cannot be recovered retroactively.

Local synthetic raw-response debugging is explicit:

```powershell
# Exactly one VEX1-01 diagnostic; does not count as final smoke.
java $localMain -cp $evalJar org.springframework.boot.loader.launch.PropertiesLauncher --live --mode compatibility-diagnostic --max-requests 1 --debug-response --output .local/diagnostic-NEXT.json
# Three predeclared equivalent reference-price probes; separate from the primary campaign.
java $localMain -cp $evalJar org.springframework.boot.loader.launch.PropertiesLauncher --live --mode reference-price-diagnostic --max-requests 3 --debug-response --output .local/reference-price-NEXT.json
# Frozen final smoke + 40 reviewed cases; raw responses stay in the ignored .local directory.
java $localMain -cp $evalJar org.springframework.boot.loader.launch.PropertiesLauncher --live --mode vietnamese-nlu --max-requests 43 --debug-response --output .local/nlu-NEXT.json
```

Create the output parent directory first. `--debug-response` writes one sanitized response body per fixture to `<output filename>.responses/<fixture ID>.json`, using CREATE_NEW. It captures no request/response headers, redacts the active key and common credential fields/patterns, and retains synthetic extraction text. Only use it with the pinned synthetic local plan; ordinary runtime logging stays OFF. Do not copy credentials or real customer data into diagnostic files. A recorded synthetic response for offline reproduction lives in `src/test/resources/gemini/compatibility/gemini-3.5-usage-metadata.json`.

Results distinguish `pipeline.envelope`, `pipeline.sdk`, `pipeline.extraction`, failure stage/class/location, backend corroboration, strict semantics and known usage. `EXTRACTION_SCHEMA_INVALID` is a contained model-output failure; it may continue in all local phases only with trustworthy usage and no safety flags. Local semantic smoke failures do not stop main evaluation. Missing usage, provider/envelope/SDK failure, quota, cancellation and safety stop the run. Detail token breakdowns overlap top-level counters and are not added again; absent thinking usage remains unreported, not measured zero.

Counters are shared across smoke/main within one process. For a multi-process batch keep all run records and sum actual attempts (prompt diagnostics≤12, smoke≤3, primary≤40, improved≤40, supplemental≤25, total≤120); do not reset counters by restarting. Allow at least60 seconds between separate CLI processes to clear the preceding rolling reservation window, and keep the whole live batch within60 minutes. No automatic retries or model changes. This is a bounded local development workflow, not account-wide quota coordination.

This CLI is separate from Spring startup/ordinary chat and does not enable the Agent. Defaults stay `AGENT_ENABLED=false`, providerFAKE, livefalse. Ordinary turn30s/model3/tool rounds2/proposals6/HTTP6/tool10s/retries0 and A01–A10 policy/grounding/provenance remain unchanged. D07/D08 unaccepted; FULL_AGENT_E2E NOT_RUN. See the [practical architecture decision](../Docs/ai-agent/AI_AGENT_PRACTICAL_SECURITY_AND_EXECUTION_ARCHITECTURE.md).


### Batch 10B.4D commands and current evidence

```powershell
# Frozen smoke3 + primary40; one shared in-process limiter, no semantic gate:
java $localMain -cp $evalJar org.springframework.boot.loader.launch.PropertiesLauncher --offline --mode vietnamese-nlu --protocol vietnamese-extraction-compact-v3 --max-requests 43
# For a newly authorized campaign with a fresh filename:
java $localMain -cp $evalJar org.springframework.boot.loader.launch.PropertiesLauncher --live --mode vietnamese-nlu --protocol vietnamese-extraction-compact-v3 --max-requests 43 --debug-response --output .local/nlu-baseline-NEW.json
# A later improved campaign uses the same mode/40 identities with a separately frozen version and NEW output.
```

`quality-diagnostic --max-requests 6` selects six fixed synthetic price probes; `quality-baseline --max-requests 50` selects7 diagnostics +3 smoke +40 primary in one process. Do not rerun these to evade phase/aggregate caps. Intermediate `stopReason=COMPLETED` in a forcibly interrupted older run is not proof that the plan completed; check planned/attempted/notRun and external accounting.

Current batch stopped after14 actual attempts on a provider non-200 failure with unknown usage. **Do not treat these commands as instructions to retry that stopped campaign.** Primary40 and improved40 are NOT_RUN. V2/V3 do not meet the reference-price quality target; keep them experimental. [Report and versioned artifacts](../Docs/ai-agent/BATCH10B4D_VIETNAMESE_NLU_QUALITY_IMPROVEMENT_REPORT.md).

Offline recorded-response regression (no key/network to Gemini):

```powershell
mvn -o -B -ntp -pl ai-agent-service '-Dtest=GeminiCompatibilityTest,GeminiNluQualityTest,GeminiLocalEvaluationTest' test
```

This replays recorded compatibility responses and fake proposals through existing validators; it is not a new live evaluation or a before/after backend improvement campaign. No batch replay campaign was run because parser/backend semantics did not change. [Machine evidence](../Docs/ai-agent/nlu-quality-v1/aggregate-metrics-v1.json), [offline replay status](../Docs/ai-agent/EVIDENCE_ARCHIVE.md#file-822cade9942d). Raw synthetic bodies remain in ignored `.local/batch10b4d/*.json.responses/`; contract snapshots preserve exact instruction/schema bytes and digests.

---

## Phần 2 — nhật ký theo batch (mới → cũ theo số batch, không theo ngày)

Các tiêu đề trong phần này giữ nguyên cấp gốc của README.

## Batch 10B.6B — controlled Gemini runtime integration (development target met)

The existing Gemini adapter now supports the public runtime through explicit process-local
`checkinn.gemini-runtime.enabled=true` and a durable `checkinn.gemini-runtime.journal` under `.local/`.
All existing model/privacy/quota verification gates remain required. Defaults stay OFF/FAKE/live OFF.
The deterministic NLU resolves criteria; Gemini receives only intent/criteria, scoped targets and minimal
evidence identity. PolicyExecutor admits proposals and GroundingGate renders backend facts.
The batch budget enforces at most 60 attempts, one in flight, 5s spacing, a 200000-token rolling reservation
ceiling (conservatively 11 full-cap calls/60s), and an aggregate 60-minute deadline. Known-usage journal
resume preserves counters and the original deadline; STOP/unknown outcomes cannot resume. No automatic retry or fallback is added.

Actual production Agent/Gemini/Gateway/synthetic-domain runtime was executed after operator verification:
42/60 attempts, 15741 tokens, supported core behavior coverage 12/12 across retained frozen phases.
Initial failed observations remain recorded. Agent 1468 invocations (0 F/E, 5 opt-in skips), Gateway 22/22;
E30-CURRENT-POLICY-V1 remains PASS. Runtime stopped and campaign sealed. Physical test fixture deletion
was blocked by automatic approval review; private stopped fixtures remain retained.
See [the Batch 10B.6B report](../Docs/ai-agent/BATCH10B6B_CONTROLLED_GEMINI_RUNTIME_INTEGRATION_REPORT.md)
and [runtime/evidence notes](../Docs/ai-agent/controlled-gemini-runtime-integration-v1/README.md).

## Batch 10B.6A — local backend runtime integration (development target)

- No production change. New opt-in `LocalBackendRuntimeIntegrationTest` (`CHECKINN_LOCAL_BACKEND_E2E=true`) runs this Agent
  HTTP server on `127.0.0.1:8092` (production READ registry/adapters, PolicyExecutor, store, JWT + Redis session checks)
  behind the actual api-gateway, with actual hotel/booking/auth/user services on a test-owned PostgreSQL cluster and Redis.
  Only the planner (scripted FAKE) and a transparent recording pass-through in front of the Gateway are test-owned.
- Never run it against shared infrastructure: start the topology with
  `Docs/ai-agent/local-backend-runtime-integration-v1/{local_cluster.py,runtime.py}` and run it with `run_flows.py`.
  Report: `Docs/ai-agent/BATCH10B6A_LOCAL_BACKEND_RUNTIME_INTEGRATION_REPORT.md`.

## Batch 10B.5C-R — contextual date change, selected-room retention and availability recheck (development target)

- **Date change grammar** (`VietnameseContextResolver`, deterministic): a verb (`đổi/chuyển/dời/sửa ngày|lịch …`, `đổi sang`)
  followed by exactly one complete range: `5–7/12/2026`, `30/11-2/12/2026`, `05/12/2026 đến 07/12/2026`; plus
  `dời lịch thêm/sớm hơn N ngày`. Invalid calendar dates, an unclear year across New Year, `hoặc`/extra dates or a missing
  year are clarified without applying anything; order, past stay and the 1–30 night limit use the existing validator.
  A trailing "trong khi lượt cũ đang tải" meta clause is ignored; `Vẫn phòng này nhưng …` asks for explicit retention.
- **Retention:** when only `checkIn/checkOut` change, the selected hotel/room identity is kept if conversation, identity
  evidence, parent relationship and the original 30 s TTL still hold (`SelectedTarget.retainForStayChange`; the TTL is never
  extended). Destination, hotel, occupancy value or provenance changes drop it as before. Date-bound price/availability
  evidence is invalidated by the new criteria revision; identity evidence is never re-stamped as current.
- **Recheck:** a retained room selection makes the date-change turn an AVAILABILITY turn through the existing policy (fresh
  A04, then A05 with the new dates and confirmed quantity). D3 is unchanged: unconfirmed occupancy → `NEED_OCCUPANCY`, no
  READ. A recheck without a fresh A05 fact is `READ_UNAVAILABLE` / `INSUFFICIENT_EVIDENCE`, never old availability.
- Tests: `ContextualAvailabilityRecheckTest` (always); Gateway scenarios CR01–CR12 and `E30-CURRENT-POLICY-V1` in the opt-in
  `GatewayOrderedIngressE2ETest` with `-Dgoi.dataset=../contextual-availability-recheck-v1/targeted-dataset-v1.json`.
  Report: `Docs/ai-agent/BATCH10B5C_R_CONTEXTUAL_AVAILABILITY_RECHECK_REPORT.md`.

## Batch 10B.5C — Gateway route, ordered ingress and request supersession (development target, not production)

- **Gateway:** `api-gateway` routes `/api/agent/conversations[/**]` to `${AGENT_SERVICE_URI:http://127.0.0.1:8092}` with a
  route-specific 45 s response timeout (`AGENT_GATEWAY_RESPONSE_TIMEOUT_MS`; the global 20 s is unchanged). There is no
  Retry filter. `Authorization` is forwarded unchanged and `X-User-Id`/`X-User-Role` are stripped. Nothing else of the
  Agent is routed. The Agent still verifies JWT, Redis revocation/session generation, role and ownership itself
  (the Redis gap noted above was closed in 10B.5B-R).
- **Ordered ingress:** after authentication, DTO, ownership and revision checks, each `POST .../messages` gets a
  server-assigned per-conversation `ingressGeneration` (new additive response field). A newer valid message with the
  current `expectedRevision` supersedes an older *uncommitted* message: the older one returns `409 REQUEST_SUPERSEDED`
  and never commits. A turn that already committed is never rolled back, and the newer request then gets
  `409 STALE_REVISION`. Selections and confirmations keep `409 SESSION_BUSY`. The handoff wait is ≤ 5 s.
- **Clients:** discard `REQUEST_SUPERSEDED`; render only responses whose `revision` is newer than the one shown; reload
  instead of replaying a POST. Client disconnect is not propagated to a running turn. Single instance only.
- Tests: `OrderedIngressTest` (always), `CredentialLeakDetectorTest` (always), and the opt-in actual-Gateway suite
  `GatewayOrderedIngressE2ETest`: build the Gateway jar first (`mvn -o -B -ntp -pl api-gateway package`), then run
  with `CHECKINN_GATEWAY_E2E=true`. Report: `Docs/ai-agent/BATCH10B5C_GATEWAY_ORDERED_INGRESS_AND_E30_REPORT.md`.

## Batch 10B.5B — authenticated Public Agent API (development target, not production)

Synchronous HTTP API for authenticated application clients. Not routed by the Gateway yet (next batch); the service still
binds `127.0.0.1:8092`. Runtime defaults are unchanged: Agent OFF, model FAKE, Gemini live OFF. While the Agent is OFF every
Agent endpoint answers `503 AGENT_DISABLED` *after* authentication.

| Method | Path | Purpose |
| --- | --- | --- |
| POST | `/api/agent/conversations` | Create a conversation (server-generated ID; empty body or `{}` only) |
| GET | `/api/agent/conversations/{id}` | Owned conversation snapshot |
| POST | `/api/agent/conversations/{id}/messages` | `{ "message", "expectedRevision" }` → context-aware Vietnamese turn |
| POST | `/api/agent/conversations/{id}/selections` | `{ "expectedRevision", "reference" }` → select a backend-issued hotel/room reference |
| POST | `/api/agent/conversations/{id}/confirmations` | `{ "expectedRevision", "confirmationType": "OCCUPANCY", "occupancy": {adults, children, rooms} }` |

- Path is `/api/agent/**` because the Gateway already routes `/api/v1/**` to hotel-service.
- `Authorization: Bearer <SYNTHETIC_TEST_TOKEN>`: HS256 user access token from auth-service, verified locally with
  `jwt.secret` (`SECRET_KEY`). Startup fails if the secret is missing or shorter than 32 bytes. `sub` (user UUID) is the
  conversation owner; roles `CUSTOMER`/`OWNER`/`ADMIN` may chat, but access is owner-only (no admin bypass).
- **Known gap:** Redis token-revocation/session-generation checks used by other CheckInn services are not applied here
  yet (Redis is out of scope for 10B.5B). This must be closed before the API is exposed through the Gateway.
- Conversations are in-memory, single instance, 30 min idle TTL, 1000 global / 10 per owner, lost on restart.
- Contract, examples and evidence: `Docs/ai-agent/AI_AGENT_PUBLIC_API_CONTRACT_V1.md`,
  `Docs/ai-agent/BATCH10B5B_PUBLIC_AGENT_API_JWT_AND_CONVERSATION_OWNERSHIP_REPORT.md`, `Docs/ai-agent/public-agent-api-v1/`.
- Tests: `PublicAgentApiAcceptanceTest`, `PublicAgentApiDisabledTest`, `PublicAgentApiMutationSensitivityTest`,
  `AgentApiSecurityUnitTest` (synthetic tokens/users, loopback READ server, FAKE planner; `-Dpapi.out=<dir>` writes observations).

## Batch 10B.5A — offline synthetic evaluation

Status: **FULL_SYNTHETIC_AGENT_E2E_PARTIAL**. Context checkpoint40/40 scenarios and85/85 turns under a versioned exact monetary scorer and reviewed single-category oracle. Original strict37/40,81/85 remains preserved. Original main55/60,93/98; reviewed known-data replay59/60,97/98; fresh12/12,22/22. Historical26 PASS/13 FAIL/1 NOT_RUN, zero new regressions. Final offline package1361 tests PASS; green test audits do not imply complete business acceptance.

The natural selected-hotel room question uses the existing selected-target ROOMS authority. Missing-destination/group and invalid-price/code clarifications are more precise; no new tool/public route/authority exists. Defaults remain OFF/FAKE/liveOFF; no live key lookup/provider/domain/WRITE execution. All10 tools have adapter/internal scoped success coverage; context-entry Vietnamese cohorts cover A01–A05/A09. A06/A07/A08/A10 are not claimed Vietnamese routes.

The main/fresh numerical targets pass, but exhaustive final-response/filter and some authority/failure/timing matrix controls remain incomplete. E30/public/authenticated/real-domain/live evaluation remain NOT_RUN; D07/D08 unaccepted; D4 unresolved. Complete targeted synthetic qualification before API/JWT integration. [Batch report](../Docs/ai-agent/BATCH10B5A_FULL_SYNTHETIC_AGENT_E2E_AND_HISTORICAL_REMEDIATION_REPORT.md), [remaining scope](../Docs/ai-agent/AI_AGENT_FULL_SYNTHETIC_E2E_REMAINING_FAILURE_ANALYSIS_V1.md).

## Batch10B4D-QUALITY candidate

`vietnamese-semantic-v2` is a standalone development candidate. A v3 and B v1 retain their contracts and ordinary runtime compatibility; defaults remain OFF/FAKE/liveOFF. The v2 instruction defines action-specific combinations and full explicit-stay retention. Its flat schema adds field descriptions, keeping the same strict structural constraints. Java derives missing business slots and normalizes only exact reviewed destination labels/casing/NFC/whitespace or reviewed accentless aliases. Unknown spellings do not fuzzy-map. Every compiled value still requires independent utterance corroboration; model output never grants confirmation, target identity or execution authority.

The quality path recognizes literal invalid-calendar, reversed price/stay and invalid occupancy evidence only to admit an exact empty clarification. It never corrects those values or updates state. This behavior is local to the candidate evaluation; existing signed and ordinary paths keep their compatibility behavior. Discovery grammar accepts bounded natural search/politeness clauses while retaining unknown suffixes and unsupported filters.

Offline commands from `checkinn`:

```powershell
mvn -o -B -ntp -pl ai-agent-service package
java '-Dloader.main=com.example.aiagent.model.GeminiQualityEvaluation' -cp ai-agent-service/target/ai-agent-service-0.0.1-SNAPSHOT.jar org.springframework.boot.loader.launch.PropertiesLauncher --output-dir ai-agent-service/.local/new-explicitly-authorized-quality-campaign
```

Default invocation only writes a new preflight. The dedicated plan contains ten targeted diagnostics, the original eligible40 and twenty predeclared `FRESH_DEVELOPMENT_GENERALIZATION` samples. The evaluation clock is explicitly pinned to the original B40 clock; this is dated synthetic development evidence. `--live --phase DIAGNOSTIC|FROZEN40|FRESH` requires a new explicit authorization; all phases of one allowance use the same directory and unique `--segment` names. Existing campaign directories are sealed evidence, not reusable budgets. The existing local runner supplies the shared120 cap, phase ceilings20/40/20, fallback reserve20, rolling reservations, fixed model order and critical-stop behavior. Known previous same-day model attempts reduce remaining local RPD headroom; account-wide usage remains unverified and429 stops. No key is read by offline tests/preflight or replay.

Envelope replay without a provider or real credential lookup:

```powershell
java '-Dloader.main=com.example.aiagent.model.GeminiSemanticReplay' -cp ai-agent-service/target/ai-agent-service-0.0.1-SNAPSHOT.jar org.springframework.boot.loader.launch.PropertiesLauncher ai-agent-service/.local/batch10b4d-final/segment-03-b40.json ai-agent-service/.local/new-b1-replay.json
```

This replays actual retained envelopes through an in-memory exchange and the real SDK, preserving original text, expected outcomes and clock. Replay is backend evidence, not new Gemini quality. See the [quality report](../Docs/ai-agent/BATCH10B4D_QUALITY_SEMANTIC_CONSISTENCY_AND_NLU_IMPROVEMENT_REPORT.md), [consistency decisions](../Docs/ai-agent/VIETNAMESE_SEMANTIC_CONSISTENCY_FIX_V2.md) and [versioned evidence](../Docs/ai-agent/semantic-quality-v2/). D07/D08, authenticated E30 ingress and FULL_AGENT_E2E remain outside this batch.

## Batch10B4D-FINAL local evaluation

The latest local synthetic workflow uses explicit developer authorization and the existing backend `GEMINI_API_KEY`; it requires no signed approval. Historical signed-tool instructions above describe separate paths. Ordinary defaults remain OFF/FAKE/liveOFF. These standalone commands invoke no domain clients, database or frontend.

From `checkinn`, offline verification:

```powershell
mvn -o -B -ntp -pl ai-agent-service package
```

From `ai-agent-service`, replay retained actual synthetic responses into a **new** file (no provider/key lookup):

```powershell
java '-Dloader.main=com.example.aiagent.model.GeminiHistoricalReplay' -cp target/ai-agent-service-0.0.1-SNAPSHOT.jar org.springframework.boot.loader.launch.PropertiesLauncher ../Docs/ai-agent/semantic-extraction-fix-v1/baseline40-observations-v1.json .local/replay-review-v1.json
```

Offline full-plan preflight, then fixed-primary B40 evaluation (omitting `--fallback` never switches models):

```powershell
java '-Dloader.main=com.example.aiagent.model.GeminiLocalFallbackEvaluation' -cp target/ai-agent-service-0.0.1-SNAPSHOT.jar org.springframework.boot.loader.launch.PropertiesLauncher --output-dir .local/new-authorized-evaluation
java '-Dloader.main=com.example.aiagent.model.GeminiLocalFallbackEvaluation' -cp target/ai-agent-service-0.0.1-SNAPSHOT.jar org.springframework.boot.loader.launch.PropertiesLauncher --live --phase B40 --output-dir .local/new-authorized-evaluation
```

For a separately authorized local fallback campaign, add `--fallback`. The only order is3.5 Lite→3.1 Lite→2.5 Lite→2.5 Flash; reverify quota/eligibility for the new campaign. `--phase` accepts TECHNICAL/REMAINING_A/B_DIAGNOSTIC/B40/SUPPLEMENTAL or ALL. Default is offline; no arbitrary model, endpoint, prompt or dataset argument is accepted.

Distinct planned phases within one allowance use the **same directory** and a new identity, such as `--segment segment-03-b40`. The CLI imports counters/model availability/earliest deadline from immutable sibling records. A stopped segment cannot reopen. After investigating/fixing a known400, a separately planned reserve probe can use `--phase MODEL_VERIFICATION --recheck-primary --segment segment-01-model-verification`; it is not an automatic retry of the failed sample. Never use another directory or rename a phase to replenish this batch's120 attempts, phase limits or quota. Quota/credential/safety/unknown-in-flight stops cannot continue through a new segment.

Each `responses/ATT-NNN.json` is an actual synthetic provider envelope. The segment JSON separates actualExtractionText, semanticProposal, compiledExtraction and pipeline. `providerErrorBody` retains bounded, sanitized error evidence; headers/credentials are never persisted. Inspect attempt/model/status before diagnosing schema, semantic or provider failure. Do not copy private environment files or real business data into this path.

Offline analysis from `checkinn`:

```powershell
python Docs/ai-agent/semantic-corroboration-final-v1/analyze.py
```

See [final report](../Docs/ai-agent/BATCH10B4D_FINAL_SEMANTIC_CORROBORATION_AND_MODEL_FALLBACK_REPORT.md), [fallback design](../Docs/ai-agent/GEMINI_MODEL_FALLBACK_DESIGN_V1.md), [corroboration rules](../Docs/ai-agent/VIETNAMESE_SEMANTIC_CORROBORATION_FIX_V1.md) and [A/B v2](../Docs/ai-agent/VIETNAMESE_NLU_CONTRACT_AB_COMPARISON_V2.md). Model-specific quality, logical availability, actual HTTP attempts, paired outcomes, usage/latency and replay are separate machine evidence. Mock fallback tests and mixed-model availability are not fixed-model NLU quality/live recovery.


A separately planned, fixed allowlisted-model reserve verification can use `--phase MODEL_VERIFICATION --verification-model gemini-2.5-flash-lite --segment segment-05-model-verification` (without `--fallback`). The optional `--verification-protocol vietnamese-extraction-compact-v3` selects the frozen A contract; default is semantic-v1. Only those two contracts and the four typed model IDs are accepted. Such probes consume the same aggregate/model/reserve limits, retain every failure, and never replace primary observations. All original batch directories/segments are sealed evidence; do not rerun these examples as a continuation of the finished allowance.

## Batch 10B.4C operator setup and preflight recheck

**OPERATOR_SETUP_PREFLIGHT_AWAITING_OPERATOR**. Offline baseline943/final953 tests PASS, historical23/16/0/1 unchanged. A separate operator-only PropertiesLauncher main `GeminiInitialSmokeOperator` now provides a practical future initial-smoke path through existing signed v2/allocation/session/process/wire gates; default invocation denies.10 focused guarded tests use test-owned keys/sentinels/mock HTTP only. No ordinary Agent configuration changed.

[Exact fixture/request review and evidence](../Docs/ai-agent/BATCH10B4C_OPERATOR_SETUP_AND_PREFLIGHT_RECHECK_REPORT.md), [consolidated operator actions and future command](../Docs/ai-agent/GEMINI_INITIAL_SMOKE_OPERATOR_ACTIONS.md). Account/billing/quota/privacy evidence, independent fixture approval, actual trust root/persistent journal and fresh signature/read-only preflight remain operator prerequisites. Gemini live attempts0; actual credential reads0; real domain calls0. Separate explicit live authorization is still required.

## Batch 10B.4C-LIVE-AUTHORIZATION-OFFLINE-COMPLETION

**AUTHORIZATION_OFFLINE_COMPLETION_DONE / READY_FOR_OPERATOR_SETUP_AND_PREFLIGHT_RECHECK**, within single-machine trusted-filesystem synthetic extraction scope. Allocation-bound signed smoke sequences now execute VEX1-01/02/03 in one session without changing run3/process9 caps. Signed campaign-v1 binds exact reviewed oracle/dataset/sample/context/request identities; integrated runner supports30/60/100/200 fully mocked requests, continuation for ordinary semantic failure, strict critical stops and immutable result ingestion.

Shared allocation reserves whole signed envelopes under an OS lock, retains consumption across JVMs/restarts and seals uncertain/crashed state. Existing campaign tombstones never resume. Ordinary Agent budgets/FAKE-only extraction, feature defaults and legacy smoke restrictions remain unchanged. No live request, actual credential lookup, domain call or production grant occurred.

[Completion report](../Docs/ai-agent/BATCH10B4C_LIVE_AUTHORIZATION_OFFLINE_COMPLETION_REPORT.md), [operator setup/dry-run guide](../Docs/ai-agent/GEMINI_LIVE_OPERATOR_SETUP_GUIDE.md), [candidate technical review](../Docs/ai-agent/VIETNAMESE_NLU_CANDIDATE_REVIEW.md). Offline operator tool has template/bind-scope/canonicalize/envelope/verify only; no execute command or key-environment lookup. TRUST_ROOT_PROVISIONING_REQUIRED, BILLING_QUOTA_UNVERIFIED and INDEPENDENT_ORACLE_REVIEW_REQUIRED remain; actual schema/NLU/D07/D08/production acceptance is unproven. No automatic live transition.

## Batch 10B.4C-LIVE-AUTHORIZATION-OFFLINE

**AUTHORIZATION_OFFLINE_PARTIAL**. Package-private Ed25519 approval verification and an explicit initial-smoke gate now bind trusted issuer/key ID, evidence references, exact fixture/request identities, limits and journal before shared process reservation and lazy credential/transport lookup. No trust root or real approval is provisioned. No new bean/CLI/public endpoint or environment lookup; feature defaults and ordinary/legacy smoke caps remain unchanged.

Separate offline campaign accounting/journal is tested through200 requests with concurrency1/retry0; it has no live dispatch. Signed campaign/sample grants, durable shared account allocation and expanded runner integration remain incomplete. Existing campaign journals never resume after restart. The new60-fixture candidate pack and scorer are proposals pending independent oracle review, not model-quality evidence. See [implementation/status report](../Docs/ai-agent/BATCH10B4C_LIVE_AUTHORIZATION_OFFLINE_REPORT.md) and [evaluation plan](../Docs/ai-agent/VIETNAMESE_NLU_LIVE_EVALUATION_PLAN.md). No live execution is authorized or performed by this checkpoint.

## Batch 10B.4C-LIVE-UNBLOCK-OFFLINE

Dedicated package-private Gemini extraction protocol/session/journal/smoke components now support an entirely mocked synthetic extraction pipeline. See [implementation, measurements and remaining live gates](../Docs/ai-agent/BATCH10B4C_LIVE_UNBLOCK_OFFLINE_REPORT.md). Canonical compact JSON keeps the original instruction and every backend schema/validation/provenance constraint: all20 pinned candidates fit the existing16384 input estimate cap and1024 output ceiling. Proposed initial subset is VEX1-01/02/03, at most3 requests; no operator approval implied.

Status is **OFFLINE_UNBLOCK_DONE / INTERNAL_TEST_ONLY; TRUSTED_ISSUER_NOT_INTEGRATED**. Default verifier denies; no bean, public endpoint, CLI, environment key lookup, default external transport or live activation is added. Capabilities are fixture/request/schema/model/session/thread bound and one-shot. Separate review-bound CREATE_NEW journals reserve before dispatch and never resume any existing/uncertain session. Journal files require a trusted persistent operator directory; local session tombstones do not establish account-wide quota controls. Existing Agent entry remains FAKE-only, old smoke grants/journals remain separate, defaults OFF/FAKE/liveOFF. BILLING_QUOTA_UNVERIFIED and REAL_MODEL_SCHEMA_ACCEPTANCE_NOT_RUN remain live prerequisites. Do not wire a real key/transport or execute a live batch without separate reviewed issuer integration and explicit operator authorization.

Offline regression: `mvn -o -B -ntp -pl ai-agent-service package`. New `GeminiExtractionUnblockTest` uses fake verifier/HTTP, a literal noncredential sentinel and temporary journals under socket/key-lookup guards. Generated `target/extraction-request-measurements.json` contains exact per-fixture sizes and hashes; no real payload or provider response journal. Historical E01-E40 remains a separate unchanged evaluation.

# Batch 10B.4C-OFFLINE: Vietnamese extraction

Internal `AgentOrchestrator.turnVietnameseWithLlm(conversationId, expectedRevision, message, cancelled)` executes a bounded extraction request through the existing `LlmProviderAdapter`, then strict JSON/provenance corroboration, existing criteria/state routing, PolicyExecutor and GroundingGate. It uses one session lease and one TurnBudget for extraction and READ orchestration. `turnVietnamese(...)` remains the deterministic compatibility path.

This entry point is **FAKE-only** and returns DISABLED without a provider call when the feature is OFF or the configured provider is not FAKE. It does not grant generic requests access to Gemini's synthetic-only transport. No public chat endpoint or new tool exists. Repository feature/live flags remain OFF.

The closed protocol is [`vietnamese-extraction.schema.json`](src/main/resources/nlu/vietnamese-extraction.schema.json): intent/criteria, bounded literal target/comparison expression, missing slots and inferred-field hints. Model fields retain MODEL_PROPOSED provenance. Only an independent literal parser can establish explicit chat values; model labels cannot confirm occupancy. Unsupported or unconsumed constraints clarify atomically; invalid/forged proposals fail without domain HTTP. Finite equivalences cover chỗ nghỉ, explicit shared-year intervals, selected room questions and price/review comparison wording. This is conservative proposal corroboration, not unrestricted Vietnamese semantic understanding.

Offline tests: `mvn -o -B -ntp -pl ai-agent-service package`; supplemental suite: `-Dtest=LlmVietnameseOfflineTest test`. Synthetic fake proposals and loopback backend-shaped fixtures only; historical E01–E40 remains a separate pinned evaluation. See [offline implementation evidence and live blockers](../Docs/ai-agent/BATCH10B4C_OFFLINE_REPORT.md). No real-model accuracy, D07/D08 acceptance or production readiness is claimed. Earlier sections describe previous checkpoints.

## Batch 10B.4B-DECISIONS — current internal checkpoint

**D1/D2/D3 implementation DONE offline; trusted UI confirmation INTERNAL_ONLY.** Final package: **592 tests PASS**, including **79 approved-policy supplemental tests**. Original historical evaluation: **23 PASS /16 FAIL /0 NOT_APPLICABLE /1 NOT_RUN**; E03 improved, no baseline PASS regressions. See [decisions report, security limits and full before/after matrix](../Docs/ai-agent/BATCH10B4B_DECISIONS_REPORT.md). No production readiness or 10B.4C rollout.

Vietnamese hotel discovery with a valid destination and no supplied dates/occupancy can automatically BROWSE after parsing/criteria validation. It explains reference/base price, unknown dated availability and no hold/booking. Partial/invalid dates, availability, selected/detail/WRITE requests and unsupported constraints never downgrade to browse. Undated inclusive base-price filters are retained. Explicit “giá tham khảo dưới X” uses an internal exclusive predicate over a freshly read bounded page, with inclusive maxPrice=X sent to A01; no rounding/subtract-one conversion, inferred stay or pagination sweep. Results describe only that page; an empty filtered page is not proof the whole catalog has no match.

`ResultSetReferences` keeps at most5 hotel identities/display ordinals from actually rendered validated A01 cards for at most5minutes in the existing session state. Criteria changes invalidate them; comparisons do not extend their lifetime. This identity lifetime does not change the30s fact freshness or prohibition on prior-turn A01/A05 inventory. Conversational comparisons resolve exact trusted pairs, refresh A01 with the same criteria and both A02 details through the existing PolicyExecutor/shared budget (3proposals/2rounds/3HTTP, no model calls), then render only fresh matched evidence. A02 detail prices never impersonate A01 offer prices. Partial outages retain verified data only; absent prices/reviews remain unknown, no final-price/hold claim. Expired/ambiguous/unissued bindings ask for a new search/selection. Room-pair/fuzzy-name/general recommendation contracts remain unsupported.

`TrustedCriteriaConfirmation` has no public constructor/factory/JSON ingress. Its package-private explicit internal action factory and `AgentOrchestrator.confirmCriteria` form a server-adapter seam, bound to an existing session snapshot and expected state/criteria revisions. Complete occupancy, allowed fields/domain bounds, explicit source/action identity, <30s action freshness, monotonic action time, bounded replay receipts (max32, fail closed), session expiry and the existing exclusive lease are enforced before one state commit. Model-proposed fields and client `trusted/confirmed` booleans cannot mint authority. No authenticated UI sender/ownership integration is implemented; local session binding is not authenticated user ownership. Material criteria changes still require fresh evidence/reselection. Chat full counts retain USER_CONFIRMED; missing/ambiguous counts never default.

Run from backend root: `mvn -o -B -ntp -pl ai-agent-service package`. Historical original fixtures/SHA/hard assertions are unchanged; the accounting test is not40/40 acceptance. SELECTED fixtures without occupancy provenance still fail; E27/E28 original old-context expectations conflict with fresh-only comparison. E30 remains NOT_RUN, with no superseding turn/delivery ordering implemented. Feature OFF /FAKE /Gemini live OFF, all budgets and retry0 remain unchanged. Gemini live attempts0; real Gateway/domain/Supabase calls0; only synthetic loopback tests, no public ingress or WRITE tools. Earlier sections below describe prior checkpoints.

## Batch 10B.4B-CONTRACT — internal READ contracts

**PARTIAL; no 10B.4C/live rollout.** See [contract reconciliation and per-case evidence](../Docs/ai-agent/BATCH10B4B_CONTRACT_REPORT.md). Earlier checkpoint totals below remain historical.

`AgentOrchestrator.selectTarget(conversationId, expectedRevision, evidenceId, type, ordinal)` is an internal trusted-application event, with the existing exclusive lease and optimistic revision. It resolves identities only from current session A02/A03/A04 projections, never model/text IDs. Selection expires with the source evidence (at most30s), is invalidated by criteria changes, and rechecks session/evidence scope. A01/A05 prior-turn inventory remains ineligible. There is no selection endpoint or implemented frontend sender, authenticated ingress, second state store or durable ownership guarantee.

Deterministic complete READ clauses route selected hotel detail, room listing/detail, availability and reviews through existing tools. Missing/expired selection asks without model/HTTP. Availability still needs explicit confirmed occupancy and valid dates. Explicit reference-price browse is supported without asserting availability; ordinary undated SEARCH still asks for dates. Confirmed-stay wording reuses only the existing criteria/provenance.

`Result.semantics()` adds internal typed ANSWER/EMPTY/CLARIFICATION/REFUSED/UNAVAILABLE/PARTIAL/POLICY_STOP metadata and bounded error enums. HTTP504 and local tool deadline differ; errors never become hotel evidence. Existing Result constructor/accessors remain available. Fresh failed reads invalidate older same-tool/argument successes; no implicit success fallback. `ReadComparison` compares exactly two offers in one current A01 record, same turn/revision/stay/quantity, retaining null ratings for zero reviews. It is a Java contract seam, not an implemented conversational multi-hotel fanout or permission to reuse prior-turn inventory. PARTIAL metadata is implemented; end-to-end partial multi-hotel comparison remains deferred.

Offline checks from backend root:

```powershell
mvn -o -B -ntp -pl ai-agent-service '-Dtest=ReadContractTest,ReadFailureContractTest,HistoricalEvaluationTest' test
mvn -o -B -ntp -pl ai-agent-service package
```

Tests use fake providers and synthetic loopback fixtures only. Original historical JSON/SHA/expectations/hard assertions are preserved; newly automated semantic checks follow original answer/forbidden-behavior rubrics. The accounting JUnit result is separate from40-case acceptance. Gzip remains prohibited and maps to invalid response before decompression; an identity response over the existing cap maps to response too large. Feature OFF /FAKE /live OFF defaults and all budgets remain unchanged.

## Batch 10B.4B-FIX — current offline checkpoint

**PARTIAL**: conversation clarification and deterministic grammar expanded; all40 historical cases accounted for with their original expectations. Full Maven regression **476 passed**, but historical evaluation **14 PASS /25 FAIL /0 NOT_APPLICABLE /1 NOT_RUN**. Maven success is not40-case acceptance. See [FIX report and complete matrix](../Docs/ai-agent/BATCH10B4B_FIX_REPORT.md).

Questions now identify missing date/occupancy members and explain why the related group must be resent. Date/occupancy replacement validation, USER_PROVIDED vs USER_CONFIRMED, optimistic revision, exclusive lease and TTL are unchanged. Increment requests ask for explicit totals; mixed ambiguous input commits no criteria changes and says so. No pending store was introduced.

Grammar adds bounded Vietnamese number words, compound money (`một triệu rưỡi`, `một triệu năm trăm nghìn`), full word dates with explicit year, optional `ngày`, check-in/check-out labels and shared-year interval notation. Weekend/month ambiguity still asks. `DestinationLabels` supports an immutable trusted label snapshot (max200, no IDs); defaults retain the original8 labels. The internal orchestrator uses those defaults. An arbitrary explicit destination may be supplied as a quoted query (`ở "Cần Thơ"`), never as a fabricated catalog identity. Live catalog fetching/fuzzy matching is absent. Amenities/near-sea/sort without an exact supported evidence mapping still clarify; no guessed code or discarded constraint.

Run from backend root:

```powershell
mvn -o -B -ntp -pl ai-agent-service '-Dtest=VietnameseGrammarFixTest,VietnameseConversationFixTest' test
mvn -o -B -ntp -pl ai-agent-service '-Dtest=HistoricalEvaluationTest' test
mvn -o -B -ntp -pl ai-agent-service package
```

The historical audit checks a pinned byte-equivalent copy of the10A JSON block (line endings normalized) and writes `ai-agent-service/target/historical-evaluation-results.json`. It executes original inputs/contexts/fixtures through internal NLU, records unmet assertions as FAIL, and labels unsupported scenarios NOT_RUN. Its one JUnit accounting/safety test passing does **not** mean all historical cases passed. No original manifest expectation is changed; no typed-request shortcut substitutes for a missing NLU intent. E30's concurrent delivery event scenario remains NOT_RUN. Historical selected-target/compare/error-response gaps remain visible.

Feature OFF /providerFAKE /Gemini liveOFF defaults and all budgets are unchanged. No key, Internet, real Gateway/domain/Supabase, Config Server, smoke journal, public ingress or WRITE is used. These changes do not authorize Batch10B.4C or a live rollout. Older sections below describe their respective checkpoints.

## Batch 10B.4B internal Vietnamese NLU

`AgentOrchestrator.turnVietnamese(conversationId, expectedRevision, message, cancelled)` is a Java-only testing entry point. It runs a conservative deterministic parser inside the existing exclusive session lease and shared turn deadline, validates through `SearchCriteriaState`, then uses the unchanged PolicyExecutor/READ registry/GroundingGate path. Existing `turn(Request)` remains compatible. No separate session state, extraction model call, controller, authenticated ingress or frontend was added.

Supported grammar: accent/case/whitespace normalization; eight literal city-name queries; quoted hotel names; full civil dates `dd/MM/yyyy` or `ngày d tháng M năm yyyy`; server-clock `ngày mai`; explicit adults/children/rooms (digits and một/hai/ba); inclusive VND price ranges with explicit per-night units; stars; destination replacement and explicit location/name/price/star clears. Unsupported or ambiguous constraints ask in Vietnamese before model/tools. Amenities/near-sea/sort require catalog/semantic evidence and are not converted into invented codes. Strict “dưới” prices ask for an inclusive maximum because domain maxPrice is inclusive. Increments ask for total occupancy. Unknown words are not silently dropped. This finite grammar is not general Vietnamese accuracy evidence.

Typed proposal distinguishes absent fields from CLEAR and REPLACE, and EXPLICIT_USER from MODEL_PROPOSED. The strict offline JSON protocol is documented by `src/main/resources/nlu/extraction-proposal.schema.json`; `ExtractionProposal.parseModelJson` rejects malformed/duplicate/unknown fields, invalid values and IDs. It is a fake-protocol test seam, not an executable LLM extraction path. Only deterministic explicit output can enter the NLU execution patch. Raw NLU text is not sent to the downstream provider or persisted in history.

Feature flags remain `AGENT_ENABLED=false`, `AGENT_PROVIDER=FAKE`, `AGENT_GEMINI_LIVE_ENABLED=false`. There is no new enable flag or startup task. For internal synthetic tests only, fixtures construct enabled FAKE properties and loopback tools. Do not use the sealed Gemini debug session.

From backend root:

```powershell
mvn -o -B -ntp -pl ai-agent-service '-Dtest=VietnameseNluTest,OrchestrationTest' test
mvn -o -B -ntp -pl ai-agent-service package
```

No API key, Internet, real Gateway, Supabase, Docker or domain service is needed. [Batch report and evaluation matrix](../Docs/ai-agent/BATCH10B4B_VIETNAMESE_NLU_INTEGRATION_REPORT.md) describes exact evidence and limitations. Earlier checkpoints below remain historical.

> Current checkpoint **10B.4A: Gemini provider integration DONE offline**, feature OFF, provider FAKE, Gemini live OFF by default. [Report](../Docs/ai-agent/BATCH10B4A_GEMINI_PROVIDER_INTEGRATION_REPORT.md) is current; descriptions below of absent adapters/fake-only startup are historical checkpoints. No live smoke/real Gateway/10B.4B/ingress/FE rollout.

## Authorized debug session (10B.4A-LIVE-DIAG-AUTO)

The debug CLI remains separate from production. Only `--execute-debug-synthetic` uses the session journal, holding an exclusive file lock for the complete invocation. Fixed session state is `ai-agent-service/.local/gemini-diag-auto-20261123/session.journal` relative to the backend working directory; `.local` is already Git-ignored. A one-time `--init-debug-session` creates the directory/file exclusively; it never overwrites/resets existing state. Do not delete, relocate or restore older state to recover budget. No configurable session ID or automatic initialization on execution.

Each invocation still executes at most one fixed evidence-empty-v1 request through the existing first-call permit, exact8192/128 envelope and10s timeout. It appends/fsyncs a nonrefundableUSD0.008576 reservation before transport and appends/fsyncs only bounded scalar outcomes afterward. At most5 new reservations (maximumUSD0.042880, belowUSD0.06), concurrency1 across JVMs. The prior operator-reported attempt is retained separately in the header and is never an unused credit. Missing/truncated/oversized/pending/crash state or another owner fails closed. SUCCESS, quota, safety, synthetic-boundary, unknown-usage and budget stop outcomes seal further reservation. The successful session recorded in the report is closed; do not initialize another session to continue it.

Diagnostics now identify first failing pipeline stage, sanitized fixed error code, envelope root type, candidate part count/content presence and signature presence boolean; signature/text/headers are never printed or persisted. The exact reviewed model's documented thoughtSignature (bounded opaque string) and false thought metadata are handled separately from one required content field. True thought content, unknown metadata, malformed signatures and unsupported parts still fail closed. Final selection/schema/GroundingGate are unchanged. Other models retain prior raw-part validation.

This journal protects cooperative local runs and process crashes; it is not a provider billing cap or protection against an operator deliberately deleting/tampering with local state. No automatic retry/loop/model fallback/provider key probe. Review offline evidence before any later authorized attempt; stop on429. [Current debug evidence](../Docs/ai-agent/BATCH10B4A_LIVE_DIAG_AUTO_REPORT.md).

> Current checkpoint: **10B.3 internal fake orchestration implemented**. Earlier skeleton/adapter-only descriptions below are historical. See [10B.3 evidence](../Docs/ai-agent/BATCH10B3_ORCHESTRATION_POLICY_REPORT.md).

## Fixed first-call acceptance (10B.4A-LIVE-FIX)

`GeminiSyntheticSmoke` is a standalone non-web CLI, not the ordinary `AiAgentApplication` Spring Boot main. No startup runner, controller or scheduler was added. A key set in one IntelliJ Run Configuration is not evidence that another configuration/terminal/Maven JVM receives it. Private IDE settings are not inspected or edited by this workflow.

Create a separate **Application** Run Configuration locally with main `com.example.aiagent.model.GeminiSyntheticSmoke`, Java21, classpath module `ai-agent-service`, working directory the backend root. Supply the existing secret locally using the operator's environment/secret injection mechanism; configurations do not automatically share each other's environment. Do not store the key in shared project configuration, VM/program arguments, source or reports. Keep program arguments **empty** for preflight. Confirm the boolean presence in this exact JVM. Never run the normal application to trigger a smoke call.

The following nonsecret VM properties describe the reviewed envelope and evidence categories, not automatic verification. Configure only after reviewing supporting evidence; defaults remain off. No project configuration is changed to install these values:

```text
-Dcheckinn.agent.enabled=true
-Dcheckinn.agent.provider=GEMINI
-Dcheckinn.agent.model-id=gemini-3.5-flash-lite
-Dcheckinn.gemini.live-enabled=true
-Dcheckinn.gemini.synthetic-only=true
-Dcheckinn.gemini.reviewed-model-id=gemini-3.5-flash-lite
-Dcheckinn.gemini.model-verification=VERIFIED
-Dcheckinn.gemini.account-region-free-tier-verification=OPERATOR_CONFIRMED
-Dcheckinn.gemini.data-terms-verification=OPERATOR_CONFIRMED
-Dcheckinn.gemini.quota-billing-verification=OPERATOR_CONFIRMED
-Dcheckinn.gemini.transport-acceptance=NOT_VERIFIED
-Dcheckinn.gemini.max-input-tokens=8192
-Dcheckinn.gemini.max-output-tokens=128
-Dcheckinn.gemini.max-run-requests=1
-Dcheckinn.gemini.max-process-requests=1
-Dcheckinn.gemini.max-concurrent-requests=1
-Dcheckinn.gemini.max-exposure-usd=0.01
-Dcheckinn.gemini.input-usd-per-million-upper-bound=1
-Dcheckinn.gemini.output-usd-per-million-upper-bound=3
-Dcheckinn.gemini-smoke.offline-transport-safety=OFFLINE_TRANSPORT_SAFETY_VERIFIED
-Dcheckinn.gemini-smoke.first-call=FIRST_CALL_AUTHORIZED
-Dcheckinn.gemini-smoke.no-paid-billing=OPERATOR_CONFIRMED
-Dcheckinn.gemini-smoke.exclusive-quota=OPERATOR_CONFIRMED
```

Model-verification means reviewed public model/wire compatibility here, not authenticated project entitlement. Verify applicable account/execution region before configuring the combined account-region-Free-Tier confirmation. `First-call local gates=PASS` checks local nonsecret configuration only. Missing/invalid key is rejected before transport; key presence is not key validity. Provider timeout remains default10s or lower caller deadline, turn<=30s; no retry/fallback/cap increase. Reservation$0.008576 fits$0.01 at reviewed upper rates; recheck pricing before any future run. Local ledgers do not coordinate other processes or survive restart.

Only a later authorized execution uses the literal program argument `--execute-fixed-synthetic`. This fix batch runs preflight only. The harness mints a private-constructor permit bound to exact model, fixed `evidence-empty-v1` request identity and thread. It cannot select another fixture; repeated/copy/cross-thread/generic calls fail. Production CLI has an atomic one-execution latch plus shared JVM budget capped1. First-call configuration does not enable the ordinary provider factory/orchestrator. Transport remains NOT_VERIFIED before the attempt; only received HTTP status produces the diagnostic `LIVE_TRANSPORT_OBSERVED`, which is an observation, not automatically persisted verification.

Pinned SDK1.17.0 emits candidateCount1. For this exact model only, the guarded HTTP boundary accepts the exact fixed SDK request shape/content/schema/cap, removes only candidateCount and reconstructs the request with unchanged URL/method/headers. Other models pass unchanged. Added/unknown parameters, tools, altered content/schema/caps, duplicate JSON or wrong endpoint fail closed. No SDK fork/upgrade and no arbitrary JSON rewrite. Output128 may still truncate; MAX_TOKENS remains failure, never a reason to retry/increase the cap.

Execution prints bounded scalar diagnostics: exact model/fixture, transport attempt count (not proof bytes reached Google), retries0, typed category, HTTP status class when observed, HTTP acceptance (200 only, not entitlement proof), grounding PASS/FAIL/NOT_RUN, usage or null when unknown, allowlisted finish reason, monotonic run latency and retained budget reservation. No raw prompts/completions/bodies/headers/keys. Unknown usage and errors fail closed; CLI exits2 for a reported failed execution. Stop after the first outcome, including timeout/400/403/404/429/500/malformed. Never rerun automatically.

## Gemini synthetic-only pilot

Java21/Boot3.3.4/LangChain4j1.17.0 retained, no dependency upgrade. `GeminiLlmProviderAdapter` uses real SDK with injectable internal HTTP SPI and explicit retries0. Apache transport has fixed Google HTTPS destination, no redirects/cookies/auth forwarding/compression, bounded body/deadline and request cancellation. Only trusted compile-time fixtures can mint a single-use identity/thread-bound grant. Normal `generate(ChatRequest, CallControl)` denies all generic user/state/backend requests, including copied fixture content or `synthetic=true`. No public endpoint and no real domain tools in the smoke harness.

Environment defaults: `AGENT_ENABLED=false`, `AGENT_PROVIDER=FAKE`, `AGENT_GEMINI_LIVE_ENABLED=false`; `GEMINI_MODEL_ID` has no Gemini default (`fake-v1` only supports FAKE). API key comes solely from environment variable named by `checkinn.agent.api-key-environment-variable` (default `GEMINI_API_KEY`). Key presence never enables live. No key values in YAML/arguments/preflight/logs.

Separate `checkinn.gemini` properties (strict binding; corresponding `AGENT_GEMINI_*` variables are listed in application.yml): live-enabled, synthetic-only; reviewed-model-id equal to exact selected model. The normal provider factory still requires model/account/data/quota/transport VERIFIED and never consumes first-call permission. Defaults are false/blank/NOT_VERIFIED. Do not set VERIFIED merely to make startup succeed. The CLI-only first-call path below distinguishes operator confirmations from offline review and live observations. FAKE needs no key or Gemini setup.

Required provider caps default0 (invalid for live): max-input-tokens1024..16384, max-output-tokens1..1024, max-run-requests1..3, max-process-requests>=run cap and<=9, max-concurrent-requests exactly1, max-exposure-usd positive<=1. Required positive input/output-usd-per-million-upper-bound<=1000 must conservatively cover the selected model including billed thinking. No pricing values are supplied by default. These bounds are safeguards, not a provider quote or approved financial allocation. Fixed smoke run uses exactly1 request regardless of a higher allowed cap. Process requests/exposure are shared across production adapter instances and never refunded/reset within a JVM; restarts/other processes/clients still require external controls.

Input admission estimates `2 × full serialized request UTF-8 bytes + 1024`; it is not tokenizer usage. No implicit countTokens call. Output maxTokens sent to SDK; actual prompt/candidate/total usage required and checked, including total-minus-input against output cap. Unknown usage/quota/over-cap stops the process ledger. Never claim guaranteed zero cost from local counters or generic Free Tier documentation.

Gemini tool proposals and strict evidence-selection requests are separate phases: up to2 proposal calls, final available call JSON-only; no fourth call, no tool execution in final phase. Server validators/PolicyExecutor/GroundingGate remain authoritative. All10 registry specs serialize through a pinned SDK dialect bridge; tool bounds/format/pattern are enforced server-side. Grounding raw root schema retains maxItems/additionalProperties. Combined tools+JSON schema is rejected rather than guessed supported. Fake provider protocol/regressions remain available.

Build/test from backend root: `mvn -o -B -ntp -pl ai-agent-service package`. Tests use fake SPI or synthetic loopback sockets only, no API key/Internet/DB/Docker. Google TLS/account/quota verification is NOT_RUN. Default production main remains AiAgentApplication.

For a **preflight-only** summary after packaging (no provider construction/call):

```powershell
java '-Dloader.main=com.example.aiagent.model.GeminiSyntheticSmoke' -cp ai-agent-service/target/ai-agent-service-0.0.1-SNAPSHOT.jar org.springframework.boot.loader.launch.PropertiesLauncher
```

The separate CLI accepts only the optional literal `--execute-fixed-synthetic`, which is a future manual live action and was NOT run in10B.4A. It always prints model, fixed fixture `evidence-empty-v1`, fixed1/run/process counts, token/exposure caps, flags and verification statuses before attempting execution, never the key or completion. Live execution refuses unresolved gates. Do not mark account/region/free-tier/privacy/billing/transport VERIFIED without reviewed evidence. No scheduler, arbitrary prompt/fixture CLI parameter, domain tool or retry/fallback. Generic application orchestration remains unable to authorize live requests even when the provider initializes.

Preflight also prints the sanitized reviewed model, concurrency cap and PASS/FAIL local gates, including whether one reservation fits the exposure cap. It now resolves the configured environment variable only to print `GEMINI_API_KEY_PRESENT=true/false`; it never imports `.env` or tests the key with Google. Exit0 in preflight-only mode means the summary ran, not live readiness. External confirmation values are attestations, not authenticated account verification. See [live fix review](../Docs/ai-agent/BATCH10B4A_LIVE_FIX_REPORT.md).

## Internal orchestration 10B.3

`AgentOrchestrator.turn(Request)` is a Java-only local-testing boundary, not a public chat API. Caller supplies explicit intent/targets and typed criteria patch with provenance; natural-language extraction and authenticated ingress are deferred. `SEARCH` clarifies missing destination/dates/confirmed occupancy. `BROWSE` admits undated catalog requests only without stay/price/occupancy criteria. Model proposals pass only through `PolicyExecutor.executeRound`; tools run sequentially, no retry/fallback/framework callbacks. Final model JSON selects existing evidence IDs only; deterministic code renders base price/availability observations/general cancellation facts, rejecting arbitrary prose and fabricated claims.

In-memory `ConversationStore` has optimistic expected revision + exclusive session leases, idle TTL30m, cap1000; stores recent8 intent/answer summaries, structured criteria and bounded24 projected evidence. More than8 user turns work; no durable full history or restart recovery. Criteria updates invalidate old-revision evidence; occupancy/date/location group replacement avoids carrying unstated old slots. Occupancy requires USER_CONFIRMED; model proposals cannot confirm it. Invalid criteria do not commit; failed/cancelled turns commit valid user updates + safe summary, discarding newly obtained evidence. No raw user prose/model responses/tool transcripts are stored in recent history; structured destination/name/filter values remain state data for local synthetic testing.

Turn hard caps:30s,3model calls,6proposals,6actual HTTP attempts including failure,2tool rounds; each tool≤10s and remaining turn, zero retries. Counts never reset within a turn. Proposal-batch rejection is all-or-nothing before HTTP. Adapter attempt ledger remains the counter source. Evidence must match revision and local30s freshness; availability/search is never reused across turns. Timeout polling cancels requests/futures; a noncooperative injected provider may finish CPU/blocking work later, bounded by two daemon workers/no queue. No live transport guarantee is implied.

Run `mvn -o -B -ntp -pl ai-agent-service package` from backend root: foundation/offline SDK + fake orchestration + loopback adapter tests, no API key/DB/stack. Metrics and payload-free spans carry only bounded categories/counts; server traceparent header is mock verified. Real Gateway trace/live LLM integration remain NOT_RUN. Feature OFF and FAKE-only configuration remain unchanged; no frontend, DB, migrations, Redis, persistence or replica support.

Java21, Spring Boot3.3.4, LangChain4j core/provider libraries1.17.0. Independent Maven module; no Spring Cloud/discovery/config client, DB, migrations, AMQP or domain RPC. Parent/root dependency management of other services is unchanged.

Run scoped checks from backend root:

```powershell
mvn -B -ntp -pl ai-agent-service test
mvn -o -B -ntp -pl ai-agent-service test
mvn -B -ntp -pl ai-agent-service dependency:tree -Dverbose
```

Offline Maven requires artifacts previously resolved. Tests install a Java21-only SecurityManager network guard using a test JVM flag; it denies outbound connections and asserts zero attempts. This is not runtime security configuration and must be replaced when upgrading beyond Java21. No stack, DB, API key or provider account is needed.

Defaults: bind 127.0.0.1:8092 (8091 is regulations-service), feature OFF, FAKE only; health/readiness remains UP without model/DB probes. Only health is exposed over Actuator. No chat controller or domain tools exist, including when enabled=true. The injected provider gate rejects calls while disabled. GEMINI/OPENAI fail startup validation in this batch; there is no live adapter bean or fallback.

Configuration prefix `checkinn.agent`: enabled=false, provider=FAKE, model-id=fake-v1, api-key-environment-variable=GEMINI_API_KEY (a name only; never resolved), model-timeout=10s, tool-timeout=10s, turn-deadline=30s, http-attempts=6, tool-proposals=6, model-requests=3, tool-rounds=2, automatic-retries=0, log-payloads=false. Durations positive, tool≤10s, turn≤30s, model/tool≤turn; count ranges1..cap, retries exactly0; payload logging rejected. Unknown Agent properties fail binding. Do not supply an API key value through these properties.

The provider contract retains LangChain4j request/response metadata without executing tools. Never log/serialize these objects as diagnostics: they contain messages/proposals and may hold raw provider metadata. CallControl is cooperative fake cancellation/deadline, not proven live transport cancellation. Model/tool/turn budgets are configuration foundations; no full turn executor is claimed.

Metrics agent.model.calls/tokens/duration/errors use bounded tags and do not contain payloads. LangChain4j logs are OFF by default. W3C tracing bridge and correlation filter serve health; outbound propagation/Gateway integration remain unverified. HTTP error/chat contract is deferred until an actual API is implemented.

[Evidence report](../Docs/ai-agent/BATCH10B1_LANGCHAIN4J_SKELETON_REPORT.md). No live integration or production readiness claim.

## Batch 10B.2 internal READ adapters

Feature remains OFF. Internal `tools.ToolRegistry` has exactly A01–A10, fixed anonymous Gateway GETs, passive LangChain4j declarations, strict input validation and whitelist projection. No chat endpoint, automatic model tools, PolicyExecutor or AgentOrchestrator. Trusted `AGENT_GATEWAY_ORIGIN` defaults to `http://127.0.0.1:8080`, `AGENT_GATEWAY_CONNECT_TIMEOUT` to `PT3S` (positive≤3s); Agent tool timeout remains≤10s. No credential forwarding, redirect, compression or retry. Never point tests at hosted data.

`ToolExecutionContext` is server-owned: populate catalog sets and public room/hotel relationships from validated same-turn observations and confirmed rooms/adults/children, never from model-supplied context. Missing evidence fails before HTTP; registry does not fetch catalogs implicitly. Future PolicyExecutor owns turn budget/dedup/revision admission. `attemptLedger()` counts every admitted execute attempt, including failures, with generated request ID.

Run `mvn -o -B -ntp -pl ai-agent-service test` from backend root. ReadToolsTest uses only a synthetic loopback HTTP server; AgentFoundationTest retains deny-all network guard. These tests do not prove real Gateway/provider integration. See [implementation report](../Docs/ai-agent/BATCH10B2_READ_TOOLS_IMPLEMENTATION_REPORT.md).

# AI Agent Service — Batch 10B.1

Current offline checkpoint: [10B.4C executable extraction and limitations](../Docs/ai-agent/BATCH10B4C_OFFLINE_REPORT.md), with the additive implementation section at the end of this README. Previous checkpoint sections below retain their historical counts.


## Phần 3 — lưu trữ evidence

## Historical evaluation evidence

Large raw run outputs are kept in a checksum-verified release archive; normal Maven tests use the inputs retained in Git and need no archive download. See [evidence storage, download and restoration](../Docs/ai-agent/EVIDENCE_ARCHIVE.md). New output belongs in `.local/agent-evidence/<run-id>/` or `target/`. Historical analysis scripts retain their original paths and must only be run after reviewing their prerequisites.
