package com.example.aiagent.nlu;

import com.example.aiagent.orchestration.SearchCriteriaState;
import com.fasterxml.jackson.databind.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.regex.*;

/**
 * Phase 4 replacement of literal corroboration for the HYBRID path: the model may read a sentence the regex grammar
 * could not, but nothing it says is applied unless code can re-derive it from the same (masked) sentence.
 * <ul>
 *   <li>every span must occur in the sentence (after normalization);</li>
 *   <li>numbers (occupancy, prices, stars, nights) are parsed by code from the span and must equal the value;</li>
 *   <li>dates are computed by {@link RelativeDateResolver}; a model date that differs is rejected;</li>
 *   <li>inferred values (and year-less / weekend / "N ngày nữa" dates) become {@link SearchCriteriaState.Origin#MODEL_PROPOSED};</li>
 *   <li>unsupported requests are reported, never dropped; the whole draft is atomic;</li>
 *   <li>the resulting patch is re-validated by {@link SearchCriteriaState#update}.</li>
 * </ul>
 */
public final class ExtractionValidator {
    public enum Kind { ACCEPTED, UNSUPPORTED, CLARIFY, REJECTED, INVALID_CRITERIA }
    /**
     * @param destinationToResolve non-null when the accepted cityName is not a reviewed label and must be resolved through A06
     * @param reason short code for metrics/tests (never shown to users)
     */
    public record Outcome(Kind kind, Map<String, SearchCriteriaState.Slot> patch, HybridExtraction.Intent intent,
                          List<HybridExtraction.UnsupportedCategory> unsupported, String destinationToResolve,
                          String reason, RuntimeException invalid) {
        public Outcome { patch = Map.copyOf(patch); unsupported = List.copyOf(unsupported); }
        static Outcome rejected(String reason) { return new Outcome(Kind.REJECTED, Map.of(), null, List.of(), null, reason, null); }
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
    /** Phrases that imply adults only; generic "N người" (may include children) is never inferred. */
    private static final Pattern PEOPLE = Pattern.compile("(?<![a-z])(?:vo chong|cap doi|ban be|dong nghiep)(?![a-z])");
    private static final Pattern GENERIC_PEOPLE = Pattern.compile("(?<![a-z0-9])" + NUMBER + " nguoi(?! lon)(?![a-z])");
    private static final Pattern STARS = Pattern.compile("(?<![0-9])([1-5]) sao(?![a-z])");
    private static final Pattern MONEY = Pattern.compile("(?<![0-9.,])([0-9]{1,12}(?:[.,][0-9]{1,3})*) ?(trieu|tr|nghin|ngan|k|vnd|dong)(?![a-z])");
    /**
     * Constraints the regex grammar already knows are unsupported (or negations it will not reinterpret). A draft must
     * list each occurrence under {@code unsupported}; a model that silently drops one is rejected, never half-applied.
     */
    private static final Pattern KNOWN_UNSUPPORTED = Pattern.compile("gan bien|ho boi|bai do xe|tien ich|sap xep|re nhat|gan nhat|gia thap nhat|khong phai");
    private static final Pattern PER_NIGHT = Pattern.compile("moi dem|/ ?dem|(?:1|mot) dem|moi phong moi dem|/phong/dem|mot phong mot dem");

    private ExtractionValidator() {}

    /** Normalized comparison form shared by sentence and spans (accentless, lower case, quotes/brackets removed). */
    static String normalize(String text) {
        return VietnameseParser.normalize(text).replaceAll("[\"“”‘’'!?;:()\\[\\]]", " ").replaceAll("\\s+", " ").strip();
    }

    public static Outcome validate(HybridExtraction.Draft draft, String maskedUtterance, SearchCriteriaState criteria, Clock clock) {
        String sentence = normalize(maskedUtterance);
        // Spans first: anything not literally in the sentence makes the whole draft untrustworthy.
        for (var item : draft.unsupported()) if (!within(item.span(), sentence)) return Outcome.rejected("SPAN_NOT_IN_SENTENCE");
        for (var slot : draft.slots().values()) if (!within(slot.span(), sentence)) return Outcome.rejected("SPAN_NOT_IN_SENTENCE");
        if (draft.stay() != null && (!within(draft.stay().span(), sentence)
                || draft.stay().nightsSpan() != null && !within(draft.stay().nightsSpan(), sentence))) return Outcome.rejected("SPAN_NOT_IN_SENTENCE");
        var known = KNOWN_UNSUPPORTED.matcher(sentence);
        while (known.find()) {
            String constraint = known.group();
            if (draft.unsupported().stream().noneMatch(u -> normalize(u.span()).contains(constraint))) return Outcome.rejected("UNREPORTED_CONSTRAINT");
        }
        // Same rule as the regex grammar: generic people are ambiguous; the whole sentence is asked again.
        if (GENERIC_PEOPLE.matcher(VietnameseNumbers.normalizeGrammar(sentence)).find()) return Outcome.rejected("AMBIGUOUS_PEOPLE");
        if (!draft.unsupported().isEmpty())
            return new Outcome(Kind.UNSUPPORTED, Map.of(), draft.intent(), draft.unsupported().stream().map(HybridExtraction.Unsupported::category).distinct().toList(), null, "UNSUPPORTED", null);
        if (draft.action() == HybridExtraction.Action.CLARIFY) return new Outcome(Kind.CLARIFY, Map.of(), draft.intent(), List.of(), null, "MODEL_CLARIFY", null);
        if (draft.slots().isEmpty() && draft.stay() == null) return Outcome.rejected("EMPTY");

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
                patch.put("hotelName", slot(value, false));
            }
            // Occupancy: numbers re-parsed from the span; only adults may be an inferred proposal.
            boolean inferredGroup = false;
            for (String field : List.of("adults", "children", "rooms")) {
                var draftSlot = draft.slots().get(field);
                if (draftSlot == null) continue;
                int value = draftSlot.value().intValue();
                String span = normalize(draftSlot.span());
                if (draftSlot.inferred()) {
                    if (!field.equals("adults") || value < 1 || !PEOPLE.matcher(span).find()) return Outcome.rejected("INFERRED_OCCUPANCY");
                    inferredGroup = true;
                } else if (count(field, span) != value) return Outcome.rejected("NUMBER_MISMATCH");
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
            // Prices: never inferred, exact VND amount from the span, explicit per-room-night scope, inclusive bound only.
            for (String field : List.of("minPrice", "maxPrice")) {
                var draftSlot = draft.slots().get(field);
                if (draftSlot == null) continue;
                String span = normalize(draftSlot.span());
                if (draftSlot.inferred()) return Outcome.rejected("INFERRED_PRICE");
                if (span.contains("duoi") || !PER_NIGHT.matcher(sentence).find()) return Outcome.rejected("PRICE_SCOPE");
                var amount = money(span);
                if (amount == null || amount.compareTo(draftSlot.value().decimalValue()) != 0) return Outcome.rejected("NUMBER_MISMATCH");
                patch.put(field, new SearchCriteriaState.Slot(JSON.getNodeFactory().numberNode(amount), SearchCriteriaState.Origin.USER_PROVIDED));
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
            // Stay: dates are computed by code from the span; a model date must agree.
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
        try { criteria.update(patch, clock); }
        catch (RuntimeException invalid) { return new Outcome(Kind.INVALID_CRITERIA, Map.of(), draft.intent(), List.of(), null, "CRITERIA_VALIDATOR", invalid); }
        return new Outcome(Kind.ACCEPTED, patch, draft.intent(), List.of(), destination, "ACCEPTED", null);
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
    private static BigDecimal money(String span) {
        var m = MONEY.matcher(VietnameseNumbers.normalizeGrammar(span));
        if (!m.find()) return null;
        String digits = m.group(1), unit = m.group(2);
        BigDecimal amount;
        if (unit.equals("vnd") || unit.equals("dong")) {
            // Thousands separators only (2.000.000 / 2,000,000); never a decimal VND amount.
            if (!digits.matches("[0-9]{1,12}|[0-9]{1,3}(?:[.,][0-9]{3})+")) return null;
            amount = new BigDecimal(digits.replaceAll("[.,]", ""));
        } else {
            if (!digits.matches("[0-9]{1,9}(?:[.,][0-9]{1,3})?")) return null;
            amount = new BigDecimal(digits.replace(',', '.')).multiply(switch (unit) {
                case "trieu", "tr" -> BigDecimal.valueOf(1_000_000); default -> BigDecimal.valueOf(1_000); });
        }
        return m.find() ? null : amount;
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
