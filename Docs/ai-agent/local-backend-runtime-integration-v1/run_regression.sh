#!/usr/bin/env bash
# Batch 10B.6A regression replay (copied unchanged from 10B.5C-R run_regression.sh, outputs redirected) of the accepted tracks (run from checkinn/). Appends grep'd summaries to regression-replay-v1.log;
# observation files go to target/ except the two stability replays, which are copied here.
set -u
EV=Docs/ai-agent/local-backend-runtime-integration-v1
LOG=$EV/regression-replay-v1.log
: > "$LOG"
run() { local title="$1"; shift; echo "== $title" >> "$LOG"; mvn -o -B -ntp -pl ai-agent-service "$@" test 2>&1 \
  | grep -E "^Synthetic |^Historical 10A|^Context evaluation|^Gateway targeted|Tests run:|BUILD|<<< FAIL" >> "$LOG"; }
run "public API v2 (default dataset)" -Dtest='PublicAgentApiAcceptanceTest,PublicAgentApiDisabledTest'
for c in development main60 main60-reviewed fresh12 current-policy current-policy-v2 supplemental routes-extra; do
  run "cohort $c" -Dtest=FullSyntheticE2ETest -De2e.cohort=$c
done
run "cohort targeted (closure)" -Dtest=FullSyntheticE2ETest -De2e.root=../Docs/ai-agent/full-synthetic-e2e-closure-v1 -De2e.cohort=targeted
run "historical non-context" -Dtest=HistoricalEvaluationTest
run "historical -Dcontext.historical=true" -Dtest=HistoricalEvaluationTest -Dcontext.historical=true
run "context/supported" -Dtest='VietnameseGrammarFixTest,VietnameseNluTest,VietnameseContextEvaluationTest,VietnameseContextDevelopmentTest,ContextAcceptanceV2Test'
run "auth controls" -Dtest='AgentApiSecurityUnitTest,AgentSessionValidationTest,AgentApiRedisClientFailureTest,AgentApiSessionRevocationTest,AgentRedisContractIntegrationTest'
run "ordered ingress + credential evaluator" -Dtest='OrderedIngressTest,CredentialLeakDetectorTest'
export CHECKINN_GATEWAY_E2E=true
run "10B.5C gateway targeted dataset v1 replay (accepted 29 functional + E30 FAIL)" -Dtest=GatewayOrderedIngressE2ETest
cp ai-agent-service/target/gateway-e2e/observations.json "$EV/gateway-10b5c-dataset-replay.json"
for i in 2 3; do
  run "10B.5C-R stability replay $i (non-formal)" -Dtest=GatewayOrderedIngressE2ETest -Dgoi.dataset=../contextual-availability-recheck-v1/targeted-dataset-v1.json
  cp ai-agent-service/target/gateway-e2e/observations.json "$EV/recheck-dataset-replay-$i.json"
done
echo "== DONE" >> "$LOG"
