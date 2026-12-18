# Phase 10 step 4 (v4-r3; v4-r4 holdout-v4; v4-r5 holdout-v5): proof that the DETERMINISTIC (regex) path does not understand the step 4 sentences.
# For every non-setup turn of advanced-dev-v2 and of groups 12-16 of advanced-holdout-v4, from a DETERMINISTIC dry run
# (deterministic.json): ASKS = criteria unchanged, no READ of a hotel, status neither GROUNDED nor UNSUPPORTED.
# Also lists failed setup turns. Usage: python det_new_groups.py <dry-run root> <phase10 datasets dir> [out.tsv]
import json, sys, csv
from pathlib import Path
root, labels_dir = Path(sys.argv[1]), Path(sys.argv[2])
rows, bad = [], 0
for det in sorted(root.rglob("deterministic.json")):
    dataset = json.loads((det.parent / "run.json").read_text(encoding="utf-8"))["dataset"]
    labels = {c["id"]: c for c in json.loads((labels_dir / f"{dataset}.json").read_text(encoding="utf-8"))["cases"]}
    for c in json.loads(det.read_text(encoding="utf-8"))["cases"]:
        label = labels[c["caseId"]]; group = int(label["category"][:2])
        for i, t in enumerate(c["turns"]):
            lt = label["turns"][i]
            if lt.get("setup"):
                if not t.get("correct"): bad += 1; rows.append([dataset, c["caseId"], label["category"], f"t{i+1}", "SETUP_FAILED", t.get("status"), ""])
                continue
            if dataset.startswith("advanced-holdout-") and group < 12: continue
            prev = c["turns"][i - 1].get("appliedAfterTurn") if i else {}
            asks = t.get("appliedAfterTurn") == prev and not t.get("readHotelIds") and t.get("status") not in ("GROUNDED", "UNSUPPORTED")
            bad += 0 if asks else 1
            rows.append([dataset, c["caseId"], label["category"], f"t{i+1}", "ASKS" if asks else "UNDERSTOOD", t.get("status"), t.get("input")])
for r in rows:
    if r[4] != "ASKS": print("\t".join(map(str, r)))
print("turns", len(rows), "not asking or setup failed", bad)
if len(sys.argv) > 3:
    with open(sys.argv[3], "w", encoding="utf-8", newline="") as f:
        w = csv.writer(f, delimiter="\t", lineterminator="\n"); w.writerow(["dataset", "case", "group", "turn", "det", "status", "sentence"]); w.writerows(rows)
