package com.example.aiagent.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.aiagent.nlu.HybridExtraction;
import dev.langchain4j.model.chat.request.ChatRequest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Phase 7: a HYBRID request must pass the adapter's conservative input admission (2 tokens per UTF-8 wire byte + 1024,
 * at most 16384) on the real runtime path; a request over it is refused locally (BUDGET_EXCEEDED) and never sent.
 */
class HybridWireBudgetTest {
    Path directory, journal; final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    @BeforeEach void setUp() throws Exception {
        directory = Files.createTempDirectory(Path.of(".local"), "wire-budget-"); journal = directory.resolve("journal.log");
    }
    @AfterEach void cleanup() throws Exception {
        if (Files.exists(journal)) Files.delete(journal);
        Files.delete(directory); meters.close();
    }
    static final String SENTENCE = "Tìm villa có hồ bơi và bãi đậu xe ở Đà Nẵng cuối tuần sau cho hai người, giá tầm 2 triệu một đêm";
    long admitted(ChatRequest request) {
        var bytes = new AtomicLong(-1);
        var provider = (GeminiLlmProviderAdapter) GeminiRuntimeIntegrationTest.offline(journal, wire -> {
            bytes.set(wire.getBytes(StandardCharsets.UTF_8).length);
            return GeminiRuntimeIntegrationTest.envelope("[{\"text\":\"{}\"}]");
        }, meters);
        try { provider.generate(request, new LlmProviderAdapter.CallControl(Duration.ofSeconds(5))); }
        catch (ProviderException failure) {
            assertThat(failure.category()).as("wire bytes " + bytes.get()).isNotEqualTo(ProviderException.Category.BUDGET_EXCEEDED);
        } finally { provider.close(); }
        System.out.println("wire bytes=" + bytes.get() + " conservative bound=" + (2 * bytes.get() + 1024));
        return bytes.get();
    }
    @Test void v2RequestIsAdmitted() {
        assertThat(admitted(HybridExtraction.request(SENTENCE, LocalDate.of(2026, 11, 22), null))).isPositive();
    }
    /** A catalog-choice call with 40 amenities and the 4 property types (code + label only) still fits. */
    @Test void catalogChoiceRequestIsAdmitted() {
        var amenities = new java.util.LinkedHashMap<String, String>();
        for (int i = 0; i < 40; i++) amenities.put("AMENITY_CODE_" + i, "Tiện ích tổng hợp số " + i);
        var catalogs = java.util.Map.<com.example.aiagent.nlu.CatalogChoice.Kind, java.util.Map<String, String>>of(
                com.example.aiagent.nlu.CatalogChoice.Kind.TYPE, java.util.Map.of("HOTEL", "Hotel", "VILLA", "Villa", "APARTMENT", "Apartment", "GUEST_HOUSE", "Guest House"),
                com.example.aiagent.nlu.CatalogChoice.Kind.AMENITY, amenities);
        var phrases = java.util.List.of(new com.example.aiagent.nlu.CatalogChoice.Phrase(com.example.aiagent.nlu.CatalogChoice.Kind.AMENITY, "bãi đậu xe"),
                new com.example.aiagent.nlu.CatalogChoice.Phrase(com.example.aiagent.nlu.CatalogChoice.Kind.TYPE, "căn hộ"));
        assertThat(admitted(com.example.aiagent.nlu.CatalogChoice.request(phrases, catalogs))).isPositive();
    }
    @Test void v3RequestIsAdmitted() {
        assertThat(admitted(HybridExtraction.requestV3(SENTENCE, LocalDate.of(2026, 11, 22), null))).isPositive();
    }
}
