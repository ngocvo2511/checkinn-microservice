package com.example.aiagent.nlu;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;

/**
 * Code-owned price arithmetic shared by the regex fast path and the HYBRID validator (same idea as
 * {@link RelativeDateResolver}: a model may say which words carry a price, code computes the bounds).
 *
 * <p>Decision 07/12/2026: "tầm X" and the other approximate words are a range around X, applied directly:
 * {@code minPrice = X × 0.8}, {@code maxPrice = X × 1.2}, each bound rounded to the nearest 10.000 VND
 * (800k → 640.000–960.000). The per-room-night scope rule is unchanged.
 *
 * <p>v3 (08/12/2026): the regex fast path no longer reads "tầm X"; it yields to the model (or asks, in DETERMINISTIC).
 * This class serves the HYBRID validator and the range arithmetic only. The amount must stand right after the
 * approximate word (digits, or number words only), and the unaccented "co"/"chung" are not approximate words.
 *
 * <p>Direction words for an exact bound: "tối đa / không quá / trở xuống" are only an upper bound; "từ / trên / ít nhất /
 * tối thiểu / trở lên" only a lower bound; "từ X đến Y" and "X–Y" are both. v4 (decision 08/12/2026): "dưới X" is an upper
 * bound like "tối đa X" (direction {@link Direction#BELOW} stays distinct for callers that need it); "không dưới" never is.
 */
