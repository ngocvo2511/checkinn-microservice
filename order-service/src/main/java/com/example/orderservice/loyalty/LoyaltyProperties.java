package com.example.orderservice.loyalty;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * enabled: false keeps the NoopLoyaltyGateway, which refuses points and earns nothing.
 * holdGrace: added to the order's expiresAt to form the reservation's holdExpiresAt (api-contract 6.2).
 */
@ConfigurationProperties(prefix = "order.loyalty")
public record LoyaltyProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("http://user-service") String userServiceUri,
        @DefaultValue("1s") Duration connectTimeout,
        @DefaultValue("5s") Duration readTimeout,
        @DefaultValue("10m") Duration holdGrace) {

    public static LoyaltyProperties defaults() {
        return new LoyaltyProperties(true, "http://user-service", Duration.ofSeconds(1), Duration.ofSeconds(5),
                Duration.ofMinutes(10));
    }
}
