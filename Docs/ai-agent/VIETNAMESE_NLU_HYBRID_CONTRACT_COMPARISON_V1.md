# Vietnamese NLU contract comparison v1

28/11/2026. Historical cohorts remain immutable; figures are not pooled across revisions/models.

|Path/cohort|Raw valid|Typed valid|Exact business|Correct accepted|Incorrect accepted|Compiler rejection|
|---|---:|---:|---:|---:|---:|---:|
|Historical A v3 frozen40|32|32|12|9|0|N/A|
|Historical B v1 actual40 current replay|40|26|22|22|0|14|
|Original C revision2 frozen40|40|37|37|37|0|3|
|Original C revision2 fresh20|20|19|19|19|0|1|

|Cohort|Planned|Attempted logical|HTTP attempts|Exact canonical|NOT_RUN|
|---|---:|---:|---:|---:|---:|
|TECHNICAL|1|1|1|1|0|
|CHALLENGE|18|18|18|0|0|
|FROZEN40|40|40|40|37|0|
|FRESH|20|20|20|19|0|
|COMPARISON|32|30|30|0|2|


Parser-only frozen40=40/40 and fresh20=20/20; hybrid routing preserves60/60 with no calls. Challenge parser=22/40, hybrid=21/40. Mandatory C challenge comparator is available **only for the18 actually called assistance samples**, using identical retained responses; it is not a full40 LLM-only cohort. Original and hybrid verifiers have the same restrictive compiler; there is no Contract D/adapted compiler disguised as C.

The original C target is at least95% exact/canonical/request/completeness and98% raw-schema validity, with100% reference-price correctness and0 observed unsafe acceptance. Frozen40 requires at least38 exact; fresh20 at least19. Compare each cohort separately against its denominator; no pooled acceptance hides a failed cohort. [Phase metrics](hybrid-nlu-v1/phase-metrics-v1.json) and [backend matrices](hybrid-nlu-v1/backend-confusion-matrices-v1.json) retain every attempted upstream rejection as NOT_EVALUATED, not a correct canonical business interpretation.

Hybrid targets fail: overall challenge exact below90%, strict successes0 below5, assistance success below70%, and one parser-correct regression. Incorrect criteria admission remains0. Raw-schema validity, evidence meaning, compiler validity, backend admission and business outcome remain different metrics. Safe rejection of wrong evidence does not make wrong evidence correct; rejection of correct paraphrase evidence is a validator limitation, not an LLM semantic failure.

The C comparisons with historical A/B are descriptive paired development observations across separate dates/revisions, not controlled causal model superiority. Original datasets/oracles/date semantics and exclusions are unchanged. [A replay](hybrid-nlu-v1/historical-actual-response-replay-v1.json), [B replay](hybrid-nlu-v1/b1-actual-response-replay-v1.json), [same-response C/hybrid replay](hybrid-nlu-v1/same-response-replay-v1.json).
