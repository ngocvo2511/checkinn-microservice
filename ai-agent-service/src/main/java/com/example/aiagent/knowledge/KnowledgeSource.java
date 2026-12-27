package com.example.aiagent.knowledge;

import java.time.Duration;
import java.util.List;

/** Passages that may answer a question, best first. */
public interface KnowledgeSource {
    List<Passage> help(String question, Duration timeout);

    /** {@code roomTypeId}: null when the question is about the hotel as a whole. */
    List<Passage> hotel(String hotelId, String roomTypeId, String question, Duration timeout);

    /** The passages could not be read; says nothing about whether there are any. */
    final class Unavailable extends RuntimeException {
        public Unavailable() { super(null, null, false, false); }
    }
}
