package com.example.aiagent.nlu;

/**
 * The one literal rewrite before the grammar reads a sentence: "15 đến 17/12/2026" states its month and year once for both days.
 * Phase 10 batch 3e retired the phrasing rewrites ("chỗ nghỉ", "cho đoàn", "vào ngày" and the fixed questions): those sentences
 * ask again and HYBRID v4 reads them. The offline LLM extraction that shared this class is in ai-agent-eval.
 */
public final class VietnameseExtraction {
    private VietnameseExtraction() {}
    public static String literalUtterance(String raw) {
        var dates = java.util.regex.Pattern.compile("(?iu)(?<![0-9/])([0-9]{1,2}) (?:đến|den) ([0-9]{1,2})/([0-9]{1,2})/([0-9]{4})").matcher(raw);
        return dates.replaceAll("$1/$3/$4 đến $2/$3/$4");
    }
}
