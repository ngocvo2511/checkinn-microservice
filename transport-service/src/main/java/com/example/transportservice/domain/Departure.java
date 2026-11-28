package com.example.transportservice.domain;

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
import java.util.UUID;

@Entity
@Table(name = "departures")
@Getter
@Setter
@NoArgsConstructor
public class Departure {
    @Id
    private UUID id;
    @Column(name = "route_id", nullable = false)
    private UUID routeId;
    @Column(name = "vehicle_id", nullable = false)
    private UUID vehicleId;
    @Column(name = "operator_id", nullable = false)
    private UUID operatorId;
    @Column(name = "layout_code", nullable = false)
    private String layoutCode;
    @Column(name = "seat_capacity", nullable = false)
    private int seatCapacity;
    @Column(name = "departure_at", nullable = false)
    private Instant departureAt;
    @Column(name = "arrival_at", nullable = false)
    private Instant arrivalAt;
    @Column(name = "seat_price", nullable = false)
    private long seatPrice;
    @Column(name = "policy_code", nullable = false)
    private String policyCode;
    @Column(name = "policy_version", nullable = false)
    private int policyVersion;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DepartureStatus status;
    @Column(name = "cancel_reason")
    private String cancelReason;
    @Column(name = "cancelled_at")
    private Instant cancelledAt;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
    @Version
    private long version;
}
