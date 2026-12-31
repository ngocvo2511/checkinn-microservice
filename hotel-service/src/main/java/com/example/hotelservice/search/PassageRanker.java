package com.example.hotelservice.search;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Orders passages for one question. Unlike the hotel search, which only needs an order, a caller must also be able to
 * tell "nothing here answers this", so the score is absolute: 0 (unrelated) to 1.
 */
final class PassageRanker {
    static final double KEYWORD_SHARE = 0.3;
    // E5 similarities of unrelated Vietnamese texts start near 0.76 and close paraphrases end near 0.92.
    private static final double UNRELATED = 0.76;
    private static final double SAME = 0.92;

    /** {@code similarity}: cosine of the question and the passage. */
    record Candidate<T>(T passage, String text, double similarity) {}

    record Ranked<T>(T passage, double score) {}

    private PassageRanker() {}

    static <T> List<Ranked<T>> rank(String question, Collection<Candidate<T>> candidates, int limit) {
        var asked = new LinkedHashSet<>(KeywordIndex.topicTerms(question));
        boolean typedWithoutAccents = typedWithoutAccents(question);
        List<Set<String>> terms = candidates.stream().map(c -> terms(c.text(), typedWithoutAccents)).toList();
        Map<String, Double> rarity = new HashMap<>();
        for (String term : asked) {
            long found = terms.stream().filter(t -> t.contains(term)).count();
            rarity.put(term, Math.log(1 + (terms.size() - found + 0.5) / (found + 0.5)));
        }
        double all = rarity.values().stream().mapToDouble(Double::doubleValue).sum();
        var index = terms.iterator();
        return candidates.stream().map(c -> {
            var present = index.next();
            double matched = asked.stream().filter(present::contains).mapToDouble(rarity::get).sum();
            double meaning = Math.clamp((c.similarity() - UNRELATED) / (SAME - UNRELATED), 0, 1);
            double score = KEYWORD_SHARE * (all > 0 ? matched / all : 0) + (1 - KEYWORD_SHARE) * meaning;
            return new Ranked<>(c.passage(), Math.round(score * 1e4) / 1e4);
        }).sorted(Comparator.comparingDouble((Ranked<T> r) -> r.score()).reversed()).limit(limit).toList();
    }

    static boolean typedWithoutAccents(String question) {
        return question.equals(KeywordIndex.withoutAccents(question));
    }

    private static Set<String> terms(String text, boolean withoutAccents) {
        Set<String> terms = new HashSet<>();
        for (String term : KeywordIndex.topicTerms(text)) terms.add(withoutAccents ? KeywordIndex.withoutAccents(term) : term);
        return terms;
    }
}
