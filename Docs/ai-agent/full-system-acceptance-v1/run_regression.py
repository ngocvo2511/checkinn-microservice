"""Reuse accepted tracks without overwriting historical evidence."""
import importlib.util
from pathlib import Path
p=Path(__file__).resolve().parent
s=importlib.util.spec_from_file_location('regression',p.parent/'controlled-gemini-runtime-integration-v1/run_regression.py')
m=importlib.util.module_from_spec(s);s.loader.exec_module(m);m.HERE=p
for cohort in ('development','main60','main60-reviewed','fresh12','current-policy','current-policy-v2','supplemental','routes-extra'):
 m.run('cohort-'+cohort,'-Dtest=FullSyntheticE2ETest','-De2e.cohort='+cohort)
m.run('targeted-closure','-Dtest=FullSyntheticE2ETest','-De2e.root=../Docs/ai-agent/full-synthetic-e2e-closure-v1','-De2e.cohort=targeted')
m.run('historical','-Dtest=HistoricalEvaluationTest')
m.run('historical-context','-Dtest=HistoricalEvaluationTest','-Dcontext.historical=true')
m.run('context-supported','-Dtest=VietnameseGrammarFixTest,VietnameseNluTest,VietnameseContextEvaluationTest,VietnameseContextDevelopmentTest,ContextAcceptanceV2Test')
m.run('gateway-original','-Dtest=GatewayOrderedIngressE2ETest',gateway=True,observation='gateway-original.json')
m.run('gateway-current-policy','-Dtest=GatewayOrderedIngressE2ETest','-Dgoi.dataset=../contextual-availability-recheck-v1/targeted-dataset-v1.json',gateway=True,observation='gateway-current-policy.json')
