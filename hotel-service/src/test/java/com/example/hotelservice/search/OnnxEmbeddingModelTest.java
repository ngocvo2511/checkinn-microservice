package com.example.hotelservice.search;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/** Needs the real files: TEXT_SEARCH_MODEL_DIR=&lt;absolute path of docker/search-model&gt;. */
@EnabledIfEnvironmentVariable(named = "TEXT_SEARCH_MODEL_DIR", matches = ".+")
class OnnxEmbeddingModelTest {
    private static OnnxEmbeddingModel model;

    @BeforeAll static void load() throws Exception { model = new OnnxEmbeddingModel(Path.of(System.getenv("TEXT_SEARCH_MODEL_DIR"))); }
    @AfterAll static void close() { model.close(); }

    @Test
    void producesTheTokenIdsOfTheOriginalTokenizer() throws Exception {
        try (var file = getClass().getResourceAsStream("/search/reference-token-ids.tsv")) {
            var lines = new String(file.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
            assertThat(lines).hasSize(10);
            for (String line : lines) {
                String[] row = line.split("\t");
                assertThat(model.tokenIds(row[0])).as(row[0])
                        .containsExactly(Arrays.stream(row[1].split(",")).mapToLong(Long::parseLong).toArray());
            }
        }
    }

    @Test
    void ranksByMeaningNotByWords() {
        float[] query = model.embed("query: chỗ nghỉ vắng vẻ không ồn ào sát biển");
        float[] quiet = model.embed("passage: Khách sạn yên tĩnh nằm sát bãi biển Mỹ Khê.");
        float[] lively = model.embed("passage: Nhà nghỉ giữa phố đi bộ sôi động, gần quán bar, về đêm rất náo nhiệt.");
        assertThat(query).hasSize(EmbeddingModel.DIMENSIONS);
        assertThat(dot(query, query)).isBetween(0.999, 1.001);
        assertThat(dot(query, quiet)).isGreaterThan(dot(query, lively));
    }

    @Test
    void repeatedUseDoesNotGrowNativeMemory() throws Exception {
        String longText = "passage: " + "Khách sạn yên tĩnh, ban công nhìn ra biển, có bàn làm việc. ".repeat(60);
        for (int i = 0; i < 20; i++) model.embed(longText);
        long before = residentKilobytes();
        for (int i = 0; i < 60; i++) model.embed(longText);
        assertThat(residentKilobytes() - before).isLessThan(30_000);
    }

    private static long residentKilobytes() throws Exception {
        System.gc();
        return Files.readAllLines(Path.of("/proc/self/status")).stream().filter(l -> l.startsWith("VmRSS"))
                .mapToLong(l -> Long.parseLong(l.replaceAll("\\D", ""))).findFirst().orElseThrow();
    }

    private static double dot(float[] a, float[] b) {
        double sum = 0;
        for (int i = 0; i < a.length; i++) sum += a[i] * b[i];
        return sum;
    }
}
