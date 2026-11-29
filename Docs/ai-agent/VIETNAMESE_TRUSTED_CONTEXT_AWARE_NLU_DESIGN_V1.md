# Trusted context-aware Vietnamese NLU design v1

28/11/2026. Internal development candidate. Direction: DETERMINISTIC_NLU_WITH_OPTIONAL_LLM_ASSISTANCE. Existing optional LLM responsibilities/contracts remain unchanged.

## Responsibility and snapshot

ConversationStore.begin(id, expectedRevision) owns admission and supplies the existing immutable ConversationState. SearchCriteriaState remains criteria authority. Slots defensively copy JsonNodes; maps/lists are immutable. ResultSetReferences/SelectedTarget have private issuance and immutable bindings. VietnameseContextResolver returns an immutable absolute patch and bounded reset/browse/reference/comparison/clarification metadata; it cannot mutate the store or execute tools.

Trusted context includes accepted criteria/provenance, backend revisions, eligible issued references/selections, fresh projected evidence and a current backend pending question. Raw JSON, arbitrary client history, confirmed=true, model provenance/revisions/IDs, assistant prose and stale prices are not authoritative. Conversation revision and criteria revision remain distinct.

Existing state retains identity/revision, bounded history summaries, criteria, evidence, selection/result set, confirmation receipts/time and activity/expiry. New pending state contains only an exact single slot and conversation/criteria revision binding. Existing history summaries and per-turn AtomicBoolean/TurnBudget retain intent/cancellation responsibilities; no parallel last-intent memory or generic dialogue system.

## Pipeline

1. Feature/size/security/scope checks and existing exclusive lease/revision admission.
2. Deterministic safety and bounded selected/comparison recognition.
3. Resolve pending answer, reset or relative operations from one immutable snapshot.
4. Preserve whole supported parser clauses before composing new explicit clauses; reject unconsumed constraints.
5. Compile to existing REPLACE/CLEAR slots and inherit only accepted compatible companions.
6. Validate complete resulting SearchCriteriaState without mutation.
7. Existing orchestration selects scope; PolicyExecutor authorizes/executes fixed READs.
8. GroundingGate renders verified facts; existing lease commits one conversation revision.

Integration: `AgentOrchestrator.turnVietnameseWithContext`, an internal Java seam sharing one budget/lease. No nested turn/budget reset. Existing deterministic/LLM methods remain compatible. Context NLU model calls0; ordinary response planning can still use the configured fake provider internally.

## Operations, provenance and failures

NO_CHANGE means omission; REPLACE/CLEAR use existing slots. New relative recognitions compile to absolute patches, not arbitrary expressions/model operation names. Explicit reset clears current search slots, selection/references/pending search context, preserving monotonic revision and confirmation receipts.

Destination replacement retains compatible dates/occupancy/filters; a hotel-name conflict clarifies atomically. A named absolute endpoint may inherit its accepted companion only after range validation. Relative dates require complete trusted stay. Partial/relative occupancy retains known role counts but marks the whole candidate USER_PROVIDED. Only a complete explicit absolute tuple receives existing D3 chat semantics; no stale confirmation reuse or generic affirmation capability.

Any unresolved clause returns empty patch and clarification. Conflicting/invalid operations do not mutate state. Valid incomplete updates accumulate and ask for remaining slots. Absolute validation retains existing INVALID_CRITERIA safe messages; invalid relative composition returns INVALID_NLU. The frozen oracle's category disagreement is preserved explicitly.

Expected revision is checked before interpretation. No automatic rebase. Cancellation/deadline/session expiry rechecked before commit. Cancelled/stale/busy turns cannot overwrite state. Criteria revisions retain existing value/provenance increment behavior. Conversation/reference bindings prevent internal foreign-state reuse.

## Future integration boundaries

D1 browse, D2 freshness, D3 confirmation, A01–A10 and OFF/FAKE/liveOFF are unchanged. No public endpoint, JWT/ownership adapter, frontend, database, distributed coordination or persistence. Local session IDs/object identity are not authenticated ownership. Ordered ingress, supersession and latest-response delivery require future work. E30/FULL_AGENT_E2E NOT_RUN; D07/D08 unaccepted.

[Operations](VIETNAMESE_MULTI_TURN_CRITERIA_OPERATIONS_V1.md), [state/reference policy](AI_AGENT_TRUSTED_CONTEXT_AND_REFERENCE_RESOLUTION_V1.md), [measured failures](VIETNAMESE_CONTEXT_AWARE_NLU_REMAINING_FAILURE_ANALYSIS_V1.md).
