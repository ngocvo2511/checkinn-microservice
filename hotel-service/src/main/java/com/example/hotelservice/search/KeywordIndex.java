package com.example.hotelservice.search;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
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
    // WORD_GAP removes this character from every text, so it cannot clash with a word.
    private static final String NEGATED = "!";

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
        var vocabulary = vocabulary(terms);
        Map<UUID, Double> scores = new HashMap<>();
        Map<UUID, Map<SourceType, Double>> evidence = new HashMap<>();
        for (String term : terms) {
            var postings = vocabulary.postings.getOrDefault(term, Map.of());
            double rarity = rarity(postings.size());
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

    /**
     * How much of a wish the hotel's own texts deny, from 0 to 1: "không có hồ bơi" for "có hồ bơi", and also "ồn ào"
     * for "không ồn ào". A hotel that never mentions the wish is missing from the map.
     */
    Map<UUID, Double> denials(String wish, Set<UUID> hotelIds) {
        var terms = new LinkedHashSet<>(terms(wish));
        var vocabulary = vocabulary(terms);
        // Single syllables are too ambiguous when the wish has pairs.
        if (terms.stream().anyMatch(KeywordIndex::isPair)) terms.removeIf(term -> !isPair(term));
        Map<UUID, Double> denials = new HashMap<>();
        double total = 0;
        for (String term : terms) {
            var stated = vocabulary.postings.getOrDefault(term, Map.of());
            var denied = vocabulary.postings.getOrDefault(opposite(term), Map.of());
            var known = new HashSet<>(stated.keySet());
            known.addAll(denied.keySet());
            if (known.isEmpty()) continue;
            double rarity = rarity(known.size());
            total += rarity;
            denied.forEach((hotelId, posting) -> {
                if (!hotelIds.contains(hotelId)) return;
                int same = stated.containsKey(hotelId) ? stated.get(hotelId).count : 0;
                denials.merge(hotelId, rarity * posting.count / (posting.count + same), Double::sum);
            });
        }
        double all = total;
        denials.replaceAll((hotelId, weight) -> weight / all);
        return denials;
    }

    private Vocabulary vocabulary(Set<String> terms) {
        return terms.stream().allMatch(t -> t.equals(withoutAccents(t))) ? plain : accented;
    }

    private double rarity(int hotels) {
        return Math.log(1 + (lengths.size() - hotels + 0.5) / (hotels + 0.5));
    }

    private static boolean isPair(String term) {
        return term.indexOf(' ') > 0;
    }

    private static String opposite(String term) {
        return term.startsWith(NEGATED) ? term.substring(NEGATED.length()) : NEGATED + term;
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

    /**
     * Syllables and pairs of neighbouring syllables, because most Vietnamese words are two syllables: "ban công". Denied
     * ones are other terms than stated ones, so "không có hồ bơi" is not found by "hồ bơi".
     */
    static List<String> terms(String text) {
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        List<List<String>> phrases = new ArrayList<>();
        List<Boolean> answered = new ArrayList<>();
        var gap = PHRASE_GAP.matcher(normalized);
        int from = 0;
        while (from <= normalized.length()) {
            boolean found = gap.find(from);
            var words = WORD_GAP.splitAsStream(normalized.substring(from, found ? gap.start() : normalized.length())).filter(w -> !w.isEmpty()).toList();
            if (!words.isEmpty()) {
                phrases.add(words);
                answered.add(found && (gap.group().contains("?") || gap.group().contains(":")));
            }
            if (!found) break;
            from = gap.end();
        }
        List<String> terms = new ArrayList<>();
        for (int i = 0; i < phrases.size(); i++) {
            var words = phrases.get(i);
            var negated = NegatedWords.in(words);
            // "Có thang máy không? Không có." and "Thú cưng: Không cho phép." deny what the question or heading names.
            if (answered.get(i) && i + 1 < phrases.size() && NegatedWords.opensWithDenial(phrases.get(i + 1))) Arrays.fill(negated, true);
            for (int w = 0; w < negated.length; w++) {
                String mark = negated[w] ? NEGATED : "";
                terms.add(mark + words.get(w));
                if (w > 0 && negated[w - 1] == negated[w]) terms.add(mark + words.get(w - 1) + " " + words.get(w));
            }
        }
        return terms;
    }

    /**
     * The terms without the difference between stated and denied: "không nhận thú cưng" does answer a question about pets.
     */
    static List<String> topicTerms(String text) {
        return terms(text).stream().map(term -> term.startsWith(NEGATED) ? term.substring(NEGATED.length()) : term).toList();
    }

    static String withoutAccents(String text) {
        return MARKS.matcher(Normalizer.normalize(text, Normalizer.Form.NFD)).replaceAll("").replace('đ', 'd').replace('Đ', 'D');
    }
}
