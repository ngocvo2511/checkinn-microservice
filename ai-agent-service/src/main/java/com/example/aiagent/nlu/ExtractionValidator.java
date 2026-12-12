package com.example.aiagent.nlu;

import com.example.aiagent.orchestration.SearchCriteriaState;
import com.fasterxml.jackson.databind.*;
import java.time.*;
import java.util.*;
import java.util.regex.*;

/**
 * Phase 4 replacement of literal corroboration for the HYBRID path: the model may read a sentence the regex grammar
 * could not, but nothing it says is applied unless code can re-derive it from the same (masked) sentence.
 * <ul>
 *   <li>every span must occur in the sentence (after normalization);</li>
 *   <li>numbers (occupancy, prices, stars, nights) are parsed by code from the span and must equal the value;</li>
 *   <li>a price bound needs its direction word (max: tối đa/không quá/trở xuống; min: từ/trên/ít nhất/trở lên; range:
 *       từ X đến Y, X–Y); an approximate "tầm X" is a range computed by {@link PriceExpressions}, never a model bound;</li>
 *   <li>hotelName only right after an accommodation noun; otherwise the value is a destination resolved through A06;</li>
 *   <li>dates are computed by {@link RelativeDateResolver}; a model date that differs is rejected;</li>
 *   <li>inferred values (and year-less / weekend / "N ngày nữa" dates) become {@link SearchCriteriaState.Origin#MODEL_PROPOSED};</li>
 *   <li>unsupported requests are reported, never dropped; the whole draft is atomic;</li>
 *   <li>the resulting patch is re-validated by {@link SearchCriteriaState#update}.</li>
 * </ul>
 */
