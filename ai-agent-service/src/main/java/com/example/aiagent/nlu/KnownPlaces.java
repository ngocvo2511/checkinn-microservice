package com.example.aiagent.nlu;

import java.text.Normalizer;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A message in which the names of places the guest already sees are replaced by neutral words. Names contain anything:
 * "Quảng trường" reads as "bỏ qua" after "bỏ", "Vườn quốc gia" contains a price word. Everything else stays as typed.
 */
public final class KnownPlaces {

    private final String text;
    private final Map<String, String> names;

    private KnownPlaces(String text, Map<String, String> names) {
        this.text = text;
        this.names = names;
    }

    public static KnownPlaces in(String message, Collection<String> known) {
        String text = Normalizer.normalize(message, Normalizer.Form.NFC).replaceAll("\\s+", " ").strip();
        var names = new LinkedHashMap<String, String>();
        // Longest first, so "Chợ Đà Lạt" does not break up "Chợ Đà Lạt Cũ". One word alone may be an ordinary word.
        var ordered = known.stream().map(name -> Normalizer.normalize(name, Normalizer.Form.NFC).replaceAll("\\s+", " ").strip())
                .filter(name -> name.contains(" ")).distinct().sorted(Comparator.comparingInt(String::length).reversed()).toList();
        for (String name : ordered) {
            String word = "Zq" + (char) ('a' + names.size() / 26) + (char) ('a' + names.size() % 26);
            String replaced = replace(text, name, word);
            if (replaced.equals(text)) continue;
            text = replaced;
            names.put(word, name);
        }
        return new KnownPlaces(names.isEmpty() ? message : text, names);
    }

    private static String replace(String text, String name, String word) {
        String plain = VietnameseParser.normalize(text);
        String wanted = VietnameseParser.normalize(name);
        if (plain.length() != text.length() || wanted.length() != name.length()) return text;
        for (int at = plain.indexOf(wanted); at >= 0; at = plain.indexOf(wanted, at + 1)) {
            int end = at + wanted.length();
            String typed = text.substring(at, end);
            boolean whole = (at == 0 || !Character.isLetterOrDigit(plain.charAt(at - 1))) && (end == plain.length() || !Character.isLetterOrDigit(plain.charAt(end)));
            if (whole && (typed.equalsIgnoreCase(name) || typed.equalsIgnoreCase(wanted))) {
                return replace(text.substring(0, at) + word + text.substring(end), name, word);
            }
        }
        return text;
    }

    public String text() {
        return text;
    }

    /** The reading with the real names back in place. */
    public ItineraryReading restore(ItineraryReading reading) {
        if (names.isEmpty()) return reading;
        return new ItineraryReading(restore(reading.destinations()), reading.start(), reading.end(), reading.days(), reading.dayChange(), reading.pace(),
                reading.interests(), reading.dislikes(), restore(reading.include()), restore(reading.exclude()), reading.meals(), reading.unreadDate(), reading.complete());
    }

    private List<String> restore(List<String> values) {
        return values.stream().map(value -> {
            for (var name : names.entrySet()) value = value.replace(name.getKey(), name.getValue());
            return value;
        }).toList();
    }
}
