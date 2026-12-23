package com.example.placeservice.service;

import com.example.placeservice.repository.NearbyPlaceProjection;

import java.util.Comparator;

/**
 * Suggestion order: sights before dining, then prominence and photo weighed against distance.
 * One priority level is worth 5 km for a sight but only 1 km for dining, where guests prefer what is close.
 */
record PlaceRanking(boolean dining, double score, double distanceKm) {

    static final Comparator<PlaceRanking> BEST_FIRST = Comparator.comparing(PlaceRanking::dining)
            .thenComparing(Comparator.comparingDouble(PlaceRanking::score).reversed())
            .thenComparingDouble(PlaceRanking::distanceKm);

    private static final int DEFAULT_PRIORITY = 2;

    static PlaceRanking of(NearbyPlaceProjection place, double distanceKm) {
        boolean dining = "RESTAURANT".equals(place.getCategory()) || "CAFE".equals(place.getCategory());
        int priority = place.getPriority() != null ? place.getPriority() : DEFAULT_PRIORITY;
        double score = priority + (place.getCoverImageUrl() != null ? 1 : 0) - distanceKm / (dining ? 1.0 : 5.0);
        return new PlaceRanking(dining, score, distanceKm);
    }
}
