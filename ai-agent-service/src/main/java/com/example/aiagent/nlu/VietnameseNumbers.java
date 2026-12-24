package com.example.aiagent.nlu;

import java.math.BigDecimal;
import java.util.*;
import java.util.regex.*;

/** Bounded literal number grammar; normalization never supplies a missing year or money unit. */
final class VietnameseNumbers {
    private static final Map<String, Integer> DIGITS = Map.of("khong", 0, "mot", 1, "hai", 2, "ba", 3, "bon", 4,
            "nam", 5, "sau", 6, "bay", 7, "tam", 8, "chin", 9);
    /** Accentless number words (also used by {@link PriceExpressions} to read an amount written in words). */
    static final String WORD = "(?:khong|mot|hai|ba|bon|nam|sau|bay|tam|chin|muoi|tram|nghin|ngan|le|linh|lam|tu)";
    private static final String NUMBER = "(?:[0-9]{1,4}|" + WORD + "(?: " + WORD + "){0,14})";
    /** The number read back from a model span: digits, or number words up to 99 (an unknown word after "mươi" is refused by {@link #integer}). */
    private static final String COUNT = "([0-9]{1,3}|mot|hai|ba|bon|nam|sau|bay|tam|chin|muoi(?: [a-z]+)?|[a-z]+ muoi(?: [a-z]+)?)";
    private VietnameseNumbers() {}
    /** "number + unit" in a normalized text, the number in group 1; {@code unit} is an application-owned expression. */
    static Pattern counted(String unit) { return Pattern.compile("(?<![a-z0-9])" + COUNT + " " + unit + "(?![a-z])"); }
    /** The number of the only "number + unit" of the text; empty when absent or repeated. An unreadable number throws. */
    static OptionalInt only(Pattern counted, String text) {
        var m = counted.matcher(text);
        if (!m.find()) return OptionalInt.empty();
        int value = integer(m.group(1));
        return m.find() ? OptionalInt.empty() : OptionalInt.of(value);
    }
    /** One word of a number: digits, a number word but "khong" (mostly the question word), or the "tu" of "mot trieu tu". */
    static boolean numberToken(String word) {
        return !word.isEmpty() && (word.chars().allMatch(c -> c >= '0' && c <= '9') || !word.equals("khong") && DIGITS.containsKey(word)
                || List.of("tu", "lam", "muoi", "tram", "le", "linh").contains(word));
    }
    /** Accentless words that never start a number: "từ", the unit of the money before ("800 nghìn một phòng"), "lễ", "làm". */
    private static final Set<String> NEVER_FIRST = Set.of("tu", "nghin", "ngan", "le", "linh", "lam");
    /**
     * The run of number words {@link #NUMBER} matched before a unit, its number in digits. The run may start with words that are no
     * part of it; they stay in the text, so a later check still sees them. Nothing else is skipped: "hai ba trieu" (two or three
     * million) stays unreadable and throws, it is never 3 trieu. Before people, rooms and stars ({@code counted}) "nghin" belongs
     * to the money on its left: "hai tram nghin mot phong" is 200 nghin and 1 phong.
     */
    private static String digits(String run, boolean counted) {
        var words = ExtractionValidator.words(run);
        int unit = counted ? Math.max(words.lastIndexOf("nghin"), words.lastIndexOf("ngan")) : -1;
        if (unit >= 0) {
            String money = unit == 0 ? "" : digits(String.join(" ", words.subList(0, unit)), false) + " ";
            String count = unit == words.size() - 1 ? "" : " " + digits(String.join(" ", words.subList(unit + 1, words.size())), true);
            return money + words.get(unit) + count;
        }
        int from = 0;
        while (from < words.size() - 1 && NEVER_FIRST.contains(words.get(from))) from++;
        String skipped = from == 0 ? "" : String.join(" ", words.subList(0, from)) + " ";
        return skipped + integer(String.join(" ", words.subList(from, words.size())));
    }
    /**
     * Counts in words ("hai phong", "ba nguoi lon"; not "mot", also the unit of a price) as start and end positions, for a sentence that
     * was refused as a whole before its numbers could be read: a run like "nghin hai" or "tu hai" before a unit, or {@code spokenPrice}.
     * The caller checks that each was reported, as it does for a digit. Empty for any other sentence.
     */
    static List<int[]> countsOnceRefused(String text, boolean spokenPrice) {
        var words = new ArrayList<String>(); var starts = new ArrayList<Integer>(); var counts = new ArrayList<int[]>();
        for (int at = 0; at < text.length(); ) {
            int end = at;
            while (end < text.length() && Character.isLetterOrDigit(text.charAt(end))) end++;
            if (end > at) { words.add(text.substring(at, end)); starts.add(at); } else if (text.charAt(at) != ' ') { words.add(""); starts.add(at); }
            at = Math.max(end, at + 1);
        }
        boolean refused = spokenPrice;
        for (int i = 1; i < words.size(); i++) {
            String word = words.get(i), next = i + 1 < words.size() ? words.get(i + 1) : "";
            boolean counted = word.equals("phong") || word.equals("sao") || word.equals("nguoi") && next.equals("lon") || word.equals("tre") && next.equals("em");
            if (!counted && !List.of("trieu", "nghin", "ngan").contains(word)) continue;
            int from = i;
            while (from > 0 && !Character.isDigit(words.get(from - 1).isEmpty() ? ' ' : words.get(from - 1).charAt(0))
                    && (numberToken(words.get(from - 1)) || List.of("nghin", "ngan", "khong").contains(words.get(from - 1)))) from--;
            if (from == i) continue;
            if (read(String.join(" ", words.subList(from, i))).isEmpty()) {
                refused = true;
                for (int k = from; counted && k < i; k++) if (words.get(k).equals("nghin") || words.get(k).equals("ngan")) from = k + 1;
                while (from < i - 1 && (NEVER_FIRST.contains(words.get(from)) || words.get(from).equals("tam"))) from++;
            }
            if (counted && from < i && !(from == i - 1 && words.get(from).equals("mot"))) counts.add(new int[]{starts.get(from), starts.get(i) - 1});
        }
        return refused ? counts : List.of();
    }
    /** The words {@link #digits} left before the number, "" when none. */
    private static String before(String digits) { return digits.substring(0, digits.lastIndexOf(' ') + 1); }
    private static BigDecimal value(String digits) { return new BigDecimal(digits.substring(digits.lastIndexOf(' ') + 1)); }
    /** 1 to 999 in words; empty when the words are not one number. */
    static OptionalInt read(String words) {
        try { int value = integer(words); return value > 0 && value < 1000 ? OptionalInt.of(value) : OptionalInt.empty(); }
        catch (IllegalArgumentException | ArithmeticException unreadable) { return OptionalInt.empty(); }
    }
    static int integer(String value) {
        if (value.matches("[0-9]{1,4}")) return Integer.parseInt(value);
        var parts = value.split(" (?:nghin|ngan) ", -1);
        if (parts.length == 2) {
            var thousands = DIGITS.get(parts[0]);
            if (thousands == null || thousands == 0) throw new IllegalArgumentException("Invalid number words");
            return Math.addExact(Math.multiplyExact(thousands, 1000), hundreds(parts[1]));
        }
        if (parts.length != 1) throw new IllegalArgumentException("Invalid number words");
        return hundreds(value);
    }
    private static int hundreds(String value) {
        var parts = value.split(" tram(?: |$)", -1);
        if (parts.length == 2) {
            var digit = DIGITS.get(parts[0]);
            if (digit == null) throw new IllegalArgumentException("Invalid hundreds");
            String tail = parts[1].replaceFirst("^(?:le|linh) ", "");
            return digit * 100 + (tail.isEmpty() ? 0 : tens(tail));
        }
        if (parts.length != 1) throw new IllegalArgumentException("Invalid hundreds");
        return tens(value);
    }
    private static int tens(String value) {
        if (DIGITS.containsKey(value)) return DIGITS.get(value);
        var words = value.split(" ");
        int base, offset;
        if (words[0].equals("muoi")) { base = 10; offset = 1; }
        else if (words.length >= 2 && DIGITS.getOrDefault(words[0], 0) >= 2 && words[1].equals("muoi")) {
            base = DIGITS.get(words[0]) * 10; offset = 2;
        } else throw new IllegalArgumentException("Invalid tens");
        if (words.length == offset) return base;
        if (words.length != offset + 1) throw new IllegalArgumentException("Invalid tens");
        String unit = words[offset];
        int digit = unit.equals("lam") ? 5 : unit.equals("tu") ? 4 : DIGITS.getOrDefault(unit, -1);
        if (digit < 1) throw new IllegalArgumentException("Invalid unit");
        return base + digit;
    }
    private static String replace(String text, String pattern, java.util.function.Function<Matcher, String> replacement) {
        var matcher = Pattern.compile(pattern).matcher(text); var result = new StringBuilder();
        while (matcher.find()) matcher.appendReplacement(result, Matcher.quoteReplacement(replacement.apply(matcher)));
        matcher.appendTail(result); return result.toString();
    }
    static String normalizeGrammar(String text) {
        text = replace(text, "(?<![a-z0-9])(?:ngay )?(" + NUMBER + ") thang (" + NUMBER + ") nam (" + NUMBER + ")(?![a-z0-9])",
                m -> digits(m.group(1), false) + "/" + integer(m.group(2)) + "/" + integer(m.group(3)));
        text = replace(text, "(?<![0-9])([0-9]{1,2})[–-]([0-9]{1,2})/([0-9]{1,2})/([0-9]{4})(?![0-9])",
                m -> m.group(1) + "/" + m.group(3) + "/" + m.group(4) + " den " + m.group(2) + "/" + m.group(3) + "/" + m.group(4));
        text = replace(text, "(?<![0-9/])([0-9]{1,2}/[0-9]{1,2}) den ([0-9]{1,2}/[0-9]{1,2}/([0-9]{4}))(?![0-9])",
                m -> m.group(1) + "/" + m.group(3) + " den " + m.group(2));
        // "1 trieu 200 ngan", "1 trieu 200k" and "1tr200k" are the same amount as "1 trieu 200 nghin".
        text = replace(text, "(?<![a-z0-9])(" + NUMBER + ")(?: trieu | ?tr ?)(" + NUMBER + ")(?: ?nghin| ?ngan| ?k)(?![a-z0-9])", m -> {
            String millions = digits(m.group(1), false);
            return before(millions) + value(millions).add(BigDecimal.valueOf(integer(m.group(2)), 3)).toPlainString() + " trieu";
        });
        text = replace(text, "(?<![a-z0-9])(" + NUMBER + ") trieu ruoi(?![a-z])", m -> {
            String millions = digits(m.group(1), false);
            return before(millions) + value(millions).add(new BigDecimal("0.5")).toPlainString() + " trieu";
        });
        // Digits right after a decimal separator are not a number of their own: "1,05 trieu" must not become "1,5 trieu". The two
        // replacements above have no such guard on purpose: "1,2 trieu ruoi" must stay malformed, not lose its "ruoi".
        return replace(text, "(?<![a-z0-9])(?<![0-9][.,](?=[0-9]))(" + NUMBER + ") (?=(nguoi lon|tre em|phong|trieu|nghin|ngan|sao)\\b)",
                m -> digits(m.group(1), !List.of("trieu", "nghin", "ngan").contains(m.group(2))) + " ");
    }
}
