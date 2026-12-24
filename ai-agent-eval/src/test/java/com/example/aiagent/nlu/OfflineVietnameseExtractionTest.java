package com.example.aiagent.nlu;

import com.example.aiagent.orchestration.SearchCriteriaState;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import static org.assertj.core.api.Assertions.*;

/**
 * The frozen extraction protocol on its own: schema, strict parsing and literal corroboration. These cases came from the service's
 * LlmVietnameseOfflineTest when the offline LLM path left the service (Phase 10 batch 3e); a refusal there was INVALID_NLU with no
 * READ, here it is the exception that produced it.
 */
class OfflineVietnameseExtractionTest {
    static final ObjectMapper JSON = new ObjectMapper();
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-22T03:00:00Z"), ZoneOffset.UTC);
    static String extraction(String intent, String values) {
        try {
            var root = JSON.createObjectNode().put("action", "CRITERIA").put("intent", intent).put("reference", "");
            var fields = root.putObject("fields"); JSON.readTree(values).fields().forEachRemaining(e ->
                    fields.putObject(e.getKey()).put("operation", "REPLACE").set("value", e.getValue()));
            root.putArray("missingSlots"); root.putArray("inferredFields"); return root.toString();
        } catch (Exception failure) { throw new AssertionError(failure); }
    }
    static String reference(String action, String message) {
        try {
            var root = (ObjectNode) JSON.readTree(extraction("CLARIFY", "{}"));
            root.put("action", action).put("reference", message); return root.toString();
        } catch (Exception failure) { throw new AssertionError(failure); }
    }
    /** The steps of the former orchestrator path: parse, rewrite the sentence, read it with the grammar, corroborate. */
    static ExtractionProposal admit(String json, String message) {
        var proposed = OfflineVietnameseExtraction.parse(json, CLOCK);
        String literal = OfflineVietnameseExtraction.literalUtterance(message);
        var read = ComparisonRouting.candidate(literal) ? new ExtractionProposal(ExtractionProposal.Intent.CLARIFY, Map.of(), null)
                : VietnameseParser.reviewedDefaults().extract(literal, CLOCK);
        return OfflineVietnameseExtraction.corroborate(proposed, read, message);
    }
    static void refused(String json, String message) {
        assertThatThrownBy(() -> admit(json, message)).as(message).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest @ValueSource(strings = {"Tìm khách sạn ở Đà Lạt", "Tìm chỗ nghỉ ở Đà Lạt"})
    void theLiteralReadingIsAdmitted(String message) {
        var admitted = admit(extraction("SEARCH", "{\"cityName\":\"Đà Lạt\"}"), message);
        assertThat(admitted.clarification()).isNull();
        assertThat(admitted.fields().keySet()).containsExactly("cityName");
        assertThat(admitted.fields().get("cityName").value().asText()).isEqualTo("Đà Lạt");
    }
    @Test void exploreIsAdmittedAsBrowse() {
        assertThat(admit(extraction("BROWSE", "{\"cityName\":\"Đà Lạt\"}"), "Khám phá Đà Lạt").intent()).isEqualTo(ExtractionProposal.Intent.BROWSE);
    }
    @Test void literalReferencePriceUsesExactMoneyValue() {
        var admitted = admit(extraction("SEARCH", "{\"cityName\":\"Nha Trang\",\"maxPrice\":2000000,\"referencePriceExclusive\":true}"),
                "Tìm khách sạn ở Nha Trang giá tham khảo dưới 2 triệu");
        assertThat(admitted.fields().get("maxPrice").value().decimalValue()).isEqualByComparingTo("2000000");
    }
    @Test void modelValuesAreNeverConfirmedByThemselves() {
        String values = "{\"cityName\":\"Đà Lạt\",\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-03\",\"rooms\":1,\"adults\":2,\"children\":0}";
        assertThat(OfflineVietnameseExtraction.parse(extraction("SEARCH", values), CLOCK).criteria().patch(false).values())
                .allMatch(s -> s.origin() == SearchCriteriaState.Origin.MODEL_PROPOSED);
        assertThat(admit(extraction("SEARCH", values), "Tìm khách sạn ở Đà Lạt từ 01/12/2026 đến 03/12/2026, 2 người lớn, 0 trẻ em, 1 phòng")
                .fields().keySet()).contains("adults", "children", "rooms", "checkIn", "checkOut", "cityName");
    }
    @Test void missingDestinationAndGroupRetainsOnlyLiteralDates() {
        String dates = extraction("SEARCH", "{\"checkIn\":\"2026-12-15\",\"checkOut\":\"2026-12-17\"}");
        String message = "Tìm chỗ nghỉ cho đoàn vào ngày 15 đến 17/12/2026";
        assertThat(admit(dates.replace("\"missingSlots\":[]", "\"missingSlots\":[\"cityName\",\"adults\",\"children\",\"rooms\"]"), message)
                .fields().keySet()).containsExactlyInAnyOrder("checkIn", "checkOut");
        refused(dates, message);
    }
    @Test void genericPeopleCannotBecomeConfirmedAdults() {
        refused(extraction("SEARCH", "{\"adults\":2}"), "Tìm khách sạn cho 2 người");
    }
    @ParameterizedTest @ValueSource(strings = {
            "{\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-03\"}", "{\"adults\":2}",
            "{\"cityName\":\"Hà Nội\"}", "{\"hotelName\":\"https://evil.invalid\"}",
            "{\"maxPrice\":1}", "{\"starRatings\":[5]}"})
    void hallucinatedOrUncorroboratedSlotsAreRefused(String fields) {
        refused(extraction("SEARCH", fields), "Tìm khách sạn ở Đà Lạt");
    }
    @ParameterizedTest @ValueSource(strings = {"Tìm khách sạn cho 2 người", "Tìm khách sạn có hồ bơi ở Đà Lạt", "Tìm khách sạn ở nơi nào đó",
            "Tìm khách sạn ở Đà Lạt giá từ 2 đến 1", "Tìm khách sạn ở Đà Lạt giá tối đa 2 triệu"})
    void ambiguityCannotBeErasedBySafeLookingModel(String message) {
        refused(extraction("SEARCH", "{}"), message);
    }
    @ParameterizedTest @MethodSource("invalidJson")
    void malformedOrForgedProposalFailsClosed(String json) { refused(json, "Tìm khách sạn ở Đà Lạt"); }
    static java.util.stream.Stream<String> invalidJson() {
        String valid = extraction("SEARCH", "{\"cityName\":\"Đà Lạt\"}");
        return java.util.stream.Stream.of("{", "[]", "```json\n" + valid + "\n```", valid + "{}", " ".repeat(8193),
                valid.replace("\"SEARCH\"", "\"WRITE\""), valid.replace("\"SEARCH\"", "7"), valid.replace("\"fields\":", "\"unknown\":0,\"fields\":"),
                valid.replace("\"action\":", "\"action\":\"CRITERIA\",\"action\":"), valid.replace("\"reference\":\"\",", ""),
                valid.replace("\"operation\":\"REPLACE\"", "\"operation\":\"REPLACE\",\"confirmed\":true"),
                valid.replace("\"operation\":\"REPLACE\"", "\"operation\":\"REPLACE\",\"provenance\":\"USER_CONFIRMED\""),
                extraction("SEARCH", "{\"hotelId\":\"11111111-1111-4111-8111-111111111111\"}"),
                extraction("SEARCH", "{\"roomId\":\"33333333-3333-4333-8333-333333333333\"}"),
                extraction("SEARCH", "{\"adults\":\"2\"}"), extraction("SEARCH", "{\"starRatings\":[1,2,3,4,5,6]}"),
                extraction("SEARCH", "{\"minPrice\":200,\"maxPrice\":100}"), extraction("SEARCH", "{\"maxPrice\":-1}"),
                valid.replace("\"inferredFields\":[]", "\"inferredFields\":[\"cityName\"]"),
                valid.replace("\"missingSlots\":[]", "\"missingSlots\":[\"adults\",\"adults\"]"));
    }
    @ParameterizedTest @ValueSource(strings = {"So sánh hai khách sạn đầu tiên", "So sánh giá hai khách sạn đầu tiên", "So sánh đánh giá của hai khách sạn đầu tiên"})
    void aComparisonIsAdmittedWithNoCriteria(String message) {
        assertThat(admit(reference("COMPARISON", message), message).fields()).isEmpty();
    }
    @Test void forgedReferenceDoesNotBind() {
        refused(reference("SELECTED", "Kiểm tra phòng đã chọn"), "Tìm khách sạn Đà Lạt");
    }
    @Test void quotedUnmappedDestinationIsNotAdmitted() {
        refused(extraction("SEARCH", "{\"cityName\":\"Nơi chưa biết\"}"), "Tìm khách sạn ở \"Nơi chưa biết\"");
    }
    @Test void schemaMatchesExistingCriteriaAndHasNoAuthorityFields() throws Exception {
        var schema = JSON.readTree(OfflineVietnameseExtraction.schema());
        assertThat(schema.path("additionalProperties").asBoolean()).isFalse();
        assertThat(schema.path("required")).hasSize(6);
        assertThat(schema.at("/properties/fields/properties").size()).isEqualTo(11);
        assertThat(schema.toString()).doesNotContain("hotelId", "roomId", "USER_CONFIRMED", "confirmed");
    }
}
