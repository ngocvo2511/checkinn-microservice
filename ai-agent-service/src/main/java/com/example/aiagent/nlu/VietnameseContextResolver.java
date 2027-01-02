package com.example.aiagent.nlu;

import com.example.aiagent.orchestration.*;
import com.fasterxml.jackson.databind.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.regex.*;

/** Pure, bounded interpretation of one utterance against a lease-owned immutable snapshot.
 * Compiles to existing absolute patches; never mutates state, confirms a changed tuple or executes tools.
 */
public final class VietnameseContextResolver {
    public record Resolution(Map<String, SearchCriteriaState.Slot> patch, boolean reset, boolean automaticBrowse,
                             PolicyExecutor.Intent selectedIntent, Integer hotelOrdinal,
                             ComparisonRouting.Reference comparison, String clarification, boolean retainSelection, boolean ownQuestion) {
        /** {@code ownQuestion}: the clarification asks which card is meant or asks for a confirmation; nothing may stand in for it. */
        public Resolution { patch = Map.copyOf(patch); }
        public Resolution(Map<String, SearchCriteriaState.Slot> patch, boolean reset, boolean automaticBrowse,
                          PolicyExecutor.Intent selectedIntent, Integer hotelOrdinal, ComparisonRouting.Reference comparison, String clarification,
                          boolean retainSelection) {
            this(patch, reset, automaticBrowse, selectedIntent, hotelOrdinal, comparison, clarification, retainSelection, false);
        }
        public Resolution(Map<String, SearchCriteriaState.Slot> patch, boolean reset, boolean automaticBrowse,
                          PolicyExecutor.Intent selectedIntent, Integer hotelOrdinal, ComparisonRouting.Reference comparison, String clarification) {
            this(patch, reset, automaticBrowse, selectedIntent, hotelOrdinal, comparison, clarification, false);
        }
    }
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> OCCUPANCY = Set.of("adults", "children", "rooms");
    private static final Set<String> PRICES = Set.of("minPrice", "maxPrice");
    private static Matcher match(String regex, String text) { return RegexCache.matcher(regex, text); }
    // Batch 10B.5C-R: bounded stay-date change grammar. A verb is required; only complete civil dates with a year.
    private static final String STAY_VERB = "(?:(?:doi lai|doi|chuyen|dat lai|sua|dieu chinh) (?:ngay|lich)(?: luu tru| o)?(?: (?:ve|sang|thanh|lai|la))?|doi sang|chuyen sang)";
    private static final Pattern STAY_CHANGE = Pattern.compile(STAY_VERB + " (?:tu )?(?:ngay )?(.+)");
    private static final Pattern SAME_MONTH = Pattern.compile("([0-9]{1,2})-([0-9]{1,2})/([0-9]{1,2})/([0-9]{4})");
    private static final Pattern CROSS_MONTH = Pattern.compile("([0-9]{1,2})/([0-9]{1,2})-([0-9]{1,2})/([0-9]{1,2})/([0-9]{4})");
    private static final Pattern FULL_RANGE = Pattern.compile("([0-9]{1,2})/([0-9]{1,2})/([0-9]{4}) ?(?:-|den|toi)(?: ngay)? ?([0-9]{1,2})/([0-9]{1,2})/([0-9]{4})");
    /** Non-business meta clause about an earlier request still loading; carries no criterion. */
    private static final Pattern LOADING_SUFFIX = Pattern.compile(",? (?:trong khi|trong luc|khi) (?:luot|yeu cau|lan kiem tra|ket qua) (?:cu|truoc)(?: van)? (?:dang|chua) (?:tai|chay|xong|tra ve)$");
    /** Explicit user retention of the selected room/hotel; it never selects or authorizes anything by itself. */
    private static final Pattern RETAIN_PREFIX = Pattern.compile("^van (?:phong|khach san) (?:nay|do|vua chon|da chon),? nhung ");
    private static final String INVALID_STAY_DATE = "Ngày lưu trú không hợp lệ; chưa áp dụng thay đổi. Bạn gửi lại ngày nhận và trả phòng có ngày/tháng/năm hợp lệ.";
    private static final String UNCLEAR_STAY = "Câu đổi ngày chưa được áp dụng. Bạn gửi đúng một cặp ngày nhận và trả phòng có ngày/tháng/năm, ví dụ 5-7/12/2026.";
    private static final String AMBIGUOUS_STAY_YEAR = "Khoảng ngày qua năm mới chưa rõ năm nhận phòng; chưa áp dụng thay đổi. Bạn ghi đầy đủ ngày/tháng/năm cho cả hai ngày.";
    private static String stayText(String clause) {
        return VietnameseParser.normalize(clause).replaceAll("[.?!]+$", "").replaceAll(STAY_DASH, "-");
    }
    private static final String STAY_DASH = "(?<=[0-9])\\s*[-\\u2010-\\u2015]\\s*(?=[0-9])";
    /** {@code null}: not a stay-change clause. Otherwise [checkIn, checkOut], or a clarification message for invalid/ambiguous dates. */
    static Object stayChange(String clause) {
        var verb = STAY_CHANGE.matcher(stayText(clause));
        if (!verb.matches()) return null;
        String range = verb.group(1);
        int[] v; Matcher m;
        if ((m = SAME_MONTH.matcher(range)).matches()) v = new int[]{num(m, 1), num(m, 3), num(m, 4), num(m, 2), num(m, 3), num(m, 4)};
        else if ((m = CROSS_MONTH.matcher(range)).matches()) {
            if (num(m, 2) > num(m, 4)) return AMBIGUOUS_STAY_YEAR;
            v = new int[]{num(m, 1), num(m, 2), num(m, 5), num(m, 3), num(m, 4), num(m, 5)};
        } else if ((m = FULL_RANGE.matcher(range)).matches()) v = new int[]{num(m, 1), num(m, 2), num(m, 3), num(m, 4), num(m, 5), num(m, 6)};
        else return range.matches("[0-9].*") ? UNCLEAR_STAY : null; // a date-led rest that is not one exact range: never guess
        if (v[0] == 0 || v[3] == 0) return INVALID_STAY_DATE;
        try { return new LocalDate[]{LocalDate.of(v[2], v[1], v[0]), LocalDate.of(v[5], v[4], v[3])}; }
        catch (DateTimeException invalid) { return INVALID_STAY_DATE; }
    }
    private static int num(Matcher m, int group) { return Integer.parseInt(m.group(group)); }
    private static final String CLAUSES = "\\s*(?:(?<![0-9]),|,(?![0-9])|;| va )\\s*";
    /** Stay-change text after removing the non-business loading clause and the explicit retention prefix. */
    private static String stayCleaned(String literal) {
        String cleaned = VietnameseParser.normalize(literal).replaceAll("[.?!]+$", "");
        var loading = LOADING_SUFFIX.matcher(cleaned);
        if (loading.find()) cleaned = cleaned.substring(0, loading.start());
        return RETAIN_PREFIX.matcher(cleaned).replaceFirst("");
    }
    /** True when some clause is handled by the bounded stay-change grammar (valid, invalid or ambiguous dates alike). */
    public static boolean stayChangeCandidate(String raw) {
        return Arrays.stream(stayCleaned(VietnameseExtraction.literalUtterance(raw)).split(CLAUSES)).anyMatch(c -> stayChange(c) != null);
    }
    private static SearchCriteriaState.Slot slot(Object value) {
        JsonNode node = value instanceof BigDecimal amount ? JSON.getNodeFactory().numberNode(amount)
                : value instanceof JsonNode json ? json.deepCopy() : JSON.valueToTree(value);
        return new SearchCriteriaState.Slot(node, SearchCriteriaState.Origin.USER_PROVIDED);
    }
    static final String CONFIRM_GROUP = "Bạn gửi rõ trọn nhóm người lớn, trẻ em và số phòng để xác nhận; câu trả lời này chưa xác nhận nhóm khách.";
    public static final String NOTHING_STATED = "Bạn nêu rõ tiêu chí cần tìm hoặc thay đổi.";
    private static Resolution ask(String question) { return new Resolution(Map.of(), false, false, null, null, null, question); }
    private static Resolution askOwn(String question) { return new Resolution(Map.of(), false, false, null, null, null, question, false, true); }
    private static void put(Map<String, SearchCriteriaState.Slot> patch, String field, Object value) {
        if (patch.putIfAbsent(field, slot(value)) != null) throw new IllegalArgumentException("Conflicting operations");
    }
    private static boolean onePricePerNight(String literal) {
        var amounts = PriceExpressions.amounts(VietnameseParser.normalize(literal));
        return amounts != null && amounts.size() == 1 && !ExtractionValidator.missingPerNight(literal);
    }
    /** Retains the existing absolute-criteria error category and safe validator messages. */
    public static final class ValidationFailure extends RuntimeException {
        public ValidationFailure(RuntimeException cause) { super(cause); }
    }