public final class ExtractionValidator {
    /** Phase 7: QUESTION = a v3 question about the selected target / general policy, with nothing else in the draft. */
    public enum Kind { ACCEPTED, UNSUPPORTED, CLARIFY, REJECTED, INVALID_CRITERIA, QUESTION }
    /**
     * @param destinationToResolve non-null when the accepted cityName is not a reviewed label and must be resolved through A06
     * @param reason short code for metrics/tests (never shown to users)
     * @param declinedAction v5: the draft also asked for an action the agent cannot perform (send/save the results); the
     *                       criteria are still applied and the answer says the action was not performed
     */
    public record Outcome(Kind kind, Map<String, SearchCriteriaState.Slot> patch, HybridExtraction.Intent intent,
                          List<HybridExtraction.UnsupportedCategory> unsupported, String destinationToResolve,
                          String reason, RuntimeException invalid, boolean declinedAction,
                          List<String> accommodationTypes, List<String> amenities) {
        public Outcome { patch = Map.copyOf(patch); unsupported = List.copyOf(unsupported); accommodationTypes = List.copyOf(accommodationTypes); amenities = List.copyOf(amenities); }
        /** v2 shape: no catalog phrases. */
        public Outcome(Kind kind, Map<String, SearchCriteriaState.Slot> patch, HybridExtraction.Intent intent,
                       List<HybridExtraction.UnsupportedCategory> unsupported, String destinationToResolve,
                       String reason, RuntimeException invalid, boolean declinedAction) {
            this(kind, patch, intent, unsupported, destinationToResolve, reason, invalid, declinedAction, List.of(), List.of());
        }
        static Outcome rejected(String reason) { return new Outcome(Kind.REJECTED, Map.of(), null, List.of(), null, reason, null, false); }
        /** Phase 7: verbatim catalog phrases (v3) still to be mapped to codes by the orchestrator, from A07/A08 data only. */
        public boolean catalogPhrases() { return !accommodationTypes.isEmpty() || !amenities.isEmpty(); }
        public boolean proposes() { return patch.values().stream().anyMatch(s -> s.origin() == SearchCriteriaState.Origin.MODEL_PROPOSED); }
        @Override public String toString() { return "Outcome[" + kind + "," + reason + ",fields=" + patch.keySet() + "]"; }
    }
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> OCCUPANCY = Set.of("adults", "children", "rooms");
    private static final String NUMBER = "([0-9]{1,3}|mot|hai|ba|bon|nam|sau|bay|tam|chin|muoi(?: [a-z]+)?|[a-z]+ muoi(?: [a-z]+)?)";
    private static final Pattern ADULTS = Pattern.compile("(?<![a-z0-9])" + NUMBER + " nguoi lon(?![a-z])");
    private static final Pattern CHILDREN = Pattern.compile("(?<![a-z0-9])" + NUMBER + " (?:tre em|tre nho|be|chau)(?![a-z])");
    private static final Pattern NO_CHILDREN = Pattern.compile("(?<![a-z])khong (?:co )?(?:tre em|tre nho|be|chau)(?![a-z])");
    private static final Pattern ROOMS = Pattern.compile("(?<![a-z0-9])" + NUMBER + " phong(?![a-z])");
    /**
     * Phrases that imply adults only; generic "N người" (may include children) is never inferred. v3 (decision 08/12/2026):
     * "một mình" / "mình tôi" = adults 1, a proposal like "hai vợ chồng" = 2.
     */
    private static final Pattern PEOPLE = Pattern.compile("(?<![a-z])(?:vo chong|cap doi|ban be|dong nghiep|mot minh|minh toi)(?![a-z])");
    private static final Pattern ALONE = Pattern.compile("(?<![a-z])(?:mot minh|minh toi)(?![a-z])");
    private static final Pattern GENERIC_PEOPLE = Pattern.compile("(?<![a-z0-9])" + NUMBER + " nguoi(?! lon)(?![a-z])");
    private static final Pattern STARS = Pattern.compile("(?<![0-9])([1-5]) sao(?![a-z])");
    /**
     * Constraints the regex grammar already knows are unsupported (or negations it will not reinterpret). A draft must
     * list each occurrence under {@code unsupported}; a model that silently drops one is rejected, never half-applied.
     */
    private static final String POSITION = "gan|view|nhin ra"; // v5: shared with DISTANCE_RELATION (one list, not two)
    private static final Pattern KNOWN_UNSUPPORTED = Pattern.compile("(?<![a-z])(?:" + POSITION + "|be boi|yen tinh)(?![a-z])"
            + "|ho boi|bai do xe|tien ich|sap xep|re nhat|gia thap nhat|khong phai"); // v3: OTHER is ignored, so a hotel attribute must stay reported
    /**
     * v5 (live-eval v4 §5, HOLD4-018/020): a DISTANCE item must hold a distance or relative-position word (closed set) or a
     * measured distance ("2 km", "500m", "5 phút"). Without one ("khu", "Đồi Thông Gió") it is a place name, not a constraint
     * the search lacks. A false match only keeps the item (UNSUPPORTED, the safe side); "ngay" also reads "ngày".
     */
    private static final Pattern DISTANCE_RELATION = Pattern.compile("(?<![a-z])(?:" + POSITION
            + "|cach|sat|ngay|canh|ke|doi dien|di bo|buoc|phut|trung tam|ven|ben|quanh|tren|duoi|mat tien|huong)(?![a-z])|[0-9] ?(?:km|m|met)(?![a-z])");
    private static final Pattern PER_NIGHT = Pattern.compile("moi dem|/ ?dem|(?:1|mot) dem|moi phong moi dem|/phong/dem|mot phong mot dem");
    /** Accommodation nouns a hotel name must directly follow (an optional "tên" allowed), with no place preposition between. */
    static final String ACCOMMODATION = "khach san|ks|resort|homestay|villa|nha nghi|nha khach|hotel|motel|hostel|khu nghi duong|can ho";
    private static final Pattern LEADING_ACCOMMODATION = Pattern.compile("^(?:" + ACCOMMODATION + ")(?: ten)? ");
    /**
     * v4: words with no filter content of their own — an accommodation noun, a per-night scope phrase, "còn phòng"; the
     * remaining words must be ones the regex grammar already consumes as carrying no constraint ({@link VietnameseParser#FILLERS}).
     */
    private static final Pattern NO_FILTER_CONTENT = Pattern.compile("(?<![a-z])(?:" + ACCOMMODATION + "|con phong)(?![a-z])|" + PER_NIGHT.pattern());
    /** Words that may surround a masked phone/e-mail in a span the model reported as unsupported (PII is not a search constraint). */
    private static final Set<String> PII_WORDS = Set.of("sdt", "so", "dien", "thoai", "email", "mail", "e", "lien", "he", "goi", "minh",
            "toi", "tui", "em", "la", "cua", "qua", "theo", "nhe", "nha", "ban");

    /** v5: rejection reason for a zero/negative price; the orchestrator asks the budget again when the sentence states an amount. */
    public static final String NON_POSITIVE_PRICE = "NON_POSITIVE_PRICE";
    /** v5 decision 1: an OTHER item holding a date/time phrase or a number; the orchestrator asks that again. */
    public static final String OTHER_DATE_OR_NUMBER = "OTHER_DATE_OR_NUMBER";
    /** v6 decision 1: a date/time phrase of the sentence outside every reported span; the orchestrator asks the dates again. */
    public static final String UNREPORTED_DATE = "UNREPORTED_DATE";
    private static final Pattern DIGITS = Pattern.compile("[0-9]+");
    private ExtractionValidator() {}

    /** Normalized comparison form shared by sentence and spans (accentless, lower case, quotes/brackets removed). */
    static String normalize(String text) {
        return VietnameseParser.normalize(text).replaceAll("[\"“”‘’'!?;:()\\[\\]]", " ").replaceAll("\\s+", " ").strip();
    }

