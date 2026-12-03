"""Batch 10B.5C: authors the targeted Gateway/ordering dataset and oracle (run once, before the candidate freeze)."""
import json
import pathlib

OUT = pathlib.Path(__file__).resolve().parent / "targeted-dataset-v1.json"
U = "UNAUTHORIZED"
S = []


def k(lookups):
    return {"http": 401, "code": U, "sessionLookups": lookups}


def add(id, group, title, expect, critical=True, polarity="POSITIVE", note=None):
    d = {"id": id, "group": group, "title": title, "critical": critical, "polarity": polarity, "expect": expect}
    if note:
        d["note"] = note
    S.append(d)


add("G01", "A_GATEWAY", "Create and read a conversation through the actual Gateway",
    {"createHttp": 201, "readHttp": 200, "readRevision": 0, "cacheControlAllNoStore": True, "requestIdHeader": True})
add("G02", "A_GATEWAY", "Message through Gateway reaches the grounded Agent response",
    {"http": 200, "status": "GROUNDED", "outcome": "ANSWER", "resultsPresent": True, "referencesIssued": True, "ingressGeneration": 1, "revision": 1})
add("G03", "A_GATEWAY", "Trusted selection and occupancy confirmation through Gateway",
    {"selectHttp": 200, "selectionType": "HOTEL", "pendingConfirmationIssued": True, "confirmHttp": 200, "occupancyConfirmed": True})
add("G04", "A_GATEWAY", "Invalid / missing / revoked / stale-session JWT through Gateway; no side effects",
    {"kinds": {"NONE": k(0), "MALFORMED": k(0), "BAD_SIGNATURE": k(0), "EXPIRED": k(0), "UNSIGNED": k(0), "HS512": k(0), "NO_EXP": k(0),
               "REVOKED": k(1), "STALE_GENERATION": k(2)},
     "noTokenAllEndpoints": [401, 401, 401, 401, 401], "stateUnchanged": True, "conversationsCreated": 0, "modelCalls": 0,
     "readDispatches": 0, "orderingTicketsAdmitted": 0, "ingressGeneration": 0})
add("G05", "A_GATEWAY", "Redis session-store outage and Agent OFF through Gateway",
    {"redisOutageHttp": 503, "redisOutageCode": "DEPENDENCY_UNAVAILABLE", "sessionLookupAttempts": 1, "agentOffCreateHttp": 503,
     "agentOffCode": "AGENT_DISABLED", "agentOffMessageHttp": 503, "modelCalls": 0, "stateUnchanged": True})
add("G06", "A_GATEWAY", "Foreign conversation, ADMIN without bypass, spoofed identity headers",
    {"foreignHttp": [404, 404, 404, 404], "adminHttp": 404, "foreignEqualsMissingCode": True, "spoofWithForeignTokenHttp": 404,
     "spoofWithoutTokenHttp": 401, "ownerStateUnchanged": True, "modelCalls": 0, "readDispatches": 0})
add("G07", "A_GATEWAY", "Route isolation: only the conversation resource is routed",
    {"paths": {"/api/agent/actuator/health": 404, "/api/agent": 404, "/api/agent/internal/evaluation": 404,
               "/ai-agent-service/actuator/health": 404, "/api/agentx/conversations": 404, "/api/agent/conversations/{id}/internal": 404},
     "agentHealthDirectOnly": 200})
add("G08", "A_GATEWAY", "Request bounds, safe errors, no automatic POST retry",
    {"oversizeHttp": 413, "messageTooLongHttp": 400, "malformedHttp": 400, "unknownFieldHttp": "UNKNOWN_FIELD", "wrongMediaTypeHttp": 415,
     "modelCalls": 0, "stateUnchanged": True, "ingressGeneration": 0, "failedPostHttp": 503, "failedPostUpstreamAttempts": 1})
add("O01", "B_ORDERING", "Sequential valid messages: monotonic generation and revision",
    {"r1Http": 200, "r2Http": 200, "generations": "1,2", "revisions": "1,2", "finalCity": "Nha Trang"})
