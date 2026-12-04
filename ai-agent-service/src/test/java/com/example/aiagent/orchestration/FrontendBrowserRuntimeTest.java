package com.example.aiagent.orchestration;

import com.example.aiagent.AiAgentApplication;
import java.nio.file.*;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** Opt-in browser bridge. Reuses the 10B.6A FAKE provider bean (never called on the READ path since Phase 3); all HTTP/auth/domain boundaries remain real.
 * No Gemini, seed, migration or provider call. Runner owns the stop marker and bounds lifetime to 20 minutes. */
@EnabledIfEnvironmentVariable(named = "CHECKINN_FRONTEND_BROWSER_RUNTIME", matches = "true")
@SpringBootTest(classes = AiAgentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT, properties = {
        "server.port=8092", "server.address=127.0.0.1", "checkinn.agent.enabled=true", "checkinn.agent.provider=FAKE",
        "checkinn.gemini.live-enabled=false", "checkinn.read-tools.gateway-origin=http://127.0.0.1:8080"})
@Import(LocalBackendRuntimeIntegrationTest.Planner.class)
class FrontendBrowserRuntimeTest {
    @Test void serveBrowser() throws Exception {
        Path stop = Path.of(System.getenv("CHECKINN_FRONTEND_STOP_FILE"));
        long end = System.nanoTime() + Duration.ofMinutes(20).toNanos();
        while (!Files.exists(stop) && System.nanoTime() < end) Thread.sleep(500);
    }
}