    public static Outcome validate(HybridExtraction.Draft draft, String maskedUtterance, SearchCriteriaState criteria, Clock clock) {
        String sentence = normalize(maskedUtterance);
        draft = withoutGenericTypes(draft);
        // Spans first: anything not literally in the sentence makes the whole draft untrustworthy.
        for (var item : draft.unsupported()) if (!within(item.span(), sentence)) return Outcome.rejected("SPAN_NOT_IN_SENTENCE");
        // A masked phone number / e-mail is not a search constraint: an "unsupported" item that is only that is ignored,
        // so the rest of the sentence is still read. Any other word in the span keeps the item (and the atomic rule).
        // v3 (decision 08/12/2026): OTHER = trip purpose/inspiration ("hóng mát", "nghỉ dưỡng") is ignored entirely, never
        // reported. A hotel attribute or place the model mislabels as OTHER is still caught by KNOWN_UNSUPPORTED below.
        var unsupportedItems = draft.unsupported().stream()
                .filter(u -> !maskedPiiOnly(u.span()) && u.category() != HybridExtraction.UnsupportedCategory.OTHER).toList();
        for (var slot : draft.slots().values()) if (!within(slot.span(), sentence)) return Outcome.rejected("SPAN_NOT_IN_SENTENCE");
        // Phase 7 (v3): catalog phrases are spans like any slot; they never carry a code.
        for (String phrase : catalogPhrases(draft)) if (!within(phrase, sentence) || noFilterContent(normalize(phrase)) && !isAccommodationType(draft, phrase))
            return Outcome.rejected("SPAN_NOT_IN_SENTENCE");
        if (draft.stay() != null && (!within(draft.stay().span(), sentence)
                || draft.stay().nightsSpan() != null && !within(draft.stay().nightsSpan(), sentence))) return Outcome.rejected("SPAN_NOT_IN_SENTENCE");
        // v5 (decision 08/12/2026, HOLD4-012): an OTHER item is ignored only as a pure trip purpose. One that holds a date/time
        // phrase or a number ("cuối tuần sau", "mùng 2 Tết", "5 năm") is asked again, unless a validated slot or the stay
        // already reads that same text. Likewise a number the draft leaves outside every span is never dropped (see below).
        var read = new ArrayList<String>();
        for (var slot : draft.slots().values()) read.add(normalize(slot.span()));
        for (String phrase : catalogPhrases(draft)) read.add(normalize(phrase));
        if (draft.stay() != null) { read.add(normalize(draft.stay().span())); if (draft.stay().nightsSpan() != null) read.add(normalize(draft.stay().nightsSpan())); }
        for (var u : draft.unsupported()) {
            if (u.category() != HybridExtraction.UnsupportedCategory.OTHER || maskedPiiOnly(u.span())) continue;
            String span = normalize(u.span());
            if (read.stream().noneMatch(r -> r.contains(span)) && RelativeDateResolver.mentionsDate(span)) return Outcome.rejected(OTHER_DATE_OR_NUMBER);
        }
        // v5 (live-eval v4 ADV4-009, HOLD4-072): a price is strictly positive. A zero/negative/non-numeric price makes the
        // whole draft untrustworthy, whatever else it reports (a model invented minPrice=0 from "không có trẻ nhỏ").
        for (String field : List.of("minPrice", "maxPrice")) {
            var price = draft.slots().get(field);
            if (price != null && (!price.value().isNumber() || price.value().decimalValue().signum() <= 0)) return Outcome.rejected(NON_POSITIVE_PRICE);
        }
        // v4 (live-eval v3 §5): an unsupported item whose span carries no filter content of its own ("resort", "/đêm",
        // "có phòng") is not a constraint the search lacks; it is dropped and the rest of the draft is validated as usual.
        // One content word ("hồ bơi", "gần biển", "view") keeps the item and the atomic rule. A write action is never dropped.
        unsupportedItems = unsupportedItems.stream()
                .filter(u -> u.category() == HybridExtraction.UnsupportedCategory.WRITE_ACTION || !noFilterContent(normalize(u.span()))).toList();
        // v5: a DISTANCE item without a relation word is dropped like a no-content item. When the draft names no destination,
        // the dropped span is the place: it goes to A06 (resolved or asked), only if it stands verbatim in the sentence and
        // is the only such span; otherwise the sentence is asked again. Code never guesses a city.
        var places = unsupportedItems.stream().filter(u -> u.category() == HybridExtraction.UnsupportedCategory.DISTANCE
                && !DISTANCE_RELATION.matcher(normalize(u.span())).find()).toList();
        if (!places.isEmpty()) {
            unsupportedItems = unsupportedItems.stream().filter(u -> !places.contains(u)).toList();
            if (!draft.slots().containsKey("cityName") && !draft.slots().containsKey("hotelName")) {
                String place = places.getFirst().span().strip();
                if (places.size() != 1 || !maskedUtterance.contains(place)) return Outcome.rejected("PLACE_UNCLEAR");
                var slots = new LinkedHashMap<>(draft.slots());
                slots.put("cityName", new HybridExtraction.SlotDraft(JSON.getNodeFactory().textNode(place), place, false));
                draft = new HybridExtraction.Draft(draft.action(), draft.intent(), slots, draft.stay(), draft.unsupported());
            }
        }
        // v5 (decision 08/12/2026, ADV4-014): an action the agent cannot perform ("gửi kết quả qua email") next to search
        // criteria does not refuse the sentence: the criteria are validated as usual and the answer says the action was not
        // performed. Booking/cancel/payment/refund never get here (security preflight). An action alone stays UNSUPPORTED,
        // and any other unsupported item keeps the atomic rule. Done before the known-constraint check, so a known word
        // inside the action span ("gửi danh sách khách sạn gần biển") must still be reported by its own item.
        boolean declined = false;
        if (!unsupportedItems.isEmpty() && (!draft.slots().isEmpty() || draft.stay() != null)
                && unsupportedItems.stream().allMatch(u -> u.category() == HybridExtraction.UnsupportedCategory.WRITE_ACTION)) {
            declined = true;
            unsupportedItems = List.of();
        }
        var known = KNOWN_UNSUPPORTED.matcher(sentence);
        while (known.find()) {
            String constraint = known.group();
            // Phase 7: a v3 amenity/type phrase reports the constraint too (it is mapped to the catalog or asked, never dropped).
            if (unsupportedItems.stream().noneMatch(u -> normalize(u.span()).contains(constraint))
                    && catalogPhrases(draft).stream().noneMatch(p -> normalize(p).contains(constraint))) return Outcome.rejected("UNREPORTED_CONSTRAINT");
        }
        // Same rule as the regex grammar: generic people are ambiguous; the whole sentence is asked again.
        if (GENERIC_PEOPLE.matcher(VietnameseNumbers.normalizeGrammar(sentence)).find()) return Outcome.rejected("AMBIGUOUS_PEOPLE");
        // v3: a draft that reports the same price words both as a price slot and as an unsupported constraint ("giá dưới
        // 1 triệu mỗi đêm" as AMENITY, ADV1-014) contradicts itself; it is asked again, neither applied nor refused.
        // A write action keeps its atomic refusal.
        for (var u : unsupportedItems) {
            if (u.category() == HybridExtraction.UnsupportedCategory.WRITE_ACTION) continue;
            String span = normalize(u.span());
            // v4 (ADV3-009): a price is a supported criterion, so an "unsupported" span holding an amount and no known
            // unsupported word ("tầm 1 triệu/đêm", "nhưng tối đa 900k") is the same contradiction: asked again.
            var amounts = PriceExpressions.amounts(span);
            if (amounts != null && !amounts.isEmpty() && !KNOWN_UNSUPPORTED.matcher(span).find()) return Outcome.rejected("SELF_CONTRADICTION");
            for (var key : List.of("minPrice", "maxPrice")) {
                var slot = draft.slots().get(key);
                if (slot == null || slot.span() == null) continue;
                String price = normalize(slot.span());
                if (span.contains(price) && PriceExpressions.money(price) != null) return Outcome.rejected("SELF_CONTRADICTION");
            }
        }
        if (!unsupportedItems.isEmpty())
            return new Outcome(Kind.UNSUPPORTED, Map.of(), draft.intent(), unsupportedItems.stream().map(HybridExtraction.Unsupported::category).distinct().toList(), null, "UNSUPPORTED", null, false);
        // Phase 7 (v3): a question type with nothing else in the draft. A question that also states a search criterion is
        // read as criteria below (the question type is ignored). Uncovered numbers/dates are still never dropped.
        if (draft.intent().question() && draft.slots().isEmpty() && draft.stay() == null && !draft.catalogPhrases()) {
            var questionCovered = covered(sentence, draft);
            if (unreportedNumber(sentence, questionCovered)) return Outcome.rejected("UNREPORTED_NUMBER");
            if (unreportedDate(sentence, questionCovered)) return Outcome.rejected(UNREPORTED_DATE);
            return new Outcome(Kind.QUESTION, Map.of(), draft.intent(), List.of(), null, "QUESTION", null, false);
        }
        if (draft.action() == HybridExtraction.Action.CLARIFY) return new Outcome(Kind.CLARIFY, Map.of(), draft.intent(), List.of(), null, "MODEL_CLARIFY", null, false);
        if (draft.slots().isEmpty() && draft.stay() == null && !draft.catalogPhrases()) return Outcome.rejected("EMPTY");

        var patch = new HashMap<String, SearchCriteriaState.Slot>();
        String destination = null;
        try {
            // Text slots.
            var city = draft.slots().get("cityName");
            if (city != null) {
                String value = city.value().textValue().strip();
                DestinationLabels.validateQuery(value);
                if (VietnameseSecurityPreflight.refused(value)) return Outcome.rejected("UNSAFE_VALUE");
                if (!city.inferred() && !normalize(city.span()).contains(normalize(value))) return Outcome.rejected("VALUE_NOT_IN_SPAN");
                String reviewed = DestinationLabels.reviewedDefaults().canonicalLabel(value);
                if (reviewed == null) destination = value;
                patch.put("cityName", slot(reviewed == null ? value : reviewed, city.inferred()));
            }
            var hotel = draft.slots().get("hotelName");
            if (hotel != null) {
                String value = hotel.value().textValue().strip();
                if (hotel.inferred()) return Outcome.rejected("INFERRED_HOTEL_NAME");
                if (unsafe(value) || VietnameseSecurityPreflight.refused(value) || value.contains("[")) return Outcome.rejected("UNSAFE_VALUE");
                if (!normalize(hotel.span()).contains(normalize(value))) return Outcome.rejected("VALUE_NOT_IN_SPAN");
                if (hotelNamePosition(value, sentence)) patch.put("hotelName", slot(value, false));
                else {
                    // Not right after an accommodation noun ("khách sạn ở Đảo Mây"): the value is a destination, never a
                    // hotel name applied as is. It goes through the same reviewed-label / A06 resolution as cityName.
                    if (city != null) return Outcome.rejected("HOTEL_OR_DESTINATION");
                    DestinationLabels.validateQuery(value);
                    String reviewed = DestinationLabels.reviewedDefaults().canonicalLabel(value);
                    if (reviewed == null) destination = value;
                    patch.put("cityName", slot(reviewed == null ? value : reviewed, false));
                }
            }
            // Occupancy: numbers re-parsed from the span; only adults may be an inferred proposal.
            boolean inferredGroup = false;
            for (String field : List.of("adults", "children", "rooms")) {
                var draftSlot = draft.slots().get(field);
                if (draftSlot == null) continue;
                int value = draftSlot.value().intValue();
                String span = normalize(draftSlot.span());
                // v3: a group phrase next to the span ("Hai" + "vợ chồng") belongs to it, as PriceExpressions.phrase does for
                // a price. Adults read from a group phrase are always an inferred proposal, whatever the model's flag says.
                String group = field.equals("adults") ? peoplePhrase(span, sentence) : span;
                if (field.equals("adults") && PEOPLE.matcher(group).find() && !ADULTS.matcher(group).find()) {
                    if (value < 1 || ALONE.matcher(group).find() && value != 1) return Outcome.rejected("INFERRED_OCCUPANCY");
                    inferredGroup = true;
                } else if (draftSlot.inferred()) return Outcome.rejected("INFERRED_OCCUPANCY");
                else if (count(field, span) != value) return Outcome.rejected("NUMBER_MISMATCH");
                patch.put(field, new SearchCriteriaState.Slot(JSON.getNodeFactory().numberNode(value), SearchCriteriaState.Origin.USER_PROVIDED));
            }
            if (patch.keySet().stream().anyMatch(OCCUPANCY::contains)) {
                boolean explicitFull = !inferredGroup && OCCUPANCY.stream().allMatch(draft.slots()::containsKey);
                for (String field : OCCUPANCY) {
                    if (!patch.containsKey(field) && criteria.confirmed(field) != null)
                        patch.put(field, new SearchCriteriaState.Slot(criteria.confirmed(field), SearchCriteriaState.Origin.USER_PROVIDED));
                    var current = patch.get(field);
                    if (current != null) patch.put(field, new SearchCriteriaState.Slot(current.value(), inferredGroup
                            ? SearchCriteriaState.Origin.MODEL_PROPOSED : explicitFull ? SearchCriteriaState.Origin.USER_CONFIRMED : SearchCriteriaState.Origin.USER_PROVIDED));
                }
            }
            var stars = draft.slots().get("starRatings");
            if (stars != null) {
                if (stars.inferred()) return Outcome.rejected("INFERRED_STARS");
                var literal = new TreeSet<Integer>(); var m = STARS.matcher(VietnameseNumbers.normalizeGrammar(normalize(stars.span())));
                while (m.find()) literal.add(Integer.parseInt(m.group(1)));
                var proposed = new TreeSet<Integer>();
                for (var item : stars.value()) { if (!item.isIntegralNumber()) return Outcome.rejected("NUMBER_MISMATCH"); proposed.add(item.intValue()); }
                if (literal.isEmpty() || !literal.equals(proposed) || proposed.size() != stars.value().size()) return Outcome.rejected("NUMBER_MISMATCH");
                var array = JSON.createArrayNode(); proposed.forEach(array::add);
                patch.put("starRatings", new SearchCriteriaState.Slot(array, SearchCriteriaState.Origin.USER_PROVIDED));
            }
            // Prices: never inferred, exact VND amount from the span, explicit per-room-night scope, inclusive bound only.
            String priceRejection = prices(draft, maskedUtterance, sentence, patch);
            if (priceRejection != null) return Outcome.rejected(priceRejection);
            // Stay: dates are computed by code from the span; a model date must agree.
            // v6 (ADV6-011): a day phrase right after an accommodation noun may be the hotel's name; never read as the stay.
            if (draft.stay() != null && draft.stay().kind() == HybridExtraction.Kind.RELATIVE && RelativeDateResolver.dayRightAfter(sentence, ACCOMMODATION))
                return Outcome.rejected("DATE_IN_NAME");
            if (draft.stay() != null) {
                var stay = stay(draft.stay(), RelativeDateResolver.today(clock));
                if (stay == null) return Outcome.rejected("DATE_MISMATCH");
                var origin = stay.needsConfirmation() ? SearchCriteriaState.Origin.MODEL_PROPOSED : SearchCriteriaState.Origin.USER_PROVIDED;
                patch.put("checkIn", new SearchCriteriaState.Slot(JSON.getNodeFactory().textNode(stay.checkIn().toString()), origin));
                if (stay.checkOut() != null) patch.put("checkOut", new SearchCriteriaState.Slot(JSON.getNodeFactory().textNode(stay.checkOut().toString()), origin));
                else if (criteria.confirmed("checkOut") != null && criteria.slots().containsKey("checkOut")) patch.put("checkOut", criteria.slots().get("checkOut"));
            }
            if (patch.containsKey("cityName") && criteria.confirmed("hotelName") != null && !patch.containsKey("hotelName")
                    && !Objects.equals(criteria.confirmed("cityName"), patch.get("cityName").value())) return Outcome.rejected("HOTEL_CITY_CONFLICT");
        } catch (IllegalArgumentException | DateTimeException | ArithmeticException invalid) { return Outcome.rejected("INVALID_VALUE"); }
        // v5: last, so the more specific reasons above keep their codes; an otherwise valid draft never drops a number.
        // v6 (decision 08/12/2026, HOLD5-027): nor a date/time phrase, checked on the same uncovered text.
        var covered = covered(sentence, draft);
        if (unreportedNumber(sentence, covered)) return Outcome.rejected("UNREPORTED_NUMBER");
        if (unreportedDate(sentence, covered)) return Outcome.rejected(UNREPORTED_DATE);
        try { criteria.update(patch, clock); }
        catch (RuntimeException invalid) { return new Outcome(Kind.INVALID_CRITERIA, Map.of(), draft.intent(), List.of(), null, "CRITERIA_VALIDATOR", invalid, false); }
        var intent = draft.intent().question() ? HybridExtraction.Intent.REFINE : draft.intent();
        return new Outcome(Kind.ACCEPTED, patch, intent, List.of(), destination, "ACCEPTED", null, declined, draft.accommodationTypes(), draft.amenities());
    }
    /**
     * Phase 7: a type phrase made only of words the regex grammar already consumes as the search itself
     * ({@link VietnameseParser#FILLERS}: "khách sạn", "phòng", "chỗ") is not a type restriction; it is dropped.
     */
    private static HybridExtraction.Draft withoutGenericTypes(HybridExtraction.Draft draft) {
        if (draft.accommodationTypes().isEmpty()) return draft;
        var kept = draft.accommodationTypes().stream().filter(p -> {
            for (String token : normalize(p).split("[\\s.,/]+")) if (!token.isEmpty() && !VietnameseParser.FILLERS.contains(token)) return true;
            return false;
        }).toList();
        return kept.size() == draft.accommodationTypes().size() ? draft
                : new HybridExtraction.Draft(draft.action(), draft.intent(), draft.slots(), draft.stay(), draft.unsupported(), kept, draft.amenities());
    }
    private static List<String> catalogPhrases(HybridExtraction.Draft draft) {
        var all = new ArrayList<>(draft.accommodationTypes()); all.addAll(draft.amenities()); return all;
    }
    /** An accommodation-type phrase may be a bare accommodation noun ("resort"); that alone is its whole content. */
    private static boolean isAccommodationType(HybridExtraction.Draft draft, String phrase) { return draft.accommodationTypes().contains(phrase); }

