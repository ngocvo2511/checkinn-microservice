package com.example.hotelservice.search;

import com.example.hotelservice.search.ContentChunk.Key;
import com.example.hotelservice.search.HotelContentReader.HotelContent;
import com.example.hotelservice.search.SearchIndexStore.Entry;
import com.example.hotelservice.search.SearchIndexStore.Stored;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Brings the index in line with the public hotel content. */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty("hotel.text-search.enabled")
public class SearchIndexer {
    static final long LOCK = 0x7365_6172_6368L;
    private static final int READ_BATCH = 50;

    private final DataSource dataSource;
    private final HotelContentReader reader;
    private final NearbySights sights;
    private final TextEmbedder embedder;
    private final SearchIndexStore store;

    public enum Outcome { SUCCEEDED, FAILED, ALREADY_RUNNING }

    /**
     * One connection serves the lock, the reads and the writes, because the hosted pool has only three. No transaction
     * is open while text is embedded or place-service is called.
     */
    public Outcome run(boolean rebuild) {
        try (var connection = dataSource.getConnection()) {
            var single = new SingleConnectionDataSource(connection, true);
            var jdbc = new JdbcTemplate(single);
            if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT pg_try_advisory_lock(?)", Boolean.class, LOCK))) return Outcome.ALREADY_RUNNING;
            try {
                return new Pass(jdbc, new TransactionTemplate(new DataSourceTransactionManager(single)), rebuild).run();
            } finally {
                jdbc.queryForObject("SELECT pg_advisory_unlock(?)", Boolean.class, LOCK);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("No database connection for the index run", e);
        }
    }

    @RequiredArgsConstructor
    private final class Pass {
        private final JdbcTemplate jdbc;
        private final TransactionTemplate transaction;
        private final boolean rebuild;
        private final String model = embedder.modelVersion().orElse(null);
        private boolean sightsAvailable = true;
        private int hotels;
        private int chunks;
        private int embedded;
        private int removed;

        Outcome run() {
            long started = System.nanoTime();
            long run = store.startRun(jdbc, rebuild);
            String error = null;
            try {
                var ids = reader.publicHotelIds(jdbc);
                for (int from = 0; from < ids.size(); from += READ_BATCH)
                    for (var hotel : reader.read(jdbc, ids.subList(from, Math.min(from + READ_BATCH, ids.size())))) index(hotel);
                removed = transaction.execute(status -> store.removeHidden(jdbc));
                store.complete(jdbc, model);
            } catch (RuntimeException e) {
                error = e.getClass().getSimpleName();
                log.error("[TEXT_SEARCH_INDEX_FAILED] hotels={}", hotels, e);
            }
            store.finishRun(jdbc, run, error, hotels, chunks, embedded, removed);
            if (error == null && (rebuild || embedded > 0 || removed > 0))
                log.info("[TEXT_SEARCH_INDEXED] hotels={} chunks={} embedded={} removed={} ms={}", hotels, chunks, embedded,
                        removed, (System.nanoTime() - started) / 1_000_000);
            return error == null ? Outcome.SUCCEEDED : Outcome.FAILED;
        }

        private void index(HotelContent hotel) {
            Map<Key, Stored> before = store.stored(jdbc, hotel.hotelId());
            Set<Key> obsolete = new HashSet<>(before.keySet());
            List<ContentChunk> content = new ArrayList<>(hotel.chunks());
            Key nearby = new Key(SourceType.NEARBY, hotel.hotelId(), 0);
            if (!addSights(hotel, nearby, content)) obsolete.remove(nearby);

            List<Entry> changed = new ArrayList<>();
            for (var chunk : content) {
                obsolete.remove(chunk.key());
                var stored = before.get(chunk.key());
                boolean sameText = stored != null && stored.hash().equals(chunk.hash());
                boolean sameVector = model == null || (!rebuild && model.equals(stored == null ? null : stored.modelVersion()));
                if (sameText && sameVector) continue;
                changed.add(new Entry(chunk, model, model == null ? null : embedder.embedPassage(chunk.content())));
                if (model != null) embedded++;
            }
            if (!changed.isEmpty() || !obsolete.isEmpty())
                transaction.executeWithoutResult(status -> store.change(jdbc, hotel.hotelId(), changed, obsolete));
            hotels++;
            chunks += content.size();
        }

        /** False when the sights are unknown now, so the stored entry must stay. */
        private boolean addSights(HotelContent hotel, Key key, List<ContentChunk> content) {
            if (hotel.latitude() == null || hotel.longitude() == null) return true;
            if (!sightsAvailable) return false;
            try {
                sights.describe(hotel.latitude(), hotel.longitude())
                        .ifPresent(text -> content.add(new ContentChunk(hotel.hotelId(), key, text)));
                return true;
            } catch (RestClientException | IllegalStateException e) {
                // One timeout per run is enough; the next run tries again.
                sightsAvailable = false;
                log.warn("[TEXT_SEARCH_SIGHTS_UNAVAILABLE] type={}", e.getClass().getSimpleName());
                return false;
            }
        }
    }
}
