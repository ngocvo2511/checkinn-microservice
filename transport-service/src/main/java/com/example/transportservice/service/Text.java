package com.example.transportservice.service;

import com.example.transportservice.web.ApiException;

final class Text {
    private Text() {}

    static String required(String value, String field, int max) {
        String text = optional(value, field, max);
        if (text == null) throw ApiException.invalid(field, field + " is required");
        return text;
    }

    static String optional(String value, String field, int max) {
        if (value == null) return null;
        String text = value.strip();
        if (text.isEmpty()) return null;
        if (text.length() > max) throw ApiException.invalid(field, field + " must be at most " + max + " characters");
        return text;
    }
}
