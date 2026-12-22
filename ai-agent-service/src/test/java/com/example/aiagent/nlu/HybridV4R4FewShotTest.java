package com.example.aiagent.nlu;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static com.example.aiagent.nlu.HybridV4ContractTest.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Phase 10 step 4, prompt v4-r4 (offline): every few-shot example of the v4 instruction is a valid v4 object, keeps the
 * schema's property order (Gemini follows it; the v4-r3 lesson), and gives the intended outcome when validated against its own
 * sentence. The examples come from dev sets only (advanced-dev-v1/v1.1, advanced-dev-v2, advanced-dev-v3), never a holdout.
 */
class HybridV4R4FewShotTest {
    static Map<String, String> examples() {
        var out = new LinkedHashMap<String, String>();
        String text = HybridExtraction.instructionV4();
        for (String line : text.substring(text.indexOf("Examples (utterance => output):\n")).split("\n")) {
            int arrow = line.indexOf(" => {");
            if (arrow > 0) out.put(line.substring(0, arrow), line.substring(arrow + 4));
        }
        return out;
    }
    static List<String> order(JsonNode schemaProperties) {
        var names = new ArrayList<String>(); schemaProperties.fieldNames().forEachRemaining(names::add); return names;
    }
    static void keysFollow(JsonNode node, List<String> order, String where) {
        var keys = new ArrayList<String>(); node.fieldNames().forEachRemaining(keys::add);
        assertThat(order).as(where).containsAll(keys);
        assertThat(keys).as(where + " keeps the schema order").isSortedAccordingTo(java.util.Comparator.comparingInt(order::indexOf));
    }

