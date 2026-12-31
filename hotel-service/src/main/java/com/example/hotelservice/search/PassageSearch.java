package com.example.hotelservice.search;

import com.example.hotelservice.search.HelpArticles.Article;
import com.example.hotelservice.search.PassageRanker.Candidate;
import com.example.hotelservice.search.TextSearchUnavailableException.Reason;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/** Finds the passages that may answer a question, in the help articles or in the content of one hotel. */
@Slf4j
@Service
@RequiredArgsConstructor
public class PassageSearch {
    static final String HELP = "HELP";
    private static final int HELP_LIMIT = 3;
    private static final int HOTEL_LIMIT = 4;

    private final HelpArticles articles;
    private final ObjectProvider<TextEmbedder> embedder;
    private final ObjectProvider<SearchSchema> schema;
    private final ObjectProvider<SearchIndexStore> store;
    private final JdbcTemplate jdbc;

    /** {@code source} stays the same while the text exists; {@code score} is 0 to 1 on one scale for all passages. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Passage(String source, String type, String title, String content, double score) {}

    private record Chunk(String source, SourceType type, String content) {}

    public List<Passage> help(String question) {
        long started = System.nanoTime();
        var model = model();
        articles.requireReady();
        var found = PassageRanker.rank(question, articles.candidates(question, model.embedQueries(List.of(question)).get(0)), HELP_LIMIT).stream()
                .map(r -> help(r.passage(), r.score())).toList();
        log(HELP, question, found, started);
        return found;
    }

    private static Passage help(Article article, double score) {
        return new Passage("help:" + article.id(), HELP, article.title(), article.body(), score);
    }

    /** {@code roomTypeId}: leaves out the other rooms of the hotel, whose features the guest did not ask about. */
    public List<Passage> hotel(UUID hotelId, UUID roomTypeId, String question) {
        long started = System.nanoTime();
        var model = model();
        String version = model.modelVersion().orElseThrow(() -> new TextSearchUnavailableException(Reason.SEARCH_NOT_READY));
        String vectors = schema.getObject().vectorSchema();
        var state = store.getObject().state(jdbc);
        if (state.completedAt() == null || !version.equals(state.modelVersion())) throw new TextSearchUnavailableException(Reason.SEARCH_NOT_READY);
        // The index follows changes with a delay, so what is public is read from the hotel itself.
        if (jdbc.queryForList("SELECT 1 FROM hotels h WHERE h.id = ? AND " + HotelContentReader.PUBLIC_HOTEL, hotelId).isEmpty())
            throw new EntityNotFoundException("Hotel not found");
        String literal = SearchIndexStore.literal(model.embedQueries(List.of(question)).get(0));
        List<Candidate<Chunk>> chunks = jdbc.query("""
                SELECT c.source_type, c.source_id, c.position, c.content, 1 - (c.embedding OPERATOR(%1$s.<=>) ?::%1$s.vector)
                FROM search.chunks c JOIN hotels h ON h.id = c.hotel_id
                WHERE c.hotel_id = ? AND %2$s AND c.model_version = ? AND c.source_type <> 'REVIEW'
                  AND (c.source_type <> 'ROOM' OR ((?::uuid IS NULL OR c.source_id = ?::uuid)
                       AND EXISTS (SELECT 1 FROM room_types r WHERE r.id = c.source_id AND r.is_active)))
                ORDER BY c.source_type, c.source_id, c.position
                """.formatted(vectors, HotelContentReader.PUBLIC_HOTEL), (row, n) -> {
            var type = SourceType.valueOf(row.getString(1));
            String source = type.name().toLowerCase(java.util.Locale.ROOT) + ":" + row.getString(2) + ":" + row.getInt(3);
            return new Candidate<>(new Chunk(source, type, row.getString(4)), row.getString(4), row.getDouble(5));
        }, literal, hotelId, version, roomTypeId, roomTypeId);
        var found = PassageRanker.rank(question, chunks, HOTEL_LIMIT).stream()
                .map(r -> new Passage(r.passage().source(), r.passage().type().name(), null, r.passage().content(), r.score())).toList();
        log("HOTEL", question, found, started);
        return found;
    }

    private TextEmbedder model() {
        var model = embedder.getIfAvailable();
        if (model == null) throw new TextSearchUnavailableException(Reason.SEARCH_NOT_READY);
        return model;
    }

    /** Never the question or a passage. */
    private static void log(String scope, String question, List<Passage> found, long started) {
        log.info("[PASSAGE_SEARCH] scope={} queryLength={} found={} best={} ms={}", scope, question.length(), found.size(),
                found.isEmpty() ? 0 : found.get(0).score(), (System.nanoTime() - started) / 1_000_000);
    }
}
