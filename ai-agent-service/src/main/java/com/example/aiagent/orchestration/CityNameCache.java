package com.example.aiagent.orchestration;

import com.example.aiagent.nlu.CatalogCities;
import java.time.*;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * City names of hotel-service. A turn never waits for them: it gets the last good names, and an old copy is renewed in the
 * background. Without any copy a city outside the reviewed labels is left to the model, as if this cache did not exist.
 */
final class CityNameCache implements Supplier<CatalogCities> {
    static final Duration MAX_AGE = Duration.ofHours(1), RETRY = Duration.ofMinutes(1);
    private static final Logger log = LoggerFactory.getLogger(CityNameCache.class);
    private final Supplier<List<String>> source;
    private final Clock clock;
    private final Executor background;
    private final AtomicBoolean refreshing = new AtomicBoolean();
    private volatile CatalogCities names = CatalogCities.NONE;
    private volatile Instant due = Instant.MIN;

    CityNameCache(Supplier<List<String>> source, Clock clock, Executor background) {
        this.source = source; this.clock = clock; this.background = background;
    }
    @Override public CatalogCities get() {
        if (!clock.instant().isBefore(due) && refreshing.compareAndSet(false, true)) {
            try { background.execute(this::refresh); }
            catch (RuntimeException rejected) { refreshing.set(false); }
        }
        return names;
    }
    private void refresh() {
        try {
            var read = new CatalogCities(source.get());
            if (read.size() == 0) throw new IllegalStateException("No city names");
            if (read.size() != names.size()) log.info("agent_city_names outcome=LOADED count={}", read.size());
            names = read; due = clock.instant().plus(MAX_AGE);
        } catch (RuntimeException failure) {
            due = clock.instant().plus(RETRY);
            log.warn("agent_city_names outcome=UNAVAILABLE category={} kept={}", failure.getClass().getSimpleName(), names.size());
        } finally { refreshing.set(false); }
    }
}
