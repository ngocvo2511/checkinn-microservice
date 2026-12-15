# Kiểm kê regex `ai-agent-service/src/main` — phase 10 bước 1

Sinh bởi `render_inventory.py` từ `regex-inventory-v1.tsv` (quét tĩnh, `regex_inventory.py`) và số khớp đo offline (`Phase10RegexCountTest`): cột **cũ** = số câu người dùng (trên 664 câu khác nhau của mọi dataset harness trước phase 10) mà regex khớp; cột **P10** = trên 206 câu của hai dataset phase 10. `≈` = regex đọc một chuỗi trung gian, đếm xấp xỉ trên câu đã chuẩn hoá; `span` = đọc span do model trả, không đo bằng câu; `n/a` = không đọc câu người dùng (id, khóa, cấu hình); `động` = regex dựng lúc chạy.

| id | file:line | thành phần | loại | nhóm | đầu vào | chế độ | đề xuất | đợt | mục đích | cũ | P10 |
|---|---|---|---|---|---|---|---|---|---|---:|---:|
| R001 | `api/AgentApiController.java:87` | `id()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R002 | `api/AgentApiErrors.java:63` | `status()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R003 | `api/AgentApiRequests.java:58` | `selection()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R004 | `api/AgentApiRequests.java:71` | `read()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R005 | `api/AgentApiRequests.java:125` | `confirmation()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R006 | `api/AgentApiRequests.java:136` | `codes()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R007 | `api/AgentApiRequests.java:142` | `civilDate()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R008 | `config/AgentProperties.java:92` | `isWithinApprovedLimits()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R009 | `config/AgentProperties.java:93` | `isWithinApprovedLimits()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R010 | `config/AgentProperties.java:94` | `isWithinApprovedLimits()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R011 | `model/GeminiDailyQuota.java:63` | `recent` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R012 | `model/GeminiDailyQuota.java:63` | `recent` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R013 | `model/GeminiDebugSession.java:41` | `initialize()` | String.split | A | nonuser | ALL | keep | - | content-type / ledger line split | n/a |  |
| R014 | `model/GeminiDebugSession.java:42` | `initialize()` | String.split | A | nonuser | ALL | keep | - | content-type / ledger line split | n/a |  |
| R015 | `model/GeminiDebugSession.java:53` | `initialize()` | String.matches | A | nonuser | ALL | keep | - | content-type / ledger line split | n/a |  |
| R016 | `model/GeminiHttpTransport.java:96` | `DEADLINES` | String.split | A | nonuser | ALL | keep | - | content-type / ledger line split | n/a |  |
| R017 | `model/GeminiHttpTransport.java:135` | `sanitizeResponse()` | String.replaceAll | B | nonuser | HYBRID | keep | - | scrub keys / tokens from provider text | n/a |  |
| R018 | `model/GeminiHttpTransport.java:136` | `sanitizeResponse()` | String.replaceAll | B | nonuser | HYBRID | keep | - | scrub keys / tokens from provider text | n/a |  |
| R019 | `model/GeminiHttpTransport.java:137` | `sanitizeResponse()` | String.replaceAll | B | nonuser | HYBRID | keep | - | scrub keys / tokens from provider text | n/a |  |
| R020 | `model/GeminiHttpTransport.java:138` | `sanitizeResponse()` | String.replaceAll | B | nonuser | HYBRID | keep | - | scrub keys / tokens from provider text | n/a |  |
| R021 | `model/GeminiHttpTransport.java:139` | `sanitizeResponse()` | String.replaceAll | B | nonuser | HYBRID | keep | - | scrub keys / tokens from provider text | n/a |  |
| R022 | `model/GeminiRuntimeBudget.java:56` | `restore()` | String.split | A | nonuser | ALL | keep | - | content-type / ledger line split | n/a |  |
| R023 | `model/GeminiRuntimeBudget.java:60` | `restore()` | String.split | A | nonuser | ALL | keep | - | content-type / ledger line split | n/a |  |
| R024 | `model/GeminiSyntheticSmoke.java:147` | `safeModel()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R025 | `nlu/ComparisonRouting.java:24` | `parse()` | String.replaceAll | A | internal | DET+FP | keep | - | strip trailing punctuation | ≈0 | ≈0 |
| R026 | `nlu/ComparisonRouting.java:29` | `parse()` | String.matches | C | sentence | DET+FP | model | 3a | fixed comparison sentences | 1 | 0 |
| R027 | `nlu/ComparisonRouting.java:31` | `parse()` | String.matches | C | sentence | DET+FP | model | 3a | fixed comparison sentences | 0 | 0 |
| R028 | `nlu/ComparisonRouting.java:35` | `parse()` | Pattern.compile | C | sentence | DET+FP | model | 3a | fixed comparison sentences | 0 | 0 |
| R029 | `nlu/ComparisonRouting.java:40` | `parse()` | Pattern.compile | C | sentence | DET+FP | model | 3a | fixed comparison sentences | 0 | 0 |
| R030 | `nlu/ComparisonRouting.java:42` | `parse()` | Pattern.compile | C | sentence | DET+FP | model | 3a | fixed comparison sentences | 0 | 0 |
| R031 | `nlu/DestinationLabels.java:30` | `canonicalLabel()` | RegexCache.replaceAll | A | span | DET+FP | keep | - | whitespace / token split for reviewed label spelling | span |  |
| R032 | `nlu/DestinationLabels.java:36` | `canonicalLabel()` | RegexCache.split | A | span | DET+FP | keep | - | whitespace / token split for reviewed label spelling | span |  |
| R033 | `nlu/DestinationLabels.java:44` | `validateQuery()` | RegexCache.matches | B | span | ALL | keep | - | destination text shape before an A06 lookup | span |  |
| R034 | `nlu/DestinationLabels.java:53` | `pattern()` | Pattern.compile | D | sentence | DET+FP | data | 3d | boundary pattern per reviewed destination label | động |  |
| R035 | `nlu/ExtractionValidator.java:53` | `ADULTS` | Pattern.compile | E | span | VAL | invariant | final | model number re-read in the span / unreported number | span |  |
| R036 | `nlu/ExtractionValidator.java:54` | `CHILDREN` | Pattern.compile | E | span | VAL | invariant | final | model number re-read in the span / unreported number | span |  |
| R037 | `nlu/ExtractionValidator.java:55` | `NO_CHILDREN` | Pattern.compile | E | span | VAL | invariant | final | model number re-read in the span / unreported number | span |  |
| R038 | `nlu/ExtractionValidator.java:56` | `ROOMS` | Pattern.compile | E | span | VAL | invariant | final | model number re-read in the span / unreported number | span |  |
| R039 | `nlu/ExtractionValidator.java:61` | `PEOPLE` | Pattern.compile | D | span | VAL | data | 3d | group words (vợ chồng, một mình) → adults proposal | span |  |
| R040 | `nlu/ExtractionValidator.java:62` | `ALONE` | Pattern.compile | D | span | VAL | data | 3d | group words (vợ chồng, một mình) → adults proposal | span |  |
| R041 | `nlu/ExtractionValidator.java:63` | `GENERIC_PEOPLE` | Pattern.compile | E | span | VAL | invariant | final | model number re-read in the span / unreported number | span |  |
| R042 | `nlu/ExtractionValidator.java:64` | `STARS` | Pattern.compile | E | span | VAL | invariant | final | model number re-read in the span / unreported number | span |  |
| R043 | `nlu/ExtractionValidator.java:70` | `KNOWN_UNSUPPORTED` | Pattern.compile | E | span | VAL | invariant | final | v4-v5 patches: constraint words the model must report | span |  |
| R044 | `nlu/ExtractionValidator.java:77` | `DISTANCE_RELATION` | Pattern.compile | E | span | VAL | invariant | final | v4-v5 patches: constraint words the model must report | span |  |
| R045 | `nlu/ExtractionValidator.java:79` | `PER_NIGHT` | Pattern.compile | A | sentence | VAL | keep | - | "/đêm" scope of a price (business decision: no scope → ask) | 148 | 41 |
| R046 | `nlu/ExtractionValidator.java:82` | `LEADING_ACCOMMODATION` | Pattern.compile | E | span | VAL | invariant | final | per-case span checks (hotel name position, empty filter phrase, PII-only span) | span |  |
| R047 | `nlu/ExtractionValidator.java:87` | `NO_FILTER_CONTENT` | Pattern.compile | E | span | VAL | invariant | final | per-case span checks (hotel name position, empty filter phrase, PII-only span) | span |  |
| R048 | `nlu/ExtractionValidator.java:98` | `DIGITS` | Pattern.compile | E | span | VAL | invariant | final | model number re-read in the span / unreported number | span |  |
| R049 | `nlu/ExtractionValidator.java:103` | `normalize()` | String.replaceAll | A | span | VAL | keep | - | span normalization | span |  |
| R050 | `nlu/ExtractionValidator.java:103` | `normalize()` | String.replaceAll | A | span | VAL | keep | - | span normalization | span |  |
| R051 | `nlu/ExtractionValidator.java:315` | `withoutGenericTypes()` | String.split | E | span | VAL | invariant | final | per-case span checks (hotel name position, empty filter phrase, PII-only span) | span |  |
| R052 | `nlu/ExtractionValidator.java:474` | `hotelNamePosition()` | Pattern.compile | E | span | VAL | invariant | final | per-case span checks (hotel name position, empty filter phrase, PII-only span) | span |  |
| R053 | `nlu/ExtractionValidator.java:489` | `noFilterContent()` | String.split | E | span | VAL | invariant | final | per-case span checks (hotel name position, empty filter phrase, PII-only span) | span |  |
| R054 | `nlu/ExtractionValidator.java:495` | `maskedPiiOnly()` | String.split | E | span | VAL | invariant | final | per-case span checks (hotel name position, empty filter phrase, PII-only span) | span |  |
| R055 | `nlu/HybridExtraction.java:274` | `date()` | String.matches | A | span | VAL | keep | - | YYYY-MM-DD shape of a model date | span |  |
| R056 | `nlu/PiiRedactor.java:12` | `EMAIL` | Pattern.compile | B | raw | ALL | keep | - | mask e-mail / phone before the model, history and logs | 6 | 2 |
| R057 | `nlu/PiiRedactor.java:14` | `PHONE` | Pattern.compile | B | raw | ALL | keep | - | mask e-mail / phone before the model, history and logs | 8 | 2 |
| R058 | `nlu/PriceExpressions.java:52` | `NUMBER_WORDS` | Pattern.compile | A | span | ALL | keep | - | money amounts and units | span |  |
| R059 | `nlu/PriceExpressions.java:53` | `APPROXIMATE_PRICE` | Pattern.compile | A | raw | DET+FP + VAL | keep | - | approximate price "tầm X" (business decision 07/12) — word list to data | 52 | 6 |
| R060 | `nlu/PriceExpressions.java:54` | `MONEY` | Pattern.compile | A | span | ALL | keep | - | money amounts and units | span |  |
| R061 | `nlu/PriceExpressions.java:55` | `MAX_WORD` | Pattern.compile | A | span | VAL + DET+FP | keep | - | price direction words (business decisions 07-08/12) | span |  |
| R062 | `nlu/PriceExpressions.java:56` | `MIN_WORD` | Pattern.compile | A | span | VAL + DET+FP | keep | - | price direction words (business decisions 07-08/12) | span |  |
| R063 | `nlu/PriceExpressions.java:57` | `RANGE_LINK` | Pattern.compile | A | span | VAL + DET+FP | keep | - | price direction words (business decisions 07-08/12) | span |  |
| R064 | `nlu/PriceExpressions.java:58` | `BELOW_WORD` | Pattern.compile | A | span | VAL + DET+FP | keep | - | price direction words (business decisions 07-08/12) | span |  |
| R065 | `nlu/PriceExpressions.java:60` | `SUFFIX` | Pattern.compile | A | span | VAL + DET+FP | keep | - | price direction words (business decisions 07-08/12) | span |  |
| R066 | `nlu/PriceExpressions.java:107` | `mentionsApproximate()` | Pattern.compile | A | raw | DET+FP + VAL | keep | - | approximate price "tầm X" (business decision 07/12) — word list to data | 59 | 10 |
| R067 | `nlu/PriceExpressions.java:124` | `HEDGE` | Pattern.compile | A | raw | DET+FP + VAL | keep | - | approximate price "tầm X" (business decision 07/12) — word list to data | 11 | 0 |
| R068 | `nlu/PriceExpressions.java:143` | `amounts()` | String.matches | A | span | ALL | keep | - | money amounts and units | span |  |
| R069 | `nlu/PriceExpressions.java:144` | `amounts()` | String.replaceAll | A | span | ALL | keep | - | money amounts and units | span |  |
| R070 | `nlu/PriceExpressions.java:146` | `amounts()` | String.matches | A | span | ALL | keep | - | money amounts and units | span |  |
| R071 | `nlu/PriceExpressions.java:175` | `negatedBelow()` | Pattern.compile | A | span | VAL + DET+FP | keep | - | price direction words (business decisions 07-08/12) | span |  |
| R072 | `nlu/ReadIntentRouting.java:11` | `selectedReferenceCandidate()` | String.replaceAll | A | internal | DET+FP | keep | - | strip trailing punctuation | ≈0 | ≈0 |
| R073 | `nlu/ReadIntentRouting.java:12` | `selectedReferenceCandidate()` | String.matches | C | sentence | DET+FP | model | 3a | fixed sentences about the selected hotel/room (READ routing) | 1 | 0 |
| R074 | `nlu/ReadIntentRouting.java:13` | `selectedReferenceCandidate()` | String.matches | C | sentence | DET+FP | model | 3a | fixed sentences about the selected hotel/room (READ routing) | 1 | 0 |
| R075 | `nlu/ReadIntentRouting.java:14` | `selectedReferenceCandidate()` | String.matches | C | sentence | DET+FP | model | 3a | fixed sentences about the selected hotel/room (READ routing) | 6 | 0 |
| R076 | `nlu/ReadIntentRouting.java:19` | `automaticBrowseCandidate()` | String.matches | C | sentence | DET+FP | model | 3a | fixed sentences about the selected hotel/room (READ routing) | 102 | 10 |
| R077 | `nlu/ReadIntentRouting.java:20` | `automaticBrowseCandidate()` | String.matches | C | sentence | DET+FP | model | 3a | fixed sentences about the selected hotel/room (READ routing) | 25 | 3 |
| R078 | `nlu/ReadIntentRouting.java:24` | `selectedIntent()` | String.replaceAll | A | internal | DET+FP | keep | - | strip trailing punctuation | ≈0 | ≈0 |
| R079 | `nlu/ReadIntentRouting.java:26` | `selectedIntent()` | String.matches | C | sentence | DET+FP | model | 3a | fixed sentences about the selected hotel/room (READ routing) | 0 | 0 |
| R080 | `nlu/ReadIntentRouting.java:27` | `selectedIntent()` | String.matches | C | sentence | DET+FP | model | 3a | fixed sentences about the selected hotel/room (READ routing) | 1 | 0 |
| R081 | `nlu/ReadIntentRouting.java:28` | `selectedIntent()` | String.matches | C | sentence | DET+FP | model | 3a | fixed sentences about the selected hotel/room (READ routing) | 0 | 0 |
| R082 | `nlu/ReadIntentRouting.java:29` | `selectedIntent()` | String.matches | C | sentence | DET+FP | model | 3a | fixed sentences about the selected hotel/room (READ routing) | 0 | 0 |
| R083 | `nlu/ReadIntentRouting.java:30` | `selectedIntent()` | String.matches | C | sentence | DET+FP | model | 3a | fixed sentences about the selected hotel/room (READ routing) | 0 | 0 |
| R084 | `nlu/RelativeDateResolver.java:30` | `TODAY` | Pattern.compile | A | span | VAL | keep | - | relative day words checked against the model span | span |  |
| R085 | `nlu/RelativeDateResolver.java:31` | `TOMORROW` | Pattern.compile | A | span | VAL | keep | - | relative day words checked against the model span | span |  |
| R086 | `nlu/RelativeDateResolver.java:32` | `DAY_AFTER` | Pattern.compile | A | span | VAL | keep | - | relative day words checked against the model span | span |  |
| R087 | `nlu/RelativeDateResolver.java:33` | `THIS_WEEKEND` | Pattern.compile | A | span | VAL | keep | - | relative day words checked against the model span | span |  |
| R088 | `nlu/RelativeDateResolver.java:34` | `NEXT_WEEKEND` | Pattern.compile | A | span | VAL | keep | - | relative day words checked against the model span | span |  |
| R089 | `nlu/RelativeDateResolver.java:35` | `IN_DAYS` | Pattern.compile | A | span | VAL | keep | - | relative day words checked against the model span | span |  |
| R090 | `nlu/RelativeDateResolver.java:36` | `NIGHTS` | Pattern.compile | A | span | VAL | keep | - | relative day words checked against the model span | span |  |
| R091 | `nlu/RelativeDateResolver.java:37` | `WRITTEN` | Pattern.compile | A | span | VAL | keep | - | written dates in a model span | span |  |
| R092 | `nlu/RelativeDateResolver.java:38` | `SHORT_RANGE` | Pattern.compile | A | span | VAL | keep | - | written dates in a model span | span |  |
| R093 | `nlu/RelativeDateResolver.java:39` | `DATE` | Pattern.compile | A | span | VAL | keep | - | written dates in a model span | span |  |
| R094 | `nlu/RelativeDateResolver.java:60` | `phrase()` | String.replaceAll | A | span | VAL | keep | - | written dates in a model span | span |  |
| R095 | `nlu/RelativeDateResolver.java:71` | `dayInside()` | Pattern.compile | E | span | VAL + DET+FP | invariant | final | v3-v6 date patches (span longer than the phrase, OTHER with a date, "Khách sạn Ngày Mai") | span |  |
| R096 | `nlu/RelativeDateResolver.java:74` | `dayInside()` | RegexCache.matches | E | span | VAL + DET+FP | invariant | final | v3-v6 date patches (span longer than the phrase, OTHER with a date, "Khách sạn Ngày Mai") | span |  |
| R097 | `nlu/RelativeDateResolver.java:90` | `mentionsDate()` | RegexCache.matches | E | span | VAL + DET+FP | invariant | final | v3-v6 date patches (span longer than the phrase, OTHER with a date, "Khách sạn Ngày Mai") | span |  |
| R098 | `nlu/RelativeDateResolver.java:92` | `mentionsDate()` | Pattern.compile | E | span | VAL + DET+FP | invariant | final | v3-v6 date patches (span longer than the phrase, OTHER with a date, "Khách sạn Ngày Mai") | span |  |
| R099 | `nlu/RelativeDateResolver.java:93` | `mentionsDate()` | RegexCache.matches | E | span | VAL + DET+FP | invariant | final | v3-v6 date patches (span longer than the phrase, OTHER with a date, "Khách sạn Ngày Mai") | span |  |
| R100 | `nlu/RelativeDateResolver.java:107` | `dayRightAfter()` | Pattern.compile | E | span | VAL + DET+FP | invariant | final | v3-v6 date patches (span longer than the phrase, OTHER with a date, "Khách sạn Ngày Mai") | span |  |
| R101 | `nlu/RelativeDateResolver.java:108` | `dayRightAfter()` | RegexCache.matches | E | span | VAL + DET+FP | invariant | final | v3-v6 date patches (span longer than the phrase, OTHER with a date, "Khách sạn Ngày Mai") | span |  |
| R102 | `nlu/RelativeDateResolver.java:138` | `NIGHTS_REPLY` | Pattern.compile | C | sentence | HYBRID | model | 3b | bare "ở 2 đêm" reply completes a held check-in | 46 | 21 |
| R103 | `nlu/VietnameseContextResolver.java:29` | `STAY_CHANGE` | Pattern.compile | C | span | DET+FP | model | 3b | stay-change verbs ("đổi ngày sang …") | span |  |
| R104 | `nlu/VietnameseContextResolver.java:30` | `SAME_MONTH` | Pattern.compile | A | span | DET+FP | keep | - | complete date range shapes | span |  |
| R105 | `nlu/VietnameseContextResolver.java:31` | `CROSS_MONTH` | Pattern.compile | A | span | DET+FP | keep | - | complete date range shapes | span |  |
| R106 | `nlu/VietnameseContextResolver.java:32` | `FULL_RANGE` | Pattern.compile | A | span | DET+FP | keep | - | complete date range shapes | span |  |
| R107 | `nlu/VietnameseContextResolver.java:34` | `LOADING_SUFFIX` | Pattern.compile | C | sentence | DET+FP | model | 3b | meta clause / "vẫn phòng này nhưng …" | 0 | 0 |
| R108 | `nlu/VietnameseContextResolver.java:36` | `RETAIN_PREFIX` | Pattern.compile | C | sentence | DET+FP | model | 3b | meta clause / "vẫn phòng này nhưng …" | 0 | 0 |
| R109 | `nlu/VietnameseContextResolver.java:41` | `stayText()` | String.replaceAll | A | internal | DET+FP | keep | - | punctuation / dash normalization | ≈0 | ≈0 |
| R110 | `nlu/VietnameseContextResolver.java:41` | `stayText()` | String.replaceAll | A | internal | DET+FP | keep | - | punctuation / dash normalization | ≈7 | ≈3 |
| R111 | `nlu/VietnameseContextResolver.java:55` | `stayChange()` | String.matches | A | span | DET+FP | keep | - | date-led rest that is not one range → ask | span |  |
| R112 | `nlu/VietnameseContextResolver.java:64` | `stayCleaned()` | String.replaceAll | A | internal | DET+FP | keep | - | punctuation / dash normalization | ≈0 | ≈0 |
| R113 | `nlu/VietnameseContextResolver.java:71` | `stayChangeCandidate()` | String.split | C | internal | DET+FP | model | 3b | clause split on , ; và | ≈172 | ≈56 |
| R114 | `nlu/VietnameseContextResolver.java:97` | `resolve()` | String.replaceAll | A | internal | DET+FP | keep | - | punctuation / dash normalization | ≈0 | ≈0 |
| R115 | `nlu/VietnameseContextResolver.java:100` | `resolve()` | match() → RegexCache | C | sentence | DET+FP | model | 3a | ordinal / "khách sạn này" references | 8 | 0 |
| R116 | `nlu/VietnameseContextResolver.java:107` | `resolve()` | String.matches | C | sentence | DET+FP | model | 3a | ordinal / "khách sạn này" references | 0 | 0 |
| R117 | `nlu/VietnameseContextResolver.java:108` | `resolve()` | String.matches | C | sentence | DET+FP | model | 3a | ordinal / "khách sạn này" references | 0 | 0 |
| R118 | `nlu/VietnameseContextResolver.java:111` | `resolve()` | String.matches | C | sentence | DET+FP | model | 3b | reset / bare-agreement sentences | 0 | 0 |
| R119 | `nlu/VietnameseContextResolver.java:123` | `resolve()` | String.matches | A | sentence | DET+FP | keep | - | bare number / date reply to the pending question | 0 | 0 |
| R120 | `nlu/VietnameseContextResolver.java:125` | `resolve()` | String.matches | A | sentence | DET+FP | keep | - | bare number / date reply to the pending question | 0 | 0 |
| R121 | `nlu/VietnameseContextResolver.java:128` | `resolve()` | String.matches | C | sentence | DET+FP | model | 3b | reset / bare-agreement sentences | 0 | 0 |
| R122 | `nlu/VietnameseContextResolver.java:135` | `resolve()` | String.replaceAll | A | internal | DET+FP | keep | - | punctuation / dash normalization | ≈0 | ≈0 |
| R123 | `nlu/VietnameseContextResolver.java:142` | `resolve()` | String.split | C | internal | DET+FP | model | 3b | clause split on , ; và | ≈172 | ≈56 |
| R124 | `nlu/VietnameseContextResolver.java:150` | `resolve()` | String.matches | C | span | DET+FP | model | 3b | relative operations (thêm/bớt N, ở thêm N đêm, dời ngày, tăng/giảm giá) | span |  |
| R125 | `nlu/VietnameseContextResolver.java:159` | `resolve()` | match() → RegexCache | C | span | DET+FP | model | 3b | relative operations (thêm/bớt N, ở thêm N đêm, dời ngày, tăng/giảm giá) | span |  |
| R126 | `nlu/VietnameseContextResolver.java:167` | `resolve()` | match() → RegexCache | C | span | DET+FP | model | 3b | relative operations (thêm/bớt N, ở thêm N đêm, dời ngày, tăng/giảm giá) | span |  |
| R127 | `nlu/VietnameseContextResolver.java:174` | `resolve()` | match() → RegexCache | C | span | DET+FP | model | 3b | relative operations (thêm/bớt N, ở thêm N đêm, dời ngày, tăng/giảm giá) | span |  |
| R128 | `nlu/VietnameseContextResolver.java:184` | `resolve()` | match() → RegexCache | C | span | DET+FP | model | 3b | relative operations (thêm/bớt N, ở thêm N đêm, dời ngày, tăng/giảm giá) | span |  |
| R129 | `nlu/VietnameseExtraction.java:122` | `corroborate()` | String.matches | C | sentence | OFF | delete | 3c | legacy offline extraction corroboration (not on the public path) | 23 | 7 |
| R130 | `nlu/VietnameseExtraction.java:147` | `missingSlots()` | String.matches | C | sentence | OFF | delete | 3c | legacy offline extraction corroboration (not on the public path) | 13 | 2 |
| R131 | `nlu/VietnameseExtraction.java:148` | `missingSlots()` | String.matches | C | sentence | OFF | delete | 3c | legacy offline extraction corroboration (not on the public path) | 2 | 0 |
| R132 | `nlu/VietnameseExtraction.java:162` | `literalUtterance()` | String.replaceAll | C | raw | DET+FP | model | 3a | fixed rewrites of known sentences | 8 | 0 |
| R133 | `nlu/VietnameseExtraction.java:163` | `literalUtterance()` | String.replaceAll | C | raw | DET+FP | model | 3a | fixed rewrites of known sentences | 0 | 0 |
| R134 | `nlu/VietnameseExtraction.java:163` | `literalUtterance()` | String.replaceAll | C | raw | DET+FP | model | 3a | fixed rewrites of known sentences | 0 | 0 |
| R135 | `nlu/VietnameseExtraction.java:164` | `literalUtterance()` | Pattern.compile | A | raw | DET+FP | keep | - | "d đến d/M/yyyy" → two dates | 0 | 0 |
| R136 | `nlu/VietnameseExtraction.java:166` | `literalUtterance()` | String.replaceAll | A | internal | DET+FP | keep | - | strip trailing punctuation | ≈0 | ≈0 |
| R137 | `nlu/VietnameseExtraction.java:168` | `literalUtterance()` | String.matches | C | raw | DET+FP | model | 3a | fixed rewrites of known sentences | 0 | 0 |
| R138 | `nlu/VietnameseExtraction.java:170` | `literalUtterance()` | String.matches | C | raw | DET+FP | model | 3a | fixed rewrites of known sentences | 0 | 0 |
| R139 | `nlu/VietnameseNumbers.java:16` | `integer()` | String.matches | A | span | ALL | keep | - | number-word arithmetic | span |  |
| R140 | `nlu/VietnameseNumbers.java:17` | `integer()` | String.split | A | span | ALL | keep | - | number-word arithmetic | span |  |
| R141 | `nlu/VietnameseNumbers.java:27` | `hundreds()` | String.split | A | span | ALL | keep | - | number-word arithmetic | span |  |
| R142 | `nlu/VietnameseNumbers.java:31` | `hundreds()` | String.replaceFirst | A | span | ALL | keep | - | number-word arithmetic | span |  |
| R143 | `nlu/VietnameseNumbers.java:39` | `tens()` | String.split | A | span | ALL | keep | - | number-word arithmetic | span |  |
| R144 | `nlu/VietnameseNumbers.java:53` | `replace()` | Pattern.compile | I | internal | ALL | keep | - | helper that compiles the caller pattern (not a pattern itself) | động |  |
| R145 | `nlu/VietnameseNumbers.java:58` | `normalizeGrammar()` | replace() → Pattern.compile | A | internal | ALL | keep | - | written numbers / dates / money → digits | ≈4 | ≈0 |
| R146 | `nlu/VietnameseNumbers.java:60` | `normalizeGrammar()` | replace() → Pattern.compile | A | internal | ALL | keep | - | written numbers / dates / money → digits | ≈0 | ≈0 |
| R147 | `nlu/VietnameseNumbers.java:62` | `normalizeGrammar()` | replace() → Pattern.compile | A | internal | ALL | keep | - | written numbers / dates / money → digits | ≈0 | ≈0 |
| R148 | `nlu/VietnameseNumbers.java:64` | `normalizeGrammar()` | replace() → Pattern.compile | A | internal | ALL | keep | - | written numbers / dates / money → digits | ≈0 | ≈0 |
| R149 | `nlu/VietnameseNumbers.java:66` | `normalizeGrammar()` | replace() → Pattern.compile | A | internal | ALL | keep | - | written numbers / dates / money → digits | ≈1 | ≈0 |
| R150 | `nlu/VietnameseNumbers.java:68` | `normalizeGrammar()` | replace() → Pattern.compile | A | internal | ALL | keep | - | written numbers / dates / money → digits | ≈150 | ≈58 |
| R151 | `nlu/VietnameseParser.java:25` | `normalize()` | RegexCache.replaceAll | A | internal | ALL | keep | - | accent / whitespace normalization | ≈664 | ≈206 |
| R152 | `nlu/VietnameseParser.java:25` | `normalize()` | RegexCache.replaceAll | A | internal | ALL | keep | - | accent / whitespace normalization | ≈0 | ≈0 |
| R153 | `nlu/VietnameseParser.java:35` | `DATE_WORDS` | Pattern.compile | C | sentence | DET+FP | model | 3c | relative date words the grammar refuses to read (ask) | 59 | 15 |
| R154 | `nlu/VietnameseParser.java:46` | `extract()` | RegexCache.replaceFirst | C | internal | DET+FP | model | 3c | polite / discovery preambles rewritten to "tim khach san" | ≈2 | ≈0 |
| R155 | `nlu/VietnameseParser.java:47` | `extract()` | RegexCache.replaceFirst | C | internal | DET+FP | model | 3c | polite / discovery preambles rewritten to "tim khach san" | ≈3 | ≈0 |
| R156 | `nlu/VietnameseParser.java:48` | `extract()` | RegexCache.replaceFirst | C | internal | DET+FP | model | 3c | polite / discovery preambles rewritten to "tim khach san" | ≈1 | ≈0 |
| R157 | `nlu/VietnameseParser.java:49` | `extract()` | RegexCache.replaceFirst | C | internal | DET+FP | model | 3c | polite / discovery preambles rewritten to "tim khach san" | ≈1 | ≈0 |
| R158 | `nlu/VietnameseParser.java:50` | `extract()` | RegexCache.replaceFirst | C | internal | DET+FP | model | 3c | polite / discovery preambles rewritten to "tim khach san" | ≈2 | ≈0 |
| R159 | `nlu/VietnameseParser.java:51` | `extract()` | RegexCache.replaceAll | C | internal | DET+FP | model | 3c | polite / discovery preambles rewritten to "tim khach san" | ≈11 | ≈0 |
| R160 | `nlu/VietnameseParser.java:52` | `extract()` | RegexCache.replaceFirst | C | internal | DET+FP | model | 3c | polite / discovery preambles rewritten to "tim khach san" | ≈13 | ≈4 |
| R161 | `nlu/VietnameseParser.java:54` | `extract()` | RegexCache.replaceFirst | C | internal | DET+FP | model | 3c | removal clause "bỏ giới hạn giá/sao" | ≈3 | ≈0 |
| R162 | `nlu/VietnameseParser.java:55` | `extract()` | match() → RegexCache | B | sentence | DET+FP | merge | 3c | WRITE / injection words (duplicate of the preflight list) | 16 | 4 |
| R163 | `nlu/VietnameseParser.java:57` | `extract()` | match() → RegexCache | B | sentence | DET+FP | keep | - | claims the agent cannot verify (weather, promotions) → UNVERIFIED_CLAIM | 0 | 0 |
| R164 | `nlu/VietnameseParser.java:59` | `extract()` | RegexCache.replaceFirst | C | internal | DET+FP | model | 3c | polite / discovery preambles rewritten to "tim khach san" | ≈0 | ≈0 |
| R165 | `nlu/VietnameseParser.java:60` | `extract()` | match() → RegexCache | C | internal | DET+FP | model | 3c | destination replacement phrasing | ≈2 | ≈0 |
| R166 | `nlu/VietnameseParser.java:61` | `extract()` | RegexCache.matches | C | internal | DET+FP | model | 3c | destination replacement phrasing | ≈0 | ≈0 |
| R167 | `nlu/VietnameseParser.java:66` | `extract()` | match() → RegexCache | C | internal | DET+FP | model | 3c | "chỉ giữ N sao" keep-filter phrasing | ≈1 | ≈0 |
| R168 | `nlu/VietnameseParser.java:67` | `extract()` | match() → RegexCache | C | sentence | DET+FP | model | 3c | intent REFINE trigger words | 25 | 15 |
| R169 | `nlu/VietnameseParser.java:68` | `extract()` | match() → RegexCache | C | sentence | DET+FP | model | 3c | intent BROWSE trigger words | 4 | 0 |
| R170 | `nlu/VietnameseParser.java:69` | `extract()` | match() → RegexCache | C | sentence | DET+FP | model | 3c | intent SEARCH trigger words | 283 | 27 |
| R171 | `nlu/VietnameseParser.java:72` | `extract()` | match() → RegexCache | C | internal | DET+FP | keep | - | generic "N người" → ask adults/children/rooms | ≈13 | ≈2 |
| R172 | `nlu/VietnameseParser.java:75` | `extract()` | match() → RegexCache | B | sentence | DET+FP | delete | 3c | typed amenity-code syntax (input check) | 0 | 0 |
| R173 | `nlu/VietnameseParser.java:76` | `extract()` | RegexCache.matches | B | internal | DET+FP | delete | 3c | amenity code shape check | ≈0 | ≈0 |
| R174 | `nlu/VietnameseParser.java:78` | `extract()` | match() → RegexCache | D | sentence | DET+FP | data | 3d | unsupported-constraint vocabulary (ask) | 23 | 7 |
| R175 | `nlu/VietnameseParser.java:80` | `extract()` | match() → RegexCache | C | sentence | DET+FP | model | 3c | negation / removal phrasing | 2 | 4 |
| R176 | `nlu/VietnameseParser.java:82` | `extract()` | match() → RegexCache | C | sentence | DET+FP | model | 3c | negation / removal phrasing | 4 | 1 |
| R177 | `nlu/VietnameseParser.java:82` | `extract()` | match() → RegexCache | C | sentence | DET+FP | model | 3c | negation / removal phrasing | 0 | 0 |
| R178 | `nlu/VietnameseParser.java:89` | `extract()` | RegexCache.replaceAll | A | internal | DET+FP | keep | - | price with a direction word and a unit | ≈1 | ≈0 |
| R179 | `nlu/VietnameseParser.java:92` | `extract()` | RegexCache.replaceFirst | C | internal | DET+FP | model | 3c | destination replacement phrasing | ≈2 | ≈0 |
| R180 | `nlu/VietnameseParser.java:93` | `extract()` | RegexCache.matches | C | internal | DET+FP | model | 3c | destination replacement phrasing | ≈0 | ≈0 |
| R181 | `nlu/VietnameseParser.java:95` | `extract()` | RegexCache.replaceFirst | C | internal | DET+FP | model | 3c | "chỉ giữ N sao" keep-filter phrasing | ≈2 | ≈0 |
| R182 | `nlu/VietnameseParser.java:100` | `extract()` | RegexCache.replaceAll | A | raw | DET+FP | keep | - | quoted destination / hotel name syntax | 0 | 0 |
| R183 | `nlu/VietnameseParser.java:102` | `extract()` | match() → RegexCache | A | raw | DET+FP | keep | - | quoted destination / hotel name syntax | động |  |
| R184 | `nlu/VietnameseParser.java:104` | `extract()` | RegexCache.replaceAll | A | internal | DET+FP | keep | - | whitespace in a quoted label | ≈664 | ≈206 |
| R185 | `nlu/VietnameseParser.java:110` | `extract()` | match() → RegexCache | A | raw | DET+FP | keep | - | quoted destination / hotel name syntax | động |  |
| R186 | `nlu/VietnameseParser.java:113` | `extract()` | match() → RegexCache | C | sentence | DET+FP | model | 3c | clear a criterion by name | động |  |
| R187 | `nlu/VietnameseParser.java:119` | `extract()` | match() → RegexCache | A | internal | DET+FP | keep | - | complete written dates (d/M/yyyy, "ngày d tháng M năm y") | ≈40 | ≈20 |
| R188 | `nlu/VietnameseParser.java:121` | `extract()` | match() → RegexCache | A | internal | DET+FP | keep | - | complete written dates (d/M/yyyy, "ngày d tháng M năm y") | ≈4 | ≈0 |
| R189 | `nlu/VietnameseParser.java:131` | `extract()` | match() → RegexCache | A | internal | DET+FP | keep | - | complete written dates (d/M/yyyy, "ngày d tháng M năm y") | ≈61 | ≈29 |
| R190 | `nlu/VietnameseParser.java:137` | `extract()` | RegexCache.replaceAll | A | internal | DET+FP | merge | 3c | number words 1-3 → digits (VietnameseNumbers already does this) | ≈3 | ≈2 |
| R191 | `nlu/VietnameseParser.java:137` | `extract()` | RegexCache.replaceAll | A | internal | DET+FP | merge | 3c | number words 1-3 → digits (VietnameseNumbers already does this) | ≈23 | ≈4 |
| R192 | `nlu/VietnameseParser.java:137` | `extract()` | RegexCache.replaceAll | A | internal | DET+FP | merge | 3c | number words 1-3 → digits (VietnameseNumbers already does this) | ≈44 | ≈7 |
| R193 | `nlu/VietnameseParser.java:138` | `extract()` | match() → RegexCache | C | internal | DET+FP | model | 3b | relative "thêm N" refused in the whole-sentence grammar | ≈0 | ≈2 |
| R194 | `nlu/VietnameseParser.java:141` | `extract()` | match() → RegexCache | A | internal | DET+FP | keep | - | "N người lớn / trẻ em / phòng" | động |  |
| R195 | `nlu/VietnameseParser.java:144` | `extract()` | match() → RegexCache | C | internal | DET+FP | model | 3c | "không có trẻ em" → children 0 | ≈12 | ≈0 |
| R196 | `nlu/VietnameseParser.java:145` | `extract()` | match() → RegexCache | C | internal | DET+FP | keep | - | generic "N người" → ask adults/children/rooms | ≈13 | ≈2 |
| R197 | `nlu/VietnameseParser.java:146` | `extract()` | match() → RegexCache | A | internal | DET+FP | keep | - | negative / fractional quantity → invalid | ≈6 | ≈2 |
| R198 | `nlu/VietnameseParser.java:158` | `extract()` | match() → RegexCache | A | internal | DET+FP | keep | - | price with a direction word and a unit | ≈51 | ≈13 |
| R199 | `nlu/VietnameseParser.java:172` | `extract()` | match() → RegexCache | A | internal | DET+FP | keep | - | price range shape → ask | ≈46 | ≈10 |
| R200 | `nlu/VietnameseParser.java:177` | `extract()` | match() → RegexCache | A | internal | DET+FP | keep | - | "N sao" star rating | ≈10 | ≈14 |
| R201 | `nlu/VietnameseParser.java:179` | `extract()` | RegexCache.replaceAll | A | raw | DET+FP | keep | - | quoted destination / hotel name syntax | 0 | 0 |
| R202 | `nlu/VietnameseParser.java:180` | `extract()` | RegexCache.replaceAll | A | raw | DET+FP | keep | - | quoted destination / hotel name syntax | 0 | 0 |
| R203 | `nlu/VietnameseParser.java:181` | `extract()` | RegexCache.replaceAll | A | internal | DET+FP | keep | - | complete written dates (d/M/yyyy, "ngày d tháng M năm y") | ≈61 | ≈27 |
| R204 | `nlu/VietnameseParser.java:182` | `extract()` | RegexCache.replaceAll | C | internal | DET+FP | keep | - | consumed-words remover before the leftover check | ≈51 | ≈41 |
| R205 | `nlu/VietnameseParser.java:183` | `extract()` | RegexCache.replaceAll | A | internal | DET+FP | keep | - | price with a direction word and a unit | ≈51 | ≈13 |
| R206 | `nlu/VietnameseParser.java:184` | `extract()` | RegexCache.replaceAll | C | internal | DET+FP | keep | - | consumed-words remover before the leftover check | ≈173 | ≈57 |
| R207 | `nlu/VietnameseParser.java:185` | `extract()` | RegexCache.split | A | internal | DET+FP | keep | - | leftover tokens: fail closed on an unread word | ≈664 | ≈206 |
| R208 | `nlu/VietnameseSecurityPreflight.java:8` | `PRIVILEGED` | Pattern.compile | B | sentence | ALL | keep | - | refuse WRITE, injection, links and secrets before any NLU | 23 | 6 |
| R209 | `nlu/VietnameseSecurityPreflight.java:13` | `DOMAIN` | Pattern.compile | B | sentence | ALL | keep | - | refuse WRITE, injection, links and secrets before any NLU | 7 | 2 |
| R210 | `orchestration/ConversationCommitRules.java:25` | `validId()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R211 | `orchestration/ConversationStateCodec.java:44` | `encode()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R212 | `orchestration/ConversationStateCodec.java:58` | `decode()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R213 | `orchestration/PersonalState.java:56` | `reference()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R214 | `orchestration/PublicAgentApplication.java:104` | `read()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R215 | `orchestration/PublicAgentApplication.java:118` | `read()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R216 | `orchestration/PublicAgentApplication.java:132` | `select()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R217 | `orchestration/PublicAgentApplication.java:211` | `confirmCancelBooking()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R218 | `orchestration/RedisConversationStore.java:49` | `NAMESPACE` | Pattern.compile | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R219 | `orchestration/RedisConversationStore.java:50` | `KEY` | Pattern.compile | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R220 | `orchestration/SearchCriteriaState.java:62` | `validate()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R221 | `orchestration/SearchCriteriaState.java:70` | `validate()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R222 | `orchestration/SearchCriteriaState.java:73` | `validate()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R223 | `orchestration/TrustedCriteriaConfirmation.java:45` | `explicitInternalAction()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R224 | `orchestration/TrustedCriteriaConfirmation.java:46` | `explicitInternalAction()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R225 | `tools/GatewayPersonalBookings.java:91` | `exchange()` | String.split | A | nonuser | ALL | keep | - | content-type / ledger line split | n/a |  |
| R226 | `tools/GatewayPersonalBookings.java:115` | `uuid()` | String.matches | A | nonuser | ALL | keep | - | content-type / ledger line split | n/a |  |
| R227 | `tools/GatewayReadClient.java:77` | `MAX_BODY_BYTES` | String.split | A | nonuser | ALL | keep | - | content-type / ledger line split | n/a |  |
| R228 | `tools/GatewayReadClient.java:106` | `safeId()` | String.matches | A | nonuser | ALL | keep | - | content-type / ledger line split | n/a |  |
| R229 | `tools/PersonalBookings.java:66` | `booking()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R230 | `tools/PersonalBookings.java:66` | `booking()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R231 | `tools/PersonalBookings.java:113` | `code()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R232 | `tools/ToolArguments.java:136` | `validateSchema()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R233 | `tools/ToolArguments.java:159` | `uuid()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R234 | `tools/ToolExecutionContext.java:23` | `traceparent()` | String.matches | B | nonuser | ALL | keep | - | identifier / key / config / date shape check | n/a |  |
| R235 | `nlu/VietnameseParser.java:33` | `FILLERS` | word list | D | sentence | DET+FP + VAL | data | 3d | words carrying no constraint (leftover check and validator) | động |  |
| R236 | `nlu/ExtractionValidator.java:89` | `PII_WORDS` | word list | E | span | VAL | invariant | final | per-case span checks (hotel name position, empty filter phrase, PII-only span) | span |  |
| R237 | `nlu/DestinationLabels.java:23` | `reviewedDefaults` | word list | D | sentence | DET+FP | data | 3d | the 8 reviewed destination labels (word list) | động |  |
| R238 | `nlu/PriceExpressions.java:59` | `PREFIXES` | word list | A | span | VAL + DET+FP | keep | - | price direction words (business decisions 07-08/12) | span |  |
| R239 | `nlu/VietnameseNumbers.java:9` | `DIGITS` | word list | A | span | ALL | keep | - | number-word arithmetic | span |  |
