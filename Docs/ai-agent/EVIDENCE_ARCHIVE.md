# Agent evaluation evidence archive

Large historical run outputs are stored as a GitHub Release asset rather than
repeated JSON payloads in the source tree. Design documents, summary reports,
datasets, oracles, freeze/hash manifests and JSON read directly by the current
Java code/tests remain in Git. No application behavior or recorded result changed.

## Download and verify

- [Evidence release](https://github.com/ngocvo2511/checkinn-microservice/releases/tag/docs-agent-evidence-2026-11-29)
- [ZIP archive](https://github.com/ngocvo2511/checkinn-microservice/releases/download/docs-agent-evidence-2026-11-29/agent-evidence-2026-11-29.zip)
- [Committed file/checksum manifest](archive/2026-11-29.manifest.json)

140 JSON files, 19.43 MiB of original worktree bytes, compressed to 1.41 MiB.
Source commit: `347efc1dd346d8384dbd2a47ac453f9540360d12`.
ZIP SHA-256: `510f5a6688ed7cb0effc298de1a6ce2da01f4f885099b2353ef7ad2ee6ab644d`.

From the repository root (Python 3.10+):

```powershell
New-Item -ItemType Directory -Force .local/agent-evidence
# Or download the ZIP from the link above into this directory.
gh release download docs-agent-evidence-2026-11-29 --pattern agent-evidence-2026-11-29.zip --dir .local/agent-evidence
python tools/agent-evidence.py verify .local/agent-evidence/agent-evidence-2026-11-29.zip
python tools/agent-evidence.py restore .local/agent-evidence/agent-evidence-2026-11-29.zip
```

Default restoration writes beneath `.local/agent-evidence/restored/`, preserving
`Docs/ai-agent/...` paths. The tool verifies the ZIP and every file checksum,
rejects unsafe members, and refuses to overwrite conflicting existing files.
It restores bytes only; it does not run Python evaluation scripts, Java entry
points, services, provider calls or migrations.

Normal Maven tests need no download/restoration. For an intentional historical
analysis, restore the data at the original repository paths explicitly:

```powershell
python tools/agent-evidence.py restore .local/agent-evidence/agent-evidence-2026-11-29.zip --destination .
```

Those restored paths are ignored by Git. Historical analysis scripts may read
other dated inputs or private operator state; restoring this archive does not
satisfy their authorization/prerequisites. Previously uncommitted source snapshots
are outside this archive. Keep historical PASS/FAIL/NOT_RUN and approval states;
do not regenerate or replace frozen evidence merely to make tests pass.

## New evaluation output

Write new run output to `.local/agent-evidence/<run-id>/` or module `target/`,
both ignored. Publish durable raw evidence as a separately named release/CI
artifact and retain its source revision, checksum and summary in Git. CI artifacts
have retention limits; this historical bundle uses a release asset.

Keep reproducible inputs (dataset, oracle, fixtures, schema, freeze manifest) in
Git; add new regression fixtures under `ai-agent-service/src/test/resources/`
where practical. Do not commit source snapshots, per-turn traces or copies of
large run responses. Existing scripts remain historical utilities with their
original output paths: use an explicit output option when available, or adapt
the script in a separate change before collecting a new run.

This cleanup reduces the checked-out source tree; previously pushed Git objects
remain in history. No history rewrite or force-push is involved.

## Archived files

Links in dated reports now point to the corresponding entry below. The archive
contains each original path and byte content; the manifest includes full SHA-256,
byte size and source Git blob identity. Existing historical manifests are unchanged.

| Original path | Bytes |
| --- | ---: |
| <a id="file-9b886cd0dba7"></a>`context-aware-nlu-v1/effective-operation-observations-v3.json` | 36928 |
| <a id="file-594d585ef2f9"></a>`context-aware-nlu-v1/final-observations-v3.json` | 225461 |
| <a id="file-ce3587c298d3"></a>`context-aware-nlu-v1/formal-observations-v1.json` | 225397 |
| <a id="file-13afff28cc7b"></a>`context-aware-nlu-v1/historical-a-replay-v1.json` | 20375 |
| <a id="file-5209fd18fa17"></a>`context-aware-nlu-v1/historical-b-replay-v1.json` | 205003 |
| <a id="file-dbb673c633a2"></a>`context-aware-nlu-v1/per-turn-observations-v1.json` | 217183 |
| <a id="file-e5ba27dcb1a1"></a>`context-aware-nlu-v1/post-fix-observations-v2.json` | 225412 |
| <a id="file-d840ce9adf1a"></a>`context-aware-nlu-v1/post-fix-state-transitions-v2.json` | 153367 |
| <a id="file-d3399157d3cb"></a>`context-aware-nlu-v1/reference-observations-v2.json` | 39815 |
| <a id="file-f15d7a2100f2"></a>`context-aware-nlu-v1/retained-c-response-replay-v1.json` | 55570 |
| <a id="file-507f132d370e"></a>`context-aware-nlu-v1/revision-conflict-observations-v2.json` | 23444 |
| <a id="file-13e5ba6dd493"></a>`contextual-availability-recheck-v1/recheck-targeted-replay-2.json` | 45556 |
| <a id="file-0c119a3c9b8a"></a>`contextual-availability-recheck-v1/recheck-targeted-replay-3.json` | 45559 |
| <a id="file-187f62b2fc23"></a>`evidence-extraction-v1/actual-attempts-v1.json` | 69370 |
| <a id="file-8a1d692eaeb6"></a>`evidence-extraction-v1/b1-actual-response-replay-v1.json` | 205003 |
| <a id="file-c6acac13e369"></a>`evidence-extraction-v1/candidate-r2/source-snapshot-r2.json` | 170170 |
| <a id="file-e16e54d4062e"></a>`evidence-extraction-v1/diagnostic-r1-observations-v1.json` | 65569 |
| <a id="file-66d097fe8c53"></a>`evidence-extraction-v1/diagnostic-r2-observations-v1.json` | 14675 |
| <a id="file-ec4a3ad11665"></a>`evidence-extraction-v1/fresh20-observations-v1.json` | 39490 |
| <a id="file-d985031b0ca2"></a>`evidence-extraction-v1/frozen40-observations-v1.json` | 67353 |
| <a id="file-2944af860c55"></a>`evidence-extraction-v1/historical-actual-response-replay-v1.json` | 20375 |
| <a id="file-0f83d7dabd51"></a>`evidence-extraction-v1/model-comparison-observations-v1.json` | 141116 |
| <a id="file-6eb2cfb67886"></a>`evidence-extraction-v1/parser-only-comparator-v1.json` | 63136 |
| <a id="file-a2db9da56f01"></a>`evidence-extraction-v1/prior-known-daily-attempts.json` | 295503 |
| <a id="file-24a83d221b19"></a>`evidence-extraction-v1/segments-v1.json` | 209299 |
| <a id="file-e503e4702399"></a>`evidence-extraction-v1/source-snapshot-prelive-v1.json` | 168878 |
| <a id="file-464194c5d8ed"></a>`evidence-extraction-v1/technical-observations-v1.json` | 9260 |
| <a id="file-928a3e4cba96"></a>`full-synthetic-e2e-closure-v1/context-checkpoint-replay-v1.json` | 508 |
| <a id="file-7778199745ab"></a>`full-synthetic-e2e-closure-v1/development-mutation-sensitivity-observations.json` | 522545 |
| <a id="file-4e26784dc922"></a>`full-synthetic-e2e-closure-v1/historical-replay-v1.json` | 349 |
| <a id="file-3c43393079f4"></a>`full-synthetic-e2e-closure-v1/replay-current-policy-candidate-v1.json` | 64083 |
| <a id="file-ae94d5bb4ac6"></a>`full-synthetic-e2e-closure-v1/replay-current-policy-v2-candidate-v1.json` | 64097 |
| <a id="file-24e5c5995bfd"></a>`full-synthetic-e2e-closure-v1/replay-development-candidate-v1.json` | 86788 |
| <a id="file-98eb0fe36231"></a>`full-synthetic-e2e-closure-v1/replay-fresh12-candidate-v1.json` | 133984 |
| <a id="file-d54fe2c3e217"></a>`full-synthetic-e2e-closure-v1/replay-main60-candidate-v1.json` | 576556 |
| <a id="file-bed32f18b0ca"></a>`full-synthetic-e2e-closure-v1/replay-main60-reviewed-candidate-v1.json` | 583137 |
| <a id="file-608d80f4878f"></a>`full-synthetic-e2e-closure-v1/replay-routes-extra-candidate-v1.json` | 64092 |
| <a id="file-46a1687d9915"></a>`full-synthetic-e2e-closure-v1/replay-supplemental-candidate-v1.json` | 292471 |
| <a id="file-ffb339f61ab6"></a>`full-synthetic-e2e-closure-v1/supported60-replay-v1.json` | 48 |
| <a id="file-2f3d84898345"></a>`full-synthetic-e2e-closure-v1/targeted-final-responses-v1.json` | 92548 |
| <a id="file-26be738f4b6d"></a>`full-synthetic-e2e-closure-v1/targeted-observations-v1.json` | 498456 |
| <a id="file-b3942bafb8e2"></a>`full-synthetic-e2e-closure-v1/targeted-per-turn-v1.json` | 43040 |
| <a id="file-7ea5a1b9a161"></a>`full-synthetic-e2e-v1/budget-counters-v1.json` | 69077 |
| <a id="file-0f2b72fe2c8d"></a>`full-synthetic-e2e-v1/candidate-production-source-final-v2.json` | 629237 |
| <a id="file-c2cb16e5bd59"></a>`full-synthetic-e2e-v1/candidate-production-source-main-v1.json` | 633651 |
| <a id="file-bc59996736b2"></a>`full-synthetic-e2e-v1/context-checkpoint-final-v3.json` | 274428 |
| <a id="file-60215f4ceb95"></a>`full-synthetic-e2e-v1/context-checkpoint-metrics-v2.json` | 514 |
| <a id="file-e6c55e3dbf5b"></a>`full-synthetic-e2e-v1/context-checkpoint-observations-v2.json` | 266511 |
| <a id="file-58c4df20adda"></a>`full-synthetic-e2e-v1/current-policy-observations-v1.json` | 62870 |
| <a id="file-267e835e547c"></a>`full-synthetic-e2e-v1/current-policy-v2-observations-v1.json` | 62885 |
| <a id="file-369d69fb0015"></a>`full-synthetic-e2e-v1/development-observations-v1.json` | 55571 |
| <a id="file-cb71780734ab"></a>`full-synthetic-e2e-v1/development-post-remediation-v2.json` | 55564 |
| <a id="file-c0128ee79f96"></a>`full-synthetic-e2e-v1/expected-actual-state-transitions-v1.json` | 173146 |
| <a id="file-67d3bdee80af"></a>`full-synthetic-e2e-v1/final-response-observations-v1.json` | 399427 |
| <a id="file-17c150c47ec8"></a>`full-synthetic-e2e-v1/fresh12-observations-v1.json` | 131268 |
| <a id="file-f36c0f3cbd95"></a>`full-synthetic-e2e-v1/grounding-field-checks-v1.json` | 38935 |
| <a id="file-98773dd0267d"></a>`full-synthetic-e2e-v1/historical-a-replay-v1.json` | 20375 |
| <a id="file-414de4eb33ee"></a>`full-synthetic-e2e-v1/historical-b-replay-v1.json` | 205003 |
| <a id="file-18afc565af38"></a>`full-synthetic-e2e-v1/main60-observations-v1.json` | 384267 |
| <a id="file-778b34ce6647"></a>`full-synthetic-e2e-v1/main60-reviewed-observations-v1.json` | 573211 |
| <a id="file-62cb868b45e4"></a>`full-synthetic-e2e-v1/per-turn-request-traces-v1.json` | 119316 |
| <a id="file-177395eaaa84"></a>`full-synthetic-e2e-v1/retained-c-replay-v1.json` | 55570 |
| <a id="file-1b9860b1defa"></a>`full-synthetic-e2e-v1/routes-extra-observations-v1.json` | 62721 |
| <a id="file-cdfb940ddf7a"></a>`full-synthetic-e2e-v1/supplemental-observations-v1.json` | 291813 |
| <a id="file-462964c8e5c3"></a>`gateway-ordered-ingress-v1/cohort-current-policy-observations-replay.json` | 64082 |
| <a id="file-026a4db043a2"></a>`gateway-ordered-ingress-v1/cohort-current-policy-v2-observations-replay.json` | 64097 |
| <a id="file-5e32d666acf3"></a>`gateway-ordered-ingress-v1/cohort-development-observations-replay.json` | 86787 |
| <a id="file-caaf4a17cea4"></a>`gateway-ordered-ingress-v1/cohort-fresh12-observations-replay.json` | 133983 |
| <a id="file-7a21d3f1845b"></a>`gateway-ordered-ingress-v1/cohort-main60-observations-replay.json` | 576564 |
| <a id="file-9b50f473f099"></a>`gateway-ordered-ingress-v1/cohort-main60-reviewed-observations-replay.json` | 583134 |
| <a id="file-35bfa01131a1"></a>`gateway-ordered-ingress-v1/cohort-routes-extra-observations-replay.json` | 64092 |
| <a id="file-d8a0343ff710"></a>`gateway-ordered-ingress-v1/cohort-supplemental-observations-replay.json` | 292471 |
| <a id="file-c61e4b9a5160"></a>`gateway-ordered-ingress-v1/cohort-targeted-observations-replay.json` | 498451 |
| <a id="file-a58bd5b71ae9"></a>`gateway-ordered-ingress-v1/e30-execution-observations-v1.json` | 4545 |
| <a id="file-203d0a5261ae"></a>`gateway-ordered-ingress-v1/gateway-targeted-replay-2.json` | 57611 |
| <a id="file-a6c1fa9da2be"></a>`gateway-ordered-ingress-v1/gateway-targeted-replay-3.json` | 57633 |
| <a id="file-40de81848127"></a>`gateway-ordered-ingress-v1/historical-context-replay.json` | 26822 |
| <a id="file-bb03233a62a6"></a>`gateway-ordered-ingress-v1/historical-noncontext-replay.json` | 26744 |
| <a id="file-7d4da93c1ea9"></a>`hybrid-nlu-v1/actual-attempts-v1.json` | 269264 |
| <a id="file-716247c96908"></a>`hybrid-nlu-v1/b1-actual-response-replay-v1.json` | 206292 |
| <a id="file-060e9e72c648"></a>`hybrid-nlu-v1/historical-actual-response-replay-v1.json` | 23001 |
| <a id="file-3e64b6b522f6"></a>`hybrid-nlu-v1/hybrid-challenge-observations-v1.json` | 109571 |
| <a id="file-5b3739a5a14a"></a>`hybrid-nlu-v1/model-comparison-observations-v1.json` | 137968 |
| <a id="file-ab8f80fef3a4"></a>`hybrid-nlu-v1/original-c-fresh20-observations-v1.json` | 113368 |
| <a id="file-d5f09c4c0201"></a>`hybrid-nlu-v1/original-c-frozen40-observations-v1.json` | 208632 |
| <a id="file-4eb55bf3fb1b"></a>`hybrid-nlu-v1/parser-only-observations-v1.json` | 27818 |
| <a id="file-9aa9e2e5e57e"></a>`hybrid-nlu-v1/routing-observations-v1.json` | 58369 |
| <a id="file-4c677ce02835"></a>`hybrid-nlu-v1/same-response-replay-v1.json` | 55570 |
| <a id="file-6e511a827ebe"></a>`jwt-revocation-parity-v1/papi/run1-formal-observations-disabled-v1.json` | 3569 |
| <a id="file-9f362ad21bb4"></a>`jwt-revocation-parity-v1/papi/run2-formal-observations-disabled-v1.json` | 3569 |
| <a id="file-d1292c34f718"></a>`jwt-revocation-parity-v1/papi/run2-formal-observations-enabled-v1.json` | 274286 |
| <a id="file-607dc11ca900"></a>`jwt-revocation-parity-v1/papi/run3-formal-observations-disabled-v1.json` | 3569 |
| <a id="file-4604cf552f69"></a>`jwt-revocation-parity-v1/papi/run3-formal-observations-enabled-v1.json` | 274286 |
| <a id="file-e663ae1dada4"></a>`live-compatibility-v1/observations-v1.json` | 103083 |
| <a id="file-4aebfad29f8b"></a>`local-backend-runtime-integration-v1/business-flow-formal-v1.json` | 109821 |
| <a id="file-6258eedd4d90"></a>`local-backend-runtime-integration-v1/business-flow-replay-2.json` | 109831 |
| <a id="file-d00b05c2c55c"></a>`local-backend-runtime-integration-v1/read-contract-replay-2.json` | 40309 |
| <a id="file-8056c1b7dee1"></a>`nlu-quality-v1/baseline40-observations-v1.json` | 30058 |
| <a id="file-775552f3ecba"></a>`nlu-quality-v1/diagnostic-observations-v1.json` | 36766 |
| <a id="file-e8e80821e892"></a>`nlu-quality-v1/diagnostic-partial-v2.json` | 57912 |
| <a id="file-cc550d44e7be"></a>`nlu-quality-v1/improved40-observations-v1.json` | 854 |
| <a id="file-822cade9942d"></a>`nlu-quality-v1/offline-replay-v1.json` | 155 |
| <a id="file-979568838cd5"></a>`nlu-quality-v1/smoke-and-primary-v3.json` | 41219 |
| <a id="file-f4fab64f1de5"></a>`nlu-quality-v1/smoke-observations-v1.json` | 5876 |
| <a id="file-5f1e8f203e53"></a>`nlu-quality-v1/supplemental-observations-v1.json` | 65 |
| <a id="file-cf02a5e87e47"></a>`public-agent-api-v1/dispatch-traces-and-budget-counters-v1.json` | 31148 |
| <a id="file-470c6ae3cdc5"></a>`public-agent-api-v1/state-transitions-v1.json` | 39451 |
| <a id="file-1b367f903e59"></a>`semantic-corroboration-final-v1/actual-attempts-v1.json` | 317670 |
| <a id="file-1d88fb9679e2"></a>`semantic-corroboration-final-v1/b-diagnostics-v1.json` | 61322 |
| <a id="file-5590e8cd4c19"></a>`semantic-corroboration-final-v1/b40-v1.json` | 273129 |
| <a id="file-d523a231f281"></a>`semantic-corroboration-final-v1/campaign-observations-v1.json` | 1200774 |
| <a id="file-3e9095672b56"></a>`semantic-corroboration-final-v1/combined-a-original40-v1.json` | 205377 |
| <a id="file-53851e4371b9"></a>`semantic-corroboration-final-v1/generalization-and-retests-v1.json` | 164275 |
| <a id="file-d3dd84f8c841"></a>`semantic-corroboration-final-v1/logical-sample-outcomes-v1.json` | 606895 |
| <a id="file-348cfe917e36"></a>`semantic-corroboration-final-v1/remaining-a-backend-replay-v1.json` | 11466 |
| <a id="file-70ea2322652c"></a>`semantic-corroboration-final-v1/remaining-a-replay-source-v1.json` | 12695 |
| <a id="file-5657da184603"></a>`semantic-corroboration-final-v1/remaining-a-v1.json` | 94266 |
| <a id="file-6a616a81e6a9"></a>`semantic-corroboration-final-v1/replay-after-final-v1.json` | 20375 |
| <a id="file-702ccc2b4d86"></a>`semantic-corroboration-final-v1/replay-after-v1.json` | 20375 |
| <a id="file-289b01cd51d4"></a>`semantic-corroboration-final-v1/replay-before-v1.json` | 20266 |
| <a id="file-76ebe3e55e2b"></a>`semantic-extraction-fix-v1/baseline40-observations-v1.json` | 127187 |
| <a id="file-6bbe4ad42d88"></a>`semantic-extraction-fix-v1/simplified40-observations-v1.json` | 22454 |
| <a id="file-4fc599e0dc93"></a>`semantic-quality-v2/actual-attempts-v2.json` | 104737 |
| <a id="file-121edca1c8f2"></a>`semantic-quality-v2/b1-replay-after-v2.json` | 205003 |
| <a id="file-263df6ebedd2"></a>`semantic-quality-v2/b1-replay-before-v1.json` | 205275 |
| <a id="file-27fd381da63c"></a>`semantic-quality-v2/b1-scored-replay-after-v2.json` | 232297 |
| <a id="file-d7ded5ab1eb8"></a>`semantic-quality-v2/b1-scored-replay-before-v2.json` | 232604 |
| <a id="file-349045f60b8f"></a>`semantic-quality-v2/diagnostic-observations-v2.json` | 122646 |
| <a id="file-0157d8634098"></a>`semantic-quality-v2/fresh-observations-v2.json` | 38487 |
| <a id="file-e89fb9c4c50c"></a>`semantic-quality-v2/frozen40-observations-v2.json` | 66113 |
| <a id="file-e6c7ffbcb802"></a>`semantic-quality-v2/historical-preservation-check-v1.json` | 35470 |
| <a id="file-de681bfe93b0"></a>`semantic-quality-v2/historical-replay-after-v2.json` | 20375 |
| <a id="file-6fc0a84a89d2"></a>`semantic-quality-v2/replay-campaign-v2.json` | 92520 |
| <a id="file-8a9519da8b26"></a>`semantic-quality-v2/replay-segment-02-b-diagnostics-v2.json` | 46289 |
| <a id="file-754d09511480"></a>`semantic-quality-v2/replay-segment-04-supplemental-v2.json` | 127862 |
| <a id="file-4b73c1a492bc"></a>`semantic-quality-v2/replay-segment-05-lite-wire-verification-v2.json` | 5829 |
| <a id="file-fdd4619cb51a"></a>`semantic-quality-v2/replay-segment-06-flash-wire-verification-v2.json` | 5847 |
| <a id="file-53b6d9e780fb"></a>`semantic-quality-v2/replay-segment-07-a-lite-wire-verification-v2.json` | 5033 |
| <a id="file-31329080eafd"></a>`semantic-quality-v2/replay-segment-08-a-lite-enum-verification-v2.json` | 5102 |
| <a id="file-9d6a8b997369"></a>`semantic-quality-v2/segments-v2.json` | 105265 |
