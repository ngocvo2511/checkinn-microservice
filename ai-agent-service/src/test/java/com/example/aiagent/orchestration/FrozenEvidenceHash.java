package com.example.aiagent.orchestration;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Accept only original bytes or the original CRLF bytes reconstructed from a Git LF checkout. */
final class FrozenEvidenceHash {
    private FrozenEvidenceHash() {}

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
