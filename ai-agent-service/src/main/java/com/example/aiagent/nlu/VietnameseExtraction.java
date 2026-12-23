package com.example.aiagent.nlu;

/** Literal rewrites of the typed sentence before the grammar reads it. The offline LLM extraction left for ai-agent-eval (batch 3e). */
public final class VietnameseExtraction {
    private VietnameseExtraction() {}
    /** Only finite equivalences, never model-written rewrites of the original sentence. */
    public static String literalUtterance(String raw) {
        String text = raw.replaceAll("(?iu)chỗ nghỉ|cho nghi", "khách sạn")
                .replaceAll("(?iu)cho đoàn|cho doan", "").replaceAll("(?iu)vào ngày|vao ngay", "ngày");
        var dates = java.util.regex.Pattern.compile("(?iu)(?<![0-9/])([0-9]{1,2}) (?:đến|den) ([0-9]{1,2})/([0-9]{1,2})/([0-9]{4})").matcher(text);
        text = dates.replaceAll("$1/$3/$4 đến $2/$3/$4");
        return text;
    }
}