public final class PriceExpressions {
    public enum Direction { MIN, MAX, RANGE, BELOW, NONE, CONFLICT }
    public record Range(BigDecimal min, BigDecimal max) {
        /** "640.000–960.000đ/đêm" */
        public String display() { return format(min) + "–" + format(max) + "đ/đêm"; }
    }
    /**
     * One approximate price in the raw sentence: the approximate word, the amount text right after it and the amount.
     * {@code phrase} is the normalized (accentless) "word amount" text, as it appears in the normalized sentence.
     */
    public record Approximate(String word, String amountText, BigDecimal amount, String phrase) {
        public Range range() { return PriceExpressions.range(amount); }
        public String normalizedWord() { return VietnameseParser.normalize(word); }
        public String normalizedAmount() { return VietnameseParser.normalize(amountText); }
    }
    private static final BigDecimal LOWER = new BigDecimal("0.8"), UPPER = new BigDecimal("1.2"), STEP = BigDecimal.valueOf(10_000);
    /**
     * Approximate words, matched on the raw lowercase NFC sentence so that accented "có" / "tám" never read as "cỡ" / "tầm";
     * the accentless forms count only when the user typed them without diacritics. Longest alternatives first.
     */
    private static final String APPROXIMATE = "tầm tầm|khoảng chừng|xấp xỉ|tầm|khoảng|cỡ|chừng|quanh"
            + "|tam tam|khoang chung|xap xi|tam|khoang"; // v3: no unaccented "co" (có) or "chung" (chung, chúng)
    private static final String UNIT = "triệu|trieu|tr|nghìn|nghin|ngàn|ngan|k|vnđ|vnd|đồng|dong|đ|d";
    private static final String RAW_WORD = "(?:" + VietnameseNumbers.WORD + "|không|một|bốn|năm|sáu|bảy|bẩy|tám|chín|mười|mươi|trăm|lẻ|lăm|tư)";
    /** "1 triệu 200 ngàn", "1tr200k", "một triệu hai trăm nghìn": both parts are one amount, in digits or in number words only. */
    private static final String MILLIONS_AND_THOUSANDS = "(?:[0-9]{1,3}|" + RAW_WORD + "(?:\\s" + RAW_WORD + "){0,3})\\s?(?:triệu|trieu|tr)\\s?(?:[0-9]{1,3}|"
            + RAW_WORD + "(?:\\s" + RAW_WORD + "){0,6})\\s?(?:nghìn|nghin|ngàn|ngan|k)";
    /** Digits with a unit ("800k", "1,5 triệu", "1.200.000 đồng", "1 triệu 200 nghìn", "1 triệu rưỡi") or number words up to a unit. */
    private static final String AMOUNT = "(?:" + MILLIONS_AND_THOUSANDS + "|[0-9][0-9.,]*\\s?(?:" + UNIT + ")(?:\\s(?:rưỡi|ruoi)|\\s[0-9]{1,3}\\s?(?:nghìn|nghin|ngàn|ngan|k))?"
            + "|(?:\\p{L}+\\s){1,5}(?:triệu|trieu|nghìn|nghin|ngàn|ngan)(?:\\s(?:rưỡi|ruoi))?)";
    /** v3: an amount written in words must be number words only ("hai triệu"), never any word before a unit ("phòng dưới hai triệu"). */
    private static final Pattern NUMBER_WORDS = Pattern.compile("(?:" + VietnameseNumbers.WORD + " )+(?:trieu (?:[0-9]{1,3} ?|(?:" + VietnameseNumbers.WORD + " )+)(?:nghin|ngan|k)|(?:trieu|nghin|ngan)(?: ruoi)?)");
    private static final Pattern APPROXIMATE_PRICE =Pattern.compile("(?<![\\p{L}\\p{N}])(" + APPROXIMATE + ")\\s+(" + AMOUNT + ")(?![\\p{L}\\p{N}])(?!\\s*[0-9])");
    private static final Pattern MONEY = Pattern.compile("(?<![0-9.,])([0-9]{1,12}(?:[.,][0-9]{1,3})*) ?(trieu|tr|nghin|ngan|k|vnd|dong|d)(?![a-z])");
    private static final Pattern MAX_WORD = Pattern.compile("(?<![a-z])(?:toi da|khong qua|khong vuot qua|tro xuong)(?![a-z])");
    private static final Pattern MIN_WORD = Pattern.compile("(?<![a-z])(?:tu|tren|it nhat|toi thieu|tro len)(?![a-z])");
    private static final Pattern RANGE_LINK = Pattern.compile("(?<![a-z])den(?![a-z])|[0-9a-z] ?[-–] ?[0-9]");
    private static final Pattern BELOW_WORD = Pattern.compile("(?<![a-z])duoi(?![a-z])");
    private static final List<String> PREFIXES = List.of("khong vuot qua", "khong qua", "toi da", "toi thieu", "it nhat", "tu", "tren", "duoi");
    private static final Pattern SUFFIX = Pattern.compile("^(?: ?(?:moi dem|/ ?dem|mot dem|1 dem|moi phong moi dem|/phong/dem))? (tro len|tro xuong)(?![a-z])");
    /** Teencode spellings of a price direction rewritten to the words {@link #direction} reads ("ko qua" → "khong qua"). */
    private static final Pattern TEEN_NOT_OVER = Pattern.compile("(?<![a-z0-9])(?:ko|k|hong|hok|khong) qua(?![a-z])");
    private static final Pattern TEEN_MAX = Pattern.compile("(?<![a-z])max(?![a-z])");
    private static final Pattern AMOUNT_AHEAD = Pattern.compile(" ?[0-9]{1,12}(?:[.,][0-9]{1,3})* ?(?:trieu|tr|nghin|ngan|k|vnd|dong|d)(?![a-z])");
    private static final Pattern BOUND_BEFORE = Pattern.compile("(?<![a-z])(toi da|khong qua|khong vuot qua|duoi|tu|toi thieu|it nhat|tren)(?: gia)?$");
    /** "1tr2", "1tr.2", "1tr rưỡi", "1 triệu mấy", "1 triệu, rưỡi", "1tr, 2/đêm": the matched amount is only a part of the stated one. */
    private static final Pattern PART_LEFT = Pattern.compile("[^a-z\\s]?[0-9]| ?(?:ruoi|nua|may|lam)(?![a-z])"
            + "|(?: ?[,;]| va) ?(?:ruoi(?![a-z])|[0-9]+ ?(?:/ ?dem|moi dem|$))");
    private PriceExpressions() {}
    /**
     * v5 (live-eval v4 ADV4-009): every applied minPrice/maxPrice is strictly positive. A zero or negative amount is never
     * applied, on the regex fast path or from a model draft; the budget is asked again with this question.
     */
    public static final String POSITIVE_BUDGET_QUESTION = "Bạn vui lòng cho biết ngân sách tối đa cho một phòng mỗi đêm, ví dụ \"tối đa 900k/đêm\".";

