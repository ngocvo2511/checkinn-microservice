package com.example.hotelservice.search;

import com.example.hotelservice.Hotel.dto.response.HotelOfferPageResponse.RatedOffer;
import com.example.hotelservice.Hotel.dto.response.TextMatch;
import com.example.hotelservice.Hotel.dto.response.TextSearchInfo;
import com.example.hotelservice.search.KeywordIndex.Text;
import com.example.hotelservice.search.TextRanker.Rating;
import com.example.hotelservice.search.TextRanker.Scored;
import com.example.hotelservice.search.TextRanker.Wish;
import com.example.hotelservice.search.TextSearchUnavailableException.Reason;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Orders hotels that already passed every filter. It never adds or removes a hotel. */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty("hotel.text-search.enabled")
public class HotelTextSearch {
    private final SearchSchema schema;
    private final SearchIndexStore store;
    private final TextEmbedder embedder;
    private final JdbcTemplate jdbc;
    private volatile KeywordIndex keywords;

    /** {@code vectors}: the whole query first, then each wish when the result will be re-ranked. */
    public record Prepared(String query, SearchMode mode, boolean rerank, String modelVersion, List<float[]> vectors, long startedAt) {}

    public record Ranking(Map<UUID, TextMatch> matches, TextSearchInfo info) {}

    /** Call before a transaction is open: embedding must not hold a database connection. */
    public Prepared prepare(String query, SearchMode mode, boolean rerank) {
        long started = System.nanoTime();
        schema.vectorSchema();
        boolean reranked = rerank && mode == SearchMode.HYBRID;
        if (mode == SearchMode.KEYWORD) return new Prepared(query, mode, false, null, List.of(), started);
        String model = embedder.modelVersion().orElseThrow(() -> new TextSearchUnavailableException(Reason.SEARCH_NOT_READY));
        List<String> texts = new ArrayList<>(List.of(query));
        if (reranked) texts.addAll(TextRanker.wishes(query));
        return new Prepared(query, mode, reranked, model, embedder.embedQueries(texts), started);
    }

    /** Reads the index in the caller's transaction. */
    public Ranking rank(Prepared search, List<RatedOffer> hotels) {
        var state = store.state(jdbc);
        if (state.completedAt() == null || (search.modelVersion() != null && !search.modelVersion().equals(state.modelVersion())))
            throw new TextSearchUnavailableException(Reason.SEARCH_NOT_READY);
        Set<UUID> ids = new HashSet<>();
        for (var hotel : hotels) ids.add(hotel.hotel().id());
        var index = keywordIndex(state.revision());

        List<Scored> order = switch (search.mode()) {
            case KEYWORD -> byKeyword(index, search.query(), ids);
            case SEMANTIC -> byMeaning(search, 0, ids);
            case HYBRID -> TextRanker.fuse(byKeyword(index, search.query(), ids), byMeaning(search, 0, ids));
        };
        if (search.rerank()) order = rerank(search, index, order, hotels);

        var matches = matches(order, ids, index);
        log.info("[TEXT_SEARCH] mode={} rerank={} queryLength={} hotels={} ms={}", search.mode(), search.rerank(),
                search.query().length(), hotels.size(), (System.nanoTime() - search.startedAt()) / 1_000_000);
        return new Ranking(matches, new TextSearchInfo(search.mode(), search.rerank(), state.revision(), search.modelVersion()));
    }

    private List<Scored> rerank(Prepared search, KeywordIndex index, List<Scored> order, List<RatedOffer> hotels) {
        Set<UUID> top = new HashSet<>();
        for (var hotel : order.subList(0, Math.min(TextRanker.RERANKED, order.size()))) top.add(hotel.hotelId());
        List<Wish> wishes = new ArrayList<>();
        for (String wish : TextRanker.wishes(search.query()))
            wishes.add(new Wish(byHotel(byMeaning(search, wishes.size() + 1, top)), byHotel(byKeyword(index, wish, top)), index.denials(wish, top)));
        Map<UUID, Rating> ratings = new HashMap<>();
        for (var hotel : hotels) {
            var reviews = hotel.reviews();
            if (reviews.averageRating() != null) ratings.put(hotel.hotel().id(), new Rating(reviews.totalReviews(), reviews.averageRating().doubleValue()));
        }
        return TextRanker.rerank(order, wishes, ratings);
    }

    private static List<Scored> byKeyword(KeywordIndex index, String query, Set<UUID> ids) {
        List<Scored> found = new ArrayList<>();
        index.search(query, ids).forEach((id, hit) -> found.add(new Scored(id, hit.score(), hit.sources())));
        return TextRanker.ordered(found);
    }

    private static Map<UUID, Scored> byHotel(List<Scored> hotels) {
        Map<UUID, Scored> result = new HashMap<>();
        for (var hotel : hotels) result.put(hotel.hotelId(), hotel);
        return result;
    }

    /**
     * Half the best chunk, half the hotel's own description. Many hotels share the same amenity and policy texts, and by
     * the best chunk alone those would beat the one hotel whose description really fits.
     *
     * <p>Exact scan: an approximate index would lose results under the id filter and gains nothing at this size.
     */
    private List<Scored> byMeaning(Prepared search, int vector, Set<UUID> ids) {
        if (ids.isEmpty()) return List.of();
        String nearest = """
                SELECT hotel_id, (array_agg(source_type ORDER BY distance, source_type))[1],
                       1 - (min(distance) + coalesce(min(distance) FILTER (WHERE source_type = 'HOTEL'), max(distance))) / 2
                FROM (SELECT hotel_id, source_type, embedding OPERATOR(%1$s.<=>) ?::%1$s.vector AS distance
                      FROM search.chunks WHERE model_version = ? AND hotel_id = ANY (?)) candidates
                GROUP BY hotel_id
                """.formatted(schema.vectorSchema());
        return TextRanker.ordered(jdbc.query(connection -> {
            var statement = connection.prepareStatement(nearest);
            statement.setString(1, SearchIndexStore.literal(search.vectors().get(vector)));
            statement.setString(2, search.modelVersion());
            statement.setArray(3, connection.createArrayOf("uuid", ids.toArray()));
            return statement;
        }, (row, n) -> new Scored(row.getObject(1, UUID.class), row.getDouble(3), EnumSet.of(SourceType.valueOf(row.getString(2))))));
    }

    /** Hotels without a match follow the ranked ones, and hotels not indexed yet come last. */
    private static Map<UUID, TextMatch> matches(List<Scored> order, Set<UUID> ids, KeywordIndex index) {
        Map<UUID, TextMatch> matches = new LinkedHashMap<>();
        for (var hotel : order)
            matches.put(hotel.hotelId(), new TextMatch(matches.size() + 1, Math.round(hotel.score() * 1e6) / 1e6, hotel.sources().stream().sorted().toList()));
        ids.stream().filter(id -> !matches.containsKey(id))
                .sorted(Comparator.comparing((UUID id) -> !index.contains(id)).thenComparing(UUID::toString)).toList()
                .forEach(id -> matches.put(id, new TextMatch(matches.size() + 1, 0, List.of())));
        return matches;
    }

    private KeywordIndex keywordIndex(long revision) {
        var current = keywords;
        if (current != null && current.revision() == revision) return current;
        List<Text> texts = jdbc.query("SELECT hotel_id, source_type, content FROM search.chunks",
                (row, n) -> new Text(row.getObject(1, UUID.class), SourceType.valueOf(row.getString(2)), row.getString(3)));
        return keywords = new KeywordIndex(revision, texts);
    }
}
