package com.example.hotelservice.Hotel.dto.request;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

public record HotelOfferCriteria(UUID cityId, UUID provinceId, String cityName, String hotelName,
        @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) LocalDate checkIn,
        @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) LocalDate checkOut, Integer rooms, Integer adults, Integer children,
        BigDecimal minPrice, BigDecimal maxPrice, java.util.List<String> accommodationTypes, java.util.List<String> amenityCodes, String q) {
    private static final int MIN_TEXT = 2;
    private static final int MAX_TEXT = 300;

    public boolean hasText() { return q != null; }
    public String textQuery() { return q.strip().replaceAll("\\s+", " "); }
    /** Searches that do not rank by text must ignore {@code q} instead of losing the destination rule. */
    public HotelOfferCriteria withoutText() {
        return new HotelOfferCriteria(cityId, provinceId, cityName, hotelName, checkIn, checkOut, rooms, adults, children, minPrice, maxPrice, accommodationTypes, amenityCodes, null);
    }
    public boolean hasLocation() { return cityId != null || provinceId != null || (cityName != null && !cityName.isBlank()); }
    public boolean hasHotelName() { return hotelName != null && !hotelName.isBlank(); }

    public boolean matchesType(com.example.hotelservice.Hotel.enums.AccommodationType type) {
        return accommodationTypes == null || accommodationTypes.isEmpty() || (type != null && accommodationTypes.contains(type.name()));
    }

    public int roomCount() { return rooms == null ? 1 : rooms; }
    public int adultCount() { return adults == null ? 1 : adults; }
    public int childCount() { return children == null ? 0 : children; }
    public void validate() { validate(com.example.hotelservice.validation.StayLimits.today()); }

    /** {@code today}: civil date in the business zone (injectable for tests). */
    public void validate(LocalDate today) {
        if (accommodationTypes != null) for (String code : accommodationTypes) {
            if (code == null || code.isBlank()) throw new IllegalArgumentException("Loại hình lưu trú không hợp lệ");
            com.example.hotelservice.Hotel.enums.AccommodationType.parse(code);
        }
        com.example.hotelservice.validation.StayLimits.requireRooms(roomCount());
        com.example.hotelservice.validation.StayLimits.requireGuests(adultCount(), childCount());
        if ((checkIn == null) != (checkOut == null)) throw new IllegalArgumentException("Invalid stay dates");
        if (checkIn != null) com.example.hotelservice.validation.StayLimits.requireStay(checkIn, checkOut, today);
        if ((minPrice != null && minPrice.signum() < 0) || (maxPrice != null && maxPrice.signum() < 0)
                || (minPrice != null && maxPrice != null && minPrice.compareTo(maxPrice) > 0)) throw new IllegalArgumentException("Invalid price range");
        if (hasText() && (textQuery().length() < MIN_TEXT || textQuery().length() > MAX_TEXT))
            throw new IllegalArgumentException("The text query must have between 2 and 300 characters");
        if (!hasText() && !hasLocation() && !hasHotelName())
            throw new IllegalArgumentException("A destination or hotel name is required");
    }
}
