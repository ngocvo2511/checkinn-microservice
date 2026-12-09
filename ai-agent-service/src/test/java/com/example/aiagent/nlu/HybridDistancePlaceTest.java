package com.example.aiagent.nlu;

import java.util.List;
import org.junit.jupiter.api.Test;
import static com.example.aiagent.nlu.HybridExtractionValidatorTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * v5 (live-eval v4 §5): the model labelled place names ("khu", "Đồi Thông Gió") as DISTANCE, so the answer was
 * "chưa hỗ trợ khoảng cách" instead of the A06 destination question. A DISTANCE item must hold a distance/relative-position
 * word or a measured distance; otherwise it is dropped and, when the draft names no destination, its verbatim span goes to
 * A06. The first drafts are the exact raw outputs recorded in Docs/ai-agent/hybrid-nlu-live-v4 (synthetic sentences).
 */
class HybridDistancePlaceTest {
    // ------------------------------------------------------------------ v4 failures, replayed
    @Test void hold4018KhuIsAnAreaWordAndTheDestinationGoesToA06() {
        String raw = "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"An Phú\",\"span\":\"An Phú\",\"inferred\":false}},"
                + "\"stay\":null,\"unsupported\":[{\"span\":\"khu\",\"category\":\"DISTANCE\"}]}"; // repeats 1 and 3, identical
        var o = check("Cho mình xem chỗ ở khu An Phú", raw);
        assertThat(o.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(o.unsupported()).isEmpty();
        assertThat(o.destinationToResolve()).isEqualTo("An Phú"); // A06: two results → asked
    }
    @Test void hold4020APlaceNameReportedAsDistanceIsTheDestination() {
        String raw = "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{},\"stay\":null,\"unsupported\":[{\"span\":\"Đồi Thông Gió\",\"category\":\"DISTANCE\"}]}"; // repeat 2
        var o = check("Có homestay nào tại Đồi Thông Gió không", raw);
        assertThat(o.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(value(o, "cityName")).isEqualTo("Đồi Thông Gió");
        assertThat(o.destinationToResolve()).isEqualTo("Đồi Thông Gió"); // A06: 0 results → asked, never guessed
    }

    // ------------------------------------------------------------------ real distances stay UNSUPPORTED
    @Test void realDistancesKeepTheAtomicUnsupportedRule() {
        var cases = List.of(
                List.of("Khách sạn gần biển ở Vũng Tàu", "gần biển", "Vũng Tàu"),
                List.of("Khách sạn cách trung tâm 2 km ở Đà Lạt", "cách trung tâm 2 km", "Đà Lạt"),
                List.of("Khách sạn ở Hà Nội đi bộ ra chợ đêm", "đi bộ ra chợ đêm", "Hà Nội"),
                List.of("Khách sạn sát biển ở Nha Trang", "sát biển", "Nha Trang"),
                List.of("Homestay đối diện hồ Xuân Hương ở Đà Lạt", "đối diện hồ Xuân Hương", "Đà Lạt"),
                List.of("Đà Nẵng, khách sạn ngay cạnh cầu Rồng", "ngay cạnh cầu Rồng", "Đà Nẵng"),
                List.of("Vũng Tàu, ks cách bãi Sau 5 phút", "cách bãi Sau 5 phút", "Vũng Tàu"),
                List.of("Khách sạn 500m tới bãi biển ở Nha Trang", "500m tới bãi biển", "Nha Trang"));
        for (var c : cases) {
            var o = check(c.get(0), draft("CRITERIA", "SEARCH", "{\"cityName\":" + slot(c.get(2), c.get(2), false) + "}", "null",
                    "[{\"span\":\"" + c.get(1) + "\",\"category\":\"DISTANCE\"}]"));
            assertThat(o.kind()).as(c.get(0)).isEqualTo(ExtractionValidator.Kind.UNSUPPORTED);
            assertThat(o.patch()).isEmpty();
        }
    }
    @Test void anAreaWordNeverHidesARealDistanceNextToIt() {
        // "khu" alone is dropped; "gần biển" still makes the whole sentence UNSUPPORTED.
        var o = check("Khách sạn ở khu gần biển Vũng Tàu", draft("CRITERIA", "SEARCH", "{\"cityName\":" + slot("Vũng Tàu", "Vũng Tàu", false) + "}", "null",
                "[{\"span\":\"khu\",\"category\":\"DISTANCE\"},{\"span\":\"gần biển\",\"category\":\"DISTANCE\"}]"));
        assertThat(o.kind()).isEqualTo(ExtractionValidator.Kind.UNSUPPORTED);
        // A model that reports only "khu" and drops "gần" is caught by the known-unsupported check.
        var dropped = check("Khách sạn ở khu gần biển Vũng Tàu", draft("CRITERIA", "SEARCH", "{\"cityName\":" + slot("Vũng Tàu", "Vũng Tàu", false) + "}", "null",
                "[{\"span\":\"khu\",\"category\":\"DISTANCE\"}]"));
        assertThat(dropped.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
    }

    // ------------------------------------------------------------------ no guessing
    @Test void aPlaceSpanIsUsedOnlyVerbatimAndAlone() {
        // Different case than the sentence: within() accepts it after normalization, but it is not verbatim → asked again.
        var notVerbatim = check("Có homestay nào tại Đồi Thông Gió không", "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{},\"stay\":null,"
                + "\"unsupported\":[{\"span\":\"đồi thông gió\",\"category\":\"DISTANCE\"}]}");
        assertThat(notVerbatim.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
        assertThat(notVerbatim.reason()).isEqualTo("PLACE_UNCLEAR");
        // Two place-like spans and no destination: never pick one.
        var two = check("Homestay ở làng Chuồn hay Đồi Mây Hồng", "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{},\"stay\":null,"
                + "\"unsupported\":[{\"span\":\"làng Chuồn\",\"category\":\"DISTANCE\"},{\"span\":\"Đồi Mây Hồng\",\"category\":\"DISTANCE\"}]}");
        assertThat(two.reason()).isEqualTo("PLACE_UNCLEAR");
        // A destination the model did name wins; the dropped area word is not applied anywhere.
        var named = check("Tìm chỗ nghỉ ở khu Hòa Hải", draft("CRITERIA", "SEARCH", "{\"cityName\":" + slot("Hòa Hải", "Hòa Hải", false) + "}", "null",
                "[{\"span\":\"khu Hòa Hải\",\"category\":\"DISTANCE\"}]"));
        assertThat(named.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(named.destinationToResolve()).isEqualTo("Hòa Hải");
        // A span that is not a valid destination query (digits) is asked again, never applied.
        var digits = check("Tìm phòng ở khu 3", "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{},\"stay\":null,"
                + "\"unsupported\":[{\"span\":\"khu 3\",\"category\":\"DISTANCE\"}]}");
        assertThat(digits.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
    }
}
