package com.example.aiagent.nlu;

import java.text.Normalizer;
import java.util.*;

/**
 * The whole numbers of one sentence, in digits or in words, at their positions in the normalized text. Contract v4 checks that a number
 * read back from a model span is one of them: not left out, not a part of a longer number, not one of two alternatives. The accents of
 * the raw sentence tell "năm" from "nam" (south), "sáu" from "sau" (after) and "tư" from "từ". Reads literals only, no regular expression.
 */
final class SentenceNumbers {
    /** @param gap the raw text between the word before and this one */
    private record Word(String text, String raw, String gap, int start, int end) {}
    /** Words {@code first} to {@code last}. {@code unsure}: one word typed without accents that may be no number ("mien nam phong dep"). */
    private record Number(int first, int last, boolean unsure) {}
    /** Words {@code first} to {@code last}, units and "rưỡi" included. {@code unit}: of its first number. {@code inWords}: a part of it is no digit. */
    private record Amount(int first, int last, String unit, boolean inWords) {}
    private static final Set<String> ACCENTED = Set.of("một", "mốt", "bốn", "năm", "sáu", "bảy", "bẩy", "tám", "chín", "mười", "mươi", "trăm", "lẻ", "lăm", "tư");
    /** Words that are often something else without their accents: nam, sau, bay, tầm, từ, làm, lễ. */
    private static final Set<String> AMBIGUOUS = Set.of("nam", "sau", "bay", "tam", "tu", "lam", "le");
    private static final Map<String, Integer> MONEY_UNITS = Map.of("trieu", 3, "tr", 3, "nghin", 2, "ngan", 2, "k", 2, "dong", 1, "vnd", 1, "d", 1);
    /** The units of an amount that {@link #amountOutside} checks. */
    private static final Set<String> MILLIONS_OR_THOUSANDS = Set.of("trieu", "nghin", "ngan");
    /** A number right after one of these names a day or a place ("ngày 5, hai phòng", "quận hai, ba phòng"). */
    private static final Set<String> NAMED_BY_NUMBER = Set.of("ngay", "mung", "thu", "thang", "quan", "phuong", "duong", "khu", "tang", "lau", "so");
    /** Words of the longest number read here, "chín trăm chín mươi chín". */
    private static final int LONGEST = 5;

    private final String text;
    private final boolean accented;
    /** Every word has its raw form; without it a word cannot be told by its accents. */
    private final boolean aligned;
    private final List<Word> words;
    private final List<Number> numbers = new ArrayList<>();

