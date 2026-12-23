package com.example.orderservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "trips")
public class Trip extends AuditedEntity {

    @Column(name = "owner_user_id", nullable = false, updatable = false)
    private UUID ownerUserId;

    @Column(name = "title", nullable = false, length = 200)
    private String title;

    @Column(name = "destination", nullable = false, length = 200)
    private String destination;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    /** Set only on trips saved from an itinerary: the client's request id and a hash of what it asked for. */
    @Column(name = "source_request_id", updatable = false)
    private UUID sourceRequestId;

    @Column(name = "source_request_hash", updatable = false, length = 64)
    private String sourceRequestHash;
}
