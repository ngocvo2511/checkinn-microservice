package com.example.aiagent.nlu;

import com.example.aiagent.orchestration.ConversationState;
import com.example.aiagent.orchestration.SearchCriteriaState;
import com.fasterxml.jackson.databind.node.TextNode;
import java.text.Normalizer;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * City names of the hotel catalog, read by the offline grammar next to the reviewed labels. The grammar drops accents, where
 * "hai phòng" is also Hải Phòng and "hỏi ăn" is also Hội An, so these names count only when typed with their accents.
 */
public final class CatalogCities {
    public static final CatalogCities NONE = new CatalogCities(List.of());
    private static final int MAX_NAMES = 500;
    /** Stands in for the name, so that no word of it ("hai", "phong") is read as a count or a filter. */
    private static final String STAND_IN = "zqcity";
    private static final Pattern QUOTE = Pattern.compile("[\"“”]");
    private static final Pattern SPACES = Pattern.compile("\\s+");
    private final Map<String, String> names, withoutAccents;
    private final Pattern anywhere, asDestination;

    public CatalogCities(Collection<String> catalog) {
        var reviewed = DestinationLabels.reviewedDefaults();
        var found = new LinkedHashMap<String, String>();
        for (String raw : catalog) {
            if (found.size() == MAX_NAMES) break;
            String name = raw == null ? "" : clean(raw);
            try { DestinationLabels.validateQuery(name); } catch (IllegalArgumentException unusable) { continue; }
            if (reviewed.matches(VietnameseParser.normalize(name)).isEmpty()) found.putIfAbsent(name.toLowerCase(Locale.ROOT), name);
        }
        names = Collections.unmodifiableMap(found);
        var plain = new HashMap<String, String>(); var shared = new HashSet<String>();
        for (String name : found.values()) if (plain.putIfAbsent(VietnameseParser.normalize(name), name) != null) shared.add(VietnameseParser.normalize(name));
        plain.keySet().removeAll(shared);
        withoutAccents = Map.copyOf(plain);
        String any = found.keySet().stream().sorted(Comparator.comparingInt(String::length).reversed()).map(Pattern::quote).collect(Collectors.joining("|"));
        anywhere = found.isEmpty() ? null : Pattern.compile("(?iu)(?<![\\p{L}\\p{N}])(?:" + any + ")(?![\\p{L}\\p{N}])");
        asDestination = found.isEmpty() ? null : Pattern.compile("(?iu)(?<![\\p{L}\\p{N}])(ở|o|tại|tai|đổi sang|doi sang|khách sạn|khach san) (" + any + ")(?![\\p{L}\\p{N}])");
    }
    public int size() { return names.size(); }

    /**
     * The city meant by words already known to be a place, so "hoi an" is safe here. Null for another accented spelling
     * ("Hội Ân") and for a spelling two cities share.
     */
    public String named(String place) {
        String text = clean(place).toLowerCase(Locale.ROOT), plain = VietnameseParser.normalize(text);
        return text.equals(plain) ? names.getOrDefault(text, withoutAccents.get(plain)) : names.get(text);
    }
    /** The grammar's reading of a sentence naming exactly one of these cities, or empty unless it understood all of it. */
    public Optional<VietnameseContextResolver.Resolution> resolve(VietnameseContextResolver resolver, String message, ConversationState state, Clock clock) {
        if (names.isEmpty()) return Optional.empty();
        String text = clean(message);
        if (QUOTE.matcher(text).find() || anywhere.matcher(text).results().count() != 1
                || !DestinationLabels.reviewedDefaults().matches(VietnameseParser.normalize(text)).isEmpty()) return Optional.empty();
        var mention = asDestination.matcher(text);
        if (!mention.find()) return Optional.empty();
        String lead = mention.group(1), name = names.get(mention.group(2).toLowerCase(Locale.ROOT));
        // After "khách sạn" a quoted text is a hotel name to the grammar.
        if (VietnameseParser.normalize(lead).equals("khach san")) lead += " ở";
        String sentence = text.substring(0, mention.start()) + lead + " \"" + STAND_IN + "\"" + text.substring(mention.end());
        VietnameseContextResolver.Resolution read;
        try { read = resolver.resolve(sentence, state, clock); }
        catch (IllegalArgumentException | DateTimeException | VietnameseContextResolver.ValidationFailure unread) { return Optional.empty(); }
        var city = read.patch().get("cityName");
        if (read.clarification() != null || city == null || !city.value().asText().equals(STAND_IN)) return Optional.empty();
        var patch = new HashMap<>(read.patch());
        patch.put("cityName", new SearchCriteriaState.Slot(TextNode.valueOf(name), city.origin()));
        return Optional.of(new VietnameseContextResolver.Resolution(patch, read.reset(), read.automaticBrowse(), read.selectedIntent(),
                read.hotelOrdinal(), read.comparison(), null, read.retainSelection()));
    }
    private static String clean(String text) { return SPACES.matcher(Normalizer.normalize(text, Normalizer.Form.NFC)).replaceAll(" ").strip(); }
}
