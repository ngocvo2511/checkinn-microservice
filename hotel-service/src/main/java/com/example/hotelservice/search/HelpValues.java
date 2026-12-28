package com.example.hotelservice.search;

import com.example.hotelservice.config.BusinessSettings;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Puts the current settings into a help text. {@code {NAME}} is a value; {@code [[a|b]]} is {@code a} when all its
 * values are known and {@code b} otherwise, so an article never shows a number that may be wrong.
 */
record HelpValues(Map<String, String> known) {
    /** For the vectors, which are made once: the size of a number does not change what an article is about. */
    static final HelpValues SAMPLE = new HelpValues(Map.of("HOLD_MINUTES", "15", "EARN_AMOUNT", "10.000", "POINT_VALUE", "500", "REVIEW_POINTS", "20"));

    private static final Pattern CHOICE = Pattern.compile("\\[\\[([^|\\]]*)\\|([^\\]]*)]]");
    private static final Pattern VALUE = Pattern.compile("\\{([A-Z_]+)}");

    static HelpValues of(BusinessSettings settings) {
        var known = new HashMap<String, String>();
        known.put("HOLD_MINUTES", String.valueOf(settings.minutes()));
        add(known, "EARN_AMOUNT", settings.amountPerEarnedPoint());
        add(known, "POINT_VALUE", settings.discountPerPoint());
        add(known, "REVIEW_POINTS", settings.reviewPoints());
        return new HelpValues(Map.copyOf(known));
    }

    private static void add(Map<String, String> known, String name, Optional<BigDecimal> value) {
        value.ifPresent(v -> known.put(name, new DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(Locale.forLanguageTag("vi-VN"))).format(v)));
    }

    String fill(String text) {
        String chosen = CHOICE.matcher(text).replaceAll(m -> java.util.regex.Matcher.quoteReplacement(
                VALUE.matcher(m.group(1)).results().allMatch(v -> known.containsKey(v.group(1))) ? m.group(1) : m.group(2)));
        return VALUE.matcher(chosen).replaceAll(m -> {
            String value = known.get(m.group(1));
            if (value == null) throw new IllegalStateException("Help text without a fallback for " + m.group(1));
            return value;
        });
    }
}
