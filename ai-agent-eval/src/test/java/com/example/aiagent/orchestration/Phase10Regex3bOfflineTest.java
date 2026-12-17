package com.example.aiagent.orchestration;

import java.nio.file.Path;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;

/** Offline routing/DET evidence for every existing harness dataset; no provider or credential access. */
class Phase10Regex3bOfflineTest {
    @Test void dryRunEveryExistingDataset() throws Exception {
        Assumptions.assumeTrue(Boolean.getBoolean("phase10.regex3bOffline"), "offline evidence not requested");
        var context = new HybridLiveEvaluation.Context(name -> null, System::nanoTime,
                nanos -> { throw new AssertionError("offline evaluation must not wait for quota"); },
                Clock.systemUTC(), System.out::println, Path.of(".local/phase10-3b/offline-ledger"),
                Path.of(".local/phase10-3b/journals"), (agent, journals) -> { throw new AssertionError("live provider forbidden"); });
        for (String dataset : HybridLiveEvaluation.Datasets.NAMES) {
            var options = new HybridLiveEvaluation.Options(HybridLiveEvaluation.Mode.DRY_RUN,
                    "gemini-3.5-flash-lite", dataset, 1, 60, null, Path.of(".local/phase10-3b"), null, true, "v4");
            new HybridLiveEvaluation(context).run(options);
        }
    }
}
