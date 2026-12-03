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
import java.util.UUID;

@Entity
@Table(name = "tours")
@Getter
@Setter
@NoArgsConstructor
public class Tour {
    @Id
    private UUID id;
    @Column(name = "operator_id", nullable = false)
    private UUID operatorId;
    @Column(nullable = false)
    private String title;
    private String description;
    @Column(name = "destination_city_id", nullable = false)
    private UUID destinationCityId;
    @Column(name = "destination_city_name", nullable = false)
    private String destinationCityName;
    @Column(name = "duration_days", nullable = false)
    private int durationDays;
    @Column(name = "included_items")
    private String includedItems;
    @Column(name = "excluded_items")
    private String excludedItems;
    @Column(name = "place_ids")
    private String placeIds;
    @Column(name = "image_urls")
    private String imageUrls;
    @Column(name = "policy_code", nullable = false)
    private String policyCode;
    @Column(name = "policy_version", nullable = false)
    private int policyVersion;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TourStatus status;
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
        return status == TourStatus.DRAFT || status == TourStatus.REJECTED;
    }
}
