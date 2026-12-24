package com.example.aiagent.orchestration;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Set;

/** Accept only original bytes or the original CRLF bytes reconstructed from a Git LF checkout. */
final class FrozenEvidenceHash {
    private FrozenEvidenceHash() {}

    /** Evaluation resources moved byte-identical to ai-agent-eval in phase 6B (the offline extraction schema and its pack in phase 10 batch 3e); frozen manifests keep their old keys. */
    private static final Set<String> MOVED_TO_EVAL = Set.of(
            "ai-agent-service/src/main/resources/gemini/extraction-candidates-v1.json",
            "ai-agent-service/src/main/resources/gemini/local-development-oracle-v1.json",
            "ai-agent-service/src/main/resources/gemini/nlu-quality-diagnostics-v1.json",
            "ai-agent-service/src/main/resources/gemini/semantic-quality-fresh-v2.json",
            "ai-agent-service/src/main/resources/gemini/vietnamese-nlu-evaluation-candidates-v1.json",
            "ai-agent-service/src/main/resources/nlu/vietnamese-extraction.schema.json",
            "ai-agent-service/src/test/resources/gemini/actual-b40-semantic-v1.json",
            "ai-agent-service/src/test/resources/gemini/actual-historical-responses-v1.json",
            "ai-agent-service/src/test/resources/gemini/actual-quality-diagnostic-r1-v2.json",
            "ai-agent-service/src/test/resources/gemini/compatibility/gemini-3.5-usage-metadata.json",
            "ai-agent-service/src/test/resources/gemini/compatibility/gemini-reference-price-missing-exclusive.json",
            "ai-agent-service/src/test/resources/gemini/vietnamese-extraction-live-candidates.json",
            "ai-agent-service/src/test/resources/gemini/vietnamese-extraction-live-candidates.sha256",
            "ai-agent-service/src/test/resources/gemini/vietnamese-nlu-evaluation-candidates-v1.json",
            "ai-agent-service/src/test/resources/gemini/vietnamese-nlu-evaluation-candidates-v1.sha256");

    /** Current checkout location (relative to the checkinn root) of a file named by a frozen manifest key. */
    static Path checkout(String frozenKey) {
        return Path.of(MOVED_TO_EVAL.contains(frozenKey) ? "ai-agent-eval" + frozenKey.substring("ai-agent-service".length()) : frozenKey);
    }

    static boolean matches(byte[] bytes, String expected) throws Exception {
        if (sha(bytes).equals(expected)) return true;
        String text = new String(bytes, StandardCharsets.UTF_8);
        byte[] crlf = text.replace("\r\n", "\n").replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8);
        return sha(crlf).equals(expected);
    }

    private static String sha(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
