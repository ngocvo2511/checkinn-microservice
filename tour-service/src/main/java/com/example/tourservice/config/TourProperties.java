package com.example.tourservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.time.ZoneId;

@ConfigurationProperties(prefix = "tour")
public record TourProperties(String hotelServiceUrl, String placeServiceUrl, ZoneId zone, Duration holdTtl, Duration quoteTtl,
                             int maxSlotsPerHold, int searchPageMax, Client client) {
    public record Client(Duration connectTimeout, Duration readTimeout) {}

    public TourProperties {
        if (holdTtl == null || holdTtl.isNegative() || holdTtl.isZero()) throw new IllegalStateException("tour.hold-ttl must be positive");
        if (quoteTtl == null || quoteTtl.isNegative() || quoteTtl.isZero()) throw new IllegalStateException("tour.quote-ttl must be positive");
        if (maxSlotsPerHold < 1) throw new IllegalStateException("tour.max-slots-per-hold must be positive");
    }
}