    /** v5: positions of the (normalized) sentence inside a reported span (slot, stay, nights, unsupported or OTHER item). */
    private static boolean[] covered(String sentence, HybridExtraction.Draft draft) {
        var spans = new ArrayList<String>();
        for (var slot : draft.slots().values()) spans.add(normalize(slot.span()));
        if (draft.stay() != null) { spans.add(normalize(draft.stay().span())); if (draft.stay().nightsSpan() != null) spans.add(normalize(draft.stay().nightsSpan())); }
        for (var u : draft.unsupported()) spans.add(normalize(u.span()));
        for (String phrase : catalogPhrases(draft)) spans.add(normalize(phrase));
        var covered = new boolean[sentence.length()];
        for (String span : spans) {
            if (span.isEmpty()) continue;
            for (int at = sentence.indexOf(span); at >= 0; at = sentence.indexOf(span, at + 1)) Arrays.fill(covered, at, at + span.length(), true);
        }
        // v6: the per-night scope right after a price span ("2 triệu một đêm") belongs to that price, not to the stay.
        for (String field : List.of("minPrice", "maxPrice")) {
            var price = draft.slots().get(field);
            String span = price == null ? "" : normalize(price.span());
            if (span.isEmpty()) continue;
            for (int at = sentence.indexOf(span); at >= 0; at = sentence.indexOf(span, at + 1)) {
                int from = at + span.length();
                while (from < sentence.length() && (sentence.charAt(from) == ' ' || sentence.charAt(from) == ',')) from++;
                var scope = PER_NIGHT.matcher(sentence).region(from, sentence.length());
                if (scope.lookingAt()) Arrays.fill(covered, at, scope.end(), true);
            }
        }
        return covered;
    }
    /** v5: a digit of the sentence outside every reported span. */
    private static boolean unreportedNumber(String sentence, boolean[] covered) {
        var digits = DIGITS.matcher(sentence);
        while (digits.find()) for (int i = digits.start(); i < digits.end(); i++) if (!covered[i]) return true;
        return false;
    }
    /**
     * v6: a date/time phrase ({@link RelativeDateResolver#mentionsDate}, existing patterns only) in a stretch of the sentence
     * no reported span covers. Each uncovered stretch is checked on its own, so a phrase split by a span is not joined.
     */
    private static boolean unreportedDate(String sentence, boolean[] covered) {
        for (int start = 0; start < sentence.length(); ) {
            if (covered[start]) { start++; continue; }
            int end = start; while (end < sentence.length() && !covered[end]) end++;
            if (RelativeDateResolver.mentionsDate(sentence.substring(start, end))) return true;
            start = end;
        }
        return false;
    }
    private static boolean within(String span, String sentence) {
        String normalized = normalize(span);
        return !normalized.isEmpty() && sentence.contains(normalized);
    }
    private static boolean unsafe(String value) {
        return value.codePoints().anyMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.FORMAT || Character.getType(c) == Character.SURROGATE);
    }
    private static SearchCriteriaState.Slot slot(String value, boolean inferred) {
        return new SearchCriteriaState.Slot(JSON.getNodeFactory().textNode(value),
                inferred ? SearchCriteriaState.Origin.MODEL_PROPOSED : SearchCriteriaState.Origin.USER_PROVIDED);
    }
    /** Exactly one count for the field in the span, parsed by code. */
    private static int count(String field, String span) {
        if (field.equals("children") && NO_CHILDREN.matcher(span).find()) return 0;
        var m = (switch (field) { case "adults" -> ADULTS; case "children" -> CHILDREN; default -> ROOMS; }).matcher(span);
        if (!m.find()) return -1;
        int value = VietnameseNumbers.integer(m.group(1));
        return m.find() ? -1 : value;
    }
    /**
     * Price slots against the code rules; fills {@code patch} and returns null, or returns the rejection reason.
     * An approximate amount ("tầm 800k") is accepted when the approximate word is in the span or right before it and the
     * model value is the stated amount X; code then sets both bounds (X × 0.8, X × 1.2, rounded). An exact bound must carry
     * a direction word matching its field.
     */
    private static String prices(HybridExtraction.Draft draft, String maskedUtterance, String sentence, Map<String, SearchCriteriaState.Slot> patch) {
        var approximates = PriceExpressions.approximate(maskedUtterance);
        var fields = new LinkedHashMap<String, HybridExtraction.SlotDraft>();
        for (String field : List.of("minPrice", "maxPrice")) if (draft.slots().containsKey(field)) fields.put(field, draft.slots().get(field));
        if (fields.isEmpty()) { // a stated price is never silently dropped (v3: exact amounts too, e.g. after an empty-span slot was dropped)
            var stated = PriceExpressions.amounts(sentence);
            return approximates.isEmpty() && stated != null && stated.isEmpty() ? null : "UNREPORTED_PRICE";
        }
        if (PriceExpressions.hedgedDirection(maskedUtterance)) return "PRICE_CONFLICT"; // v3: "tầm trên X" is neither a range nor a bound
        PriceExpressions.Approximate approximate = null;
        boolean exact = false, range = false;
        for (var entry : fields.entrySet()) {
            var draftSlot = entry.getValue();
            String span = normalize(draftSlot.span());
            if (draftSlot.inferred()) return "INFERRED_PRICE";
            String phrase = PriceExpressions.phrase(span, sentence);
            if (!PER_NIGHT.matcher(sentence).find()) return "PRICE_SCOPE";
            var value = draftSlot.value().decimalValue();
            var near = approximateFor(span, sentence, approximates);
            if (near != null) {
                if (near.amount().compareTo(value) != 0) return "NUMBER_MISMATCH"; // the model never picks a bound itself
                if (approximate != null && approximate.amount().compareTo(near.amount()) != 0) return "PRICE_CONFLICT";
                approximate = near;
                continue;
            }
            exact = true;
            var direction = PriceExpressions.direction(phrase);
            switch (direction) {
                case MIN, MAX, BELOW -> {
                    // Decision 08/12/2026 (v4): "dưới X/đêm" is maxPrice X, like "tối đa X". "không dưới X" is never an upper
                    // bound, and the separate "giá tham khảo dưới X" feature keeps its own (regex) rule.
                    if (direction == PriceExpressions.Direction.BELOW) {
                        if (sentence.contains("gia tham khao")) return "PRICE_SCOPE";
                        if (PriceExpressions.negatedBelow(sentence)) return "PRICE_DIRECTION";
                    }
                    if (!entry.getKey().equals(direction == PriceExpressions.Direction.MIN ? "minPrice" : "maxPrice")) return "PRICE_DIRECTION";
                    var amount = PriceExpressions.money(span);
                    if (amount == null || amount.compareTo(value) != 0) return "NUMBER_MISMATCH";
                    patch.put(entry.getKey(), new SearchCriteriaState.Slot(JSON.getNodeFactory().numberNode(amount), SearchCriteriaState.Origin.USER_PROVIDED));
                }
                case RANGE -> {
                    var amounts = PriceExpressions.amounts(phrase);
                    var amount = amounts.get(entry.getKey().equals("minPrice") ? 0 : 1);
                    if (amount.compareTo(value) != 0) return "NUMBER_MISMATCH";
                    range = true;
                    patch.put(entry.getKey(), new SearchCriteriaState.Slot(JSON.getNodeFactory().numberNode(amount), SearchCriteriaState.Origin.USER_PROVIDED));
                }
                default -> { return "PRICE_DIRECTION"; }
            }
        }
        for (String key : List.of("minPrice", "maxPrice")) if (patch.containsKey(key) && patch.get(key).value().decimalValue().signum() <= 0) return NON_POSITIVE_PRICE;
        if (approximate != null) {
            if (exact || approximates.size() != 1) return "PRICE_CONFLICT";
            var bounds = approximate.range();
            patch.put("minPrice", new SearchCriteriaState.Slot(JSON.getNodeFactory().numberNode(bounds.min()), SearchCriteriaState.Origin.USER_PROVIDED));
            patch.put("maxPrice", new SearchCriteriaState.Slot(JSON.getNodeFactory().numberNode(bounds.max()), SearchCriteriaState.Origin.USER_PROVIDED));
            return null;
        }
        if (!approximates.isEmpty()) return "PRICE_CONFLICT";
        if (range && fields.size() != 2) return "PRICE_DIRECTION"; // "từ X đến Y" is both bounds or nothing
        return null;
    }
    /** The approximate price whose word is inside the span, or stands right before a span that starts at its amount. */
    private static PriceExpressions.Approximate approximateFor(String span, String sentence, List<PriceExpressions.Approximate> all) {
        for (var candidate : all) {
            String phrase = normalize(candidate.phrase()), amount = normalize(candidate.amountText()), word = normalize(candidate.word());
            if (span.contains(phrase)) return candidate;
            if (span.startsWith(amount) && sentence.contains(word + " " + span)) return candidate;
        }
        return null;
    }
    /** hotelName is only a name right after an accommodation noun (optionally "tên"), no place preposition between. */
    static boolean hotelNamePosition(String value, String sentence) {
        String name = normalize(value);
        var leading = LEADING_ACCOMMODATION.matcher(name);
        if (leading.find()) name = name.substring(leading.end());
        if (name.isBlank()) return false;
        return Pattern.compile("(?<![a-z])(?:" + ACCOMMODATION + ")(?: ten)? " + Pattern.quote(name) + "(?![a-z])").matcher(sentence).find();
    }
    /** The span plus a group phrase right after it in the sentence ("hai" → "hai vo chong"); the span itself otherwise. */
    static String peoplePhrase(String span, String sentence) {
        int at = sentence.indexOf(span);
        if (at < 0 || PEOPLE.matcher(span).find()) return span;
        var next = PEOPLE.matcher(sentence.substring(at + span.length()).stripLeading());
        return next.lookingAt() ? span + " " + next.group() : span;
    }
    /**
     * v4: the span holds only words without filter content of their own. Deliberately NOT "the span lies inside another
     * slot's span": a model could then hide a real amenity inside a wide cityName/price span ("Đà Nẵng có ban công") and
     * the amenity would be dropped silently.
     */
    static boolean noFilterContent(String span) {
        for (String token : NO_FILTER_CONTENT.matcher(span).replaceAll(" ").split("[\\s.,/]+"))
            if (!token.isEmpty() && !VietnameseParser.FILLERS.contains(token)) return false;
        return true;
    }
    private static boolean maskedPiiOnly(String span) {
        if (!span.contains(PiiRedactor.PHONE_MASK) && !span.contains(PiiRedactor.EMAIL_MASK)) return false;
        for (String token : normalize(span).split("[\\s.,]+")) if (!token.isEmpty() && !PII_WORDS.contains(token)) return false;
        return true;
    }
    private static RelativeDateResolver.Stay stay(HybridExtraction.StayDraft draft, LocalDate today) {
        String span = normalize(draft.span());
        Optional<RelativeDateResolver.Stay> computed;
        if (draft.kind() == HybridExtraction.Kind.RELATIVE) {
            if (!RelativeDateResolver.expresses(draft.relative(), draft.days(), span)) return null;
            computed = RelativeDateResolver.relative(draft.relative(), draft.days(), today);
        } else computed = RelativeDateResolver.absolute(span, today);
        if (computed.isEmpty()) return null;
        var stay = computed.get();
        if (draft.nights() != null) {
            var stated = RelativeDateResolver.nights(normalize(draft.nightsSpan()));
            if (stated.isEmpty() || stated.getAsInt() != draft.nights()) return null;
            var withNights = stay.withNights(draft.nights());
            if (stay.checkOut() != null && !stay.checkOut().equals(withNights.checkOut())) return null;
            stay = withNights;
        }
        if (draft.checkIn() != null && !draft.checkIn().equals(stay.checkIn())) return null;
        if (draft.checkOut() != null && !draft.checkOut().equals(stay.checkOut())) return null;
        return stay;
    }
}
