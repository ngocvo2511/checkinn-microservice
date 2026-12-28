package com.example.aiagent.nlu;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.*;

/**
 * Reviewed NLU word lists, read once from the classpath ({@value #RESOURCE}). There is no external override: a word changes
 * through a pull request. A missing or invalid file fails class initialization, and with it the service start, because an
 * empty list would silently change what a sentence means. This class must not depend on the parser, which initializes from it.
 */
record NluVocabulary(int version, List<String> destinations, List<String> fillers, List<String> unsupportedCriteria,
                     List<String> guestGroups, List<String> soloGuests, List<String> positionWords, List<String> reportedWords,
                     List<String> reportedFragments, List<String> distanceWords, List<String> contactWords, List<String> accommodationNouns,
                     List<String> ceilingBefore, List<String> ceilingAfter, List<String> ceilingBlockers, List<String> floorWords, List<String> guestCompanions,
                     List<String> refusalWords, List<String> refusalLinks, List<String> refusedPositions, List<String> hotelAttributes) {
    static final String RESOURCE = "/nlu/vietnamese-vocabulary-v1.json";
    static final NluVocabulary REVIEWED = load(NluVocabulary.class.getResourceAsStream(RESOURCE));

    NluVocabulary {
        if (version != 1) throw new IllegalArgumentException("Unsupported vocabulary version");
        destinations = checked("destinations", destinations, false);
        fillers = checked("fillers", fillers, true);
        unsupportedCriteria = checked("unsupportedCriteria", unsupportedCriteria, true);
        guestGroups = checked("guestGroups", guestGroups, true);
        soloGuests = checked("soloGuests", soloGuests, true);
        positionWords = checked("positionWords", positionWords, true);
        reportedWords = checked("reportedWords", reportedWords, true);
        reportedFragments = checked("reportedFragments", reportedFragments, true);
        distanceWords = checked("distanceWords", distanceWords, true);
        contactWords = checked("contactWords", contactWords, true);
        accommodationNouns = checked("accommodationNouns", accommodationNouns, true);
        // With accents, like destinations: "đổ lại" is told from "đó lại" where the sentence has accents.
        ceilingBefore = checked("ceilingBefore", ceilingBefore, false);
        ceilingAfter = checked("ceilingAfter", ceilingAfter, false);
        ceilingBlockers = checked("ceilingBlockers", ceilingBlockers, true);
        floorWords = checked("floorWords", floorWords, false);
        guestCompanions = checked("guestCompanions", guestCompanions, false);
        // As typed, with and without accents: "bỏ" refuses, "bo" (in "bo bien") does not.
        refusalWords = checked("refusalWords", refusalWords, false);
        refusalLinks = checked("refusalLinks", refusalLinks, false);
        refusedPositions = checked("refusedPositions", refusedPositions, false);
        // With accents: "thú cưng" is told from "(mùa) thu cũng" where the sentence has accents.
        hotelAttributes = checked("hotelAttributes", hotelAttributes, false);
    }
    static NluVocabulary load(InputStream resource) {
        if (resource == null) throw new IllegalStateException("Missing NLU vocabulary " + RESOURCE);
        try (resource) {
            return JsonMapper.builder().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                    .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .build().readValue(resource, NluVocabulary.class);
        } catch (IOException invalid) { throw new IllegalStateException("Invalid NLU vocabulary " + RESOURCE, invalid); }
    }
    /** Substring match without word boundaries: "xho boix" matches too. {@code text} is normalized. */
    boolean mentionsUnsupported(String text) { return unsupportedCriteria.stream().anyMatch(text::contains); }
    /** Both lists as one, in order. */
    static List<String> join(List<String> first, List<String> second) { return Stream.concat(first.stream(), second.stream()).toList(); }
    /** One pattern for whole phrases (no letter right before or after). The first listed phrase wins at a position, so order matters. */
    static Pattern wholePhrase(List<String> phrases) {
        return Pattern.compile("(?<![a-z])(?:" + phrases.stream().map(Pattern::quote).collect(Collectors.joining("|")) + ")(?![a-z])");
    }
    private static List<String> checked(String name, List<String> words, boolean normalized) {
        if (words == null || words.isEmpty()) throw new IllegalArgumentException("Empty vocabulary list " + name);
        for (String word : words)
            if (word == null || word.isBlank() || normalized && !normalized(word)) throw new IllegalArgumentException("Invalid word in " + name);
        if (new HashSet<>(words).size() != words.size()) throw new IllegalArgumentException("Duplicate word in " + name);
        return List.copyOf(words);
    }
    /** The form {@link VietnameseParser#normalize} produces for words: a-z only, single inner spaces. */
    private static boolean normalized(String word) {
        char previous = ' ';
        for (char c : word.toCharArray()) {
            if (c == ' ' ? previous == ' ' : c < 'a' || c > 'z') return false;
            previous = c;
        }
        return previous != ' ';
    }
}
