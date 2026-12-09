package com.example.orderservice.domain;

import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;

/**
 * Stamps audited rows from the application Clock, so timestamps agree with the clock the saga uses for expiry and
 * backoff. Hibernate obtains it from Spring; the no-arg constructor is the fallback outside a Spring context.
 */
@Component
public class AuditTimestamps {

    private final Clock clock;

    public AuditTimestamps() {
        this(Clock.systemUTC());
    }

    @Autowired
    public AuditTimestamps(Clock clock) {
        this.clock = clock;
    }

    @PrePersist
    void onPersist(Object entity) {
        if (entity instanceof AuditedEntity audited) {
            if (audited.getCreatedAt() == null) audited.setCreatedAt(clock.instant());
            if (audited.getUpdatedAt() == null) audited.setUpdatedAt(audited.getCreatedAt());
        }
    }

    @PreUpdate
    void onUpdate(Object entity) {
        if (entity instanceof AuditedEntity audited) audited.setUpdatedAt(clock.instant());
    }
}
