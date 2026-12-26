package com.example.hotelservice.search;

import java.util.List;

/** Deterministic: one axis per group of words that mean the same, so similarity is easy to predict. */
class FakeEmbeddingModel implements EmbeddingModel {
    private static final List<List<String>> MEANINGS = List.of(
            List.of("yên tĩnh", "vắng vẻ", "ít ồn"), List.of("biển", "bãi tắm"), List.of("ban công"),
            List.of("hoàng hôn"), List.of("bàn làm việc"), List.of("sôi động", "náo nhiệt"), List.of("núi", "đồi"));
    private final String version;
    int calls;

    FakeEmbeddingModel() { this("fake-1"); }

    FakeEmbeddingModel(String version) { this.version = version; }

    @Override public String version() { return version; }

    @Override public synchronized float[] embed(String text) {
        calls++;
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        float[] vector = new float[DIMENSIONS];
        vector[DIMENSIONS - 1] = 0.3f;
        for (int i = 0; i < MEANINGS.size(); i++) if (MEANINGS.get(i).stream().anyMatch(lower::contains)) vector[i] = 1;
        double length = 0;
        for (float v : vector) length += v * v;
        for (int i = 0; i < vector.length; i++) vector[i] /= (float) Math.sqrt(length);
        return vector;
    }
}
