package com.example.tourservice.service;

import com.example.tourservice.web.ApiException;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

/** Short lists are stored as delimited text; items are validated so the delimiter can never appear inside one. */
final class Lists {
    private Lists() {}

    private static final String SEPARATOR = "\n";

    static String items(List<String> values, String field, int maxItems, int maxLength) {
        if (values == null || values.isEmpty()) return null;
        if (values.size() > maxItems) throw ApiException.invalid(field, field + " has too many items");
        List<String> clean = new ArrayList<>();
        for (String value : values) {
            String text = Text.optional(value, field, maxLength);
            if (text == null) continue;
            if (text.contains(SEPARATOR) || text.contains("\r")) throw ApiException.invalid(field, field + " items must be single lines");
            clean.add(text);
        }
        return clean.isEmpty() ? null : String.join(SEPARATOR, clean);
    }

    static String urls(List<String> values, int maxItems) {
        if (values == null || values.isEmpty()) return null;
        if (values.size() > maxItems) throw ApiException.invalid("imageUrls", "imageUrls has too many items");
        for (String value : values) {
            URI uri;
            try {
                uri = URI.create(value == null ? "" : value.strip());
            } catch (IllegalArgumentException e) {
                throw ApiException.invalid("imageUrls", "imageUrls must be https URLs");
            }
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || value.length() > 500)
                throw ApiException.invalid("imageUrls", "imageUrls must be https URLs");
        }
        return String.join(SEPARATOR, values.stream().map(String::strip).toList());
    }

    static String ids(List<UUID> ids) {
        if (ids == null || ids.isEmpty()) return null;
        return String.join(",", new LinkedHashSet<>(ids).stream().map(UUID::toString).toList());
    }

    static List<String> split(String stored) {
        return stored == null || stored.isEmpty() ? List.of() : Arrays.asList(stored.split(SEPARATOR));
    }

    static List<UUID> splitIds(String stored) {
        return stored == null || stored.isEmpty() ? List.of() : Arrays.stream(stored.split(",")).map(UUID::fromString).toList();
    }
}
