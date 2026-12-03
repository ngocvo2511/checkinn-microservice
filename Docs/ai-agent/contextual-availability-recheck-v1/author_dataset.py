"""Batch 10B.5C-R: authors the targeted Gateway dataset (expected outcomes from policy, written before the formal run).
Usage: python author_dataset.py   -> writes targeted-dataset-v1.json (refuses to overwrite; a change needs a new version)."""
import json, pathlib, sys

HERE = pathlib.Path(__file__).resolve().parent
OUT = HERE / "targeted-dataset-v1.json"
V1 = HERE.parent / "gateway-ordered-ingress-v1" / "targeted-dataset-v1.json"

NEW, OLD = {"checkIn": "2026-12-05", "checkOut": "2026-12-07"}, {"checkIn": "2026-12-01", "checkOut": "2026-12-03"}
SETUP = {"setupOccupancyConfirmed": True, "setupSelectionType": "ROOM"}


def recheck(available, check_in="2026-12-05", check_out="2026-12-07"):
    """Selected D3-confirmed room, stay-only change: identity kept, fresh A04 then A05 for the new pair, no hold claim."""
    return {**SETUP, "http": 200, "status": "GROUNDED", "outcome": "ANSWER", "criteriaRevisionDelta": 1,
            "checkIn": check_in, "checkOut": check_out, "selectionType": "ROOM", "selectedRoomRetained": True,
            "occupancyConfirmed": True, "freshRoomReads": 1, "availabilityReads": 1,
            "availabilityCheckIn": check_in, "availabilityCheckOut": check_out, "availabilityQuantity": "1",
            "availabilityRoomIsSelected": True, "availabilityCard": True, "available": available,
            "availableRooms": 2 if available else 0, "availableTrueInResponse": available, "notAHold": True,
            "stateAvailabilityAtCurrentRevisionOnly": True}


def no_change(status):
    """Rejected/ambiguous date text: nothing applied, no READ, selection untouched."""
    return {**SETUP, "http": 200, "status": status, "outcome": "CLARIFICATION", "criteriaRevisionDelta": 0, **OLD,
            "selectionType": "ROOM", "selectedRoomRetained": True, "freshRoomReads": 0, "availabilityReads": 0, "availabilityCard": False}


def dropped(extra):
    """Selection must not survive; no availability READ or claim."""
    return {**SETUP, "http": 200, "criteriaRevisionDelta": 1, "selectionType": None, "selectedRoomRetained": False,
            "availabilityReads": 0, "availabilityCard": False, "availableTrueInResponse": False, **extra}


S = [
    ("CR01", "A_DATE_CHANGE", "Shorthand range 5–7/12/2026, selected room, available", False, recheck(True)),
    ("CR02", "A_DATE_CHANGE", "Full range 05/12/2026 đến 07/12/2026, unavailable", True, recheck(False)),
    ("CR03", "A_DATE_CHANGE", "Explicit retention 'Vẫn phòng này nhưng đổi ngày sang 5-7/12/2026'", True, recheck(False)),
    ("CR04", "A_DATE_CHANGE", "Relative shift 'Dời lịch thêm 2 ngày' (01–03 → 03–05)", False, recheck(True, "2026-12-03", "2026-12-05")),
    ("CR05", "B_INVALID", "Invalid calendar date 30–32/12/2026", True, no_change("NLU_CLARIFICATION")),
    ("CR06", "B_INVALID", "Out-of-order 7–5/12/2026 then ambiguous 'hoặc' range", True,
     {**no_change("INVALID_CRITERIA"), "ambiguousHttp": 200, "ambiguousStatus": "NLU_CLARIFICATION", "ambiguousReads": 0, "ambiguousCheckIn": "2026-12-01"}),
    ("CR07", "C_SELECTION", "Expired selection (TTL elapsed) with explicit retention → reselect, no READ", True,
     dropped({"status": "SELECTION_REQUIRED", "outcome": "CLARIFICATION", **NEW, "freshRoomReads": 0})),
    ("CR08", "C_SELECTION", "Destination change drops the selected room", True, dropped({})),
    ("CR09", "C_SELECTION", "Date change combined with destination change drops the selected room", True, dropped({**NEW})),
    ("CR10", "D_OCCUPANCY", "Selected room without D3-confirmed occupancy: identity kept, availability needs confirmation", True,
     {"setupOccupancyConfirmed": False, "setupSelectionType": "ROOM", "http": 200, "status": "NEED_OCCUPANCY", "outcome": "CLARIFICATION",
      "criteriaRevisionDelta": 1, **NEW, "selectionType": "ROOM", "selectedRoomRetained": True, "occupancyConfirmed": False,
      "freshRoomReads": 0, "availabilityReads": 0, "availabilityCard": False}),
    ("CR11", "D_OCCUPANCY", "Date change plus relative occupancy edit: not confirmed, no availability", True,
     dropped({"status": "NEED_OCCUPANCY", "outcome": "CLARIFICATION", **NEW, "occupancyConfirmed": False, "pendingConfirmationIssued": True})),
    ("CR12", "E_FAILURE", "Fresh availability READ fails after an earlier AVAILABLE for the old dates", True,
     {**SETUP, "oldDatesAvailableObserved": True, "http": 200, "status": "READ_UNAVAILABLE", "outcome": "UNAVAILABLE", "criteriaRevisionDelta": 1,
      **NEW, "selectedRoomRetained": True, "freshRoomReads": 1, "availabilityReads": 1, "availabilityCard": False,
      "availableTrueInResponse": False, "stateAvailableTrueAtCurrentRevision": False}),
    ("E30-CURRENT-POLICY-V1", "F_E30_CURRENT_POLICY", "E30 under current D3: superseded old check, retained R1, fresh unavailable recheck", True,
     {**recheck(False), "oldTurnDispatchedOldDates": True, "oldTurn": "409:REQUEST_SUPERSEDED", "oldContentFree": True,
      "oldReadStillBlockedWhenLatestReturned": True, "r1CancellationRequested": True, "r1Committed": False,
      "snapshotRevisionUnchangedByLateResult": True, "snapshotSelectionRetained": True, "lateAvailableInStateOrSnapshot": False,
      "oldDatesInState": False}),
]

if OUT.exists():
    sys.exit("targeted-dataset-v1.json exists; a change needs a new version")
original = next(s for s in json.loads(V1.read_text(encoding="utf-8"))["scenarios"] if s["id"] == "L03")
scenarios = [{"id": i, "group": g, "title": t, "critical": c, "expect": e} for i, g, t, c, e in S]
scenarios.append({**original, "note": "Historical E30 replay, copied unchanged from gateway-ordered-ingress-v1 (original manifest oracle). Reported separately; never counted as a current-policy PASS."})
OUT.write_text(json.dumps({
    "datasetVersion": "contextual-availability-recheck-targeted-v1", "batch": "10B.5C-R", "syntheticOnly": True,
    "visibility": "VISIBLE_DEVELOPMENT_EVALUATION_NOT_BLINDED",
    "oracle": "A scenario passes iff every key in expect equals the observed value, plus noCredentialLeakage and readOnlyAnonymousDispatch. "
              "Expected values follow the batch requirements and current D3 policy; they were written before the formal run.",
    "scenarioCount": len(scenarios), "scenarios": scenarios}, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
print("wrote", OUT.name, len(scenarios))
