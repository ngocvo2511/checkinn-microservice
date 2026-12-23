package com.example.placeservice.service;

import com.example.placeservice.enums.PlaceCategory;
import com.example.placeservice.enums.PlaceTheme;
import com.example.placeservice.service.OpeningHours.Window;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class OpeningHoursTest {

    /** Week rendered as "Mo|Tu|...", each day as "480-690+780-1020". */
    private static String week(String text) {
        return OpeningHours.parse(text).map(week -> week.stream()
                .map(day -> day.stream().map(w -> w.open() + "-" + w.close()).collect(Collectors.joining("+")))
                .collect(Collectors.joining("|"))).orElse("unreadable");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '=', value = {
            "Tu-Su 08:00-11:30,13:30-17:00 = |480-690+810-1020|480-690+810-1020|480-690+810-1020|480-690+810-1020|480-690+810-1020|480-690+810-1020",
            "Mo-Fr 08:30-20:00; Sa,Su 09:00-20:00 = 510-1200|510-1200|510-1200|510-1200|510-1200|540-1200|540-1200",
            "Mo off; Tu-Su 08:00-12:00 = |480-720|480-720|480-720|480-720|480-720|480-720",
            "Mo,We-Sa 09:00-17:00; PH,Su 08:30-18:00; Tu closed = 540-1020||540-1020|540-1020|540-1020|540-1020|510-1080",
            "Th-Mo 08:30 - 17:30 = 510-1050|||510-1050|510-1050|510-1050|510-1050",
            "Mo-Su 05:00-22:00;Mo-Su 08:00-22:00 = 480-1320|480-1320|480-1320|480-1320|480-1320|480-1320|480-1320",
            "Mo-Fr 07:00-10:00, Fr 09:00-12:00; PH off = 420-600|420-600|420-600|420-600|420-720||",
            "Sa 7:00-20:00 = |||||420-1200|",
            "Sa 15:00-02:00 = |||||900-1440|",
            "Sa 15:00-00:00 = |||||900-1440|",
            "Sa 00:00-24:00 = |||||0-1440|",
    })
    void readsSupportedForms(String text, String expected) {
        assertThat(week(text.strip())).isEqualTo(expected == null ? "" : expected.strip());
    }

    @Test
    void alwaysOpenCoversTheWholeWeek() {
        assertThat(OpeningHours.parse("24/7")).hasValueSatisfying(week ->
                assertThat(week).hasSize(7).allSatisfy(day -> assertThat(day).containsExactly(new Window(0, 1440))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"06:00-unknown", "12:00", "Mo-Su 18:00+", "6h30-22h", "24/7 17:30", "Mo-Su 07:300-22:00",
            "Mo-Su 08:00-22:00 \"hết hàng thì nghỉ\"", "PH 08:00-12:00", "Mo-Su off", "Mo-Su 08:61-10:00", "luôn mở", " "})
    void rejectsTextItDoesNotFullyUnderstand(String text) {
        assertThat(OpeningHours.parse(text)).isEmpty();
    }

    @Test
    void everyCatalogValueIsReadOrRejectedCleanly() throws Exception {
        List<String> values;
        try (var in = getClass().getResourceAsStream("/osm-opening-hours.txt")) {
            values = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
        long read = 0;
        for (String value : values) {
            var parsed = OpeningHours.parse(value);
            if (parsed.isEmpty()) continue;
            read++;
            for (List<Window> day : parsed.get()) {
                int previousClose = -1;
                for (Window window : day) {
                    assertThat(window.open()).as(value).isGreaterThan(previousClose).isLessThan(window.close());
                    assertThat(window.close()).as(value).isLessThanOrEqualTo(1440);
                    previousClose = window.close();
                }
            }
        }
        System.out.printf("opening hours read: %d of %d distinct values%n", read, values.size());
        assertThat((double) read / values.size()).isGreaterThan(0.85);
    }

    @Test
    void everyThemeHasAssumedHours() {
        for (PlaceTheme theme : PlaceTheme.values()) {
            assertThat(OpeningHours.assumed(PlaceCategory.ATTRACTION, theme)).hasSize(7).allMatch(day -> !day.isEmpty());
        }
    }
}