    private SentenceNumbers(String text, boolean accented, boolean aligned, List<Word> words) { this.text = text; this.accented = accented; this.aligned = aligned; this.words = words; }
    /** @param normalized {@link ExtractionValidator#normalize} of {@code raw}: the same words, without accents and some punctuation */
    static SentenceNumbers of(String raw, String normalized) {
        var words = split(normalized); var typed = split(Normalizer.normalize(raw, Normalizer.Form.NFC).toLowerCase(Locale.ROOT));
        boolean aligned = words.size() == typed.size();
        if (aligned) for (int i = 0; i < words.size(); i++) {
            var word = words.get(i);
            words.set(i, new Word(word.text(), typed.get(i).text(), typed.get(i).gap(), word.start(), word.end()));
        }
        var out = new SentenceNumbers(normalized, aligned && PriceExpressions.accented(raw), aligned, words);
        for (int end = words.size() - 1; end >= 0; end--) if (out.numberWord(end)) {
            int from = end;
            while (from > 0 && out.joined(from) && out.numberWord(from - 1)) from--;
            for (int last = end; last >= from; last--) for (int first = Math.max(from, last - LONGEST + 1); first <= last; first++) if (out.readable(first, last)) {
                out.numbers.addFirst(new Number(first, last, out.unsure(first, last)));
                last = first;
                break;
            }
            end = from;
        }
        return out;
    }
    /** Runs of letters and runs of digits: "1tr200k" is four words. */
    private static List<Word> split(String text) {
        var out = new ArrayList<Word>();
        for (int at = 0, before = 0; at < text.length(); ) {
            char c = text.charAt(at); int end = at + 1;
            if (!Character.isLetterOrDigit(c)) { at++; continue; }
            while (end < text.length() && (Character.isDigit(c) ? Character.isDigit(text.charAt(end)) : Character.isLetter(text.charAt(end)))) end++;
            out.add(new Word(text.substring(at, end), text.substring(at, end), text.substring(before, at), at, end));
            before = at = end;
        }
        return out;
    }
    private boolean joined(int word) { return words.get(word).gap().isBlank(); }
    private String textAt(int word) { return word >= 0 && word < words.size() ? words.get(word).text() : ""; }
    /** The word joined to the end of {@code number}, "" when punctuation or the end of the text follows. */
    private String after(Number number) { return number.last() + 1 < words.size() && joined(number.last() + 1) ? textAt(number.last() + 1) : ""; }
    private boolean digits(int word) { return Character.isDigit(words.get(word).text().charAt(0)); }
    private boolean numberWord(int word) {
        var w = words.get(word);
        if (!VietnameseNumbers.numberToken(w.text())) return false;
        return w.raw().equals(w.text()) ? !accented || !AMBIGUOUS.contains(w.text()) : ACCENTED.contains(w.raw());
    }
    private boolean readable(int first, int last) {
        if (first == last) return digits(first) || !words.get(first).raw().equals("mốt") && VietnameseNumbers.read(textAt(first)).isPresent(); // "ngày mốt"
        var run = new StringJoiner(" ");
        for (int i = first; i <= last; i++) run.add(textAt(i));
        return VietnameseNumbers.read(run.toString()).isPresent();
    }
    /**
     * "sau phong" after another word may be "sau phòng" ("tuan sau phong dep"). It is a number at the start of a clause, after a number or a
     * money unit, after "va" or "cho", and (see {@link #countOutside}) after a reported span: "o hue nam phong".
     */
    private boolean unsure(int first, int last) {
        if (accented || first != last || first == 0 || !AMBIGUOUS.contains(textAt(first)) || !joined(first)) return false;
        String before = textAt(first - 1);
        return !Character.isDigit(before.charAt(0)) && !VietnameseNumbers.numberToken(before) && !MONEY_UNITS.containsKey(before) && !before.equals("va") && !before.equals("cho");
    }
    private int start(Number number) { return words.get(number.first()).start(); }
    private int end(Number number) { return words.get(number.last()).end(); }

    /**
     * A number in words right before "phòng", "người lớn", "trẻ em" or "sao" with a character outside every reported span. "một phòng" is not
     * checked: it is also the unit of a price, and only says "a place to stay".
     */
    boolean countOutside(boolean[] reported) {
        for (var number : numbers) {
            if (digits(number.first())) continue; // digits have their own check
            String word = number.first() == number.last() ? textAt(number.first()) : "";
            if (!countedNoun(number.last() + 1) || word.equals("mot") && after(number).equals("phong")) continue;
            boolean sure = !number.unsure() || reported[words.get(number.first() - 1).end() - 1] || word.equals("nam") && after(number).equals("sao"); // "nam sao" is five stars
            if (!sure) continue;
            for (int i = start(number); i < end(number); i++) if (!reported[i]) return true;
        }
        return loneFourOutside(reported, "tư");
    }
    /**
     * "tư phòng" (four), typed as {@code typed}. Alone it is no number to {@link VietnameseNumbers#read}, because it is mostly "từ".
     * Only a span that holds the word before it as well reads it as something else ("riêng tư", "thứ tư").
     */
    private boolean loneFourOutside(boolean[] reported, String typed) {
        for (int i = 0; i < words.size(); i++) {
            if (!words.get(i).raw().equals(typed) || !countedNoun(i + 1)) continue;
            int start = words.get(i).start();
            if (i == 0 || !joined(i) || !reported[start] || !reported[start - 1]) return true;
        }
        return false;
    }

