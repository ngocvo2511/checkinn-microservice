package com.example.hotelservice.search;

import com.example.hotelservice.config.BusinessSettings;
import com.example.hotelservice.search.PassageRanker.Candidate;
import com.example.hotelservice.search.TextSearchUnavailableException.Reason;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * The reviewed help texts. There are about twenty, so they and their vectors stay in memory. The texts are always
 * available, with the current business settings in them; finding passages also needs the embedding model of the hotel
 * text search.
 */
@Slf4j
@Component
public class HelpArticles {
    private static final String FILE = "help/help-articles-v1.json";

    public record Article(String id, String group, String title, String body) {}

    public record Catalog(int version, List<Article> articles) {}

    /**
     * One vector for each paragraph under its title: a whole article is about too much to be close to one question. The
     * model hardly relates text without accents to text with them, so there is a second set for questions typed that way.
     */
    private record Vectors(List<float[]> accented, List<float[]> plain) {}

    private final Catalog written;
    private final BusinessSettings settings;
    private final ObjectProvider<TextEmbedder> embedder;
    private volatile List<Vectors> vectors;
    private volatile Thread worker;

    public HelpArticles(ObjectMapper json, ObjectProvider<TextEmbedder> embedder, BusinessSettings settings) {
        this.settings = settings;
        this.embedder = embedder;
        try (var file = new ClassPathResource(FILE).getInputStream()) {
            written = json.readValue(file, Catalog.class);
        } catch (IOException e) {
            throw new UncheckedIOException(FILE + " cannot be read", e);
        }
    }

    public Catalog catalog() {
        return filled(HelpValues.of(settings));
    }

    private Catalog filled(HelpValues values) {
        return new Catalog(written.version(), written.articles().stream()
                .map(a -> new Article(a.id(), a.group(), a.title(), values.fill(a.body()))).toList());
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        var model = embedder.getIfAvailable();
        if (model == null || model.modelVersion().isEmpty()) return;
        worker = Thread.ofPlatform().name("help-article-vectors").daemon().priority(Thread.MIN_PRIORITY).start(() -> prepare(model));
    }

    void prepare(TextEmbedder model) {
        try {
            vectors = filled(HelpValues.SAMPLE).articles().stream()
                    .map(a -> new Vectors(parts(a).map(model::embedPassage).toList(),
                            parts(a).map(KeywordIndex::withoutAccents).map(model::embedPassage).toList())).toList();
            log.info("[HELP_ARTICLES_READY] articles={}", written.articles().size());
        } catch (RuntimeException e) {
            log.warn("[HELP_ARTICLES_FAILED] type={}", e.getClass().getSimpleName());
        }
    }

    void requireReady() {
        if (vectors == null) throw new TextSearchUnavailableException(Reason.SEARCH_NOT_READY);
    }

    List<Candidate<Article>> candidates(String question, float[] vector) {
        requireReady();
        var ready = vectors;
        var current = catalog().articles();
        boolean plain = PassageRanker.typedWithoutAccents(question);
        return IntStream.range(0, ready.size()).mapToObj(i -> {
            var article = current.get(i);
            var parts = plain ? ready.get(i).plain() : ready.get(i).accented();
            return new Candidate<>(article, article.title() + "\n" + article.body(),
                    parts.stream().mapToDouble(part -> cosine(vector, part)).max().orElse(0));
        }).toList();
    }

    private static Stream<String> parts(Article article) {
        return article.body().lines().filter(line -> !line.isBlank()).map(line -> article.title() + "\n" + line);
    }

    /** Both vectors have unit length. */
    private static double cosine(float[] a, float[] b) {
        double sum = 0;
        for (int i = 0; i < a.length; i++) sum += a[i] * b[i];
        return sum;
    }

    @PreDestroy
    void stop() {
        if (worker != null) worker.interrupt();
    }
}
