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
@Table(name = "routes")
@Getter
@Setter
@NoArgsConstructor
public class Route {
    @Id
    private UUID id;
    @Column(name = "operator_id", nullable = false)
    private UUID operatorId;
    @Column(name = "origin_city_id", nullable = false)
    private UUID originCityId;
    @Column(name = "origin_city_name", nullable = false)
    private String originCityName;
    @Column(name = "destination_city_id", nullable = false)
    private UUID destinationCityId;
    @Column(name = "destination_city_name", nullable = false)
    private String destinationCityName;
    private String description;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RouteStatus status;
    @Column(name = "rejection_reason")
    private String rejectionReason;
    @Column(nullable = false)
    private boolean active;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
    @Version
    private long version;

    public boolean editable() {
        return status == RouteStatus.DRAFT || status == RouteStatus.REJECTED;
    }

    public boolean publiclyVisible() {
        return status == RouteStatus.APPROVED && active;
    }
}
