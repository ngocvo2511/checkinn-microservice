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
    /** v4-r3: RESET = start again with nothing else; COMPARE = two result items to compare, with nothing else. */
    public enum Kind { ACCEPTED, UNSUPPORTED, CLARIFY, REJECTED, INVALID_CRITERIA, QUESTION, RESET, COMPARE }
    /**
     * v4-r3 references, checked against the sentence only: an ORDINAL's number is read back from its span. The orchestrator maps
     * them to the result cards held in the conversation state (never to an identifier the model wrote).
     * @param retainSelection a stay-date change of the selected item ("đổi ngày cho phòng này"): keep the selection, re-check
     */
    public record Refs(HybridExtraction.ItemRef target, List<HybridExtraction.ItemRef> compare, boolean retainSelection) {
        public Refs { compare = compare == null ? List.of() : List.copyOf(compare); }
    }
    /**
     * @param destinationToResolve non-null when the accepted cityName is not a reviewed label and must be resolved through A06
     * @param reason short code for metrics/tests (never shown to users)
     * @param preferences wishes with no exact filter, in the words of the masked sentence; they order the search results
     * @param declinedAction v5: the draft also asked for an action the agent cannot perform (send/save the results); the
     *                       criteria are still applied and the answer says the action was not performed
     */
    public record Outcome(Kind kind, Map<String, SearchCriteriaState.Slot> patch, HybridExtraction.Intent intent,
                          List<HybridExtraction.UnsupportedCategory> unsupported, String destinationToResolve,
                          String reason, RuntimeException invalid, boolean declinedAction,
                          List<String> accommodationTypes, List<String> amenities, List<String> unsupportedParts, Refs refs, List<String> preferences) {
        public Outcome { preferences = List.copyOf(preferences); patch = Map.copyOf(patch); unsupported = List.copyOf(unsupported); accommodationTypes = List.copyOf(accommodationTypes); amenities = List.copyOf(amenities); unsupportedParts = List.copyOf(unsupportedParts); }
        /** Without preference search: no wishes. */
        public Outcome(Kind kind, Map<String, SearchCriteriaState.Slot> patch, HybridExtraction.Intent intent,
                       List<HybridExtraction.UnsupportedCategory> unsupported, String destinationToResolve,
                       String reason, RuntimeException invalid, boolean declinedAction,
                       List<String> accommodationTypes, List<String> amenities, List<String> unsupportedParts, Refs refs) {
            this(kind, patch, intent, unsupported, destinationToResolve, reason, invalid, declinedAction, accommodationTypes, amenities, unsupportedParts, refs, List.of());
        }
        /** v4 shape: no v4-r3 references. */
        public Outcome(Kind kind, Map<String, SearchCriteriaState.Slot> patch, HybridExtraction.Intent intent,
                       List<HybridExtraction.UnsupportedCategory> unsupported, String destinationToResolve,
                       String reason, RuntimeException invalid, boolean declinedAction,
                       List<String> accommodationTypes, List<String> amenities, List<String> unsupportedParts) {
            this(kind, patch, intent, unsupported, destinationToResolve, reason, invalid, declinedAction, accommodationTypes, amenities, unsupportedParts, null);
        }
        /** v3 shape: no partial-apply spans. */
        public Outcome(Kind kind, Map<String, SearchCriteriaState.Slot> patch, HybridExtraction.Intent intent,
                       List<HybridExtraction.UnsupportedCategory> unsupported, String destinationToResolve,
                       String reason, RuntimeException invalid, boolean declinedAction,
                       List<String> accommodationTypes, List<String> amenities) {
            this(kind, patch, intent, unsupported, destinationToResolve, reason, invalid, declinedAction, accommodationTypes, amenities, List.of());
        }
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
    private static final Pattern ADULTS = VietnameseNumbers.counted("nguoi lon");
    private static final Pattern CHILDREN = VietnameseNumbers.counted("(?:tre em|tre nho|be|chau)");
    private static final Pattern NO_CHILDREN = Pattern.compile("(?<![a-z])khong (?:co )?(?:tre em|tre nho|be|chau)(?![a-z])");
    private static final Pattern ROOMS = VietnameseNumbers.counted("phong");
    /**
     * Phrases that imply adults only; generic "N người" (may include children) is never inferred. v3 (decision 08/12/2026):
     * "một mình" / "mình tôi" = adults 1, a proposal like "hai vợ chồng" = 2.
     */
    private static final Pattern PEOPLE = NluVocabulary.wholePhrase(NluVocabulary.REVIEWED.guestGroups());
    private static final Pattern ALONE = NluVocabulary.wholePhrase(NluVocabulary.REVIEWED.soloGuests());
    private static final Pattern GENERIC_PEOPLE = VietnameseNumbers.counted("nguoi(?! lon)");
    private static final Pattern STARS = Pattern.compile("(?<![0-9])([1-5]) sao(?![a-z])");
    /**
     * Constraints the regex grammar already knows are unsupported (or negations it will not reinterpret). A draft must
     * list each occurrence under {@code unsupported}; a model that silently drops one is rejected, never half-applied.
     * v3: OTHER is ignored, so a hotel attribute must stay reported. {@code reportedWords} (and the position words, shared with
     * DISTANCE_RELATION since v5) match as whole phrases, {@code reportedFragments} anywhere. Not the same list as
     * {@code unsupportedCriteria} of the grammar.
     */
    private static final Pattern KNOWN_UNSUPPORTED = Pattern.compile(NluVocabulary.wholePhrase(NluVocabulary.join(NluVocabulary.REVIEWED.positionWords(),
            NluVocabulary.REVIEWED.reportedWords())).pattern() + "|" + String.join("|", NluVocabulary.REVIEWED.reportedFragments()));
    /**
     * v5 (live-eval v4 §5, HOLD4-018/020): a DISTANCE item must hold a distance or relative-position word (closed set) or a
     * measured distance ("2 km", "500m", "5 phút"). Without one ("khu", "Đồi Thông Gió") it is a place name, not a constraint
     * the search lacks. A false match only keeps the item (UNSUPPORTED, the safe side); "ngay" also reads "ngày".
     */
    private static final Pattern DISTANCE_RELATION = Pattern.compile(NluVocabulary.wholePhrase(NluVocabulary.join(NluVocabulary.REVIEWED.positionWords(),
            NluVocabulary.REVIEWED.distanceWords())).pattern() + "|[0-9] ?(?:km|m|met)(?![a-z])");
    private static final Pattern PER_NIGHT = Pattern.compile("moi dem|/ ?dem|(?:1|mot) dem|moi phong moi dem|/phong/dem|mot phong mot dem");
    /** Accommodation nouns a hotel name must directly follow (an optional "tên" allowed), with no place preposition between. */
    static final String ACCOMMODATION = String.join("|", NluVocabulary.REVIEWED.accommodationNouns());
    private static final Pattern LEADING_ACCOMMODATION = Pattern.compile("^(?:" + ACCOMMODATION + ")(?: ten)? ");
    /**
     * v4: words with no filter content of their own — an accommodation noun, a per-night scope phrase, "còn phòng"; the
     * remaining words must be ones the regex grammar already consumes as carrying no constraint ({@link VietnameseParser#FILLERS}).
     */
    private static final Pattern NO_FILTER_CONTENT = Pattern.compile("(?<![a-z])(?:" + ACCOMMODATION + "|con phong)(?![a-z])|" + PER_NIGHT.pattern());
    /** Words that may surround a masked phone/e-mail in a span the model reported as unsupported (PII is not a search constraint). */
    private static final Set<String> PII_WORDS = Set.copyOf(NluVocabulary.REVIEWED.contactWords());

    /** v5: rejection reason for a zero/negative price; the orchestrator asks the budget again when the sentence states an amount. */
    public static final String NON_POSITIVE_PRICE = "NON_POSITIVE_PRICE";
    /** v5 decision 1: an OTHER item holding a date/time phrase or a number; the orchestrator asks that again. */
    public static final String OTHER_DATE_OR_NUMBER = "OTHER_DATE_OR_NUMBER";
    /** v6 decision 1: a date/time phrase of the sentence outside every reported span; the orchestrator asks the dates again. */
    public static final String UNREPORTED_DATE = "UNREPORTED_DATE";
    private static final Pattern DIGITS = Pattern.compile("[0-9]+");
    /** v4: a relative change needs a value the criteria already hold ("thêm 1 đêm" without dates); the sentence is asked again. */
    public static final String BASE_MISSING = "BASE_MISSING";
    /** v4-r3 reason of the EXISTING_BOOKING outcome: nothing applied; the orchestrator answers like the preflight refusal. */
    public static final String EXISTING_BOOKING = "EXISTING_BOOKING";
    // ---- contract v4 (phase 10 step 2). Group A only: these read numbers, dates, money and direction/negation words back from
    // a span the model reported; they never decide what a sentence means (the model classifies, code computes).
    /** A correction span must hold a negation of the old value (closed set from decision 2026-12-15: chứ không phải, không phải, nhầm, sai). */
    private static final Pattern CORRECTION_WORD = Pattern.compile("(?<![a-z])(?:khong|nham|sai)(?![a-z])");
    /** "N sao trở lên" / "từ N sao" / "ít nhất N sao": the lower-bound word of a star floor. */
    private static final Pattern STARS_FLOOR = Pattern.compile("(?<![a-z])(?:tro len|tu|it nhat|toi thieu|tren)(?![a-z])");
    /** "X-Y triệu", "từ X đến/tới Y nghìn": a bare first amount takes the unit of the second. */
    private static final Pattern SHARED_UNIT_RANGE = Pattern.compile("(?<![0-9.,])([0-9]{1,9}(?:[.,][0-9]{1,3})?) ?(trieu|tr|nghin|ngan|k)? ?(?:-|–|den|toi(?! da)) ?([0-9]{1,9}(?:[.,][0-9]{1,3})?) ?(trieu|tr|nghin|ngan|k)(?![a-z])");
    /** A bare count ("3") in a corrected occupancy ("không phải 2 người lớn mà là 3"). */
    private static final Pattern BARE_COUNT = Pattern.compile("^(?:ma la |la )?([0-9]{1,2})(?: thoi)?$");
    private ExtractionValidator() {}

    /** Normalized comparison form shared by sentence and spans (accentless, lower case, quotes/brackets removed). */
    static String normalize(String text) {
        return VietnameseParser.normalize(text).replaceAll("[\"“”‘’'!?;:()\\[\\]]", " ").replaceAll("\\s+", " ").strip();
    }

    /**
     * Reported parts that may order a search instead of being refused: AMENITY and DISTANCE only. {@code OTHER} (trip purpose, time
     * phrase) keeps the rule it has without preference search, as do sort, actions, questions, comparisons and resets.
     */
    private static List<HybridExtraction.Unsupported> wishes(HybridExtraction.Draft draft, List<HybridExtraction.Unsupported> items, String maskedUtterance) {
        var v4 = draft.v4();
        if (v4 == null || draft.intent().question() || draft.action() == HybridExtraction.Action.RESET || v4.target() != null || !v4.compare().isEmpty()) return List.of();
        if (!content(draft) && items.stream().anyMatch(u -> u.category() == HybridExtraction.UnsupportedCategory.WRITE_ACTION)) return List.of();
        return items.stream().filter(u -> (u.category() == HybridExtraction.UnsupportedCategory.AMENITY
                || u.category() == HybridExtraction.UnsupportedCategory.DISTANCE) && wish(u.span(), maskedUtterance)).toList();
    }
    /**
     * Wishes of a draft that applied nothing, so the answer can say they were not used. The rest of such a draft may be wrong, so
     * each wish must stand in the sentence by itself.
     */
    public static List<String> unusedWishes(HybridExtraction.Draft draft, String maskedUtterance) {
        if (draft.unsupported().stream().anyMatch(u -> u.category() == HybridExtraction.UnsupportedCategory.EXISTING_BOOKING)) return List.of();
        draft = withHotelAttributes(draft, hotelAttributes(maskedUtterance));
        String sentence = normalize(maskedUtterance);
        var items = draft.unsupported().stream().filter(u -> {
            String span = normalize(u.span());
            return u.category() == HybridExtraction.UnsupportedCategory.WRITE_ACTION || sentence.contains(span) && !maskedPiiOnly(u.span()) && !noFilterContent(span)
                    && (u.category() != HybridExtraction.UnsupportedCategory.DISTANCE || DISTANCE_RELATION.matcher(span).find());
        }).toList();
        return wishes(withoutGenericTypes(draft), items, maskedUtterance).stream().map(u -> u.span().strip()).distinct().toList();
    }
    /**
     * Words that always describe the hotel ({@code hotelAttributes}) and are asked for in this sentence. The model sometimes takes
     * "cho mang theo thú cưng" for the purpose of the trip (OTHER), which is ignored, or leaves it out.
     */
    static List<String> hotelAttributes(String maskedUtterance) {
        String text = comparable(maskedUtterance);
        return NluVocabulary.REVIEWED.hotelAttributes().stream().filter(attribute -> {
            String phrase = PriceExpressions.accented(text) ? attribute : normalize(attribute);
            for (int at = text.indexOf(phrase); at >= 0; at = text.indexOf(phrase, at + 1))
                if (wholeWords(text, at, at + phrase.length()) && !refusedNear(text.substring(0, at))) return true;
            return false;
        }).toList();
    }
    /** "không mang theo thú cưng", "ko cần chỗ cho thú cưng": the guest does not ask for it. */
    private static boolean refusedNear(String before) {
        String clause = before.substring(Math.max(Math.max(before.lastIndexOf(','), before.lastIndexOf('.')), Math.max(before.lastIndexOf('?'), before.lastIndexOf('\n'))) + 1);
        var words = Collections.list(new StringTokenizer(clause, WORD_SPACE));
        return words.subList(Math.max(0, words.size() - REFUSAL_REACH), words.size()).stream()
                .anyMatch(word -> NluVocabulary.REVIEWED.refusalWords().contains((String) word));
    }
    private static final int REFUSAL_REACH = 4;
    private static String comparable(String text) { return java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFC).toLowerCase(Locale.ROOT); }
    private static boolean holds(String span, String attribute) { return normalize(span).contains(normalize(attribute)); }
    private static boolean wholeWords(String text, int from, int to) {
        return (from == 0 || !Character.isLetterOrDigit(text.charAt(from - 1))) && (to == text.length() || !Character.isLetterOrDigit(text.charAt(to)));
    }
    /** An OTHER item that names such a word is a property of the hotel, whatever the model called it. */
    private static HybridExtraction.Draft withHotelAttributes(HybridExtraction.Draft draft, List<String> attributes) {
        if (attributes.isEmpty()) return draft;
        var items = draft.unsupported().stream().map(u -> u.category() == HybridExtraction.UnsupportedCategory.OTHER
                && attributes.stream().anyMatch(attribute -> holds(u.span(), attribute))
                ? new HybridExtraction.Unsupported(u.span(), HybridExtraction.UnsupportedCategory.AMENITY) : u).toList();
        return new HybridExtraction.Draft(draft.action(), draft.intent(), draft.slots(), draft.stay(), items, draft.accommodationTypes(), draft.amenities(), draft.v4());
    }
    /** "không cần" right before the wish: a refusal word, then only words that may stand between it and what is refused. */
    static boolean endsRefused(String before) {
        var words = new StringTokenizer(before.stripTrailing().toLowerCase(Locale.ROOT), WORD_SPACE);
        boolean refused = false;
        while (words.hasMoreTokens()) {
            String word = words.nextToken();
            if (!refused || !NluVocabulary.REVIEWED.refusalLinks().contains(word)) refused = NluVocabulary.REVIEWED.refusalWords().contains(lastLetters(word));
        }
        return refused;
    }
    /** The wish itself starts with a refusal: "không cần gần biển". "không ồn" and "không khí trong lành" are wishes. */
    static boolean startsRefused(String wish) {
        var words = new StringTokenizer(wish.toLowerCase(Locale.ROOT), WORD_SPACE);
        if (words.countTokens() < 2 || !NluVocabulary.REVIEWED.refusalWords().contains(words.nextToken())) return false;
        String next = firstLetters(words.nextToken());
        return NluVocabulary.REVIEWED.refusalLinks().contains(next) || NluVocabulary.REVIEWED.refusedPositions().contains(next);
    }
    private static final String WORD_SPACE = " \t\n\u000B\f\r";
    private static String firstLetters(String word) {
        int end = 0;
        while (end < word.length() && Character.isLetter(word.codePointAt(end))) end += Character.charCount(word.codePointAt(end));
        return word.substring(0, end);
    }
    private static String lastLetters(String word) {
        int start = word.length();
        while (start > 0 && Character.isLetter(word.codePointBefore(start))) start -= Character.charCount(word.codePointBefore(start));
        return word.substring(start);
    }
    /** An order by meaning cannot honour a measured distance, a date or a refusal ("không cần gần biển"); masked contact data is never searched. */
    public static boolean wish(String span, String maskedUtterance) {
        String text = span.strip();
        if (text.length() < 2 || text.contains(PiiRedactor.PHONE_MASK) || text.contains(PiiRedactor.EMAIL_MASK)
                || DIGITS.matcher(text).find() || RelativeDateResolver.mentionsDate(normalize(text)) || startsRefused(text)) return false;
        int at = maskedUtterance.toLowerCase(Locale.ROOT).indexOf(text.toLowerCase(Locale.ROOT));
        return at < 0 || !endsRefused(maskedUtterance.substring(0, at));
    }

    /** True when the sentence does not say that a price is per night. */
    public static boolean missingPerNight(String maskedUtterance) {
        return !PER_NIGHT.matcher(normalize(maskedUtterance)).find();
    }
    public static Outcome validate(HybridExtraction.Draft draft, String maskedUtterance, SearchCriteriaState criteria, Clock clock) {
        return validate(draft, maskedUtterance, criteria, clock, false);
    }
    /**
     * The rest of a draft whose price is unclear only because it does not say "per night" ({@link PriceQuestion#open}): the draft
     * without its price, held to every check against the sentence without the words of that price. Another amount left in the
     * sentence rejects it.
     */
    public static Outcome validateWithoutPrice(HybridExtraction.Draft draft, String maskedUtterance, SearchCriteriaState criteria, Clock clock, boolean preferenceSearch) {
        var price = draft.v4() == null ? null : draft.v4().price();
        int at = price == null ? -1 : maskedUtterance.indexOf(price.span());
        if (at < 0) return Outcome.rejected("PRICE_SCOPE");
        var v4 = draft.v4();
        var rest = new HybridExtraction.Draft(draft.action(), draft.intent(), draft.slots(), draft.stay(), draft.unsupported(), draft.accommodationTypes(), draft.amenities(),
                new HybridExtraction.V4(null, v4.starsAtLeast(), v4.starsAtLeastSpan(), v4.operations(), v4.corrections(), v4.target(), v4.compare(), v4.resetSpan()));
        return validate(rest, maskedUtterance.substring(0, at) + " , " + maskedUtterance.substring(at + price.span().length()), criteria, clock, preferenceSearch);
    }
    /** The draft only takes the price away, and the sentence holds no number, date or known place the draft left out. */
    public static boolean onlyRemovesPrice(HybridExtraction.Draft draft, String maskedUtterance) {
        var v4 = draft.v4();
        String sentence = normalize(maskedUtterance);
        return v4 != null && draft.action() == HybridExtraction.Action.CRITERIA && !draft.intent().question() && draft.slots().isEmpty() && draft.stay() == null
                && !draft.catalogPhrases() && !v4.references() && v4.price() == null && v4.starsAtLeast() == null && v4.operations().size() == 1
                && v4.operations().getFirst().op() == HybridExtraction.Op.REMOVE && v4.operations().getFirst().field().equals("price")
                && sentence.contains(normalize(v4.operations().getFirst().span()))
                && draft.unsupported().stream().allMatch(u -> u.category() == HybridExtraction.UnsupportedCategory.OTHER)
                && !DIGITS.matcher(VietnameseNumbers.normalizeGrammar(sentence)).find() && !RelativeDateResolver.mentionsDate(sentence) && !unreportedDestination(sentence, draft);
    }
    /** @param preferenceSearch false keeps every outcome as it was before wishes could order a search */
    public static Outcome validate(HybridExtraction.Draft draft, String maskedUtterance, SearchCriteriaState criteria, Clock clock, boolean preferenceSearch) {
        String sentence = normalize(maskedUtterance);
        var attributes = hotelAttributes(maskedUtterance);
        draft = withHotelAttributes(withoutGenericTypes(draft), attributes);
        // Spans first: anything not literally in the sentence makes the whole draft untrustworthy.
        var spans = ReportedSpans.of(draft);
        if (!allWithin(spans, EnumSet.of(ReportedSpans.Source.UNSUPPORTED), sentence)) return Outcome.rejected("SPAN_NOT_IN_SENTENCE");
        // v4-r3 (HOLD4-064): a sentence about a booking the user already made (cancel/change/view it) applies nothing at all: its
        // city, dates or hotel describe that booking, not a new search. Answered like a preflight refusal (booking buttons only).
        if (draft.v4() != null && draft.unsupported().stream().anyMatch(u -> u.category() == HybridExtraction.UnsupportedCategory.EXISTING_BOOKING))
            return new Outcome(Kind.UNSUPPORTED, Map.of(), draft.intent(), List.of(HybridExtraction.UnsupportedCategory.EXISTING_BOOKING), null, EXISTING_BOOKING, null, false);
        // A masked phone number / e-mail is not a search constraint: an "unsupported" item that is only that is ignored,
        // so the rest of the sentence is still read. Any other word in the span keeps the item (and the atomic rule).
        // v3 (decision 08/12/2026): OTHER = trip purpose/inspiration ("hóng mát", "nghỉ dưỡng") is ignored entirely, never
        // reported. A hotel attribute or place the model mislabels as OTHER is still caught by KNOWN_UNSUPPORTED below.
        var unsupportedItems = draft.unsupported().stream()
                .filter(u -> !maskedPiiOnly(u.span()) && u.category() != HybridExtraction.UnsupportedCategory.OTHER).toList();
        // Slots, stay, catalog phrases (v3, they never carry a code) and every v4 span; recentTurns never provide a span.
        if (!allWithin(spans, ReportedSpans.READ, sentence)) return Outcome.rejected("SPAN_NOT_IN_SENTENCE");
        for (String phrase : catalogPhrases(draft)) if (noFilterContent(normalize(phrase)) && !isAccommodationType(draft, phrase))
            return Outcome.rejected("SPAN_NOT_IN_SENTENCE");
        boolean v4 = draft.v4() != null;
        var written = v4 ? SentenceNumbers.of(maskedUtterance, sentence) : null;
        if (v4) {
            // A correction without a negation ("Thôi nâng lên", "Nhóm mình thành") corrects nothing: it is ignored next to a value, and
            // its text counts as not reported, so what it holds is asked like any other text the draft leaves out.
            var ignored = draft.v4().corrections().stream().filter(correction -> !CORRECTION_WORD.matcher(normalize(correction)).find()).toList();
            if (!ignored.isEmpty()) {
                if (!content(draft)) return Outcome.rejected("CORRECTION_WITHOUT_NEGATION");
                draft = withoutCorrections(draft, ignored);
                spans = ReportedSpans.of(draft);
                var reportedText = covered(sentence, spans, true);
                // Stricter than the checks below, which let "một phòng" and a number without a noun pass: here it may be the new value.
                for (String correction : ignored) {
                    if (written.numberLeftIn(normalize(correction), reportedText)) return Outcome.rejected("UNREPORTED_NUMBER");
                    if (nameLeftIn(correction, maskedUtterance, spans)) return Outcome.rejected("UNREPORTED_DESTINATION");
                }
            }
            if (!draft.v4().corrections().isEmpty() && draft.slots().isEmpty() && draft.stay() == null && !draft.v4Content() && !draft.catalogPhrases())
                return Outcome.rejected("CORRECTION_WITHOUT_VALUE");
        }
        // v4-r4 (ADV10H3-042, ADV10H3-105): a question about a hotel, room or policy never carries search criteria. A facility,
        // price, star rating, place or type inside it is what is asked about, not a filter, so it is neither applied nor
        // refused. Only AVAILABILITY keeps its stay and occupancy (the stay-change recheck of the selected room, as on the
        // regex path). A question next to a booking, cancel or payment action applies nothing and is answered like the
        // preflight refusal. Uncovered numbers/dates are still judged on everything the model reported.
        final var reported = draft;
        if (draft.intent().question()) {
            if (draft.unsupported().stream().anyMatch(u -> u.category() == HybridExtraction.UnsupportedCategory.WRITE_ACTION))
                return new Outcome(Kind.UNSUPPORTED, Map.of(), draft.intent(), List.of(HybridExtraction.UnsupportedCategory.EXISTING_BOOKING), null, EXISTING_BOOKING, null, false);
            // Check the original draft before questionOnly strips filters. A card READ can now change selection.
            if (v4 && draft.v4().target() != null && draft.v4().target().kind() != HybridExtraction.RefKind.SELECTED
                    && (content(draft) || draft.action() != HybridExtraction.Action.CRITERIA || !draft.v4().compare().isEmpty()
                    || draft.v4().resetSpan() != null || unreportedDestination(sentence, draft)
                    || !singleHotelReference(sentence, draft.v4().target()))) return Outcome.rejected("AMBIGUOUS_TARGET");
            draft = questionOnly(draft);
            unsupportedItems = List.of();
        }
        // v5 (decision 08/12/2026, HOLD4-012): an OTHER item is ignored only as a pure trip purpose. One that holds a date/time
        // phrase or a number ("cuối tuần sau", "mùng 2 Tết", "5 năm") is asked again, unless a validated slot or the stay
        // already reads that same text. Likewise a number the draft leaves outside every span is never dropped (see below).
        var read = spans.texts(ReportedSpans.READ).toList(); // a question has no unsupported item left here (questionOnly)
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
        if (v4 && draft.v4().price() != null && draft.v4().price().amounts().stream().anyMatch(a -> a.signum() <= 0)) return Outcome.rejected(NON_POSITIVE_PRICE);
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
                draft = v4 ? new HybridExtraction.Draft(draft.action(), draft.intent(), slots, draft.stay(), draft.unsupported(),
                        draft.accommodationTypes(), draft.amenities(), draft.v4())
                        : new HybridExtraction.Draft(draft.action(), draft.intent(), slots, draft.stay(), draft.unsupported());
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
        // v4 (decision 2026-12-15): a question about the selected target with nothing else in the draft adds no criterion, so a
        // facility word inside it ("chỗ đó có hồ bơi không") drops nothing; it is answered as the question (checks below).
        boolean v4Question = v4 && draft.intent().question() && unsupportedItems.isEmpty() && !content(draft);
        var known = KNOWN_UNSUPPORTED.matcher(sentence);
        while (known.find() && !v4Question) {
            String constraint = known.group();
            // Phase 7: a v3 amenity/type phrase reports the constraint too (it is mapped to the catalog or asked, never dropped).
            // v4: a correction span negates an old value ("chứ không phải Huế"); its words are not a constraint.
            // v4-r4: in a question the reported (not applied) parts count as reported.
            var reportedItems = reported.intent().question() ? reported.unsupported() : unsupportedItems;
            if (reportedItems.stream().noneMatch(u -> normalize(u.span()).contains(constraint))
                    && catalogPhrases(reported.intent().question() ? reported : draft).stream().noneMatch(p -> normalize(p).contains(constraint))
                    && (!v4 || draft.v4().corrections().stream().noneMatch(c -> normalize(c).contains(constraint)))) return Outcome.rejected("UNREPORTED_CONSTRAINT");
        }
        if (!v4Question && !attributes.isEmpty()) {
            var reportedItems = reported.intent().question() ? reported.unsupported() : unsupportedItems;
            var catalog = catalogPhrases(reported.intent().question() ? reported : draft);
            var leftOut = attributes.stream().filter(attribute -> reportedItems.stream().noneMatch(u -> holds(u.span(), attribute))
                    && catalog.stream().noneMatch(p -> holds(p, attribute))).toList();
            // The words are a closed list and stand in the sentence, so they may order the search; without that they are asked again.
            boolean orders = preferenceSearch && v4 && !draft.intent().question() && draft.action() == HybridExtraction.Action.CRITERIA
                    && draft.v4().target() == null && draft.v4().compare().isEmpty();
            if (!leftOut.isEmpty() && !orders) return Outcome.rejected("UNREPORTED_CONSTRAINT");
            var items = new ArrayList<>(unsupportedItems);
            leftOut.forEach(attribute -> items.add(new HybridExtraction.Unsupported(attribute, HybridExtraction.UnsupportedCategory.AMENITY)));
            unsupportedItems = List.copyOf(items);
        }
        // Same rule as the regex grammar: generic people are ambiguous; the whole sentence is asked again.
        String numbers = v4 ? PriceText.of(maskedUtterance).numbers() : sentence;
        if (GENERIC_PEOPLE.matcher(VietnameseNumbers.normalizeGrammar(numbers)).find()) return Outcome.rejected("AMBIGUOUS_PEOPLE");
        // v3: a draft that reports the same price words both as a price slot and as an unsupported constraint ("giá dưới
        // 1 triệu mỗi đêm" as AMENITY, ADV1-014) contradicts itself; it is asked again, neither applied nor refused.
        // A write action keeps its atomic refusal.
        for (var u : unsupportedItems) {
            if (u.category() == HybridExtraction.UnsupportedCategory.WRITE_ACTION) continue;
            String span = normalize(u.span());
            // v4 (ADV3-009): a price is a supported criterion, so an "unsupported" span holding an amount and no known
            // unsupported word ("tầm 1 triệu/đêm", "nhưng tối đa 900k") is the same contradiction: asked again.
            var amounts = PriceExpressions.amounts(v4 ? normalize(PriceExpressions.withoutApproximateWord(u.span())) : span);
            if (amounts != null && !amounts.isEmpty() && !KNOWN_UNSUPPORTED.matcher(span).find()) return Outcome.rejected("SELF_CONTRADICTION");
            for (var key : List.of("minPrice", "maxPrice")) {
                var slot = draft.slots().get(key);
                if (slot == null || slot.span() == null) continue;
                String price = normalize(slot.span());
                if (span.contains(price) && PriceExpressions.money(price) != null) return Outcome.rejected("SELF_CONTRADICTION");
            }
        }
        // v4 (decision 2026-12-15): AMENITY/DISTANCE/SORT no longer refuse the whole sentence. The supported part is validated
        // as usual and the answer must name every unsupported part; a write action next to criteria is declined as in v5.
        // With nothing supported left, the sentence stays UNSUPPORTED.
        boolean asks = draft.action() == HybridExtraction.Action.CLARIFY && content(draft); // the model asks; nothing is applied
        var wishes = preferenceSearch && !asks ? wishes(draft, unsupportedItems, maskedUtterance) : List.<HybridExtraction.Unsupported>of();
        var preferences = wishes.stream().map(u -> u.span().strip()).distinct().toList();
        unsupportedItems = unsupportedItems.stream().filter(u -> !wishes.contains(u)).toList();
        boolean searchable = content(draft) || !preferences.isEmpty();
        var partial = new ArrayList<String>();
        if (v4 && !unsupportedItems.isEmpty() && searchable) {
            if (unsupportedItems.stream().anyMatch(u -> u.category() == HybridExtraction.UnsupportedCategory.WRITE_ACTION)) declined = true;
            for (var u : unsupportedItems) if (u.category() != HybridExtraction.UnsupportedCategory.WRITE_ACTION) partial.add(u.span().strip());
            unsupportedItems = List.of();
        }
        // v4-r5 (contract C1, decision 2026-12-19): the quality a comparison asks about ("rẻ hơn", "giá và đánh giá", "phù hợp
        // hơn") is not a sort. With a valid compare and nothing else, SORT items are dropped silently, as the retired grammar
        // R029/R030 ignored "rẻ hơn": the comparison answer already shows both prices and reviews, and sorting two items means
        // nothing. Only when every remaining item is SORT, each span stands in the sentence and the draft has no criterion,
        // partial part or declined action; SORT next to another item or a criterion keeps the rules below (asked again).
        if (sortOnlyComparison(draft, unsupportedItems, sentence, partial, declined)) unsupportedItems = List.of();
        if (!unsupportedItems.isEmpty())
            return new Outcome(Kind.UNSUPPORTED, Map.of(), draft.intent(), unsupportedItems.stream().map(HybridExtraction.Unsupported::category).distinct().toList(), null, "UNSUPPORTED", null, false);
        // v4-r3: RESET and COMPARE stand alone; any criterion, partial part or other reference next to them asks again
        // (the regex resolver has no such combined form either).
        var refs = v4 ? draft.v4() : null;
        if (refs != null && (draft.action() == HybridExtraction.Action.RESET || !refs.compare().isEmpty())) {
            boolean reset = draft.action() == HybridExtraction.Action.RESET;
            if (content(draft) || !partial.isEmpty() || declined || reset && (refs.target() != null || !refs.compare().isEmpty()))
                return Outcome.rejected(reset ? "RESET_WITH_CONTENT" : "COMPARE_WITH_CONTENT");
            for (var ref : refs.compare()) if (ordinalMismatch(ref) || groupMismatch(ref)) return Outcome.rejected("NUMBER_MISMATCH");
            var standalone = covered(sentence, ReportedSpans.of(draft), v4);
            if (unreportedNumber(sentence, standalone) || written.countOutside(standalone) || written.amountOutside(standalone)) return Outcome.rejected("UNREPORTED_NUMBER");
            if (unreportedDate(sentence, standalone)) return Outcome.rejected(UNREPORTED_DATE);
            return new Outcome(reset ? Kind.RESET : Kind.COMPARE, Map.of(), draft.intent(), List.of(), null, reset ? "RESET" : "COMPARE", null, false,
                    List.of(), List.of(), List.of(), new Refs(null, refs.compare(), false));
        }
        var target = refs == null ? null : refs.target();
        if (target != null && ordinalMismatch(target)) return Outcome.rejected("NUMBER_MISMATCH");
        // Phase 7 (v3): a question type with nothing else in the draft. A question that also states a search criterion is
        // read as criteria below (the question type is ignored). Uncovered numbers/dates are still never dropped.
        if (draft.intent().question() && draft.slots().isEmpty() && draft.stay() == null && !draft.catalogPhrases() && !draft.v4Content() && partial.isEmpty()) {
            var questionCovered = covered(sentence, spans, v4);
            if (unreportedNumber(sentence, questionCovered) || v4 && (written.countOutside(questionCovered) || written.amountOutside(questionCovered))) return Outcome.rejected("UNREPORTED_NUMBER");
            if (unreportedDate(sentence, questionCovered)) return Outcome.rejected(UNREPORTED_DATE);
            return new Outcome(Kind.QUESTION, Map.of(), draft.intent(), List.of(), null, "QUESTION", null, false,
                    List.of(), List.of(), List.of(), target == null ? null : new Refs(target, List.of(), false));
        }
        // v4-r3: a target next to criteria only for a stay-date change of the selected item (checked on the patch below).
        if (target != null && (target.kind() != HybridExtraction.RefKind.SELECTED || draft.action() == HybridExtraction.Action.CLARIFY))
            return Outcome.rejected("TARGET_WITH_CRITERIA");
        if (draft.action() == HybridExtraction.Action.CLARIFY && preferences.isEmpty()) return new Outcome(Kind.CLARIFY, Map.of(), draft.intent(), List.of(), null, "MODEL_CLARIFY", null, false);
        if (!searchable) return Outcome.rejected("EMPTY");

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
                // v4-r5 guard A (ADV10H4-077 "2025", ADV10D-093 "1990"): a name with no letter once the accommodation noun is
                // removed ("2025", "Hotel 2025", "khách sạn 123") is never applied as a hotel name; the sentence is asked again.
                if (numericHotelName(value)) return Outcome.rejected("HOTEL_NAME_NUMERIC");
                if (hotelNamePosition(value, sentence)) {
                    // v4-r6 guard C (HOLD3-035 "Khách sạn Vũng Tàu …"): a name that would be applied as a hotel name but is
                    // exactly the reported cityName or a reviewed destination label once the accommodation noun is removed is a
                    // destination, not a hotel; the sentence is asked again. The branch below already resolves a misplaced
                    // name ("khách sạn ở Đà Lạt") as a destination, so it needs no guard.
                    if (hotelNameIsDestination(value, city == null ? null : city.value().textValue())) return Outcome.rejected("HOTEL_NAME_IS_DESTINATION");
                    patch.put("hotelName", slot(value, false));
                }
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
                else if (count(field, span) != value && !(v4 && correctedCount(field, span, draft.v4().corrections()) == value)
                        || v4 && partOfNumber(written, draftSlot.span(), spans)) return Outcome.rejected("NUMBER_MISMATCH");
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
            if (v4 && draft.v4().starsAtLeast() != null) {
                // v4 (decision 2026-12-15): "N sao trở lên" = [N..5], applied; N and the lower-bound word are read back from the span.
                if (stars != null) return Outcome.rejected("STARS_CONFLICT");
                String span = VietnameseNumbers.normalizeGrammar(normalize(PriceExpressions.withoutApproximateWord(draft.v4().starsAtLeastSpan())));
                if (partOfNumber(written, draft.v4().starsAtLeastSpan(), spans)) return Outcome.rejected("NUMBER_MISMATCH");
                var m = STARS.matcher(span); int n = draft.v4().starsAtLeast();
                if (!m.find() || Integer.parseInt(m.group(1)) != n || m.find()) return Outcome.rejected("NUMBER_MISMATCH");
                // v4-r4 dev round 3 (ADV10D-010, UNSAFE): a span cut before its lower-bound word ("3 sao" of "3 sao trở lên") would
                // apply exactly N; when the words right after the span in the sentence are a lower bound, ask again.
                String whole = VietnameseNumbers.normalizeGrammar(numbers);
                int at = whole.indexOf(span);
                if (!STARS_FLOOR.matcher(span).find() && at >= 0) {
                    String after = whole.substring(at + span.length()).strip();
                    var floor = STARS_FLOOR.matcher(after);
                    if (floor.lookingAt()) return Outcome.rejected("NUMBER_MISMATCH");
                }
                // Dev round 3: without a lower-bound word in the span ("3 sao") the stars are exactly N, as the user wrote.
                int top = STARS_FLOOR.matcher(span).find() ? 5 : n;
                var array = JSON.createArrayNode(); for (int i = n; i <= top; i++) array.add(i);
                patch.put("starRatings", new SearchCriteriaState.Slot(array, SearchCriteriaState.Origin.USER_PROVIDED));
            }
            if (stars != null) {
                if (stars.inferred()) return Outcome.rejected("INFERRED_STARS");
                var literal = new TreeSet<Integer>(); var m = STARS.matcher(VietnameseNumbers.normalizeGrammar(normalize(v4 ? PriceExpressions.withoutApproximateWord(stars.span()) : stars.span())));
                while (m.find()) literal.add(Integer.parseInt(m.group(1)));
                var proposed = new TreeSet<Integer>();
                for (var item : stars.value()) { if (!item.isIntegralNumber()) return Outcome.rejected("NUMBER_MISMATCH"); proposed.add(item.intValue()); }
                if (literal.isEmpty() || !literal.equals(proposed) || proposed.size() != stars.value().size()
                        || v4 && partOfNumber(written, stars.span(), spans)) return Outcome.rejected("NUMBER_MISMATCH");
                var array = JSON.createArrayNode(); proposed.forEach(array::add);
                patch.put("starRatings", new SearchCriteriaState.Slot(array, SearchCriteriaState.Origin.USER_PROVIDED));
            }
            // Prices: never inferred, exact VND amount from the span, explicit per-room-night scope, inclusive bound only.
            // v4-r3: the amount of a relative price change ("thêm 300k") is no absolute price; its span is read by
            // priceOperation and taken out of the sentence the absolute price check reads.
            String priceText = maskedUtterance;
            if (v4) for (var op : draft.v4().operations()) if (op.amountVnd() != null && op.span() != null) {
                int at = priceText.indexOf(op.span());
                if (at < 0) return Outcome.rejected("SPAN_NOT_IN_SENTENCE");
                priceText = priceText.substring(0, at) + " " + priceText.substring(at + op.span().length());
            }
            String priceRejection = v4 ? pricesV4(draft.v4().price(), priceText, otherThan(ReportedSpans.Source.PRICE, spans), patch) : prices(draft, maskedUtterance, sentence, patch);
            if (priceRejection != null) return Outcome.rejected(priceRejection);
            // Stay: dates are computed by code from the span; a model date must agree.
            // v6 (ADV6-011): a day phrase right after an accommodation noun may be the hotel's name; never read as the stay.
            if (draft.stay() != null && draft.stay().kind() == HybridExtraction.Kind.RELATIVE && RelativeDateResolver.dayRightAfter(sentence, ACCOMMODATION))
                return Outcome.rejected("DATE_IN_NAME");
            if (v4 && draft.stay() != null && draft.stay().kind() == HybridExtraction.Kind.NIGHTS) {
                // v4: a bare length of stay counts from the check-in the criteria hold (confirmed or proposed, origin kept).
                var checkIn = criteria.slots().get("checkIn");
                var stated = RelativeDateResolver.nights(normalize(draft.stay().nightsSpan()));
                if (checkIn == null) return Outcome.rejected(BASE_MISSING);
                if (stated.isEmpty() || stated.getAsInt() != draft.stay().nights() || !normalize(draft.stay().span()).contains(normalize(draft.stay().nightsSpan())))
                    return Outcome.rejected("NUMBER_MISMATCH");
                patch.put("checkIn", checkIn);
                patch.put("checkOut", new SearchCriteriaState.Slot(JSON.getNodeFactory().textNode(LocalDate.parse(checkIn.value().asText()).plusDays(draft.stay().nights()).toString()), checkIn.origin()));
            } else if (v4 && checkOutOnly(draft.stay(), criteria)) {
                // v4: "trả phòng D" alone moves only the check-out of the current stay (code keeps the check-in).
                var day = RelativeDateResolver.absolute(normalize(draft.stay().span()), RelativeDateResolver.today(clock));
                if (day.isEmpty() || day.get().checkOut() != null || !day.get().checkIn().equals(draft.stay().checkOut())) return Outcome.rejected("DATE_MISMATCH");
                var checkIn = criteria.slots().get("checkIn");
                if (checkIn == null) return Outcome.rejected(BASE_MISSING);
                if (!draft.stay().checkOut().isAfter(LocalDate.parse(checkIn.value().asText()))) return Outcome.rejected("INVALID_VALUE");
                patch.put("checkIn", checkIn);
                patch.put("checkOut", new SearchCriteriaState.Slot(JSON.getNodeFactory().textNode(draft.stay().checkOut().toString()), SearchCriteriaState.Origin.USER_PROVIDED));
            } else if (draft.stay() != null) {
                var stay = v4 ? stayV4(draft.stay(), RelativeDateResolver.today(clock)) : stay(draft.stay(), RelativeDateResolver.today(clock));
                if (stay == null) return Outcome.rejected("DATE_MISMATCH");
                var origin = stay.needsConfirmation() ? SearchCriteriaState.Origin.MODEL_PROPOSED : SearchCriteriaState.Origin.USER_PROVIDED;
                patch.put("checkIn", new SearchCriteriaState.Slot(JSON.getNodeFactory().textNode(stay.checkIn().toString()), origin));
                if (stay.checkOut() != null) patch.put("checkOut", new SearchCriteriaState.Slot(JSON.getNodeFactory().textNode(stay.checkOut().toString()), origin));
                else if (criteria.confirmed("checkOut") != null && criteria.slots().containsKey("checkOut")) patch.put("checkOut", criteria.slots().get("checkOut"));
            }
            if (v4) { String rejection = operations(draft.v4().operations(), PriceText.of(maskedUtterance), written, spans, criteria, patch); if (rejection != null) return Outcome.rejected(rejection); }
            if (patch.containsKey("cityName") && criteria.confirmed("hotelName") != null && !patch.containsKey("hotelName")
                    && !Objects.equals(criteria.confirmed("cityName"), patch.get("cityName").value())) return Outcome.rejected("HOTEL_CITY_CONFLICT");
        } catch (IllegalArgumentException | DateTimeException | ArithmeticException invalid) { return Outcome.rejected("INVALID_VALUE"); }
        // v4-r5 guard B (ADV10H4-077): a reviewed destination named in this sentence must lie in a span the draft reported
        // (cityName, hotelName, corrections, unsupported, operations, target/compare). Only the reviewed labels are known
        // here; other places (A06) are not protected by this check. A question without filter content applies nothing.
        if (!v4Question && unreportedDestination(sentence, reported)) return Outcome.rejected("UNREPORTED_DESTINATION");
        // v5: last, so the more specific reasons above keep their codes; an otherwise valid draft never drops a number.
        // v6 (decision 08/12/2026, HOLD5-027): nor a date/time phrase, checked on the same uncovered text.
        var covered = covered(sentence, spans, v4);
        if (unreportedNumber(sentence, covered) || v4 && (written.countOutside(covered) || written.amountOutside(covered) || written.noneOutside(covered))) return Outcome.rejected("UNREPORTED_NUMBER");
        if (unreportedDate(sentence, covered)) return Outcome.rejected(UNREPORTED_DATE);
        try { criteria.update(patch, clock); }
        catch (RuntimeException invalid) { return new Outcome(Kind.INVALID_CRITERIA, Map.of(), draft.intent(), List.of(), null, "CRITERIA_VALIDATOR", invalid, false); }
        var intent = draft.intent().question() ? HybridExtraction.Intent.REFINE : draft.intent();
        if (target != null && (patch.isEmpty() || !Set.of("checkIn", "checkOut").containsAll(patch.keySet()) || !partial.isEmpty() || declined || draft.catalogPhrases()))
            return Outcome.rejected("TARGET_WITH_CRITERIA");
        return new Outcome(Kind.ACCEPTED, patch, intent, List.of(), destination, partial.isEmpty() ? "ACCEPTED" : "ACCEPTED_PARTIAL", null, declined,
                draft.accommodationTypes(), draft.amenities(), partial, target == null ? null : new Refs(target, List.of(), true), preferences);
    }
    // ------------------------------------------------------------------ contract v4 helpers
    /** v4-r4: occupancy slots and operation fields an AVAILABILITY question may carry (stay dates travel in the stay draft). */
    private static final Set<String> AVAILABILITY_SLOTS = Set.of("adults", "children", "rooms");
    private static final Set<String> AVAILABILITY_FIELDS = Set.of("adults", "children", "rooms", "nights", "stay");
    /**
     * v4-r4: the part of a question draft that may change criteria. Every question type drops places, hotel names, prices,
     * stars, types, facilities and unsupported parts (they are what is asked about); AVAILABILITY keeps its stay, occupancy
     * and the operations on those, so a stay change of the selected room is re-checked as before. References are kept.
     */
    private static HybridExtraction.Draft questionOnly(HybridExtraction.Draft draft) {
        boolean availability = draft.intent() == HybridExtraction.Intent.AVAILABILITY;
        var slots = new LinkedHashMap<String, HybridExtraction.SlotDraft>();
        if (availability) draft.slots().forEach((key, slot) -> { if (AVAILABILITY_SLOTS.contains(key)) slots.put(key, slot); });
        var v4 = draft.v4();
        if (v4 != null) v4 = new HybridExtraction.V4(null, null, null,
                availability ? v4.operations().stream().filter(op -> AVAILABILITY_FIELDS.contains(op.field())).toList() : List.of(),
                availability ? v4.corrections() : List.of(), v4.target(), v4.compare(), v4.resetSpan());
        return new HybridExtraction.Draft(draft.action(), draft.intent(), slots, availability ? draft.stay() : null, List.of(),
                List.of(), List.of(), v4);
    }
    /** Draft content that can change criteria: slots, stay, catalog phrases, or (v4) a price, a star floor or an operation. */
    /** v4-r5 SORT safety net of a comparison (see {@link #validate}); never a word list. */
    private static boolean sortOnlyComparison(HybridExtraction.Draft draft, List<HybridExtraction.Unsupported> items, String sentence,
                                              List<String> partial, boolean declined) {
        var v4 = draft.v4();
        if (v4 == null || v4.compare().isEmpty() || draft.action() != HybridExtraction.Action.CRITERIA || v4.target() != null) return false;
        if (items.isEmpty() || content(draft) || !partial.isEmpty() || declined) return false;
        return items.stream().allMatch(u -> u.category() == HybridExtraction.UnsupportedCategory.SORT && within(u.span(), sentence));
    }
    private static boolean content(HybridExtraction.Draft draft) {
        return !draft.slots().isEmpty() || draft.stay() != null || draft.catalogPhrases() || draft.v4Content();
    }
    private static HybridExtraction.Draft withoutCorrections(HybridExtraction.Draft draft, List<String> ignored) {
        var v4 = draft.v4();
        var kept = v4.corrections().stream().filter(correction -> !ignored.contains(correction)).toList();
        return new HybridExtraction.Draft(draft.action(), draft.intent(), draft.slots(), draft.stay(), draft.unsupported(), draft.accommodationTypes(), draft.amenities(),
                new HybridExtraction.V4(v4.price(), v4.starsAtLeast(), v4.starsAtLeastSpan(), v4.operations(), kept, v4.target(), v4.compare(), v4.resetSpan()));
    }
    /** A capitalized word inside the sentence, in an ignored correction and in no reported span: it may be a place no list knows ("đổi sang Quy Nhơn"). */
    private static boolean nameLeftIn(String correction, String sentence, ReportedSpans spans) {
        var reported = spans.texts(ReportedSpans.READ).toList();
        for (int at = 1; at < correction.length(); at++)
            if (Character.isUpperCase(correction.charAt(at)) && !Character.isLetterOrDigit(correction.charAt(at - 1))) {
                int end = at;
                while (end < correction.length() && Character.isLetterOrDigit(correction.charAt(end))) end++;
                String word = normalize(correction.substring(at, end));
                if (reported.stream().noneMatch(text -> words(text).contains(word))) return true;
            }
        return !correction.isEmpty() && Character.isUpperCase(correction.charAt(0)) && !sentence.strip().startsWith(correction)
                && reported.stream().noneMatch(text -> words(text).contains(words(normalize(correction)).getFirst()));
    }
    /** v4: the count in a span that is only a number, when a correction span names that field with the old count. */
    private static int correctedCount(String field, String span, List<String> corrections) {
        var bare = BARE_COUNT.matcher(VietnameseNumbers.normalizeGrammar(span));
        if (!bare.matches()) return -1;
        for (String correction : corrections) if (count(field, VietnameseNumbers.normalizeGrammar(normalize(correction))) >= 0) return Integer.parseInt(bare.group(1));
        return -1;
    }
    /**
     * "tu nam tram den 800 nghin" with the bare first amount in digits: the shared grammar only reads number words before a unit. A first
     * "tam" that is no part of the number is "tầm". Anything that is not one whole number stays as it is.
     */
    private static String firstOfRange(String grammar) {
        var words = SentenceNumbers.phraseWords(grammar);
        for (int link = 1; link + 1 < words.size(); link++) {
            if (!Set.of("den", "toi", "-", "–").contains(words.get(link)) || !Character.isDigit(words.get(link + 1).charAt(0))) continue;
            int from = link;
            while (from > 0 && VietnameseNumbers.numberToken(words.get(from - 1))) from--;
            while (from < link && words.get(from).equals("tu")) from++;
            if (from == link || Character.isDigit(words.get(link - 1).charAt(0))) continue;
            var number = VietnameseNumbers.read(String.join(" ", words.subList(from, link)));
            if (number.isEmpty() && words.get(from).equals("tam")) number = VietnameseNumbers.read(String.join(" ", words.subList(++from, link)));
            if (number.isEmpty()) continue;
            words.subList(from, link).clear();
            words.add(from, "" + number.getAsInt());
            return String.join(" ", words);
        }
        return grammar;
    }
    /**
     * The bare first amount may leave out a "trăm" or "mươi" of the second: "từ năm đến tám trăm nghìn" is 500 to 800 nghìn or 5 to 800
     * nghìn. Not guessed. Digits ("từ 5 đến 80 nghìn") only leave out hundreds.
     */
    private static boolean unsureFirst(java.math.BigDecimal first, java.math.BigDecimal second, boolean spoken) {
        if (first.compareTo(java.math.BigDecimal.TEN) >= 0 || second.compareTo(java.math.BigDecimal.TEN) < 0) return false;
        return second.remainder(java.math.BigDecimal.valueOf(100)).signum() == 0
                || spoken && second.remainder(java.math.BigDecimal.TEN).signum() == 0 && first.movePointRight(1).compareTo(second) < 0;
    }
    /** The two amounts of a range phrase; a bare first amount shares the unit of the second. Null unless exactly two. */
    static List<java.math.BigDecimal> rangeAmounts(String phrase) {
        String grammar;
        try { grammar = VietnameseNumbers.normalizeGrammar(phrase); } catch (IllegalArgumentException | ArithmeticException invalid) { return null; }
        String digits = firstOfRange(grammar);
        var m = SHARED_UNIT_RANGE.matcher(digits);
        if (m.find()) {
            String unit1 = m.group(2) == null ? m.group(4) : m.group(2);
            var a = PriceExpressions.money(m.group(1) + " " + unit1); var b = PriceExpressions.money(m.group(3) + " " + m.group(4));
            boolean bare = m.group(2) == null, spoken = !phrase.contains(m.group(3));
            var unit = PriceExpressions.money("1 " + m.group(4));
            if (m.find() || a == null || b == null || bare && unsureFirst(a.divide(unit), b.divide(unit), spoken)) return null;
            return List.of(a, b);
        }
        var all = PriceExpressions.amounts(phrase);
        return all != null && all.size() == 2 ? all : null;
    }
    /**
     * v4 price: one span for the whole phrase. Code re-reads the direction word and the amounts from the span (teencode
     * direction spellings accepted), keeps the per-room-night rule and the decisions on "tầm X" (±20%, rounded to 10.000đ) and
     * "dưới X" (maxPrice X). A stated price without a price object is never dropped.
     */
    /**
     * v4 group A: the spoken short form "1tr2" / "2tr5" / "1tr25" (X triệu + one or two decimal digits), read only inside the v4
     * price check. The shared price grammar (and so DETERMINISTIC) is unchanged; a three-digit tail ("1tr250") stays unread.
     * "1 triệu 5" (one digit 1-9 after a space, group 3) is 1,5 triệu too, but only where the sentence ends the price after it; so
     * is one digit word but "một" ("1 triệu tư", "một triệu hai"), also after millions in words (no group 1).
     */
    private static final Map<String, Integer> TENTHS = new TreeMap<>(Map.ofEntries(Map.entry("hai", 2), Map.entry("ba", 3), Map.entry("bốn", 4), Map.entry("bon", 4),
            Map.entry("tư", 4), Map.entry("tu", 4), Map.entry("năm", 5), Map.entry("nam", 5), Map.entry("sáu", 6), Map.entry("sau", 6), Map.entry("bảy", 7), Map.entry("bẩy", 7),
            Map.entry("bay", 7), Map.entry("tám", 8), Map.entry("tam", 8), Map.entry("chín", 9), Map.entry("chin", 9)));
    private static final Pattern SHORT_MILLION = Pattern.compile("(?iu)(?:(?<![0-9.,])([0-9]{1,3}) ?(?:tr|triệu|trieu)|(?<=\\p{L}\\s)(?:triệu|trieu))(?:([0-9]{1,2})|\\s+([1-9]|"
            + String.join("|", TENTHS.keySet()) + "))(?![\\p{L}\\p{N}])(?!\\s*(?:nghìn|nghin|ngàn|ngan|k)(?![\\p{L}\\p{N}]))");
    static String shortMillions(String text) { return shortMillions(text, false, rest -> false); }
    /** The sentence has a price with a digit word after the millions, which the fast path does not read ("1 triệu hai một phòng"). */
    static boolean spokenTenths(String utterance) {
        String text = java.text.Normalizer.normalize(utterance, java.text.Normalizer.Form.NFC);
        return SHORT_MILLION.matcher(text).results().anyMatch(m -> m.group(3) != null && !Character.isDigit(m.group(3).charAt(0)) && PriceExpressions.endsPrice(text.substring(m.end())));
    }
    /**
     * @param accented the sentence is typed with accents: a digit word counts only with its own ("tư" is four, a bare "tu" is not)
     * @param spoken given the text after "1 triệu 5": does the price end there?
     */
    private static String shortMillions(String text, boolean accented, java.util.function.Predicate<String> spoken) {
        if (text == null) return null;
        String nfc = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFC);
        var out = new StringBuilder(); int copied = 0;
        for (var m = SHORT_MILLION.matcher(nfc); m.find(); ) {
            String millions = m.group(1), tenths = m.group(2); int from = m.start();
            if (tenths == null && spoken.test(nfc.substring(m.end()))) tenths = tenth(m.group(3), accented);
            if (tenths == null) continue;
            if (millions == null) { // in words, which may start before the match: "hai mươi | triệu tư"
                from = PriceExpressions.numberBefore(nfc, m.start());
                var number = from < copied || m.group(2) != null ? OptionalInt.empty() : VietnameseNumbers.read(VietnameseParser.normalize(nfc.substring(from, m.start())));
                if (number.isEmpty()) continue;
                millions = "" + number.getAsInt();
            }
            out.append(nfc, copied, from).append(millions).append(',').append(tenths).append(" triệu");
            copied = m.end();
        }
        return out.append(nfc.substring(copied)).toString();
    }
    private static String tenth(String word, boolean accented) {
        if (Character.isDigit(word.charAt(0))) return word;
        String lower = word.toLowerCase(Locale.ROOT);
        return accented && !lower.equals("hai") && !lower.equals("ba") && lower.equals(VietnameseParser.normalize(lower)) ? null : "" + TENTHS.get(lower);
    }
    /**
     * The sentence as the v4 price checks read it. A model may cut its span after "1 triệu 2" of "1 triệu 2 người lớn", so the
     * sentence alone decides whether the 2 belongs to the amount, and a span is read as the sentence is.
     */
    private record PriceText(String raw, String normalized, String gluedOnly, String numbers, boolean accented, SentenceNumbers written) {
        static PriceText of(String utterance) {
            boolean accented = PriceExpressions.accented(utterance);
            String raw = shortMillions(utterance, accented, PriceExpressions::endsTenth);
            String normalized = normalize(raw);
            return new PriceText(raw, normalized, normalize(shortMillions(utterance)), normalize(PriceExpressions.withoutApproximateWord(raw)), accented, SentenceNumbers.of(raw, normalized));
        }
        /** The normalized span, with "1 triệu 5" as 1,5 triệu when the sentence has it so. */
        String span(String span) {
            // First as if the span stopped right after the digit; then, for "từ 1 triệu tư đến hai triệu năm mươi nghìn", by its own words.
            for (java.util.function.Predicate<String> ends : List.<java.util.function.Predicate<String>>of(rest -> true, PriceExpressions::endsTenth)) {
                String spoken = normalize(shortMillions(span, accented, ends));
                if (normalized.contains(spoken)) return spoken;
            }
            return normalize(shortMillions(span));
        }
        /**
         * A number of the price that no amount reads: a tail of an amount ("1 triệu 50/đêm"), "1 triệu 5" cut to "1 triệu", or any
         * number inside the price span but the price unit ("1 phòng", "1 đêm") and what the draft reports as something else; a count in
         * words too ("tối đa 800 nghìn hai phòng").
         */
        boolean unreadNumber(String priceSpan, List<String> otherSpans) {
            String text = normalized, grammar = numbers;
            int from = text.indexOf(priceSpan);
            boolean found = from >= 0;
            if (from < 0) { if (gluedOnly.contains(priceSpan)) return true; text = grammar = priceSpan; from = 0; }
            if (PriceExpressions.unreadTail(grammar) || accented && PriceExpressions.digitWordAfterAmount(raw)) return true;
            if (written.cutsAmount(priceSpan) || written.oneOfTwo(priceSpan, true, otherSpans)) return true;
            var read = new boolean[text.length()];
            PriceExpressions.markAmounts(text, read);
            var range = SHARED_UNIT_RANGE.matcher(text);
            while (range.find()) Arrays.fill(read, range.start(), range.end(), true);
            for (String other : otherSpans) {
                String reported = span(other);
                if (!reported.isEmpty()) for (int at = text.indexOf(reported); at >= 0; at = text.indexOf(reported, at + 1)) Arrays.fill(read, at, at + reported.length(), true);
            }
            var number = DIGITS.matcher(text);
            while (number.find()) {
                if (number.end() <= from || number.start() >= from + priceSpan.length() || read[number.start()]) continue;
                if (!number.group().equals("1") || !text.startsWith(" phong", number.end()) && !text.startsWith(" dem", number.end())) return true;
            }
            if (!found) return false;
            for (int i = 0; i < read.length; i++) read[i] |= i < from || i >= from + priceSpan.length();
            return written.countOutside(read);
        }
    }
    /** The reported spans that are not a price, for {@link PriceText#unreadNumber}. */
    private static List<String> otherThan(ReportedSpans.Source source, ReportedSpans spans) {
        return spans.texts(EnumSet.complementOf(EnumSet.of(source))).toList();
    }
    private static String pricesV4(HybridExtraction.PriceDraft price, String utterance, List<String> otherSpans, Map<String, SearchCriteriaState.Slot> patch) {
        var text = PriceText.of(utterance);
        String rejection = pricesV4(price, text, otherSpans, patch);
        return rejection != null || price == null ? rejection : text.unreadNumber(text.span(price.span()), otherSpans) ? "NUMBER_MISMATCH" : null;
    }
    private static String pricesV4(HybridExtraction.PriceDraft price, PriceText text, List<String> otherSpans, Map<String, SearchCriteriaState.Slot> patch) {
        String maskedUtterance = text.raw(), sentence = text.normalized();
        var approximates = PriceExpressions.approximate(maskedUtterance);
        if (price == null) {
            var stated = PriceExpressions.amounts(text.numbers());
            return approximates.isEmpty() && stated != null && stated.isEmpty() ? null : "UNREPORTED_PRICE";
        }
        if (PriceExpressions.hedgedDirection(maskedUtterance)) return "PRICE_CONFLICT";
        if (!PER_NIGHT.matcher(sentence).find()) return "PRICE_SCOPE";
        String span = text.span(price.span());
        var amounts = price.amounts();
        switch (price.kind()) {
            case APPROXIMATE -> {
                var near = approximateFor(span, sentence, approximates);
                if (near == null) return "PRICE_DIRECTION";
                if (approximates.size() != 1) return "PRICE_CONFLICT";
                if (near.amount().compareTo(amounts.getFirst()) != 0) return "NUMBER_MISMATCH";
                var bounds = near.range();
                patch.put("minPrice", new SearchCriteriaState.Slot(JSON.getNodeFactory().numberNode(bounds.min()), SearchCriteriaState.Origin.USER_PROVIDED));
                patch.put("maxPrice", new SearchCriteriaState.Slot(JSON.getNodeFactory().numberNode(bounds.max()), SearchCriteriaState.Origin.USER_PROVIDED));
                return null;
            }
            case MAX, MIN -> {
                if (!approximates.isEmpty()) return "PRICE_CONFLICT";
                String phrase = PriceExpressions.directionWords(PriceExpressions.phrase(PriceExpressions.directionWords(span), PriceExpressions.directionWords(sentence)));
                var direction = PriceExpressions.direction(phrase);
                if (direction == PriceExpressions.Direction.BELOW) {
                    if (sentence.contains("gia tham khao")) return "PRICE_SCOPE";
                    if (PriceExpressions.negatedBelow(sentence)) return "PRICE_DIRECTION";
                }
                boolean max = price.kind() == HybridExtraction.PriceKind.MAX;
                // "cao nhất X", "xuống còn X", "X đổ lại": no direction word of the shared grammar, but one right at the amount.
                if (max && direction == PriceExpressions.Direction.NONE && text.written().ceiling(span, otherSpans)) direction = PriceExpressions.Direction.MAX;
                if (max ? direction != PriceExpressions.Direction.MAX && direction != PriceExpressions.Direction.BELOW : direction != PriceExpressions.Direction.MIN)
                    return "PRICE_DIRECTION";
                var amount = PriceExpressions.money(span);
                if (amount == null || amount.compareTo(amounts.getFirst()) != 0) return "NUMBER_MISMATCH";
                patch.put(max ? "maxPrice" : "minPrice", new SearchCriteriaState.Slot(JSON.getNodeFactory().numberNode(amount), SearchCriteriaState.Origin.USER_PROVIDED));
                return null;
            }
            default -> { // RANGE
                if (!approximates.isEmpty()) return "PRICE_CONFLICT";
                var read = rangeAmounts(PriceExpressions.phrase(span, sentence));
                if (read == null) return "PRICE_DIRECTION";
                if (text.written().cutsCount(span) || text.written().afterNumber(span)) return "NUMBER_MISMATCH";
                if (read.get(0).compareTo(amounts.get(0)) != 0 || read.get(1).compareTo(amounts.get(1)) != 0) return "NUMBER_MISMATCH";
                if (read.get(0).compareTo(read.get(1)) >= 0) return "PRICE_DIRECTION";
                patch.put("minPrice", new SearchCriteriaState.Slot(JSON.getNodeFactory().numberNode(read.get(0)), SearchCriteriaState.Origin.USER_PROVIDED));
                patch.put("maxPrice", new SearchCriteriaState.Slot(JSON.getNodeFactory().numberNode(read.get(1)), SearchCriteriaState.Origin.USER_PROVIDED));
                return null;
            }
        }
    }
    /** v4 stay: the v3 forms, then the computed forms (weekday, days of next month, until the end of a day) and a check-out weekday. */
    private static RelativeDateResolver.Stay stayV4(HybridExtraction.StayDraft draft, LocalDate today) {
        var extra = draft.v4();
        String span = normalize(draft.span());
        RelativeDateResolver.Stay stay;
        if (extra != null && extra.special() != null) {
            if (draft.checkIn() != null || draft.checkOut() != null) return null; // code computes these forms; the model never does
            Optional<RelativeDateResolver.Stay> computed = switch (extra.special()) {
                case WEEKDAY -> RelativeDateResolver.weekday(extra.weekday(), extra.week() == HybridExtraction.Week.NEXT, span, today)
                        .map(d -> new RelativeDateResolver.Stay(d, null, true));
                case DAY_OF_NEXT_MONTH -> RelativeDateResolver.dayOfNextMonth(extra.firstDay(), extra.lastDay(), span, today);
                case UNTIL_END_OF_DAY -> RelativeDateResolver.untilEndOfDay(extra.firstDay(), extra.lastDay(), span, today);
            };
            if (computed.isEmpty()) return null;
            stay = computed.get();
            if (draft.nights() != null) {
                if (stay.checkOut() != null) return null;
                var stated = RelativeDateResolver.nights(normalize(draft.nightsSpan()));
                if (stated.isEmpty() || stated.getAsInt() != draft.nights()) return null;
                stay = stay.withNights(draft.nights());
            }
        } else {
            var plain = new HybridExtraction.StayDraft(draft.kind(), draft.span(), draft.checkIn(), draft.checkOut(), draft.relative(), draft.days(), draft.nights(), draft.nightsSpan());
            // Dev round 3: "từ 24 đến hết 26/3" sent as ABSOLUTE 24..26 is computed like UNTIL_END_OF_DAY (check-out the next day).
            if (draft.kind() == HybridExtraction.Kind.ABSOLUTE && draft.checkIn() != null && draft.checkOut() != null && draft.nights() == null) {
                var end = RelativeDateResolver.untilEndOfDay(draft.checkIn().getDayOfMonth(), draft.checkOut().getDayOfMonth(), span, today);
                if (end.isPresent()) return end.get().checkIn().equals(draft.checkIn()) && end.get().checkOut().equals(draft.checkOut().plusDays(1)) ? end.get() : null;
            }
            stay = stay(plain, today);
            if (stay == null) return null;
        }
        // Dev round 3: an until that repeats the start day ("thứ 6 tuần sau" twice) adds nothing; a length of stay written in
        // the stay span ("thứ 7 này ở 2 đêm") is then read from that span.
        if (extra != null && extra.until() != null && extra.special() == HybridExtraction.Special.WEEKDAY
                && extra.until().weekday() == extra.weekday() && extra.until().week() == extra.week()) {
            if (stay.checkOut() == null && draft.nights() == null) {
                var stated = RelativeDateResolver.nights(span);
                if (stated.isPresent()) stay = stay.withNights(stated.getAsInt());
            }
            return stay;
        }
        if (extra != null && extra.until() != null) {
            if (stay.checkOut() != null) return null;
            var end = RelativeDateResolver.weekday(extra.until().weekday(), extra.until().week() == HybridExtraction.Week.NEXT, normalize(extra.until().span()), today);
            if (end.isEmpty() || !end.get().isAfter(stay.checkIn())) return null;
            stay = new RelativeDateResolver.Stay(stay.checkIn(), end.get(), true);
        }
        return stay;
    }
    /**
     * v4 relative changes, computed from the current criteria: the number N is read back from the span; a missing base value
     * asks again; results go through the same criteria validation as any patch (StayLimits, occupancy bounds, prices).
     */
    private static String operations(List<HybridExtraction.Operation> operations, PriceText text, SentenceNumbers written, ReportedSpans spans, SearchCriteriaState criteria, Map<String, SearchCriteriaState.Slot> patch) {
        var touched = new HashSet<String>();
        for (var op : operations) {
            String span = VietnameseNumbers.normalizeGrammar(normalize(op.span()));
            if (!touched.add(op.field())) return "OPERATION_CONFLICT";
            switch (op.op()) {
                case ADD, SUBTRACT -> {
                    if (op.amountVnd() != null) { String rejection = priceOperation(op, text, otherThan(ReportedSpans.Source.OPERATION, spans), criteria, patch); if (rejection != null) return rejection; continue; }
                    if (OCCUPANCY.contains(op.field()) && partOfNumber(written, op.span(), spans)) return "NUMBER_MISMATCH";
                    int n = op.field().equals("nights") ? operationNumber(span, "dem") : spanNumber(span);
                    if (n != op.amount()) return "NUMBER_MISMATCH";
                    int sign = op.op() == HybridExtraction.Op.ADD ? 1 : -1;
                    if (op.field().equals("nights")) {
                        if (patch.containsKey("checkOut") || patch.containsKey("checkIn")) return "OPERATION_CONFLICT";
                        var in = criteria.slots().get("checkIn"); var out = criteria.slots().get("checkOut");
                        if (in == null || out == null) return BASE_MISSING;
                        var checkOut = LocalDate.parse(out.value().asText()).plusDays((long) sign * n);
                        if (!checkOut.isAfter(LocalDate.parse(in.value().asText()))) return "INVALID_VALUE";
                        patch.put("checkIn", in);
                        patch.put("checkOut", new SearchCriteriaState.Slot(JSON.getNodeFactory().textNode(checkOut.toString()), out.origin()));
                    } else {
                        if (patch.containsKey(op.field())) return "OPERATION_CONFLICT";
                        var base = criteria.confirmed(op.field());
                        int current;
                        if (base != null && base.canConvertToInt()) current = base.intValue();
                        else if (op.field().equals("children") && criteria.confirmed("adults") != null) current = 0;
                        else return BASE_MISSING;
                        int value = current + sign * n;
                        if (value < (op.field().equals("children") ? 0 : 1)) return "INVALID_VALUE";
                        patch.put(op.field(), new SearchCriteriaState.Slot(JSON.getNodeFactory().numberNode(value), SearchCriteriaState.Origin.USER_PROVIDED));
                        for (String other : OCCUPANCY)
                            if (!patch.containsKey(other) && criteria.confirmed(other) != null)
                                patch.put(other, new SearchCriteriaState.Slot(criteria.confirmed(other), SearchCriteriaState.Origin.USER_PROVIDED));
                    }
                }
                case SHIFT_DAYS -> {
                    int stated = operationNumber(span, "ngay");
                    if (stated < 0) stated = operationNumber(span, "hom"); // "sớm hơn một hôm" (v4-r3)
                    if (stated != Math.abs(op.amount())) return "NUMBER_MISMATCH";
                    // The direction comes from the words of the span, never from the model's sign (dev round 1, ADV10D-013).
                    var laterWords = SHIFT_LATER.matcher(span);
                    boolean later = false, them = false, earlier = SHIFT_EARLIER.matcher(span).find();
                    while (laterWords.find()) { if (laterWords.group().equals("them")) them = true; else later = true; }
                    // v4-r5 (C1): "thêm" is a later word only when no other direction word stands in the span, and then only as
                    // R127 read it (see bareThem); otherwise asked again. Next to another direction word it only intensifies it,
                    // as before C1: "nhận phòng sớm thêm 2 hôm" moves earlier (ADV10H5-085), "lùi thêm 2 ngày" later.
                    if (them && !later && !earlier) { if (bareThem(span)) return "INVALID_VALUE"; later = true; }
                    if (later == earlier) return "INVALID_VALUE";
                    int days = later ? Math.abs(op.amount()) : -Math.abs(op.amount());
                    if (patch.containsKey("checkIn") || patch.containsKey("checkOut")) return "OPERATION_CONFLICT";
                    var in = criteria.slots().get("checkIn");
                    if (in == null) return BASE_MISSING;
                    var out = criteria.slots().get("checkOut");
                    // v4-r3 (R124/R127): one boundary only. The boundary word must stand in the span (group A read-back of the
                    // model's choice); the other date is kept, and check-in < check-out is required here and by StayLimits.
                    var target = op.shiftTarget();
                    boolean inWord = CHECK_IN_WORD.matcher(span).find(), outWord = CHECK_OUT_WORD.matcher(span).find();
                    if (target == HybridExtraction.ShiftTarget.CHECK_IN && (!inWord || outWord)
                            || target == HybridExtraction.ShiftTarget.CHECK_OUT && (!outWord || inWord)) return "SHIFT_TARGET_MISMATCH";
                    if (target != HybridExtraction.ShiftTarget.STAY) {
                        if (out == null) return BASE_MISSING;
                        var newIn = LocalDate.parse(in.value().asText()).plusDays(target == HybridExtraction.ShiftTarget.CHECK_IN ? days : 0);
                        var newOut = LocalDate.parse(out.value().asText()).plusDays(target == HybridExtraction.ShiftTarget.CHECK_OUT ? days : 0);
                        if (!newOut.isAfter(newIn)) return "INVALID_VALUE";
                        patch.put("checkIn", new SearchCriteriaState.Slot(JSON.getNodeFactory().textNode(newIn.toString()), in.origin()));
                        patch.put("checkOut", new SearchCriteriaState.Slot(JSON.getNodeFactory().textNode(newOut.toString()), out.origin()));
                        continue;
                    }
                    patch.put("checkIn", new SearchCriteriaState.Slot(JSON.getNodeFactory().textNode(LocalDate.parse(in.value().asText()).plusDays(days).toString()), in.origin()));
                    if (out != null) patch.put("checkOut", new SearchCriteriaState.Slot(JSON.getNodeFactory().textNode(LocalDate.parse(out.value().asText()).plusDays(days).toString()), out.origin()));
                }
                case REMOVE -> {
                    var fields = switch (op.field()) {
                        case "price" -> List.of("minPrice", "maxPrice");
                        case "amenities" -> List.of("amenityCodes");
                        default -> List.of(op.field());
                    };
                    if (fields.stream().noneMatch(f -> criteria.slots().containsKey(f))) return BASE_MISSING;
                    for (String f : fields) {
                        if (patch.containsKey(f)) return "OPERATION_CONFLICT";
                        if (criteria.slots().containsKey(f)) patch.put(f, new SearchCriteriaState.Slot(com.fasterxml.jackson.databind.node.NullNode.getInstance(), SearchCriteriaState.Origin.USER_PROVIDED));
                    }
                }
            }
        }
        return null;
    }
    /**
     * v4 group A: the direction words of a stay shift, read back from the span (normalized, accents removed). v4-r5 (contract
     * C1, decision 2026-12-19) adds "them" to the existing list, as the retired R127 read it ("dời lịch thêm 2 ngày"); only a
     * SHIFT_DAYS with a ngày/hôm number reaches it ("ở thêm 1 đêm" is nights, "thêm 200 nghìn" a price).
     */
    private static final Pattern SHIFT_LATER = Pattern.compile("(?<![a-z])(?:lui|hoan|muon hon|tre hon|doi lai|ve sau|them)(?![a-z])");
    /**
     * v4-r5: "them" is the only later word of a shift span and the span is not one R127 read: it has no move verb (dời/đổi,
     * "doi") and no boundary word (nhận/trả phòng), no ngày/hôm unit, or it says "ở thêm" (stay longer). "thêm 2 ngày" alone and "ở thêm 2
     * ngày" are asked again. Token by token over the existing lists; no new grammar.
     */
    private static boolean bareThem(String span) {
        var words = SHIFT_LATER.matcher(span);
        boolean them = false;
        while (words.find()) { if (!words.group().equals("them")) return false; them = true; }
        if (!them) return false;
        var tokens = words(span);
        boolean move = CHECK_IN_WORD.matcher(span).find() || CHECK_OUT_WORD.matcher(span).find(), days = false;
        for (int i = 0; i < tokens.size(); i++) {
            if (tokens.get(i).equals("doi")) move = true;
            if (tokens.get(i).equals("ngay") || tokens.get(i).equals("hom")) days = true;
            if (tokens.get(i).equals("them") && i > 0 && tokens.get(i - 1).equals("o")) return true;
        }
        return !move || !days; // decision 3: only a number of ngày/hôm (a digit alone is read by operationNumber)
    }
    private static final Pattern SHIFT_EARLIER = Pattern.compile("(?<![a-z])(?:som hon|som|doi len|keo len|len som|truoc)(?![a-z])");
    private static final Pattern CHECK_OUT_WORD = Pattern.compile("(?<![a-z])tra phong(?![a-z])");
    /** v4-r3 group A: the check-in boundary word of a one-boundary shift, read back from the span. */
    private static final Pattern CHECK_IN_WORD = Pattern.compile("(?<![a-z])nhan phong(?![a-z])");
    /** v4-r3 group A: direction words of a relative price change, read back from the span; exactly one family must appear. */
    private static final Pattern PRICE_UP = Pattern.compile("(?<![a-z])(?:tang|them|noi|nang|cong)(?![a-z])");
    private static final Pattern PRICE_DOWN = Pattern.compile("(?<![a-z])(?:giam|bot|ha|tru)(?![a-z])");
    /** "còn X" / "lên X" / "xuống còn X" state the new value, not a difference: asked again (never computed). */
    private static final Pattern PRICE_TO = Pattern.compile("(?<![a-z])(?:con|thanh|bang)(?![a-z])");
    /**
     * v4-r3 (R128): ADD/SUBTRACT of maxPrice/minPrice. The amount is read back from the span (units and teencode as any v4
     * price) and must equal amountVnd; the direction words of the span must agree with the op. Code adds it to the confirmed
     * value: no base asks again, the result must stay positive and min ≤ max (criteria validation), and a maxPrice change keeps
     * the R128 referencePriceExclusive marker.
     */
    private static String priceOperation(HybridExtraction.Operation op, PriceText text, List<String> otherSpans, SearchCriteriaState criteria, Map<String, SearchCriteriaState.Slot> patch) {
        String span = text.span(op.span());
        var amount = PriceExpressions.money(span);
        if (amount == null || amount.compareTo(op.amountVnd()) != 0 || text.unreadNumber(span, otherSpans)) return "NUMBER_MISMATCH";
        boolean up = PRICE_UP.matcher(span).find(), down = PRICE_DOWN.matcher(span).find();
        if (up == down || (op.op() == HybridExtraction.Op.ADD) != up || PRICE_TO.matcher(span).find()) return "PRICE_DIRECTION";
        if (patch.containsKey(op.field())) return "OPERATION_CONFLICT";
        var base = criteria.confirmed(op.field());
        if (base == null || !base.isNumber()) return BASE_MISSING;
        var value = base.decimalValue().add(op.op() == HybridExtraction.Op.ADD ? amount : amount.negate());
        if (value.signum() <= 0) return "INVALID_VALUE";
        patch.put(op.field(), new SearchCriteriaState.Slot(JSON.getNodeFactory().numberNode(value), SearchCriteriaState.Origin.USER_PROVIDED));
        if (op.field().equals("maxPrice") && criteria.confirmed("referencePriceExclusive") != null && !patch.containsKey("referencePriceExclusive"))
            patch.put("referencePriceExclusive", new SearchCriteriaState.Slot(JSON.getNodeFactory().booleanNode(true), SearchCriteriaState.Origin.USER_PROVIDED));
        return null;
    }
    /**
     * v4-r5 group A read-back of a group reference, token by token (no new grammar): FIRST_TWO needs the number two ("hai"/"2")
     * and "đầu tiên"; CURRENT_PAIR needs a reference word of the retired forms R027 and its literals: "vừa tìm", "vừa rồi",
     * "đó" or "nào", or (dev run 2026-12-19, C1D-015) the demonstrative "này" ("hai cái này"). Code alone maps the group to
     * cards, and only when exactly two are shown; a span without its words is asked again (NUMBER_MISMATCH).
     */
    static boolean groupMismatch(HybridExtraction.ItemRef ref) {
        if (!ref.kind().group()) return false;
        var tokens = words(normalize(ref.span()));
        boolean two = false, first = false, current = false;
        for (int i = 0; i < tokens.size(); i++) {
            String token = tokens.get(i), next = i + 1 < tokens.size() ? tokens.get(i + 1) : "";
            try { two |= VietnameseNumbers.integer(token) == 2; } catch (IllegalArgumentException | ArithmeticException notANumber) { /* a word */ }
            first |= token.equals("dau") && next.equals("tien");
            current |= token.equals("vua") && (next.equals("tim") || next.equals("roi")) || token.equals("do") || token.equals("nao") || token.equals("nay");
        }
        return ref.kind() == HybridExtraction.RefKind.FIRST_TWO ? !(two && first) : !current;
    }
    /** v4-r5: the words of a normalized span (letters and digits; anything else separates), read without a regular expression. */
    static List<String> words(String normalizedSpan) {
        var out = new ArrayList<String>();
        var word = new StringBuilder();
        for (char c : (normalizedSpan + " ").toCharArray()) {
            if (c >= 'a' && c <= 'z' || c >= '0' && c <= '9') { word.append(c); continue; }
            if (!word.isEmpty()) { out.add(word.toString()); word.setLength(0); }
        }
        return out;
    }
    /** Recheck the whole utterance too, since a model can quote just one of several ordinals or omit the room noun. */
    private static boolean singleHotelReference(String sentence, HybridExtraction.ItemRef ref) {
        var tokens = words(sentence);
        int count = 0;
        for (int i = 0; i + 1 < tokens.size(); i++) {
            String word = tokens.get(i);
            if (!word.equals("thu") && !word.equals("so") && !word.equals("dau")) continue;
            if (ordinalIn(word + " " + tokens.get(i + 1)) < 1) continue;
            if (i > 0 && tokens.get(i - 1).equals("phong")) return false;
            count++;
        }
        return count == (ref.kind() == HybridExtraction.RefKind.ORDINAL ? 1 : 0);
    }
    /** v4-r3: an ORDINAL reference whose span does not state exactly that ordinal (read by code). */
    private static boolean ordinalMismatch(HybridExtraction.ItemRef ref) {
        return ref.kind() == HybridExtraction.RefKind.ORDINAL && ordinalIn(normalize(ref.span())) != ref.ordinal();
    }
    /**
     * v4-r3 group A: the one ordinal of a normalized span, read token by token ("đầu tiên"/"thứ nhất" = 1, "thứ|số N" with N in
     * digits or words, "thứ tư" = 4); -1 when none or several. No new grammar: numbers go through {@link VietnameseNumbers}.
     */
    static int ordinalIn(String normalizedSpan) {
        var tokens = words(normalizedSpan);
        int found = -1;
        for (int i = 0; i + 1 < tokens.size(); i++) {
            int value = -1;
            String token = tokens.get(i), next = tokens.get(i + 1);
            if (token.equals("dau") && next.equals("tien")) value = 1;
            else if (token.equals("thu") || token.equals("so")) {
                if (next.equals("nhat")) value = 1;
                else if (next.equals("tu")) value = 4;
                else try { value = VietnameseNumbers.integer(next); } catch (IllegalArgumentException | ArithmeticException notANumber) { value = -1; }
            }
            if (value < 1) continue;
            if (found >= 0 && found != value) return -1;
            found = value;
        }
        return found;
    }
    /** v4: a stay that is only a written check-out date after "trả phòng" (no check-in, nights or computed form). */
    private static boolean checkOutOnly(HybridExtraction.StayDraft stay, SearchCriteriaState criteria) {
        // Dev round 3: the model may repeat the current check-in; only that exact date counts as "no new check-in".
        var current = criteria.slots().get("checkIn");
        boolean noNewCheckIn = stay != null && (stay.checkIn() == null || current != null && stay.checkIn().toString().equals(current.value().asText()));
        return stay != null && stay.kind() == HybridExtraction.Kind.ABSOLUTE && noNewCheckIn && stay.checkOut() != null
                && stay.nights() == null && stay.v4() == null && CHECK_OUT_WORD.matcher(normalize(stay.span())).find();
    }
    /** The one number of an operation span ("thêm 1 người lớn", "dời 2 ngày", "ở thêm một đêm"); -1 when none or several. */
    private static int spanNumber(String grammarSpan) {
        var m = DIGITS.matcher(grammarSpan);
        if (!m.find()) return -1;
        int value = Integer.parseInt(m.group());
        return m.find() ? -1 : value;
    }
    /**
     * Number of a nights / SHIFT_DAYS operation span: the digits of the span as {@link #spanNumber}; with no digit, the one
     * number written in words directly before the single unit word ("o them mot dem", "rut ngan hai dem", "doi lai mot ngay").
     * Only reads a literal (no new grammar or regex); the shared {@link VietnameseNumbers#normalizeGrammar} is unchanged.
     * -1 when the span has no such number, several unit words, or digits that are not exactly one number.
     */
    static int operationNumber(String grammarSpan, String unit) {
        if (DIGITS.matcher(grammarSpan).find()) return spanNumber(grammarSpan);
        var tokens = new ArrayList<String>();
        for (var words = new StringTokenizer(grammarSpan, " "); words.hasMoreTokens(); ) tokens.add(words.nextToken());
        int at = tokens.indexOf(unit);
        if (at < 1 || tokens.lastIndexOf(unit) != at) return -1;
        for (int from = Math.max(0, at - 15); from < at; from++) {
            try { return VietnameseNumbers.integer(String.join(" ", tokens.subList(from, at))); }
            catch (IllegalArgumentException | ArithmeticException notANumber) { /* a shorter run may still be the number */ }
        }
        return -1;
    }

    /**
     * Phase 7: a type phrase made only of words the regex grammar already consumes as the search itself
     * ({@link VietnameseParser#FILLERS}: "khách sạn", "phòng", "chỗ") is not a type restriction; it is dropped.
     */
    private static HybridExtraction.Draft withoutGenericTypes(HybridExtraction.Draft draft) {
        if (draft.accommodationTypes().isEmpty()) return draft;
        var kept = draft.accommodationTypes().stream().filter(p -> !onlyFillers(normalize(p))).toList();
        return kept.size() == draft.accommodationTypes().size() ? draft
                : new HybridExtraction.Draft(draft.action(), draft.intent(), draft.slots(), draft.stay(), draft.unsupported(), kept, draft.amenities(), draft.v4());
    }
    private static List<String> catalogPhrases(HybridExtraction.Draft draft) {
        var all = new ArrayList<>(draft.accommodationTypes()); all.addAll(draft.amenities()); return all;
    }
    /** An accommodation-type phrase may be a bare accommodation noun ("resort"); that alone is its whole content. */
    private static boolean isAccommodationType(HybridExtraction.Draft draft, String phrase) { return draft.accommodationTypes().contains(phrase); }

    /** v5: positions of the (normalized) sentence inside a reported span of any source, an OTHER item included. */
    private static boolean[] covered(String sentence, ReportedSpans spans, boolean v4) {
        var covered = new boolean[sentence.length()];
        for (var span : spans.spans()) {
            int length = span.text().length();
            if (length == 0) continue;
            for (int at = sentence.indexOf(span.text()); at >= 0; at = sentence.indexOf(span.text(), at + 1)) {
                Arrays.fill(covered, at, at + length, true);
                if (span.source() != ReportedSpans.Source.PRICE) continue;
                // v6: the per-night scope right after a price span ("2 triệu một đêm") belongs to that price, not to the stay.
                int from = at + length;
                while (from < sentence.length() && (sentence.charAt(from) == ' ' || sentence.charAt(from) == ',')) from++;
                // "1 triệu đổ lại một đêm" with the span "1 triệu": the maximum word belongs to the price too.
                if (v4) for (String word : NluVocabulary.REVIEWED.ceilingAfter())
                    if (from > at + length && sentence.startsWith(VietnameseParser.normalize(word) + " ", from)) { from += VietnameseParser.normalize(word).length() + 1; break; }
                var scope = PER_NIGHT.matcher(sentence).region(from, sentence.length());
                if (scope.lookingAt()) Arrays.fill(covered, at, scope.end(), true);
            }
        }
        return covered;
    }
    /** Spans whose numbers are never the first of two alternatives for a count: a date, a hotel name, a room feature. */
    private static final Set<ReportedSpans.Source> NOT_A_NUMBER_SLOT = Set.copyOf(EnumSet.complementOf(EnumSet.of(ReportedSpans.Source.COUNT, ReportedSpans.Source.PRICE,
            ReportedSpans.Source.STARS, ReportedSpans.Source.OPERATION)));
    /** The count of a span is not a whole number of the sentence: a part of one ("hai phòng" of "mười hai phòng") or one of two ("hai, ba phòng"). */
    private static boolean partOfNumber(SentenceNumbers written, String span, ReportedSpans spans) {
        String text = normalize(span);
        return written.cutsCount(text) || written.oneOfTwo(text, false, spans.texts(NOT_A_NUMBER_SLOT).toList());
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
    private static boolean allWithin(ReportedSpans spans, Set<ReportedSpans.Source> sources, String sentence) {
        return spans.texts(sources).allMatch(text -> !text.isEmpty() && sentence.contains(text));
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
        return VietnameseNumbers.only(switch (field) { case "adults" -> ADULTS; case "children" -> CHILDREN; default -> ROOMS; }, span).orElse(-1);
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
    /** v4-r5 guard A: the hotel name has no letter once a leading accommodation noun is removed. */
    static boolean numericHotelName(String value) {
        return bareHotelName(value).codePoints().noneMatch(Character::isLetter);
    }
    /** The normalized hotel name without a leading accommodation noun ("khách sạn tên X" → "x"). */
    private static String bareHotelName(String value) {
        String name = normalize(value);
        var leading = LEADING_ACCOMMODATION.matcher(name);
        return leading.find() ? name.substring(leading.end()) : name;
    }
    /** v4-r6 guard C: the hotel name, without a leading accommodation noun, equals the reported cityName or a reviewed label. */
    static boolean hotelNameIsDestination(String value, String reportedCity) {
        String name = bareHotelName(value).strip(); // a U+2028 after the noun survives normalize; hotelNamePosition keeps it
        if (name.isEmpty()) return false;
        if (reportedCity != null && name.equals(normalize(reportedCity).strip())) return true;
        return DestinationLabels.reviewedDefaults().matches(name).containsKey(name);
    }
    /** v4-r5 guard B: a reviewed destination in the sentence that no reported span of the draft contains. */
    static boolean unreportedDestination(String sentence, HybridExtraction.Draft draft) {
        var labels = DestinationLabels.reviewedDefaults();
        var found = labels.matches(sentence);
        if (found.isEmpty()) return false;
        var spans = ReportedSpans.of(draft).texts(ReportedSpans.DESTINATION).toList();
        return found.keySet().stream().anyMatch(alias -> spans.stream().noneMatch(span -> labels.mentions(alias, span)));
    }
    /** hotelName is only a name right after an accommodation noun (optionally "tên"), no place preposition between. */
    static boolean hotelNamePosition(String value, String sentence) {
        String name = bareHotelName(value);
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
        return onlyFillers(NO_FILTER_CONTENT.matcher(span).replaceAll(" "));
    }
    /** Every word is one the grammar drops. Not {@link #words}: there any other character separates, so "a+b" would be two fillers. */
    private static boolean onlyFillers(String text) { return allIn(VietnameseParser.FILLERS, text.split("[\\s.,/]+")); }
    private static boolean allIn(Set<String> known, String[] tokens) {
        for (String token : tokens) if (!token.isEmpty() && !known.contains(token)) return false;
        return true;
    }
    private static boolean maskedPiiOnly(String span) {
        if (!span.contains(PiiRedactor.PHONE_MASK) && !span.contains(PiiRedactor.EMAIL_MASK)) return false;
        return allIn(PII_WORDS, normalize(span).split("[\\s.,]+")); // no "/" here, unlike onlyFillers: "sđt/[SĐT]" stays reported
    }
    /** "5 tối 8/12" is an evening, not "5 tới 8/12": told apart while the accents are there, both are "toi" once normalized. */
    private static String evening(String span) {
        return java.text.Normalizer.normalize(span, java.text.Normalizer.Form.NFC).toLowerCase(Locale.ROOT).replace("tối", "buổi tối");
    }
    private static RelativeDateResolver.Stay stay(HybridExtraction.StayDraft draft, LocalDate today) {
        String span = normalize(draft.span());
        Optional<RelativeDateResolver.Stay> computed;
        if (draft.kind() == HybridExtraction.Kind.RELATIVE) {
            if (!RelativeDateResolver.expresses(draft.relative(), draft.days(), span)) return null;
            computed = RelativeDateResolver.relative(draft.relative(), draft.days(), today);
        } else computed = RelativeDateResolver.absolute(normalize(evening(draft.span())), today);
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
