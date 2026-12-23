package com.example.placeservice.entity;

import com.example.placeservice.enums.PlaceCategory;
import com.example.placeservice.enums.PlaceTheme;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "places")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Place {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "google_place_id", length = 255, unique = true)
    private String googlePlaceId;

    @Column(name = "fsq_id", length = 255, unique = true)
    private String fsqId;

    @Column(name = "data_source", length = 50)
    private String dataSource;

    @Column(nullable = false, length = 255)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private PlaceCategory category;

    @Column(columnDefinition = "TEXT")
    private String address;

    @Column(nullable = false)
    private Double latitude;

    @Column(nullable = false)
    private Double longitude;

    @Column(name = "rating")
    private Double rating;

    @Column(name = "user_ratings_total")
    private Integer userRatingsTotal;

    @Column(name = "cover_image_url", columnDefinition = "TEXT")
    private String coverImageUrl;

    @Column(name = "detail_url", columnDefinition = "TEXT")
    private String detailUrl;

    @Column(name = "province_name", length = 100)
    private String provinceName;

    @Column(name = "source_ref", length = 64, unique = true)
    private String sourceRef;

    /** Excluded from discovery but still resolvable by id, because posts and trips may reference it. */
    @Builder.Default
    @Column(nullable = false, columnDefinition = "boolean not null default false")
    private boolean hidden = false;

    /** 1-5 prominence used for ranking; not a user rating. */
    private Integer priority;

    @Column(name = "visit_minutes")
    private Integer visitMinutes;

    @Column(name = "opening_hours", columnDefinition = "TEXT")
    private String openingHours;

    @Column(name = "hours_source", length = 30)
    private String hoursSource;

    /** Finer than {@link #category} for sights; null for dining places and places outside the open catalog. */
    @Column(length = 30)
    @Enumerated(EnumType.STRING)
    private PlaceTheme theme;

    /** Wikipedia excerpt (CC BY-SA): must be shown with a link to {@link #descriptionUrl}. */
    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "description_lang", length = 10)
    private String descriptionLang;

    @Column(name = "description_url", columnDefinition = "TEXT")
    private String descriptionUrl;

    @Column(name = "city_id")
    private UUID cityId;

    @Builder.Default
    @OneToMany(mappedBy = "place", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @OrderBy("displayOrder ASC")
    private List<PlacePhoto> photos = new ArrayList<>();

    @Builder.Default
    @OneToMany(mappedBy = "place", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @OrderBy("createdAt DESC")
    private List<PlaceReview> reviews = new ArrayList<>();

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    public void prePersist() {
        if (id == null) id = UUID.randomUUID();
        if (createdAt == null) createdAt = Instant.now();
        if (updatedAt == null) updatedAt = Instant.now();
        if (userRatingsTotal == null) userRatingsTotal = 0;
        if (dataSource == null) dataSource = "SEED_CURATED";
    }

    @PreUpdate
    public void preUpdate() {
        this.updatedAt = Instant.now();
    }
}
