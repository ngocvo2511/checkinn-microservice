package com.example.hotelservice.search;

import com.example.hotelservice.search.TextSearchUnavailableException.Reason;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.FloatBuffer;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TextEmbedderTest {
    @TempDir Path empty;

    @Test
    void missingModelFilesMeanNotReadyInsteadOfAStartupFailure() {
        var properties = new TextSearchProperties();
        properties.setModelDir(empty.toString());
        var embedder = new TextEmbedder(properties);
        assertThat(embedder.modelVersion()).isEmpty();
        assertThatThrownBy(() -> embedder.embedQueries(List.of("yên tĩnh"))).isInstanceOfSatisfying(
                TextSearchUnavailableException.class, e -> assertThat(e.getReason()).isEqualTo(Reason.SEARCH_NOT_READY));
        embedder.close();
    }

    @Test
    void addsThePrefixesTheModelWasTrainedWith() {
        var seen = new java.util.ArrayList<String>();
        var embedder = new TextEmbedder(new FakeEmbeddingModel() {
            @Override public float[] embed(String text) { seen.add(text); return super.embed(text); }
        }, 1, Duration.ZERO);
        embedder.embedQueries(List.of("gần biển"));
        embedder.embedPassage("Sát bãi biển");
        assertThat(seen).containsExactly("query: gần biển", "passage: Sát bãi biển");
    }

    @Test
    void excessQueriesAreRefusedAsBusyAndSlotsAreGivenBack() throws Exception {
        var running = new CountDownLatch(2);
        var finish = new CountDownLatch(1);
        var embedder = new TextEmbedder(new FakeEmbeddingModel() {
            @Override public float[] embed(String text) {
                if (text.contains("slow")) {
                    running.countDown();
                    try { finish.await(); } catch (InterruptedException e) { throw new IllegalStateException(e); }
                }
                return new float[DIMENSIONS];
            }
        }, 2, Duration.ofMillis(20));
        try (var pool = Executors.newFixedThreadPool(2)) {
            var slow = IntStream.range(0, 2).mapToObj(i -> pool.submit(() -> embedder.embedQueries(List.of("slow")))).toList();
            running.await();
            assertThatThrownBy(() -> embedder.embedQueries(List.of("third"))).isInstanceOfSatisfying(
                    TextSearchUnavailableException.class, e -> assertThat(e.getReason()).isEqualTo(Reason.SEARCH_BUSY));
            assertThat(embedder.embedPassage("indexing continues")).hasSize(EmbeddingModel.DIMENSIONS);
            finish.countDown();
            for (var call : slow) call.get();
        }
        assertThat(embedder.embedQueries(List.of("after", "again"))).hasSize(2);
    }

    @Test
    void aFailingModelDoesNotLeakItsSlot() {
        var embedder = new TextEmbedder(new FakeEmbeddingModel() {
            @Override public float[] embed(String text) { throw new IllegalStateException("broken"); }
        }, 1, Duration.ZERO);
        for (int i = 0; i < 3; i++) assertThatThrownBy(() -> embedder.embedQueries(List.of("x"))).hasMessage("broken");
    }

    @Test
    void mapsPieceIdsToModelIdsAndTruncates() {
        assertThat(OnnxEmbeddingModel.modelIds(new int[]{40, 0, 11})).containsExactly(0, 41, 3, 12, 2);
        long[] longText = OnnxEmbeddingModel.modelIds(IntStream.rangeClosed(1, 2000).toArray());
        assertThat(longText).hasSize(512).startsWith(0, 2, 3).endsWith(511, 2);
    }

    @Test
    void averagesTokensToUnitLength() {
        var tokens = FloatBuffer.allocate(2 * EmbeddingModel.DIMENSIONS);
        tokens.put(0, 3f).put(EmbeddingModel.DIMENSIONS, 3f).put(1, 8f);
        float[] vector = OnnxEmbeddingModel.meanUnitVector(tokens, 2);
        assertThat(vector[0]).isEqualTo(0.6f);
        assertThat(vector[1]).isEqualTo(0.8f);
    }
}