    private static final String TRIP_TOTAL_NOTE = " Hiện chưa lọc theo tổng tiền cả chuyến đi.";
    static final String SCOPE_QUESTION = "Ngân sách này tính cho một phòng mỗi đêm hay tổng chuyến đi?" + TRIP_TOTAL_NOTE;

    static String directionWords(String normalized) {
        return TEEN_MAX.matcher(TEEN_NOT_OVER.matcher(normalized).replaceAll("khong qua")).replaceAll("toi da");
    }
    /** {@link #directionWords} only right before an amount: "khách sạn Max" is a name and "800 k quá đắt" is no upper bound. */
    static String directionWordsBeforeAmount(String normalized) {
        return beforeAmount(TEEN_MAX, "toi da", beforeAmount(TEEN_NOT_OVER, "khong qua", normalized));
    }
    private static String beforeAmount(Pattern word, String replacement, String text) {
        var ahead = AMOUNT_AHEAD.matcher(text);
        return word.matcher(text).replaceAll(found -> ahead.region(found.end(), text.length()).lookingAt() ? replacement : found.group());
    }
    /** True when code can read an amount of money in the sentence. */
    public static boolean statesAmount(String raw) {
        var all = amounts(VietnameseParser.normalize(withoutApproximateWord(raw)));
        return all != null && !all.isEmpty();
    }
    /**
     * The question for a budget that does not say "per night". It suggests a sentence only for one amount whose direction
     * stands right at it; anything less certain gets the general question, so that the suggestion never changes the budget.
     */
    public static String scopeQuestion(String raw) {
        String text;
        try {
            String unnamed = RegexCache.replaceAll(VietnameseParser.normalize(withoutApproximateWord(raw)), VietnameseParser.QUOTED_HOTEL, " ");
            text = directionWordsBeforeAmount(VietnameseNumbers.normalizeGrammar(unnamed));
        }
        catch (IllegalArgumentException | ArithmeticException invalid) { return SCOPE_QUESTION; }
        var all = amounts(text);
        if (all == null || all.isEmpty()) return SCOPE_QUESTION;
        if (all.stream().anyMatch(amount -> amount.signum() <= 0)) return POSITIVE_BUDGET_QUESTION;
        var money = MONEY.matcher(text);
        // A partly read amount ("1 triệu tư") must not come back as a smaller one.
        if (all.size() != 1 || !money.find() || all.getFirst().stripTrailingZeros().scale() > 0 || digitWordAfterAmount(raw)
                || unreadTail(text) || compoundFloorInWords(text) || ExtractionValidator.spokenTenths(raw)) return SCOPE_QUESTION;
        String before = text.substring(0, money.start()).stripTrailing(), after = text.substring(money.end()).strip();
        if (PART_LEFT.matcher(text.substring(money.end())).lookingAt()) return SCOPE_QUESTION;
        var bound = BOUND_BEFORE.matcher(before);
        String prefix = bound.find() && !before.substring(0, bound.start()).stripTrailing().endsWith("khong") ? bound.group(1) : null;
        boolean floorAfter = after.startsWith("tro len"), ceilingAfter = after.startsWith("tro xuong");
        if (negatedBelow(text) || after.startsWith("den ") || after.startsWith("toi ") || after.startsWith("-") || after.startsWith("–")) return SCOPE_QUESTION;
        String word;
        if (prefix == null) word = floorAfter ? "từ" : ceilingAfter ? "tối đa" : null;
        else word = switch (prefix) {
            case "toi da", "khong qua", "khong vuot qua" -> floorAfter ? null : "tối đa";
            case "duoi" -> floorAfter || ceilingAfter ? null : "dưới";
            default -> ceilingAfter ? null : "từ";
        };
        if (word == null) return SCOPE_QUESTION;
        BigDecimal amount = all.getFirst();
        // No thousands separators: the fast path reads at most one separator in an amount.
        String typed = amount.remainder(BigDecimal.valueOf(1_000)).signum() == 0
                ? amount.divide(BigDecimal.valueOf(1_000)).toBigInteger() + "k" : amount.toBigInteger() + " đồng";
        return "Bạn muốn " + word + " " + format(amount.setScale(0)) + "đ cho một phòng mỗi đêm?" + SUGGESTS
                + word + " " + typed + "/đêm." + TRIP_TOTAL_NOTE;
    }
    private static final String SUGGESTS = " Nếu đúng, bạn gửi: ";
    /** The sentence a {@link #scopeQuestion} suggests ("tối đa 800k/đêm"); null for a question that suggests none. */
    static String suggested(String scopeQuestion) {
        int from = scopeQuestion.indexOf(SUGGESTS);
        return from < 0 ? null : scopeQuestion.substring(from + SUGGESTS.length(), scopeQuestion.indexOf('.', from));
    }

