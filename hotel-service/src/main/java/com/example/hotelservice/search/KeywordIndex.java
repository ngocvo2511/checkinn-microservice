package com.example.hotelservice.search;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * BM25 with one document per hotel. PostgreSQL's ts_rank does not weigh rare words higher, so common Vietnamese
 * syllables would dominate it.
 */
final class KeywordIndex {
    private static final double K1 = 1.2;
    private static final double B = 0.75;
    private static final double SOURCE_SHARE = 0.5;
    private static final Pattern WORD_GAP = Pattern.compile("[^\\p{L}\\p{N}]+");
    // Pairs must not join words across punctuation.
    private static final Pattern PHRASE_GAP = Pattern.compile("[^\\p{L}\\p{N}\\s]+|\\R+");
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");

    record Text(UUID hotelId, SourceType type, String content) {}

    record Hit(double score, Set<SourceType> sources) {}

    private static final class Posting {
        private int count;
        private final EnumSet<SourceType> sources = EnumSet.noneOf(SourceType.class);
    }

    private static final class Vocabulary {
        private final Map<String, Map<UUID, Posting>> postings = new HashMap<>();
    }

    private final long revision;
    private final Vocabulary accented = new Vocabulary();
    private final Vocabulary plain = new Vocabulary();
    private final Map<UUID, Integer> lengths = new HashMap<>();
    private final double averageLength;

    KeywordIndex(long revision, Collection<Text> texts) {
        this.revision = revision;
        for (var text : texts) {
            var terms = terms(text.content());
            lengths.merge(text.hotelId(), terms.size(), Integer::sum);
            for (String term : terms) {
                add(accented, term, text);
                add(plain, withoutAccents(term), text);
            }
        }
        averageLength = lengths.values().stream().mapToInt(Integer::intValue).average().orElse(1);
    }

    long revision() {
        return revision;
    }

    boolean contains(UUID hotelId) {
        return lengths.containsKey(hotelId);
    }

    /** Only hotels that contain at least one query term. */
    Map<UUID, Hit> search(String query, Set<UUID> hotelIds) {
        var terms = new LinkedHashSet<>(terms(query));
        boolean typedWithoutAccents = terms.stream().allMatch(t -> t.equals(withoutAccents(t)));
        var vocabulary = typedWithoutAccents ? plain : accented;
        Map<UUID, Double> scores = new HashMap<>();
        Map<UUID, Map<SourceType, Double>> evidence = new HashMap<>();
        for (String term : terms) {
            var postings = vocabulary.postings.getOrDefault(term, Map.of());
            double rarity = Math.log(1 + (lengths.size() - postings.size() + 0.5) / (postings.size() + 0.5));
            postings.forEach((hotelId, posting) -> {
                if (!hotelIds.contains(hotelId)) return;
                double length = K1 * (1 - B + B * lengths.get(hotelId) / averageLength);
                scores.merge(hotelId, rarity * posting.count * (K1 + 1) / (posting.count + length), Double::sum);
                for (var source : posting.sources) evidence.computeIfAbsent(hotelId, id -> new HashMap<>()).merge(source, rarity, Double::sum);
            });
        }
        Map<UUID, Hit> hits = new HashMap<>();
        scores.forEach((hotelId, score) -> hits.put(hotelId, new Hit(score, strongest(evidence.get(hotelId)))));
        return hits;
    }

    /** Common words occur in every source, so only sources close to the best one explain the match. */
    private static Set<SourceType> strongest(Map<SourceType, Double> evidence) {
        double best = evidence.values().stream().mapToDouble(Double::doubleValue).max().orElse(0);
        var result = EnumSet.noneOf(SourceType.class);
        evidence.forEach((source, weight) -> { if (weight >= best * SOURCE_SHARE) result.add(source); });
        return result;
    }

    private static void add(Vocabulary vocabulary, String term, Text text) {
        var posting = vocabulary.postings.computeIfAbsent(term, t -> new HashMap<>()).computeIfAbsent(text.hotelId(), id -> new Posting());
        posting.count++;
        posting.sources.add(text.type());
    }

    /** Syllables and pairs of neighbouring syllables, because most Vietnamese words are two syllables: "ban công". */
    static List<String> terms(String text) {
        List<String> terms = new ArrayList<>();
        for (String phrase : PHRASE_GAP.split(Normalizer.normalize(text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT))) {
            String previous = null;
            for (String word : WORD_GAP.split(phrase)) {
                if (word.isEmpty()) continue;
                terms.add(word);
                if (previous != null) terms.add(previous + " " + word);
                previous = word;
            }
        }
        return terms;
    }

    static String withoutAccents(String text) {
        return MARKS.matcher(Normalizer.normalize(text, Normalizer.Form.NFD)).replaceAll("").replace('đ', 'd').replace('Đ', 'D');
    }
}