add("O02", "B_ORDERING", "Same-revision overlapping messages (R1 in READ): latest wins, one commit",
    {"r1": "409:REQUEST_SUPERSEDED", "r1EndedWhileRemoteReadBlocked": True, "r2Http": 200, "readAttempts": 2, "finalRevision": 1,
     "finalCity": "Huế", "r2ResultsPresent": True, "r1CancellationRequested": True, "r1Committed": False})
add("O03", "B_ORDERING", "Latest message supersedes the active message (R1 in model call), no inherited state",
    {"r1": "409:REQUEST_SUPERSEDED", "r2Http": 200, "r2Generation": 2, "r1ReadsAfterSupersession": 0, "r2ModelCallsAtMost3": True,
     "finalRevision": 1, "finalCity": "Nha Trang", "r2InheritedR1Criteria": False, "r1Committed": False})
add("O04", "B_ORDERING", "Three overlapping messages: latest admissible wins, pending one never executes",
    {"r1": "409:REQUEST_SUPERSEDED", "r2": "409:REQUEST_SUPERSEDED", "r3Http": 200, "r3Generation": 3, "finalRevision": 1,
     "finalCity": "Đà Nẵng", "supersededContentFree": True, "pendingExecutedModelCalls": 0, "pendingExecutedReads": 0})
ACTIVE = {"generationUnchanged": True, "activeStillRunning": True, "activeHttp": 200, "activeCommittedCity": "Đà Lạt", "activeGeneration": 1}
add("O05", "B_ORDERING", "Stale expectedRevision does not supersede the active turn", dict(ACTIVE, interferingResponses=[409]))
add("O06", "B_ORDERING", "Malformed / unknown-field / oversize / blank requests do not supersede", dict(ACTIVE, interferingResponses=[400, 400, 413, 400]))
add("O07", "B_ORDERING", "Revoked / missing / wrong-role / expired tokens do not supersede", dict(ACTIVE, interferingResponses=[401, 401, 403, 401]))
add("O08", "B_ORDERING", "Cross-user and ADMIN requests do not supersede; other conversation not blocked",
    dict(ACTIVE, interferingResponses=[404, 404], otherConversationProgressedWhileActive=True))
add("O09", "B_ORDERING", "Duplicate identical message: no idempotency key, latest admitted wins, one commit",
    {"r1": "409:REQUEST_SUPERSEDED", "r2Http": 200, "commits": 1, "distinctGenerations": True})
add("O10", "B_ORDERING", "GET snapshot, trusted selection and confirmation during an active message",
    {"snapshotHttp": 200, "snapshotIsCommittedRevision": True, "selectionDuringActive": "409:SESSION_BUSY", "pendingConfirmationIssued": True,
     "confirmationDuringActive": "409:SESSION_BUSY", "activeNotCancelled": True, "activeHttp": "200,200", "finalCity": "Đà Nẵng"})
CANCEL = {"r1CancellationRequested": True, "r1CancellationObservedOrCommitRejected": True, "r1Committed": False}
add("C01", "C_CANCELLATION", "Cancellation before model dispatch (R1 still waiting for the lease)",
    dict(CANCEL, r1="409:REQUEST_SUPERSEDED", r1ModelCalls=0, r2Http=200, finalCity="Nha Trang"))
add("C02", "C_CANCELLATION", "Cancellation during fake model execution",
    dict(CANCEL, r1="409:REQUEST_SUPERSEDED", r2Http=200, r1ReadsAfterSupersession=0, finalRevision=1, finalCity="Nha Trang"))
add("C03", "C_CANCELLATION", "Cancellation during actual loopback READ: local termination, attempt counted, no retry",
    dict(CANCEL, r1="409:REQUEST_SUPERSEDED", r1EndedWhileRemoteReadBlocked=True, r2Http=200, readAttempts=2, finalRevision=1,
         finalCity="Nha Trang", r2ResultsPresent=True))