    /**
     * "không trẻ em", "không phòng" outside every reported span: zero of them, or a question word; "tu phong" typed without its accent:
     * four, or "từ". Not told apart, so criteria ask.
     */
    boolean noneOutside(boolean[] reported) {
        for (int i = 0; i < words.size(); i++) if (textAt(i).equals("khong") && countedNoun(i + 1) && !reported[words.get(i).start()]) return true;
        return loneFourOutside(reported, "tu");
    }
    /** "phòng", "người lớn", "trẻ em" or "sao" at this word, joined to the word before. */
    private boolean countedNoun(int at) {
        if (at >= words.size() || !joined(at)) return false;
        return switch (textAt(at)) {
            case "phong", "sao" -> true;
            case "nguoi" -> textAt(at + 1).equals("lon");
            case "tre" -> textAt(at + 1).equals("em");
            default -> false;
        };
    }

    /**
     * An amount in words with "triệu", "nghìn" or "ngàn" and a character outside every reported span: "hai triệu" of "từ một triệu đến hai
     * triệu". Its tail belongs to it: "một triệu hai trăm nghìn", "1 triệu rưỡi", and "một triệu tư" where the price ends after it.
     */
    boolean amountOutside(boolean[] reported) {
        for (var amount : amounts()) {
            if (!MILLIONS_OR_THOUSANDS.contains(amount.unit())) continue;
            boolean tenth = textAt(amount.last()).equals("trieu") && tenth(amount.last() + 1);
            if (!amount.inWords() && !tenth) continue; // digits have their own check
            for (int i = words.get(amount.first()).start(); i < words.get(amount.last() + (tenth ? 1 : 0)).end(); i++) if (!reported[i]) return true;
        }
        return false;
    }
    /** One digit word after the millions ("một triệu tư"), by the rule the price checks read it with. */
    private boolean tenth(int word) {
        if (word >= words.size() || !joined(word) || digits(word) || !numberWord(word) || !textAt(word).equals("tu") && !readable(word, word)
                || Set.of("mot", "muoi").contains(textAt(word))) return false;
        var rest = new StringBuilder();
        for (int i = word + 1; i < words.size(); i++) rest.append(words.get(i).gap()).append(words.get(i).raw());
        return PriceExpressions.endsTenth(rest.toString());
    }
    /** Numbers with a money unit; a smaller one right after belongs to the same amount ("hai triệu năm trăm nghìn"), "rưỡi" too. */
    private List<Amount> amounts() {
        var out = new ArrayList<Amount>();
        for (int i = 0; i < numbers.size(); i++) {
            var number = numbers.get(i); String first = after(number);
            Integer unit = MONEY_UNITS.get(first);
            if (unit == null) continue;
            boolean inWords = !digits(number.first()); int last = number.last() + 1;
            for (; i + 1 < numbers.size() && numbers.get(i + 1).first() == last + 1 && joined(last + 1); i++) {
                Integer smaller = MONEY_UNITS.get(after(numbers.get(i + 1)));
                if (smaller == null || smaller >= unit) break;
                unit = smaller; last = numbers.get(i + 1).last() + 1; inWords |= !digits(numbers.get(i + 1).first());
            }
            if (textAt(last + 1).equals("ruoi") && joined(last + 1)) { last++; inWords = true; }
            out.add(new Amount(number.first(), last, first, inWords));
        }
        return out;
    }

