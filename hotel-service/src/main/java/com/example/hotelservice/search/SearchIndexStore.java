package com.example.hotelservice.search;

import com.example.hotelservice.search.ContentChunk.Key;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** SQL of schema {@code search}. Callers choose the connection and the transaction. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty("hotel.text-search.enabled")
public class SearchIndexStore {
    private static final int KEPT_RUNS = 200;

    private final SearchSchema schema;

    /** {@code modelVersion} is null when some entry has no vector of the model in use. */
    public record State(long revision, String modelVersion, Instant completedAt) {}

    public record Stored(String hash, String modelVersion) {}

    public record Entry(ContentChunk chunk, String modelVersion, float[] embedding) {}

    public record Run(String kind, String status, Instant startedAt, Instant finishedAt, int hotels, int chunks,
                      int embedded, int removed, String errorCode) {}

    public record Totals(long hotels, long entries) {}

    public State state(JdbcTemplate jdbc) {
        return jdbc.queryForObject("SELECT revision, model_version, completed_at FROM search.index_state WHERE id = 1",
                (row, n) -> new State(row.getLong(1), row.getString(2), instant(row.getTimestamp(3))));
    }

    public Totals totals(JdbcTemplate jdbc) {
        return jdbc.queryForObject("SELECT count(DISTINCT hotel_id), count(*) FROM search.chunks",
                (row, n) -> new Totals(row.getLong(1), row.getLong(2)));
    }

    public Map<Key, Stored> stored(JdbcTemplate jdbc, UUID hotelId) {
        Map<Key, Stored> result = new HashMap<>();
        jdbc.query("SELECT source_type, source_id, position, content_hash, model_version FROM search.chunks WHERE hotel_id = ?",
                row -> {
                    result.put(new Key(SourceType.valueOf(row.getString(1)), row.getObject(2, UUID.class), row.getInt(3)),
                            new Stored(row.getString(4), row.getString(5)));
                }, hotelId);
        return result;
    }

    /** Must run in one transaction, so a search never sees half of a hotel or an old revision with new content. */
    public void change(JdbcTemplate jdbc, UUID hotelId, List<Entry> changed, Collection<Key> removed) {
        jdbc.batchUpdate("""
                INSERT INTO search.chunks (hotel_id, source_type, source_id, position, content, content_hash, model_version, embedding)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?::%s.vector)
                ON CONFLICT (hotel_id, source_type, source_id, position) DO UPDATE SET content = excluded.content,
                    content_hash = excluded.content_hash, model_version = excluded.model_version,
                    embedding = excluded.embedding, indexed_at = now()
                """.formatted(schema.vectorSchema()), changed.stream().map(e -> new Object[]{hotelId, e.chunk().key().type().name(),
                e.chunk().key().sourceId(), e.chunk().key().position(), e.chunk().content(), e.chunk().hash(),
                e.modelVersion(), e.embedding() == null ? null : literal(e.embedding())}).toList());
        jdbc.batchUpdate("DELETE FROM search.chunks WHERE hotel_id = ? AND source_type = ? AND source_id = ? AND position = ?",
                removed.stream().map(k -> new Object[]{hotelId, k.type().name(), k.sourceId(), k.position()}).toList());
        nextRevision(jdbc);
    }

    /** Returns the number of hotels removed. */
    public int removeHidden(JdbcTemplate jdbc) {
        var hidden = jdbc.queryForList("""
                SELECT DISTINCT c.hotel_id FROM search.chunks c
                WHERE NOT EXISTS (SELECT 1 FROM hotels h WHERE h.id = c.hotel_id AND %s)
                """.formatted(HotelContentReader.PUBLIC_HOTEL), UUID.class);
        if (hidden.isEmpty()) return 0;
        jdbc.batchUpdate("DELETE FROM search.chunks WHERE hotel_id = ?", hidden.stream().map(id -> new Object[]{id}).toList());
        nextRevision(jdbc);
        return hidden.size();
    }

    public void complete(JdbcTemplate jdbc, String modelVersion) {
        jdbc.update("UPDATE search.index_state SET completed_at = now(), model_version = ? WHERE id = 1", modelVersion);
    }

    private static void nextRevision(JdbcTemplate jdbc) {
        jdbc.update("UPDATE search.index_state SET revision = revision + 1 WHERE id = 1");
    }

    /** Call only while holding the index lock: any run still marked as running was interrupted. */
    public long startRun(JdbcTemplate jdbc, boolean rebuild) {
        jdbc.update("UPDATE search.index_runs SET status = 'FAILED', error_code = 'INTERRUPTED', finished_at = now() WHERE status = 'RUNNING'");
        jdbc.update("DELETE FROM search.index_runs WHERE id <= (SELECT max(id) FROM search.index_runs) - ?", KEPT_RUNS);
        return jdbc.queryForObject("INSERT INTO search.index_runs (kind, status) VALUES (?, 'RUNNING') RETURNING id",
                Long.class, rebuild ? "REBUILD" : "REFRESH");
    }

    public void finishRun(JdbcTemplate jdbc, long id, String errorCode, int hotels, int chunks, int embedded, int removed) {
        jdbc.update("""
                UPDATE search.index_runs SET status = ?, error_code = ?, finished_at = now(), hotels = ?, chunks = ?,
                    embedded = ?, removed = ? WHERE id = ?
                """, errorCode == null ? "SUCCEEDED" : "FAILED", errorCode, hotels, chunks, embedded, removed, id);
    }

    public Optional<Run> lastRun(JdbcTemplate jdbc) {
        RowMapper<Run> mapper = (row, n) -> new Run(row.getString("kind"), row.getString("status"),
                instant(row.getTimestamp("started_at")), instant(row.getTimestamp("finished_at")), row.getInt("hotels"),
                row.getInt("chunks"), row.getInt("embedded"), row.getInt("removed"), row.getString("error_code"));
        return jdbc.query("SELECT * FROM search.index_runs ORDER BY id DESC LIMIT 1", mapper).stream().findFirst();
    }

    static String literal(float[] vector) {
        var text = new StringBuilder("[");
        for (int i = 0; i < vector.length; i++) text.append(i == 0 ? "" : ",").append(vector[i]);
        return text.append(']').toString();
    }

    private static Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }
}
