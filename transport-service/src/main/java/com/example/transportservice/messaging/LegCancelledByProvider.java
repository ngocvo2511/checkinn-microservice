package com.example.transportservice.messaging;

import java.time.Instant;
import java.util.UUID;

/**
 * Published when the provider cancels a confirmed leg on its own initiative. Consumers deduplicate by eventId.
 * Every provider uses the same shape; only {@code provider} differs.
 */
public record LegCancelledByProvider(UUID eventId, String eventType, String provider, UUID orderLegId, UUID providerRef,
                                     String reasonCode, Instant occurredAt, String refundEntitlement) {
    public static final String TYPE = "LegCancelledByProvider";
    public static final String ROUTING_KEY = "leg.cancelled_by_provider";
}
