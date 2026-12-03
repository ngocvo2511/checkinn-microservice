package com.example.aiagent.orchestration;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.assertj.core.api.Assertions.*;

class MonetaryScorerV2Test {
    static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    static ObjectNode state(JsonNode price) {
        var out = JSON.createObjectNode(); out.putObject("maxPrice").put("origin", "USER_PROVIDED").set("value", price); return out;
    }
    @ParameterizedTest @CsvSource({"2000000,2000000.0,true", "2000000,2000001,false", "9007199254740993,9007199254740992,false", "-1,-1,false"})
    void exactDecimals(String left, String right, boolean equal) throws Exception {
        assertThat(MonetaryScorerV2.equalCriteria(state(JSON.readTree(left)), state(JSON.readTree(right)))).isEqualTo(equal);
    }
    @Test void stringsMissingNullAndBinaryFloatsAreRejected() {
        var valid = state(IntNode.valueOf(2000000));
        for (var value : new JsonNode[]{TextNode.valueOf("2000000"), NullNode.instance, DoubleNode.valueOf(2000000), FloatNode.valueOf(2000000)})
            assertThat(MonetaryScorerV2.equalCriteria(valid, state(value))).isFalse();
        assertThat(MonetaryScorerV2.equalCriteria(JSON.createObjectNode(), state(IntNode.valueOf(0)))).isFalse();
        assertThat(MonetaryScorerV2.equalCriteria(JSON.createObjectNode(), state(NullNode.instance))).isFalse();
    }
    @Test void provenanceExclusiveAndNonMonetaryFieldsStayStrict() {
        var base = state(IntNode.valueOf(2000000)); var changed = base.deepCopy();
        ((ObjectNode) changed.path("maxPrice")).put("origin", "USER_CONFIRMED");
        assertThat(MonetaryScorerV2.equalCriteria(base, changed)).isFalse();
        changed = base.deepCopy(); changed.putObject("referencePriceExclusive").put("value", true).put("origin", "USER_PROVIDED");
        assertThat(MonetaryScorerV2.equalCriteria(base, changed)).isFalse();
        base.putObject("adults").put("value", 2).put("origin", "USER_PROVIDED"); changed = base.deepCopy();
        ((ObjectNode) changed.path("adults")).set("value", DecimalNode.valueOf(new BigDecimal("2.0")));
        assertThat(MonetaryScorerV2.equalCriteria(base, changed)).isFalse();
    }
    @Test void reversedAndExclusiveEmptyRangesAreRejected() {
        var base = state(IntNode.valueOf(2)); base.putObject("minPrice").put("value", 3).put("origin", "USER_PROVIDED");
        assertThat(MonetaryScorerV2.equalCriteria(base, base)).isFalse();
        ((ObjectNode)base.path("minPrice")).put("value", 2);
        base.putObject("referencePriceExclusive").put("value", true).put("origin", "USER_PROVIDED");
        assertThat(MonetaryScorerV2.equalCriteria(base, base)).isFalse();
    }
}
