package com.example.aiagent.nlu;

import com.example.aiagent.orchestration.SearchCriteriaState;
import java.util.*;
import java.util.function.Function;

/**
 * A sentence whose only unclear part is a price that does not say "per night". What else it states is kept, the price is asked, and a
 * short answer to that question ("mỗi đêm") is read together with the price it is about. The price itself is never assumed to be
 * per night: it is used only after the guest says so.
 */
public final class PriceQuestion {
    public static final String KEPT = " Mình đã giữ các thông tin khác trong câu của bạn.";
    /** Repeated when the answer to the price question is not one the search can use, a trip total included. */
    public static final String REMINDER = "Mình chưa lọc theo tổng tiền cả chuyến đi; các thông tin khác vẫn được giữ. "
            + "Bạn gửi mức giá cho một phòng mỗi đêm, ví dụ \"tối đa 900k/đêm\"";
    private static final String PER_NIGHT = " mỗi đêm", AT_MOST = " tối đa ";
    private static final Set<String> PRICES = Set.of("minPrice", "maxPrice", "referencePriceExclusive");
    private static final List<String> PRICE_NAMES = List.of("ngân sách", "ngan sach", "giá", "gia");
    private static final Set<String> AGREED = Set.of("dung roi", "u, vay di");
    /** The questions that only say that a reply was not understood. */
    private static final Set<String> NOT_READ = Set.of(VietnameseParser.NOT_UNDERSTOOD, VietnameseParser.NOTHING_STATED, VietnameseContextResolver.NOTHING_STATED,
            VietnameseParser.BUDGET_QUESTION, VietnameseParser.WHICH_CRITERION, VietnameseContextResolver.CONFIRM_GROUP, PriceExpressions.SCOPE_QUESTION);
    private PriceQuestion() {}

    /** The price is stated whole, and only "per night" is missing. */
    public static boolean open(String sentence) {
        return ExtractionValidator.missingPerNight(sentence) && PriceExpressions.statesAmount(sentence) && !PriceExpressions.hedgedDirection(sentence)
                && !PriceExpressions.digitWordAfterAmount(sentence) && !ExtractionValidator.spokenTenths(sentence);
    }
    /**
     * What the sentence states besides the price, when the grammar understands every other word of it; empty otherwise. The
     * grammar reads the sentence as if the price were a bound per night, and that price is then dropped.
     */
    public static Map<String, SearchCriteriaState.Slot> rest(String sentence, Function<String, VietnameseContextResolver.Resolution> grammar) {
        if (!open(sentence)) return Map.of();
        String text = withoutEnd(sentence);
        var readings = new ArrayList<>(List.of(text));
        if (text.indexOf('"') < 0 && text.indexOf('“') < 0) { // a quoted hotel name keeps its letters
            String padded = " " + text.toLowerCase(Locale.ROOT) + " ";
            var approximates = PriceExpressions.approximate(text);
            if (approximates.size() == 1) readings.add(padded.replace(" " + approximates.getFirst().word() + " ", AT_MOST).strip());
            for (String name : PRICE_NAMES) if (padded.contains(" " + name + " ")) readings.add(padded.replace(" " + name + " ", AT_MOST).strip());
        }
        for (String reading : readings) {
            var read = grammar.apply(reading + PER_NIGHT);
            if (!understood(read) || read.patch().keySet().stream().noneMatch(PRICES::contains)) continue;
            var rest = new HashMap<>(read.patch());
            rest.keySet().removeAll(PRICES);
            return rest;
        }
        return Map.of();
    }
    /**
     * The sentence the guest means with a short answer to the price question: the price asked about, then the answer. Null when
     * the answer is anything else, such as another amount without "tối đa" or "từ"; it is then read by itself.
     */
    public static String answered(String asked, String reply, Function<String, VietnameseContextResolver.Resolution> grammar) {
        String suggested = PriceExpressions.suggested(PriceExpressions.scopeQuestion(asked));
        String answer = withoutEnd(reply), plain = VietnameseParser.normalize(answer);
        if (suggested != null && AGREED.contains(plain)) return suggested;
        if (ExtractionValidator.missingPerNight(reply)) return null;
        String price = suggested == null ? null : suggested.substring(0, suggested.lastIndexOf('/'));
        if (PriceExpressions.statesAmount(reply)) {
            if (price == null || !PriceExpressions.startsWithAmount(plain)) return null;
            var said = PriceExpressions.amounts(plain);
            var meant = PriceExpressions.money(VietnameseParser.normalize(price));
            if (said == null || said.size() != 1 || meant == null || said.getFirst().compareTo(meant) != 0) return null;
            int amount = 0;
            while (!Character.isDigit(price.charAt(amount))) amount++;
            String sentence = price.substring(0, amount) + answer;
            return understood(grammar.apply(sentence)) ? sentence : null;
        }
        // The grammar must understand every word after the price, so "tổng chứ không phải mỗi đêm" is no answer.
        if (!understood(grammar.apply((price == null ? "tối đa 1 triệu" : price) + " " + answer))) return null;
        if (price != null) return price + " " + answer;
        var approximates = PriceExpressions.approximate(asked);
        return approximates.size() != 1 ? null : approximates.getFirst().word() + " " + approximates.getFirst().amountText() + " " + answer;
    }
    public static boolean notRead(String question) { return NOT_READ.contains(question); }

    private static boolean understood(VietnameseContextResolver.Resolution read) { return read != null && read.clarification() == null; }
    private static String withoutEnd(String text) {
        int end = text.length();
        while (end > 0 && (Character.isWhitespace(text.charAt(end - 1)) || ".,;:!?".indexOf(text.charAt(end - 1)) >= 0)) end--;
        return text.substring(0, end).strip();
    }
}