    public Resolution resolve(String raw, ConversationState state, Clock clock) {
        VietnameseSecurityPreflight.validate(raw);
        if (VietnameseSecurityPreflight.refused(raw)) return ask("Mình chỉ hỗ trợ READ; bạn thực hiện đặt, hủy hoặc thanh toán qua website.");
        String literal = VietnameseExtraction.literalUtterance(raw);
        String text = VietnameseParser.normalize(literal).replaceAll("[.?!]+$", "");
        // Phase 10 contract C1: the comparison grammar (inventory R026-R030 and its literals) is retired; a comparison sentence
        // asks again here (the question the grammar gave every comparison it could not read), and HYBRID v4 reads it as compare.
        if (ComparisonRouting.candidate(literal)) return askOwn("Bạn nêu đúng hai khách sạn và thuộc tính thực tế cần so sánh.");
        // C2: unresolved card and selection questions fall through to clarification and HYBRID v4.
        // Phase 10 step 3 batch 2: the reset sentences (inventory R118) are no longer read here; they ask again, and
        // HYBRID v4 reads them as action RESET (AgentOrchestrator.reset clears the same slots with the same question).
        // A short numeric reply has authority only for one exact current question; never confirmation.
        var pending = state.pendingClarification();
        if (pending != null && pending.matches(state)) {
            String label = switch (pending.slot()) {
                case ADULTS -> " người lớn"; case CHILDREN -> " trẻ em"; case ROOMS -> " phòng";
                case CHECK_IN -> "nhận phòng "; case CHECK_OUT -> "trả phòng "; default -> "";
            };
            if (text.matches("[0-9]{1,2}") && Set.of(PendingClarification.Slot.ADULTS, PendingClarification.Slot.CHILDREN, PendingClarification.Slot.ROOMS).contains(pending.slot()))
                literal = text + label;
            else if (text.matches("[0-9]{1,2}/[0-9]{1,2}/[0-9]{4}") && Set.of(PendingClarification.Slot.CHECK_IN, PendingClarification.Slot.CHECK_OUT).contains(pending.slot()))
                literal = label + text;
        }
        if (text.matches("dung roi|u, vay di|giu nguyen")) return askOwn(CONFIRM_GROUP);
        var patch = new HashMap<String, SearchCriteriaState.Slot>();
        var criteria = state.criteria();
        boolean explicitBrowse = false;
        boolean keepOnly = false, retainSelection = false;
        { // phase 10 contract C1: no relative operation is read here any more (R124/R127, like R128 before), so no base check
            String cleaned = VietnameseParser.normalize(literal).replaceAll("[.?!]+$", "");
            cleaned = cleaned.replace("giu nguyen ngay va so luong khach", "con lai giu nguyen");
            var loading = LOADING_SUFFIX.matcher(cleaned);
            if (loading.find()) cleaned = cleaned.substring(0, loading.start());
            var retain = RETAIN_PREFIX.matcher(cleaned);
            if (retain.lookingAt()) { retainSelection = true; cleaned = cleaned.substring(retain.end()); }
            // Split only explicit coordination, retaining every nonempty meaningful clause.
            var clauses = cleaned.split(CLAUSES);
            // Preserve the established parser's complete clauses before attempting new composition.
            // This matters for existing phrases whose commas/conjunctions belong to one grammar rule.
            // A stay-date change clause uses its own bounded grammar; the whole-utterance parser is not consulted for it.
            boolean stayClauses = Arrays.stream(clauses).anyMatch(c -> stayChange(c) != null);
            var whole = stayClauses ? null : VietnameseParser.reviewedDefaults().extract(literal, clock);
            if (whole != null && whole.clarification() == null) clauses = new String[]{literal};
            // Clauses are read one by one and without accents: a budget unclear in the whole sentence would look complete there.
            else if (whole != null && PriceExpressions.SCOPE_QUESTION.equals(whole.clarification())) return ask(PriceExpressions.SCOPE_QUESTION);
            else if (PriceExpressions.digitWordAfterAmount(literal) || ExtractionValidator.spokenTenths(literal))
                return ask(whole != null ? whole.clarification() : onePricePerNight(literal) ? VietnameseParser.BUDGET_QUESTION : PriceExpressions.SCOPE_QUESTION);
            for (String clause : clauses) {
                if (clause.isBlank()) continue;
                if (clause.equals("con lai giu nguyen")) { keepOnly = true; continue; }
                var stay = stayChange(clause);
                if (stay instanceof String question) return ask(question); // atomic: invalid/ambiguous dates discard every clause
                if (stay instanceof LocalDate[] dates) {
                    put(patch, "checkIn", dates[0].toString()); put(patch, "checkOut", dates[1].toString()); continue;
                }
                // Phase 10 contract C1: the relative date shift (inventory R127, "dời lịch / nhận phòng / trả phòng muộn hơn /
                // sớm hơn / thêm N ngày") and its whole-clause guard (R124) are no longer read here; they ask again, and
                // HYBRID v4 reads them as a SHIFT_DAYS operation (ExtractionValidator: "thêm" is a later word since v4-r5).
                // Phase 10 step 3 batch 2: a relative price change (inventory R128) is no longer read here; it asks again,
                // and HYBRID v4 reads it as an ADD/SUBTRACT operation on maxPrice/minPrice (ExtractionValidator.priceOperation).
                var parsed = VietnameseParser.reviewedDefaults().extract(clause, clock);
                explicitBrowse |= parsed.intent() == ExtractionProposal.Intent.BROWSE;
                if (parsed.clarification() != null) // atomic: discard all previous clauses
                    return ask(parsed.clarification().equals(PriceExpressions.scopeQuestion(clause)) ? PriceExpressions.scopeQuestion(literal) : parsed.clarification());
                var changes = parsed.patch(true);
                if (PRICES.stream().anyMatch(field -> patch.containsKey(field) && changes.containsKey(field))) return ask(PriceExpressions.SCOPE_QUESTION);
                for (var entry : changes.entrySet()) {
                    if (patch.putIfAbsent(entry.getKey(), entry.getValue()) != null) throw new IllegalArgumentException("Conflicting operations");
                }
            }
            // Carry only verified accepted values. No mutation of the snapshot or group defaults.
            boolean occupancyEdit = patch.keySet().stream().anyMatch(OCCUPANCY::contains);
            if (occupancyEdit) {
                boolean explicitFull = patch.keySet().containsAll(OCCUPANCY);
                for (String field : OCCUPANCY) {
                    if (!patch.containsKey(field) && criteria.confirmed(field) != null) patch.put(field, slot(criteria.confirmed(field)));
                    var value = patch.get(field);
                    if (value != null) patch.put(field, new SearchCriteriaState.Slot(value.value(), explicitFull
                            ? SearchCriteriaState.Origin.USER_CONFIRMED : SearchCriteriaState.Origin.USER_PROVIDED));
                }
            }
            if (patch.containsKey("checkIn") != patch.containsKey("checkOut")) {
                String other = patch.containsKey("checkIn") ? "checkOut" : "checkIn";
                if (criteria.confirmed(other) != null) patch.put(other, criteria.slots().get(other));
            }
            if (patch.containsKey("cityName") && criteria.confirmed("hotelName") != null
                    && !Objects.equals(criteria.confirmed("cityName"), patch.get("cityName").value()))
                return askOwn("Tên khách sạn hiện tại có thể không thuộc điểm đến mới. Bạn xác nhận bỏ tên khách sạn hoặc bắt đầu tìm mới.");
            if (patch.containsKey("maxPrice") && !patch.containsKey("referencePriceExclusive")
                    && patch.get("maxPrice").value().isNull()) patch.put("referencePriceExclusive", slot(null));
            try { criteria.update(patch, clock); } // independent business validation before returning any operation
            catch (RuntimeException invalid) { throw new ValidationFailure(invalid); }
            return new Resolution(patch, false, explicitBrowse || ReadIntentRouting.automaticBrowseCandidate(raw), null, null, null,
                    patch.isEmpty() && !keepOnly ? NOTHING_STATED : null, retainSelection);
        }
    }
}