    /**
     * The only amount of a price span is a maximum by a word that stands right at it in the sentence: "cao nhất 1 triệu", "xuống còn 1
     * triệu", "1 triệu đổ lại", "1 triệu một đêm đổ lại". Punctuation between them breaks it ("đánh giá cao nhất, 1 triệu một đêm"), a
     * rating or a floor of the building before "cao nhất" too, and so does a minimum word that belongs to no other reported span.
     * @param others spans the draft reports as something else ("từ 10/3 đến 12/3", "3 sao trở lên")
     */
    boolean ceiling(String priceSpan, List<String> others) {
        var places = places(priceSpan);
        if (!aligned || places.size() != 1) return false;
        var inside = amounts().stream().filter(amount -> places.getFirst()[0] < words.get(amount.last()).end() && places.getFirst()[1] > words.get(amount.first()).start()).toList();
        if (inside.size() != 1 || floorWord(others)) return false;
        int first = inside.getFirst().first(), next = inside.getFirst().last() + 1;
        while (first > 1 && digits(first) && digits(first - 1) && Set.of(",", ".").contains(words.get(first).gap())) first--; // "1,4 triệu", "1.200.000 đồng"
        for (String word : NluVocabulary.REVIEWED.ceilingBefore()) {
            int at = first - length(word);
            if (at >= 0 && joined(first) && phraseAt(at, word)) return at == 0 || !joined(at) || NluVocabulary.REVIEWED.ceilingBlockers().stream()
                    .noneMatch(blocker -> at >= length(blocker) && normalizedAt(at - length(blocker), blocker));
        }
        if (textAt(next + 1).equals("dem") && joined(next + 1) && joined(next) && Set.of("mot", "moi", "1").contains(textAt(next))) next += 2;
        else if (textAt(next).equals("dem") && words.get(next).gap().strip().equals("/")) next++;
        int after = next;
        return after < words.size() && joined(after) && NluVocabulary.REVIEWED.ceilingAfter().stream().anyMatch(word -> phraseAt(after, word));
    }
    private boolean floorWord(List<String> others) {
        var reported = others.stream().flatMap(other -> places(other).stream()).toList();
        for (String word : NluVocabulary.REVIEWED.floorWords()) for (int i = 0; i + length(word) <= words.size(); i++) {
            if (!phraseAt(i, word)) continue;
            int start = words.get(i).start(), end = words.get(i + length(word) - 1).end();
            boolean suffix = word.equals("trở lên");
            if (reported.stream().noneMatch(place -> place[0] <= start && place[1] >= end
                    || (suffix ? place[1] < start && text.substring(place[1], start).isBlank() : place[0] > end && text.substring(end, place[0]).isBlank()))) return true;
        }
        return false;
    }
    /** A number of the span, a count or not, has a character outside every reported span. "Ba" of "ba mẹ" (parents) is no number. */
    boolean numberLeftIn(String span, boolean[] reported) {
        for (int[] place : places(span)) for (var number : numbers) {
            if (place[0] >= end(number) || place[1] <= start(number)) continue;
            if (NluVocabulary.REVIEWED.guestCompanions().stream().anyMatch(word -> phraseAt(number.first(), word))) continue;
            for (int i = start(number); i < end(number); i++) if (!reported[i]) return true;
        }
        return false;
    }
    /** The space-separated words of a phrase. */
    static List<String> phraseWords(String phrase) {
        var words = new ArrayList<String>();
        for (var all = new StringTokenizer(phrase); all.hasMoreTokens(); ) words.add(all.nextToken());
        return words;
    }
    private static int length(String phrase) { return phraseWords(phrase).size(); }
    /** The words of a phrase of the vocabulary from this one, joined, each typed with its accents or with none. */
    private boolean phraseAt(int at, String phrase) {
        if (!normalizedAt(at, VietnameseParser.normalize(phrase))) return false;
        var typed = phraseWords(phrase);
        for (int i = 0; i < typed.size(); i++) if (!words.get(at + i).raw().equals(typed.get(i)) && !words.get(at + i).raw().equals(textAt(at + i))) return false;
        return true;
    }
    private boolean normalizedAt(int at, String phrase) {
        var wanted = phraseWords(phrase);
        for (int i = 0; i < wanted.size(); i++) if (!textAt(at + i).equals(wanted.get(i)) || i > 0 && !joined(at + i)) return false;
        return true;
    }

