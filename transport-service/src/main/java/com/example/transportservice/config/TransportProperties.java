package com.example.transportservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.time.ZoneId;

@ConfigurationProperties(prefix = "transport")
public record TransportProperties(String hotelServiceUrl, ZoneId zone, Duration holdTtl, Duration quoteTtl,
                                  Duration salesCutoff, int maxSeatsPerHold, int searchPageMax, Client client) {
    public record Client(Duration connectTimeout, Duration readTimeout) {}

    public TransportProperties {
        if (holdTtl == null || holdTtl.isNegative() || holdTtl.isZero()) throw new IllegalStateException("transport.hold-ttl must be positive");
        if (quoteTtl == null || quoteTtl.isNegative() || quoteTtl.isZero()) throw new IllegalStateException("transport.quote-ttl must be positive");
        if (salesCutoff == null || salesCutoff.isNegative()) throw new IllegalStateException("transport.sales-cutoff must not be negative");
        if (maxSeatsPerHold < 1) throw new IllegalStateException("transport.max-seats-per-hold must be positive");
    }
}