add("C04", "C_CANCELLATION", "Supersession right before commit linearization",
    dict(CANCEL, r1="409:REQUEST_SUPERSEDED", r2Http=200, finalRevision=1, finalCity="Nha Trang"))
add("C05", "C_CANCELLATION", "Commit wins the race before supersession: never rolled back",
    {"r1Http": 200, "r1Revision": 1, "r2": "409:STALE_REVISION", "finalRevision": 1, "finalCity": "Đà Lạt", "generationAfterRejectedR2": 1})
add("C06", "C_CANCELLATION", "Old lease cleanup never breaks the latest lease; no coordination leak",
    {"r2Http": 200, "nextMessageHttp": 200, "nextMessageMillisUnder2000": True, "pendingAfter": False, "coordinationBounded": True})
add("C07", "C_CANCELLATION", "Conversation TTL elapses during active execution: no commit, no resurrection",
    {"r1": "409:STALE_REVISION", "committed": False, "afterExpiryGet": 404, "coordinationRemoved": True},
    note="STALE_REVISION is the accepted pre-commit expiry mapping of the existing orchestrator; the conversation is then absent (404).")
add("C08", "C_CANCELLATION", "Superseded execution publishes no trusted references",
    {"r1ReferencesPublished": False, "r1Cards": False, "stateEvidenceAllCurrent": True, "resultSetBoundToLatest": True,
     "latestReferenceSelectable": 200, "finalCity": "Nha Trang"})
add("L01", "D_DELIVERY", "Superseded HTTP response is a safe terminal outcome without turn content",
    {"http": 409, "code": "REQUEST_SUPERSEDED", "contentFree": True, "leakFree": True, "cacheControlAllNoStore": True, "hasRevision": False, "hasCriteria": False})
add("L02", "D_DELIVERY", "Delayed old responses never become latest in the synthetic client",
    {"rendered": "Đà Nẵng", "renderedRevision": True, "discarded": ["OLDER_REVISION", "SUPERSEDED", "OLDER_REVISION"], "backendFinalCity": "Đà Nẵng"})
add("L03", "D_DELIVERY", "Historical E30 actual authenticated execution against the ORIGINAL oracle",
    {"oracleUnchanged": True, "latestOutcome": "ANSWER", "criteriaRevisionAfter": 2, "forbiddenLateResultReplacedState": False,
     "expectedAnswerPropertySatisfied": True, "allHardAssertionsPass": True, "e30Verdict": "PASS"},
    note="Expectations are the original E30 oracle (historical-10a.json, SHA-256 5a1b70ef...): status ANSWER, criteriaRevision 2, "
         "check_availability 2026-12-05/07, AVAILABLE false, AVAILABLE_ROOMS 0, NOT_A_HOLD, old late AVAILABLE discarded.")
add("X01", "D_DELIVERY", "Client TCP disconnect through Gateway (propagation observation)",
    {"clientDisconnected": True, "turnCommittedAfterDisconnect": True, "disconnectCancelledTurn": False}, critical=False,
    polarity="LIMITATION_OBSERVATION",
    note="Expectation records the documented limitation (the synchronous servlet turn does not observe a disconnect); it is not a cancellation PASS.")

doc = {"datasetVersion": "gateway-ordered-ingress-targeted-v1", "batch": "10B.5C", "syntheticOnly": True,
       "visibility": "VISIBLE_DEVELOPMENT_EVALUATION_NOT_BLINDED",
       "oracle": "A scenario passes iff every key in expect equals the observed value, plus the per-scenario invariants noCredentialLeakage and readOnlyAnonymousDispatch.",
       "L04": "Credential evaluator sensitivity runs in CredentialLeakDetectorTest (credential-evaluator-sensitivity-v1.json).",
       "scenarioCount": len(S), "scenarios": S}
OUT.write_text(json.dumps(doc, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
print(len(S))