    /** The places of a normalized span in the text, at whole words only. */
    private List<int[]> places(String span) {
        var out = new ArrayList<int[]>();
        if (!span.isEmpty()) for (int at = text.indexOf(span); at >= 0; at = text.indexOf(span, at + 1)) {
            int end = at + span.length();
            if ((at == 0 || !Character.isLetterOrDigit(text.charAt(at - 1)) || !Character.isLetterOrDigit(span.charAt(0)))
                    && (end == text.length() || !Character.isLetterOrDigit(text.charAt(end)) || !Character.isLetterOrDigit(text.charAt(end - 1)))) out.add(new int[]{at, end});
        }
        return out;
    }
    private static boolean cut(int[] place, int start, int end) { return place[0] < end && place[1] > start && (place[0] > start || place[1] < end); }
    /** The span ends or starts inside an amount: "một triệu" of "một triệu hai trăm nghìn" or of "một triệu rưỡi", "hai triệu" of "mười hai triệu". */
    boolean cutsAmount(String span) {
        var places = places(span);
        return amounts().stream().anyMatch(amount -> places.stream().anyMatch(place -> cut(place, words.get(amount.first()).start(), words.get(amount.last()).end())));
    }
    /** A count span that starts inside a number wherever it stands ("hai phòng" of "mười hai phòng"), or is a bare part of one. */
    boolean cutsCount(String span) {
        var places = places(span);
        return !places.isEmpty() && places.stream().allMatch(place -> numbers.stream().anyMatch(number -> cut(place, start(number), end(number))
                && (place[0] > start(number) || place[0] == start(number) && place[1] < end(number))));
    }

    /** A number stands right before the span, nothing between: "ba trăm" of "hai ba trăm" (two or three hundred). */
    boolean afterNumber(String span) {
        return places(span).stream().anyMatch(place -> numbers.stream().anyMatch(number -> !number.unsure() && end(number) < place[0]
                && number.last() + 1 < words.size() && words.get(number.last() + 1).start() == place[0] && joined(number.last() + 1)));
    }

    /**
     * A number of the span is the second of two alternatives: another number stands right before it, with only a comma, "hoặc" or "hay"
     * between, and no unit or noun of its own ("hai, ba phòng", "2,5 phòng"). "2 triệu, ba phòng" and "ngày 5, ba phòng" are none.
     * @param money the span is a price, where "1,5 triệu" is a decimal
     * @param others spans the draft reports as something else; a number inside one is not an alternative
     */
    boolean oneOfTwo(String span, boolean money, List<String> others) {
        for (int i = 1; i < numbers.size(); i++) {
            Number before = numbers.get(i - 1), number = numbers.get(i);
            if (before.unsure() && !textAt(number.first() - 1).equals("hoac") || !alternative(before.last() + 1, number.first(), money)) continue;
            if (places(span).stream().noneMatch(place -> place[0] < end(number) && place[1] > start(number))) continue;
            String gap = words.get(before.first()).gap(), named = textAt(before.first() - 1);
            if (gap.contains("/") || gap.isBlank() && (NAMED_BY_NUMBER.contains(named) || MONEY_UNITS.containsKey(named))) continue;
            if (others.stream().noneMatch(other -> other.length() > end(before) - start(before)
                    && places(other).stream().anyMatch(place -> place[0] <= start(before) && place[1] >= end(before)))) return true;
        }
        return false;
    }
    /** Only a comma, "hoặc" or "hay" stands between two numbers; {@code next} is the first word after the first of them. */
    private boolean alternative(int next, int second, boolean money) {
        String gap = words.get(next).gap();
        if (next == second) {
            boolean decimal = digits(next) && digits(next - 1) && gap.length() == 1;
            return gap.strip().equals(",") && !(money && decimal) || decimal && gap.equals(".") && !money;
        }
        return next + 1 == second && Set.of("hoặc", "hoac", "hay").contains(words.get(next).raw()) && joined(second) && (gap.isBlank() || gap.strip().equals(","));
    }
}
