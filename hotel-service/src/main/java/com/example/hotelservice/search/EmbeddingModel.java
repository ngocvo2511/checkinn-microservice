package com.example.hotelservice.search;

/** Turns text into a unit-length vector. Implementations must allow concurrent calls. */
public interface EmbeddingModel extends AutoCloseable {
    int DIMENSIONS = 384;

    /** Vectors of different versions must never be compared. */
    String version();

    float[] embed(String text);

    @Override
    default void close() {}
}
