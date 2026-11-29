# Trusted context and reference resolution v1

28/11/2026. Existing ConversationState/SearchCriteriaState and authority components remain the only source of truth.

## Pending questions and confirmation

PendingClarification contains one expected slot plus conversation ID/revision and criteria revision. Numeric short answers require exactly one current ADULTS/CHILDREN/ROOMS question; a civil date can complete an exact CHECK_IN/CHECK_OUT question. Reviewed destination labels use the literal parser. Multiple missing numeric fields do not give a bare number meaning. Assistant prose/transcript is never authoritative input.

Pending state is recomputed from the final backend clarification/new revision. It clears when no exact question exists or a selection/confirmation event changes context. Reset requests a new destination. Stale/cancelled requests do not commit new pending state. Unrelated/ambiguous requests cannot leave a stale numeric question for later reuse. No pending generic confirmation target was added; all generic affirmations clarify and preserve D3. Relative/partial occupancy cannot retain stale tuple confirmation.

## Recognition, identity, READ authority

Recognition returns an ordinal, selected intent or comparison reference without an ID. Hotel ordinals resolve only through current-conversation ResultSetReferences, privately issued from rendered fresh A01 cards after strict-price filtering. Scope, criteria revision, bounds, session expiry, future-clock and identity expiry are checked. The object contains identity/name/ordinal only, never prices/inventory.

`Khách sạn đầu tiên`, `Khách sạn thứ hai` and bounded numeric ordinals may request fresh A02. A grounded ordinal A02 result binds an explicit hotel selection using existing SelectedTarget authority. `Khách sạn này/vừa chọn` requires that eligible selection. `Phòng này/vừa xem/vừa chọn` requires an existing room selection; A02/A03/A04 evidence and hotel-room parent validation remain unchanged. VHY1-038 recognition alone never creates a room identity.

Result-set identity TTL remains300 seconds; selected-entity/evidence validity remains30 seconds. Existing30-second fact freshness is separate. Prior-turn A01/A05 inventory is never CURRENT even within30 seconds. Comparison never extends the identity TTL. No assistant-text/raw-ID/fuzzy-name fallback.

## Invalidation matrix

|Event|Selection|Result references|Evidence|Pending|
|---|---|---|---|---|
|Criteria value/provenance edit|Invalidate by criteria revision|Invalidate|Old revision ineligible|Recompute exact question|
|Compatible no-op|Existing validity/TTL|Existing validity/TTL|Existing per-tool freshness|Recompute, never blindly replay|
|Explicit reset|Clear|Clear|Prior criteria facts unusable|New destination question|
|Ordinal + grounded fresh A02|Bind verified hotel|Preserve valid identities|Fresh details only|Clear/recompute|
|Transient comparison failure|Existing validity|Preserve identity TTL without extending|No old price fallback|No stale question reuse|
|Fresh404/approval denial in comparison|Existing validity|Drop pair binding|Invalidate failed refresh|Recompute|
|Expired/foreign/out-of-bounds reference|Do not resolve|Retained object gives no authority|No unauthorized refresh|No imported question|
|Stale/busy/cancelled turn|No commit|No commit|No new authoritative commit|No commit|

The matrix preserves existing strict criteria-revision invalidation, including filters/provenance. No looser selection compatibility rule is invented.

## Comparison

Existing ComparisonRouting/D2 handles bounded hotel pairs. Unqualified `hai khách sạn vừa rồi` requires exactly two issued identities; explicit first/second ordinals can address a larger set. Names require exact unique normalized matches. Missing/expired/foreign/out-of-range targets clarify with0 READs.

Resolved pairs require fresh A01+A02+A02 through one PolicyExecutor/TurnBudget. Matched A01 offers provide price comparison; A02 lowestBasePrice is not substituted. Partial/outage responses never invent missing facts or reuse cached prices. GroundingGate owns factual claims. Subjective room-pair ranking remains unsupported. Positive selected-room A04 and existing D3/A05 controls are supplemental; no new catalog tool.

## Revision, cancellation and ownership

Exclusive lease rejects stale/busy revision before relative resolution; competing updates cannot both overwrite one snapshot. No automatic rebase/retry. Cancellation/deadline/session expiry are checked before commit, including cancellation during fake provider dispatch. Reset keeps revisions monotonic. State and reference bindings prevent internal cross-conversation reuse.

Local IDs/object capabilities do not prove authenticated ownership. No JWT/public/Gateway ingress, distributed state, supersession or latest-response delivery was implemented. Internal concurrency tests do not satisfy E30. E30/FULL_AGENT_E2E NOT_RUN; D07/D08 unaccepted.
