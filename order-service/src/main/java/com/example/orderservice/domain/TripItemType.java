package com.example.orderservice.domain;

import java.util.Optional;

public enum TripItemType {
    PLACE(null), HOTEL_STAY(LegType.HOTEL), BUS_DEPARTURE(LegType.BUS), TOUR_DEPARTURE(LegType.TOUR), NOTE(null);

    private final LegType legType;

    TripItemType(LegType legType) {
        this.legType = legType;
    }

    public boolean sellable() {
        return legType != null;
    }

    public Optional<LegType> legType() {
        return Optional.ofNullable(legType);
    }
}
