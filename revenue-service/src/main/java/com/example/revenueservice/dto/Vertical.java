package com.example.revenueservice.dto;

public enum Vertical {
    HOTEL, BUS, TOUR;

    public static Vertical operatorVertical(String value) {
        if (value == null) throw new IllegalArgumentException("Invalid vertical");
        return switch (value.trim().toUpperCase(java.util.Locale.ROOT)) {
            case "BUS" -> BUS;
            case "TOUR" -> TOUR;
            default -> throw new IllegalArgumentException("Invalid vertical");
        };
    }
}
