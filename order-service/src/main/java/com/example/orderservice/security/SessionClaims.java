package com.example.orderservice.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Base64;
import java.util.UUID;

/** Reads session metadata from an already signature-verified token; it never decides authenticity itself. */
final class SessionClaims {

    private static final ObjectMapper JSON = new ObjectMapper();

    record User(UUID id, String generation) {}

    /** {@code user} is null for service tokens, whose subject is not a user id. */
    record Token(boolean valid, User user) {}

    private SessionClaims() {
    }

    static Token read(String token) {
        try {
            String[] parts = token.split("\\.", -1);
            if (parts.length != 3) return new Token(false, null);
            JsonNode claims = JSON.readTree(Base64.getUrlDecoder().decode(parts[1]));
            JsonNode subject = claims.get("sub");
            if (subject == null || !subject.isTextual() || subject.asText().isBlank()) return new Token(false, null);
            UUID id;
            try {
                id = UUID.fromString(subject.asText());
            } catch (IllegalArgumentException serviceSubject) {
                return new Token(true, null);
            }
            JsonNode value = claims.get("sessionGeneration");
            String generation = "";
            if (value != null && !value.isNull()) {
                if (!value.isTextual()) return new Token(false, null);
                generation = value.asText();
                if (!generation.isEmpty()) UUID.fromString(generation);
            }
            return new Token(true, new User(id, generation));
        } catch (Exception malformed) {
            return new Token(false, null);
        }
    }
}
