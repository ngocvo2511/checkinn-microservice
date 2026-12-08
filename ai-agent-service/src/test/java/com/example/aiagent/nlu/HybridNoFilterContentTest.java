package com.example.aiagent.nlu;

import java.util.List;
import org.junit.jupiter.api.Test;
import static com.example.aiagent.nlu.HybridExtractionValidatorTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * v4 (live-eval v3 §5): the model labelled words without filter content of their own ("resort", "/đêm", "co phong",
 * "mỗi đêm") as AMENITY, so the whole sentence became UNSUPPORTED. Such an item is dropped and the rest of the draft is
 * validated as usual; an item with any content word keeps the atomic UNSUPPORTED rule. The first drafts below are the
 * exact raw model outputs recorded in Docs/ai-agent/hybrid-nlu-live-v3 (synthetic sentences); the rest are scripted.
 */
class HybridNoFilterContentTest {
    static final String UNSUPPORTED = "UNSUPPORTED";

    // ------------------------------------------------------------------ v3 failures, replayed
    @Test void hold3026ResortIsAnAccommodationWordAndTheDestinationGoesToA06() {
        var o = check("Tìm resort tại Vịnh Ngọc Trai", "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"Vịnh Ngọc Trai\","
                + "\"span\":\"Vịnh Ngọc Trai\",\"inferred\":false}},\"stay\":null,\"unsupported\":[{\"span\":\"resort\",\"category\":\"AMENITY\"}]}");
        assertThat(o.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(o.destinationToResolve()).isEqualTo("Vịnh Ngọc Trai"); // A06 decides (0 results → asked)
        assertThat(o.unsupported()).isEmpty();
    }
    @Test void hold3047PerNightIsAPriceScopeAndTheBelowPriceApplies() {
        var o = check("Nha Trang dưới 1 triệu/đêm", "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"Nha Trang\",\"span\":\"Nha Trang\","
                + "\"inferred\":false},\"maxPrice\":{\"value\":1000000,\"span\":\"dưới 1 triệu\",\"inferred\":false}},\"stay\":null,"
                + "\"unsupported\":[{\"span\":\"/đêm\",\"category\":\"AMENITY\"}]}");
        assertThat(o.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(value(o, "cityName")).isEqualTo("Nha Trang");
        assertThat(o.patch().get("maxPrice").value().decimalValue()).isEqualByComparingTo("1000000");
        assertThat(o.patch()).doesNotContainKey("minPrice");
    }
    @Test void adv3001CoPhongIsNotAnAmenity() {
        var o = check("tim khach san o da lat co phong duoi hai trieu moi dem", "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"da lat\","
                + "\"span\":\"da lat\",\"inferred\":false},\"maxPrice\":{\"value\":2000000,\"span\":\"duoi hai trieu\",\"inferred\":false}},\"stay\":null,"
                + "\"unsupported\":[{\"span\":\"co phong\",\"category\":\"AMENITY\"}]}");
        assertThat(o.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(value(o, "cityName")).isEqualTo("Đà Lạt");
        assertThat(o.patch().get("maxPrice").value().decimalValue()).isEqualByComparingTo("2000000"); // never the old 1.6–2.4M range
        assertThat(o.patch()).doesNotContainKey("minPrice");
    }
    @Test void adv3002MoiDemIsDroppedButTheStarsReadFromAPriceAreStillRejected() {
        var o = check("co gia hai trieu moi dem o vung tau khong", "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"maxPrice\":{\"value\":2000000,"
                + "\"span\":\"gia hai trieu\",\"inferred\":false},\"starRatings\":{ \"value\":[ 2 ], \"span\":\"hai trieu\", \"inferred\":false }},\"stay\":null,"
                + "\"unsupported\":[{\"span\":\"moi dem\",\"category\":\"AMENITY\"}]}");
        assertThat(o.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED); // asked again, nothing applied
        assertThat(o.patch()).isEmpty();
    }
    @Test void adv3009AnAmountReportedAsUnsupportedIsAContradictionAndIsAskedAgain() {
        var first = check("Ở Huế tầm 1 triệu/đêm nhưng tối đa 900k", "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"Huế\","
                + "\"span\":\"Huế\",\"inferred\":false},\"maxPrice\":{\"value\":900000,\"span\":\"tối đa 900k\",\"inferred\":false}},\"stay\":null,"
                + "\"unsupported\":[{\"span\":\"tầm 1 triệu/đêm\",\"category\":\"AMENITY\"}]}");
        var second = check("Ở Huế tầm 1 triệu/đêm nhưng tối đa 900k", "{\"action\":\"CRITERIA\",\"intent\":\"SEARCH\",\"slots\":{\"cityName\":{\"value\":\"Huế\","
                + "\"span\":\"Huế\",\"inferred\":false},\"maxPrice\":{\"value\":1000000,\"span\":\"tầm 1 triệu/đêm\",\"inferred\":false}},\"stay\":null,"
                + "\"unsupported\":[{\"span\":\"nhưng tối đa 900k\",\"category\":\"AMENITY\"}]}");
        for (var o : List.of(first, second)) {
            assertThat(o.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
            assertThat(o.reason()).isEqualTo("SELF_CONTRADICTION");
            assertThat(o.patch()).isEmpty();
        }
    }

    // ------------------------------------------------------------------ scripted: no-content items are dropped
    @Test void accommodationAndHasRoomWordsAreDroppedAndTheRestApplies() {
        String raw = draft("CRITERIA", "SEARCH", "{\"cityName\":" + slot("Phú Quốc", "Phú Quốc", false) + "}", "null",
                "[{\"span\":\"resort nào\",\"category\":\"AMENITY\"},{\"span\":\"còn phòng không\",\"category\":\"AMENITY\"}]");
        var o = check("Có resort nào ở Phú Quốc còn phòng không", raw);
        assertThat(o.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(value(o, "cityName")).isEqualTo("Phú Quốc");
        var homestay = check("Homestay ở Hà Giang mỗi đêm khoảng 500k", draft("CRITERIA", "SEARCH", "{\"cityName\":" + slot("Hà Giang", "Hà Giang", false)
                + ",\"maxPrice\":" + slot(500000, "khoảng 500k", false) + "}", "null",
                "[{\"span\":\"Homestay\",\"category\":\"AMENITY\"},{\"span\":\"mỗi đêm\",\"category\":\"AMENITY\"}]"));
        assertThat(homestay.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(homestay.patch().get("minPrice").value().decimalValue()).isEqualByComparingTo("400000");
        assertThat(homestay.patch().get("maxPrice").value().decimalValue()).isEqualByComparingTo("600000");
        var resortPrice = check("Khu nghỉ dưỡng ở Côn Đảo tối đa 3 triệu/đêm", draft("CRITERIA", "SEARCH", "{\"cityName\":" + slot("Côn Đảo", "Côn Đảo", false)
                + ",\"maxPrice\":" + slot(3000000, "tối đa 3 triệu", false) + "}", "null", "[{\"span\":\"Khu nghỉ dưỡng\",\"category\":\"AMENITY\"}]"));
        assertThat(resortPrice.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(resortPrice.patch().get("maxPrice").value().decimalValue()).isEqualByComparingTo("3000000");
    }
    @Test void droppingAnItemNeverSkipsTheOtherChecks() {
        // The remaining slots still pass every rule: a price without per-night scope is still refused after "resort" is dropped.
        var o = check("Resort ở Nha Trang tối đa 2 triệu", draft("CRITERIA", "SEARCH", "{\"cityName\":" + slot("Nha Trang", "Nha Trang", false)
                + ",\"maxPrice\":" + slot(2000000, "tối đa 2 triệu", false) + "}", "null", "[{\"span\":\"Resort\",\"category\":\"AMENITY\"}]"));
        assertThat(o.reason()).isEqualTo("PRICE_SCOPE");
        // A write action is never dropped silently, even when its words look generic. v5 (decision 08/12/2026: an action the
        // agent cannot perform next to criteria still searches): it is declined and the answer says so (declinedAction).
        var write = check("Còn phòng ở Huế không", draft("CRITERIA", "SEARCH", "{\"cityName\":" + slot("Huế", "Huế", false) + "}", "null",
                "[{\"span\":\"Còn phòng\",\"category\":\"WRITE_ACTION\"}]"));
        assertThat(write.kind()).isEqualTo(ExtractionValidator.Kind.ACCEPTED);
        assertThat(write.declinedAction()).isTrue();
        var alone = check("Còn phòng không", draft("CRITERIA", "SEARCH", "{}", "null", "[{\"span\":\"Còn phòng\",\"category\":\"WRITE_ACTION\"}]"));
        assertThat(alone.kind()).isEqualTo(ExtractionValidator.Kind.UNSUPPORTED);
    }

    // ------------------------------------------------------------------ controls: a content word keeps the atomic rule
    @Test void realAmenitiesDistancesAndRoomTypesStayUnsupported() {
        record Control(String sentence, String city, String span, String category) {}
        for (var c : List.of(
                new Control("Resort ở Phú Quốc có hồ bơi", "Phú Quốc", "có hồ bơi", "AMENITY"),
                new Control("Resort ở Phú Quốc có hồ bơi", "Phú Quốc", "Resort ở Phú Quốc có hồ bơi", "AMENITY"),
                new Control("Khách sạn gần biển ở Vũng Tàu, dưới 1 triệu/đêm", "Vũng Tàu", "gần biển", "DISTANCE"),
                new Control("Homestay view núi ở Đà Lạt", "Đà Lạt", "Homestay view núi", "AMENITY"),
                new Control("Khách sạn ở Hà Nội gần chợ đêm", "Hà Nội", "gần chợ đêm", "DISTANCE"),
                new Control("Còn phòng có bãi đỗ xe ở Huế không", "Huế", "Còn phòng có bãi đỗ xe", "AMENITY"),
                new Control("Phòng có ban công ở Đà Nẵng", "Đà Nẵng", "Phòng có ban công", "AMENITY"),
                new Control("Còn phòng view biển ở Vũng Tàu không", "Vũng Tàu", "phòng view biển", "AMENITY"),
                new Control("Phòng đôi ở Đà Nẵng ngày kia", "Đà Nẵng", "Phòng đôi", "AMENITY"),
                new Control("Khách sạn đánh giá cao nhất ở Nha Trang", "Nha Trang", "đánh giá cao nhất", "SORT"))) {
            var o = check(c.sentence(), draft("CRITERIA", "SEARCH", "{\"cityName\":" + slot(c.city(), c.city(), false) + "}", "null",
                    "[{\"span\":\"" + c.span() + "\",\"category\":\"" + c.category() + "\"}]"));
            assertThat(o.kind().name()).as(c.sentence() + " / " + c.span()).isEqualTo(UNSUPPORTED);
            assertThat(o.patch()).isEmpty();
        }
        // A known amenity the model dropped entirely is still refused, never applied.
        var silent = check("Resort ở Phú Quốc có hồ bơi", draft("CRITERIA", "SEARCH", "{\"cityName\":" + slot("Phú Quốc", "Phú Quốc", false) + "}", "null",
                "[{\"span\":\"Resort\",\"category\":\"AMENITY\"}]"));
        assertThat(silent.reason()).isEqualTo("UNREPORTED_CONSTRAINT");
    }
    @Test void anAmountNextToARealAmenityStaysUnsupported() {
        var o = check("ks o nha trang co ho boi moi dem tam 1 trieu", draft("CRITERIA", "SEARCH", "{\"cityName\":" + slot("Nha Trang", "nha trang", false) + "}", "null",
                "[{\"span\":\"co ho boi moi dem tam 1 trieu\",\"category\":\"AMENITY\"}]"));
        assertThat(o.kind()).isEqualTo(ExtractionValidator.Kind.UNSUPPORTED);
    }
}
