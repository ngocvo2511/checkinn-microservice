# AI Agent Trusted UI Selection and Occupancy Confirmation V1 (Batch 10B.5B, Phases G/H)

## 1. Selection trust model

A client selection is a *request* to select an entity; it is never domain evidence. The backend admits it only if the
submitted opaque `reference` equals one of the references it can derive **now** from the owned conversation's state.

**Reference value** = `ref_` + base64url(SHA-256(binding inputs))[24 bytes]. No signing key is needed because the value is
only ever compared with server-side state:

| Kind | Bound inputs | Issued from | Resolution path |
| --- | --- | --- | --- |
| Search-result hotel | conversation ID, result-set criteria revision, result-set expiry instant, ordinal, hotel ID | `ResultSetReferences` (minted only from rendered, conformance-filtered A01 facts) | existing context DETAIL path: `resolveOne` + identity re-check under the owned lease → fresh A02 READ → `SelectedTarget.bind` |
| Hotel detail | conversation ID, criteria revision, evidence ID, type HOTEL, ordinal 0, hotel ID | current A02 evidence | `selectTargetOwned` → `SelectedTarget.bind` (no model, no tool) |
| Room (list/detail) | conversation ID, criteria revision, evidence ID, type ROOM, ordinal, hotel ID, room-type ID | current A03 rooms / A04 evidence with verified room→hotel relationship | `selectTargetOwned` → `SelectedTarget.bind` (re-validates parent hotel) |

Evidence IDs are random UUIDs that are never exposed, so references for evidence that was never rendered are
unguessable; a forged value for an entry the owner could legitimately select gains nothing. References are emitted only
on cards built from `GroundingGate` facts; nonconforming/ungrounded cards get none.

**Preserved TTLs** (unchanged): result set 300 s, evidence/selection 30 s. Re-sending a reference never refreshes TTL.
A selected identity is not price/availability evidence; D2 still requires fresh READ evidence for those answers.

**Rejections (all tested):** raw hotel/room ID (400 format), forged well-formed reference, reference of user B, reference
of another conversation of the same user, expired (301 s), invalidated by destination change, nonconforming card
(none issued), client-sent `hotelId`/`roomTypeId`/`hotelScope`/`verifiedPrice`/`available` (400 `UNKNOWN_FIELD`),
duplicate/ambiguous match (refused by construction). Rejections are 409 `SELECTION_NOT_ADMITTED` (or 404 for a foreign
conversation) with zero state change, model calls and dispatches. Hotel/room type confusion is impossible because the
type is part of the binding, not a request field; wrong room-parent relationships are refused in candidate derivation
and again by `SelectedTarget.bind`.

**Room selection** is supported from verified A03 room-list and A04 room-detail evidence; no arbitrary room lookup was
added. Limitation: references are returned only in turn responses (not in `GET` snapshots), and room/detail references
live only 30 s (existing evidence TTL).

## 2. Occupancy confirmation (D3)

- Event: `POST …/confirmations` with `confirmationType: "OCCUPANCY"` and the full tuple. No `confirmed: true`, no
  provenance field, no `USER_CONFIRMED` from the client (all rejected as unknown fields/invalid type).
- **Target**: `PublicAgentView.pendingOccupancy` — the server-side `adults/children/rooms` slots, all present, integral,
  not model-proposed and not yet all `USER_CONFIRMED`. Exposed as `pendingConfirmation`.
- **Admission**: owner, conversation, current `expectedRevision`, and the submitted tuple **equal** to the target. A
  different tuple is rejected (409 `CONFIRMATION_NOT_ADMITTED`); the user must change criteria by message first.
  Missing fields are 400 (children are never defaulted, adults never inferred).
- **Provenance**: the backend mints the existing package-private `TrustedCriteriaConfirmation.explicitInternalAction`
  bound to the exact state object, revision, criteria revision, a fresh event ID and the server clock, and commits via
  `confirmCriteriaOwned` (owner-checked lease). `validatedPatch` keeps its existing checks (30 s window, replay receipts,
  monotonic time, complete occupancy). Only then do slots become `USER_CONFIRMED`.
- **Invalidation**: any later occupancy edit ("Thêm một phòng", "Thêm một người lớn", reset) replaces the whole group as
  `USER_PROVIDED` (existing D3 rule), so the old confirmation no longer applies and a new confirmation is required
  (tested). Stale-revision confirmations → 409 `STALE_REVISION`; replay after confirmation → 409 (no pending target).
- A confirmation is not a booking, payment or availability verification.

## 3. Evidence

`public-agent-api-v1/trusted-selection-matrix-v1.json`, `trusted-confirmation-matrix-v1.json`,
`mutation-sensitivity-v1.json` (a test-only adapter that trusts the client tuple is detected by the cohort predicate).