    /** X × 0.8 and X × 1.2, each rounded half-up to the nearest 10.000 VND. */
    public static Range range(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) throw new IllegalArgumentException("Invalid approximate price");
        return new Range(round(amount.multiply(LOWER)), round(amount.multiply(UPPER)));
    }
    private static BigDecimal round(BigDecimal value) {
        return value.divide(STEP, 0, RoundingMode.HALF_UP).multiply(STEP);
    }
    /** "1.000.000đ/đêm" */
    public static String perNight(BigDecimal amount) { return format(amount) + "đ/đêm"; }
    static String format(BigDecimal amount) {
        var digits = amount.setScale(0, RoundingMode.UNNECESSARY).toPlainString();
        var out = new StringBuilder();
        for (int i = 0; i < digits.length(); i++) {
            if (i > 0 && (digits.length() - i) % 3 == 0) out.append('.');
            out.append(digits.charAt(i));
        }
        return out.toString();
    }

    /** Every approximate price in the raw sentence whose amount code can parse; unparsable amounts are not returned. */
    public static List<Approximate> approximate(String raw) {
        if (raw == null) return List.of();
        String text = Normalizer.normalize(raw, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        var found = new ArrayList<Approximate>();
        var m = APPROXIMATE_PRICE.matcher(text);
        while (m.find()) {
            String amountText = VietnameseParser.normalize(m.group(2));
            if (!Character.isDigit(amountText.charAt(0)) && !NUMBER_WORDS.matcher(amountText).matches()) continue;
            var amount = money(amountText);
            if (amount == null || amount.signum() <= 0) continue;
            found.add(new Approximate(m.group(1), m.group(2), amount, VietnameseParser.normalize(m.group(1) + " " + m.group(2))));
        }
        return List.copyOf(found);
    }
    /** True when some approximate word stands right before a number in the sentence (parsable or not). */
    public static boolean mentionsApproximate(String raw) {
        if (raw == null) return false;
        String text = Normalizer.normalize(raw, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        return Pattern.compile("(?<![\\p{L}\\p{N}])(?:" + APPROXIMATE + ")\\s+[0-9]").matcher(text).find()
                || !approximate(raw).isEmpty();
    }

    /**
     * v3: an approximate word directly followed by a direction word ("tầm trên 2 triệu", "khoảng dưới 1,5 triệu") is
     * neither a range nor a plain bound; the validator refuses the price. Word read on the raw sentence, as above.
     */
    public static boolean hedgedDirection(String raw) {
        if (raw == null) return false;
        var m = HEDGE.matcher(Normalizer.normalize(raw, Normalizer.Form.NFC).toLowerCase(Locale.ROOT));
        while (m.find()) {
            String next = VietnameseParser.normalize(m.group(1));
            if (MAX_WORD.matcher(next).lookingAt() || MIN_WORD.matcher(next).lookingAt() || BELOW_WORD.matcher(next).lookingAt()) return true;
        }
        return false;
    }
    private static final Pattern HEDGE = Pattern.compile("(?<![\\p{L}\\p{N}])(?:" + APPROXIMATE + ")\\s+(\\p{L}+(?:\\s\\p{L}+){0,2})");

    /**
     * "tu mot trieu hai tram nghin": a floor whose millions are written in words and that has thousands. The fast path asks it and
     * leaves it to the model; the validator reads it like the same amount in digits.
     */
    static boolean compoundFloorInWords(String normalized) {
        var words = ExtractionValidator.words(normalized);
        for (int i = words.indexOf("trieu"); i >= 0 && i < words.size(); i++) {
            if (!words.get(i).equals("trieu")) continue;
            int from = i, to = i + 1;
            while (from > 0 && VietnameseNumbers.numberToken(words.get(from - 1)) && !words.get(from - 1).equals("tu")) from--;
            while (to < words.size() && VietnameseNumbers.numberToken(words.get(to))) to++;
            if (from > 0 && from < i && words.get(from - 1).equals("tu") && !Character.isDigit(words.get(from).charAt(0))
                    && to > i + 1 && to < words.size() && List.of("nghin", "ngan", "k").contains(words.get(to))) return true;
        }
        return false;
    }
    /**
     * The normalized text for the number grammar only, never for a span or a word check: "tầm" and "tám" are both "tam" without
     * accents, so "tầm hai triệu" was the unreadable number "tam hai". Told apart while the accents are there; "gan" has the same
     * length, so a position in this text is the same one in the plain normalized text.
     */
    static String withoutApproximateWord(String raw) {
        var out = new StringBuilder(Normalizer.normalize(raw, Normalizer.Form.NFC).toLowerCase(Locale.ROOT));
        for (int at = out.indexOf("tầm"); at >= 0; at = out.indexOf("tầm", at + 3))
            if ((at == 0 || !Character.isLetterOrDigit(out.charAt(at - 1))) && (at + 3 == out.length() || !Character.isLetterOrDigit(out.charAt(at + 3)))) out.replace(at, at + 3, "gần");
        return out.toString();
    }

    /** The text is typed with Vietnamese accents somewhere. */
    static boolean accented(String raw) {
        return Normalizer.normalize(raw, Normalizer.Form.NFD).chars().anyMatch(c -> c == 'đ' || c == 'Đ' || Character.getType(c) == Character.NON_SPACING_MARK);
    }
    /** Where the run of number words right before {@code end} starts; "từ" and "tầm" are told from "tư" and "tám" by their accents. */
    static int numberBefore(String nfc, int end) {
        int from = end;
        while (true) {
            int stop = from;
            while (stop > 0 && Character.isWhitespace(nfc.charAt(stop - 1))) stop--;
            int start = stop;
            while (start > 0 && Character.isLetterOrDigit(nfc.charAt(start - 1))) start--;
            String word = nfc.substring(start, stop).toLowerCase(Locale.ROOT);
            // the first word of a number is never "tu"
            if (word.equals("từ") || word.equals("tầm") || !VietnameseNumbers.numberToken(VietnameseParser.normalize(word))) break;
            from = start;
        }
        while (from < end && nfc.regionMatches(true, from, "tu ", 0, 3)) from += 3;
        return from;
    }
    /**
     * "tư" right after an amount of the raw text ("1 triệu tư", "800 nghìn tư"), four and not "từ"; or "mốt", not the "một" of
     * "một/đêm". Typed without accents, "tu" counts
     * as four unless a date or another amount follows ("1 trieu tu 5/12/2026", "2 trieu tu 1 trieu").
     */
    static boolean digitWordAfterAmount(String raw) {
        String text = Normalizer.normalize(raw, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        String last = "", beforeLast = "";
        for (int at = 0; at < text.length(); ) {
            if (!Character.isLetterOrDigit(text.charAt(at))) { at++; continue; }
            int end = at;
            while (end < text.length() && Character.isLetterOrDigit(text.charAt(end))) end++;
            String word = text.substring(at, end);
            if ((word.equals("tư") || word.equals("mốt") || word.equals("tu") && !startsDateOrAmount(text.substring(end))) && amountUnit(beforeLast, last)) return true;
            beforeLast = last; last = VietnameseParser.normalize(word); at = end;
        }
        return false;
    }
    /** "trieu", "800k", "1tr5", or đồng after digits (Lâm Đồng is a place). */
    private static boolean amountUnit(String before, String word) {
        int digits = 0;
        while (digits < word.length() && Character.isDigit(word.charAt(digits))) digits++;
        String unit = word.substring(digits);
        boolean amount = digits > 0 || !before.isEmpty() && Character.isDigit(before.charAt(before.length() - 1));
        return SCALED_UNITS.contains(unit) || amount && (unit.equals("dong") || unit.equals("vnd") || unit.equals("d")) || digits > 0 && unit.startsWith("tr");
    }
    private static boolean startsDateOrAmount(String rest) {
        String text = VietnameseParser.normalize(rest);
        int digits = 0;
        while (digits < text.length() && Character.isDigit(text.charAt(digits))) digits++;
        return digits > 0 && digits < text.length() && "/-–".indexOf(text.charAt(digits)) >= 0 || text.startsWith("ngay ") || startsWithAmount(text);
    }

    /** Exactly one amount in a normalized span, parsed by code; null when none, several or malformed. */
    public static BigDecimal money(String normalizedSpan) {
        var all = amounts(normalizedSpan);
        return all == null || all.size() != 1 ? null : all.getFirst();
    }
    /**
     * The VND amount of digits with at most one separator before trieu/tr or nghin/ngan/k (regex fast path and validator). With
     * nghin/ngan/k, one to three digits not starting with 0 and then exactly three digits are a thousands group: "1.500 nghin" is
     * 1.500.000. Any other separator is a decimal one ("1,5 nghin", "0,500 nghin"), always so for trieu: "1.500 trieu" is 1.500.000.
     */
    static BigDecimal scaled(String digits, String unit) {
        if (unit.equals("trieu") || unit.equals("tr")) return new BigDecimal(digits.replace(',', '.')).multiply(BigDecimal.valueOf(1_000_000));
        int separator = Math.max(digits.indexOf('.'), digits.indexOf(','));
        boolean thousands = separator >= 1 && separator <= 3 && digits.charAt(0) != '0' && digits.length() - separator - 1 == 3;
        String number = thousands ? digits.substring(0, separator) + digits.substring(separator + 1) : digits.replace(',', '.');
        return new BigDecimal(number).multiply(BigDecimal.valueOf(1_000));
    }
    private static final Set<String> SCALED_UNITS = Set.of("trieu", "tr", "nghin", "ngan", "k"), AMOUNT_UNITS = Set.of("trieu", "tr", "nghin", "ngan", "k", "vnd", "dong", "d");
    /** The normalized text starts with an amount and its unit ("2 trieu 5", "hai trieu"), not with a day ("8/12/2026"). */
    static boolean startsWithAmount(String normalized) {
        // Up to its unit only: in "2 trieu hai mot phong" the words after it are no number and must not hide the amount.
        int end = 0;
        while (end < normalized.length()) {
            while (end < normalized.length() && !Character.isLetter(normalized.charAt(end))) end++;
            int start = end;
            while (end < normalized.length() && Character.isLetter(normalized.charAt(end))) end++;
            if (AMOUNT_UNITS.contains(normalized.substring(start, end))) break;
        }
        try { return MONEY.matcher(VietnameseNumbers.normalizeGrammar(normalized.substring(0, end))).lookingAt(); }
        catch (IllegalArgumentException | ArithmeticException invalid) { return false; }
    }
    /** What may follow the last word of a price; no counted noun is here ("nguoi", "sao", "dem" alone), so "1 trieu 2 nguoi lon" never ends after 2. */
    private static final List<String> AFTER_PRICE = List.of("moi", "mot dem", "mot phong", "1 dem", "1 phong", "tro len", "tro xuong", "o", "tai", "khong", "nua", "thoi");
    /**
     * True when a number standing right before {@code rest} (raw or normalized) can only close a price: the end of the text,
     * punctuation, the per-night scope, or "den/toi/-" and another amount. Anything else, a counted noun or a date, is false.
     */
    static boolean endsPrice(String rest) {
        String text = VietnameseParser.normalize(rest);
        if (text.isEmpty()) return true;
        char first = text.charAt(0);
        String next = text.substring(1).strip();
        if (first == '/') return next.startsWith("dem") || next.startsWith("phong") || next.startsWith("moi");
        if (first == '-' || first == '–') return startsWithAmount(next);
        if (!Character.isLetterOrDigit(first)) return ",.;:!?)]\"”’'…(".indexOf(first) >= 0 && (text.length() == 1 || !Character.isDigit(text.charAt(1)));
        if (text.startsWith("den ") || text.startsWith("toi ")) return startsWithAmount(text.substring(4));
        if (text.startsWith("cho ")) return Character.isDigit(text.charAt(4)) || text.startsWith("mot ", 4) || text.startsWith("moi ", 4); // "cho" is also "chỗ"
        return oneNight(text) || AFTER_PRICE.stream().anyMatch(word -> text.startsWith(word) && (text.length() == word.length() || !Character.isLetterOrDigit(text.charAt(word.length()))));
    }
    /**
     * {@link #endsPrice}, and the "moi" after the price is "mỗi" ("1 triệu 5 mỗi đêm"), not "mới" ("1 triệu, năm mới này"). Without
     * accents it must be "moi dem", "moi phong" or "moi ngay". Used where a digit after the millions is read; the checks that only ask
     * (the fast path, {@link #unreadTail}) keep the wider rule, so such a sentence is never read as the millions alone.
     */
    static boolean endsTenth(String rest) {
        // "1 triệu năm đổ lại", not "năm đó lại": only here, the fast path does not read "đổ lại".
        String typed = Normalizer.normalize(rest, Normalizer.Form.NFC).toLowerCase(Locale.ROOT).strip();
        for (String word : NluVocabulary.REVIEWED.ceilingAfter()) if (startsWithWord(typed, word) || startsWithWord(typed, VietnameseParser.normalize(word))) return true;
        if (!endsPrice(rest)) return false;
        String text = Normalizer.normalize(rest, Normalizer.Form.NFC).toLowerCase(Locale.ROOT).stripLeading();
        if (text.startsWith("/")) text = text.substring(1);
        var words = new StringTokenizer(text, " \t\n,.;:!?/");
        String word = words.hasMoreTokens() ? words.nextToken() : "";
        if (VietnameseParser.normalize(word).equals("cho") && words.hasMoreTokens()) word = words.nextToken();
        if (word.equals("mỗi") || !VietnameseParser.normalize(word).equals("moi")) return true;
        return !word.equals("mới") && words.hasMoreTokens() && List.of("dem", "phong", "ngay").contains(VietnameseParser.normalize(words.nextToken()));
    }
    /** Words that start no counted noun: a number word before one of them is left over from the price ("mot trieu nam nha/dem"). */
    private static final Set<String> NO_NOUN = Set.of("nha", "nhe", "nhi", "a", "ha", "ruoi", "do", "co", "gan", "va", "voi", "hoac", "view");
    private static boolean stopsNumber(String rest) {
        var words = ExtractionValidator.words(rest);
        return rest.startsWith(" ") && !words.isEmpty() && NO_NOUN.contains(words.getFirst());
    }
    /** "mot/dem", "mot /dem": the "mot" is one night, not a digit of the price. */
    private static boolean oneNight(String text) { return text.startsWith("mot") && text.substring(3).stripLeading().startsWith("/"); }
    /**
     * A number left right after an amount of the normalized sentence, up to the end of the price: "1 trieu 50/dem", "mot trieu
     * nam/dem". It belongs to the price but is not read, so the amount before it is only a part. "tu 1 trieu 5 den 8/12/2026" counts
     * too: the 5 may be the price or the first day.
     */
    static boolean unreadTail(String normalizedSentence) {
        String text;
        try { text = VietnameseNumbers.normalizeGrammar(normalizedSentence); } catch (IllegalArgumentException | ArithmeticException invalid) { return true; }
        var amount = MONEY.matcher(text);
        while (amount.find()) {
            boolean floor = (" " + text.substring(0, amount.start())).endsWith(" tu ");
            for (int at = amount.end(), words = 0; at < text.length() && text.charAt(at) == ' '; words++) {
                int end = at + 1;
                while (end < text.length() && Character.isLetterOrDigit(text.charAt(end))) end++;
                String rest = text.substring(end);
                if (!VietnameseNumbers.numberToken(text.substring(at + 1, end)) || oneNight(text.substring(at + 1))) break;
                if (endsPrice(rest) || stopsNumber(rest) || floor && words == 0 && (rest.startsWith(" den ") || rest.startsWith(" toi "))) return true;
                at = end;
            }
        }
        return false;
    }
    /** Marks the digits an amount of the normalized text uses. */
    static void markAmounts(String normalized, boolean[] read) {
        var amount = MONEY.matcher(normalized);
        while (amount.find()) Arrays.fill(read, amount.start(), amount.end(), true);
    }
    /** Every amount in a normalized span in order; null when one of them is malformed. */
    public static List<BigDecimal> amounts(String normalizedSpan) {
        String grammar;
        try { grammar = VietnameseNumbers.normalizeGrammar(normalizedSpan); }
        catch (IllegalArgumentException | ArithmeticException invalid) { return null; }
        var m = MONEY.matcher(grammar);
        var result = new ArrayList<BigDecimal>();
        while (m.find()) {
            String digits = m.group(1), unit = m.group(2);
            BigDecimal amount;
            if (unit.equals("vnd") || unit.equals("dong") || unit.equals("d")) {
                // Thousands separators only (2.000.000 / 2,000,000); never a decimal VND amount.
                if (!digits.matches("[0-9]{1,12}|[0-9]{1,3}(?:[.,][0-9]{3})+")) return null;
                amount = new BigDecimal(digits.replaceAll("[.,]", ""));
            } else {
                if (!digits.matches("[0-9]{1,9}(?:[.,][0-9]{1,3})?")) return null;
                amount = scaled(digits, unit);
            }
            result.add(amount);
        }
        return result;
    }

    /**
     * The price phrase of a span inside the normalized sentence: the span itself, plus a direction word that stands right
     * before it ("giá không quá | 1,5 triệu") or a "trở lên / trở xuống" right after it (optionally after "mỗi đêm").
     */
    public static String phrase(String normalizedSpan, String normalizedSentence) {
        String result = normalizedSpan;
        int at = normalizedSentence.indexOf(normalizedSpan);
        if (at < 0) return result;
        String before = normalizedSentence.substring(0, at).stripTrailing();
        for (String prefix : PREFIXES) {
            if ((before.equals(prefix) || before.endsWith(" " + prefix)) && !startsWithWord(normalizedSpan, prefix)) { result = prefix + " " + result; break; }
        }
        var after = SUFFIX.matcher(normalizedSentence.substring(at + normalizedSpan.length()));
        if (after.find() && !normalizedSpan.contains(after.group(1))) result = result + " " + after.group(1);
        return result;
    }
    private static boolean startsWithWord(String text, String word) { return text.equals(word) || text.startsWith(word + " "); }

    /** v4: "không dưới" (a negated upper bound) anywhere in the normalized sentence; such a "dưới" is never maxPrice. */
    public static boolean negatedBelow(String normalizedSentence) {
        return Pattern.compile("(?<![a-z])khong duoi(?![a-z])").matcher(normalizedSentence).find();
    }

    /** Direction of an exact (non-approximate) price phrase. */
    public static Direction direction(String phrase) {
        if (BELOW_WORD.matcher(phrase).find()) return Direction.BELOW;
        var all = amounts(phrase);
        boolean link = RANGE_LINK.matcher(phrase).find();
        if (link) return all != null && all.size() == 2 ? Direction.RANGE : Direction.CONFLICT;
        boolean max = MAX_WORD.matcher(phrase).find(), min = MIN_WORD.matcher(phrase).find();
        if (max && min) return Direction.CONFLICT;
        return max ? Direction.MAX : min ? Direction.MIN : Direction.NONE;
    }
}
