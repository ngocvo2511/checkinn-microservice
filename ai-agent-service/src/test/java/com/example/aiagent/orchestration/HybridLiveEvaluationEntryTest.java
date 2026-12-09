package com.example.aiagent.orchestration;

import com.example.aiagent.model.HybridLiveGemini;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Path;
import java.time.Clock;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * Opt-in entry for {@link HybridLiveEvaluation}. Skipped unless {@code -DhybridLive.args="..."} is given; a LIVE run is
 * additionally skipped unless {@code CHECKINN_HYBRID_LIVE_TEST=1} and {@code AGENT_GEMINI_LIVE_ENABLED=true}, and the
 * harness then re-checks every {@code AGENT_GEMINI_*} gate before any network or key access. A JUnit entry (not a
 * {@code -Dloader.main} class) because the harness reuses the test-only loopback READ server and MutableClock and must
 * never be packaged into the service jar.
 */
class HybridLiveEvaluationEntryTest {
    @Test void run() throws Exception {
        String args = System.getProperty("hybridLive.args");
        Assumptions.assumeTrue(args != null && !args.isBlank(), "hybridLive.args not set: harness not requested");
        var options = HybridLiveEvaluation.Options.parse(args.strip().split("\\s+"));
        // v3: a real live run must name its quota account, so a different key/project never shares (or adds to) another's ledger.
        if (options.mode() == HybridLiveEvaluation.Mode.LIVE && options.quotaAccount() == null)
            throw new IllegalArgumentException("--quota-account <label> is required for a live run");
        if (options.mode() == HybridLiveEvaluation.Mode.LIVE)
            Assumptions.assumeTrue("1".equals(System.getenv("CHECKINN_HYBRID_LIVE_TEST"))
                    && "true".equalsIgnoreCase(System.getenv("AGENT_GEMINI_LIVE_ENABLED")), "live flags absent: skipped, no network");
        var meters = new SimpleMeterRegistry();
        var gemini = options.mode() == HybridLiveEvaluation.Mode.LIVE ? HybridLiveGemini.properties(System::getenv) : null;
        var context = new HybridLiveEvaluation.Context(System::getenv, System::nanoTime, nanos -> Thread.sleep(java.time.Duration.ofNanos(nanos)),
                Clock.systemUTC(), System.out::println, Path.of(".local/hybrid-nlu-live-v1/quota-ledger.log"), Path.of(".local/hybrid-nlu-live-v1/journals"),
                (agent, journals) -> HybridLiveGemini.open(agent, gemini, meters, journals.toAbsolutePath().normalize(),
                        () -> System.getenv(HybridLiveGemini.KEY_VARIABLE)));
        new HybridLiveEvaluation(context).run(options);
    }
}