    @Test void revisionAndExampleSet() {
        assertThat(HybridExtraction.PROMPT_REVISION_V4).isEqualTo("v4-r11"); // C2 adds a NAME choice alongside the C1 examples
        assertThat(examples().keySet()).containsExactly(
                "tầm 1tr2/đêm ở Đà Nẵng", "từ 500 đến 700 nghìn/đêm ở Vũng Tàu", "à nhầm, Hội An chứ không phải Huế",
                "thêm 1 người lớn nữa nha", "bỏ điều kiện 4 sao đi", "Vũng Tàu thứ 7 này ở 2 đêm", "chỗ đó có hồ bơi không",
                "có hồ bơi và gần chợ đêm, Phú Quốc", "cho mình xem đánh giá của cái thứ hai",
                // v4-r4: dev examples for the v4-r3 errors
                "à không phải 2 người lớn mà là 3", "sửa lại: trả phòng 29/3/2027", "ngày trả phòng lùi thêm 2 ngày",
                "à quên, nhà mình có thêm 1 bé nữa", "ở đây có phòng gym không", "phòng đã đặt ở Cần Thơ mình không đi nữa",
                "hạ giá tối đa xuống 1,5 triệu/đêm", "không, 2 phòng thôi",
                "Khách sạn Hôm Nay ở Huế có gì hay",
                // v4-r5 (contract C1): compare-shift-dev-v1 examples
                "so sánh giá của khách sạn số 2 với số 1 xem cái nào đắt hơn", "so sánh 2 khách sạn đầu tiên giúp mình",
                "hai cái vừa rồi cái nào tốt hơn", "xem khách sạn thứ ba trong danh sách",
                "chọn khách sạn Mây Trắng giúp tôi", "đổi lịch thêm 3 ngày nhé");
    }
    @Test void everyExampleIsAValidV4ObjectInSchemaOrder() throws Exception {
        var schema = JSON.readTree(HybridExtraction.schemaV4());
        var top = order(schema.get("properties"));
        var operation = order(schema.at("/properties/operations/items/properties"));
        var unsupported = order(schema.at("/properties/unsupported/items/properties"));
        for (var example : examples().entrySet()) {
            var node = JSON.readTree(example.getValue());
            HybridExtraction.parseV4(example.getValue());
            keysFollow(node, top, example.getKey());
            for (var op : node.path("operations")) keysFollow(op, operation, example.getKey() + " operation");
            for (var item : node.path("unsupported")) keysFollow(item, unsupported, example.getKey() + " unsupported");
        }
    }
    @Test void theV4R4ExamplesGiveTheIntendedOutcome() {
        var ex = examples();
        var base = criteria(BASE); // Huế 2027-03-20..22, 2 adults, 0 children, 1 room
        var corrected = validate(ex.get("à không phải 2 người lớn mà là 3"), "à không phải 2 người lớn mà là 3", base);
        accepted(corrected);
        assertThat(value(corrected, "adults")).isEqualTo("3");
        var checkOut = validate(ex.get("sửa lại: trả phòng 29/3/2027"), "sửa lại: trả phòng 29/3/2027", base);
        accepted(checkOut);
        assertThat(value(checkOut, "checkOut")).isEqualTo("\"2027-03-29\"");
        assertThat(value(checkOut, "checkIn")).isEqualTo("\"2027-03-20\""); // the check-in is kept
        var shifted = validate(ex.get("ngày trả phòng lùi thêm 2 ngày"), "ngày trả phòng lùi thêm 2 ngày", base);
        accepted(shifted);
        assertThat(value(shifted, "checkOut")).isEqualTo("\"2027-03-24\"");
        var child = validate(ex.get("à quên, nhà mình có thêm 1 bé nữa"), "à quên, nhà mình có thêm 1 bé nữa", base);
        accepted(child);
        assertThat(value(child, "children")).isEqualTo("1");
        var question = validate(ex.get("ở đây có phòng gym không"), "ở đây có phòng gym không", base);
        assertThat(question.kind()).isEqualTo(ExtractionValidator.Kind.QUESTION);
        assertThat(question.patch()).isEmpty();
        var booked = validate(ex.get("phòng đã đặt ở Cần Thơ mình không đi nữa"), "phòng đã đặt ở Cần Thơ mình không đi nữa", base);
        assertThat(booked.kind()).isEqualTo(ExtractionValidator.Kind.UNSUPPORTED);
        assertThat(booked.reason()).isEqualTo(ExtractionValidator.EXISTING_BOOKING);
        assertThat(booked.patch()).isEmpty();
    }
    /** v4-r4 dev round 2 (kept as asked): a number inside a question is never dropped; an ordinal may name another hotel. */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource(delimiter = '|', value = {
            "nơi này có đạt 4 sao không|HOTEL_DETAIL|nơi này",
            "phòng ở đây có loại nào cho 4 người không|ROOMS|ở đây"})
    void aNumberInsideAQuestionIsAskedAgainNotDropped(String sentence, String intent, String span) {
        var outcome = validate(draft(intent, "\"target\":{\"kind\":\"SELECTED\",\"span\":\"" + span + "\"}"), sentence, criteria(BASE));
        assertThat(outcome.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
        assertThat(outcome.patch()).isEmpty();
    }
    /** AVAILABILITY keeps the stay rules: an unreported date is still asked again. */
    @Test void anAvailabilityQuestionStillReportsItsDate() {
        var outcome = validate(draft("AVAILABILITY", ""), "ở đây còn phòng ngày 25/3/2027 không", criteria(BASE));
        assertThat(outcome.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
    }
    /** v4-r4 dev round 3 (ADV10D-010): a starsAtLeast span cut before "trở lên" is asked again, never applied as exactly N. */
    @Test void aStarFloorSpanCutBeforeItsBoundWordIsAskedAgain() {
        String sentence = "lấy 3 sao trở lên nhé";
        var cut = validate(draft("REFINE", "\"starsAtLeast\":{\"value\":3,\"span\":\"3 sao\"}"), sentence, criteria(BASE));
        assertThat(cut.kind()).isEqualTo(ExtractionValidator.Kind.REJECTED);
        var whole = validate(draft("REFINE", "\"starsAtLeast\":{\"value\":3,\"span\":\"3 sao trở lên\"}"), sentence, criteria(BASE));
        accepted(whole);
        assertThat(value(whole, "starRatings")).isEqualTo("[3,4,5]");
        var exact = validate(draft("REFINE", "\"starsAtLeast\":{\"value\":3,\"span\":\"3 sao\"}"), "lấy 3 sao nhé", criteria(BASE));
        accepted(exact);
        assertThat(value(exact, "starRatings")).isEqualTo("[3]");
    }
}
