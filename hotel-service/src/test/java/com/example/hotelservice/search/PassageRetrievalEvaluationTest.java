package com.example.hotelservice.search;

import com.example.hotelservice.search.PassageRanker.Candidate;
import com.example.hotelservice.search.PassageRanker.Ranked;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Finds the passages for a question file with the real embedding model and writes them with their scores. Measures only;
 * asserts nothing about quality. Needs TEXT_SEARCH_MODEL_DIR, PASSAGE_QUESTIONS, PASSAGE_HOTELS and PASSAGE_OUTPUT.
 */
@EnabledIfEnvironmentVariable(named = "PASSAGE_QUESTIONS", matches = ".+")
class PassageRetrievalEvaluationTest {
    private record Text(String id, String type, String text, float[] vector) {}

    @Test
    void writesThePassagesOfEveryQuestion() throws Exception {
        var json = new ObjectMapper();
        var model = new OnnxEmbeddingModel(Path.of(System.getenv("TEXT_SEARCH_MODEL_DIR")));
        var embedder = new TextEmbedder(model, 1, Duration.ofSeconds(1));
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("textEmbedder", embedder);
        var articles = new HelpArticles(json, beans.getBeanProvider(TextEmbedder.class), HelpArticlesTest.settings(15));
        articles.prepare(embedder);
        Map<String, List<Text>> hotels = new HashMap<>();
        for (JsonNode hotel : json.readTree(Path.of(System.getenv("PASSAGE_HOTELS")).toFile()).get("hotels")) {
            List<Text> texts = new ArrayList<>();
            for (JsonNode p : hotel.get("passages")) {
                // The same cleaning and splitting as the index.
                var parts = ContentText.split(ContentText.clean(p.get("text").asText()));
                for (String part : parts) texts.add(new Text(p.get("id").asText(), p.get("type").asText(), part, embedder.embedPassage(part)));
            }
            hotels.put(hotel.get("key").asText(), texts);
        }
        var found = json.createArrayNode();
        for (JsonNode q : json.readTree(Path.of(System.getenv("PASSAGE_QUESTIONS")).toFile()).get("questions")) {
            String text = q.get("text").asText();
            float[] vector = embedder.embedQueries(List.of(text)).get(0);
            var row = found.addObject().put("id", q.get("id").asText());
            var passages = row.putArray("passages");
            if (q.hasNonNull("hotel")) {
                var candidates = hotels.get(q.get("hotel").asText()).stream().map(t -> new Candidate<>(t, t.text(), cosine(vector, t.vector()))).toList();
                for (Ranked<Text> r : PassageRanker.rank(text, candidates, 4))
                    passages.addObject().put("id", r.passage().id()).put("type", r.passage().type()).put("text", r.passage().text()).put("score", r.score());
            } else {
                for (var r : PassageRanker.rank(text, articles.candidates(text, vector), 3))
                    passages.addObject().put("id", r.passage().id()).put("score", r.score());
            }
        }
        Files.writeString(Path.of(System.getenv("PASSAGE_OUTPUT")), json.writerWithDefaultPrettyPrinter().writeValueAsString(found));
        model.close();
    }

    private static double cosine(float[] a, float[] b) {
        double sum = 0;
        for (int i = 0; i < a.length; i++) sum += a[i] * b[i];
        return sum;
    }
}
