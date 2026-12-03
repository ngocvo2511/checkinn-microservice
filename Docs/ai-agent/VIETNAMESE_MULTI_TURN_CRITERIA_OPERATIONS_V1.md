# Vietnamese multi-turn criteria operations v1

28/11/2026. Bounded deterministic grammar; unsupported wording clarifies without Gemini.

|Operation|Supported examples|Resolution|
|---|---|---|
|Absolute replacement|Đổi sang Nha Trang; Đổi điểm đến sang Huế; Đổi thành 3 người lớn|Existing parser; inherit compatible accepted companions|
|Inheritance/no change|Còn lại giữ nguyên; Giữ nguyên ngày và số lượng khách|Retain omitted fields without defaults|
|Stars|Chỉ giữ khách sạn 4 sao; Bỏ giới hạn số sao|Replace exact set or CLEAR, no inferred range/addition|
|Remove price|Bỏ/Xóa/Không cần giới hạn giá nữa|CLEAR min/max and dependent exclusive metadata|
|Whole stay|Dời cả chuyến đi muộn hơn hai ngày; Dời cả chuyến đi thêm một ngày; Dời cả ngày nhận và trả phòng sớm hơn một ngày|Civil plusDays on both endpoints; duration preserved|
|Endpoint|Nhận phòng muộn hơn một ngày; Trả phòng sớm hơn một ngày|Change named endpoint, retain other, validate|
|Duration|Ở thêm hai đêm; Rút ngắn một đêm|Change departure from complete accepted stay|
|Occupancy delta|Thêm/Bớt một người lớn; Thêm hai trẻ em; Thêm/Giảm một phòng|Checked integer arithmetic; candidate tuple USER_PROVIDED|
|Named price delta|Giảm mức giá tối đa 500 nghìn; Tăng mức giá tối thiểu 100 nghìn|BigDecimal on named known bound, explicit nghìn/triệu/VND|
|Reset|Tìm lại từ đầu; Bắt đầu tìm khách sạn mới; Xóa các tiêu chí tìm kiếm trước|Clear search fields/references; never reset revision|

New relative number words are bounded one through ten; amounts must be positive, numeric syntax at most9 digits. Existing absolute number grammar remains unchanged. No synonym collection, dynamic execution, expression evaluator or model operation names.

## Atomicity and validation

All operations use one snapshot. Conflicting same-field mentions, mixed relative/absolute occupancy groups, invalid results or an unresolved clause reject the entire proposed change. `Đổi sang Huế, thêm một người lớn và bỏ giới hạn giá` applies all three only with an accepted adult base and valid result. Valid incomplete updates can accumulate; missing business slots alone do not roll them back.

Existing validator: rooms1..20, adults1..40, children0..40, strict civil dates, Vietnam-local past-arrival policy via injected Clock, departure after arrival and stay1..30 nights. Leap/month/year boundaries use LocalDate, never elapsed milliseconds. Overflow/nonpositive relative amounts reject. No children=0, extra room or default stay inference.

Nonnegative BigDecimal prices and min/max ordering remain mandatory; invalid ranges are not swapped. Explicit BigDecimal nodes avoid binary-double conversion even above2^53. Accepted VND/phòng/đêm or explicit undated reference semantics remain unchanged. Relative named bound changes preserve the other bound and compatible referencePriceExclusive; no LT→LTE conversion or reference→stay quote. Clearing price removes dependent metadata only. Dated strict-below remains existing clarification.

## Ambiguity and unsupported behavior

`Dời lại một ngày` lacks endpoint/direction; `Ở thêm hai đêm` without complete dates lacks a base. `Thêm một người`, `Bớt hai khách`, `Đi thêm một bạn`, `thêm một gia đình` do not establish adults/children. `Giảm ngân sách 500 nghìn` does not name a bound. Missing base/unit, crossed bounds, zero rooms, amenities without mappings and conflicting clauses clarify/reject atomically.

No new weekend/week/month policy, subjective room ranking, fuzzy entity matching, star-set addition or general budget inference. Ordinary discovery retains compatible existing criteria; only explicit reset clears them. Destination change with an existing hotel-name criterion asks about that conflict.

## Confirmation

Complete explicit absolute adults+children+rooms retains D3 chat semantics. Partial/relative updates retain known counts as USER_PROVIDED and cannot confirm an inherited tuple. A bare number fills only one exact current pending numeric slot and remains unconfirmed with its companions. `Đúng rồi`, `Ừ, vậy đi`, `Giữ nguyên` never authorizes booking/payment/refund or occupancy confirmation. Whether relative instructions can confirm a new tuple requires product review; current behavior is conservative.

[Evaluation and limitations](VIETNAMESE_CONTEXT_AWARE_CONVERSATION_EVALUATION_V1.md).
