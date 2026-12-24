package com.example.aiagent.nlu;

/**
 * The two literal rewrites before the grammar reads a sentence. "15 đến 17/12/2026" states its month and year once for both days.
 * "chỗ nghỉ" is read as "khách sạn": phase 10 batch 3e removed that rewrite and restored it after the live probe (the model may
 * take the word for an accommodation type the catalog does not have). The batch did retire "cho đoàn", "vào ngày" and the fixed
 * questions: those sentences ask again and HYBRID v4 reads them. The offline LLM extraction that shared this class is in
 * ai-agent-eval.
 */
public final class VietnameseExtraction {
    private VietnameseExtraction() {}
    public static String literalUtterance(String raw) {
        String text = raw.replaceAll("(?iu)chỗ nghỉ|cho nghi", "khách sạn");
        var dates = java.util.regex.Pattern.compile("(?iu)(?<![0-9/])([0-9]{1,2}) (?:đến|den) ([0-9]{1,2})/([0-9]{1,2})/([0-9]{4})").matcher(text);
        return dates.replaceAll("$1/$3/$4 đến $2/$3/$4");
    }
}
