package com.example.hotelservice.search;

import com.example.hotelservice.search.SearchIndexStore.Run;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs the indexer on its own thread. The shared scheduler has one thread that also expires room holds, and a first
 * index run takes minutes.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty("hotel.text-search.enabled")
public class SearchIndexJob {
    private final SearchSchema schema;
    private final SearchIndexer indexer;
    private final SearchIndexStore store;
    private final TextEmbedder embedder;
    private final JdbcTemplate jdbc;
    private final TextSearchProperties properties;
    private final AtomicBoolean rebuildWaiting = new AtomicBoolean();
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(task -> {
        var thread = new Thread(task, "text-search-index");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });

    public record Status(boolean keywordReady, boolean semanticReady, boolean rebuildWaiting, long revision, String modelVersion,
                         Instant completedAt, long hotels, long entries, Run lastRun) {}

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        worker.scheduleWithFixedDelay(() -> run(false), 0, properties.getRefreshInterval().toMillis(), TimeUnit.MILLISECONDS);
    }

    /** Several requests before the rebuild starts are one rebuild. */
    public void requestRebuild() {
        if (rebuildWaiting.compareAndSet(false, true)) worker.execute(() -> {
            rebuildWaiting.set(false);
            run(true);
        });
    }

    public Status status() {
        String model = embedder.modelVersion().orElse(null);
        if (!schema.isReady()) return new Status(false, false, rebuildWaiting.get(), 0, model, null, 0, 0, null);
        var state = store.state(jdbc);
        var totals = store.totals(jdbc);
        boolean keyword = state.completedAt() != null;
        return new Status(keyword, keyword && model != null && model.equals(state.modelVersion()), rebuildWaiting.get(), state.revision(),
                model, state.completedAt(), totals.hotels(), totals.entries(), store.lastRun(jdbc).orElse(null));
    }

    private void run(boolean rebuild) {
        try {
            if (schema.prepare()) indexer.run(rebuild);
        } catch (RuntimeException e) {
            // An exception would silently cancel all later refreshes.
            log.warn("[TEXT_SEARCH_INDEX_SKIPPED] type={}", e.getClass().getSimpleName());
        }
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }
}
