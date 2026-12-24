package com.example.orderservice.domain;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalTime;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "trip_items")
public class TripItem extends AuditedEntity {

    @Column(name = "trip_id", nullable = false, updatable = false)
    private UUID tripId;

    @Column(name = "trip_day_id", nullable = false)
    private UUID tripDayId;

    @Enumerated(EnumType.STRING)
    @Column(name = "item_type", nullable = false, updatable = false, length = 32)
    private TripItemType itemType;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "title", length = 200)
    private String title;

    @Column(name = "note", columnDefinition = "text")
    private String note;

    @Column(name = "listing_id")
    private UUID listingId;

    /** Null for PLACE and NOTE. */
    @Column(name = "required")
    private Boolean required;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "selection", nullable = false, columnDefinition = "jsonb")
    private JsonNode selection;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "display", nullable = false, columnDefinition = "jsonb")
    private JsonNode display;

    /** Local time at the destination; only on PLACE, both or neither. */
    @Column(name = "planned_start")
    private LocalTime plannedStart;

    @Column(name = "planned_end")
    private LocalTime plannedEnd;

    public void clearPlannedTimes() {
        plannedStart = null;
        plannedEnd = null;
    }
}
