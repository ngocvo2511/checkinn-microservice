package com.example.aiagent.nlu;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.assertj.core.api.Assertions.*;

/** The text {@link VietnameseNumbers#normalizeGrammar} gives for a number next to a comma or a point (accentless input). */
class VietnameseNumbersTest {
    @ParameterizedTest @CsvSource(delimiter = '|', value = {
            // the digits after a decimal separator are not a number of their own
            "1,05 trieu|1,05 trieu", "1 trieu 50 nghin|1.050 trieu", "1.050 nghin|1.050 nghin", "3,05 sao|3,05 sao", "2,05 phong|2,05 phong",
            // a comma that ends a clause still starts a new number, in digits or in words
            "1,5 trieu,hai phong|1,5 trieu,2 phong", "26/12/2026,bon phong|26/12/2026,4 phong", "toi da 2 trieu,03 phong|toi da 2 trieu,3 phong", "o hue, 02 phong|o hue, 2 phong",
            // glued amounts keep their malformed text, so every reader refuses them
            "1,2 trieu ruoi|1,2.5 trieu", "1,05 trieu 500 nghin|1,5.500 trieu"})
    void normalizedText(String text, String expected) {
        assertThat(VietnameseNumbers.normalizeGrammar(text)).isEqualTo(expected);
        assertThat(VietnameseNumbers.normalizeGrammar(expected)).as("a second pass changes nothing").isEqualTo(expected);
    }
}
