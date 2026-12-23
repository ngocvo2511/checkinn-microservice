package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.model.HybridLiveGemini;
import com.example.aiagent.model.LlmProviderAdapter;
import com.example.aiagent.orchestration.ItineraryRequestScore.Case;
import com.example.aiagent.orchestration.ItineraryRequestScore.Row;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ItineraryRequestScoreTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 23);
    private static final ObjectMapper JSON = new ObjectMapper();

    private static Case labelled(String message, String route, String action, String expected) throws Exception {
        return new Case("X", "NONE", message, route, action, expected == null ? null : JSON.readTree(expected));
    }

    private static Row rules(Case request) {
        return ItineraryRequestScore.score(request, ItineraryRequestScore.observe(request, TODAY, null));
    }

    @Test
    void acceptsRightAndNamesWrongFields() throws Exception {
        String message = "lịch trình 3 ngày ở Đà Lạt từ 10/1/2027, đi thong thả, phải ghé Ga Đà Lạt";
        String right = "{\"destination\":\"Đà Lạt\",\"start\":\"2027-01-10\",\"days\":3,\"pace\":\"RELAXED\",\"interests\":[],\"include\":[\"ga đà lạt\"],\"exclude\":[],\"meals\":null}";
        assertThat(rules(labelled(message, "ITINERARY", "PLAN", right)).wrong()).isEmpty();
        String wrong = right.replace("Đà Lạt\",\"start", "Huế\",\"start").replace(":3", ":4").replace("[\"ga đà lạt\"]", "[]").replace("\"meals\":null", "\"meals\":false");
        assertThat(rules(labelled(message, "ITINERARY", "ASK", wrong)).wrong()).containsExactly("action", "destination", "days", "include", "meals");
        assertThat(rules(labelled(message, "HOTEL", "HOTEL", null)).wrong()).containsExactly("route", "action");
        assertThat(rules(labelled("khách sạn ở Huế", "HOTEL", "HOTEL", null)).wrong()).isEmpty();
    }

    @Test
    void countsCallsFailuresAndTotals() throws Exception {
        String expected = "{\"destination\":\"Huế\",\"start\":\"2027-01-10\",\"days\":2,\"pace\":\"RELAXED\",\"interests\":[],\"include\":[],\"exclude\":[],\"meals\":null}";
        var request = labelled("lịch trình 2 ngày ở Huế từ 10/1/2027 cho đời nó chill", "ITINERARY", "PLAN", expected);
        var right = ItineraryRequestScore.score(request, ItineraryRequestScore.observe(request, TODAY, r -> "{\"pace\":{\"value\":\"RELAXED\",\"span\":\"chill\"}}"));
        var failed = ItineraryRequestScore.score(request, ItineraryRequestScore.observe(request, TODAY, r -> {
            throw new IllegalStateException();
        }));
        assertThat(right.wrong()).isEmpty();
        assertThat(failed.wrong()).containsExactly("pace");

        var summary = ItineraryRequestScore.summary(List.of(right, failed));
        assertThat(summary.path("modelCalls").intValue()).isEqualTo(2);
        assertThat(summary.path("failedCalls").intValue()).isEqualTo(1);
        assertThat(summary.path("everythingRight").textValue()).isEqualTo("1/2");
        assertThat(summary.path("fields").path("pace").textValue()).isEqualTo("1/2");
        assertThat(summary.path("fields").path("dayChange").textValue()).isEqualTo("0/0");
        assertThat(summary.path("errors")).hasSize(1);
    }

    @Test
    void datasetsAreFrozenAndLargeEnough() throws Exception {
        String frozen = Files.readString(ItineraryRequestScore.DATASETS.resolve("FROZEN-SHA256.txt"));
        int cases = 0;
        for (String name : List.of("requests-dev-v1.json", "requests-holdout-v1.json")) {
            Path file = ItineraryRequestScore.DATASETS.resolve(name);
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
            assertThat(frozen).contains(hash + "  " + name);
            cases += ItineraryRequestScore.read(file).size();
        }
        assertThat(cases).isGreaterThanOrEqualTo(60);
    }

    /** {@code -DitineraryScore=dev|holdout} prints the rule-based score of one split. */
    @Test
    void scoresTheRules() throws Exception {
        String split = System.getProperty("itineraryScore");
        Assumptions.assumeTrue(split != null, "itineraryScore not set");
        Path file = ItineraryRequestScore.DATASETS.resolve("requests-" + split + "-v1.json");
        var today = ItineraryRequestScore.today(file);
        var rows = ItineraryRequestScore.read(file).stream().map(c -> ItineraryRequestScore.score(c, ItineraryRequestScore.observe(c, today, null))).toList();
        Path out = Path.of("target/itinerary-rules-" + split + ".json");
        JSON.writerWithDefaultPrettyPrinter().writeValue(out.toFile(), ItineraryRequestScore.summary(rows));
        long calls = ItineraryRequestScore.read(file).stream()
                .filter(c -> ItineraryRequestScore.observe(c, today, r -> "{}").modelCalled()).count();
        System.out.println("model calls a live run of " + split + " would make: " + calls);
    }

    /**
     * {@code -DitineraryScoreLive=dev|holdout} sends the messages the rules could not finish to Gemini: one attempt each, at
     * most ten a minute, never without {@code CHECKINN_HYBRID_LIVE_TEST=1} and the {@code AGENT_GEMINI_*} gates.
     */
    @Test
    void scoresWithTheLiveModel() throws Exception {
        String split = System.getProperty("itineraryScoreLive");
        Assumptions.assumeTrue(split != null && "1".equals(System.getenv("CHECKINN_HYBRID_LIVE_TEST")), "live run not requested");
        Path file = ItineraryRequestScore.DATASETS.resolve("requests-" + split + "-v1.json");
        var today = ItineraryRequestScore.today(file);
        var gemini = HybridLiveGemini.properties(System::getenv);
        var agent = HybridLiveEvaluation.liveProperties(gemini.reviewedModelId(), AgentProperties.Nlu.HYBRID);
        Path journals = Path.of(".local/itinerary-nlu-v1/" + split + "-" + System.currentTimeMillis()).toAbsolutePath().normalize();
        Files.createDirectories(journals);
        var rows = new ArrayList<Row>();
        try (var model = HybridLiveGemini.open(agent, gemini, new SimpleMeterRegistry(), journals, () -> System.getenv(HybridLiveGemini.KEY_VARIABLE))) {
            for (Case request : ItineraryRequestScore.read(file)) {
                var observed = ItineraryRequestScore.observe(request, today, call -> {
                    return model.generate(call, new LlmProviderAdapter.CallControl(HybridLiveEvaluation.MODEL_TIMEOUT)).aiMessage().text();
                });
                rows.add(ItineraryRequestScore.score(request, observed));
                if (observed.modelCalled()) Thread.sleep(HybridLiveEvaluation.GAP.toMillis());
            }
        }
        JSON.writerWithDefaultPrettyPrinter().writeValue(Path.of("target/itinerary-hybrid-" + split + ".json").toFile(), ItineraryRequestScore.summary(rows));
    }
}
