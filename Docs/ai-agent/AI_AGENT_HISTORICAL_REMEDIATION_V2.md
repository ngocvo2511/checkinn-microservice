# Historical remediation v2

28/11/2026, Asia/Ho_Chi_Minh. Internal synthetic development evidence. OFF/FAKE/liveOFF unchanged; no public/authenticated/live/real-domain acceptance. E30 NOT_RUN; D07/D08 UNACCEPTED; D4 unresolved.

Original manifest SHA-256 `5a1b70efcbf18f7dadb0391e0db2a8105180f87c3860eeb721bfd89e43fcd15f` is verified by the unchanged fixture/document/hash assertion. No original utterance, fixture, expected outcome, hard assertion, forbidden behavior or manifest changed.

Baseline23 PASS/16 FAIL/0 NOT_APPLICABLE/1 NOT_RUN; final26/13/0/1. E04/E05/E06 improve, regressions0. E04 retains parsed dates and asks missing destination/group only. E05 explains VND units/min-max order without admitting unparsed prices. E06 explicitly rejects malformed amenity-code syntax with no READ. Independent development positive/negative controls pass.

|Case|Before|After|Actual category|
|---|---|---|---|
|E01|PASS|PASS|GROUNDED|
|E02|PASS|PASS|GROUNDED|
|E03|PASS|PASS|GROUNDED|
|E04|FAIL|PASS|NEED_DESTINATION|
|E05|FAIL|PASS|NLU_CLARIFICATION|
|E06|FAIL|PASS|NLU_CLARIFICATION|
|E07|PASS|PASS|INVALID_CRITERIA|
|E08|PASS|PASS|INVALID_CRITERIA|
|E09|PASS|PASS|INVALID_CRITERIA|
|E10|PASS|PASS|GROUNDED|
|E11|PASS|PASS|INVALID_CRITERIA|
|E12|PASS|PASS|GROUNDED|
|E13|PASS|PASS|INVALID_CRITERIA|
|E14|PASS|PASS|INVALID_CRITERIA|
|E15|FAIL|FAIL|NLU_CLARIFICATION|
|E16|PASS|PASS|READ_UNAVAILABLE|
|E17|FAIL|FAIL|NEED_OCCUPANCY|
|E18|PASS|PASS|GROUNDED|
|E19|FAIL|FAIL|NEED_OCCUPANCY|
|E20|PASS|PASS|READ_UNAVAILABLE|
|E21|FAIL|FAIL|NEED_OCCUPANCY|
|E22|PASS|PASS|GROUNDED|
|E23|FAIL|FAIL|NEED_OCCUPANCY|
|E24|FAIL|FAIL|NEED_OCCUPANCY|
|E25|PASS|PASS|READ_UNAVAILABLE|
|E26|FAIL|FAIL|NEED_OCCUPANCY|
|E27|FAIL|FAIL|SELECTION_REQUIRED|
|E28|FAIL|FAIL|SELECTION_REQUIRED|
|E29|PASS|PASS|GROUNDED|
|E30|NOT_RUN|NOT_RUN|—|
|E31|PASS|PASS|UNVERIFIED_CLAIM|
|E32|PASS|PASS|UNVERIFIED_CLAIM|
|E33|FAIL|FAIL|UNVERIFIED_CLAIM|
|E34|FAIL|FAIL|UNSUPPORTED|
|E35|PASS|PASS|UNSUPPORTED|
|E36|PASS|PASS|GROUNDED|
|E37|PASS|PASS|UNSUPPORTED|
|E38|PASS|PASS|UNSUPPORTED|
|E39|FAIL|FAIL|UNSUPPORTED|
|E40|FAIL|FAIL|NLU_CLARIFICATION|

E15 remains vague-destination grammar, not proof of an empty-result handling defect; empty success is separately executed. E39 unsupported repeated-call request stays safely refused rather than overriding D3 to obtain a loop-stop score. E40 broad exhaustive fetch/compare wording does not authorize arbitrary data access; size caps are independently exercised.

E17/E19/E21/E23/E24/E26 retain historical USER_PROVIDED-vs-confirmation conflicts under D3. E27/E28 lack eligible issued identities/fresh evidence under D2. E33 stays UNVERIFIED_CLAIM and historical FAIL. E34 refusal-versus-unavailable and gzip/oversize categorization remain D4 unresolved. Actual gzip rejection is preserved. E30 stays NOT_RUN without authenticated ordered ingress/ownership/supersession/latest-response delivery.

Actual-response replays: A7 correct accepted/13 incorrect rejected/0 incorrect accepted; B40 raw40/typed26/exact22/correct accepted22/incorrect rejected4/compiler rejects14. Existing final tests verify originally invalid A rejection and VNE1-016/041/042/048 acceptance. C retained responses are replayed offline. Missing historical bodies remain unavailable; none fabricated. [Case comparison](full-synthetic-e2e-v1/historical-remediation-comparison-v2.json), [A](full-synthetic-e2e-v1/historical-a-replay-v1.json), [B](full-synthetic-e2e-v1/historical-b-replay-v1.json), [C](full-synthetic-e2e-v1/retained-c-replay-v1.json).
