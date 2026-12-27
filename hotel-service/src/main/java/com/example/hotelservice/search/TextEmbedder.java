package com.example.hotelservice.search;

import com.example.hotelservice.search.TextSearchUnavailableException.Reason;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** Bounded access to the embedding model. A model that cannot be loaded never stops the service. */
@Slf4j
@Component
@ConditionalOnProperty("hotel.text-search.enabled")
public class TextEmbedder {
    // The model was trained with these prefixes; without them results are clearly worse.
    private static final String QUERY = "query: ";
    private static final String PASSAGE = "passage: ";

    private final EmbeddingModel model;
    private final Semaphore queries;
    private final Duration wait;

    @Autowired
    public TextEmbedder(TextSearchProperties properties) {
        this(load(properties.getModelDir()), properties.getMaxConcurrentQueries(), properties.getQueryWait());
    }

    TextEmbedder(EmbeddingModel model, int maxConcurrentQueries, Duration wait) {
        this.model = model;
        this.queries = new Semaphore(maxConcurrentQueries, true);
        this.wait = wait;
    }

    public Optional<String> modelVersion() {
        return Optional.ofNullable(model).map(EmbeddingModel::version);
    }

    /** One query slot covers all the texts of a search. */
    public List<float[]> embedQueries(List<String> texts) {
        requireModel();
        try {
            if (!queries.tryAcquire(wait.toMillis(), TimeUnit.MILLISECONDS)) throw new TextSearchUnavailableException(Reason.SEARCH_BUSY);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TextSearchUnavailableException(Reason.SEARCH_BUSY);
        }
        try {
            return texts.stream().map(text -> model.embed(QUERY + text)).toList();
        } finally {
            queries.release();
        }
    }

    /** For background indexing threads only; they do not compete with guests for a query slot. */
    public float[] embedPassage(String text) {
        requireModel();
        return model.embed(PASSAGE + text);
    }

    private void requireModel() {
        if (model == null) throw new TextSearchUnavailableException(Reason.SEARCH_NOT_READY);
    }

    private static EmbeddingModel load(String folder) {
        try {
            var model = new OnnxEmbeddingModel(Path.of(folder));
            log.info("[TEXT_SEARCH_MODEL_READY] version={}", model.version());
            return model;
        } catch (Exception | LinkageError e) {
            log.error("[TEXT_SEARCH_MODEL_FAILED] Only keyword search is possible; run docker/fetch-search-model.py. Cause: {}", e.toString());
            return null;
        }
    }

    @PreDestroy
    void close() {
        if (model != null) model.close();
    }
}
