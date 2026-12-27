package com.example.hotelservice.search;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Rank fusion and wish-based re-ranking. Pure functions, so the same input always gives the same order. */
final class TextRanker {
    static final int RERANKED = 30;
    static final int MAX_WISHES = 6;
    private static final int RRF_K = 60;
    private static final double WISH_WEIGHT = 0.6;
    private static final double FUSED_WEIGHT = 0.3;
    private static final double RATING_WEIGHT = 0.1;
    private static final double WISH_KEYWORD_SHARE = 0.5;
    private static final double DENIAL_PENALTY = 0.5;
    // E5 similarities of unrelated texts differ by a few hundredths; stretching less than this would rank by noise.
    private static final double MIN_SPREAD = 0.05;
    // A hotel needs about this many reviews before its own average counts more than the common one.
    private static final double TYPICAL_REVIEWS = 5;
    private static final double MAX_RATING = 10;
    private static final Pattern WISH_GAP = Pattern.compile("[,;.\\n]+|(?<=\\s)và(?=\\s)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    record Scored(UUID hotelId, double score, Set<SourceType> sources) {}

    record Rating(long reviews, double average) {}

    /** How well hotels fit one wish and how much they deny it; a hotel without evidence is missing from the map. */
    record Wish(Map<UUID, Scored> meaning, Map<UUID, Scored> keywords, Map<UUID, Double> denials) {}

    private TextRanker() {}

    static List<String> wishes(String query) {
        var wishes = WISH_GAP.splitAsStream(query).map(String::strip).filter(w -> w.length() > 1).distinct().limit(MAX_WISHES).toList();
        return wishes.isEmpty() ? List.of(query) : wishes;
    }

    static List<Scored> ordered(Collection<Scored> hotels) {
        return hotels.stream().sorted(Comparator.comparingDouble(Scored::score).reversed().thenComparing(s -> s.hotelId().toString())).toList();
    }

    /** Uses ranks only, because BM25 and cosine scores have different scales. */
    static List<Scored> fuse(List<Scored> keyword, List<Scored> semantic) {
        Map<UUID, Scored> fused = new HashMap<>();
        for (var list : List.of(keyword, semantic))
            for (int i = 0; i < list.size(); i++) {
                var hotel = list.get(i);
                fused.merge(hotel.hotelId(), new Scored(hotel.hotelId(), 1.0 / (RRF_K + i + 1), hotel.sources()),
                        (a, b) -> new Scored(a.hotelId(), a.score() + b.score(), union(a.sources(), b.sources())));
            }
        return ordered(fused.values());
    }

    /**
     * Rescores the first {@link #RERANKED} hotels so that meeting every wish beats meeting one wish very well. Wishes
     * use both kinds of evidence, because meaning alone undid what the keyword order had got right.
     */
    static List<Scored> rerank(List<Scored> fused, List<Wish> wishes, Map<UUID, Rating> ratings) {
        var top = fused.subList(0, Math.min(RERANKED, fused.size()));
        if (top.isEmpty()) return fused;
        double common = top.stream().map(h -> ratings.get(h.hotelId())).filter(r -> r != null && r.reviews() > 0)
                .mapToDouble(Rating::average).average().orElse(MAX_RATING / 2);
        var fusedScale = scale(top, 0);
        List<Map<UUID, Double>> meaning = wishes.stream().map(w -> scale(present(top, w.meaning()), MIN_SPREAD)).toList();
        double[] bestKeyword = wishes.stream().mapToDouble(w -> present(top, w.keywords()).stream().mapToDouble(Scored::score).max().orElse(0)).toArray();

        List<Scored> rescored = new ArrayList<>();
        for (var hotel : top) {
            UUID id = hotel.hotelId();
            double fit = 0;
            var sources = new HashSet<>(hotel.sources());
            for (int i = 0; i < wishes.size(); i++) {
                var keyword = wishes.get(i).keywords().get(id);
                double words = keyword == null ? 0 : keyword.score() / bestKeyword[i];
                double evidenceForWish = WISH_KEYWORD_SHARE * words + (1 - WISH_KEYWORD_SHARE) * meaning.get(i).getOrDefault(id, 0.0);
                // A denial is as close in meaning as a confirmation, so the similarity counts for nothing here.
                double denied = wishes.get(i).denials().getOrDefault(id, 0.0);
                fit += (evidenceForWish * (1 - denied) - DENIAL_PENALTY * denied) / wishes.size();
                for (var evidence : List.of(wishes.get(i).meaning(), wishes.get(i).keywords()))
                    if (evidence.containsKey(id)) sources.addAll(evidence.get(id).sources());
            }
            var rating = ratings.getOrDefault(id, new Rating(0, 0));
            double shrunk = (rating.reviews() * rating.average() + TYPICAL_REVIEWS * common) / (rating.reviews() + TYPICAL_REVIEWS);
            rescored.add(new Scored(id, WISH_WEIGHT * fit + FUSED_WEIGHT * fusedScale.get(id) + RATING_WEIGHT * shrunk / MAX_RATING, sources));
        }
        var result = new ArrayList<>(ordered(rescored));
        // The rest keep their order; their fused scores are on another scale and must not look better than a rescored one.
        double lowest = result.get(result.size() - 1).score();
        for (var hotel : fused.subList(top.size(), fused.size()))
            result.add(new Scored(hotel.hotelId(), Math.min(lowest, hotel.score()), hotel.sources()));
        return result;
    }

    private static List<Scored> present(List<Scored> hotels, Map<UUID, Scored> evidence) {
        return hotels.stream().map(h -> evidence.get(h.hotelId())).filter(Objects::nonNull).toList();
    }

    /** 1 for the best hotel and down to 0, but not lower than the real distance when all scores are close. */
    private static Map<UUID, Double> scale(List<Scored> hotels, double minSpread) {
        double min = hotels.stream().mapToDouble(Scored::score).min().orElse(0);
        double max = hotels.stream().mapToDouble(Scored::score).max().orElse(0);
        double spread = Math.max(max - min, minSpread);
        Map<UUID, Double> scaled = new HashMap<>();
        for (var hotel : hotels) scaled.put(hotel.hotelId(), spread > 0 ? 1 - (max - hotel.score()) / spread : 1);
        return scaled;
    }

    private static Set<SourceType> union(Set<SourceType> a, Set<SourceType> b) {
        var result = EnumSet.noneOf(SourceType.class);
        result.addAll(a);
        result.addAll(b);
        return result;
    }
}
