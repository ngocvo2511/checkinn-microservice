package com.example.tourservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Created through JPA only; capacity counters and status change through guarded SQL in SlotInventoryService. */
@Entity
@Table(name = "tour_departures")
@Getter
@Setter
@NoArgsConstructor
public class TourDeparture {
    @Id
    private UUID id;
    @Column(name = "tour_id", nullable = false)
    private UUID tourId;
    @Column(name = "operator_id", nullable = false)
    private UUID operatorId;
    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;
    @Column(name = "cutoff_date", nullable = false)
    private LocalDate cutoffDate;
    @Column(nullable = false)
    private long price;
    @Column(nullable = false)
    private int capacity;
    @Column(name = "min_group_size", nullable = false)
    private int minGroupSize;
    @Column(nullable = false, updatable = false)
    private int held;
    @Column(nullable = false, updatable = false)
    private int sold;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TourDepartureStatus status;
    @Column(name = "cancel_reason")
    private String cancelReason;
    @Column(name = "cancelled_at")
    private Instant cancelledAt;
    @Column(name = "finalized_at")
    private Instant finalizedAt;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
    @Version
    private long version;
}
