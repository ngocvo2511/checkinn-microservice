package com.example.hotelservice.Hotel.service;

final class RejectionReason {
    private static final int MAX_LENGTH = 1000;

    private RejectionReason() {}

    static String require(String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_LENGTH)
            throw new IllegalArgumentException("Cần lý do từ chối (1–1000 ký tự)");
        return trimmed;
    }
}
