package com.example.aiagent.model;

import com.example.aiagent.nlu.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.*;

class VietnameseCorroborationFixTest {
    static final Clock CLOCK = GeminiExtractionUnblockTest.CLOCK;
    @Test void actualHistoricalResponsesKeepModelClassificationAndFixFiveBackendDecisions() throws Exception {
        var data = GeminiLlmProviderAdapter.JSON.readTree(getClass().getResourceAsStream("/gemini/actual-historical-responses-v1.json"));
        var clock = Clock.fixed(Instant.parse(data.path("clock").asText()), ZoneOffset.UTC);
        int correctAccepted = 0, wrongRejected = 0, invalid = 0, retired = 0;
        for (var row : data.path("observations")) {
            boolean accepted = false;
            try {
                var proposal = OfflineVietnameseExtraction.parse(row.path("actualExtractionText").asText(), clock);
                var effective = GeminiExtractionSmoke.corroborate(proposal, row.path("utterance").asText(), clock);
                accepted = proposal.action() == OfflineVietnameseExtraction.Action.CLARIFY || effective.clarification() == null;
            } catch (IllegalArgumentException | DateTimeException rejected) { }
            if (!row.path("schemaValid").asBoolean()) { assertThat(accepted).isFalse(); invalid++; }
            // Phase 10 batch 3c, expectation changed: accepted → rejected, the parser no longer reads the retired phrasing.
            else if (row.path("semanticPass").asBoolean() && VietnameseHybridRoutingTest.RETIRED_3C.contains(row.path("sampleId").asText())) { assertThat(accepted).as(row.path("sampleId").asText()).isFalse(); retired++; }
            else if (row.path("semanticPass").asBoolean()) { assertThat(accepted).as(row.path("sampleId").asText()).isTrue(); correctAccepted++; }
            else { assertThat(accepted).as(row.path("sampleId").asText()).isFalse(); wrongRejected++; }
        }
        assertThat(correctAccepted + retired).isEqualTo(7); assertThat(retired).isEqualTo(2); assertThat(wrongRejected).isEqualTo(13); assertThat(invalid).isEqualTo(3);
    }
    void semantic(String raw, String text) {
        var compiled = VietnameseSemanticCompiler.compile(VietnameseSemanticCompiler.parse(raw), CLOCK);
        GeminiExtractionSmoke.corroborate(OfflineVietnameseExtraction.parse(compiled.toString(), CLOCK), text, CLOCK);
    }
    @ParameterizedTest @ValueSource(strings = {"Chỉ giữ khách sạn 4 sao", "Giữ lại khách sạn 4 sao", "Chỉ lọc khách sạn 4 sao"})
    void keepFilterParaphrases(String text) {
        // Phase 10 batch 3c (R167/R181 retired), expectation changed: the 4-star reading → a clarification with no field.
        assertThatThrownBy(() -> semantic("{\"intent\":\"REFINE\",\"stars\":[4]}", text)).isInstanceOf(IllegalArgumentException.class);
        semantic("{\"intent\":\"CLARIFY\"}", text);
        assertThatThrownBy(() -> semantic("{\"intent\":\"REFINE\",\"stars\":[5]}", text)).isInstanceOf(IllegalArgumentException.class);
    }
    /** Phase 10 batch 3c (R165/R179 retired), expectation changed: the Huế reading → a clarification with no field. */
    @ParameterizedTest @ValueSource(strings = {"Đổi điểm đến sang Huế", "Chuyển điểm đến sang Huế"})
    void retiredDestinationReplacementParaphrasesAsk(String text) {
        for (String city : List.of("Huế", "Đà Lạt"))
            assertThatThrownBy(() -> semantic("{\"intent\":\"REFINE\",\"destination\":\"" + city + "\"}", text)).isInstanceOf(IllegalArgumentException.class);
        semantic("{\"intent\":\"CLARIFY\"}", text);
    }
    @ParameterizedTest @ValueSource(strings = {"Tìm ở Huế thay vì điểm đến trước", "Tìm ở Huế thay vì Đà Lạt"})
    void destinationReplacementParaphrases(String text) {
        semantic("{\"intent\":\"REFINE\",\"destination\":\"Huế\"}", text);
        assertThatThrownBy(() -> semantic("{\"intent\":\"REFINE\",\"destination\":\"Đà Lạt\"}", text)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void partialDateClarificationAndIndependentMissingSlotsWithoutState() {
        semantic("{\"intent\":\"CLARIFY\",\"issues\":[\"DEPARTURE_MISSING\"]}", "Tìm khách sạn Huế nhận phòng 20/12/2026");
        semantic("{\"intent\":\"CLARIFY\",\"issues\":[\"ARRIVAL_MISSING\"]}", "Tìm khách sạn Huế trả phòng 20/12/2026");
        assertThatThrownBy(() -> semantic("{\"intent\":\"CLARIFY\"}", "Tìm khách sạn Huế nhận phòng 20/12/2026")).isInstanceOf(IllegalArgumentException.class);
        semantic("{\"intent\":\"SEARCH\",\"destination\":\"Huế\",\"arrival\":\"2026-12-20\",\"departure\":\"2026-12-22\"}",
                "Tìm khách sạn Huế từ 20/12/2026 đến 22/12/2026");
    }
    @Test void selectedQuestionCannotBecomeUnsupportedAndOrdinaryClarificationStillWorks() {
        String text = "Phòng này giá bao nhiêu và còn phòng không?";
        assertThatThrownBy(() -> semantic("{\"intent\":\"SELECTED\",\"reference\":\"" + text + "\"}", text)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> semantic("{\"intent\":\"UNSUPPORTED\"}", text)).isInstanceOf(IllegalArgumentException.class);
        semantic("{\"intent\":\"CLARIFY\",\"issues\":[\"GUESTS_AMBIGUOUS\"]}", "Tìm khách sạn cho 5 người");
        semantic("{\"intent\":\"CLARIFY\",\"issues\":[\"UNSUPPORTED_FILTER\"]}", "Tìm khách sạn có hồ bơi ở Huế");
        assertThatThrownBy(() -> semantic("{\"intent\":\"CLARIFY\"}", "Tìm khách sạn ở Huế")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> semantic("{\"intent\":\"REFINE\",\"destination\":\"Huế\"}", "Đổi điểm đến sang nơi nào đó")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> semantic("{\"intent\":\"REFINE\",\"destination\":\"Huế\"}", "Tìm ở Huế thay vì Đà Lạt thêm yêu cầu lạ")).isInstanceOf(IllegalArgumentException.class);
    }
    @ParameterizedTest @ValueSource(strings={"Xem khách sạn thứ hai","Giá phòng thứ nhất bao nhiêu","Phòng đã chọn còn chỗ không"})
    void referenceEvidenceDoesNotResolveTargets(String text) {
        assertThatThrownBy(() -> semantic("{\"intent\":\"SELECTED\",\"reference\":\""+text+"\"}",text)).isInstanceOf(IllegalArgumentException.class);
        // C2 retired the deterministic SELECTED route, so the legacy contract must now ask.
        semantic("{\"intent\":\"CLARIFY\"}", text);
    }
    @ParameterizedTest @ValueSource(strings={"Bỏ giới hạn giá đi","Xóa giới hạn giá","Không cần giới hạn giá nữa"})
    void observedRemovalDiagnosticKeepsFullOperationValidation(String text) {
        // Phase 10 batch 3e (R161/R186 retired), expectation changed: the price removal → a clarification with no field.
        assertThatThrownBy(()->semantic("{\"intent\":\"REFINE\",\"remove\":[\"PRICE\"]}",text)).isInstanceOf(IllegalArgumentException.class);
        semantic("{\"intent\":\"CLARIFY\"}",text);
        assertThatThrownBy(()->semantic("{\"intent\":\"REFINE\",\"remove\":[\"STARS\"]}",text)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void starRemovalAndUnknownRemovalSuffixRemainDistinct() {
        // Phase 10 batch 3e, expectation changed: the star removal → a clarification with no field.
        assertThatThrownBy(()->semantic("{\"intent\":\"REFINE\",\"remove\":[\"STARS\"]}","Không cần giới hạn số sao nữa")).isInstanceOf(IllegalArgumentException.class);
        semantic("{\"intent\":\"CLARIFY\"}","Không cần giới hạn số sao nữa");
        assertThatThrownBy(()->semantic("{\"intent\":\"REFINE\",\"remove\":[\"PRICE\"]}","Bỏ giới hạn giá thêm điều kiện lạ")).isInstanceOf(IllegalArgumentException.class);
    }
}
