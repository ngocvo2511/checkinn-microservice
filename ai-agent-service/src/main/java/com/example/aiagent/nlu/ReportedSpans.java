package com.example.aiagent.nlu;

import static com.example.aiagent.nlu.ReportedSpans.Source.*;

import java.util.*;
import java.util.stream.Stream;

/**
 * The spans of one draft, normalized once, each with what the model reported it as. Every check of {@link ExtractionValidator}
 * names the sources it accepts, because a span proves only what it was reported as: a destination inside a wide stay span
 * ("ngày mai ở Huế") was not reported as a destination.
 */
record ReportedSpans(List<Span> spans) {
    /** PLACE = cityName/hotelName; COUNT = occupancy; PRICE and STARS = the slots and the v4 forms; STAY = stay, nights and check-out weekday. */
    enum Source { PLACE, COUNT, PRICE, STARS, STAY, OPERATION, CORRECTION, REFERENCE, RESET, PHRASE, UNSUPPORTED }
    record Span(Source source, String text) {}
    /** Everything the draft reads or applies: all but the unsupported items. */
    static final Set<Source> READ = Set.copyOf(EnumSet.complementOf(EnumSet.of(UNSUPPORTED)));
    /** Where a destination counts as reported; never a stay, price, star, count, reset or catalog span (guard B, ADV10H4-077). */
    static final Set<Source> DESTINATION = Set.of(PLACE, OPERATION, CORRECTION, REFERENCE, UNSUPPORTED);

    static ReportedSpans of(HybridExtraction.Draft draft) {
        var out = new ArrayList<Span>();
        draft.slots().forEach((field, slot) -> add(out, switch (field) {
            case "cityName", "hotelName" -> PLACE; case "minPrice", "maxPrice" -> PRICE; case "starRatings" -> STARS; default -> COUNT;
        }, slot.span()));
        var stay = draft.stay();
        if (stay != null) { add(out, STAY, stay.span()); if (stay.nightsSpan() != null) add(out, STAY, stay.nightsSpan()); }
        for (var item : draft.unsupported()) add(out, UNSUPPORTED, item.span()); // OTHER and masked contact items too
        for (String phrase : draft.accommodationTypes()) add(out, PHRASE, phrase);
        for (String phrase : draft.amenities()) add(out, PHRASE, phrase);
        var v4 = draft.v4();
        if (v4 != null) {
            if (v4.price() != null) add(out, PRICE, v4.price().span());
            if (v4.starsAtLeastSpan() != null) add(out, STARS, v4.starsAtLeastSpan());
            for (var operation : v4.operations()) add(out, OPERATION, operation.span());
            for (String correction : v4.corrections()) add(out, CORRECTION, correction);
            if (v4.target() != null) add(out, REFERENCE, v4.target().span());
            for (var ref : v4.compare()) add(out, REFERENCE, ref.span());
            if (v4.resetSpan() != null) add(out, RESET, v4.resetSpan());
            if (stay != null && stay.v4() != null && stay.v4().until() != null) add(out, STAY, stay.v4().until().span());
        }
        return new ReportedSpans(List.copyOf(out));
    }
    private static void add(List<Span> out, Source source, String span) { out.add(new Span(source, ExtractionValidator.normalize(span))); }
    Stream<String> texts(Set<Source> sources) { return spans.stream().filter(span -> sources.contains(span.source())).map(Span::text); }
}
