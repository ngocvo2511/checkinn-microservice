package com.example.aiagent.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
 * Phase 7: a HYBRID request must pass the adapter's input admission on the real runtime path; a request over it is refused
 * locally (BUDGET_EXCEEDED) and never sent. Phase 10 step 2 (decision 2026-12-15): the admission is UTF-8 wire bytes + 1024
 * framing tokens (one token never covers less than one byte; measured real use is about 0.13 token per byte). Phase 10 v4-r4
 * (decision 2026-12-18): the token cap is 32768 and every request is also at most 24576 wire bytes.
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
        long bound = GeminiLlmProviderAdapter.admissionBound(bytes.get());
        System.out.println("wire bytes=" + bytes.get() + " (cap " + GeminiLlmProviderAdapter.MAX_WIRE_BYTES + ", margin "
                + (GeminiLlmProviderAdapter.MAX_WIRE_BYTES - bytes.get()) + ") admission bound=" + bound + " (cap "
                + GeminiProperties.RUNTIME_INPUT_TOKENS + ", margin " + (GeminiProperties.RUNTIME_INPUT_TOKENS - bound) + ")");
        assertThat(bytes.get()).isLessThanOrEqualTo(GeminiLlmProviderAdapter.MAX_WIRE_BYTES);
        assertThat(bound).isLessThanOrEqualTo(GeminiProperties.RUNTIME_INPUT_TOKENS);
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
    /** v4 worst case: the longest history (two 200-character lines) and every criteria key at its longest still fit. */
    @Test void v4RequestWithTheLongestHistoryAndFullCriteriaIsAdmitted() {
        var criteria = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode()
                .put("cityName", "Thành phố Hồ Chí Minh".repeat(5)).put("hotelName", "Khách sạn Tổng Hợp Dài Tên ".repeat(4).strip())
                .put("checkIn", "2026-12-20").put("checkOut", "2026-12-25").put("adults", 40).put("children", 40).put("rooms", 40)
                .put("minPrice", 999_999_999).put("maxPrice", 1_999_999_999);
        criteria.putArray("starRatings").add(1).add(2).add(3).add(4).add(5);
        String line = "Đường Nguyễn Thị Minh Khai, quận Ba Đình — tìm khách sạn ".repeat(8);
        var history = java.util.List.of(new HybridExtraction.RecentTurn(true, line), new HybridExtraction.RecentTurn(false, line));
        String sentence = SENTENCE + " " + "và thêm một vài yêu cầu khác nữa ".repeat(10);
        long bytes = admitted(HybridExtraction.requestV4(sentence, LocalDate.of(2026, 11, 22), criteria, history));
        assertThat(bytes).isPositive();
    }
    /** v4-r4: a request over the hard wire cap is refused locally (BUDGET_EXCEEDED) even when the token bound would allow it. */
    @Test void aRequestOverTheWireCapIsNeverSent() {
        var sent = new java.util.concurrent.atomic.AtomicBoolean();
        var provider = (GeminiLlmProviderAdapter) GeminiRuntimeIntegrationTest.offline(journal, wire -> {
            sent.set(true); return GeminiRuntimeIntegrationTest.envelope("[{\"text\":\"{}\"}]");
        }, meters);
        String sentence = "x".repeat(GeminiLlmProviderAdapter.MAX_WIRE_BYTES);
        try {
            assertThatThrownBy(() -> provider.generate(HybridExtraction.requestV4(sentence, LocalDate.of(2026, 11, 22),
                    new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode(), java.util.List.of()),
                    new LlmProviderAdapter.CallControl(Duration.ofSeconds(5))))
                    .isInstanceOfSatisfying(ProviderException.class, f -> assertThat(f.category()).isEqualTo(ProviderException.Category.BUDGET_EXCEEDED));
        } finally { provider.close(); }
        assertThat(sent).isFalse();
    }
}
