package com.example.aiagent.orchestration;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class FrozenEvidenceHashTest {
    @Test void lineEndingConversionPreservesFreezeButContentAndWhitespaceChangesFail() throws Exception {
        byte[] original = "{\r\n  \"name\": \"Đà Lạt\"\r\n}\r\n".getBytes(StandardCharsets.UTF_8);
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(original));
        assertThat(FrozenEvidenceHash.matches(original, hash)).isTrue();
        String lf = new String(original, StandardCharsets.UTF_8).replace("\r\n", "\n");
        assertThat(FrozenEvidenceHash.matches(lf.getBytes(StandardCharsets.UTF_8), hash)).isTrue();
        assertThat(FrozenEvidenceHash.matches(lf.replace("Đà Lạt", "Huế").getBytes(StandardCharsets.UTF_8), hash)).isFalse();
        assertThat(FrozenEvidenceHash.matches(lf.replace("  ", " ").getBytes(StandardCharsets.UTF_8), hash)).isFalse();
    }
}
