package com.example.aiagent.nlu;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

/** Phase 7: extraction contract v3 parse rules and the catalog code-choice parse (offline, no model). */
class HybridV3ContractTest {
    static final String V2 = "{\"action\":\"CLARIFY\",\"intent\":\"SEARCH\",\"slots\":{},\"stay\":null,\"unsupported\":[]}";
    static String withIntent(String intent) { return V2.replace("\"SEARCH\"", "\"" + intent + "\""); }

    @Test void v2ContractIsUnchangedAndRejectsV3Additions() {
        assertThat(HybridExtraction.PROMPT_REVISION).isEqualTo("v2-r5");
        assertThat(HybridExtraction.parse(V2).intent()).isEqualTo(HybridExtraction.Intent.SEARCH);
        for (String intent : List.of("HOTEL_DETAIL", "ROOMS", "ROOM_DETAIL", "REVIEWS", "AVAILABILITY", "CANCELLATION_POLICY"))
            assertThatThrownBy(() -> HybridExtraction.parse(withIntent(intent))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> HybridExtraction.parse(V2.substring(0, V2.length() - 1) + ",\"amenities\":[]}")).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void v3AcceptsV2ObjectsQuestionTypesAndPhrases() {
        assertThat(HybridExtraction.parseV3(V2).catalogPhrases()).isFalse();
        for (String intent : List.of("HOTEL_DETAIL", "ROOMS", "ROOM_DETAIL", "REVIEWS", "AVAILABILITY", "CANCELLATION_POLICY"))
            assertThat(HybridExtraction.parseV3(withIntent(intent)).intent().question()).isTrue();
        var draft = HybridExtraction.parseV3(V2.substring(0, V2.length() - 1) + ",\"accommodationTypes\":[{\"span\":\"resort\"}],\"amenities\":[{\"span\":\"hồ bơi\"},{\"span\":\"wifi\"}]}");
        assertThat(draft.accommodationTypes()).containsExactly("resort");
        assertThat(draft.amenities()).containsExactly("hồ bơi", "wifi");
        assertThat(HybridExtraction.schemaV3()).contains("CANCELLATION_POLICY").contains("accommodationTypes");
        assertThat(HybridExtraction.schema()).doesNotContain("CANCELLATION_POLICY");
    }
    @Test void v3PhraseArraysAreStrict() {
        String base = V2.substring(0, V2.length() - 1);
        for (String bad : List.of(",\"amenities\":[{\"span\":\"wifi\"},{\"span\":\"wifi\"}]}", ",\"amenities\":[{\"span\":\"\"}]}",
                ",\"amenities\":[{\"span\":\"wifi\",\"code\":\"WIFI\"}]}", ",\"amenities\":[\"wifi\"]}", ",\"accommodationTypes\":[{\"span\":\"a\"},{\"span\":\"b\"},{\"span\":\"c\"},{\"span\":\"d\"}]}",
                ",\"amenityCodes\":[]}"))
            assertThatThrownBy(() -> HybridExtraction.parseV3(base + bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void questionTypeAloneIsAQuestionOutcomeAndOtherwiseCriteria() {
        var criteria = com.example.aiagent.orchestration.SearchCriteriaState.empty();
        var clock = java.time.Clock.fixed(java.time.Instant.parse("2026-11-22T03:00:00Z"), java.time.ZoneOffset.UTC);
        var question = ExtractionValidator.validate(HybridExtraction.parseV3(withIntent("REVIEWS")), "Ở đó khách đánh giá ra sao", criteria, clock);
        assertThat(question.kind()).isEqualTo(ExtractionValidator.Kind.QUESTION);
        assertThat(question.intent()).isEqualTo(HybridExtraction.Intent.REVIEWS);
        var digit = ExtractionValidator.validate(HybridExtraction.parseV3(withIntent("REVIEWS")), "Khách sạn số 2 được đánh giá ra sao", criteria, clock);
        assertThat(digit.reason()).as("an ordinal number is never dropped").isEqualTo("UNREPORTED_NUMBER");
        var amenity = ExtractionValidator.validate(HybridExtraction.parseV3("{\"action\":\"CRITERIA\",\"intent\":\"REFINE\",\"slots\":{},\"stay\":null,\"unsupported\":[],\"amenities\":[{\"span\":\"hồ bơi\"}]}"),
                "Có hồ bơi nữa nha", criteria, clock);
        assertThat(amenity.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(amenity.amenities()).containsExactly("hồ bơi");
        var unreported = ExtractionValidator.validate(HybridExtraction.parseV3(V2.replace("CLARIFY", "CRITERIA").replace("{}", "{\"cityName\":{\"value\":\"Đà Lạt\",\"span\":\"Đà Lạt\",\"inferred\":false}}")),
                "Đà Lạt có hồ bơi", criteria, clock);
        assertThat(unreported.reason()).as("a known facility word must be reported").isEqualTo("UNREPORTED_CONSTRAINT");
    }
    @Test void catalogChoiceAcceptsOnlyCatalogCodesOnePerPhrase() {
        var phrases = List.of(new CatalogChoice.Phrase(CatalogChoice.Kind.TYPE, "căn hộ"));
        var catalogs = Map.of(CatalogChoice.Kind.TYPE, Map.of("APARTMENT", "Apartment", "VILLA", "Villa"), CatalogChoice.Kind.AMENITY, Map.of("POOL", "Hồ bơi"));
        assertThat(CatalogChoice.parse("{\"choices\":[{\"kind\":\"TYPE\",\"phrase\":\"căn hộ\",\"code\":\"APARTMENT\"}]}", phrases, catalogs).getFirst().code()).isEqualTo("APARTMENT");
        assertThat(CatalogChoice.parse("{\"choices\":[{\"kind\":\"TYPE\",\"phrase\":\"căn hộ\",\"code\":null}]}", phrases, catalogs).getFirst().code()).isNull();
        for (String bad : List.of("{\"choices\":[{\"kind\":\"TYPE\",\"phrase\":\"căn hộ\",\"code\":\"RESORT\"}]}",
                "{\"choices\":[{\"kind\":\"TYPE\",\"phrase\":\"căn hộ\",\"code\":\"POOL\"}]}",
                "{\"choices\":[{\"kind\":\"AMENITY\",\"phrase\":\"căn hộ\",\"code\":\"POOL\"}]}",
                "{\"choices\":[{\"kind\":\"TYPE\",\"phrase\":\"biệt thự\",\"code\":\"VILLA\"}]}",
                "{\"choices\":[]}", "{\"choices\":[{\"kind\":\"TYPE\",\"phrase\":\"căn hộ\",\"code\":\"APARTMENT\",\"label\":\"x\"}]}", "not json"))
            assertThatThrownBy(() -> CatalogChoice.parse(bad, phrases, catalogs)).as(bad).isInstanceOf(IllegalArgumentException.class);
        var request = CatalogChoice.request(phrases, catalogs);
        assertThat(request.responseFormat().jsonSchema().name()).isEqualTo("catalog_code_choice_v1");
        assertThat(((dev.langchain4j.data.message.UserMessage) request.messages().getLast()).singleText()).contains("APARTMENT").contains("căn hộ");
    }
}
